# 采集侧证书探测与线路降权（CERT-PROBE）

日期：2026-10-26
状态：设计已获用户放行（"可以"），待实施
上游需求：用户原话「采集侧加证书探测并降权此类线路」

## 1. 目标与非目标

### 目标

1. 采集/探活侧能识别「证书链在本机系统信任库中不可信」的线路，不把它当普通死线。
2. 这类线路降权到哨兵值，选线时排在所有活线之后，但**不删除、不判死、不改 UI**。
3. 主机恢复可信后，只回滚因证书被降权的行，不覆盖测速得到的真实权重。
4. 明确区分「证书不可信」与「TLS 连接被重置」：后者绝不降权。

### 非目标

- 不新增探活 Worker，不逐条探测 5.4 万条线路。
- 不新增 Room 表/字段，不升 schema version，不做迁移。
- 不删除线路、不改详情页文案、不加「证书失效」标签。
- 不改选线 SQL 的排序规则（`weight DESC` 天然生效）。
- 不做用户可见的证书告警。
- 不覆盖 HLS 子清单/分片位于其他主机的情形（见 §7）。

## 2. 判据：`CertTrust.isTrustFailure(Throwable?)`

位置：`app/src/main/java/com/redtv/tv/core/util/CertTrust.kt`

递归遍历 `cause` 与 `suppressed`（防环，深度上限 16），命中任一即返回 true：

- 类型：`java.security.cert.CertPathValidatorException`、`java.security.cert.CertificateException`、`javax.net.ssl.SSLPeerUnverifiedException`
- 消息（大小写不敏感）包含任一：
  - `trust anchor for certification path not found`
  - `pkix path building failed`
  - `unable to find valid certification path`

显式排除（返回 false）：

- 消息包含 `connection reset by peer` 或 `handshake aborted` 的 `SSLHandshakeException`
- 任何不含上述证书特征的 `SSLException` / `IOException`
- `null`

排除规则优先于类型规则：先查排除文案，再查类型/正向文案。

设备原始样本（`C:/tmp/qa76_c1_home_141301/logcat_c2_retry.txt`）：

- 正例（线路1，`v4.ppqrrs.com`）：
  `java.net.ssl.SSLHandshakeException: java.security.cert.CertPathValidatorException: Trust anchor for certification path not found.`
  其 cause 链依次含 `SSLHandshakeException` → `CertificateException` → `CertPathValidatorException`。
- 负例（线路2，`vod6.wgslsw.com`）：
  `SSLHandshakeException: SSL handshake aborted: ssl=0x...: I/O error during system call, Connection reset by peer`
  不得判为证书失败。

## 3. 权重语义

位置：`app/src/main/java/com/redtv/tv/core/data/local/Entities.kt`

```kotlin
const val WEIGHT_DECAY = 25
/** 证书不可信哨兵：低于任何名次权重与多次失败衰减，恢复时按 <= 该值精确回滚 */
const val CERT_WEIGHT = -100_000
```

- 写入用绝对值，不做 delta。
- 排序沿用现有 `ORDER BY role..., weight DESC`。
- 降权只写 `deleted = 0` 的行；墓碑行名下的线路本就不进选线。

## 4. 采集侧：`CertCensus` 主机普查

位置：`app/src/main/java/com/redtv/tv/core/spider/CertCensus.kt`

### 4.1 为什么按主机

本会话统计 `app/src/main/assets/redtv.db`：活线路 54,960 条，HTTPS 54,959 条，仅分布在 53 个主机（头部 14 个主机覆盖 48,749 条）。按主机探测把成本从 5.4 万次降到 53 次。

### 4.2 构造与注入口

```kotlin
class CertCensus(
    private val context: Context,
    private val database: () -> AppDatabase,
    private val probe: (String) -> Unit = { HttpClient.certProbe(it) },
    private val clock: () -> Long = System::currentTimeMillis,
    private val pause: suspend (Long) -> Unit = { delay(it) },
)
```

- `probe` 正常返回即视为 TLS 握手成功；抛异常时由 `CertTrust` 分类。
- `prefs` 延迟到首次使用：`context.getSharedPreferences("cert_census", MODE_PRIVATE)`。
- 所有 prefs 读取包 `runCatching`，失败按空缓存处理；本类任何非取消异常都不得冒出 `collectAll`。

### 4.3 三态与缓存

```kotlin
enum class Verdict { TRUSTED, UNTRUSTED, UNKNOWN }
data class Record(val verdict: Verdict, val atMs: Long)
```

- prefs 单键 `entries`，StringSet，元素格式 `host|verdict|atMs`（host 小写）。
- TTL：`TRUSTED` 7 天、`UNTRUSTED` 24 小时、`UNKNOWN` 1 小时；TTL 只决定「是否要重新探测」。
- 过期记录**不丢弃**：`UNTRUSTED` 即使过期，也继续按不可信对待，直到探测把它翻成可信。宁可保守降权，也不因缓存过期悄悄恢复。
- 缓存解析/序列化为纯函数 `CensusCache`，JVM 单测覆盖；主机数上限就是库里的 53 个，规模有界，不做年龄淘汰。

### 4.4 段内流程

```kotlin
suspend fun runInSegment(outOfSegmentBudget: () -> Boolean)
```

在 `CollectorService.collectAllOnce()` 的段预算建立之后、源循环之前调用一次：

1. 离线（`!NetworkMonitor.currentOnline()`）直接返回。
2. **先应用缓存**：对缓存中所有 `UNTRUSTED` 主机执行批量降权（幂等）。这负责把上一段新采进来的 `weight=0` 行补成哨兵，也覆盖 TTL 尚未到期的已判坏主机。
3. 读宿主列表（按线路条数降序），逐台处理：
   - 已有新鲜缓存：跳过。
   - 已达 `MAX_HOSTS_PER_SEGMENT = 12`：停止。
   - `outOfSegmentBudget()` 为 true：停止。
   - 本段普查用时已达 `BUDGET_MS = 30_000`：停止。
   - `PlaybackGate.awaitQuiet()` 之后再次检查段预算。
   - 探测样本 URL（HEAD，4 秒封顶）：
     - 正常返回 → `TRUSTED`
     - `CertTrust.isTrustFailure(e)` → `UNTRUSTED`
     - 其他异常 → `UNKNOWN`
   - 落缓存并立即作用于 DB（见 §4.5）；`pause(200)`。
4. 汇总日志：探测数、可信/不可信/未知数、用时；不可信与恢复各打一行点名日志（只打 host，不打完整 URL）。

`maxHosts = 12` / `30s` 的含义：53 个主机约 5 段铺完；每段最多占用段预算 30 秒。

### 4.5 作用于 DB

- `UNTRUSTED`：`setWeightByUrlPrefix("https://<host>", CERT_WEIGHT)`。
- `TRUSTED`：`clearCertWeightByUrlPrefix("https://<host>", CERT_WEIGHT)`，即把 `weight <= CERT_WEIGHT` 的活行改回 0。
- `UNKNOWN`：不动 DB。
- 恢复改回 0 而不是旧值：旧值未被持久化；0 是采集基线，下次详情页测速会重新给名次。

### 4.6 新采线路即时降权

`CollectorService.insertPlayLines` 写入 `weight = certCensus.weightFor(ep.url)`：

- 解析 URL 主机（小写），若在缓存 `UNTRUSTED` 集合中则写 `CERT_WEIGHT`，否则写 0。
- 缓存是每实例内存快照，段内普查新判坏的主机同步进快照。
- 非 HTTPS/解析失败 → 0。

## 5. DAO 增补

位置：`app/src/main/java/com/redtv/tv/core/data/local/Daos.kt`（`PlayLineDao`；投影 DTO 放 `Daos.kt` 既有 DTO 区，与 `VideoLineStat` 等同处）

```kotlin
data class HostLineRow(val host: String, val sampleUrl: String, val lineCount: Int)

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

@Query("""
    UPDATE tb_play_line SET weight = :weight, update_time = :now
    WHERE deleted = 0
      AND weight <> :weight
      AND lower(substr(play_url, 1, length(:prefix))) = :prefix
      AND substr(play_url, length(:prefix) + 1, 1) = '/'
""")
suspend fun setWeightByUrlPrefix(prefix: String, weight: Int, now: Long = System.currentTimeMillis()): Int

@Query("""
    UPDATE tb_play_line SET weight = 0, update_time = :now
    WHERE deleted = 0
      AND weight <= :certWeight
      AND lower(substr(play_url, 1, length(:prefix))) = :prefix
      AND substr(play_url, length(:prefix) + 1, 1) = '/'
""")
suspend fun clearCertWeightByUrlPrefix(prefix: String, certWeight: Int, now: Long = System.currentTimeMillis()): Int
```

- prefix 由主机拼成 `https://<host>`；第二个条件要求 prefix 之后紧跟 `/`，否则 `https://a.com.evil/x` 会被 `https://a.com` 误命中。
- `lower(...) = prefix` 使大小写不同的同一主机一并命中。
- 已在 asset 库副本上实跑核对：53 个主机；`https://play.hhuus.com` 命中 17,284 行，加边界条件后仍 17,284（当前 53 个主机里没有互为前缀的，边界条件为防御性收口）。

## 6. 测速与播放链路

### 6.1 `HttpClient.certProbe`

```kotlin
internal val certProbeClient by lazy {
    probeClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .callTimeout(4, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
}

fun certProbe(url: String): Unit =
    certProbeClient.newCall(Request.Builder().url(url).head().build()).execute().close()
```

- 关重定向：只验证样本 URL 自身主机的证书，避免把重定向目标的证书结论记到本主机。
- 共享 `probeClient` 连接池。

### 6.2 `LineSpeedTester` / `LineSpeed`

`SpeedSample` 增字段 `val certRejected: Boolean = false`（默认值保证既有测试构造不变）。

`measureOne`：

- resolve 异常：记录 `certRejected = CertTrust.isTrustFailure(e)` 后返回 0 字节样本。
- download 异常：同上。
- `CancellationException` 原样抛出，不再当成测速失败吞掉。

`LineSpeed.rank`：证书不可信的样本排最后，优于「有字节」的比较：

```kotlin
compareByDescending<SpeedSample> { !it.certRejected }   // 不可信=false，排后
    .thenByDescending { it.bytes > 0 }
    .thenByDescending { it.bytesPerSec }
    .thenByDescending { it.bytes }
```

`LineSpeed.weights`：`certRejected` → `PlayLineEntity.CERT_WEIGHT`；其余维持原逻辑。

`applySpeedResult` 仍用 `setWeight` 绝对值写，因此哨兵随测速一起落库。

### 6.3 播放失败

- `PlayerScreen.failLine(reason: String, resumeSec: Int, cause: Throwable? = null)`。
- `onPlayerError` 传入 `error.cause`；卡顿看门狗与起播超时调用不传（默认 null）。
- `viewModel.onPlaybackFailed(resumeSec, CertTrust.isTrustFailure(cause))`。
- `PlayerViewModel.onPlaybackFailed(resumeSec: Int, certRejected: Boolean = false)` → `switchToNextLine(episodeIndex, resumeSec, certRejected)`。
- `switchToNextLine(..., certRejected: Boolean = false)` → 失败线路上报 `repository.reportLineFail(s.videoId, failed, certRejected)`。
- `playOnCurrentLine` 的请求失败路径不传，按普通失败处理。
- `LocalRepository.reportLineFail(videoId, lineKey, certRejected: Boolean = false)`：
  - `certRejected=true`：`setWeight(..., CERT_WEIGHT)`（绝对值；带 `deleted=0`）。
  - 否则：原 `updateWeight(-WEIGHT_DECAY)` 不变。

## 7. 覆盖边界

- 预置库 54,960 条不经过设备采集：升级后要等下一轮采集进段才普查；普查前撞上证书死线时，由 §6.3 当场降权。
- HLS 子清单/分片若在另一主机上证书失效：主机普查只测主样本主机，抓不到；由播放失败的 cause 链补。
- 证书结论是本机（Android 9 系统信任库）结论；换 Android 版本可能不同。本项目的目标机型固定，接受。
- 采集暂停/看片让路期间普查不推进；不牺牲播放。
- 未知态只缓存 1 小时，不给临时断网扣帽子。

## 8. 测试矩阵（JVM 单测，除注明外）

1. `CertTrustTest`
   - 设备原始正例 cause 链 → true
   - `PKIX path building failed` / `unable to find valid certification path` → true
   - `SSLPeerUnverifiedException` → true
   - 设备原始负例 `Connection reset by peer` → false
   - 普通 `IOException` / `SocketTimeoutException` / null → false
   - 自引用 cause 不死循环
2. `CensusCacheTest`
   - 序列化/解析往返
   - 坏条目（缺字段/非法 verdict/非数字时间）被丢弃
   - TTL：三种 verdict 的边界（到点前 fresh、到点后需要重探）
   - 过期条目仍能读回（不因过期丢记录）
3. `CertCensusTest`（mockk：AppDatabase / PlayLineDao / SharedPreferences）
   - 离线不探测
   - 不可信 → 写 `CERT_WEIGHT` 并落缓存
   - `Connection reset` → UNKNOWN，不动 DB
   - 可信且此前不可信 → 回滚哨兵
   - 新鲜缓存跳过网络
   - `MAX_HOSTS_PER_SEGMENT` 封顶
   - 30 秒预算封顶
   - 段预算耗尽提前停
   - 缓存中的 UNTRUSTED 每段先应用（幂等）
   - `weightFor`：坏主机 URL → 哨兵；好主机/非法 URL → 0
4. `LineSpeedTest` 增补
   - `rank` 把 cert 样本排最后（即使它字节数更高）
   - `weights` 给 cert 样本 `CERT_WEIGHT`，其余名次不变
   - `measureOne`：下载抛 Trust anchor 异常 → certRejected=true 且 0 字节
   - `measureOne`：下载抛 Connection reset → certRejected=false
   - `CERT_WEIGHT < DEAD_WEIGHT` 不变量
5. `PlayerViewModelTest` 增补
   - `onPlaybackFailed(certRejected=true)` → `reportLineFail(videoId, lineKey, true)`
   - 默认路径 → `reportLineFail(videoId, lineKey, false)`
6. `LocalRepository` 证书分支
   - `reportLineFail(certRejected=true)` 调 `setWeight(CERT_WEIGHT)`，不调 `updateWeight`
   - 默认仍调 `updateWeight(-25)`
7. DAO SQL（不做 connectedAndroidTest）
   - 复制 `app/src/main/assets/redtv.db` 到 `C:/tmp`，用 platform-tools `sqlite3.exe` 实跑三条 SQL：
     - `getHttpsHosts` 的主机数与样本 URL 非空
     - 前缀更新只命中目标主机、只动 `deleted=0`
     - 回滚只动 `weight <= CERT_WEIGHT` 的行
   - 与统计口径对照后记录命中数。

## 9. 门禁

- 全量 JVM 单测绿（当前基线 706；新增后总数上升）。
- `lintRelease` error = 0（warning 以本次实跑为准，不设基线）。
- `assembleRelease` 可出包；是否出交付包与设备轮由用户另行裁定。
- 不改 Room schema，不需要迁移测试。

## 10. 回滚

- 代码层：删 `CertTrust`/`CertCensus` 与各处接线即可，DB 无结构变化。
- 数据层：哨兵权重可由 `clearCertWeightByUrlPrefix` 对全部主机前缀执行一次清零回滚（`weight <= -100000` → 0），不会碰到测速正权重。
