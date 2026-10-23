# W2 播放器起播总预算 实施计划（方案 §4.3）

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 一条线路从「决定试它」到判死的墙钟上限从实测最坏 **39.4 秒** 压到 **19 秒**，且不改变任何界面与功能口径。

**Architecture:** 起播链今天分两段各花各的时间——`sniffHls` 探测（最坏 24.4s）+ READY 看门狗（15s），两段相加才判死。改造后收成三段单一职责：① **纯决策** `PlayStartBudget`（后缀定型 / 预算分配，可离线单测）② **可取消探测** `StreamProbe` + `HttpClient.probeContentType`（探测只在后缀定不了时才花，且独立封顶 4s、协程一取消 socket 就断）③ **一条总线** `PlayerUiState.routeStartAtMs`（VM 决定试这条线的那一刻打点，播放页据此算剩余预算）。

**Tech Stack:** Kotlin 1.9 + Compose + Media3 1.2.1 + OkHttp 4.12.0 + JUnit4 + kotlinx-coroutines-test；构建钉 Gradle 8.7 + JDK17（`~/.gradle/gradle.properties` 的 `org.gradle.java.home`，升级提示一律不接受）。

**Spec:** 外部《RedTV_Optimization_Implementation_Plan.docx》§4.3「播放器：用一个总时限衡量线路能否起播」（`D:\Users\Desktop\RedTV_Optimization_Implementation_Plan.docx`）。10-22 抽取的正文 `D:\tmp\redtv_plan.txt` 已被系统清理；**本轮（2026-10-23）重新从 docx 抽过一次正文**（`unzip -o -q <docx> word/document.xml -d "$TEMP/w2_docx"` + `perl -pe 's/<\/w:p>/\n/g; s/<[^>]+>//g;'`，得 396 行纯文本，§4.3 位于第 181 行），下面的「Spec 逐条对照」就是照那份正文写的。用户 10-22 裁定原文：§4.3「**修，含雷电设备轮（推荐）**」。

## Spec 逐条对照（§4.3 推荐改法 1–6 + 验收 4 条）

| Spec 条目 | 原话要点 | 落在哪个 Task |
|---|---|---|
| 改法 1 | 定义 `ROUTE_START_BUDGET_MS`，含义是「从决定尝试一条线路开始，到 READY 的总预算」，不只计 `prepare()` 之后 | Task 1（常量）+ Task 3（起算时刻 `routeStartAtMs` 打在 VM 决定试这条线那一刻） |
| 改法 2 | 线路探测改**可取消的挂起网络调用**；「仅在外层套 `withTimeout` 不足以保证底层阻塞 HTTP 立即取消，不能当成严格时限」 | Task 2（`suspend probeContentType` + `invokeOnCancellation { call.cancel() }`；**明确不许用 `withTimeout` 包 `probeGet`**） |
| 改法 3 | 同一条 deadline 下安排「探测 + prepare + 等 READY」，探测耗时计入总预算，剩余不足即走**现有换线出口** | Task 4（`startTimeoutMs(routeSpent)`，出口仍是 `failLine`） |
| 改法 4 | 探测失败仍守现有保守兜底（默认按 HLS + 写日志），不许把探测失败一律当 MP4 或死线 | Task 2（`StreamProbe` 两次都失败 → `StreamKind.HLS` + `Log.w`；用例 `两次都失败保守按 HLS`） |
| 改法 5 | 保持 `failLine()` 现有「判死前复核播放器是否已 READY/正在播」的保护 | Task 4 **不许改动**清单（见下）；既有 `AbandonGuardTest` 四条用例继续作数 |
| 改法 6 | 六类场景设备验证：真实 HLS、真实 MP4、302 跳转 MP4、探测超时、首线失败后第二线路可播、全部线路失败 | Task 6 的 D1–D6 |
| 验收 1 | 单线尝试在总预算内结束；切线时保留集数与续播秒数 | Task 6 D4 + 既有 `PlayerViewModelTest` 换线续播用例 |
| 验收 2 | 正常 MP4 不因一次探测异常错误走 HLS 解析器后被立即判死 | Task 1 用例 `瞬时失败还有一次机会`（M3 变异有牙）+ Task 6 D2/D3 |
| 验收 3 | 已恢复的 READY 线路不被迟到的超时分支误换 | 既有 `AbandonGuardTest`（Task 4 不许改动清单钉住） |
| 验收 4 | 线路放弃后旧流停止，不在错误页下面恢复播放 | Task 6 D6 + 既有 `LaunchedEffect(state.streamUrl, state.errorMessage) { player.stop() }`（不许删） |

**Spec 没覆盖但本轮自己加的**：后缀定型（`.m3u8`/`.mp4` 直接判，不探测）。Spec 只要求「探测耗时计入总预算」，而摸底显示预置库 86.15% 的地址后缀已经能定类型——这一条是达成「19s」这个数的手段，写清楚免得被当成 spec 授权。

## Global Constraints

- **功能不变 + UI 不变**（[[project-optimization-directive]]）：不新增可见控件、不改任何文案、不改焦点/走位。
- **git**：不 `push`、不打 tag、不改 git config；提交一律 `git -c user.name=redtv-dev -c user.email=dev@redtv.local commit`。**本轮不打版**（bump/tag/归档 APK = S6，须用户当场放行）。
- **验收线**（[[feedback-device-fix-acceptance-bar]]）：时序类改动必须报「版本×机型×轮次×落地数」，一次成功不算修好；新写的断言先跑变异版，变异版也全绿就不许进包；PASS 要配负向对照。
- **设备**：只用雷电（本轮 WLAN 口 `192.168.1.52:5555`，model `25060RK16C`、API 28）；`emulator-5554` 与 `127.0.0.1:5555` 是外来实例，**禁止触碰**；没验证过的备份绝不卸载或 `pm clear`。
- **日志脱敏**（`core/util/LogSafe.kt`）：埋点绝不整条打播放地址，只打类型、耗时、预算三个数。
- **门禁**：`lintRelease` 只看 error 是否为 0，warning 每次实跑报告、不做基线、不为清零去动。
- **禁跑** `connectedAndroidTest`（护片库）；**永久禁止新建脚本文件**（取证只用一行 adb / 本机已有工具）。
- 判在装版本只认 md5，且只能 `adb pull` 后核（`exec-out cat` 会给假 md5）。

## 摸底证据（2026-10-23 10:12 当场复算，不是引用旧数字）

预置片库 `app/src/main/assets/redtv.db`，活线路口径 = `tb_play_line.deleted=0 AND tb_video.deleted=0`，**54,960 条**：

| 分类 | 条数 | 占比 |
|---|---|---|
| 以 `.m3u8` 结尾（剥 query/fragment 后） | 47,348 | **86.15%** |
| 以 `.mp4` / `.mkv` / `.flv` / `.avi` / `.ts` 结尾 | 0 | 0% |
| `.m3u8` 出现在路径中间而非结尾 | 0 | 0% |
| 无任何后缀（`/share/<hex>` 6,578 + `play.hhuus.com/play/<token>` 1,034） | 7,612 | 13.85% |
| 地址里含 `?` 或 `#` | 0 | 0% |

复算命令（`platform-tools/sqlite3.exe` 直查拷出的副本）：

```bash
export PATH="/c/Users/Administrator/AppData/Local/Android/Sdk/platform-tools:$PATH"
cp app/src/main/assets/redtv.db "$TEMP/w2_asset.db"
sqlite3 -readonly "$TEMP/w2_asset.db" "select count(*) from tb_play_line pl join tb_video v on v.id=pl.video_id where pl.deleted=0 and v.deleted=0 and lower(pl.play_url) like '%.m3u8';"
```

改前最坏耗时（逐条读代码得，`PlayerScreen.kt:393/411`、`HttpClient.kt:33-39`、`sniffHls` 重试一次）：

- 探测：2 次 × `probeClient.callTimeout` 12s + 400ms 间隔 = **24.4s**
- READY 看门狗：`START_TIMEOUT_MS` **15s**
- 单条线路最坏 **39.4s**；一部片 3 条线全试完最坏 ≈118s。

改后预算表（本计划要钉住的口径）：

| 后缀判定结果 | 探测 | 看门狗 | 单线最坏 |
|---|---|---|---|
| `.m3u8` → HLS（86.15%） | **0**（不探） | ≤15s | **15s** |
| `.mp4`/`.mkv`/`.flv`/`.avi`/`.ts`/`.mov` → PROGRESSIVE（今天 0 条） | **0**（不探） | ≤15s | **15s** |
| 定不了 → 探测后定型 | ≤4s（2 次 × 2s 封顶） | ≤15s（扣掉已花的） | **≈19s** |

**明确写下取舍**：后缀命中就**不再**用 Content-Type 复核，因此一条「后缀写 .mp4 其实发 m3u8」的错标线路会被喂错解析器、白花 15s 判死换线。按上表，`.mp4` 家族今天 0 条，这个风险面是理论的；而它换来的正收益是「健康的 mp4 直连线不再被 24.4s 探测拖住」——这正是 `sniffHls` 注释里那条既有守卫想防的事，改由后缀承担。

---

## File Structure

| 文件 | 职责 | 动作 |
|---|---|---|
| `app/src/main/java/com/redtv/tv/feature/player/PlayStartBudget.kt` | 纯决策：后缀→类型、预算→时长。零 Android 依赖 | Create |
| `app/src/test/java/com/redtv/tv/feature/player/PlayStartBudgetTest.kt` | 上表的钉子（含触界与「不可能值」用例） | Create |
| `app/src/main/java/com/redtv/tv/core/util/HttpClient.kt` | 新增 `startProbeClient`（单发 2s 封顶）+ `suspend probeContentType`（可取消） | Modify |
| `app/src/main/java/com/redtv/tv/feature/player/StreamProbe.kt` | 探测编排：后缀能定就不探；探测预算 4s 内最多两次；两次都失败保守按 HLS | Create |
| `app/src/test/java/com/redtv/tv/feature/player/StreamProbeTest.kt` | 用注入的假探针 + 假时钟验预算与兜底，不碰网络 | Create |
| `app/src/test/java/com/redtv/tv/core/util/HttpClientTest.kt` | 新增一档：`startProbeClient` 的 2s 封顶与共用连接池 | Modify |
| `app/src/main/java/com/redtv/tv/feature/player/PlayerContract.kt` | `PlayerUiState` 加 `routeStartAtMs` | Modify |
| `app/src/main/java/com/redtv/tv/feature/player/PlayerViewModel.kt` | `playOnCurrentLine` 打点起算时刻 | Modify |
| `app/src/test/java/com/redtv/tv/feature/player/PlayerViewModelTest.kt` | 发牌即打点 + 换线重新打点 | Modify |
| `app/src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt` | 删 `sniffHls`，接 `StreamProbe` + 预算看门狗 + `PlayStart` 埋点 | Modify |
| `docs/superpowers/specs/evidence/2026-10-23-play-start-budget/` | 雷电设备轮取证件 | Create |
| `RELEASES.md` | 本轮条目（未打版、未 push） | Modify |

---

## Task 1: `PlayStartBudget` 纯决策 + 单测

**Files:**
- Create: `app/src/main/java/com/redtv/tv/feature/player/PlayStartBudget.kt`
- Test: `app/src/test/java/com/redtv/tv/feature/player/PlayStartBudgetTest.kt`

**Interfaces:**
- Consumes: 无（零依赖，纯 Kotlin）
- Produces:
  - `internal enum class StreamKind { HLS, PROGRESSIVE, UNKNOWN }`
  - `internal object PlayStartBudget`，成员 `ROUTE_START_BUDGET_MS: Long = 19_000L`、`PROBE_BUDGET_MS: Long = 4_000L`、`PROBE_ATTEMPT_MS: Long = 2_000L`、`START_TIMEOUT_MS: Long = 15_000L`、`START_POLL_MS: Long = 500L`
  - `fun kindFromUrl(url: String): StreamKind`
  - `fun hlsFromContentType(contentType: String?): Boolean`
  - `fun probeAttemptsLeft(spentMs: Long, attemptsUsed: Int): Int`
  - `fun startTimeoutMs(routeSpentMs: Long): Long`

- [ ] **Step 1: 写失败测试**

`PlayStartBudgetTest.kt` 全文（用例名即判据，别改口径）：

```kotlin
package com.redtv.tv.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 起播预算的纯决策。摸底（2026-10-23，预置库 54,960 条活线路）：86.15% 以 .m3u8 结尾、
 * 0 条以 .mp4 结尾、13.85% 无后缀。这些用例就是把那张表钉成代码。
 */
class PlayStartBudgetTest {

    @Test
    fun `m3u8 后缀直接定 HLS 不花探测`() {
        assertEquals(StreamKind.HLS, PlayStartBudget.kindFromUrl("https://play.hhuus.com/play/qaQx4lMe/index.m3u8"))
    }

    @Test
    fun `后缀判定要看剥掉查询串之后的结尾`() {
        // 今天 0 条带 ?/#，但回采的签名地址会带——不剥就把 .m3u8?sign=x 读成定不了类型
        assertEquals(StreamKind.HLS, PlayStartBudget.kindFromUrl("https://a.com/x/index.m3u8?token=abc"))
        assertEquals(StreamKind.HLS, PlayStartBudget.kindFromUrl("https://a.com/x/index.m3u8#t=10"))
    }

    @Test
    fun `后缀大小写混写也要认`() {
        assertEquals(StreamKind.HLS, PlayStartBudget.kindFromUrl("https://a.com/x/INDEX.M3U8"))
        assertEquals(StreamKind.PROGRESSIVE, PlayStartBudget.kindFromUrl("https://a.com/x/Y.MP4"))
    }

    @Test
    fun `直连视频文件后缀定 progressive`() {
        for (u in listOf("https://a.com/1.mp4", "https://a.com/2.mkv", "https://a.com/3.flv",
                         "https://a.com/4.avi", "https://a.com/5.ts", "https://a.com/6.mov")) {
            assertEquals(StreamKind.PROGRESSIVE, PlayStartBudget.kindFromUrl(u))
        }
    }

    @Test
    fun `没有后缀的线路定不了类型`() {
        // 摸底里的 13.85%：/share/<hex> 与 play.hhuus.com 的裸 /play/<token>
        assertEquals(StreamKind.UNKNOWN, PlayStartBudget.kindFromUrl("https://vip.ffzy-play9.com/share/ff5f900bac84c058978c6b16f895131f"))
        assertEquals(StreamKind.UNKNOWN, PlayStartBudget.kindFromUrl("https://play.hhuus.com/play/penlQx5b"))
    }

    @Test
    fun `把 m3u8 只当路径中间一段不算后缀`() {
        // 这条防的是"看到 m3u8 字样就下结论"：真实形状是 .../index.m3u8/seg.ts，喂 HLS 会错
        assertEquals(StreamKind.PROGRESSIVE, PlayStartBudget.kindFromUrl("https://a.com/index.m3u8/seg.ts"))
    }

    @Test
    fun `空地址不猜类型`() {
        assertEquals(StreamKind.UNKNOWN, PlayStartBudget.kindFromUrl(""))
    }

    @Test
    fun `响应头认两种 mpegurl 写法`() {
        // 与改前 sniffHls 同一口径：application/x-mpegURL 与 application/vnd.apple.mpegurl 都算
        assertTrue(PlayStartBudget.hlsFromContentType("application/x-mpegURL"))
        assertTrue(PlayStartBudget.hlsFromContentType("application/vnd.apple.mpegurl; charset=utf-8"))
        assertFalse(PlayStartBudget.hlsFromContentType("video/mp4"))
        assertFalse(PlayStartBudget.hlsFromContentType(null))
    }

    @Test
    fun `探测预算内最多两次`() {
        assertEquals(2, PlayStartBudget.probeAttemptsLeft(spentMs = 0L, attemptsUsed = 0))
        // 一次花满 2s 后，只剩一次
        assertEquals(1, PlayStartBudget.probeAttemptsLeft(spentMs = 2_000L, attemptsUsed = 1))
        // 只剩 1.5s 不够再发一次 2s 封顶的探测：就此收口
        assertEquals(0, PlayStartBudget.probeAttemptsLeft(spentMs = 2_500L, attemptsUsed = 1))
        // 预算花穿
        assertEquals(0, PlayStartBudget.probeAttemptsLeft(spentMs = 4_000L, attemptsUsed = 2))
        // 已经用过两次，一秒都没花也不许第三次
        assertEquals(0, PlayStartBudget.probeAttemptsLeft(spentMs = 0L, attemptsUsed = 2))
    }

    @Test
    fun `看门狗拿总预算减去这条线已经花掉的`() {
        assertEquals(15_000L, PlayStartBudget.startTimeoutMs(routeSpentMs = 0L))
        assertEquals(15_000L, PlayStartBudget.startTimeoutMs(routeSpentMs = 4_000L)) // 19-4=15，封顶仍是 15
        assertEquals(10_000L, PlayStartBudget.startTimeoutMs(routeSpentMs = 9_000L))
        assertEquals(500L, PlayStartBudget.startTimeoutMs(routeSpentMs = 19_000L))
        assertEquals(500L, PlayStartBudget.startTimeoutMs(routeSpentMs = 60_000L)) // 花穿也不低于一次轮询
    }

    @Test
    fun `单线最坏就是总预算`() {
        // 探测花满 + 看门狗拿剩余 == 总预算，不许出现"探测之外再加 15 秒"
        val worst = PlayStartBudget.PROBE_BUDGET_MS + PlayStartBudget.startTimeoutMs(PlayStartBudget.PROBE_BUDGET_MS)
        assertEquals(PlayStartBudget.ROUTE_START_BUDGET_MS, worst)
    }

    @Test
    fun `预算常量钉死口径`() {
        assertEquals(19_000L, PlayStartBudget.ROUTE_START_BUDGET_MS)
        assertEquals(4_000L, PlayStartBudget.PROBE_BUDGET_MS)
        assertEquals(2_000L, PlayStartBudget.PROBE_ATTEMPT_MS)
        assertEquals(15_000L, PlayStartBudget.START_TIMEOUT_MS)
        assertEquals(500L, PlayStartBudget.START_POLL_MS)
    }
}
```

- [ ] **Step 2: 跑到编译失败（红）**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.redtv.tv.feature.player.PlayStartBudgetTest' 2>&1 | tail -25`
Expected: `e: .../PlayStartBudgetTest.kt: Unresolved reference: PlayStartBudget`（未定义即红，不接受跳过）

- [ ] **Step 3: 写最小实现**

`PlayStartBudget.kt` 全文：

```kotlin
package com.redtv.tv.feature.player

/** 起播前对「这条地址该怎么喂」的判定结果。 */
internal enum class StreamKind { HLS, PROGRESSIVE, UNKNOWN }

/**
 * 一条线路从「决定试它」到判死的总预算，纯决策、零 Android 依赖。
 *
 * 改前的缺陷：探测（最坏 24.4s）和 READY 看门狗（15s）各花各的，相加 39.4s 才换线；
 * 老人对着"加载中"看到第三十秒，往往已经按返回走了。
 * 摸底（2026-10-23，预置库 54,960 条活线路）里 86.15% 的地址以 .m3u8 结尾、0 条以 .mp4 结尾、
 * 13.85% 没有后缀——后缀能把绝大多数线路一次定死，探测只对剩下那一小撮。
 */
internal object PlayStartBudget {

    /** 单线总预算：探测 + 看门狗加起来的封顶 */
    const val ROUTE_START_BUDGET_MS = 19_000L

    /** 探测的独立预算，只有后缀定不了类型时才花 */
    const val PROBE_BUDGET_MS = 4_000L

    /** 单次探测封顶：整个调用超时就是这个值，预算内最多两次 */
    const val PROBE_ATTEMPT_MS = 2_000L

    /** 看门狗单独上限，沿用改前口径（判死前还会复核 READY，见 shouldAbandonLine） */
    const val START_TIMEOUT_MS = 15_000L

    /** 轮询粒度，也是看门狗的下限：预算花穿也要真看过一次播放器再判死 */
    const val START_POLL_MS = 500L

    private val PROGRESSIVE_SUFFIXES = listOf(".mp4", ".mkv", ".flv", ".avi", ".ts", ".mov")

    /**
     * 后缀定型。查询串与片段先剥掉——今天 0 条地址带 ?/#，但回采来的签名地址会带。
     * 只认结尾，路径中间出现 .m3u8 不算（.../index.m3u8/seg.ts 是真分片地址）。
     */
    fun kindFromUrl(url: String): StreamKind {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".m3u8") -> StreamKind.HLS
            PROGRESSIVE_SUFFIXES.any { path.endsWith(it) } -> StreamKind.PROGRESSIVE
            else -> StreamKind.UNKNOWN
        }
    }

    /** 响应头判 HLS：application/x-mpegURL 与 application/vnd.apple.mpegurl 都要命中 */
    fun hlsFromContentType(contentType: String?): Boolean =
        (contentType ?: "").contains("mpegurl", ignoreCase = true)

    /**
     * 还能发几次探测。瞬时失败重试一次是改前就有的守卫——一次超时就把健康的直连线猜成 HLS，
     * 会白花一条好线；这里把它收进预算：不够一次 2s 封顶的探测就不再重试，直接保守按 HLS。
     */
    fun probeAttemptsLeft(spentMs: Long, attemptsUsed: Int): Int {
        val byTime = ((PROBE_BUDGET_MS - spentMs) / PROBE_ATTEMPT_MS).toInt()
        val byCount = 2 - attemptsUsed
        return if (byTime < byCount) byTime.coerceAtLeast(0) else byCount
    }

    /** 看门狗 = 总预算减去这条线已经花掉的，上限沿用 15s、下限留一次轮询 */
    fun startTimeoutMs(routeSpentMs: Long): Long =
        (ROUTE_START_BUDGET_MS - routeSpentMs).coerceIn(START_POLL_MS, START_TIMEOUT_MS)
}
```

- [ ] **Step 4: 跑到全绿**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.redtv.tv.feature.player.PlayStartBudgetTest' 2>&1 | tail -15`
Expected: `BUILD SUCCESSFUL`，XML 里 `tests="12" skipped="0" failures="0" errors="0"`

- [ ] **Step 5: 自审 + 提交**

```bash
cd "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv"
git status --porcelain app/src   # 只应有这两个新文件
git add app/src/main/java/com/redtv/tv/feature/player/PlayStartBudget.kt \
        app/src/test/java/com/redtv/tv/feature/player/PlayStartBudgetTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(player): 起播预算纯决策 PlayStartBudget（后缀定型 + 单线 19s 封顶）"
```

---

## Task 2: 可取消探测（HttpClient 新档 + StreamProbe）

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/util/HttpClient.kt`（在 `probeClient` 之后加一档 + 一个 suspend 函数）
- Modify: `app/src/test/java/com/redtv/tv/core/util/HttpClientTest.kt`（加 2 条用例）
- Create: `app/src/main/java/com/redtv/tv/feature/player/StreamProbe.kt`
- Create: `app/src/test/java/com/redtv/tv/feature/player/StreamProbeTest.kt`

**Interfaces:**
- Consumes: `PlayStartBudget.kindFromUrl` / `hlsFromContentType` / `probeAttemptsLeft` / `PROBE_ATTEMPT_MS`（Task 1）
- Produces:
  - `HttpClient.startProbeClient: OkHttpClient`（internal）
  - `suspend fun HttpClient.probeContentType(url: String): String?`（协程取消即 `call.cancel()`；**网络失败抛异常**，只有响应里没有 `Content-Type` 头才返回 null）
  - `internal class StreamProbe(private val probe: suspend (String) -> String? = { HttpClient.probeContentType(it) }, private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() })`，成员 `suspend fun kind(url: String): Kind`、`internal class Kind(val kind: StreamKind, val probeMs: Long, val attempts: Int)`

- [ ] **Step 1: 给 HttpClientTest 加失败用例**

在 `HttpClientTest.kt` 末尾（`两档共用同一连接池` 之后）追加：

```kotlin
    @Test
    fun `起播探测档单次封顶两秒`() {
        // 改前起播嗅探复用 probeClient 的 12s callTimeout，重试两次就是 24.4s——
        // 光探测就吃掉整条线路的预算。这一档就是为了让"探测"这件事有自己的独立上限。
        val client = HttpClient.startProbeClient
        assertEquals(2_000, client.connectTimeoutMillis)
        assertEquals(2_000, client.readTimeoutMillis)
        assertEquals(2_000, client.callTimeoutMillis)
    }

    @Test
    fun `起播探测档仍共用同一连接池`() {
        assertEquals(HttpClient.cmsClient.connectionPool, HttpClient.startProbeClient.connectionPool)
        assertEquals(HttpClient.cmsClient.dispatcher, HttpClient.startProbeClient.dispatcher)
    }
```

Run: `./gradlew :app:testDebugUnitTest --tests 'com.redtv.tv.core.util.HttpClientTest' 2>&1 | tail -20`
Expected: 编译失败 `Unresolved reference: startProbeClient`

- [ ] **Step 2: 实现 HttpClient 新档与可取消探测**

`HttpClient.kt`：import 区补 `okhttp3.Call`、`okhttp3.Callback`、`java.io.IOException`、`kotlinx.coroutines.suspendCancellableCoroutine`、**`kotlin.coroutines.resume`、`kotlin.coroutines.resumeWithException`**（`okhttp3.Request`、`okhttp3.Response`、`okhttp3.OkHttpClient`、`java.util.concurrent.TimeUnit` 已在）。

> 这两个扩展**只能用 stdlib 的 `kotlin.coroutines.*`，不能写 `kotlinx.coroutines.*`**。本工程 debug 类路径的 kotlinx-coroutines 被 AndroidX/Compose 以 `{strictly 1.7.1}` 钉死（`./gradlew :app:dependencies --configuration debugCompileClasspath` 实测），而 `kotlinx.coroutines.resume`/`resumeWithException` 单参重载是 1.8+ 才公开的 API，1.7.1 下 `resume` 是 internal、`resumeWithException` 无声明，照抄会编译红（Task 2 实现轮留档）。stdlib 版语义相同（`resumeWith(Result.success/exception)`），下面的函数体两种 import 通用。解除钉版属构建配置变更，AGENTS.md 已定「升级提示一律不接受」，不许为此动 `build.gradle.kts`。

在 `probeGet` 之后插入下面两段：

```kotlin
    /**
     * 起播前的类型探测档：单次整个调用封顶 2 秒。
     *
     * 与 probeClient 分开是因为口径不同——播放表探测可以慢（不在老人眼前），起播探测在起播链上，
     * 每多花一秒，用户多等一秒。预算分配留给 StreamProbe。
     */
    internal val startProbeClient: OkHttpClient by lazy {
        probeClient.newBuilder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .callTimeout(2, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 只取响应头，不读 body。挂起且**可取消**：改前这里走的是阻塞 execute()，
     * 用户按返回退出播放页时协程取消了、socket 却还在自己等 12 秒——换线时旧探测和新探测会撞在一起。
     *
     * @return 响应 Content-Type；响应里没这个头才返回 null。网络层失败**抛异常**（由 StreamProbe
     * 捕获后计入重试、全失败保守按 HLS 并打一行日志），协程取消按取消传播，不吞
     */
    suspend fun probeContentType(url: String): String? =
        suspendCancellableCoroutine { cont ->
            val call = startProbeClient.newCall(build(url, userAgent = null))
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val contentType = response.header("Content-Type")
                    response.close()
                    if (cont.isActive) cont.resume(contentType)
                }
            })
        }
```

两个回调都带 `cont.isActive` 守卫是必需的，不是防御性摆设：`call.cancel()` 之后 OkHttp 仍会回调 `onFailure(Canceled)`，而 `invokeOnCancellation` 已经把协程置成取消态——对已取消的续体再 `resume`/`resumeWithException` 会抛 `IllegalStateException`，崩在播放器线程上。

Run: `./gradlew :app:testDebugUnitTest --tests 'com.redtv.tv.core.util.HttpClientTest' 2>&1 | tail -12`
Expected: `BUILD SUCCESSFUL`，`tests="5" failures="0"`

- [ ] **Step 3: 写 StreamProbe 的失败测试**

`StreamProbeTest.kt` 全文（假探针 + 假时钟，**不碰网络**）：

```kotlin
package com.redtv.tv.feature.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * 探测编排的三条判据：后缀能定就不探、探测只在预算内最多两次、两次都失败保守按 HLS。
 * 时钟和探针都是注入的——真网络往返留给雷电设备轮，这里量的是"花了多久预算、发了几次"。
 */
class StreamProbeTest {

    /** 假时钟：探针推进它，被测方读它。用类而不是 () -> Long，避免每次读都重建列表 */
    private class FakeTime {
        var now = 0L
        fun advance(ms: Long) { now += ms }
    }

    /** 每次探测耗时 costMs、拿到 contentType 的假探针 */
    private fun reply(t: FakeTime, contentType: String?, costMs: Long = 2_000L): suspend (String) -> String? =
        { _ -> t.advance(costMs); contentType }

    /** 每次探测耗时 costMs、抛网络异常的假探针 */
    private fun failing(t: FakeTime, costMs: Long = 2_000L): suspend (String) -> String? =
        { _ -> t.advance(costMs); throw IOException("timeout") }

    @Test
    fun `后缀命中就一次网络都不发`() = runTest {
        var calls = 0
        val t = FakeTime()
        val probe: suspend (String) -> String? = { _ -> calls++; t.advance(2_000); "application/x-mpegURL" }
        val kind = StreamProbe(probe = probe, clock = { t.now }).kind("https://a.com/x/index.m3u8")
        assertEquals(StreamKind.HLS, kind.kind)
        assertEquals(0, calls)
        assertEquals(0L, kind.probeMs)
        assertEquals(0, kind.attempts)
    }

    @Test
    fun `直连后缀不探测直接定 progressive`() = runTest {
        var calls = 0
        val t = FakeTime()
        val probe: suspend (String) -> String? = { _ -> calls++; null }
        val kind = StreamProbe(probe = probe, clock = { t.now }).kind("https://a.com/x/y.mp4")
        assertEquals(StreamKind.PROGRESSIVE, kind.kind)
        assertEquals(0, calls)
    }

    @Test
    fun `无后缀时探测一次成功就定型`() = runTest {
        val t = FakeTime()
        val kind = StreamProbe(probe = reply(t, "application/vnd.apple.mpegurl"), clock = { t.now })
            .kind("https://play.hhuus.com/play/penlQx5b")
        assertEquals(StreamKind.HLS, kind.kind)
        assertEquals(1, kind.attempts)
        assertEquals(2_000L, kind.probeMs)
    }

    @Test
    fun `无后缀且响应是 mp4 就定 progressive`() = runTest {
        val t = FakeTime()
        val kind = StreamProbe(probe = reply(t, "video/mp4"), clock = { t.now })
            .kind("https://a.com/share/ff5f900bac84c058978c6b16f895131f")
        assertEquals(StreamKind.PROGRESSIVE, kind.kind)
        assertEquals(1, kind.attempts)
    }

    @Test
    fun `瞬时失败还有一次机会`() = runTest {
        var calls = 0
        val t = FakeTime()
        val probe: suspend (String) -> String? = { _ ->
            calls++
            t.advance(500)
            if (calls == 1) throw IOException("connection reset") else "application/x-mpegURL"
        }
        val kind = StreamProbe(probe = probe, clock = { t.now }).kind("https://a.com/share/x")
        assertEquals(StreamKind.HLS, kind.kind)
        assertEquals(2, kind.attempts)
        assertEquals(1_000L, kind.probeMs)
    }

    @Test
    fun `两次都失败保守按 HLS`() = runTest {
        // 与改前同一兜底：猜错最坏是这条线判死换线，比把 m3u8 喂给直连解析器强
        val t = FakeTime()
        val kind = StreamProbe(probe = failing(t), clock = { t.now }).kind("https://a.com/share/x")
        assertEquals(StreamKind.HLS, kind.kind)
        assertEquals(2, kind.attempts)
        assertEquals(4_000L, kind.probeMs)
    }

    @Test
    fun `探测预算花穿就不再重试`() = runTest {
        // 第一次就慢到把 4s 预算吃干，第二次不够 2s 封顶——就此收口，保守按 HLS
        val t = FakeTime()
        val kind = StreamProbe(probe = failing(t, costMs = 4_000L), clock = { t.now })
            .kind("https://a.com/share/x")
        assertEquals(StreamKind.HLS, kind.kind)
        assertEquals(1, kind.attempts)
        assertEquals(4_000L, kind.probeMs)
    }

    @Test
    fun `探测总时长不许超过独立预算`() = runTest {
        // costMs 取 3_900：第二次只差 100ms 就能重试，但按 PROBE_ATTEMPT_MS 算不够一次封顶——必须收口。
        // 这条是预算不变量的钉子：探测再怎么慢也不许把整条线路的预算顺走
        val t = FakeTime()
        val kind = StreamProbe(probe = failing(t, costMs = 3_900L), clock = { t.now })
            .kind("https://a.com/share/x")
        assertEquals(1, kind.attempts)
        assertTrue("探测花了${kind.probeMs}ms，超出独立预算${PlayStartBudget.PROBE_BUDGET_MS}ms",
            kind.probeMs <= PlayStartBudget.PROBE_BUDGET_MS)
    }

    @Test
    fun `探测被取消时不许吞掉取消`() = runBlocking {
        // 退出播放页/换线时协程取消：这一条必须真传播，否则"可取消"是假的。
        // 用 runBlocking 而不是 runTest——runTest 里让测试协程本身抛取消会被框架当成"测试被取消"，判不出红绿
        var propagated: CancellationException? = null
        try {
            StreamProbe(
                probe = { _: String -> throw CancellationException("probe-cancelled") },
                clock = { 0L }
            ).kind("https://a.com/share/x")
        } catch (e: CancellationException) {
            propagated = e
        }
        assertNotNull("取消被 StreamProbe 吞掉了", propagated)
        assertEquals("probe-cancelled", propagated!!.message)
    }
}
```

Run: `./gradlew :app:testDebugUnitTest --tests 'com.redtv.tv.feature.player.StreamProbeTest' 2>&1 | tail -20`
Expected: 编译失败 `Unresolved reference: StreamProbe`

- [ ] **Step 4: 实现 StreamProbe**

`StreamProbe.kt` 全文：

```kotlin
package com.redtv.tv.feature.player

import android.os.SystemClock
import android.util.Log
import com.redtv.tv.core.util.HttpClient

/**
 * 起播前的类型探测编排。三条规矩：
 * ① 后缀能定类型就一次网络都不发（预置库 86.15% 走这条）；
 * ② 定不了才探，且探测有自己的独立预算 4s，不许再顺走整条线路的预算；
 * ③ 探测全失败时保守按 HLS，并留一行日志——这是改前就有的兜底口径（FLOW-4）。
 */
internal class StreamProbe(
    private val probe: suspend (String) -> String? = { HttpClient.probeContentType(it) },
    private val clock: () -> Long = { SystemClock.elapsedRealtime() }
) {

    /** 定型结果 + 这次探测花了多久、发了几次（埋点与设备轮判据都读这三个数） */
    internal class Kind(val kind: StreamKind, val probeMs: Long, val attempts: Int)

    suspend fun kind(url: String): Kind {
        val decided = PlayStartBudget.kindFromUrl(url)
        if (decided != StreamKind.UNKNOWN) return Kind(decided, 0L, 0)

        val startMs = clock()
        var attempts = 0
        var lastError: Exception? = null
        while (PlayStartBudget.probeAttemptsLeft(clock() - startMs, attempts) > 0) {
            attempts++
            try {
                val contentType = probe(url)
                val hls = PlayStartBudget.hlsFromContentType(contentType)
                return Kind(if (hls) StreamKind.HLS else StreamKind.PROGRESSIVE, clock() - startMs, attempts)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                lastError = e
            }
        }
        Log.w(TAG, "起播探测 ${attempts} 次未获响应头，保守按 HLS: ${lastError?.message}")
        return Kind(StreamKind.HLS, clock() - startMs, attempts)
    }

    private companion object {
        const val TAG = "PlayStart"
    }
}
```

Run: `./gradlew :app:testDebugUnitTest --tests 'com.redtv.tv.feature.player.StreamProbeTest' 2>&1 | tail -12`
Expected: `BUILD SUCCESSFUL`，`tests="9" failures="0"`

- [ ] **Step 5: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/util/HttpClient.kt app/src/test/java/com/redtv/tv/core/util/HttpClientTest.kt \
        app/src/main/java/com/redtv/tv/feature/player/StreamProbe.kt app/src/test/java/com/redtv/tv/feature/player/StreamProbeTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(player): 起播探测改可取消挂起，独立 4s 预算"
```

---

## Task 3: 起算时刻从「决定试这条线」打点

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/feature/player/PlayerContract.kt`（`PlayerUiState` 加字段）
- Modify: `app/src/main/java/com/redtv/tv/feature/player/PlayerViewModel.kt`（`playOnCurrentLine`）
- Modify: `app/src/test/java/com/redtv/tv/feature/player/PlayerViewModelTest.kt`（加 2 条）

**Interfaces:**
- Consumes: 无新依赖
- Produces: `PlayerUiState.routeStartAtMs: Long`（默认 `0L`）；`PlayerViewModel` 构造函数尾部新增带默认值的 `private val clock: () -> Long = { SystemClock.elapsedRealtime() }`；`playOnCurrentLine(episodeIndex, resumeSec, routeStartAtMs: Long = clock())`

- [ ] **Step 1: 写失败测试**

在 `PlayerViewModelTest.kt` 里紧跟现有 `private fun newVm(...)` 之后加一个带时钟的构造辅助（文件已有 `newVm`、`playInfo`、`testDispatcher`、`repo` 全部复用，别新造）：

```kotlin
    /** 起播预算必须用注入时钟：`app/build.gradle.kts:99` 开了 isReturnDefaultValues，
     *  JVM 里 SystemClock.elapsedRealtime() 恒返回 0——拿默认时钟的话这两个用例是假绿 */
    private fun newVmTimed(clock: () -> Long) =
        PlayerViewModel(repo, videoId = 100, episodeIndex = 1, resumeSec = 0, lineKey = null, clock = clock)
```

再在文件末尾（最后一个 `@Test` 之后、类右括号之前）追加两条用例——桩的形状照抄现有 `播放中途失败在线时换线续播`：

```kotlin
    @Test
    fun `发牌时把起播预算起算时刻写进状态`() = runTest(testDispatcher) {
        var phase = 5_000L
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))

        val vm = newVmTimed { phase }
        advanceUntilIdle()

        assertEquals(5_000L, vm.uiState.value.routeStartAtMs)
    }

    @Test
    fun `换线后起算时刻按新时刻重新打点`() = runTest(testDispatcher) {
        // 预算是"每条线路"一份：换线不重新打点，第二条线拿到的是上一条烧剩下的残值
        var phase = 5_000L
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("https://a/1.m3u8", "1#线路A"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVmTimed { phase }
        advanceUntilIdle()
        assertEquals(5_000L, vm.uiState.value.routeStartAtMs)

        phase = 9_000L
        vm.onPlaybackFailed(resumeSec = 250)
        advanceUntilIdle()

        assertEquals("1#线路A", vm.uiState.value.lineKey)
        assertEquals(9_000L, vm.uiState.value.routeStartAtMs)
    }
```

Run: `./gradlew :app:testDebugUnitTest --tests 'com.redtv.tv.feature.player.PlayerViewModelTest' 2>&1 | tail -20`
Expected: 编译失败 `Unresolved reference: routeStartAtMs` 与 `No parameter with name 'clock'`

- [ ] **Step 2: 实现**

`PlayerContract.kt` 的 `PlayerUiState` 末尾（`goneTitle` 之后）加：

```kotlin
    /**
     * 「决定试这条线」的时刻（elapsedRealtime）。起播总预算从这里起算——
     * 放在状态里而不是播放页里取，是因为地址到手之前还有一段读库/取地址的时间，
     * 那段也是这条线路花的。
     */
    val routeStartAtMs: Long = 0L
```

`PlayerViewModel.kt` 三处改动（其余一律不动）：

1. import 补 `android.os.SystemClock`。
2. 构造函数尾部加时钟（`factory` 不传，走默认）：

```kotlin
class PlayerViewModel(
    private val repository: LocalRepository,
    videoId: Long,
    episodeIndex: Int,
    resumeSec: Int,
    lineKey: String?,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() }
) : ViewModel() {
```

3. `playOnCurrentLine` 签名加带默认值的起算时刻，并把它连同发牌一起落进状态：

```kotlin
    private fun playOnCurrentLine(
        episodeIndex: Int,
        resumeSec: Int,
        routeStartAtMs: Long = clock()
    ) {
        _uiState.update {
            it.copy(
                episodeIndex = episodeIndex, resumeSec = resumeSec, isLoading = true,
                errorMessage = null, streamUrl = null, routeStartAtMs = routeStartAtMs
            )
        }
```

（改前 `:186` 是一整行 `it.copy(episodeIndex = episodeIndex, resumeSec = resumeSec, isLoading = true, errorMessage = null, streamUrl = null)`，参数换行只是为了塞进第六个字段，不改任何既有取值。）

后面的 `viewModelScope.launch { repository.requestPlay(...) ... }` 整段不动：`streamUrl` 只在这条链上被写成非 null（`PlayerViewModel.kt:197` 是全仓唯一写点，动手前用 `grep -rn "streamUrl =" app/src/main` 复核一次），所以起算时刻与地址天然配对，不需要额外的空值防御。

`playOnCurrentLine` 的三个调用点（`:131` 补读详情后、`:140` `play()` 直发、`:233` `switchToNextLine()`）都不传第三个参数——每次「决定试一条线」都当场重新打点，这正是 Task 3 第二条用例钉的行为。动手前先 `grep -n "playOnCurrentLine(" app/src/main/java/com/redtv/tv/feature/player/PlayerViewModel.kt` 复核调用点数（本轮取证时为 3 处 + 1 处定义）。

- [ ] **Step 3: 跑到全绿**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.redtv.tv.feature.player.PlayerViewModelTest' 2>&1 | tail -12`
Expected: `BUILD SUCCESSFUL`，`failures="0"`（原有 + 2）

- [ ] **Step 4: 提交**

```bash
git add app/src/main/java/com/redtv/tv/feature/player/PlayerContract.kt \
        app/src/main/java/com/redtv/tv/feature/player/PlayerViewModel.kt \
        app/src/test/java/com/redtv/tv/feature/player/PlayerViewModelTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(player): 起播预算起算时刻随发牌落进状态"
```

---

## Task 4: 播放页接线（删 sniffHls，看门狗吃剩余预算）

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt:388-417`（起播 effect）、`:94`（删私有常量）、`:113`（`STALL_TAG` 旁加 `PLAY_START_TAG`）、`:67`（删未用 import）、`:759-779`（删 `sniffHls` 及其 KDoc）
- Modify: `app/src/main/java/com/redtv/tv/feature/player/FirstReportPlan.kt:6-7`（注释里「由 sniffHls 最坏 ≈24.4s 推得」的出处已不存在，改指本轮预算）

**Interfaces:**
- Consumes: `StreamProbe().kind(url)`（Task 2）、`PlayStartBudget.startTimeoutMs` / `START_POLL_MS`（Task 1）、`state.routeStartAtMs`（Task 3）
- Produces: logcat tag `PlayStart`，每个起播尝试一行埋点（供设备轮直读）

- [ ] **Step 1: 替换起播 effect**

`PlayerScreen.kt` 里 `// token 到手即起播...` 那一段（388–417 行）整段换成：

```kotlin
    // 起播：后缀能定类型就不探测；探测与看门狗共用一条线路的总预算（最坏 19 秒，改前 39.4 秒）
    LaunchedEffect(state.streamUrl) {
        val url = state.streamUrl ?: return@LaunchedEffect
        val dsFactory = DefaultDataSource.Factory(context)
        // 线路入口可能是 m3u8（服务端 200+x-mpegURL）也可能是直连 mp4（302 到 /seg），喂错解析器就是黑屏
        val probed = withContext(Dispatchers.IO) { streamProbe.kind(url) }
        val mediaItem = MediaItem.fromUri(url)
        val mediaSource = if (probed.kind == StreamKind.HLS) {
            HlsMediaSource.Factory(dsFactory).createMediaSource(mediaItem)
        } else {
            ProgressiveMediaSource.Factory(dsFactory).createMediaSource(mediaItem)
        }
        player.setMediaSource(mediaSource)
        skip.cancel()
        pendingSeekMs = null
        if (state.resumeSec > 0) player.seekTo(state.resumeSec * 1000L)
        everReady = false
        // 换集＝新的一格：上一集的暂停意图和"已看完"收尾都不能带过来
        userPaused = false
        seriesEnded = false
        player.prepare()
        poke()
        val spentMs = android.os.SystemClock.elapsedRealtime() - state.routeStartAtMs
        val limit = PlayStartBudget.startTimeoutMs(spentMs)
        Log.i(
            PLAY_START_TAG,
            "起播尝试 kind=${probed.kind} 探测${probed.probeMs}ms/${probed.attempts}次 " +
                "线路已花${spentMs}ms 看门狗${limit}ms"
        )
        var waited = 0L
        while (waited < limit) {
            delay(PlayStartBudget.START_POLL_MS)
            waited += PlayStartBudget.START_POLL_MS
            if (player.playbackState == Player.STATE_READY) return@LaunchedEffect
        }
        failLine("起播超时${limit / 1000}s", state.resumeSec)
    }
```

在文件顶部已有私有常量区（`:94` 附近）：删掉 `private const val START_TIMEOUT_MS = 15_000L`（它的口径已并入 `PlayStartBudget`，留两份必然漂移）；在 `val player = ...` 之类的组合根位置（与 `skip`/`skipTick` 同级，非 @Composable 局部可放文件末尾单例）加：

```kotlin
/** 起播类型探测的进程内单例：无状态，探针用默认（走 HttpClient） */
private val streamProbe = StreamProbe()
```

埋点 tag 沿用本项目既有写法（`STALL_TAG` 在 `:113`），在它旁边加一行，别在 effect 里写字面量：

```kotlin
/** 起播尝试埋点：一条线路一次，设备轮按这个 tag 直读探测耗时与是否被取消 */
private const val PLAY_START_TAG = "PlayStart"
```

再删文件末尾的 `sniffHls`（连同 759–763 行那段 KDoc，整块 759–779）——它的三条职责已分别由 `PlayStartBudget.kindFromUrl`、`StreamProbe`、`HttpClient.probeContentType` 承担。**`PlayerScreen.kt:67` 的 `import com.redtv.tv.core.util.HttpClient` 在删掉 `sniffHls` 后就成了未用 import（当场 `grep -n "HttpClient" app/src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt` 复核，只剩 import 一行就删掉它），lint 会新增一条 warning。**

**`HttpClient.probeGet` / `probeClient` 一律不许删**：`core/player/HlsAdSkimmer.kt:113` 还在用（播放表解析走的是另一条链，不在这次预算里）。

`FirstReportPlan.kt:6-7`（注释里「由 sniffHls 最坏 ≈24.4s 推得」的出处本轮被删掉）改成指向本轮口径。**只动这两行，且只动「8–24 秒」和那个括号里的出处**：同一句后面「原先直接静默跳过，于是第一条留痕要等到 20 秒——」讲的是首报计划自己的历史，本轮首报行为不变、这句话仍然成立，**不许顺手删掉**（Task 4 派活前 controller 核出的 brief 缺陷：原替换块把这句历史删了）。

原文两行：

```kotlin
 * 起播 5 秒先落一条进度，之后每 15 秒跟一次。弱线首帧可达 8–24 秒（由 sniffHls 最坏 ≈24.4s 推得，
 * 设备侧未证实），5 秒到点多半还没在播；原先直接静默跳过，于是第一条留痕要等到 20 秒——
```

替换后两行（仍是两行，行尾那句原样保留）：

```kotlin
 * 起播 5 秒先落一条进度，之后每 15 秒跟一次。弱线首帧可达 8–19 秒（单线起播总预算见 PlayStartBudget.ROUTE_START_BUDGET_MS，
 * 改前探测与看门狗各花各的、最坏相加 39.4s，设备侧未证实），5 秒到点多半还没在播；原先直接静默跳过，于是第一条留痕要等到 20 秒——
```
（首报计划本身的行为本轮不变。）

**两条硬带入项**（Task 1/2/3 收口后 controller 核出，接线时必须守住，本 Task 不新增代码来迁就）：

1. `StreamProbe` 的 4 秒探测预算**从它自己的起点算**（`StreamProbe.kt` 里 `kind()` 开头 `val startMs = clock()`），它不知道这条线路在此之前已经花了多久。`4000 + 15000 == 19000` 这条不变量只在「探测起于起线时刻」时成立。所以本 Task 的接线必须让探测紧跟在 `state.routeStartAtMs` 所代表的那次发牌之后发生（就是现在这个 `LaunchedEffect(state.streamUrl)` 的第一件事），并且看门狗用 `startTimeoutMs(elapsedSinceRouteStart)` 兜住整条线路——这两点上面的替换块已经满足，**不要改动探测的位置或把 `spentMs` 取成探测自身的耗时**。
2. **不许把探测提前到 `fetchDetail` / 取地址之前**。起算时刻打在「决定试这条线」，地址到手前的本地读库也归这条线路的预算；把探测挪到地址之前会拿不到 url，且会让 `routeStartAtMs` 与 `streamUrl` 失去配对（Task 3 的打点正是靠 `streamUrl` 唯一写点撑住的）。

**本 Task 不许改动的四处**（spec 改法 5 + 验收 3/4 就靠它们撑着，动了就是越界）：

1. `PlayerScreen.kt:223-231` 的 `failLine()` —— 判死前的 `shouldAbandonLine(READY, isPlaying)` 复核原样保留，超时出口仍然走它，不在起播 effect 里自己写换线。
2. `PlayerContract.kt:90` 的 `shouldAbandonLine` 与 `app/src/test/.../AbandonGuardTest.kt` 四条用例 —— 一个字都不动。
3. `PlayerScreen.kt` 里 `LaunchedEffect(state.streamUrl, state.errorMessage) { if (state.streamUrl == null || state.errorMessage != null) player.stop() }` —— 验收 4「旧流停止、不在错误页下面恢复播放」就是这一句。
4. 卡顿监控那个 `LaunchedEffect(state.streamUrl)`（连续 10s / 窗口累计 25s 三条阈值）—— 本轮只管起播前，播放中途的判死口径不变。

- [ ] **Step 2: 编译 + 全量单测**

```bash
./gradlew :app:compileDebugKotlin 2>&1 | tail -8
./gradlew cleanTest :app:testDebugUnitTest 2>&1 | tail -12
grep -h -o 'tests="[0-9]*"' app/build/test-results/testDebugUnitTest/*.xml | awk -F'"' '{s+=$2} END{print "tests="s}'
grep -h -o 'failures="[0-9]*"' app/build/test-results/testDebugUnitTest/*.xml | awk -F'"' '{s+=$2} END{print "failures="s}'
grep -h -o 'errors="[0-9]*"' app/build/test-results/testDebugUnitTest/*.xml | awk -F'"' '{s+=$2} END{print "errors="s}'
grep -h -o 'skipped="[0-9]*"' app/build/test-results/testDebugUnitTest/*.xml | awk -F'"' '{s+=$2} END{print "skipped="s}'
```
Expected: **706 tests / 0 failures / 0 errors**——本 Task 只接线、不新增用例，706 是 Task 3 收口后的现值（2026-10-23 当场数：`grep -rc "@Test" app/src/test --include=*.kt` 求和 = 706 = 起线 680 + 12（PlayStartBudget）+ 2（HttpClient）+ 9（StreamProbe）+ 1（StreamProbe 修复轮）+ 2（PlayerViewModel））。若数字对不上，先 `git log --oneline -3` 确认没漏掉前三个 Task 的提交，再报出来，别改这一行来迁就实测（计数一律用 grep+awk，**不要用 `node -e` 聚合**——那个坑已记在 [[reference-build-env]]）

- [ ] **Step 3: 提交**

```bash
git add app/src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(player): 起播接预算化探测，单线最坏 19s（改前 39.4s）"
```

---

## Task 5: 变异取证 + 门禁 + 出包

每条**先证明有牙再还原**，还原后按 md5 对齐（同一份源码两次 debug 构建 md5 可以不同，所以还原本必须拿「本机包 == 设备 base.apk + 行为复绿」双证，见 [[reference-build-env]]）。

- [ ] **Step 1: 五处变异（逐条单独跑，逐条必须变红）**

| # | 变异 | 预期变红的用例 |
|---|---|---|
| M1 | `kindFromUrl` 里 `endsWith(".m3u8")` 改成 `contains(".m3u8")` | `把 m3u8 只当路径中间一段不算后缀` |
| M2 | `startTimeoutMs` 去掉 `coerceIn` 的下限（`.coerceAtMost(START_TIMEOUT_MS)`） | `看门狗拿总预算减去这条线已经花掉的`（19s/60s 两档） |
| M3 | `probeAttemptsLeft` 把 `2 - attemptsUsed` 改成 `1 - attemptsUsed` | `瞬时失败还有一次机会` |
| M4 | `StreamProbe.kind` 里删掉「后缀命中直接返回」那段 | `后缀命中就一次网络都不发`、`直连后缀不探测直接定 progressive` |
| M5 | `probeContentType` 删掉 `cont.invokeOnCancellation { call.cancel() }` | **JVM 侧无牙**（真取消只在设备轮 D7 直读）→ 明确记为「仪器限制」，不许写成已验证 |
| M6 | `probeAttemptsLeft` 去掉时间维（直接 `return 2 - attemptsUsed`） | `探测预算花穿就不再重试`（StreamProbeTest:110）、`探测总时长不许超过独立预算`（:121）；`瞬时失败还有一次机会`（:85）属次数维，M6 下仍绿是预期的 |
| M7 | `StreamProbe.kind` 的 catch 里删掉 `CancellationException` 先判先重抛 | `探测被取消时不许吞掉取消`（StreamProbeTest:133，用 runBlocking） |
| M8 | `startProbeClient` 三档超时任改一档（如 read 2s→8s） | `起播探测档单次封顶两秒`（HttpClientTest:38） |

M1–M4、M6–M8 每条都必须看到指定用例变红；M5 在 JVM 里证不了（假探针不会真挂起），只能靠设备轮 D7 的取消传播判据，取证表里按「未覆盖/JVM 无牙」写。M6–M8 是 Task 2 评审轮补的（原清单只覆盖了五分之一的新断言，「新写的断言先跑变异版」这条验收线不够）。

```bash
rm -rf app/build/test-results/testDebugUnitTest   # 变异取证前先删旧结果：编译失败不重写 XML，上一轮 failures 会冒充证据
# 逐条改→跑→记录→还原
./gradlew :app:testDebugUnitTest --tests 'com.redtv.tv.feature.player.PlayStartBudgetTest' --tests 'com.redtv.tv.feature.player.StreamProbeTest' 2>&1 | tail -8
```

- [ ] **Step 2: 还原核对 + lint + 出包**

```bash
./gradlew :app:testDebugUnitTest 2>&1 | tail -6      # 全绿
./gradlew :app:lintRelease 2>&1 | tail -6            # 只看 error=0；warning 数按实跑报告
./gradlew :app:assembleRelease 2>&1 | tail -6
ls -la app/build/outputs/apk/release/
md5sum app/build/outputs/apk/release/*.apk
```

- [ ] **Step 3: 体积与包内不变量**

```bash
APK=app/build/outputs/apk/release/app-release.apk
unzip -l "$APK" | awk 'NF>3 {print $1" "$4}' | sort > "$TEMP/w2_entries_new.txt"
# 解开件一律落到 $TEMP，不在仓库的 build 目录里 mkdir/rm
mkdir -p "$TEMP/w2_apkchk" && cd "$TEMP/w2_apkchk" && jar xf "$OLDPWD/$APK" assets/redtv.db resources.arsc
md5sum assets/redtv.db resources.arsc && ls -l assets/redtv.db resources.arsc
```
Expected（**2026-10-23 当场实测**：上一轮 Paging 包 `fcf51f66…` 解开后 `assets/redtv.db` = `7d1e24f77b5f9e7b0342c29f839ab00f`（15,364,096 B）、`resources.arsc` = `376e599a972af1cb7caef8ef029acc4a`（694,128 B），与交付包 `b533adc5…` 同值）：
- `assets/redtv.db` = `7d1e24f77b5f9e7b0342c29f839ab00f`
- `resources.arsc` = `376e599a972af1cb7caef8ef029acc4a`

两个 md5 任一变红就是本轮越界（片库或界面资源被动过），**必须先停下来查，不许带着改动进设备轮**。体积差按条目级归因（`comm -3` 比对新旧 entries 清单，只报变化的条目名与字节数）写进文档。

---

## Task 6: 雷电设备轮 D1–D7 + G1/G2（一轮一包一纪元）

判据 **D1–D6 就是 spec 改法 6 点名的六类场景**，一条都不许换成别的；D7 与 G1/G2 是本轮自加的（取消传播、UI/功能零变化、无崩溃）。

**Files:**
- Create: `docs/superpowers/specs/evidence/2026-10-23-play-start-budget/SUMMARY.md` + 原始件同目录

**靶子先选好**（离线查，不动设备；无后缀线路的形状决定 D2/D3 有没有靶子）：

```bash
export PATH="/c/Users/Administrator/AppData/Local/Android/Sdk/platform-tools:$PATH"
cp app/src/main/assets/redtv.db "$TEMP/w2_asset.db"
# ① 全部线路都无后缀的片（D2/D3/D4/D7 靶子候选）
sqlite3 -readonly "$TEMP/w2_asset.db" "select pl.video_id, v.name, count(*) from tb_play_line pl join tb_video v on v.id=pl.video_id where pl.deleted=0 and v.deleted=0 and lower(pl.play_url) not like '%.m3u8%' group by pl.video_id order by 3 desc limit 8;"
# ② 逐条串行问一遍响应形态，挑出一条真会落到 mp4 的（302 或 200+video/mp4 都算 D3/D2 靶子）
curl -o /dev/null -s -w "%{http_code} %{content_type} %{url_effective}\n" -L -A "OkHttp/4.12.0" --max-time 12 "<候选 play_url>"
```
再取一部 `.m3u8` 线健康的当 D1 靶子。**把片名 + video_id + 那条地址的响应形态（状态码/content_type）写进 SUMMARY 起手身份件**；`curl` 回 403 不能当「这线死了」的证据（UA 口径不同），只用来选靶子。

**设备轮步骤（每步成对截图 + 分段时间戳日志落盘）**：

```bash
export PATH="/c/Users/Administrator/AppData/Local/Android/Sdk/platform-tools:$PATH"
adb connect 192.168.1.52:5555; adb devices -l
adb shell cat /proc/sys/kernel/random/boot_id                    # 纪元，必须与上一轮不同
adb install -r app/build/outputs/apk/release/app-release.apk    # 包名固定是 app-release.apk，没有版本号后缀
adb shell pm path com.redtv.tv                                   # 先拿路径
adb pull <base.apk 路径> /tmp/w2_device.apk && md5sum /tmp/w2_device.apk   # 只能 pull，exec-out cat 给假 md5
adb logcat -c
```

每一次起播尝试按这一套（一次一条命令，**不新建脚本文件**）：

```bash
# ① 起手身份：清日志 + 起 App，等首页出来
adb logcat -c
adb shell am start -n com.redtv.tv/.MainActivity
# ② 遥控器走到目标卡片：【下】/【右】逐次按，每按一次 dump 一次焦点读题名，确认落在靶子片上
adb shell input keyevent 20                                      # DPAD_DOWN
MSYS2_ARG_CONV_EXCL='*' adb shell uiautomator dump /dev/tty | grep -o 'focused="true"[^>]*text="[^"]*"'
# ③ 按【确定】进详情→再进播放器（本轮判据都从这里开始计时）
adb shell input keyevent 23                                      # DPAD_CENTER
# ④ 起播段日志整段落盘（threadtime 带时间戳，按本轮 pid 过滤外来行）
adb shell pidof com.redtv.tv
adb logcat -d -v threadtime | grep -E "PlayStart|PlayerStall" > "$TEMP/w2_d1_round1.log"
# ⑤ 成对截图：一张进播放器瞬间、一张判死/换线瞬间（两条 PlayStart 的时间戳差就是这条线的实际耗时）
adb exec-out screencap -p > "$TEMP/w2_d1_before.png"
adb exec-out screencap -p > "$TEMP/w2_d1_after.png"
# ⑥ 崩溃单独查（只认 crash buffer 的 FATAL）
adb logcat -b crash -d | grep -c FATAL                           # 必须 0
```

D7（探测可取消）就是第 ③ 步之后**立刻**补一条 `adb shell input keyevent 4`（BACK），再看 `PlayStart` 那一行到底有没有打出来。

| 判据 | spec 出处 | 内容 | 落地口径 |
|---|---|---|---|
| D1 | 改法6·真实 HLS | `.m3u8` 线路正常起播 | `PlayStart` 一行 `kind=HLS 探测0ms/0次`，且画面出首帧（截图成对） |
| D2 | 改法6·真实 MP4 | 无后缀但响应是 `video/mp4` 的线走直连解析器 | `kind=PROGRESSIVE 探测XXXXms/1次`，且**出首帧不判死**（验收 2 的设备侧正证） |
| D3 | 改法6·302 跳转 MP4 | 探测跟随 302 后定型为 PROGRESSIVE | 同 D2 读数；靶子选不出 302 形态时按「未覆盖」写，**不许用 D2 顶** |
| D4 | 改法6·探测超时 | 探测拿不到响应头 | `探测XXXXms/2次`（XXXX ≤ 4000）+ 一行 `起播探测 2 次未获响应头，保守按 HLS`；该线判死到「触发换线」间隔 ≤19s；换线后**集数与续播秒不变**（`触发换线: […] 续播点Ns` 的 N 就是失败位置，验收 1） |
| D5 | 改法6·首线失败后二线可播 | 自动换源救回来 | 提示「该线路无法播放，已自动切换到线路N」逐字出现，且第 N 条线出首帧 |
| D6 | 改法6·全部线路失败 | 换线用尽落错误页 | 错误页那句「所有线路都无法播放，请稍后重试或按返回键更换线路」照旧；**错误页下面不再有画面恢复播放**（验收 4：等 ≥20s 看一次截图是否仍是错误页） |
| D7 | 本轮自加（M5） | 探测可取消 | 起播瞬间按【返回】退出：`PlayStart` 该行不再出现，且该次尝试没有「探测 2 次未获响应头」告警（协程真被取消）。**做不到直读时按「未覆盖」写，不写已验证** |
| G1 | 硬约束 | 界面/功能零变化 | 表头文案、错误页文案、换线提示逐字与交付包一致；成对截图与交付包轮同位对比 |
| G2 | 硬约束 | 无崩溃 | `logcat -b crash` FATAL = 0 |

**每条判据都要跑 ≥2 轮**（[[feedback-device-fix-acceptance-bar]]：一次成功不算修好），报「版本×机型×轮次×落地数」。

**不许写成已验证的**：D3 选不出 302 靶子、D7 无直读手段时，一律记「仪器未覆盖」；真机（路线 A 两台测试机通/真机零台）本轮仍不出具真机读数。

---

## Task 7: 文档与收口（不打版）

- [ ] RELEASES.md 新增一节（沿用本轮 Paging 那节的写法）：摸底表、39.4→19 的预算表、提交链、门禁读数、体积条目级归因、变异 M1–M5（含 M5 只能设备验）、设备轮 D1–D7 + G1/G2 落地数、**没证明到的**、交付态（HEAD ≠ 交付包，未 push、未 tag、未打版）。
- [ ] 记忆更正：[[project-release-ship]] 的领先条数一律现跑 `git rev-list --count 150e3ec..HEAD`；播放器相关记忆补「起播总预算 19s」新口径。
- [ ] 工单 #459 置 completed，向用户报「版本×机型×轮次×落地数」。
