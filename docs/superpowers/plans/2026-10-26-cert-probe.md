# 采集侧证书探测与线路降权（CERT-PROBE）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 采集侧按 HTTPS 主机识别「证书链不在本机系统信任库」的线路，把它们压到哨兵权重（排在所有活线之后），但**不删线、不判死、不改 UI**；主机恢复可信时只回滚哨兵，不覆盖测速得到的真实权重。

**Architecture:** 线路 54,960 条只落在 53 台 HTTPS 主机上，所以普查单位是**主机**而不是线路。`CertCensus` 在每段采集预算建立后、源循环之前跑一次（每段最多 12 台 / 30 秒），把判坏的主机写进 prefs 缓存并立即批量降权；采集新线路时按缓存直接决定初始权重。播放链 meanwhile 用同一份判据（`CertTrust`）把运行期撞上的证书死线当场降权，补上「预置库还没普查到」的窗口。

**Tech Stack:** Kotlin 1.9 + Room 2.6.1 + OkHttp 4.12.0 + kotlinx-coroutines 1.8.1 + JUnit4 4.13.2 + MockK 1.13.13；构建钉 Gradle 8.7 + JDK17（`~/.gradle/gradle.properties` 的 `org.gradle.java.home`，升级提示一律不接受）。

**Spec:** [`docs/superpowers/specs/2026-10-26-cert-probe-design.md`](../specs/2026-10-26-cert-probe-design.md)（2026-10-26，用户已审阅并回复「可以」）。

## Global Constraints

- **功能不变 + UI 不变**：不新增可见控件、不改任何文案、不加「证书失效」标签、不改选线 SQL 排序。
- **不碰 Room schema**：不新增表/字段、不升 schema version、不做迁移。
- **不删线、不判死**：证书不可信只是权重哨兵 `CERT_WEIGHT = -100_000`；墓碑行名下线路本就不进选线。
- **git**：不 `push`、不打 tag、不改 git config；提交一律 `git -c user.name=redtv-dev -c user.email=dev@redtv.local commit`。**本轮不打版**（bump / tag / 归档 APK 须用户另裁）。
- **永久禁止新建脚本文件**：只允许写 `.sql` / `.txt` 数据件，落 `C:/tmp`；其余一律内联 shell 命令。
- **禁跑** `connectedAndroidTest`（护片库）；DAO SQL 用 `C:/tmp` 的库副本 + platform-tools `sqlite3.exe` 离线验真。
- **设备**：本轮只做本地构建与 JVM 单测；设备轮与是否出交付包由用户另行裁定。
- **日志脱敏**（`core/util/LogSafe.kt`）：普查日志只打主机名，不打完整 URL；异常只打 message/状态码。
- **门禁**：全量 JVM 单测绿；`lintRelease` **只看 error 是否为 0**（warning 每次实跑报告，不做基线）；`assembleRelease` 可出包。

## 关键事实（本会话实测，写死在计划里供核对）

| 读数 | 值 | 出处 |
|---|---|---|
| asset 库活线路 | 54,960 | `C:/tmp/certprobe/redtv.db` |
| 其中 HTTPS | 54,959 | 同上 |
| HTTPS 主机数 | **53** | `getHttpsHosts` 同款 SQL |
| 头部主机 | `play.hhuus.com` 17,284 / `vip.ffzy-play1.com` 6,599 / `vip.ffzy-online.com` 5,377 | 同上 |
| `https://play.hhuus.com` 前缀命中（含 `/` 边界） | 17,284 | 同上 |
| 当前哨兵行 | 0 | `weight <= -100000` |
| 全量 JVM 单测基线 | 706 / 0 failures / 0 errors | HEAD `8d1f7e5` |

## Spec 覆盖对照

| Spec 条目 | 落在哪个 Task |
|---|---|
| §2 `CertTrust.isTrustFailure` 判据 + 排除优先 | Task 1 |
| §3 `CERT_WEIGHT = -100_000`、绝对值写、只写 `deleted=0` | Task 2 |
| §4.1 按主机普查（53 台） | Task 4（`MAX_HOSTS_PER_SEGMENT=12`、约 5 段铺完） |
| §4.2 构造注入口、prefs 延迟、异常不外冒 | Task 4 |
| §4.3 三态 + TTL + 过期不丢弃 | Task 4（`CensusCache`），单测 Task 4 |
| §4.4 段内流程（先应用缓存 / 12 台 / 30s / awaitQuiet / HEAD 4s） | Task 4 + Task 6 |
| §4.5 作用于 DB（降权 / 回滚 / UNKNOWN 不动） | Task 2（SQL）+ Task 4（接线） |
| §4.6 新采线路即时降权 | Task 6 |
| §5 DAO 三条 SQL + 前缀边界 | Task 2（含离线验真） |
| §6.1 `HttpClient.certProbe` | Task 3 |
| §6.2 `SpeedSample.certRejected` / `rank` / `weights` / `measureOne` | Task 5 |
| §6.3 播放失败链 `cause → certRejected` | Task 7 |
| §8 测试矩阵 1–7 | Task 1/2/4/5/6/7 |
| §9 门禁 | Task 8 |
| §10 回滚 | Task 2 的 `clearCertWeightByUrlPrefix` 即回滚工具 |

**Spec 之外只加两处，均为可测性所需：**

1. `CertCensus` 构造多一个 `online: () -> Boolean = { NetworkMonitor.currentOnline() }` 注入口——spec §8 要求「离线不探测」用例，而 `NetworkMonitor` 在 JVM 未初始化时恒返回 true，没有注入口就测不出来。
2. 缓存编解码/URL 解析落到独立文件 `CensusCache.kt`——spec §4.3 只要求「纯函数 `CensusCache`」，独立文件才能只测这一层。

## File Structure

**新建：**

| 文件 | 职责 |
|---|---|
| `app/src/main/java/com/redtv/tv/core/util/CertTrust.kt` | 唯一的证书失败判据（类型 + 文案，排除优先） |
| `app/src/main/java/com/redtv/tv/core/spider/CensusCache.kt` | 缓存编解码 / TTL / `httpsHost`，纯函数 |
| `app/src/main/java/com/redtv/tv/core/spider/CertCensus.kt` | 主机普查：探测、缓存、降权/回滚、新线权重 |
| `app/src/test/java/com/redtv/tv/core/util/CertTrustTest.kt` | 判据（含设备原始正负样本、cause 环） |
| `app/src/test/java/com/redtv/tv/core/spider/CensusCacheTest.kt` | 编解码 / 坏条目 / TTL / `httpsHost` |
| `app/src/test/java/com/redtv/tv/core/spider/CertCensusTest.kt` | 普查流程与边界（mock DAO/prefs） |
| `app/src/test/java/com/redtv/tv/core/spider/CollectorServiceCensusOrderTest.kt` | 段首顺序 + 普查异常不拖垮采集 |
| `app/src/test/java/com/redtv/tv/core/data/ReportLineFailTest.kt` | 上报两分支：哨兵绝对值 / 原递减 |

**修改：**

| 文件 | 改动 |
|---|---|
| `core/data/local/Entities.kt` | `PlayLineEntity.CERT_WEIGHT` |
| `core/data/local/Daos.kt` | `HostLineRow` + 3 条 `PlayLineDao` 查询 |
| `core/util/HttpClient.kt` | `certProbeClient` + `certProbe(url)` |
| `core/player/LineSpeedTester.kt` | `SpeedSample.certRejected`、`rank`、`weights`、`measureOne` |
| `core/spider/CollectorService.kt` | 构造注入口、段首普查、`insertPlayLines` 初始权重 |
| `core/data/LocalRepository.kt` | `reportLineFail(..., certRejected = false)` 双分支 |
| `feature/player/PlayerViewModel.kt` | `onPlaybackFailed` / `switchToNextLine` 透传 |
| `feature/player/PlayerScreen.kt` | `failLine(..., cause)`，`onPlayerError` 传 `error.cause` |
| `app/src/test/.../HttpClientTest.kt` | 新档超时/重定向/连接池 |
| `app/src/test/.../LineSpeedTest.kt` | cert 排序 / 权重 / 两向异常 |
| `app/src/test/.../PlayerViewModelTest.kt` | 证书分支 + 默认分支 |

**数据件（不入库）：** `C:/tmp/certprobe/redtv.db`、`naive.db`、`bounded.db`。

---

### Task 1: `CertTrust` 判据

**Files:**
- Create: `app/src/main/java/com/redtv/tv/core/util/CertTrust.kt`
- Test: `app/src/test/java/com/redtv/tv/core/util/CertTrustTest.kt`

**Interfaces:**
- Produces: `object CertTrust { fun isTrustFailure(error: Throwable?): Boolean }` —— Task 4（普查）、Task 5（测速）、Task 7（播放）都只调这一个入口。

- [ ] **Step 1: 写失败测试**

```kotlin
package com.redtv.tv.core.util

import java.io.IOException
import java.net.SocketTimeoutException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 证书失败判据。正负样本取自设备原始 logcat：
 * 正例是 CertPathValidatorException 的 cause 链，负例是 TLS 握手被重置——后者绝不能降权。
 */
class CertTrustTest {

    private fun handshake(message: String, cause: Throwable? = null) =
        SSLHandshakeException(message).also { if (cause != null) it.initCause(cause) }

    @Test
    fun `设备原始正例 cause 链判为证书不可信`() {
        val leaf = CertPathValidatorException("Trust anchor for certification path not found.")
        val mid = CertificateException("java.security.cert.CertPathValidatorException: Trust anchor for certification path not found.", leaf)
        val top = handshake("java.security.cert.CertPathValidatorException: Trust anchor for certification path not found.", mid)

        assertTrue(CertTrust.isTrustFailure(top))
    }

    @Test
    fun `PKIX 文案判为证书不可信`() {
        assertTrue(
            CertTrust.isTrustFailure(
                handshake("PKIX path building failed: unable to find valid certification path to requested target")
            )
        )
    }

    @Test
    fun `SSLPeerUnverified 判为证书不可信`() {
        assertTrue(CertTrust.isTrustFailure(SSLPeerUnverifiedException("peer not authenticated")))
    }

    @Test
    fun `设备原始负例 connection reset 不是证书问题`() {
        val e = handshake(
            "SSL handshake aborted: ssl=0x76a1b0c8: I/O error during system call, Connection reset by peer"
        )
        assertFalse(CertTrust.isTrustFailure(e))
    }

    @Test
    fun `普通 IO 与超时不是证书问题`() {
        assertFalse(CertTrust.isTrustFailure(IOException("unexpected end of stream")))
        assertFalse(CertTrust.isTrustFailure(SocketTimeoutException("timeout")))
        assertFalse(CertTrust.isTrustFailure(null))
    }

    @Test
    fun `reset 文案优先于 cause 链里的证书异常`() {
        val inner = CertPathValidatorException("Trust anchor for certification path not found.")
        val outer = handshake("SSL handshake aborted: Connection reset by peer", inner)

        assertFalse(CertTrust.isTrustFailure(outer))
    }

    @Test
    fun `自引用的 cause 环不死循环`() {
        val a = IOException("a")
        val b = IOException("b")
        a.initCause(b)
        b.initCause(a)

        assertFalse(CertTrust.isTrustFailure(a))
    }
}
```

- [ ] **Step 2: 跑测试确认变红**

```bash
cd C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv
rm -rf app/build/test-results/testDebugUnitTest
./gradlew :app:testDebugUnitTest --tests "com.redtv.tv.core.util.CertTrustTest"
```

预期：编译失败 `Unresolved reference: CertTrust`。

- [ ] **Step 3: 最小实现**

```kotlin
package com.redtv.tv.core.util

import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * 证书不可信判据（CERT-PROBE）。
 *
 * 只认「证书链在本机系统信任库里找不到锚点」这一类失败；TLS 被重置/中断属于网络问题，
 * 绝不能降权——设备实测这两类长相接近（都是 SSLHandshakeException），差别只在 cause 链与文案。
 *
 * 排除规则**整链优先**：只要链上任何一环带 reset 文案，整条链都按非证书问题处理，
 * 免得「握手被掐断」的现场因为夹带一个 cert cause 而被误判成证书死线。
 */
object CertTrust {

    /** 防止被构造出来的异常环把递归拖死；真实链远短于此 */
    private const val MAX_NODES = 16

    private val RESET_MARKERS = listOf("connection reset by peer", "handshake aborted")

    private val TRUST_MARKERS = listOf(
        "trust anchor for certification path not found",
        "pkix path building failed",
        "unable to find valid certification path",
    )

    fun isTrustFailure(error: Throwable?): Boolean {
        val chain = chainOf(error)
        if (chain.any { e -> RESET_MARKERS.any { it in e.message.orEmpty().lowercase() } }) return false
        return chain.any(::matchesTrust)
    }

    /** cause + suppressed 都走一遍，用 seen 集合断环；节点数封顶 */
    private fun chainOf(error: Throwable?): List<Throwable> {
        if (error == null) return emptyList()
        val out = ArrayList<Throwable>(MAX_NODES)
        val seen = HashSet<Throwable>()
        val stack = ArrayDeque<Throwable>()
        stack.add(error)
        while (stack.isNotEmpty() && out.size < MAX_NODES) {
            val current = stack.removeLast()
            if (!seen.add(current)) continue
            out += current
            current.cause?.let { stack.add(it) }
            current.suppressed.forEach { stack.add(it) }
        }
        return out
    }

    private fun matchesTrust(error: Throwable): Boolean =
        error is CertPathValidatorException ||
            error is CertificateException ||
            error is SSLPeerUnverifiedException ||
            TRUST_MARKERS.any { it in error.message.orEmpty().lowercase() }
}
```

- [ ] **Step 4: 跑测试确认全绿**

```bash
./gradlew :app:testDebugUnitTest --tests "com.redtv.tv.core.util.CertTrustTest"
```

预期：7 tests / 0 failures。

- [ ] **Step 5: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/util/CertTrust.kt app/src/test/java/com/redtv/tv/core/util/CertTrustTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(cert): 证书不可信判据 CertTrust（reset 整链优先排除）"
```

---

### Task 2: 哨兵权重 + DAO 三条 SQL（离线验真）

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/data/local/Entities.kt:113-115`
- Modify: `app/src/main/java/com/redtv/tv/core/data/local/Daos.kt`（DTO 区 + `PlayLineDao`）
- Data: `C:/tmp/certprobe/*.db`

**Interfaces:**
- Produces:
  - `PlayLineEntity.CERT_WEIGHT: Int = -100_000`
  - `data class HostLineRow(host: String, sampleUrl: String, lineCount: Int)`
  - `PlayLineDao.getHttpsHosts(): List<HostLineRow>`
  - `PlayLineDao.setWeightByUrlPrefix(prefix: String, weight: Int, now: Long = ...): Int`
  - `PlayLineDao.clearCertWeightByUrlPrefix(prefix: String, certWeight: Int, now: Long = ...): Int`
- Consumes: 无。

- [ ] **Step 1: 准备真实库副本并复核基线（离线"红"）**

```bash
SQLITE="C:/Users/Administrator/AppData/Local/Android/Sdk/platform-tools/sqlite3.exe"
cd C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv
mkdir -p C:/tmp/certprobe
cp app/src/main/assets/redtv.db C:/tmp/certprobe/redtv.db
cd C:/tmp/certprobe

# 主机数 + 头部三台
"$SQLITE" -header -column redtv.db "
SELECT lower(substr(play_url,9,instr(substr(play_url,9),'/')-1)) AS host,
       MIN(play_url) AS sampleUrl,
       COUNT(*) AS lineCount
FROM tb_play_line
WHERE deleted = 0
  AND lower(substr(play_url,1,8)) = 'https://'
  AND instr(substr(play_url,9),'/') > 0
GROUP BY host ORDER BY lineCount DESC LIMIT 3;"

"$SQLITE" redtv.db "
SELECT COUNT(*) FROM (
  SELECT lower(substr(play_url,9,instr(substr(play_url,9),'/')-1)) AS host
  FROM tb_play_line
  WHERE deleted = 0 AND lower(substr(play_url,1,8)) = 'https://'
    AND instr(substr(play_url,9),'/') > 0
  GROUP BY host);"
```

预期：主机数 `53`；头部三台依次 17,284 / 6,599 / 5,377。

- [ ] **Step 2: 造两份种子库，证明"不带边界条件会误伤"**

```bash
cd C:/tmp/certprobe
cp redtv.db naive.db
cp redtv.db bounded.db

for f in naive.db bounded.db; do
  "$SQLITE" "$f" "INSERT INTO tb_play_line
    (video_id, source_site_id, line_name, episode_index, episode_name, play_url, weight, create_time, update_time, deleted)
    VALUES
    (999999, 1, 'CERT-PROBE', 1, '第1集', 'https://play.hhuus.com.evil/x.mp4', 0, 0, 0, 0),
    (999999, 1, 'CERT-PROBE', 2, '第2集', 'HTTPS://PLAY.HHUUS.COM/probe.mp4', 0, 0, 0, 0),
    (999999, 1, 'CERT-PROBE', 3, '第3集', 'https://play.hhuus.com/deleted-probe.mp4', 0, 0, 0, 1);"
done

P='https://play.hhuus.com'

# 反例：没有 '/' 边界 → a.com 会把 a.com.evil 一起吃掉
"$SQLITE" naive.db "UPDATE tb_play_line SET weight = -100000
WHERE deleted = 0 AND weight <> -100000
  AND lower(substr(play_url, 1, length('$P'))) = '$P';
SELECT 'naive_changes=' || changes();
SELECT 'lookalike_hit=' || COUNT(*) FROM tb_play_line
WHERE play_url = 'https://play.hhuus.com.evil/x.mp4' AND weight = -100000;"
```

预期：`naive_changes=17286`（17284 + 大小写变体 + `.evil`）、`lookalike_hit=1`。这一步故意跑红，证明边界条件不是摆设。

- [ ] **Step 3: 在第二份副本上跑正式 SQL（绿）**

```bash
cd C:/tmp/certprobe
P='https://play.hhuus.com'

"$SQLITE" bounded.db "UPDATE tb_play_line SET weight = -100000, update_time = 0
WHERE deleted = 0 AND weight <> -100000
  AND lower(substr(play_url, 1, length('$P'))) = '$P'
  AND substr(play_url, length('$P') + 1, 1) = '/';
SELECT 'bounded_changes=' || changes();"

"$SQLITE" bounded.db "
SELECT 'lookalike_untouched=' || COUNT(*) FROM tb_play_line
WHERE play_url = 'https://play.hhuus.com.evil/x.mp4' AND weight = 0;
SELECT 'uppercase_hit=' || COUNT(*) FROM tb_play_line
WHERE play_url = 'HTTPS://PLAY.HHUUS.COM/probe.mp4' AND weight = -100000;
SELECT 'deleted_untouched=' || COUNT(*) FROM tb_play_line
WHERE play_url = 'https://play.hhuus.com/deleted-probe.mp4' AND weight = 0;"
```

预期：`bounded_changes=17285`（17284 + 大小写变体）、三条 `_untouched/_hit` 分别为 1 / 1 / 1。

- [ ] **Step 4: 验证回滚只动哨兵**

```bash
cd C:/tmp/certprobe
P='https://play.hhuus.com'

# 先把一条真实线路抬成正权重，回滚后它必须原样保留
"$SQLITE" bounded.db "UPDATE tb_play_line SET weight = 50
WHERE id = (SELECT id FROM tb_play_line
            WHERE deleted = 0
              AND lower(substr(play_url, 1, length('$P'))) = '$P'
              AND weight = -100000 LIMIT 1);"

"$SQLITE" bounded.db "UPDATE tb_play_line SET weight = 0, update_time = 0
WHERE deleted = 0 AND weight <= -100000
  AND lower(substr(play_url, 1, length('$P'))) = '$P'
  AND substr(play_url, length('$P') + 1, 1) = '/';
SELECT 'restored=' || changes();"

"$SQLITE" bounded.db "
SELECT 'kept_positive=' || COUNT(*) FROM tb_play_line WHERE weight = 50;
SELECT 'sentinel_left=' || COUNT(*) FROM tb_play_line WHERE weight <= -100000;"
```

预期：`restored=17284`、`kept_positive=1`、`sentinel_left=0`。

- [ ] **Step 5: 落代码（常量 + DTO + DAO）**

`Entities.kt`：

```kotlin
    companion object {
        const val WEIGHT_DECAY = 25

        /** 证书不可信哨兵：低于任何名次权重与多次失败衰减，恢复时按 <= 该值精确回滚 */
        const val CERT_WEIGHT = -100_000
    }
```

`Daos.kt` DTO 区（放在 `VideoLineStat` 之后）：

```kotlin
/** 证书普查用：一个 HTTPS 主机 + 代表样本 + 线路条数（按条数降序决定本段先探谁） */
data class HostLineRow(
    @ColumnInfo(name = "host")
    val host: String,
    @ColumnInfo(name = "sampleUrl")
    val sampleUrl: String,
    @ColumnInfo(name = "lineCount")
    val lineCount: Int
)
```

`PlayLineDao` 在 `setWeight` 之后追加：

```kotlin
    /** 证书普查用：活线路按 HTTPS 主机归组（主机小写），头部主机优先 */
    @Query("""
        SELECT lower(substr(play_url, 9, instr(substr(play_url, 9), '/') - 1)) AS host,
               MIN(play_url) AS sampleUrl,
               COUNT(*) AS lineCount
        FROM tb_play_line
        WHERE deleted = 0
          AND lower(substr(play_url, 1, 8)) = 'https://'
          AND instr(substr(play_url, 9), '/') > 0
        GROUP BY host
        ORDER BY lineCount DESC
    """)
    suspend fun getHttpsHosts(): List<HostLineRow>

    /** 证书普查降权：整台主机的活线路压到哨兵。prefix 后必须紧跟 '/'，否则 a.com 会误中 a.com.evil */
    @Query("""
        UPDATE tb_play_line SET weight = :weight, update_time = :now
        WHERE deleted = 0
          AND weight <> :weight
          AND lower(substr(play_url, 1, length(:prefix))) = :prefix
          AND substr(play_url, length(:prefix) + 1, 1) = '/'
    """)
    suspend fun setWeightByUrlPrefix(prefix: String, weight: Int, now: Long = System.currentTimeMillis()): Int

    /** 主机恢复可信：只把哨兵行改回采集基线 0，测速得到的正权重一行不碰 */
    @Query("""
        UPDATE tb_play_line SET weight = 0, update_time = :now
        WHERE deleted = 0
          AND weight <= :certWeight
          AND lower(substr(play_url, 1, length(:prefix))) = :prefix
          AND substr(play_url, length(:prefix) + 1, 1) = '/'
    """)
    suspend fun clearCertWeightByUrlPrefix(prefix: String, certWeight: Int, now: Long = System.currentTimeMillis()): Int
```

- [ ] **Step 6: 编译验证 Room 能生成本 SQL**

```bash
./gradlew :app:compileDebugKotlin
```

预期：`BUILD SUCCESSFUL`。若 Room 报列名不匹配，检查 `HostLineRow` 的 `@ColumnInfo` 与 SQL 别名是否一致。

- [ ] **Step 7: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/data/local/Entities.kt app/src/main/java/com/redtv/tv/core/data/local/Daos.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(cert): 主机级证书降权 SQL（哨兵权重 + 前缀边界）"
```

---

### Task 3: `HttpClient.certProbe`

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/util/HttpClient.kt`
- Test: `app/src/test/java/com/redtv/tv/core/util/HttpClientTest.kt`

**Interfaces:**
- Produces: `HttpClient.certProbeClient: OkHttpClient`（internal）、`HttpClient.certProbe(url: String)`。
- Consumes: 现有 `probeClient`。

- [ ] **Step 1: 先加测试**

在 `HttpClientTest` 末尾追加（并补 `import org.junit.Assert.assertFalse`）：

```kotlin
    @Test
    fun `证书普查档四项超时各四秒且不跟重定向`() {
        val client = HttpClient.certProbeClient
        assertEquals(4_000, client.connectTimeoutMillis)
        assertEquals(4_000, client.readTimeoutMillis)
        assertEquals(4_000, client.callTimeoutMillis)
        assertFalse("重定向会把别的主机的证书结论记到这台", client.followRedirects)
        assertFalse("SSL 重定向同理必须关掉", client.followSslRedirects)
    }

    @Test
    fun `证书普查档仍共用同一连接池`() {
        assertEquals(HttpClient.cmsClient.connectionPool, HttpClient.certProbeClient.connectionPool)
        assertEquals(HttpClient.cmsClient.dispatcher, HttpClient.certProbeClient.dispatcher)
    }
```

- [ ] **Step 2: 跑测试确认变红**

```bash
rm -rf app/build/test-results/testDebugUnitTest
./gradlew :app:testDebugUnitTest --tests "com.redtv.tv.core.util.HttpClientTest"
```

预期：编译失败 `Unresolved reference: certProbeClient`。

- [ ] **Step 3: 实现**

在 `speedGet` 之前追加：

```kotlin
    /**
     * 证书普查口径：只验样本 URL 自身主机的证书，4 秒封顶，**不跟任何重定向**——
     * 跟随跳转会把目标主机的证书结论记到本主机头上，恢复/降权都会打错对象。
     */
    internal val certProbeClient by lazy {
        probeClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(4, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    /** 正常返回即视为 TLS 握手成功；失败异常交给 [com.redtv.tv.core.util.CertTrust] 分类 */
    fun certProbe(url: String): Unit =
        certProbeClient.newCall(build(url, userAgent = null, head = true)).execute().close()
```

把私有 `build` 改成带 `head` 参数（默认 false，不影响既有调用）：

```kotlin
    private fun build(url: String, userAgent: String?, head: Boolean = false): Request =
        Request.Builder()
            .url(url)
            .apply { if (userAgent != null) header("User-Agent", userAgent) }
            .apply { if (head) head() else get() }
            .build()
```

- [ ] **Step 4: 跑绿**

```bash
./gradlew :app:testDebugUnitTest --tests "com.redtv.tv.core.util.HttpClientTest"
```

预期：7 tests / 0 failures。

- [ ] **Step 5: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/util/HttpClient.kt app/src/test/java/com/redtv/tv/core/util/HttpClientTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(cert): 证书普查 HTTP 档（HEAD / 4s / 不跟重定向）"
```

---

### Task 4: `CensusCache` + `CertCensus`

**Files:**
- Create: `app/src/main/java/com/redtv/tv/core/spider/CensusCache.kt`
- Create: `app/src/main/java/com/redtv/tv/core/spider/CertCensus.kt`
- Test: `app/src/test/java/com/redtv/tv/core/spider/CensusCacheTest.kt`
- Test: `app/src/test/java/com/redtv/tv/core/spider/CertCensusTest.kt`

**Interfaces:**
- Consumes: `CertTrust.isTrustFailure`、`PlayLineEntity.CERT_WEIGHT`、`PlayLineDao` 三条、`HttpClient.certProbe`、`PlaybackGate.awaitQuiet`、`NetworkMonitor.currentOnline`。
- Produces:
  - `CertCensus(context, database, probe, clock, pause, online)`
  - `CertCensus.Verdict { TRUSTED, UNTRUSTED, UNKNOWN }`、`CertCensus.Record(verdict, atMs)`
  - `suspend fun runInSegment(outOfSegmentBudget: () -> Boolean)`
  - `fun weightFor(url: String): Int`
  - `CensusCache.encode/decode/isFresh`、`httpsHost(url)`

- [ ] **Step 1: 写缓存侧失败测试**

```kotlin
package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CensusCacheTest {

    private val now = 1_000_000_000L

    @Test
    fun `编码解析往返`() {
        val records = mapOf(
            "play.hhuus.com" to CertCensus.Record(CertCensus.Verdict.UNTRUSTED, now),
            "v.x.com" to CertCensus.Record(CertCensus.Verdict.TRUSTED, now - 5),
        )
        assertEquals(records, CensusCache.decode(CensusCache.encode(records)))
    }

    @Test
    fun `主机统一小写`() {
        val decoded = CensusCache.decode(setOf("PLAY.HHUUS.COM|UNTRUSTED|123"))
        assertTrue(decoded.containsKey("play.hhuus.com"))
    }

    @Test
    fun `坏条目被丢弃而不是整份作废`() {
        val decoded = CensusCache.decode(
            setOf(
                "good.com|TRUSTED|$now",
                "缺字段.com",
                "bad.com|MAYBE|$now",
                "time.com|TRUSTED|not-a-number",
                "|TRUSTED|$now",
            )
        )
        assertEquals(setOf("good.com"), decoded.keys)
    }

    @Test
    fun `空缓存解析为空表`() {
        assertTrue(CensusCache.decode(null).isEmpty())
        assertTrue(CensusCache.decode(emptySet()).isEmpty())
    }

    @Test
    fun `三种 verdict 的 TTL 边界`() {
        val trusted = CertCensus.Record(CertCensus.Verdict.TRUSTED, now)
        assertTrue(CensusCache.isFresh(trusted, now + 7L * 24 * 3600_000 - 1))
        assertFalse(CensusCache.isFresh(trusted, now + 7L * 24 * 3600_000))

        val untrusted = CertCensus.Record(CertCensus.Verdict.UNTRUSTED, now)
        assertTrue(CensusCache.isFresh(untrusted, now + 24L * 3600_000 - 1))
        assertFalse(CensusCache.isFresh(untrusted, now + 24L * 3600_000))

        val unknown = CertCensus.Record(CertCensus.Verdict.UNKNOWN, now)
        assertTrue(CensusCache.isFresh(unknown, now + 3600_000 - 1))
        assertFalse(CensusCache.isFresh(unknown, now + 3600_000))
    }

    @Test
    fun `过期记录仍能读回`() {
        val decoded = CensusCache.decode(setOf("bad.com|UNTRUSTED|1"))
        assertEquals(CertCensus.Verdict.UNTRUSTED, decoded.getValue("bad.com").verdict)
        assertFalse(CensusCache.isFresh(decoded.getValue("bad.com"), now))
    }

    @Test
    fun `httpsHost 只认 https 且统一小写`() {
        assertEquals("play.hhuus.com", httpsHost("https://play.hhuus.com/play/x/index.m3u8"))
        assertEquals("play.hhuus.com", httpsHost("HTTPS://PLAY.HHUUS.COM:443/x"))
        assertNull(httpsHost("http://play.hhuus.com/x"))
        assertNull(httpsHost("not-a-url"))
        assertNull(httpsHost(""))
    }
}
```

- [ ] **Step 2: 跑红**

```bash
rm -rf app/build/test-results/testDebugUnitTest
./gradlew :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.CensusCacheTest"
```

预期：编译失败 `Unresolved reference: CensusCache`。

- [ ] **Step 3: 实现缓存与 URL 解析**

```kotlin
package com.redtv.tv.core.spider

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 证书普查缓存的编解码与 TTL。全部是纯函数：普查本体要连网、要写库，只有这一层能在 JVM 里钉死。
 *
 * TTL 只决定「要不要重探」，**过期记录不丢弃**：UNTRUSTED 即使过期也继续按不可信对待，
 * 直到探测把它翻成可信。宁可保守降权，也不因为缓存过期悄悄恢复一条坏线。
 */
internal object CensusCache {

    private const val TRUSTED_TTL_MS = 7L * 24 * 60 * 60 * 1000
    private const val UNTRUSTED_TTL_MS = 24L * 60 * 60 * 1000
    private const val UNKNOWN_TTL_MS = 60L * 60 * 1000

    fun encode(records: Map<String, CertCensus.Record>): Set<String> =
        records.mapTo(LinkedHashSet()) { (host, record) ->
            "${host.lowercase()}|${record.verdict.name}|${record.atMs}"
        }

    fun decode(raw: Set<String>?): Map<String, CertCensus.Record> {
        if (raw.isNullOrEmpty()) return emptyMap()
        val out = LinkedHashMap<String, CertCensus.Record>()
        for (line in raw) {
            val parts = line.split('|')
            if (parts.size != 3) continue
            val host = parts[0].trim().lowercase()
            if (host.isEmpty()) continue
            val verdict = runCatching { CertCensus.Verdict.valueOf(parts[1]) }.getOrNull() ?: continue
            val atMs = parts[2].toLongOrNull() ?: continue
            out[host] = CertCensus.Record(verdict, atMs)
        }
        return out
    }

    fun isFresh(record: CertCensus.Record, nowMs: Long): Boolean {
        val age = nowMs - record.atMs
        return age >= 0 && age < ttlMs(record.verdict)
    }

    private fun ttlMs(verdict: CertCensus.Verdict): Long = when (verdict) {
        CertCensus.Verdict.TRUSTED -> TRUSTED_TTL_MS
        CertCensus.Verdict.UNTRUSTED -> UNTRUSTED_TTL_MS
        CertCensus.Verdict.UNKNOWN -> UNKNOWN_TTL_MS
    }
}

/** URL → 小写主机；非 https 或解析不出一律 null（这些线路按采集基线 weight=0 处理） */
internal fun httpsHost(url: String): String? =
    url.trim().toHttpUrlOrNull()?.takeIf { it.isHttps }?.host.lowercase()
```

- [ ] **Step 4: 跑绿**

```bash
./gradlew :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.CensusCacheTest"
```

预期：7 tests / 0 failures。

- [ ] **Step 5: 写普查侧失败测试**

```kotlin
package com.redtv.tv.core.spider

import android.content.Context
import android.content.SharedPreferences
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.HostLineRow
import com.redtv.tv.core.data.local.PlayLineDao
import com.redtv.tv.core.data.local.PlayLineEntity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import java.security.cert.CertPathValidatorException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CertCensusTest {

    private val context = mockk<Context>(relaxed = true)
    private val prefs = mockk<SharedPreferences>(relaxed = true)
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    private val dao = mockk<PlayLineDao>(relaxed = true)
    private val database = mockk<AppDatabase>()

    private var stored: MutableSet<String> = mutableSetOf()
    private var nowMs = 1_000_000_000L

    @Before
    fun setUp() {
        every { context.getSharedPreferences(any(), any()) } returns prefs
        every { prefs.getStringSet(any(), any()) } answers { stored }
        every { prefs.edit() } returns editor
        every { editor.putStringSet(any(), any()) } answers {
            @Suppress("UNCHECKED_CAST")
            stored = LinkedHashSet(secondArg<Set<String>>())
            editor
        }
        every { editor.apply() } returns Unit

        every { database.playLineDao() } returns dao
        coEvery { dao.getHttpsHosts() } returns emptyList()
        coEvery { dao.setWeightByUrlPrefix(any(), any(), any()) } returns 1
        coEvery { dao.clearCertWeightByUrlPrefix(any(), any(), any()) } returns 1
    }

    private fun census(
        probe: (String) -> Unit = {},
        online: Boolean = true,
        pause: suspend (Long) -> Unit = {},
    ) = CertCensus(
        context = context,
        database = { database },
        probe = probe,
        clock = { nowMs },
        pause = pause,
        online = { online },
    )

    private fun certFailure(): Exception =
        SSLHandshakeException("handshake").also {
            it.initCause(CertPathValidatorException("Trust anchor for certification path not found."))
        }

    @Test
    fun `离线不探测也不读写缓存`() = runTest {
        var probed = 0
        census(online = false, probe = { probed++ }).runInSegment { false }

        assertEquals(0, probed)
        coVerify(exactly = 0) { dao.getHttpsHosts() }
        assertTrue(stored.isEmpty())
    }

    @Test
    fun `证书不可信按主机整段降权并落缓存`() = runTest {
        coEvery { dao.getHttpsHosts() } returns
            listOf(HostLineRow("play.hhuus.com", "https://play.hhuus.com/x.m3u8", 10))

        census(probe = { throw certFailure() }).runInSegment { false }

        coVerify { dao.setWeightByUrlPrefix("https://play.hhuus.com", PlayLineEntity.CERT_WEIGHT, any()) }
        coVerify(exactly = 0) { dao.clearCertWeightByUrlPrefix(any(), any(), any()) }
        assertTrue(stored.single().startsWith("play.hhuus.com|UNTRUSTED|"))
    }

    @Test
    fun `连接被重置只记未知态不动库`() = runTest {
        coEvery { dao.getHttpsHosts() } returns listOf(HostLineRow("v.x.com", "https://v.x.com/x.m3u8", 3))

        census(probe = { throw SSLHandshakeException("SSL handshake aborted: Connection reset by peer") })
            .runInSegment { false }

        coVerify(exactly = 0) { dao.setWeightByUrlPrefix(any(), any(), any()) }
        coVerify(exactly = 0) { dao.clearCertWeightByUrlPrefix(any(), any(), any()) }
        assertTrue(stored.single().startsWith("v.x.com|UNKNOWN|"))
    }

    @Test
    fun `主机恢复可信时只回滚哨兵`() = runTest {
        stored = mutableSetOf("v.x.com|UNTRUSTED|${nowMs - 25L * 3600_000}")
        coEvery { dao.getHttpsHosts() } returns listOf(HostLineRow("v.x.com", "https://v.x.com/x", 3))

        census().runInSegment { false }

        coVerify { dao.clearCertWeightByUrlPrefix("https://v.x.com", PlayLineEntity.CERT_WEIGHT, any()) }
        assertEquals("TRUSTED", stored.single().split('|')[1])
    }

    @Test
    fun `新鲜缓存跳过网络`() = runTest {
        stored = mutableSetOf("v.x.com|TRUSTED|$nowMs")
        coEvery { dao.getHttpsHosts() } returns listOf(HostLineRow("v.x.com", "https://v.x.com/x", 3))
        var probed = 0

        census(probe = { probed++ }).runInSegment { false }

        assertEquals(0, probed)
        coVerify(exactly = 0) { dao.setWeightByUrlPrefix(any(), any(), any()) }
    }

    @Test
    fun `每段最多探十二台`() = runTest {
        coEvery { dao.getHttpsHosts() } returns
            (1..20).map { HostLineRow("h$it.com", "https://h$it.com/x", 1) }
        var probed = 0

        census(probe = { probed++ }).runInSegment { false }

        assertEquals(CertCensus.MAX_HOSTS_PER_SEGMENT, probed)
    }

    @Test
    fun `普查用时封顶三十秒`() = runTest {
        coEvery { dao.getHttpsHosts() } returns
            (1..20).map { HostLineRow("h$it.com", "https://h$it.com/x", 1) }
        var probed = 0

        census(probe = { probed++ }, pause = { nowMs += 31_000 }).runInSegment { false }

        assertEquals(1, probed)
    }

    @Test
    fun `段预算耗尽时一台都不探`() = runTest {
        coEvery { dao.getHttpsHosts() } returns
            listOf(HostLineRow("a.com", "https://a.com/x", 1), HostLineRow("b.com", "https://b.com/x", 1))
        var probed = 0

        census(probe = { probed++ }).runInSegment { true }

        assertEquals(0, probed)
    }

    @Test
    fun `缓存里的不可信主机每段先应用`() = runTest {
        stored = mutableSetOf("bad.com|UNTRUSTED|$nowMs")

        census().runInSegment { false }

        coVerify { dao.setWeightByUrlPrefix("https://bad.com", PlayLineEntity.CERT_WEIGHT, any()) }
    }

    @Test
    fun `读主机列表失败不把异常抛给采集`() = runTest {
        coEvery { dao.getHttpsHosts() } throws IOException("db down")

        census().runInSegment { false }   // 不抛即通过
    }

    @Test
    fun `weightFor 按缓存给新线路定权`() {
        stored = mutableSetOf("bad.com|UNTRUSTED|$nowMs")
        val c = census()

        assertEquals(PlayLineEntity.CERT_WEIGHT, c.weightFor("https://bad.com/1.m3u8"))
        assertEquals(0, c.weightFor("https://good.com/1.m3u8"))
        assertEquals(0, c.weightFor("http://bad.com/1.m3u8"))
        assertEquals(0, c.weightFor("not-a-url"))
    }
}
```

- [ ] **Step 6: 跑红**

```bash
rm -rf app/build/test-results/testDebugUnitTest
./gradlew :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.CertCensusTest"
```

预期：编译失败 `Unresolved reference: CertCensus`。

- [ ] **Step 7: 实现 `CertCensus`**

```kotlin
package com.redtv.tv.core.spider

import android.content.Context
import android.util.Log
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.PlayLineEntity
import com.redtv.tv.core.util.CertTrust
import com.redtv.tv.core.util.HttpClient
import com.redtv.tv.core.util.LogSafe
import com.redtv.tv.core.util.NetworkMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * 证书普查（CERT-PROBE）。
 *
 * 5.4 万条线路只分布在 53 台 HTTPS 主机上，所以单位是主机而不是线路：每段最多探 12 台、
 * 最多花 30 秒，约 5 段铺完。判坏的主机压到 [PlayLineEntity.CERT_WEIGHT]，
 * **不删行、不判死**；主机恢复可信时只回滚哨兵，不碰测速正权重。
 *
 * 任何非取消异常都在本类内部收口——普查只是给采集加一道旁路，不许把整轮采集带崩。
 */
class CertCensus(
    private val context: Context,
    private val database: () -> AppDatabase,
    private val probe: (String) -> Unit = { HttpClient.certProbe(it) },
    private val clock: () -> Long = System::currentTimeMillis,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    /** 单测注入口：NetworkMonitor 在 JVM 未初始化时恒 true，离线分支只能靠注入验证 */
    private val online: () -> Boolean = { NetworkMonitor.currentOnline() },
) {

    enum class Verdict { TRUSTED, UNTRUSTED, UNKNOWN }

    data class Record(val verdict: Verdict, val atMs: Long)

    private val db by lazy { database() }

    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    /** 段内内存快照：同一段的采集按它给新线路定权，不必每条线路都读 prefs */
    @Volatile
    private var snapshot: Map<String, Record> = emptyMap()

    @Volatile
    private var loaded = false

    /**
     * 每段开跑时调一次（段预算建立之后、源循环之前）。
     * [outOfSegmentBudget] 与内部 30 秒预算任一触顶就收手，刷新点之间不会越过段边界。
     */
    suspend fun runInSegment(outOfSegmentBudget: () -> Boolean) {
        if (!online()) {
            Log.i(TAG, "离线，跳过证书普查")
            return
        }
        val startedAt = clock()
        val outOfBudget = { outOfSegmentBudget() || clock() - startedAt >= BUDGET_MS }

        var records = loadRecords()
        snapshot = records
        loaded = true

        // 先应用缓存：上一段新采进来的是 weight=0，这里按已判坏的主机补成哨兵（幂等）
        records.filterValues { it.verdict == Verdict.UNTRUSTED }.keys.forEach { host ->
            applyUntrusted(host)
        }

        val hosts = try {
            db.playLineDao().getHttpsHosts()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "读 HTTPS 主机列表失败: ${LogSafe.message(e.message)}")
            return
        }

        var probed = 0
        var trusted = 0
        var untrusted = 0
        var unknown = 0
        for (row in hosts) {
            if (probed >= MAX_HOSTS_PER_SEGMENT || outOfBudget()) break
            val host = row.host.lowercase()
            val cached = records[host]
            if (cached != null && CensusCache.isFresh(cached, clock())) continue

            PlaybackGate.awaitQuiet()
            if (outOfBudget()) break

            val verdict = try {
                probe(row.sampleUrl)
                Verdict.TRUSTED
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (CertTrust.isTrustFailure(e)) Verdict.UNTRUSTED else Verdict.UNKNOWN
            }
            records = records + (host to Record(verdict, clock()))
            snapshot = records
            saveRecords(records)
            when (verdict) {
                Verdict.TRUSTED -> { applyTrusted(host); trusted++ }
                Verdict.UNTRUSTED -> { applyUntrusted(host); untrusted++ }
                Verdict.UNKNOWN -> unknown++
            }
            probed++
            pause(PROBE_GAP_MS)
        }
        Log.i(
            TAG,
            "证书普查：探测 $probed 台（可信 $trusted / 不可信 $untrusted / 未知 $unknown），" +
                "用时 ${clock() - startedAt}ms，缓存 ${records.size} 台"
        )
    }

    /** 新采线路的初始权重：缓存里判坏的主机直接写哨兵，其余保持采集基线 0 */
    fun weightFor(url: String): Int {
        val host = httpsHost(url) ?: return 0
        return if (cached()[host]?.verdict == Verdict.UNTRUSTED) PlayLineEntity.CERT_WEIGHT else 0
    }

    private fun cached(): Map<String, Record> {
        if (!loaded) {
            snapshot = loadRecords()
            loaded = true
        }
        return snapshot
    }

    private suspend fun applyUntrusted(host: String) {
        val changed = guard(0, "降权 $host") {
            db.playLineDao().setWeightByUrlPrefix("https://$host", PlayLineEntity.CERT_WEIGHT)
        }
        if (changed > 0) Log.w(TAG, "证书不可信，降权 $changed 条: $host")
    }

    private suspend fun applyTrusted(host: String) {
        val restored = guard(0, "回滚 $host") {
            db.playLineDao().clearCertWeightByUrlPrefix("https://$host", PlayLineEntity.CERT_WEIGHT)
        }
        if (restored > 0) Log.i(TAG, "主机恢复可信，释放 $restored 条: $host")
    }

    private suspend fun <T> guard(fallback: T, what: String, block: suspend () -> T): T =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$what 失败: ${LogSafe.message(e.message)}")
            fallback
        }

    private fun loadRecords(): Map<String, Record> = try {
        CensusCache.decode(prefs.getStringSet(KEY_ENTRIES, null))
    } catch (e: Exception) {
        Log.w(TAG, "证书缓存读取失败: ${LogSafe.message(e.message)}")
        emptyMap()
    }

    private fun saveRecords(records: Map<String, Record>) {
        try {
            prefs.edit().putStringSet(KEY_ENTRIES, CensusCache.encode(records)).apply()
        } catch (e: Exception) {
            Log.w(TAG, "证书缓存写入失败: ${LogSafe.message(e.message)}")
        }
    }

    companion object {
        const val TAG = "CertCensus"
        const val PREFS = "cert_census"
        const val KEY_ENTRIES = "entries"

        /** 每段最多探 12 台：53 台约 5 段铺完 */
        const val MAX_HOSTS_PER_SEGMENT = 12

        /** 每段普查最多花 30 秒，不跟采集正文抢预算 */
        const val BUDGET_MS = 30_000L

        const val PROBE_GAP_MS = 200L
    }
}
```

- [ ] **Step 8: 跑绿（两个文件一起）**

```bash
./gradlew :app:testDebugUnitTest \
  --tests "com.redtv.tv.core.spider.CensusCacheTest" \
  --tests "com.redtv.tv.core.spider.CertCensusTest"
```

预期：18 tests / 0 failures。

- [ ] **Step 9: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/spider/CensusCache.kt \
        app/src/main/java/com/redtv/tv/core/spider/CertCensus.kt \
        app/src/test/java/com/redtv/tv/core/spider/CensusCacheTest.kt \
        app/src/test/java/com/redtv/tv/core/spider/CertCensusTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(cert): 主机级证书普查（三态缓存 + 每段 12 台/30 秒）"
```

---

### Task 5: 测速识别证书不可信

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/player/LineSpeedTester.kt`
- Test: `app/src/test/java/com/redtv/tv/core/player/LineSpeedTest.kt`

**Interfaces:**
- Consumes: `CertTrust.isTrustFailure`、`PlayLineEntity.CERT_WEIGHT`。
- Produces: `SpeedSample(lineKey, bytes, elapsedMs, certRejected = false)`；`rank`/`weights` 新语义。

- [ ] **Step 1: 追加失败测试**

在 `LineSpeedTest` 中补 import：

```kotlin
import com.redtv.tv.core.data.local.PlayLineEntity
import java.security.cert.CertPathValidatorException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertFalse
```

追加用例：

```kotlin
    @Test
    fun `证书不可信的线路排最后，哪怕字节更多`() {
        val ranked = LineSpeed.rank(
            listOf(
                SpeedSample("证书坏", LineSpeed.MAX_BYTES, 300, certRejected = true),
                SpeedSample("死线", 0, 0),
                SpeedSample("活线", 2 * 1024, 2900),
            )
        )
        assertEquals(listOf("活线", "死线", "证书坏"), ranked.map { it.lineKey })
    }

    @Test
    fun `证书样本权重写哨兵且不打乱其余名次`() {
        val ranked = LineSpeed.rank(
            listOf(
                SpeedSample("fast", LineSpeed.MAX_BYTES, 500),
                SpeedSample("slow", LineSpeed.MAX_BYTES, 1000),
                SpeedSample("cert", LineSpeed.MAX_BYTES, 100, certRejected = true),
            )
        )
        val weights = LineSpeed.weights(ranked)
        assertEquals(100, weights["fast"])
        assertEquals(90, weights["slow"])
        assertEquals(PlayLineEntity.CERT_WEIGHT, weights["cert"])
    }

    @Test
    fun `哨兵低于死线，恢复时不会误伤死线权重`() {
        assertTrue(PlayLineEntity.CERT_WEIGHT < LineSpeed.DEAD_WEIGHT)
    }

    @Test
    fun `下载抛 Trust anchor 异常时标成证书不可信`() {
        every { HttpClient.speedGet(any()) } throws SSLHandshakeException("handshake").also {
            it.initCause(CertPathValidatorException("Trust anchor for certification path not found."))
        }

        val measured = LineSpeedTester().measureOne(
            candidate = LineCandidateDto("cert", "https://v.x.com/seg.ts"),
            resolveSource = { it }
        )

        assertTrue(measured.certRejected)
        assertEquals(0L, measured.bytes)
    }

    @Test
    fun `Connection reset 不算证书不可信`() {
        every { HttpClient.speedGet(any()) } throws
            SSLHandshakeException("SSL handshake aborted: Connection reset by peer")

        val measured = LineSpeedTester().measureOne(
            candidate = LineCandidateDto("reset", "https://v.x.com/seg.ts"),
            resolveSource = { it }
        )

        assertFalse(measured.certRejected)
        assertEquals(0L, measured.bytes)
    }

    @Test
    fun `解析阶段抛证书异常也标成证书不可信`() {
        val measured = LineSpeedTester().measureOne(
            candidate = LineCandidateDto("cert", "https://v.x.com/index.m3u8"),
            resolveSource = { throw CertPathValidatorException("Trust anchor for certification path not found.") }
        )

        assertTrue(measured.certRejected)
        assertEquals(0L, measured.elapsedMs)
    }
```

- [ ] **Step 2: 跑红**

```bash
rm -rf app/build/test-results/testDebugUnitTest
./gradlew :app:testDebugUnitTest --tests "com.redtv.tv.core.player.LineSpeedTest"
```

预期：编译失败（`certRejected` 不存在）。

- [ ] **Step 3: 实现**

`SpeedSample` 改为：

```kotlin
/** 一条线路的一次测速样本：[bytes] 是在 [elapsedMs] 内实际收到的字节数；[certRejected] 表示证书链不可信 */
data class SpeedSample(
    val lineKey: String,
    val bytes: Long,
    val elapsedMs: Long,
    val certRejected: Boolean = false,
) {
    /** 整型够用（最快也就几 MB/s），比较时也不受浮点误差影响 */
    val bytesPerSec: Long get() = if (elapsedMs <= 0L) 0L else bytes * 1000 / elapsedMs
}
```

`rank` / `weights`：

```kotlin
    /** 由快到慢：证书不可信的排最后（哪怕字节更多），其次 0 字节，再按速率 */
    fun rank(samples: List<SpeedSample>): List<SpeedSample> =
        samples.sortedWith(
            compareByDescending<SpeedSample> { !it.certRejected }
                .thenByDescending { it.bytes > 0 }
                .thenByDescending { it.bytesPerSec }
                .thenByDescending { it.bytes }
        )

    fun weights(ranked: List<SpeedSample>): Map<String, Int> = ranked.mapIndexed { index, sample ->
        sample.lineKey to when {
            sample.certRejected -> PlayLineEntity.CERT_WEIGHT
            sample.bytes <= 0L -> DEAD_WEIGHT
            else -> maxOf(MIN_ALIVE_WEIGHT, WIN_WEIGHT - index * RANK_STEP)
        }
    }.toMap()
```

`measureOne`：

```kotlin
    internal fun measureOne(
        candidate: LineCandidateDto,
        clock: () -> Long = System::nanoTime,
        resolveSource: (String) -> String = { byteSource(it) }
    ): SpeedSample {
        // 先解析再起表：多码率线路要读主表和子表才拿得到分片地址，那两次连接的耗时不是"下载用时"，
        // 算进来会让需要多解析一层的线路被系统性压低。解析失败就是没测成，0 字节 / 0ms。
        val url = try {
            resolveSource(candidate.playUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(LineSpeed.TAG, "测速解析地址失败，按 0 字节计: ${candidate.lineKey} ${LogSafe.message(e.message)}")
            return SpeedSample(candidate.lineKey, 0L, 0L, CertTrust.isTrustFailure(e))
        }
        val startNs = clock()
        var certRejected = false
        val bytes = try {
            download(url, clock)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            certRejected = CertTrust.isTrustFailure(e)
            Log.w(LineSpeed.TAG, "测速异常，按 0 字节计: ${candidate.lineKey} ${LogSafe.message(e.message)}")
            0L
        }
        return SpeedSample(candidate.lineKey, bytes, (clock() - startNs) / 1_000_000L, certRejected)
    }
```

补 import：

```kotlin
import com.redtv.tv.core.data.local.PlayLineEntity
import com.redtv.tv.core.util.CertTrust
import kotlinx.coroutines.CancellationException
```

- [ ] **Step 4: 跑绿**

```bash
./gradlew :app:testDebugUnitTest --tests "com.redtv.tv.core.player.LineSpeedTest"
```

预期：18 tests / 0 failures（原 12 + 新 6）。

- [ ] **Step 5: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/player/LineSpeedTester.kt app/src/test/java/com/redtv/tv/core/player/LineSpeedTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(player): 测速识别证书不可信线路并写哨兵权重"
```

---

### Task 6: 采集接线（段首普查 + 新线初始权重）

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt:25-38`（构造）、`:91-94`（段首）、`:602`（insert 权重）
- Test: `app/src/test/java/com/redtv/tv/core/spider/CollectorServiceCensusOrderTest.kt`

**Interfaces:**
- Consumes: `CertCensus.runInSegment` / `weightFor`。
- Produces: `CollectorService(context, fetcher, certCensus, databaseProvider)`——**新参数必须在 `databaseProvider` 之前**，否则既有 `CollectorService(ctx, fetcher) { db }` 的尾随 lambda 会绑错参数。

- [ ] **Step 1: 写失败测试**

```kotlin
package com.redtv.tv.core.spider

import android.content.Context
import android.content.SharedPreferences
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.SourceSiteDao
import com.redtv.tv.core.data.local.SourceSiteEntity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 普查必须真的挂在采集链上：段预算建立后、源循环之前跑一次，且它挂了也不能把整轮带崩。
 */
class CollectorServiceCensusOrderTest {

    private val siteDao = mockk<SourceSiteDao>()

    private fun context(): Context {
        val prefs = mockk<SharedPreferences>(relaxed = true)
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { prefs.getString(any(), any()) } returns null
        every { prefs.edit() } returns editor
        every { editor.remove(any()) } returns editor

        return mockk<Context>(relaxed = true).also {
            every { it.getSharedPreferences(any(), any()) } returns prefs
        }
    }

    @Test
    fun `段首先普查再进源循环`() = runTest {
        // 地址不合规的源：不进网络，只留一条 BadAddress 结论，便于观察"源循环确实跑到了"
        val site = SourceSiteEntity(id = 1, name = "坏地址源", apiUrl = "not-a-url")
        coEvery { siteDao.getAllActive() } returns listOf(site)

        val database = mockk<AppDatabase>()
        every { database.sourceSiteDao() } returns siteDao

        val census = mockk<CertCensus>(relaxed = true)
        val fetcher = mockk<CmsFetcher>()

        val result = CollectorService(context(), fetcher, census) { database }.collectAll()

        coVerifyOrder {
            siteDao.getAllActive()
            census.runInSegment(any())
        }
        coVerify(exactly = 0) { fetcher.categories(any()) }
        assertTrue(result.siteOutcomes.single().failures.single() is SiteFailure.BadAddress)
        assertEquals(0, result.scanned)
    }
}
```

- [ ] **Step 2: 跑红**

```bash
rm -rf app/build/test-results/testDebugUnitTest
./gradlew :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.CollectorServiceCensusOrderTest"
```

预期：编译失败（构造参数不匹配）。

- [ ] **Step 3: 接线**

构造与字段：

```kotlin
class CollectorService(
    private val context: Context,
    private val fetcher: CmsFetcher = CmsFetcher(),
    /** 证书普查注入口：生产按需现建。**必须放在 databaseProvider 之前**，否则调用方的尾随 lambda 会绑到这里 */
    private val certCensus: CertCensus? = null,
    /** 单测注入口：生产恒走 [AppDatabase.getDatabase] */
    private val databaseProvider: () -> AppDatabase = { AppDatabase.getDatabase(context) }
) {
    private val db by lazy { databaseProvider() }

    private val census: CertCensus by lazy { certCensus ?: CertCensus(context) { db } }
```

`collectAllOnce()` 里 `outOfBudget` 定义之后、`for (site in sites)` 之前：

```kotlin
        // 证书普查按主机跑（库内 5.4 万条线路只在 53 台主机上）：每段最多 12 台 / 30 秒，
        // 放在源循环之前，让本段新采的线路也能按刚判坏的主机直接定权
        census.runInSegment(outOfBudget)
```

`insertPlayLines` 的 `PlayLineEntity(...)`：

```kotlin
                            weight = census.weightFor(ep.url)
```

- [ ] **Step 4: 跑绿 + 回归既有采集测试**

```bash
./gradlew :app:testDebugUnitTest \
  --tests "com.redtv.tv.core.spider.CollectorServiceCensusOrderTest" \
  --tests "com.redtv.tv.core.spider.CollectorServicePlayableLineTest"
```

预期：1 + 11 tests / 0 failures（既有夹具的尾随 lambda 继续绑到 `databaseProvider`）。

- [ ] **Step 5: 自查接线点**

```bash
grep -n "census.runInSegment\|census.weightFor\|private val certCensus" app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt
```

预期：恰好 3 处，且 `runInSegment` 位于 `collectAllOnce` 内、源循环之前。

- [ ] **Step 6: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt \
        app/src/test/java/com/redtv/tv/core/spider/CollectorServiceCensusOrderTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(spider): 采集段首执行证书普查并按缓存定新线权重"
```

---

### Task 7: 播放失败链传递证书判据

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/data/LocalRepository.kt:403-417`
- Modify: `app/src/main/java/com/redtv/tv/feature/player/PlayerViewModel.kt:168-182, 245-250`
- Modify: `app/src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt:229-237, 343-346`
- Test: `app/src/test/java/com/redtv/tv/core/data/ReportLineFailTest.kt`
- Test: `app/src/test/java/com/redtv/tv/feature/player/PlayerViewModelTest.kt`

**Interfaces:**
- Produces:
  - `LocalRepository.reportLineFail(videoId, lineKey, certRejected: Boolean = false)`
  - `PlayerViewModel.onPlaybackFailed(resumeSec: Int, certRejected: Boolean = false)`
  - `PlayerScreen.failLine(reason, resumeSec, cause: Throwable? = null)`

- [ ] **Step 1: 写 Repository 失败测试**

```kotlin
package com.redtv.tv.core.data

import android.content.Context
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.PlayLineDao
import com.redtv.tv.core.data.local.PlayLineEntity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 证书失败必须写绝对值哨兵；普通失败保持原来的递减口径 */
class ReportLineFailTest {

    private val dao = mockk<PlayLineDao>(relaxed = true)
    private val database = mockk<AppDatabase>()

    @Before
    fun setUp() {
        every { database.playLineDao() } returns dao
        mockkObject(AppDatabase.Companion)
        every { AppDatabase.getDatabase(any()) } returns database
    }

    @After
    fun tearDown() {
        unmockkObject(AppDatabase.Companion)
    }

    private fun repo() = LocalRepository(mockk<Context>(relaxed = true))

    @Test
    fun `证书失败写绝对哨兵不叠加衰减`() = runTest {
        coEvery { dao.setWeight(any(), any(), any(), any(), any()) } returns 1

        val result = repo().reportLineFail(100, "3#线路C", certRejected = true)

        assertTrue(result.isSuccess)
        coVerify { dao.setWeight(100, 3L, "线路C", PlayLineEntity.CERT_WEIGHT, any()) }
        coVerify(exactly = 0) { dao.updateWeight(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `普通失败仍按 WEIGHT_DECAY 递减`() = runTest {
        coEvery { dao.updateWeight(any(), any(), any(), any(), any()) } returns 1

        val result = repo().reportLineFail(100, "3#线路C")

        assertTrue(result.isSuccess)
        coVerify { dao.updateWeight(100, 3L, "线路C", -PlayLineEntity.WEIGHT_DECAY, any()) }
        coVerify(exactly = 0) { dao.setWeight(any(), any(), any(), any(), any()) }
    }
}
```

- [ ] **Step 2: 跑红**

```bash
rm -rf app/build/test-results/testDebugUnitTest
./gradlew :app:testDebugUnitTest --tests "com.redtv.tv.core.data.ReportLineFailTest"
```

预期：编译失败（`certRejected` 参数不存在）。

- [ ] **Step 3: 改 `LocalRepository`**

```kotlin
    suspend fun reportLineFail(videoId: Long, lineKey: String, certRejected: Boolean = false): Result<Unit> =
        ioResult("reportLineFail") {
            val parsed = LineKey.parse(lineKey)
            if (parsed == null) {
                Log.w(TAG, "线路 key 非法，跳过降权: $lineKey")
            } else {
                val (siteId, lineName) = parsed
                if (certRejected) {
                    // 证书不可信是"这台主机当前所有人都不该走"，写绝对值才能盖掉此前测速给的名次；
                    // 下次测速/恢复探测会重新给分
                    db.playLineDao().setWeight(
                        videoId = videoId,
                        siteId = siteId,
                        lineName = lineName,
                        weight = PlayLineEntity.CERT_WEIGHT
                    )
                } else {
                    db.playLineDao().updateWeight(
                        videoId = videoId,
                        siteId = siteId,
                        lineName = lineName,
                        delta = -PlayLineEntity.WEIGHT_DECAY
                    )
                }
            }
            Unit
        }
```

- [ ] **Step 4: 跑绿**

```bash
./gradlew :app:testDebugUnitTest --tests "com.redtv.tv.core.data.ReportLineFailTest"
```

预期：2 tests / 0 failures。

- [ ] **Step 5: 加 ViewModel 测试**

在 `PlayerViewModelTest` 末尾追加：

```kotlin
    @Test
    fun `证书失败按证书口径上报`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("https://a/1.m3u8", "1#线路A"))
        coEvery { repo.reportLineFail(any(), any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        vm.onPlaybackFailed(resumeSec = 250, certRejected = true)
        advanceUntilIdle()

        assertEquals("1#线路A", vm.uiState.value.lineKey)
        coVerify(timeout = 3_000) { repo.reportLineFail(100, "2#线路B", true) }
    }

    @Test
    fun `普通播放失败显式按非证书上报`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("https://a/1.m3u8", "1#线路A"))
        coEvery { repo.reportLineFail(any(), any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        vm.onPlaybackFailed(resumeSec = 250)
        advanceUntilIdle()

        coVerify(timeout = 3_000) { repo.reportLineFail(100, "2#线路B", false) }
    }
```

- [ ] **Step 6: 跑红**

```bash
rm -rf app/build/test-results/testDebugUnitTest
./gradlew :app:testDebugUnitTest --tests "com.redtv.tv.feature.player.PlayerViewModelTest"
```

预期：编译失败（`onPlaybackFailed` 没有 `certRejected` / 3 参 `reportLineFail` 不存在——若只报后者，说明 Repository 已改，属正常）。

- [ ] **Step 7: 改 ViewModel + Screen**

`PlayerViewModel`：

```kotlin
    /** 播放器报错 / 黑屏超时回调：自动切换到下一条线路续播；断网时逐条换线必然全败，直接报网络错误 */
    fun onPlaybackFailed(resumeSec: Int, certRejected: Boolean = false) {
        ...
        switchToNextLine(s.episodeIndex, resumeSec, certRejected)
    }

    /** 标记当前线路失败并上报后端降权，切到下一条可用线路；全部试完返回 false */
    private fun switchToNextLine(episodeIndex: Int, resumeSec: Int, certRejected: Boolean = false): Boolean {
        val s = _uiState.value
        val failed = s.lineKey
        if (failed != null) {
            failedLines += failed
            reportScope.launch { repository.reportLineFail(s.videoId, failed, certRejected) }
        }
        ...
```

`playOnCurrentLine` 的失败分支保持 `switchToNextLine(episodeIndex, resumeSec)`（默认 false），不改。

`PlayerScreen`：

```kotlin
    fun failLine(reason: String, resumeSec: Int, cause: Throwable? = null): Boolean {
        if (!shouldAbandonLine(player.playbackState == Player.STATE_READY, player.isPlaying)) {
            Log.i(STALL_TAG, "判死复核：线路已在播放，忽略换线[$reason]")
            return false
        }
        Log.w(STALL_TAG, "触发换线: [$reason] 续播点${resumeSec}s")
        viewModel.onPlaybackFailed(resumeSec, CertTrust.isTrustFailure(cause))
        return true
    }
```

`onPlayerError`：

```kotlin
            override fun onPlayerError(error: PlaybackException) {
                // 报错后 currentPosition 可能是 TIME_UNSET；不夹一下，/1000 再 toInt() 会翻成正的 1511828489，续播点直接甩到片尾
                failLine(
                    "播放器报错 ${error.errorCodeName}",
                    (player.currentPosition.coerceAtLeast(0L) / 1000).toInt(),
                    error.cause
                )
            }
```

补 import `com.redtv.tv.core.util.CertTrust`。

- [ ] **Step 8: 跑绿（含既有 12 处桩的兼容验证）**

```bash
./gradlew :app:testDebugUnitTest --tests "com.redtv.tv.feature.player.PlayerViewModelTest"
```

预期：既有全部用例 + 新增 2 条全绿。**若既有 `coEvery/coVerify { reportLineFail(any(), any()) }` 因默认参数展开而匹配不上，先停下报告（不要顺手改 12 处桩），按下面兜底**：把 `LocalRepository` 改成「2 参重载委托 3 参无默认值」，VM 普通失败调 2 参、证书失败调 3 参。

- [ ] **Step 9: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/data/LocalRepository.kt \
        app/src/main/java/com/redtv/tv/feature/player/PlayerViewModel.kt \
        app/src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt \
        app/src/test/java/com/redtv/tv/core/data/ReportLineFailTest.kt \
        app/src/test/java/com/redtv/tv/feature/player/PlayerViewModelTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(player): 播放失败链把证书判据带到降权上报"
```

---

### Task 8: 门禁与收口

**Files:** 无新增；只跑验证。

- [ ] **Step 1: 全量 JVM 单测**

```bash
rm -rf app/build/test-results/testDebugUnitTest
./gradlew :app:testDebugUnitTest
```

预期：`706 + 新增` tests / 0 failures / 0 errors（新增：CertTrust 7 + CensusCache 7 + CertCensus 11 + HttpClient 2 + LineSpeed 6 + CollectorServiceCensusOrder 1 + ReportLineFail 2 + PlayerViewModel 2 = 38 → **744**）。实际数以 `app/build/test-results/testDebugUnitTest/*.xml` 合计为准。

- [ ] **Step 2: lint**

```bash
./gradlew :app:lintRelease
```

预期：error = 0。warning 数当场记录，不设基线、不为清零去动。

- [ ] **Step 3: 出包冒烟**

```bash
./gradlew :app:assembleRelease
ls -l app/build/outputs/apk/release/
```

预期：APK 产出。**不 bump 版本、不打 tag、不归档交付包、不装机**——交付与设备轮等用户另裁。

- [ ] **Step 4: 结构自查**

```bash
git status --short
grep -rn "CERT_WEIGHT\|isTrustFailure\|getHttpsHosts" app/src/main/java | sort
```

预期：改动只落在本计划列出的 8 个生产文件；没有版本号/bump/tag 变化；`CERT_WEIGHT` 仅出现在 Entities / LineSpeed / LocalRepository / CertCensus 与 DAO。

- [ ] **Step 5: 汇报（不提交）**

向用户报：单测总数/失败数、lint error、APK 路径与字节数、改动文件清单、以及**未覆盖项**（`insertPlayLines` 的权重接线无 JVM 单测——`db.withTransaction` 在 mock 下不可用；靠 `weightFor` 单测 + 段首顺序测试 + 代码审查覆盖）。

---

## 自审（writing-plans 要求，已逐条跑过）

**1. Spec 覆盖**：§2→T1，§3→T2，§4.1–4.6→T4/T6，§5→T2，§6.1→T3，§6.2→T5，§6.3→T7，§8.1–8.7→T1/T2/T4/T5/T6/T7，§9→T8，§10→T2 Step 4 即回滚演练。无缺口。

**2. 占位符扫描**：所有代码步骤均为完整可编译代码；无 TBD/TODO/"类似 Task N"。

**3. 类型一致性**：
- `CERT_WEIGHT` 只在 `PlayLineEntity.companion` 定义一次，T2 定义、T4/T5/T7 引用。
- `CensusCache` 的 `Record`/`Verdict` 统一用嵌套写法 `CertCensus.Record` / `CertCensus.Verdict`，T4 的测试与实现一致。
- `reportLineFail` 三参在 T7 的仓库、VM、测试三处签名一致（`videoId, lineKey, certRejected`）。
- `runInSegment` 的形参名在 T4 实现与 T6 调用处一致（`outOfSegmentBudget`）。
- `HostLineRow` 字段名与 SQL 别名 `host/sampleUrl/lineCount` 一致。

**已知缺口（明记，不藏）**：`insertPlayLines` 内的 `weight = census.weightFor(ep.url)` 没有 JVM 单测——`db.withTransaction` 在 MockK 下需要真实 transactionExecutor，relaxed 会挂起；spec §8 本身也未要求。以 `weightFor` 单测（T4）+ 段首顺序测试（T6）+ T6 Step 5 grep 自查覆盖。
