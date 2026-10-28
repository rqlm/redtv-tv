# MOD-1 人工裁决闭环（REVLOOP）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把「先跑模型、再把有疑虑的一部一部用对答方式裁留/不留、裁完当场进教材并重训」这条流程做成一个**开发期电脑侧工具**（`:tools:trainer` 里的 `review` 任务 + 本地网页窗口），并在 `agents.md` 里把它固化为**每次改教材前必须走一遍**的流程。

**Architecture:** 三层。**纯核心**（`ReviewQueue`/`ReviewReconcile`/`ReviewAbsorption`/`ReviewPreflight`/`RequestGuard`/`ReviewPage`）全是无 IO 的函数，8 条纯单测 + 变异守卫钉住判定口径；**设备与文件层**（`LibrarySource`/`ReviewEvidence`/`AssetTombstone`/`ReviewLedger`/`ReviewPurgeTable`/`Retrain`）只做「读、写、调命令」，把口径交给纯核心；**会话层**（`ReviewSession`）把两者接成状态机，`ReviewServer` 只负责 HTTP 与门卫。App 侧只多一条启动迁移 `ReviewPurgeMigration`：读 assets 里的 `review_purges.tsv`，用现有 DAO 四句 SQL 打墓碑，靠 prefs 里的 sha256 做幂等。

**Tech Stack:** Kotlin 1.9（JVM，`:tools:trainer` 纯 Java 模块）+ sqlite-jdbc 3.41.2.2 + opencc4j 1.8.0 + JUnit4 4.13.2 + JDK `com.sun.net.httpserver`；App 侧 Kotlin + Room 2.6.1；构建钉 Gradle 8.7 + JDK17（`~/.gradle/gradle.properties` 的 `org.gradle.java.home`，升级提示一律不接受）。

**Spec:** [`docs/superpowers/specs/2026-10-26-mod1-review-loop-design.md`](../specs/2026-10-26-mod1-review-loop-design.md)（2026-10-26，用户已审阅并回复「可以」）。spec §3 的 D1–D15 是已裁决策，实现者**不得重开**。

## Global Constraints

- **红线**：非红色主题一律不收；「在片单」≠ 保留理由；内容裁决权在用户——工具只呈现，不代替裁。
- **功能不变 + UI 不变**：App 侧只新增一条启动迁移，不加任何可见控件、不改任何文案、不动选线 SQL。
- **不碰 Room schema**：不新增表/字段、不升 schema version、不做版本迁移；`review_purges.tsv` 是 assets 数据件，不是表。
- **不追加 `RedLinePurgeMigration.PURGES`**：复查清退走独立迁移（D8），两张表各管各的口径。
- **不引新依赖**：`:tools:trainer` 只加一个 `review` JavaExec 任务；HTTP 用 JDK 自带的 `com.sun.net.httpserver`。
- **git**：不 `push`、不打 tag、不改 git config；提交一律 `git -c user.name=redtv-dev -c user.email=dev@redtv.local commit`。**T1–T8 每个 Task 末尾都要先向用户请示提交，未获放行不提交**（spec §15）。
- **不装机、不打版**：`ReviewPurgeMigration` 只写代码 + JVM 单测；设备轮与 bump/tag/归档 APK 由用户另行裁定。
- **永久禁止新建脚本文件**：只允许写 `.sql` / `.txt` / `.tsv` 数据件，落 `C:/tmp`；其余一律内联 shell 命令。
- **禁跑** `connectedAndroidTest`（护片库）。
- **只读旧库不许当数据源**：每次 `review` 必须强制拉一次设备库（D4）；拉不到就退出，绝不退回上一次拉回的副本或 asset 库糊弄。
- **`labels.tsv` 是唯一裁决台账**（D10）：就地改写，不新建第二份台账；台账之外的生成件（`review_purges.tsv`、`corpus.tsv`、模型、回测报告）一律不许手改（D12）。
- **不可撤销**（D11）：标「不留」即当场清退 asset 库 + 重写派生表，没有 undo 按钮，只有 `C:/tmp` 里的 asset 备份。
- **日志脱敏**：网页与终端只打题名/年份/主机名，不打 token 原文（只在启动时打印一次给用户点）。

## 关键事实（本会话实测，写死在计划里供核对）

| 读数 | 值 | 出处 |
|---|---|---|
| 随包模型 md5 | `9210264c87e8d7bf17f832d6f6e58cfa` | 2026-10-28 并回三件 + 重训后现取（smoke.md §8.1） |
| 随包模型体积 / 特征数 | 46,099 B / 1,500 片 | 同上 |
| 出厂阈值 | `1.01`（不可达＝阶段二关闭） | `FilterModel.DISABLED_THRESHOLD` |
| 正样本（折叠后） | 864 条（片库活条目 872 条按归一题名去重后的集合） | 教材派生表 `pos` 层 864 行（smoke.md §8.1） |
| 负样本层① / 层② | 194 / 47 | 教材派生表 `neg1` / `neg2` 层行数 |
| `labels.tsv` 现有数据行 | 702 数据行、8 列；keep 493 / notred 116 / form-reject 56 / red-reject 26 / wrong-work 11 | `docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv`（2026-10-28 现取） |
| 其中负样本层裁决 | 198 条（notred + red-reject + form-reject） | 同上 |
| asset 库活条目 | 872（总行 1,345 / 墓碑 473） | `app/src/main/assets/redtv.db`（`sqlite3` 直查） |
| 长题名守卫 | 193 条 | spec §基线（`RedLinePurgeMigrationTest` 仍钉 193，全量绿） |
| 设备包名 / 库路径 | `com.redtv.tv` / `/data/data/com.redtv.tv/databases/redtv.db` | `AppDatabase.DB_NAME` |
| 雷电 adb | `C:/Users/Administrator/AppData/Local/Android/Sdk/platform-tools/adb.exe`（按 `local.properties` 的 `sdk.dir` 解析） | 记忆 [[reference-build-env]] |
| `gradlew.bat` 在盘 | 是（`ProcessBuilder` 不能用 `bash ./gradlew`） | 仓库根 |

## Spec 覆盖对照

| Spec 条目 | 落在哪个 Task |
|---|---|
| §3 D1–D15 已裁决策 | 全部 Task 的执行边界（不再讨论） |
| §6.1 preflight（多设备无 serial / 无 root 即拒） | Task 3（`ReviewPreflight`）+ Task 4（`ReviewMain` 接线） |
| §6.2 强制拉设备库 / 拉不到退出 | Task 3（`LibrarySource.pull`）+ Task 4（`ReviewMain` 接线） |
| §6.3 副本校验（sqlite3 验真、非副本不动工作树） | Task 3（`LibrarySource.verifyAndCount`） |
| §7.2 队列 = 高分 ∪ 证据缺口（线 0.75） | Task 1（`ReviewQueue.admitted` + `LINE=0.75`） |
| §7.2 证据缺口所需索引（豆瓣两片单 + 简介 + 归一题名 ≥12） | Task 2（`EvidenceIndex`）|
| §7.3 排序口径 | Task 1（`ReviewQueue` 的 comparator）+ 跳过只进一次 |
| §9.1 台账行格式（`E⇥…⇥未比⇥…`，8 列） | Task 2（`ReviewLedger.render`，`synmatch` 写死「未比」） |
| §9.2 就地改写（`labels.tsv` 是唯一台账，不建第二份） | Task 2（`ReviewLedger.upsert` / `replaceLine` 纯函数）+ Task 4（写盘） |
| §9.2 重裁留痕「原判 X →」 | Task 2（`CHAIN` / `reviseNote`） |
| §9.2 重复行拒绝写 | Task 2（`DuplicateRows`） |
| §9.3 写序：台账 → asset 墓碑 → 派生表 | Task 4（`ReviewSession.commit`） |
| §9.4 四态（debt / pendingInstall / effective / assetLiveDevicePurged） | Task 1（`ReviewReconcile.compute`） |
| §9.5 清零判据（存疑 0 / 未裁 0 / 欠账 0 / 最近回测绿） | Task 4（`ReviewPage` 收工面板）+ Task 7（`agents.md` 的零出口） |
| §10.1 asset 库写墓碑（备份 + 原子替换，不可撤销） | Task 3（`AssetTombstone`）+ Task 4（写序） |
| §10.2 派生表 `review_purges.tsv`（derive / parse / drift） | Task 2（`ReviewPurgeTable`） |
| §10.2 派生表头 `# title⇥year`、无时间戳、按 norm 键排序 | Task 2（`ReviewPurgeTable`） |
| §10.3 `ReviewPurgeMigration`（prefs `review_purge` / `applied_sha256`） | Task 5 |
| §10.4 生效边界（装新包 + 冷启一次才生效，工具不装机） | Task 5（迁移）+ Task 8（`REVLOOP-GAP-DEVICE` 登记） |
| §10.5 回采防线（诚实版：派生表只挡开机，不挡采集回写） | Task 5（KDoc 写明边界）+ Task 7（`agents.md` 的告警句） |
| §11.3 三种收口（未吸收 / 学不到 / 只靠规则） | Task 1（`ReviewAbsorption.gate`） |
| §11 重训闭环 + 回退 + 历史行 | Task 6（`Retrain`） |
| §11.5 报告四块 + 历史 12 列 | Task 6（`HISTORY_HEADER`）+ Task 4（窗口展示） |
| §11.6 准确率读数（队列命中 / 吸收 / 留出 / 反向对照 / 趋势） | Task 6（读数只呈现，不开拦） |
| §8 窗口（键盘 1–5 / Enter / Esc / 搜索 / 单实例 / 门卫） | Task 4（`RequestGuard`、`ReviewPage`、`ReviewSession`、`ReviewServer`） |
| §12.1 流程固化进 `agents.md` | Task 7 |
| §12.2 边界（只对内容改动生效，不阻塞日常构建） | Task 7（`agents.md` 节末那句 + `ProcessFlowTest`） |
| §13.1 八条纯测试 + 变异守卫 | Task 1/2/3/4（测试）+ Task 7/8（变异取证各跑一遍并留档） |
| §13.2 `ReviewPurgeMigration` 测试 | Task 5 |
| §13.3 冒烟四条 | Task 8（①两次 train、②双实现互校〔升为常驻用例，见下〕、③临时副本端到端、④浏览器键盘人工） |
| §13.4 门禁 | Task 8 |
| §14 风险与缺口 | Task 8 Step 13 的 `REVLOOP-GAP-*` 台账，逐条有落点 |
| §15 顺序 T1→T8、TDD、未放行不装机/提交/打版 | 本计划的任务编号与每步的「验证 RED / 验证 GREEN / 请示提交」 |

**Spec 之外只加四处，均为可测性/可移植性所需：**

1. `ReviewSession` 的全部落盘动作走**构造注入的函数**（`writeLedger` / `purgeAsset` / `writePurgeTable` / `retrain` / `quit` / `clock`）——spec §13.1 要求「会话状态机」的判定能用 JVM 单测覆盖，真写盘的代码在 JVM 里跑不到。
2. `EvidenceIndex.normalize` 是 `SynopsisGate.normalize` 的**逐字符副本** + 一条源码守卫测试——`SynopsisGate` 在 app 模块且 import 了 Android `Context`，`:tools:trainer` 的白名单编不进它；副本会漂移，所以必须有守卫钉住。
3. `ReviewIo.sha256Hex` 独立命名——`TrainerSharedTest` 钉死「trainer 包里只有一个 `md5` 定义」，新哈希函数换个名字才不会撞那条守卫。
4. spec §13.3 冒烟②（两条独立实现互校）从「一次性眼看」升为常驻用例 `Q6ReportTest`——表头或 §2/§3 排版一改，一次性校验就静默哑掉；落点在 Task 8。

## File Structure

**新建（`:tools:trainer`，包名 `com.redtv.tv.trainer`，白名单已覆盖，无需改 build）：**

| 文件 | 职责 |
|---|---|
| `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewTypes.kt` | `mergeKey` / `Verdict` / `VideoRow` / `Evidence` / `Candidate` / `TitleYearPair` |
| `.../trainer/ReviewIo.kt` | `atomicReplace` / `sha256Hex` / `formatScore` |
| `.../trainer/ReviewQueue.kt` | 入队判据 `LINE=0.75`、排序、跳过 |
| `.../trainer/ReviewReconcile.kt` | 四态对账 + `assetLiveDevicePurged` 提示 |
| `.../trainer/ReviewLedger.kt` | `labels.tsv` 解析 / 渲染 / 追加 / 就地改写（纯字符串） |
| `.../trainer/ReviewPurgeTable.kt` | `review_purges.tsv` 派生 / 解析 / 漂移定位 |
| `.../trainer/ReviewAbsorption.kt` | 重训吸收门（未吸收 / 学不到 / 只靠规则） |
| .../trainer/ReviewPreflight.kt` | adb 路径解析、设备清点、root 判定（纯文本入参） |
| `.../trainer/ReviewEvidence.kt` | 三个证据资产 → `EvidenceIndex` |
| `.../trainer/LibrarySource.kt` | `adb exec-out su -c cat` 拉库 + 验真 + 读行 + 合并 |
| `.../trainer/AssetTombstone.kt` | asset 库打墓碑（备份 + 工作副本 + 原子替换） |
| `.../trainer/ReviewPage.kt` | HTML/CSS/JS 渲染（纯字符串） |
| `.../trainer/RequestGuard.kt` | Host / Origin / cookie / bootstrap token 门卫（纯函数） |
| `.../trainer/ReviewSession.kt` | 状态机 + 写序 |
| `.../trainer/ReviewServer.kt` | `HttpServer` 接线、端口即单实例锁 |
| `.../trainer/ReviewMain.kt` | `main()`：预检 → 拉库 → 建候选 → 起窗口 → 收尾总结 |
| `.../trainer/Retrain.kt` | 调 `train`、读读数、比对、备份/回滚、历史行 |
| `.../trainer/GeneratedHygiene.kt` | 生成件跨件互校（Task 7，`check`/`ledgerProblems`/`scan`/`format`） |
| `.../trainer/ProcessFlow.kt` | 读工作区根 `agents.md`、校验 MOD-1 流程节的必备语句（Task 7） |
| `.../trainer/Q6Report.kt` | 只读解析 `scoreLibrary` 那份 markdown，与闭环侧摆到一起比（Task 8，spec §13.3 冒烟②） |

**新建测试（`tools/trainer/src/test/kotlin/com/redtv/tv/trainer/`）：**

| 文件 | 覆盖 spec §13.1 的哪几条 |
|---|---|
| `ReviewQueueTest.kt` | 1（高分 ∪ 证据缺口）、2（排序）、6（跳过只进一次） |
| `ReviewReconcileTest.kt` | 3（四态） |
| `ReviewLedgerTest.kt` | 4（台账往返 / 重裁留痕 / 重复行拒绝 / 列数不足） |
| `ReviewPurgeTableTest.kt` | 5（派生确定性 / 坏行拒绝 / 漂移行号） |
| `ReviewAbsorptionTest.kt` | 7（三种收口 + 满分题名不可吸收） |
| `ReviewPreflightTest.kt` | 8（多设备无 serial 拒绝 / 无 root 拒绝 / adb 路径转义） |
| `RequestGuardTest.kt` | 门卫四态 + 重放拒绝 |
| `ReviewPageTest.kt` | 转义、卡片字段齐全、JS 键映射 |
| `ReviewSessionTest.kt` | 写序、pending 二段确认、Esc 语义、retrain 三门、`DuplicateRows` 不改队列 |
| `RetrainTest.kt` | 读数解析、回滚判定、历史行列数 |
| `EvidenceIndexTest.kt` | 榜单/简介命中、`ANY_YEAR`、normalize 与 `SynopsisGate` 同源守卫 |
| `AssetTombstoneTest.kt` | `choose` 三态、`require(after == before - n)`、原子替换后不留 sidecar |
| `GeneratedHygieneTest.kt` | 生成件跨件互校的 fatal 判据（spec 之外第 2 处，Task 7） |
| `ProcessFlowTest.kt` | 工作区根 `agents.md` 的 MOD-1 流程节语句齐不齐（缺文件报 null，不许假绿） |
| `ToolBoundaryTest.kt` | spec §12.2 边界：流程节不得阻塞日常构建/临时验证包 |
| `Q6ReportTest.kt` | spec §13.3 冒烟②升为常驻：报告侧与闭环侧对同一份库逐行对齐（含真 asset 库那条） |

**修改：**

| 文件 | 改动 |
|---|---|
| `tools/trainer/build.gradle.kts` | 新增 `review` JavaExec 任务（抄 `train` 的写法） |
| `app/src/main/java/com/redtv/tv/core/data/CatalogMigrations.kt` | `ALL` 里「红线清退」之后插入 `Entry("复查清退", ReviewPurgeMigration::runIfNeeded)` |
| `app/src/test/java/com/redtv/tv/core/data/CatalogMigrationsTest.kt` | 守卫计数 5 → 6，并登记「复查清退」 |
| `agents.md`（工作区根） | 新增「MOD-1 人工裁决闭环」流程节：何时必须跑、跑完的零出口 |

**数据件（不入库）：** `C:/tmp/mod1-review/`（拉回的库、asset 备份、pre-train 备份）。
**入库数据件：** `app/src/main/assets/review_purges.tsv`（生成件，由 `review` 整体重写）。

---

### Task 1: 判据核心（入队 / 排序 / 四态对账 / 吸收门）

**Files:**
- Create: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewTypes.kt`
- Create: `.../trainer/ReviewIo.kt`
- Create: `.../trainer/ReviewQueue.kt`
- Create: `.../trainer/ReviewReconcile.kt`
- Create: `.../trainer/ReviewAbsorption.kt`
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewQueueTest.kt`
- Test: `.../trainer/ReviewReconcileTest.kt`
- Test: `.../trainer/ReviewAbsorptionTest.kt`

**Interfaces:**
- Produces（后续 Task 只按这些签名调，不许改口径）:
  - `fun mergeKey(title: String, year: String?): String`
  - `data class TitleYearPair(val title: String, val year: String?)`
  - `enum class Verdict(val wire: String, val purge: Boolean, val layer: String?)` + `Verdict.fromWire` / `Verdict.NEGATIVES`
  - `data class VerdictRow(val title: String, val year: String?, val verdict: Verdict)`
  - `data class VideoRow(id, title, year, category, typeName, sourceName, description, episodeCount, lineCount, createTime, live, fromDevice)` + `key` / `numericId`
  - `data class Evidence(doubanListed, synopsisListed, longTitle)` + `gap`
  - `data class Candidate(row, score, reason, evidence, ruled)`
  - `ReviewQueue.LINE / admitted / build → ReviewQueue.Result(queue, suspects, ruled, skipped)`
  - `ReviewReconcile.compute → ReviewReconcile.Result(debt, pendingInstall, effective, assetLiveDevicePurged)` + `clear`
  - `ReviewAbsorption.gate(model, batch) → ReviewAbsorption.Result(passed, unabsorbed, unlearnable, ruleOnly)`
  - `ReviewIo.atomicReplace(target, content)` / `ReviewIo.sha256Hex(bytes)` / `ReviewIo.formatScore(v)`

- [ ] **Step 1: 写失败测试**

`ReviewQueueTest.kt`：

```kotlin
package com.redtv.tv.trainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 队列口径（spec §7.2/§7.3）：谁能进来、按什么顺序排、跳过的那条去哪儿 */
class ReviewQueueTest {

    private fun candidate(
        title: String,
        score: Double,
        douban: Boolean = false,
        synopsis: Boolean = false,
        longTitle: Boolean = false,
        createTime: Long = 0L,
        ruled: Verdict? = null,
        live: Boolean = true,
        id: String = title
    ): Candidate {
        val row = VideoRow(
            id = id, title = title, year = "2020", category = "电视剧",
            typeName = "国产剧", sourceName = "极速", description = "一条简介",
            episodeCount = 40, lineCount = 3, createTime = createTime,
            live = live, fromDevice = false
        )
        return Candidate(
            row = row, score = score, reason = "测试",
            evidence = Evidence(douban, synopsis, longTitle), ruled = ruled
        )
    }

    @Test
    fun `高分即使证据齐全也要进队`() {
        val c = candidate("高山下", 0.80, douban = true, synopsis = true)
        assertTrue(ReviewQueue.admitted(c))
    }

    @Test
    fun `低分但证据缺口也要进队`() {
        // 豆瓣没榜、总表没简介、又不是长题名 => 一条证据都没沾上，模型说"红"也不算数
        val c = candidate("低分无名", 0.10)
        assertTrue(ReviewQueue.admitted(c))
    }

    @Test
    fun `低分且证据齐全才不许进队`() {
        val c = candidate(
            "既有榜又有简介", 0.10, douban = true, synopsis = true,
            longTitle = false
        )
        assertFalse(ReviewQueue.admitted(c))
    }

    @Test
    fun `长题名即使有简介也算缺口`() {
        val c = candidate("超长题名", 0.10, douban = true, synopsis = true, longTitle = true)
        assertTrue(c.evidence.gap)
        assertTrue(ReviewQueue.admitted(c))
    }

    @Test
    fun `判死线取到 0_75 本身`() {
        assertEquals(0.75, ReviewQueue.LINE, 1e-9)
        assertTrue(ReviewQueue.admitted(candidate("恰在线", ReviewQueue.LINE)))
        assertFalse(
            ReviewQueue.admitted(
                candidate("差一线", ReviewQueue.LINE - 1e-9, douban = true)
            )
        )
    }

    @Test
    fun `排序先分数再缺口再入库早晚再键`() {
        val lowGap = candidate("低分缺口", 0.10)
        val highNoGap = candidate("高分无缺口", 0.90, douban = true)
        val midGap = candidate("中分缺口", 0.80)
        // 题名键序必须与入库序**相反**（乙 U+4E59 > 丙 U+4E19），否则删掉 createTime 这一维
        // 还能靠末尾的键序凑出同一个结果——原文用「入库早/入库晚」就正好同向，变异 M4 实测无牙。
        val older = candidate("乙入库早", 0.80, createTime = 1L)
        val newer = candidate("丙入库晚", 0.80, createTime = 99L)
        val queue = ReviewQueue.build(listOf(lowGap, highNoGap, midGap, older, newer), emptySet(), emptySet()).queue
        assertEquals(
            listOf("高分无缺口", "中分缺口", "乙入库早", "丙入库晚", "低分缺口"),
            queue.map { it.row.title }
        )
    }

    @Test
    fun `同一分数同一缺口的键序稳定`() {
        val a = candidate("甲", 0.80, id = "1")
        val b = candidate("乙", 0.80, id = "2")
        val first = ReviewQueue.build(listOf(a, b), emptySet(), emptySet()).queue.map { it.row.title }
        val second = ReviewQueue.build(listOf(b, a), emptySet(), emptySet()).queue.map { it.row.title }
        assertEquals(first, second)
    }

    @Test
    fun `已裁与不活的条目不进队但计入 ruled`() {
        val ruled = candidate("裁过了", 0.90, ruled = Verdict.NOTRED)
        val dead = candidate("库里没有", 0.90, live = false)
        val open = candidate("还得看", 0.90)
        val r = ReviewQueue.build(listOf(ruled, dead, open), emptySet(), emptySet())
        assertEquals(listOf("还得看"), r.queue.map { it.row.title })
        assertEquals(1, r.ruled)
    }

    @Test
    fun `跳过的压到队尾但还在队里`() {
        val head = candidate("先跳过我", 0.95)
        val tail = candidate("分数低些", 0.80)
        val r = ReviewQueue.build(listOf(head, tail), setOf(head.row.key), emptySet())
        assertEquals(listOf("分数低些", "先跳过我"), r.queue.map { it.row.title })
        assertEquals(1, r.skipped)
    }

    @Test
    fun `已经掉出队列的不再回来`() {
        val a = candidate("跳过两次", 0.95)
        val r = ReviewQueue.build(listOf(a), setOf(a.row.key), setOf(a.row.key))
        assertTrue(r.queue.isEmpty())
    }

    @Test
    fun `suspects 只数高分那一半`() {
        val high = candidate("高分", 0.95)
        val gap = candidate("缺口", 0.10)
        val r = ReviewQueue.build(listOf(high, gap), emptySet(), emptySet())
        assertEquals(2, r.queue.size)
        assertEquals(1, r.suspects)
    }
}
```

`ReviewReconcileTest.kt`：

```kotlin
package com.redtv.tv.trainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 收口四态（spec §9.3）：台账说了不留，到底哪一步还没落地 */
class ReviewReconcileTest {

    private fun pair(title: String, year: String? = "2020") = TitleYearPair(title, year)

    private fun key(title: String, year: String? = "2020") = mergeKey(title, year)

    @Test
    fun `台账里说不留但 asset 还活着就是欠账`() {
        val r = ReviewReconcile.compute(
            negatives = listOf(pair("未落地")),
            assetLiveKeys = setOf(key("未落地")),
            deviceLiveKeys = emptySet(),
            deviceKnownKeys = emptySet(),
            tsvKeys = setOf(key("未落地"))
        )
        assertEquals(listOf(key("未落地")), r.debt)
        assertFalse(r.clear)
    }

    @Test
    fun `派生表漏写了也算欠账哪怕库里已经清了`() {
        // 派生表是装机唯一的依据，少一行就等于这条清退从没发生过
        val r = ReviewReconcile.compute(
            negatives = listOf(pair("表外")),
            assetLiveKeys = emptySet(),
            deviceLiveKeys = emptySet(),
            deviceKnownKeys = emptySet(),
            tsvKeys = emptySet()
        )
        assertEquals(listOf(key("表外")), r.debt)
    }

    @Test
    fun `清了 asset 和表但设备上还活着是待装机`() {
        val r = ReviewReconcile.compute(
            negatives = listOf(pair("等装机")),
            assetLiveKeys = emptySet(),
            deviceLiveKeys = setOf(key("等装机")),
            deviceKnownKeys = setOf(key("等装机")),
            tsvKeys = setOf(key("等装机"))
        )
        assertEquals(listOf(key("等装机")), r.pendingInstall)
        assertTrue(r.debt.isEmpty())
        // 待装机不算欠账：asset 与派生表都已就位，剩下的只等用户放行装机那一刀
        assertTrue(r.clear)
    }

    @Test
    fun `三处都清了才算真落地`() {
        val r = ReviewReconcile.compute(
            negatives = listOf(pair("齐了")),
            assetLiveKeys = emptySet(),
            deviceLiveKeys = emptySet(),
            deviceKnownKeys = setOf(key("齐了")),
            tsvKeys = setOf(key("齐了"))
        )
        assertEquals(listOf(key("齐了")), r.effective)
        assertTrue(r.clear)
    }

    @Test
    fun `asset 还活着但设备上已经没了要单独报出来`() {
        // 设备比资产更干净 = 覆盖装机会把这一部复活回来。
        // 「设备上曾经有过」这一维只能由 deviceKnownKeys 给出：本条与下一条的输入
        // 若只差题名文字，纯函数不可能给出两种结果（Task 1 执行时实测出来的，原文写漏了）。
        val r = ReviewReconcile.compute(
            negatives = emptyList(),
            assetLiveKeys = setOf(key("设备已清")),
            deviceLiveKeys = emptySet(),
            deviceKnownKeys = setOf(key("设备已清")),
            tsvKeys = emptySet()
        )
        assertEquals(listOf(key("设备已清")), r.assetLiveDevicePurged)
    }

    @Test
    fun `设备上根本没有的条目不算设备已清`() {
        val r = ReviewReconcile.compute(
            negatives = emptyList(),
            assetLiveKeys = setOf(key("只在新库")),
            deviceLiveKeys = emptySet(),
            deviceKnownKeys = emptySet(),
            tsvKeys = emptySet()
        )
        assertTrue(r.assetLiveDevicePurged.isEmpty())
    }

    @Test
    fun `keep 不进负样本也就不进欠账`() {
        val r = ReviewReconcile.compute(
            negatives = emptyList(),
            assetLiveKeys = setOf(key("留下的那部")),
            deviceLiveKeys = setOf(key("留下的那部")),
            deviceKnownKeys = setOf(key("留下的那部")),
            tsvKeys = emptySet()
        )
        assertTrue(r.debt.isEmpty())
        assertTrue(r.pendingInstall.isEmpty())
    }
}
```

> RED 轮预期是整包编译不过（`unresolved reference: ReviewQueue` / `VideoRow` / `ReviewReconcile` / `ReviewAbsorption` / `mergeKey` / `Verdict`），一个测试都不会跑起来。不许为了先跑通而提前建空壳类。

`ReviewAbsorptionTest.kt`：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 吸收门（spec §8）：裁成不留的，重训后模型到底学到没有 */
class ReviewAbsorptionTest {

    private fun row(title: String, verdict: Verdict, year: String? = "2020") =
        VerdictRow(title, year, verdict)

    @Test
    fun `空模型一条都学不到所以全算未吸收`() {
        val r = ReviewAbsorption.gate(FilterModel.EMPTY, listOf(row("战争风云", Verdict.NOTRED)))
        assertEquals(1, r.unabsorbed.size)
        assertFalse(r.passed)
    }

    @Test
    fun `权重里有题名片段就算吸收`() {
        val model = FilterModel(mapOf("战争" to 5.0), FilterModel.DISABLED_THRESHOLD)
        val r = ReviewAbsorption.gate(model, listOf(row("战争风云", Verdict.NOTRED)))
        assertTrue(r.passed)
        assertTrue(r.unabsorbed.isEmpty())
    }

    @Test
    fun `满分题名不会被当成学不到`() {
        // sigmoid 取得到恰好 1.0（记忆里的出包门有 2 部打到满分）：门是"<=0.5 才算没学"，
        // 这条钉住它没被写成 ">=0.5"，否则满分那批反而全被当成未吸收
        val model = FilterModel(mapOf("总裁" to 99.0), FilterModel.DISABLED_THRESHOLD)
        val r = ReviewAbsorption.gate(model, listOf(row("总裁小甜妻", Verdict.RED_REJECT)))
        assertTrue(r.passed)
        assertTrue(r.unabsorbed.isEmpty())
    }

    @Test
    fun `归一后没片段的题名学不到，单独收口`() {
        val r = ReviewAbsorption.gate(
            FilterModel(mapOf("战争" to 5.0), FilterModel.DISABLED_THRESHOLD),
            listOf(row("《》", Verdict.NOTRED))
        )
        assertEquals(1, r.unlearnable.size)
        assertTrue(r.unabsorbed.isEmpty())
        // 学不到不等于没通过：这一类是"模型永远管不了"，只能靠规则
        assertTrue(r.passed)
    }

    @Test
    fun `形态退只进规则不进模型分母`() {
        val r = ReviewAbsorption.gate(
            FilterModel.EMPTY,
            listOf(row("某部电影", Verdict.FORM_REJECT), row("某部非红", Verdict.NOTRED))
        )
        assertEquals(listOf("某部电影"), r.ruleOnly)
        assertEquals(listOf("某部非红"), r.unabsorbed.map { it.first })
    }

    @Test
    fun `keep 与错标不参与吸收门`() {
        val r = ReviewAbsorption.gate(
            FilterModel.EMPTY,
            listOf(row("留下的", Verdict.KEEP), row("错标的", Verdict.WRONG_WORK))
        )
        assertTrue(r.passed)
        assertTrue(r.unabsorbed.isEmpty() && r.unlearnable.isEmpty() && r.ruleOnly.isEmpty())
    }

    @Test
    fun `恰好 0_5 以下算未吸收`() {
        // 空模型的 sigmoid(0)=0.5：这一档是"模型一点没学"，必须算未吸收而不是吸收
        val r = ReviewAbsorption.gate(FilterModel.EMPTY, listOf(row("战争风云", Verdict.NOTRED)))
        assertEquals(0.5, r.unabsorbed.first().second, 1e-9)
    }
}
```

- [ ] **Step 2: 验证 RED**

Run: `cd redtv-tv && bash ./gradlew --offline :tools:trainer:test`
Expected: FAIL —`e: .../ReviewQueueTest.kt: Unresolved reference: ReviewQueue`（以及 `VideoRow` / `Candidate` / `Verdict` 等同批未解析符号），**编译失败、一个测试都没跑**。若这里直接绿了说明测试没写进去，回 Step 1。

- [ ] **Step 3: 实现**

`ReviewTypes.kt`：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.VideoNormalizer

/**
 * 台账与派生表共用的折叠键：归一化题名 + 清洗后年份。
 * 口径与 `TrainingCorpus.vetoKey` 逐字相同（normTitle + "|" + (cleanYear ?: "")）；
 * 年份非法/缺失记空串，派生表里对应"任意年份"。
 */
fun mergeKey(title: String, year: String?): String =
    VideoNormalizer.normTitle(title) + "|" + (if (year == null) "" else VideoNormalizer.cleanYear(year) ?: "")

data class TitleYearPair(val title: String, val year: String?)

/**
 * 台账里的五种裁决。`purge=true` 的三种当场清退 asset 库并写派生表；
 * `layer` 只有真进教材的两类非空——形态退靠规则闸门，不该进模型分母。
 * wire 串必须与 `TrainingCorpus` 的私有常量逐字一致（那两个是 private，抄在这里由 Task 2 的测试钉住）。
 */
enum class Verdict(val wire: String, val purge: Boolean, val layer: String?) {
    KEEP("keep", false, null),
    NOTRED("notred", true, TrainingCorpus.LAYER_1),
    RED_REJECT("red-reject", true, TrainingCorpus.LAYER_2),
    FORM_REJECT("form-reject", true, null),
    WRONG_WORK("wrong-work", false, null);

    companion object {
        fun fromWire(wire: String): Verdict? = values().firstOrNull { it.wire == wire }
        val NEGATIVES: List<Verdict> = listOf(NOTRED, RED_REJECT, FORM_REJECT)
    }
}

/** 吸收门的最小入参：不让 `ReviewAbsorption` 反向依赖台账解析 */
data class VerdictRow(val title: String, val year: String?, val verdict: Verdict)

data class VideoRow(
    val id: String,
    val title: String,
    val year: String?,
    val category: String,
    val typeName: String,
    val sourceName: String,
    val description: String,
    val episodeCount: Int,
    val lineCount: Int,
    val createTime: Long,
    /** deleted=0 且 status=1 */
    val live: Boolean,
    val fromDevice: Boolean
) {
    val key: String get() = mergeKey(title, year)

    /** asset 侧行 id 前缀 `asset:`；没有前缀就是设备库的数字 id */
    val numericId: Long get() = id.substringAfter("asset:").toLong()
}

data class Evidence(val doubanListed: Boolean, val synopsisListed: Boolean, val longTitle: Boolean) {
    /** 两份外部证据都没沾上，或题名长到归一后 ≥12 字：模型只看字面，这两种都得给人看一眼 */
    val gap: Boolean get() = (!doubanListed && !synopsisListed) || longTitle
}

data class Candidate(
    val row: VideoRow,
    val score: Double,
    val reason: String,
    val evidence: Evidence,
    val ruled: Verdict?
)
```

`ReviewIo.kt`：

```kotlin
package com.redtv.tv.trainer

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale

internal object ReviewIo {

    /**
     * 覆盖写一律「同目录临时文件 + fsync + 原子改名」：
     * 台账和派生表是清退依据，写到一半断电会留下半个表，比不写更糟。
     */
    fun atomicReplace(target: File, content: String) {
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.outputStream().use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
        try {
            java.nio.file.Files.move(
                tmp.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
            )
        } catch (e: AtomicMoveNotSupportedException) {
            java.nio.file.Files.move(
                tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING
            )
        }
    }

    /** 迁移幂等标记用的摘要；名字避开 `md5`——`TrainerSharedTest` 钉死全包只有一份 `md5` 定义 */
    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
            String.format(Locale.US, "%02x", it)
        }

    /** 台账 note 与卡片都要四位小数（spec §8.2/§9.1）：两位会把 0.998 与 0.992 印成同一个数，改判时就分不清是哪条 */
    fun formatScore(v: Double): String = String.format(Locale.US, "%.4f", v)
}
```

`ReviewQueue.kt`：

```kotlin
package com.redtv.tv.trainer

/** 入队判据与排序（spec §7.2/§7.3） */
object ReviewQueue {

    /** 非红置信度线：与复查页角标同一档，低于它的只有证据缺口才捞进来 */
    const val LINE = 0.75

    fun admitted(c: Candidate): Boolean = c.row.live && c.ruled == null &&
        (c.score >= LINE || c.evidence.gap)

    data class Result(
        val queue: List<Candidate>,
        val suspects: Int,
        val ruled: Int,
        val skipped: Int
    )

    private val order = compareByDescending<Candidate> { it.score }
        .thenByDescending { it.evidence.gap }
        .thenBy { it.row.createTime }
        .thenBy { it.row.key }

    fun build(all: List<Candidate>, skipped: Set<String>, dropped: Set<String>): Result {
        val open = all.filter { admitted(it) }
        val head = open.filter { it.row.key !in skipped && it.row.key !in dropped }.sortedWith(order)
        val tail = open.filter { it.row.key in skipped && it.row.key !in dropped }.sortedWith(order)
        return Result(
            queue = head + tail,
            suspects = open.count { it.score >= LINE },
            ruled = all.count { it.ruled != null },
            skipped = tail.size
        )
    }
}
```

`ReviewReconcile.kt`：

```kotlin
package com.redtv.tv.trainer

/** 收口四态（spec §9.3）：一句"不留"要等台账、派生表、asset 库、设备四处都对上才算落地 */
object ReviewReconcile {

    data class Result(
        /** 台账说了不留，但 asset 还活着或派生表没写上——本轮必须处理完 */
        val debt: List<String>,
        /** 三处都清了，设备上还活着——等装机，不许反复清 */
        val pendingInstall: List<String>,
        /** 四处都清了 */
        val effective: List<String>,
        /** asset 还活着、设备上曾经有过又没了：装机/覆盖升级会把这一部复活 */
        val assetLiveDevicePurged: List<String>
    ) {
        val clear: Boolean get() = debt.isEmpty()
    }

    fun compute(
        negatives: List<TitleYearPair>,
        assetLiveKeys: Set<String>,
        deviceLiveKeys: Set<String>,
        deviceKnownKeys: Set<String>,
        tsvKeys: Set<String>
    ): Result {
        val debt = ArrayList<String>()
        val pendingInstall = ArrayList<String>()
        val effective = ArrayList<String>()
        val negativeKeys = HashSet<String>()
        for (p in negatives) {
            val k = mergeKey(p.title, p.year)
            negativeKeys.add(k)
            when {
                k in assetLiveKeys || k !in tsvKeys -> debt.add(k)
                k in deviceLiveKeys -> pendingInstall.add(k)
                else -> effective.add(k)
            }
        }
        val hint = (assetLiveKeys - negativeKeys)
            .filter { it in deviceKnownKeys && it !in deviceLiveKeys }
            .sorted()
        return Result(debt.sorted(), pendingInstall.sorted(), effective.sorted(), hint)
    }
}
```

`ReviewAbsorption.kt`：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterFeatures
import com.redtv.tv.core.spider.FilterModel
import com.redtv.tv.core.spider.VideoNormalizer

/**
 * 吸收门（spec §8）：重训之后，本批"不留"里还有没有模型压根没学的。
 *
 * 三分法各有出口——`unabsorbed`（有片段但分数还在 0.5 及以下）= 本轮没做完，闸门必须红；
 * `unlearnable`（归一后凑不出 2 字片段）= 模型永远管不了，只能靠规则闸门，不算失败；
 * `ruleOnly`（形态退）= 刻意不进模型分母，进教材反而会把形态判据学成题名判据。
 */
object ReviewAbsorption {

    data class Result(
        val passed: Boolean,
        val unabsorbed: List<Pair<String, Double>>,
        val unlearnable: List<String>,
        val ruleOnly: List<String>
    )

    fun gate(model: FilterModel, batch: List<VerdictRow>): Result {
        val unabsorbed = ArrayList<Pair<String, Double>>()
        val unlearnable = ArrayList<String>()
        val ruleOnly = ArrayList<String>()
        for (r in batch) {
            when (r.verdict) {
                Verdict.FORM_REJECT -> ruleOnly.add(r.title)
                Verdict.NOTRED, Verdict.RED_REJECT -> {
                    if (FilterFeatures.of(VideoNormalizer.normTitle(r.title)).isEmpty()) {
                        unlearnable.add(r.title)
                    } else {
                        val s = model.score(r.title)
                        if (s <= 0.5) unabsorbed.add(r.title to s)
                    }
                }
                Verdict.KEEP, Verdict.WRONG_WORK -> Unit
            }
        }
        return Result(unabsorbed.isEmpty(), unabsorbed, unlearnable, ruleOnly)
    }
}
```

- [ ] **Step 4: 验证 GREEN**

Run: `bash ./gradlew --offline :tools:trainer:test --tests "com.redtv.tv.trainer.ReviewQueueTest" --tests "com.redtv.tv.trainer.ReviewReconcileTest" --tests "com.redtv.tv.trainer.ReviewAbsorptionTest"`
Expected: PASS，`tests=` 三个类合计、`failures=0 errors=0`。
再跑 `bash ./gradlew --offline :tools:trainer:test`（全模块）确认既有 `LearnerTest` / `TrainerSharedTest` / `TrainingCorpusTest` 等仍全绿。

**变异取证（本项目验收线要求，计划原文在 Task 1 漏排了这一节，执行时补上）**：
每次先 `rm -rf tools/trainer/build/test-results`，跑完立刻还原并 `md5sum -c` 五个 main 文件。

| # | 变异 | 必须变红的类 | 实测 |
|---|---|---|---|
| M1 | `admitted` 去掉 `\|\| c.evidence.gap`（缺口不再兜底） | `ReviewQueueTest` | failures=4 ✓ |
| M2 | `admitted` 去掉 `c.row.live &&`（不活的也进队） | `ReviewQueueTest` | failures=1 ✓ |
| M3 | `suspects` 由 `open.count { score >= LINE }` 改成 `open.size` | `ReviewQueueTest` | failures=1 ✓ |
| M4 | 排序链删掉 `.thenBy { it.row.createTime }` | `ReviewQueueTest` | **首次 failures=0（无牙）**→ 改夹具让键序与入库序相反后 failures=1 ✓ |
| M5 | 欠账判据去掉 `\|\| k !in tsvKeys` | `ReviewReconcileTest` | failures=1 ✓ |
| M6 | `else -> effective.add(k)` 改成 `else -> Unit` | `ReviewReconcileTest` | failures=1 ✓ |
| M7 | 复活提示去掉 `it in deviceKnownKeys &&` | `ReviewReconcileTest` | failures=1 ✓ |
| M8 | 吸收门 `s <= 0.5` 改成 `s < 0.5` | `ReviewAbsorptionTest` | failures=3 ✓ |
| M9 | `FORM_REJECT -> ruleOnly.add(...)` 改成空分支（形态退漏记） | `ReviewAbsorptionTest` | failures=1 ✓ |

M4 是唯一一条原夹具拦不住的：`入库早`/`入库晚` 的键序恰好与入库序同向，删掉那一维仍由键序兜出同一结果。
**这是计划自审没查出的一类缺陷**（用例名承诺的维度在夹具里不是唯一依据），处理方式=改夹具而不是改判据。
`ReviewReconcileTest` 里 `设备已清` 那条原写法与 `只在新库` 那条输入完全同构（只差题名文字），
纯函数不可能给出两种结果——已在上面补 `deviceKnownKeys`，M7 证明补完之后这一维真有牙。

- [ ] **Step 5: 请示提交**

向用户报「Task 1 判据核心完成，测试 N 条全绿；是否提交（不 push、不打版）」。**未获放行不 `git commit`。**

---

### Task 2: 台账、派生表与证据索引

**Files:**
- Create: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewLedger.kt`
- Create: `.../trainer/ReviewPurgeTable.kt`
- Create: `.../trainer/ReviewEvidence.kt`
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewLedgerTest.kt`
- Test: `.../trainer/ReviewPurgeTableTest.kt`
- Test: `.../trainer/EvidenceIndexTest.kt`
- Test: `.../trainer/TrainerRepoPaths.kt`（测试专用：从 `user.dir` 上溯定位仓库根，两个运行目录都认）

**Interfaces:**
- Produces:
  - `data class LedgerRow(pool, id, title, year, synmatch, verdict: Verdict, note, labeledAt, lineNo)` + `key`
  - `sealed class LedgerOutcome { Written(text, lineNo, appended) ; AlreadyRuled ; DuplicateRows(key, lineNos) }`
  - `object ReviewLedger { PATH, POOL, SYN_UNCHECKED, NOTE_MAX, parse, squeeze, render, intentOf, append, replaceLine, upsert, negativesOf }`
  - `object ReviewPurgeTable { PATH, HEADER, derive, parse, drift }`
  - `class EvidenceIndex(doulistYears, synopsisKeys)` + `doubanListed / synopsisListed / evidenceOf / doulistTitles`；`companion { normalize, parseRow, load(File) }`
  - 测试助手 `internal fun trainerRepoRoot(): File` / `trainerRepoFile(vararg String)`（main 侧不引用）

- [ ] **Step 1: 写失败测试**

`TrainerRepoPaths.kt`（单测工作目录随运行方式变，抄 `CoverFixMigrationTest` 的基准点思路但改成上溯定位）：

```kotlin
package com.redtv.tv.trainer

import java.io.File

/** 从单测工作目录上溯到仓库根（认 `settings.gradle.kts`），找不到就报错而不是猜路径 */
internal fun trainerRepoRoot(): File {
    val start = File(System.getProperty("user.dir"))
    return generateSequence(start) { it.parentFile }
        .firstOrNull { File(it, "settings.gradle.kts").isFile }
        ?: throw IllegalStateException("从 $start 上溯找不到仓库根（settings.gradle.kts）")
}

internal fun trainerRepoFile(vararg parts: String): File {
    val f = parts.fold(trainerRepoRoot()) { acc, p -> File(acc, p) }
    if (!f.isFile) throw IllegalStateException("读不到 $f")
    return f
}
```

`ReviewLedgerTest.kt`：

```kotlin
package com.redtv.tv.trainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 台账 = 唯一裁决依据（spec §9.1/§9.2）：一行都不能含糊 */
class ReviewLedgerTest {

    private fun rowLine(
        title: String,
        verdict: String,
        year: String = "2020",
        note: String = "看过简介",
        at: String = "2026-10-26T10:00",
        id: String = "12",
        syn: String = ReviewLedger.SYN_UNCHECKED
    ) = listOf(ReviewLedger.POOL, id, title, year, syn, verdict, note, at).joinToString("\t")

    private fun candidate(title: String) = Candidate(
        VideoRow("asset:12", title, "2020", "电视剧", "国产剧", "极速", "简介",
            40, 3, 0L, true, false),
        0.8, "高分", Evidence(false, false, false), null
    )

    private fun intent(title: String, verdict: Verdict, note: String = "裁", at: String = "2026-10-26T11:00") =
        ReviewLedger.intentOf(candidate(title), verdict, note, at)

    @Test
    fun `表头注释与空行不计数但真实行号是 1 基`() {
        val text = "# 标注表\npool\tid\ttitle\tyear\tsynmatch\tverdict\tnote\tlabeled_at\n\n" +
            rowLine("战争风云", "notred") + "\n"
        val rows = ReviewLedger.parse(text)
        assertEquals(1, rows.size)
        assertEquals(5, rows.first().lineNo)
    }

    @Test
    fun `一行八列原样往返`() {
        val line = rowLine("战争风云", "notred", note = "简介通篇是民国")
        val parsed = ReviewLedger.parse(line + "\n").first()
        assertEquals(line, ReviewLedger.render(parsed))
    }

    @Test
    fun `年份缺失列仍要占位`() {
        val line = rowLine("无年份", "keep", year = "")
        val parsed = ReviewLedger.parse(line + "\n").first()
        assertEquals("", parsed.year)
        assertEquals(mergeKey("无年份", null), parsed.key)
    }

    @Test
    fun `缺列直接报错并指出行号`() {
        val text = rowLine("齐的", "keep") + "\n" +
            listOf("E", "3", "缺列的", "2020", "未比").joinToString("\t") + "\n"
        val e = runCatching { ReviewLedger.parse(text) }.exceptionOrNull()
        assertTrue("应该报缺列，实际：${e?.message}", e is IllegalArgumentException)
        assertTrue(e!!.message!!.contains("第 2 行"))
        assertTrue(e.message!!.contains("8 列"))
    }

    @Test
    fun `题名归一为空是坏行哪怕裁决是留`() {
        val e = runCatching { ReviewLedger.parse(rowLine("《》", "keep") + "\n") }.exceptionOrNull()
        assertTrue("空题名必须报错", e is IllegalArgumentException)
        assertTrue(e!!.message!!.contains("题名归一后为空"))
    }

    @Test
    fun `认不出的裁决是坏行不是静默跳过`() {
        val e = runCatching { ReviewLedger.parse(rowLine("拼错了", "not-red") + "\n") }.exceptionOrNull()
        assertTrue(e is IllegalArgumentException)
        assertTrue(e!!.message!!.contains("not-red"))
    }

    @Test
    fun `新裁决追加到末尾`() {
        val text = rowLine("已有的一条", "keep") + "\n"
        val out = ReviewLedger.upsert(text, intent("新裁的")) as LedgerOutcome.Written
        assertTrue(out.appended)
        assertEquals(2, out.lineNo)
        val rows = ReviewLedger.parse(out.text)
        assertEquals(listOf("已有的一条", "新裁的"), rows.map { it.title })
        assertEquals(Verdict.NOTRED, rows.last().verdict)
    }

    @Test
    fun `同键同裁决不动台账`() {
        val text = rowLine("战争风云", "notred", at = "2026-10-12T09:00") + "\n"
        val out = ReviewLedger.upsert(text, intent("战争风云", Verdict.NOTRED))
        assertEquals(LedgerOutcome.AlreadyRuled, out)
    }

    @Test
    fun `改裁决就地改写并留下原判痕迹`() {
        val text = rowLine("战争风云", "notred", note = "简介通篇民国", at = "2026-10-12T09:00") + "\n" +
            rowLine("别的一条", "keep") + "\n"
        val out = ReviewLedger.upsert(text, intent("战争风云", Verdict.KEEP, note = "重看确认是红色"))
            as LedgerOutcome.Written
        assertFalse("改写不是追加", out.appended)
        assertEquals(1, out.lineNo)
        val changed = ReviewLedger.parse(out.text).first()
        assertEquals(Verdict.KEEP, changed.verdict)
        assertEquals("12", changed.id)
        assertTrue(changed.note.startsWith("原判 notred 2026-10-12T09:00 → "))
        assertTrue(changed.note.contains("简介通篇民国"))
        assertTrue(changed.note.contains("重裁: 重看确认是红色"))
        assertEquals("别的一条", ReviewLedger.parse(out.text).last().title)
    }

    @Test
    fun `反复重裁不叠原判链`() {
        val one = rowLine("战争风云", "notred", note = "初判", at = "2026-10-12T09:00") + "\n"
        val two = (ReviewLedger.upsert(one, intent("战争风云", Verdict.KEEP, at = "2026-10-26T11:00"))
            as LedgerOutcome.Written).text
        val three = (ReviewLedger.upsert(
            two, intent("战争风云", Verdict.NOTRED, note = "又改了", at = "2026-10-26T12:00")
        ) as LedgerOutcome.Written).text
        val note = ReviewLedger.parse(three).first().note
        assertEquals(1, Regex("原判 ").findAll(note).count())
        assertFalse(note.contains("原判 notred 2026-10-12T09:00 → 原判"))
    }

    @Test
    fun `同键两行拒绝写而不是挑一条`() {
        val text = rowLine("重名的", "keep", id = "1") + "\n" + rowLine("重名的", "notred", id = "2") + "\n"
        val out = ReviewLedger.upsert(text, intent("重名的", Verdict.NOTRED))
        assertTrue("应该拒绝写，实际：$out", out is LedgerOutcome.DuplicateRows)
        assertEquals(listOf(1, 2), (out as LedgerOutcome.DuplicateRows).lineNos)
    }

    @Test
    fun `note 里的制表符与换行一律压成空格`() {
        val squeezed = ReviewLedger.squeeze("有\t制表\n有\r回车 空格  ")
        assertFalse(squeezed.any { it == '\t' || it == '\n' || it == '\r' })
        assertEquals("有 制表 有 回车 空格", squeezed)
    }

    @Test
    fun `note 超长被截到上限`() {
        val long = "很".repeat(ReviewLedger.NOTE_MAX + 200)
        val line = ReviewLedger.render(intent("超长备注", Verdict.NOTRED, note = long))
        val note = line.split('\t')[6]
        assertTrue(note.length <= ReviewLedger.NOTE_MAX)
        assertTrue(note.endsWith("…"))
    }

    @Test
    fun `wire 串与 TrainingCorpus 里的写法逐字一致`() {
        // 教材侧认的是这几个串；这里漂一个字，重训就会把该进教材的漏掉
        val corpus = trainerRepoFile(
            "tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainingCorpus.kt"
        ).readText()
        listOf(Verdict.NOTRED, Verdict.RED_REJECT, Verdict.KEEP, Verdict.FORM_REJECT).forEach {
            assertTrue("${it.wire} 不在 TrainingCorpus 里", corpus.contains("\"${it.wire}\""))
        }
    }

    @Test
    fun `negativesOf 只吐三种不留`() {
        val text = listOf(
            rowLine("一", "notred"), rowLine("二", "keep"), rowLine("三", "red-reject"),
            rowLine("四", "form-reject"), rowLine("五", "wrong-work")
        ).joinToString("\n") + "\n"
        val neg = ReviewLedger.negativesOf(ReviewLedger.parse(text)).map { it.title }
        assertEquals(listOf("一", "三", "四"), neg)
    }
}
```

`ReviewPurgeTableTest.kt`：

```kotlin
package com.redtv.tv.trainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 派生表是装机清退的唯一依据（spec §7.1/§10.2）：能重放、能验真、坏了能指到行 */
class ReviewPurgeTableTest {

    private fun p(title: String, year: String? = "2020") = TitleYearPair(title, year)

    @Test
    fun `表头固定且两次派生逐字节相同`() {
        val a = ReviewPurgeTable.derive(listOf(p("乙亥"), p("甲子", "1990"), p("丙午", null)))
        val b = ReviewPurgeTable.derive(listOf(p("丙午", null), p("甲子", "1990"), p("乙亥")))
        assertEquals(a, b)
        assertEquals(ReviewPurgeTable.HEADER, a.split("\n").first())
    }

    @Test
    fun `按折叠键排序`() {
        val lines = ReviewPurgeTable.derive(listOf(p("乙亥"), p("甲子"))).trimEnd().split("\n").drop(1)
        val keys = lines.map { mergeKey(it.substringBefore('\t'), it.substringAfter('\t').ifBlank { null }) }
        assertEquals(keys.sorted(), keys)
    }

    @Test
    fun `同名同年折叠成一行`() {
        val t = ReviewPurgeTable.derive(listOf(p("重复的"), p("重复的"), p("另一个", "1990")))
        assertEquals(2, t.trimEnd().split("\n").drop(1).size)
    }

    @Test
    fun `表里不带时间戳也不带裁决理由`() {
        val body = ReviewPurgeTable.derive(listOf(p("一条", "1961"))).split("\n").drop(1)
        assertEquals("一条\t1961", body.first())
    }

    @Test
    fun `题名带制表符或换行拒绝派生`() {
        listOf(p("有\t制表"), p("有\n换行")).forEach { bad ->
            val e = runCatching { ReviewPurgeTable.derive(listOf(bad)) }.exceptionOrNull()
            assertTrue("应该拒绝 ${bad.title}", e is IllegalArgumentException)
        }
    }

    @Test
    fun `解析跳过注释空行并要求恰好两列`() {
        val text = ReviewPurgeTable.HEADER + "\n\n一条活着的\t2020\n"
        val ok = ReviewPurgeTable.parse(text, "test.tsv")
        assertEquals(1, ok.size)
        assertEquals("一条活着的", ok.first().title)
        assertEquals("2020", ok.first().year)
        val one = runCatching {
            ReviewPurgeTable.parse(ReviewPurgeTable.HEADER + "\n只有题名\n", "test.tsv")
        }.exceptionOrNull()
        assertTrue("缺一列要报错", one is IllegalArgumentException)
        assertTrue(one!!.message!!.contains("第 2 行"))
        val three = runCatching {
            ReviewPurgeTable.parse(ReviewPurgeTable.HEADER + "\n甲\t2020\t多一列\n", "test.tsv")
        }.exceptionOrNull()
        assertTrue("多一列也要报错", three is IllegalArgumentException)
    }

    @Test
    fun `空年份读成 null 且归一为空的题名报错`() {
        val rows = ReviewPurgeTable.parse(ReviewPurgeTable.HEADER + "\n任意年份的\t\n", "test.tsv")
        assertEquals(1, rows.size)
        assertEquals(null, rows.first().year)
        val blank = runCatching {
            ReviewPurgeTable.parse(ReviewPurgeTable.HEADER + "\n《》\t2020\n", "test.tsv")
        }.exceptionOrNull()
        assertTrue("归一后空的题名必须报错", blank is IllegalArgumentException)
    }

    @Test
    fun `重复行折叠但行数不变`() {
        val dup = ReviewPurgeTable.HEADER + "\n甲\t2020\n甲\t2020\n"
        assertEquals(1, ReviewPurgeTable.parse(dup, "test.tsv").size)
    }

    @Test
    fun `漂移能指到第一处不同的行号`() {
        val good = ReviewPurgeTable.derive(listOf(p("乙"), p("丙"), p("甲")))
        assertNull(ReviewPurgeTable.drift(good, good))
        val lines = good.split("\n")
        // 排序后正文依次是 甲(2) 乙(3) 丙(4)：把第二行正文改掉
        val tampered = (lines.take(1) + listOf("冒名\t1999") + lines.drop(3)).joinToString("\n")
        val where = ReviewPurgeTable.drift(tampered, good)
        assertTrue("应指出第 2 行，实际：$where", where != null && where!!.contains("第 2 行"))
    }

    @Test
    fun `盘上没有派生表也是一种漂移`() {
        assertTrue(ReviewPurgeTable.drift(null, ReviewPurgeTable.derive(emptyList())) != null)
    }

    @Test
    fun `派生表为空时只剩表头`() {
        assertEquals(ReviewPurgeTable.HEADER + "\n", ReviewPurgeTable.derive(emptyList()))
    }

    @Test
    fun `行数不同也报漂移`() {
        val a = ReviewPurgeTable.derive(listOf(p("甲")))
        val b = ReviewPurgeTable.derive(listOf(p("甲"), p("乙")))
        val where = ReviewPurgeTable.drift(a, b)
        assertTrue(where != null && where.contains("行数不同"))
        assertFalse(ReviewPurgeTable.drift(a, a) != null)
    }
}
```

`EvidenceIndexTest.kt`：

```kotlin
package com.redtv.tv.trainer

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 两份外部证据各算各的（spec §7.2 的证据缺口）：在片单 ≠ 保留理由，简介总表是另一条独立证据 */
class EvidenceIndexTest {

    private fun index() = EvidenceIndex(
        doulistYears = mapOf("战争风云" to setOf("2020"), "无年份的" to setOf("")),
        synopsisKeys = setOf("战争风云", "只有长简介")
    )

    @Test
    fun `同名且年份相同算片单命中`() {
        assertTrue(index().doubanListed("战争风云", "2020"))
    }

    @Test
    fun `同名但片单记的是别的年份不算命中`() {
        assertFalse(index().doubanListed("战争风云", "1990"))
    }

    @Test
    fun `片单没记年份时同名即命中`() {
        assertTrue(index().doubanListed("无年份的", "2026"))
    }

    @Test
    fun `条目自己没年份或年份非法时只要同名即命中`() {
        assertTrue(index().doubanListed("战争风云", null))
        assertTrue(index().doubanListed("战争风云", "不对的年份"))
    }

    @Test
    fun `片单里没有的名字一律不命中`() {
        assertFalse(index().doubanListed("从没上过榜", "2020"))
        assertFalse(index().doubanListed("《》", "2020"))
    }

    @Test
    fun `简介命中按归一后的片名而不是原样`() {
        assertTrue(index().synopsisListed("《战争风云》"))
        assertFalse(index().synopsisListed("另一个名字"))
    }

    @Test
    fun `两份都没沾上才算缺口`() {
        assertTrue(index().evidenceOf("谁都搜不到", "2020").gap)
        assertFalse(index().evidenceOf("战争风云", "2020").gap)
    }

    @Test
    fun `长题名即使两份证据都有也算缺口`() {
        val long = "一个非常长非常长非常长的题名"
        val i = EvidenceIndex(
            doulistYears = mapOf(EvidenceIndex.normalize(long) to setOf("2020")),
            synopsisKeys = setOf(EvidenceIndex.normalize(long))
        )
        assertTrue(i.evidenceOf(long, "2020").longTitle)
        assertTrue(i.evidenceOf(long, "2020").gap)
    }

    @Test
    fun `归一口径与 app 侧 SynopsisGate 逐字同源`() {
        // 漂了就会出现"电脑按一种键查证据、盒子按另一种键"，两份索引静默错开
        val app = trainerRepoFile("app/src/main/java/com/redtv/tv/core/spider/SynopsisGate.kt").readText()
        val ours = trainerRepoFile(
            "tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewEvidence.kt"
        ).readText()
        val re = Regex("fun normalize\\(s: String\\): String =\\s*(.+)")
        val a = re.find(app)
        val b = re.find(ours)
        assertTrue("SynopsisGate.normalize 换了写法：先同步这份副本再改断言", a != null && b != null)
        assertEquals(a!!.groupValues[1].trim(), b!!.groupValues[1].trim())
    }

    @Test
    fun `读盘时短简介不建键片单跳表头`() {
        val dir = tempAssets()
        File(dir, "douban_doulist_2800791.csv").writeText(
            "name,year\n战争风云,2020\n\"带,逗号的\",1990\n,2020\n", Charsets.UTF_8
        )
        File(dir, "douban_doulist_108592425.csv").writeText("name,year\n第二条,2021\n", Charsets.UTF_8)
        File(dir, "douban_synopsis.tsv").writeText(
            "战争风云\t${"很长很长".repeat(6)}\n短的\t只有几个字\n" +
                "\"带,逗号的\"\t${"很长很长".repeat(6)}\n",
            Charsets.UTF_8
        )
        val i = EvidenceIndex.load(dir)
        assertTrue(i.doubanListed("战争风云", "2020"))
        assertTrue(i.doubanListed("带,逗号的", "1990"))
        assertTrue(i.doubanListed("第二条", "2021"))
        assertFalse("表里点名了空名也不许建键", i.doubanListed("", "2020"))
        assertTrue(i.synopsisListed("战争风云"))
        assertTrue(i.synopsisListed("带,逗号的"))
        assertFalse("短于 20 字的简介不配当证据", i.synopsisListed("短的"))
        assertEquals(2, i.doulistTitles())
    }

    @Test
    fun `缺任一资产直接报错而不是当成零证据`() {
        val dir = tempAssets()
        File(dir, "douban_doulist_2800791.csv").writeText("name,year\n甲,2020\n", Charsets.UTF_8)
        val e = runCatching { EvidenceIndex.load(dir) }.exceptionOrNull()
        assertTrue(e is IllegalArgumentException)
        assertTrue(e!!.message!!.contains("douban_doulist_108592425.csv"))
    }

    private fun tempAssets(): File =
        File(System.getProperty("java.io.tmpdir"), "redtv-evidence-${System.nanoTime()}").apply { mkdirs() }
}
```

- [ ] **Step 2: 验证 RED**

Run: `bash ./gradlew --offline :tools:trainer:test`
Expected: FAIL —`unresolved reference: ReviewLedger` / `LedgerOutcome` / `ReviewPurgeTable` / `EvidenceIndex` / `trainerRepoFile`，编译失败、一个测试都没跑。

- [ ] **Step 3: 实现**

`ReviewLedger.kt`：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.VideoNormalizer

/**
 * 台账 `labels.tsv` 的一行。列序沿用现有文件：`pool id title year synmatch verdict note labeled_at`。
 *
 * `lineNo` 是**整份文本的 1 基行号**（含注释与表头），就地改写全靠它定位。切行口径只许一种：
 * `split("\n")`——`lines()` 会丢掉尾部空行，追加位置就会算错一位，把最后一行盖掉。
 */
data class LedgerRow(
    val pool: String,
    val id: String,
    val title: String,
    val year: String,
    val synmatch: String,
    val verdict: Verdict,
    val note: String,
    val labeledAt: String,
    val lineNo: Int
) {
    val key: String get() = mergeKey(title, year.ifBlank { null })
}

sealed class LedgerOutcome {
    data class Written(val text: String, val lineNo: Int, val appended: Boolean) : LedgerOutcome()
    object AlreadyRuled : LedgerOutcome()
    data class DuplicateRows(val key: String, val lineNos: List<Int>) : LedgerOutcome()
}

/** 台账读写（spec §9.1/§9.2）：纯字符串进出，落盘在调用方 */
object ReviewLedger {

    const val PATH = TrainingCorpus.PATH_LABELS
    const val POOL = "E"

    /** 简介比对这一列本轮一律"未比"：SynopsisGate 在 app 模块且 import 了 Android Context，编不进 trainer */
    const val SYN_UNCHECKED = "未比"

    const val NOTE_MAX = 500

    /** 已留痕的"原判 …→ "前缀；重裁先剥掉再挂新的，链子不许越叠越长 */
    private val CHAIN = Regex("^(原判 [^→]+→ )+")

    private const val COLS = 8

    fun parse(text: String, path: String = PATH): List<LedgerRow> {
        val out = ArrayList<LedgerRow>()
        for ((i, raw) in text.split("\n").withIndex()) {
            val line = raw.removeSuffix("\r")
            if (line.isBlank() || line.startsWith("#") || line.startsWith("pool")) continue
            val c = line.split('\t')
            require(c.size >= COLS) {
                "$path 第 ${i + 1} 行缺列（台账一行 $COLS 列，实测 ${c.size} 列）：${c.joinToString("⇥")}"
            }
            require(VideoNormalizer.normTitle(c[2]).isNotEmpty()) {
                "$path 第 ${i + 1} 行题名归一后为空（verdict=${c[5]}）：[${c[2]}]"
            }
            val verdict = Verdict.fromWire(c[5])
            require(verdict != null) {
                "$path 第 ${i + 1} 行的裁决认不出来：[${c[5]}]，" +
                    "认得的只有 ${Verdict.values().joinToString("/") { it.wire }}"
            }
            out.add(LedgerRow(c[0], c[1], c[2], c[3], c[4], verdict, c[6], c[7], i + 1))
        }
        return out
    }

    /** 台账是制表符分隔的：裁决人复制粘贴进来的制表符/换行会把一行劈成两行 */
    fun squeeze(value: String): String =
        value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()

    private fun clamp(value: String): String =
        if (value.length <= NOTE_MAX) value else value.substring(0, NOTE_MAX - 1) + "…"

    fun render(row: LedgerRow): String = listOf(
        row.pool, row.id, row.title, row.year, row.synmatch, row.verdict.wire, row.note, row.labeledAt
    ).joinToString("\t")

    fun intentOf(candidate: Candidate, verdict: Verdict, note: String, labeledAt: String): LedgerRow =
        LedgerRow(
            pool = POOL,
            id = candidate.row.id.substringAfter("asset:"),
            title = squeeze(candidate.row.title),
            year = squeeze(candidate.row.year ?: ""),
            synmatch = SYN_UNCHECKED,
            verdict = verdict,
            note = clamp(squeeze(note)),
            labeledAt = labeledAt,
            lineNo = 0
        )

    private fun stripChain(note: String): String = CHAIN.replace(note, "").trim()

    private fun reviseNote(old: LedgerRow, newNote: String): String = clamp(
        squeeze("原判 ${old.verdict.wire} ${old.labeledAt} → ${stripChain(old.note)} · 重裁: $newNote")
    )

    /** 追加到末尾，返回新文本与它的 1 基行号 */
    fun append(text: String, line: String): Pair<String, Int> {
        val base = if (text.isEmpty() || text.endsWith("\n")) text else text + "\n"
        return base + line + "\n" to base.count { it == '\n' } + 1
    }

    fun replaceLine(text: String, lineNo: Int, line: String): String {
        val lines = text.split("\n")
        require(lineNo in 1..lines.size && lines[lineNo - 1].isNotBlank()) {
            "台账里没有第 $lineNo 行，拒绝改写（多半是并行会话刚动过这份文件）"
        }
        val mutated = lines.toMutableList()
        mutated[lineNo - 1] = line
        return mutated.joinToString("\n")
    }

    /**
     * 一裁决一台账行（spec §9.2）：同键同裁决什么都不做；改判就地改写并留痕；
     * **同键两行一律拒绝**——台账是手维护文件，重复行意味着上一次写坏了，
     * 挑一条改会让另一条继续当依据，比不改更危险。
     */
    fun upsert(text: String, intent: LedgerRow): LedgerOutcome {
        val hits = parse(text).filter { it.key == intent.key }
        if (hits.size > 1) return LedgerOutcome.DuplicateRows(intent.key, hits.map { it.lineNo })
        if (hits.isEmpty()) {
            val (next, lineNo) = append(text, render(intent))
            return LedgerOutcome.Written(next, lineNo, appended = true)
        }
        val old = hits.first()
        if (old.verdict == intent.verdict) return LedgerOutcome.AlreadyRuled
        val rewritten = old.copy(
            verdict = intent.verdict,
            note = reviseNote(old, intent.note),
            labeledAt = intent.labeledAt
        )
        return LedgerOutcome.Written(replaceLine(text, old.lineNo, render(rewritten)), old.lineNo, false)
    }

    /** 进教材/进派生表的三种"不留"；keep 与 wrong-work 只留痕不进分母 */
    fun negativesOf(rows: List<LedgerRow>): List<TitleYearPair> =
        rows.filter { it.verdict.purge }
            .map { TitleYearPair(it.title, it.year.ifBlank { null }) }
}
```

`ReviewPurgeTable.kt`：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.VideoNormalizer

/**
 * 派生表 `app/src/main/assets/review_purges.tsv`（spec §7.1/§10.2）。
 *
 * 它是台账的**投影**，只由 `derive` 整体重写，手改没有意义（下一次 review 就被覆盖）。
 * 不带版本号也不带时间戳：内容相同的两版必须逐字节相同，否则开机迁移的 sha256 会白重放一次。
 */
object ReviewPurgeTable {

    const val PATH = "app/src/main/assets/review_purges.tsv"
    const val HEADER = "# title\tyear"

    fun derive(negatives: List<TitleYearPair>): String {
        val folded = LinkedHashMap<String, TitleYearPair>()
        for (p in negatives) {
            for (v in listOf(p.title, p.year ?: "")) {
                require(!v.contains('\t') && !v.contains('\n') && !v.contains('\r')) {
                    "题名或年份里带了制表符/换行，会写坏派生表：[${p.title}]"
                }
            }
            folded.putIfAbsent(mergeKey(p.title, p.year), p)
        }
        val body = folded.toList().sortedBy { it.first }.joinToString("\n") { (_, p) ->
            "${ReviewLedger.squeeze(p.title)}\t${p.year ?: ""}"
        }
        return if (body.isEmpty()) "$HEADER\n" else "$HEADER\n$body\n"
    }

    /** 严格解析：坏行带行号当场抛。宁可整张表不应用，也不能把"半张表"当成一整张 */
    fun parse(text: String, path: String): List<TitleYearPair> {
        val out = ArrayList<TitleYearPair>()
        val seen = HashSet<String>()
        for ((i, raw) in text.split("\n").withIndex()) {
            val line = raw.removeSuffix("\r")
            if (line.isBlank() || line.startsWith("#")) continue
            val c = line.split('\t')
            require(c.size == 2) {
                "$path 第 ${i + 1} 行应该是「题名⇥年份」两列，实测 ${c.size} 列：[${line}]"
            }
            val title = c[0].trim()
            require(VideoNormalizer.normTitle(title).isNotEmpty()) {
                "$path 第 ${i + 1} 行题名归一后为空，这一行清退不了任何片子：[${c[0]}]"
            }
            val year = c[1].trim().ifBlank { null }
            if (seen.add(mergeKey(title, year))) out.add(TitleYearPair(title, year))
        }
        return out
    }

    /** 收尾自校验：盘上的表和台账推出的表差在哪一行 */
    fun drift(diskText: String?, derivedText: String): String? {
        if (diskText == null) return "盘上没有派生表：装机依据还没写出来"
        val a = diskText.split("\n")
        val b = derivedText.split("\n")
        if (a == b) return null
        val n = minOf(a.size, b.size)
        for (i in 0 until n) if (a[i] != b[i]) {
            return "第 ${i + 1} 行不一致：盘上[${a[i]}] 应为[${b[i]}]"
        }
        return "第 ${n + 1} 行起行数不同：盘上 ${a.size} 行 / 应为 ${b.size} 行"
    }
}
```

`ReviewEvidence.kt`：

```kotlin
package com.redtv.tv.trainer

import com.github.houbb.opencc4j.util.ZhConverterUtil
import com.redtv.tv.core.spider.VideoNormalizer
import java.io.File

/**
 * 两份外部证据 + 一条形态线索（spec §7.2）。三份资产都在 assets 里，电脑侧读盘、不联网。
 *
 * `normalize` 是 app 侧 `SynopsisGate.normalize` 的**副本**（那边 import 了 Android Context，
 * trainer 白名单编不进来），两边必须逐字相同——由 `EvidenceIndexTest` 的源码守卫钉住。
 * 漂了就会出现"电脑按一种键查证据、盒子按另一种键"，两份索引静默错开。
 */
class EvidenceIndex(
    private val doulistYears: Map<String, Set<String>>,
    private val synopsisKeys: Set<String>
) {

    fun doubanListed(title: String, year: String?): Boolean {
        val key = normalize(title)
        if (key.isEmpty()) return false
        val years = doulistYears[key] ?: return false
        val cleaned = if (year == null) null else VideoNormalizer.cleanYear(year)
        if (cleaned == null) return true
        return cleaned in years || ANY_YEAR in years
    }

    fun synopsisListed(title: String): Boolean {
        val key = normalize(title)
        return key.isNotEmpty() && key in synopsisKeys
    }

    fun evidenceOf(title: String, year: String?): Evidence = Evidence(
        doubanListed = doubanListed(title, year),
        synopsisListed = synopsisListed(title),
        longTitle = VideoNormalizer.isLongTitle(title)
    )

    /** 单测用它核对片单规模，别把"读到 0 个片名"当成正常 */
    fun doulistTitles(): Int = doulistYears.size

    companion object {

        /** 片单里年份缺失时的哨兵：让"同名但片单没记年份"仍算命中 */
        private const val ANY_YEAR = ""
        private const val MIN_TEXT_LEN = 20

        private val DOULIST_ASSETS = listOf(
            "douban_doulist_2800791.csv",
            "douban_doulist_108592425.csv"
        )
        private const val SYNOPSIS_ASSET = "douban_synopsis.tsv"

        /** 只留汉字/字母/数字并小写：标点、空格、括号在两边写法不同，留着只会制造假不重合 */
        internal fun normalize(s: String): String =
            ZhConverterUtil.toSimple(s).filter { it.isLetterOrDigit() }.lowercase()

        /** 极简 CSV 行解析：支持双引号包裹与 "" 转义（与 app 侧 `DoubanDoulist.parseRow` 同一口径） */
        internal fun parseRow(line: String): List<String> {
            val out = mutableListOf<String>()
            val sb = StringBuilder()
            var inQuotes = false
            var i = 0
            while (i < line.length) {
                val c = line[i]
                when {
                    c == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                    c == '"' -> inQuotes = !inQuotes
                    c == ',' && !inQuotes -> { out.add(sb.toString().trim()); sb.setLength(0) }
                    else -> sb.append(c)
                }
                i++
            }
            out.add(sb.toString().trim())
            return out
        }

        fun load(assetsDir: File): EvidenceIndex {
            for (name in DOULIST_ASSETS + SYNOPSIS_ASSET) {
                require(File(assetsDir, name).isFile) {
                    "缺证据资产 $name（在 $assetsDir 下）：宁可退出，也不要把「读不到」当成「没有证据」"
                }
            }
            val doulist = HashMap<String, MutableSet<String>>()
            for (name in DOULIST_ASSETS) {
                File(assetsDir, name).readLines(Charsets.UTF_8).drop(1).forEach { line ->
                    val cols = parseRow(line)
                    if (cols.size < 2 || cols[0].isBlank()) return@forEach
                    val key = normalize(cols[0])
                    if (key.isEmpty()) return@forEach
                    doulist.getOrPut(key) { mutableSetOf() } +=
                        VideoNormalizer.cleanYear(cols[1]) ?: ANY_YEAR
                }
            }
            val synopsis = HashSet<String>()
            File(assetsDir, SYNOPSIS_ASSET).forEachLine(Charsets.UTF_8) { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0) return@forEachLine
                val key = normalize(line.substring(0, tab))
                if (key.isEmpty()) return@forEachLine
                val text = normalize(line.substring(tab + 1))
                if (text.length >= MIN_TEXT_LEN) synopsis.add(key)
            }
            return EvidenceIndex(doulist, synopsis)
        }
    }
}
```

- [ ] **Step 4: 验证 GREEN**

Run: `bash ./gradlew --offline :tools:trainer:test --tests "com.redtv.tv.trainer.ReviewLedgerTest" --tests "com.redtv.tv.trainer.ReviewPurgeTableTest" --tests "com.redtv.tv.trainer.EvidenceIndexTest"`
Expected: PASS，`failures=0 errors=0`；`归一口径与 app 侧 SynopsisGate 逐字同源` 这条必须真跑到（若它报"SynopsisGate.normalize 换了写法"说明正则没匹配上，回去核对而不是放宽正则）。
再跑 `bash ./gradlew --offline :tools:trainer:test` 全模块确认既有用例仍全绿。

- [ ] **Step 4.5: 变异取证（2026-10-27 实跑，逐条必须有牙）**

每条=从 `/c/tmp/t2mut/` 取干净副本、`sed` 改一处、删旧 `build/test-results` 再聚焦跑、读 XML 的 `tests=/failures=/errors=` 三个属性、跑完 `md5sum -c` 还原核对。
**读数口径**：只 grep `failures=` 会把「抛异常类失败」（记在 `errors=`）误读成无牙——首轮 N9 就是这么假阴的，下面所有行都是按三属性一起读的重测值。

| # | 变异 | 抓到它的用例 | 结果 |
|---|---|---|---|
| N1 | `require(c.size >= COLS)` 的 `COLS` 8→6（抄 `TrainingCorpus.labelRows` 的宽松口径） | `缺列直接报错并指出行号` | **首跑 failures=0（无牙：5 列坏行在 8 和 6 下都报错）**→ 夹具坏行改 7 列后 failures=1 ✓ |
| N2 | 去掉「题名归一为空」的 `require` | `题名归一为空是坏行哪怕裁决是留` | failures=1 ✓ |
| N3 | `Verdict.fromWire(c[5]) ?: KEEP`（认不出的裁决静默当留） | `认不出的裁决是坏行不是静默跳过` | failures=1 ✓ |
| N4 | `hits.size > 1` 改成 `> 2`（同键两行挑一条改） | `同键两行拒绝写而不是挑一条` | failures=1 ✓ |
| N5 | 去掉 `old.verdict == intent.verdict` 的 `AlreadyRuled` 短路 | `同键同裁决不动台账` | failures=1 ✓ |
| N6 | `stripChain` 不剥旧链（原判链越叠越长） | `反复重裁不叠原判链` | failures=1 ✓ |
| N7 | `append` 返回的行号少 1 | `新裁决追加到末尾` | **首跑实验无效**（perl 模式没匹配上源码里的 `'\n'` 字面量，改动根本没落地）→ 换 `sed` 行号定址重跑 failures=1 ✓ |
| N8 | `clamp` 不截断（`NOTE_MAX` 形同虚设） | `note 超长被截到上限` | failures=1 ✓ |
| N9 | `parse` 退回 `raw.trimEnd()` | `末列为空是占位不是缺列` | **首跑报 failures=0**（当时 harness 只 grep `failures=`、且没核对 XML 是不是本轮新写的）→ 删旧结果目录 + 三属性一起读后 failures=1 ✓；首跑那个 0 复现不出来，判为读数问题而不是无牙 |
| N10 | `negativesOf` 判据 `it.verdict.purge` 改成 `!= Verdict.KEEP` | `negativesOf 只吐三种不留` | failures=1 ✓ |
| P1 | `derive` 的 `sortedBy` 改成 `sortedByDescending` | `按折叠键排序` | failures=1 ✓ |
| P2 | `require(c.size == 2)` 改成 `>= 2`（多列坏行放行） | `解析跳过注释空行并要求恰好两列` | failures=1 ✓ |
| P3 | 派生表 `parse` 退回 `trimEnd()` | `空年份读成 null 且归一为空的题名报错` + `派生再解析回同一批键` | failures=2 ✓ |
| P4 | `drift` 去掉 `if (a == b) return null`（相同也报漂移） | `漂移能指到第一处不同的行号` + `行数不同也报漂移` | failures=2 ✓ |
| P5 | `drift` 的逐行循环 `until n` 改成 `until 0`（只会报行数不同） | `漂移能指到第一处不同的行号` | failures=1 ✓ |
| P6 | `parse` 去掉 `seen` 去重（重复行原样吐） | `重复行折叠但行数不变` | failures=1 ✓ |
| P7 | `derive` 的制表符/换行 `require(false)`（闸门永关） | 派生侧 7 条用例同时变红 | failures=7 ✓ |
| E1 | `doubanListed` 去掉 `\|\| ANY_YEAR in years` | `片单没记年份时同名即命中` | failures=1 ✓ |
| E2 | 条目无年份/年份非法时 `return true` 改 `false` | `条目自己没年份或年份非法时只要同名即命中` | failures=1 ✓ |
| E3 | `MIN_TEXT_LEN` 20→1（短简介也当证据） | `读盘时短简介不建键片单跳表头` | failures=1 ✓ |
| E4 | 缺资产校验的名单里去掉 `douban_synopsis.tsv` | **首跑 failures=0（无牙）**：原用例只断言「缺第二份片单要点名」，简介总表这一路没人验 → 改成 `三份证据资产缺哪一份就点名哪一份`（三份逐个缺失各验一次）后 failures=1 ✓ |
| E5 | 片单 `drop(1)` 改 `drop(0)`（表头当数据读） | `读盘时短简介不建键片单跳表头`（`doulistTitles()` 由 3 变 4） | failures=1 ✓ |
| E6 | `parseRow` 不再进出引号（`"带,逗号"` 被劈成两列） | 同一条 | failures=1 ✓ |
| E7 | `normalize` 去掉 `.lowercase()` | `归一口径与 app 侧 SynopsisGate 逐字同源`（源码守卫） | failures=1 ✓ |
| E8 | 空键三道闸逐条单拆：`cols[0].isBlank()`／建键前归一空键／查询侧归一空键 | 单拆任一条都 **failures=0** | **纵深防御，照实登记**：三条同时拆才变红（抓到 `读盘时短简介不建键片单跳表头`）；一条闸门拦得住的用例本来就该绿，不为冗余保险硬造用例 |
| E9 | `synopsisListed` 去掉 `key.isNotEmpty()` | failures=0 | 同上：`""` 从来进不了 `synopsisKeys`（建键侧同批闸门先拦住），这条是保险不是判据 |

**全模块回归**（`bash ./gradlew --offline :tools:trainer:test --rerun-tasks`，BUILD SUCCESSFUL）：12 个 suite、**tests=118 failures=0 errors=0**
= Task 1 的 75 条 + 本批 43 条（`ReviewLedgerTest` 18 / `ReviewPurgeTableTest` 13 / `EvidenceIndexTest` 12）。

### 落地时对计划的修正（前四节代码块里已就地改正 5 处：`CHAIN.replace` 少实参、Task 2 两处 `parse` 的 `trimEnd`、Task 5/Task 7 各一处同构解析块；其余各条按本表登记，不逐条重贴代码）

1. **编不过**：`CHAIN.replace(note).trim()` 少第二个实参 → `CHAIN.replace(note, "").trim()`。
2. **`trimEnd()` 会削掉尾部制表符**（计划两处、以及 Task 5/7 的两处同构解析块）：台账/派生表里「题名⇥空年份」「…⇥空 labeled_at」都是**有效占位行**，
   `trimEnd()` 把末列的制表符一起削走，读成假「缺列」坏行。落地写法＝`raw.removeSuffix("\r")` + `line.isBlank()`，四处计划代码块已就地改掉；
   牙＝`末列为空是占位不是缺列`（N9）与 `空年份读成 null 且归一为空的题名报错`（P3）。
3. **行号算错**：`表头注释与空行不计数但真实行号是 1 基` 断言 5，实际 1 基是 **4**（`# 标注表`=1、表头=2、空行=3、数据行=4）。
4. **夹具自相矛盾**：`行数不同也报漂移` 原写法两份表都以 `\n` 结尾、第一处差异落在第 3 行的**内容**上，永远走不到「行数不同」分支。
   落地写法＝拿 `derived.substringBeforeLast("\n")`（只砍掉尾换行、行数不等而内容前缀相同）当盘上表。
5. **汉字序按 UTF-16 码位不是拼音**：丙 U+4E19 < 乙 U+4E59 < 甲 U+7532。计划里 `漂移能指到…` 的行号注释「甲(2) 乙(3) 丙(4)」与
   `derive(甲,乙)` 的排序预期都按拼音假设写反了，已按码位序改正（P1 证明排序这一维真有牙）。
6. **wire 守卫断言了源码里不存在的东西**：`TrainingCorpus` 只有 `"notred"`/`"red-reject"`/`"keep"` 三个字面量，`form-reject` 只出现在注释里。
   落地＝守卫只断言三种，另补 `五种裁决都能被台账认下来`（真实台账 223 行里 form-reject 55 条、wrong-work 11 条，静默跳过＝丢样本）。
7. **helper 与调用不匹配**：计划正文有 `intent("新裁的")` 单参调用，而 helper 的 `verdict` 无默认值 → 给 `verdict` 加默认 `Verdict.NOTRED`。
8. **用了不存在的属性**：`TitleYearPair` 没有 `key`（`TrainingCorpus.vetoKey` 是 private）→ 往返用例里写 `mergeKey(it.title, it.year)`。
9. **数字按实盘校正**：片单键数是 **3** 不是 2（两份 csv 各建键，`第二条` 来自 `108592425` 那份）；
   另补三条计划没写的用例：`派生再解析回同一批键`（derive→parse 往返同一批折叠键）、
   `随包的三份证据资产真读得动`（`doulistTitles() >= 1000` 且 `synopsisListed("我的团长我的团")`，防止「读到 0 个片名」被当成正常）、
   `三份证据资产缺哪一份就点名哪一份`（E4 补出来的）。

- [ ] **Step 5: 请示提交**

报「Task 2 台账/派生表/证据索引完成，新增 N 条全绿；是否提交」。

---

### Task 3: 设备侧取库与 asset 打墓碑

**Files:**
- Create: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewPreflight.kt`
- Create: `.../trainer/LibrarySource.kt`
- Create: `.../trainer/AssetTombstone.kt`
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewPreflightTest.kt`
- Test: `.../trainer/LibrarySourceTest.kt`
- Test: `.../trainer/AssetTombstoneTest.kt`
- Test: `.../trainer/SqliteFixture.kt`（测试专用：JDBC 建一份最小三表库）

**Interfaces:**
- Produces:
  - `object ReviewPreflight { PACKAGE, DB_PATH, DB_DIR, parseLocalProperties, adbCandidatePath, serials, hasRoot, hasPackage, assess(devicesText, suIdText?, pmPathText?, envSerial?): List<String> }`
  - `data class PulledFile(val file: File, val bytes: Int, val sha256: String)`
  - `data class DeviceLibrary(val dir: File, val db: File, val wal: File?, val serial: String, val liveCount: Int, val rows: List<VideoRow>)`
  - `object LibrarySource { forceStop, pull(adb, serial, outRoot), connect(File): Connection, verifyAndCount(File): Int, readRows(File): List<VideoRow>, merge(device, asset): List<VideoRow> }`
  - `sealed class TombstoneChoice { Single(id) ; None ; Ambiguous(rows) }`
  - `sealed class TombstoneOutcome { Purged(id, linesDropped) ; NotLive ; Refused(reason) }`
  - `data class TombstoneApplied(val videosTombstoned: Int, val linesDropped: Int)`
  - `object AssetTombstone { choose(liveRows, title, year), tombstone(conn, ids, now): TombstoneApplied, purge(assetDb: File, backupRoot: File, entry: TitleYearPair, now: Long): TombstoneOutcome }`

- [ ] **Step 1: 写失败测试**

`ReviewPreflightTest.kt`：

```kotlin
package com.redtv.tv.trainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 预检（spec §6.1）：拉库前的四道门，任何一道不过就退出，绝不退回旧库或 asset 库 */
class ReviewPreflightTest {

    private val oneDevice = "List of devices attached\nemulator-5554\tdevice\n\n"
    private val twoDevices = "List of devices attached\nemulator-5554\tdevice\n127.0.0.1:5555\tdevice\n\n"

    @Test
    fun `local.properties 的反斜杠转义要还原`() {
        val map = ReviewPreflight.parseLocalProperties("sdk.dir=C\\:\\\\Users\\\\Administrator\\\\Sdk\n")
        assertEquals("C:\\Users\\Administrator\\Sdk", map["sdk.dir"])
    }

    @Test
    fun `注释与空行不算配置`() {
        val map = ReviewPreflight.parseLocalProperties("# 说明\n\nsdk.dir=/tmp/sdk\n")
        assertEquals(1, map.size)
        assertEquals("/tmp/sdk", map["sdk.dir"])
    }

    @Test
    fun `adb 候选路径按平台分叉`() {
        assertEquals(
            "C:\\Sdk\\platform-tools\\adb.exe",
            ReviewPreflight.adbCandidatePath("C:\\Sdk", isWindows = true)
        )
        assertEquals("/Sdk/platform-tools/adb", ReviewPreflight.adbCandidatePath("/Sdk", isWindows = false))
        assertEquals("adb", ReviewPreflight.adbCandidatePath(null, isWindows = true))
    }

    @Test
    fun `devices 输出只认 device 状态且吃掉 CRLF`() {
        assertEquals(
            listOf("emulator-5554"),
            ReviewPreflight.serials("List of devices attached\r\nemulator-5554\tdevice\r\n\r\n")
        )
        assertTrue(ReviewPreflight.serials("offline:1234\tdevice\n").isEmpty())
        assertEquals(emptyList<String>(), ReviewPreflight.serials("no serial number\n"))
    }

    @Test
    fun `root 判据只认 uid=0`() {
        assertTrue(ReviewPreflight.hasRoot("uid=0(root) gid=0(root) groups=0(root)"))
        assertFalse(ReviewPreflight.hasRoot("uid=2000(shell) gid=2000(shell)"))
        assertFalse(ReviewPreflight.hasRoot(""))
    }

    @Test
    fun `包存在判据`() {
        assertTrue(ReviewPreflight.hasPackage("package:/data/app/com.redtv.tv-1/base.apk"))
        assertFalse(ReviewPreflight.hasPackage("Error: package not found"))
    }

    @Test
    fun `一台设备都没有要拦`() {
        val blocks = ReviewPreflight.assess("List of devices attached\n\n", "uid=0(root)", "package:/x")
        assertEquals(1, blocks.size)
        assertTrue(blocks.first().contains("没有"))
    }

    @Test
    fun `多台设备且没点名 serial 要拦`() {
        val blocks = ReviewPreflight.assess(twoDevices, "uid=0(root)", "package:/x", envSerial = null)
        assertTrue(blocks.any { it.contains("ANDROID_SERIAL") })
    }

    @Test
    fun `多台设备但 ANDROID_SERIAL 点名了放行`() {
        val blocks = ReviewPreflight.assess(twoDevices, "uid=0(root)", "package:/x", envSerial = "emulator-5554")
        assertTrue("应该放行，实际拦条：$blocks", blocks.isEmpty())
    }

    @Test
    fun `没开 root 要拦`() {
        val blocks = ReviewPreflight.assess(oneDevice, "uid=2000(shell)", "package:/x")
        assertTrue(blocks.any { it.contains("root") })
    }

    @Test
    fun `设备上没装我们的包要拦`() {
        val blocks = ReviewPreflight.assess(oneDevice, "uid=0(root)", "Error: package not found")
        assertTrue(blocks.any { it.contains(ReviewPreflight.PACKAGE) })
    }

    @Test
    fun `非 device 状态的设备不会被选中`() {
        val text = "List of devices attached\nemulator-5554\toffline\nemulator-5556\tunauthorized\n\n"
        assertTrue(ReviewPreflight.serials(text).isEmpty())
    }

    @Test
    fun `只有一台外来实例时靠包名校验拦住`() {
        // 127.0.0.1:5555 是外来 com.jiandian 实例：它没有我们的包，pm path 回空 → 必须拦，
        // 预检从不"猜一台"，靠的是包名这一道
        val blocks = ReviewPreflight.assess(
            "List of devices attached\n127.0.0.1:5555\tdevice\n\n",
            "uid=0(root)", "Error: package not found"
        )
        assertEquals(1, blocks.size)
        assertTrue(blocks.first().contains(ReviewPreflight.PACKAGE))
    }

    @Test
    fun `点名的 serial 不在设备表里要拦`() {
        val blocks = ReviewPreflight.assess(oneDevice, "uid=0(root)", "package:/x", envSerial = "emulator-9999")
        assertTrue(blocks.any { it.contains("emulator-9999") })
    }

    @Test
    fun `预检把能一并报的问题全报出来`() {
        val blocks = ReviewPreflight.assess(oneDevice, "uid=2000(shell)", "Error: package not found")
        assertEquals(2, blocks.size)
    }
}
```

`SqliteFixture.kt` + `LibrarySourceTest.kt`：

```kotlin
package com.redtv.tv.trainer

import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/**
 * 单测用的最小三表库：只建本轮 SQL 真会碰到的列。
 * 真 schema 还有一堆列，但我们的 UPDATE/SELECT 只写这些列名——列名漂了这里就会炸。
 */
internal object SqliteFixture {

    fun create(conn: Connection) {
        conn.createStatement().use {
            it.executeUpdate(
                "CREATE TABLE tb_video (id INTEGER PRIMARY KEY, title TEXT, year TEXT, category TEXT," +
                    " type_name TEXT, description TEXT, create_time INTEGER, source_site_id INTEGER," +
                    " deleted INTEGER, status INTEGER, update_time INTEGER)"
            )
            it.executeUpdate(
                "CREATE TABLE tb_play_line (id INTEGER PRIMARY KEY AUTOINCREMENT, video_id INTEGER," +
                    " line_name TEXT, episode_index INTEGER, deleted INTEGER, update_time INTEGER)"
            )
            it.executeUpdate(
                "CREATE TABLE tb_watch_progress (video_id INTEGER, episode_index INTEGER," +
                    " position_sec INTEGER, update_time INTEGER)"
            )
            it.executeUpdate("CREATE TABLE tb_source_site (id INTEGER PRIMARY KEY, name TEXT)")
        }
    }

    fun insertVideo(
        conn: Connection, id: Long, title: String, year: String?, deleted: Int = 0,
        status: Int = 1, description: String = "一条简介", createTime: Long = 100L
    ) {
        conn.prepareStatement(
            "INSERT INTO tb_video (id, title, year, category, type_name, description, create_time," +
                " source_site_id, deleted, status, update_time) VALUES (?,?,?,?,?,?,?,?,?,?,?)"
        ).use { ps ->
            ps.setLong(1, id); ps.setString(2, title); ps.setString(3, year)
            ps.setString(4, "电视剧"); ps.setString(5, "国产剧"); ps.setString(6, description)
            ps.setLong(7, createTime); ps.setLong(8, 1L)
            ps.setInt(9, deleted); ps.setInt(10, status); ps.setLong(11, createTime)
            ps.executeUpdate()
        }
    }

    fun insertSite(conn: Connection, id: Long, name: String) {
        conn.prepareStatement("INSERT INTO tb_source_site (id, name) VALUES (?,?)").use {
            it.setLong(1, id); it.setString(2, name); it.executeUpdate()
        }
    }

    fun insertLine(conn: Connection, videoId: Long, lineName: String, episodeIndex: Int, deleted: Int = 0) {
        conn.prepareStatement(
            "INSERT INTO tb_play_line (video_id, line_name, episode_index, deleted) VALUES (?,?,?,?)"
        ).use {
            it.setLong(1, videoId); it.setString(2, lineName); it.setInt(3, episodeIndex)
            it.setInt(4, deleted); it.executeUpdate()
        }
    }

    fun insertProgress(conn: Connection, videoId: Long) {
        conn.prepareStatement(
            "INSERT INTO tb_watch_progress (video_id, episode_index, position_sec, update_time) VALUES (?,?,?,?)"
        ).use {
            it.setLong(1, videoId); it.setInt(2, 1); it.setInt(3, 10); it.setLong(4, 1L); it.executeUpdate()
        }
    }
}
```

```kotlin
package com.redtv.tv.trainer

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 取库（spec §6.2/§6.3/§6.4）：验真口径 + 行读取 + 设备优先合并 */
class LibrarySourceTest {

    private fun tmpDb(name: String): File =
        File(System.getProperty("java.io.tmpdir"), "redtv-libsrc-$name-${System.nanoTime()}.db")

    private fun fixture(name: String): File {
        val f = tmpDb(name)
        LibrarySource.connect(f).use { conn ->
            SqliteFixture.create(conn)
            SqliteFixture.insertSite(conn, 1L, "极速")
            SqliteFixture.insertVideo(conn, 10L, "留下的那部", "2020")
            SqliteFixture.insertVideo(conn, 11L, "已下架的", "2019", deleted = 1, status = 0)
            SqliteFixture.insertVideo(conn, 12L, "被拦停的", "2021", status = 0)
            SqliteFixture.insertLine(conn, 10L, "线路一", 1)
            SqliteFixture.insertLine(conn, 10L, "线路一", 2)
            SqliteFixture.insertLine(conn, 10L, "线路二", 1)
            SqliteFixture.insertLine(conn, 10L, "死线", 1, deleted = 1)
        }
        return f
    }

    @Test
    fun `integrity_check 不 ok 就拒绝`() {
        val f = tmpDb("broken")
        f.writeBytes(ByteArray(4096) { (it % 251).toByte() })
        val e = runCatching { LibrarySource.verifyAndCount(f) }.exceptionOrNull()
        assertTrue(e != null)
    }

    @Test
    fun `活条目只算 deleted=0 且 status=1`() {
        val f = fixture("live")
        assertEquals(1, LibrarySource.verifyAndCount(f))
        assertEquals(1, LibrarySource.readRows(f).count { r -> r.live })
        assertEquals(3, LibrarySource.readRows(f).size)
    }

    @Test
    fun `空库直接报错`() {
        val f = tmpDb("empty")
        LibrarySource.connect(f).use { conn -> SqliteFixture.create(conn) }
        val e = runCatching { LibrarySource.verifyAndCount(f) }.exceptionOrNull()
        assertTrue("活条目 0 必须拦下", e != null)
    }

    @Test
    fun `行里带上集数线路数与源名`() {
        val row = LibrarySource.readRows(fixture("rows")).first()
        assertEquals("10", row.id)
        assertEquals("留下的那部", row.title)
        assertEquals("2020", row.year)
        assertEquals("极速", row.sourceName)
        assertEquals(2, row.episodeCount)
        assertEquals(2, row.lineCount)
        assertTrue(row.live)
        assertFalse(row.fromDevice)
    }

    @Test
    fun `墓碑行也读出来但标成不活`() {
        val rows = LibrarySource.readRows(fixture("tomb"))
        assertEquals(2, rows.count { !it.live })
    }

    @Test
    fun `合并时设备行覆盖同名 asset 行`() {
        val asset = LibrarySource.readRows(fixture("asset")).map { it.copy(fromDevice = false) }
        val device = LibrarySource.readRows(fixture("device"))
            .map { it.copy(id = "77", fromDevice = true) }
            .filter { it.live }
        val merged = LibrarySource.merge(device, asset)
        val hit = merged.first { it.title == "留下的那部" }
        assertTrue("设备行没顶掉 asset 行", hit.fromDevice && hit.id == "77")
        assertEquals(
            1,
            merged.count { it.title == "留下的那部" }
        )
    }

    @Test
    fun `asset 行 id 一律带 asset 前缀`() {
        val merged = LibrarySource.merge(emptyList(), LibrarySource.readRows(fixture("prefix")))
        assertTrue(merged.all { it.id.startsWith("asset:") })
        assertNotNull(merged.first().numericId)
    }

    @Test
    fun `设备独有的行照单全收`() {
        val asset = LibrarySource.readRows(fixture("a2")).filter { !it.live }
        val device = listOf(
            VideoRow("900", "设备自采新片", "2026", "电视剧", "国产剧", "量子", "简介",
                12, 4, 0L, true, true)
        )
        val merged = LibrarySource.merge(device, asset)
        assertEquals(1, merged.count { it.title == "设备自采新片" })
        assertTrue(merged.first { it.title == "设备自采新片" }.fromDevice)
    }

    @Test
    fun `年份非法的行按无年份参与折叠`() {
        val f = tmpDb("badyear")
        LibrarySource.connect(f).use { conn ->
            SqliteFixture.create(conn)
            SqliteFixture.insertVideo(conn, 5L, "年份乱的", "2020年度")
        }
        val row = LibrarySource.readRows(f).first()
        assertEquals(null, row.year)
        assertEquals(mergeKey("年份乱的", null), row.key)
    }
}
```

`AssetTombstoneTest.kt`：

```kotlin
package com.redtv.tv.trainer

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** asset 库打墓碑（spec §7.1/§9.2）：改名式删除的唯一入口，宁可拒绝也不许猜 */
class AssetTombstoneTest {

    /** 每条用例一个私有目录：断言"没留下残骸"必须只看自己那块地方 */
    private class Harness(name: String) {
        val dir = File(System.getProperty("java.io.tmpdir"), "redtv-tomb-$name-${System.nanoTime()}").apply { mkdirs() }
        val db = File(dir, "redtv.db")
        val backup = File(dir, "backup")
        init {
            LibrarySource.connect(db).use { conn ->
                SqliteFixture.create(conn)
                SqliteFixture.insertVideo(conn, 10L, "留下的那部", "2020")
                SqliteFixture.insertVideo(conn, 11L, "要清的", "2019")
                SqliteFixture.insertVideo(conn, 12L, "要清的", "2020")
                SqliteFixture.insertVideo(conn, 13L, "重名的", "2021")
                SqliteFixture.insertVideo(conn, 14L, "重名的", "2021")
                SqliteFixture.insertVideo(conn, 15L, "已经是墓碑", "2020", deleted = 1, status = 0)
                SqliteFixture.insertLine(conn, 11L, "线路一", 1)
                SqliteFixture.insertLine(conn, 12L, "线路一", 1)
                SqliteFixture.insertLine(conn, 12L, "线路一", 2)
                SqliteFixture.insertProgress(conn, 12L)
                SqliteFixture.insertProgress(conn, 13L)
            }
        }
        fun live(): List<VideoRow> = LibrarySource.readRows(db).filter { it.live }
        fun count(sql: String): Int = LibrarySource.connect(db).use { c ->
            c.createStatement().use { s ->
                s.executeQuery(sql).let { rs -> rs.next(); rs.getInt(1) }
            }
        }
    }

    @Test
    fun `同名不同年只点中年那一条`() {
        val h = Harness("year")
        val choice = AssetTombstone.choose(h.live(), "要清的", "2019")
        assertTrue(choice is TombstoneChoice.Single)
        assertEquals(11L, (choice as TombstoneChoice.Single).id)
    }

    @Test
    fun `同名同年两行拒绝而不是挑一条`() {
        val h = Harness("dup")
        val choice = AssetTombstone.choose(h.live(), "重名的", "2021")
        assertTrue("两行必须报歧义，实际：$choice", choice is TombstoneChoice.Ambiguous)
        assertEquals(2, (choice as TombstoneChoice.Ambiguous).rows.size)
    }

    @Test
    fun `归一后同名视为同名`() {
        val h = Harness("norm")
        val choice = AssetTombstone.choose(h.live(), "《要清的》", "2019")
        assertTrue(choice is TombstoneChoice.Single)
    }

    @Test
    fun `库里没有这一部`() {
        val h = Harness("none")
        assertTrue(AssetTombstone.choose(h.live(), "查无此片", "2020") is TombstoneChoice.None)
    }

    @Test
    fun `墓碑行不算库里没有也不算命中`() {
        val h = Harness("already")
        assertTrue(AssetTombstone.choose(h.live(), "已经是墓碑", "2020") is TombstoneChoice.None)
    }

    @Test
    fun `打墓碑同时软删线路并口径一致`() {
        val h = Harness("apply")
        LibrarySource.connect(h.db).use { conn ->
            val applied = AssetTombstone.tombstone(conn, listOf(12L), 999L)
            assertEquals(2, applied.linesDropped)
            assertEquals(1, applied.videosTombstoned)
        }
        assertEquals(0, h.count("SELECT COUNT(*) FROM tb_video WHERE id=12 AND deleted=0"))
        assertEquals(0, h.count("SELECT COUNT(*) FROM tb_video WHERE id=12 AND status=1"))
        assertEquals(0, h.count("SELECT COUNT(*) FROM tb_play_line WHERE video_id=12 AND deleted=0"))
    }

    @Test
    fun `清退即清观看痕迹含其它墓碑行`() {
        val h = Harness("progress")
        LibrarySource.connect(h.db).use { AssetTombstone.tombstone(it, listOf(12L), 999L) }
        // 13L 是另一条同名歧义行没被动；12L 清了；痕迹口径是「所有 deleted=1 或 status=0」
        assertEquals(0, h.count("SELECT COUNT(*) FROM tb_watch_progress WHERE video_id=12"))
        assertTrue(h.count("SELECT COUNT(*) FROM tb_watch_progress WHERE video_id=13") >= 1)
    }

    @Test
    fun `purge 走完整链备份与工作副本都不留残骸`() {
        val h = Harness("purge")
        val before = h.count("SELECT COUNT(*) FROM tb_video WHERE deleted=0 AND status=1")
        val out = AssetTombstone.purge(h.db, h.backup, TitleYearPair("要清的", "2019"), 999L)
        assertTrue("清退失败：$out", out is TombstoneOutcome.Purged)
        assertEquals(before - 1, h.count("SELECT COUNT(*) FROM tb_video WHERE deleted=0 AND status=1"))
        val backups = h.backup.listFiles()?.toList() ?: emptyList()
        assertEquals(1, backups.size)
        assertFalse("工作副本没清干净", File(h.db.parentFile, "redtv.db.review-work").exists())
        assertFalse(File(h.db.parentFile, "redtv.db.review-work-wal").exists())
        assertFalse("临时件残骸留在 asset 目录", h.db.parentFile.list()!!.any { it.endsWith(".tmp") })
        // 备份必须还能读，且读出来的活条目数是被改之前的数
        assertEquals(before, LibrarySource.verifyAndCount(backups.first()))
    }

    @Test
    fun `purge 遇到歧义拒绝并且不动库`() {
        val h = Harness("refuse")
        val md5 = ReviewIo.sha256Hex(h.db.readBytes())
        val out = AssetTombstone.purge(h.db, h.backup, TitleYearPair("重名的", "2021"), 999L)
        assertTrue("歧义必须拒绝：$out", out is TombstoneOutcome.Refused)
        assertTrue((out as TombstoneOutcome.Refused).reason.contains("歧义"))
        assertEquals("拒绝之后库不该被动", md5, ReviewIo.sha256Hex(h.db.readBytes()))
    }

    @Test
    fun `purge 找不到条目也拒绝`() {
        val h = Harness("miss")
        val out = AssetTombstone.purge(h.db, h.backup, TitleYearPair("查无此片", "2020"), 999L)
        assertTrue(out is TombstoneOutcome.NotLive)
    }
}
```

- [ ] **Step 2: 验证 RED**

Run: `bash ./gradlew --offline :tools:trainer:test`
Expected: FAIL —`unresolved reference: ReviewPreflight` / `LibrarySource` / `AssetTombstone` / `SqliteFixture` / `TombstoneChoice` / `TombstoneOutcome`。

- [ ] **Step 3: 实现**

`ReviewPreflight.kt`：

```kotlin
package com.redtv.tv.trainer

/** 拉库前的预检（spec §6.1）。全部纯文本进出：把 adb 的输出当字符串喂进来，单测就能覆盖。 */
object ReviewPreflight {

    const val PACKAGE = "com.redtv.tv"
    const val DB_PATH = "/data/data/$PACKAGE/databases/redtv.db"
    const val DB_DIR = "/data/data/$PACKAGE/databases"

    fun parseLocalProperties(text: String): Map<String, String> =
        text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("!") }
            .mapNotNull { line ->
                val eq = line.indexOf('=')
                if (eq <= 0) null else line.substring(0, eq).trim() to line.substring(eq + 1).unescapeJavaProps()
            }
            .toMap()

    /** java.util.Properties 的写法：`C\:\\sdk` —— 反斜杠是转义符，值里要还原一次 */
    private fun String.unescapeJavaProps(): String {
        val sb = StringBuilder(length)
        var i = 0
        while (i < length) {
            val c = this[i]
            if (c == '\\' && i + 1 < length) { sb.append(this[i + 1]); i += 2 } else { sb.append(c); i++ }
        }
        return sb.toString()
    }

    fun adbCandidatePath(sdkDir: String?, isWindows: Boolean): String {
        // 没有 sdk.dir 就交给 PATH：Windows 的 CreateProcess 会自动补 .exe
        if (sdkDir.isNullOrBlank()) return "adb"
        val sep = if (isWindows) '\\' else '/'
        val exe = if (isWindows) "adb.exe" else "adb"
        return "$sdkDir${sep}platform-tools$sep$exe"
    }

    /** adb 的连接状态词跑进 serial 列（`offline:1234`）时那不是设备名，`adb -s` 也点不动 */
    private val STATE_WORDS = setOf(
        "offline", "unauthorized", "authorizing", "connecting", "unknown",
        "bootloader", "recovery", "sideload", "rescue", "host"
    )

    fun serials(text: String): List<String> =
        text.lineSequence()
            .map { it.trim() }
            .filter { it.endsWith("\tdevice") }
            .map { it.substringBefore('\t') }
            .filter { it.substringBefore(':').lowercase() !in STATE_WORDS }
            .toList()

    fun hasRoot(text: String?): Boolean = text != null && text.contains("uid=0")

    fun hasPackage(text: String?): Boolean = text != null && text.contains("package:")

    /**
     * 返回拦条清单，空表＝放行。**一次把问题报全**：预检失败往往是"模拟器没开"这种一票多因，
     * 报一条就退会让人来回试。这里也不替用户挑设备——多台没点名就拦，`127.0.0.1:5555` 那台是外来的
     * `com.jiandian` 实例，绝不允许被自动选中。
     */
    fun assess(devicesText: String, suIdText: String?, pmPathText: String?, envSerial: String? = null): List<String> {
        val out = ArrayList<String>()
        val found = serials(devicesText)
        val named = envSerial?.takeIf { it.isNotBlank() }
        val picked: String? = when {
            found.isEmpty() -> { out.add("没有一台处于 device 状态的设备：先起雷电"); null }
            found.size > 1 && named == null -> {
                out.add("挂着 ${found.size} 台设备（${found.joinToString()}），请用 ANDROID_SERIAL 点名其一")
                null
            }
            named != null && named !in found -> {
                out.add("ANDROID_SERIAL=$named 不在设备表里（现有：${found.joinToString()}）")
                null
            }
            else -> named ?: found.first()
        }
        if (picked != null) {
            if (!hasRoot(suIdText)) out.add("$picked 没有 root（su -c id 里看不到 uid=0）：拉不到 /data/data 下的库")
            if (!hasPackage(pmPathText)) out.add("$picked 上没有 $PACKAGE：装好并开过一次再跑 review")
        }
        return out
    }
}
```

`LibrarySource.kt`：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.VideoNormalizer
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

data class PulledFile(val file: File, val bytes: Int, val sha256: String)

data class DeviceLibrary(
    val dir: File,
    val db: File,
    val wal: File?,
    val serial: String,
    val liveCount: Int,
    val rows: List<VideoRow>
)

/**
 * 设备库取回（spec §6.2 / D4）。**每次 review 强制拉一次**：拉不到就抛，
 * 绝不退回上一次拉回的副本或 asset 库——那会让"新采的没进设备"这种事实被静默掩盖。
 *
 * 用 root `adb exec-out su -c "cat …"` 而不是 `adb pull`：pull 走的是 shell 用户，
 * 对 /data/data 没读权限；exec-out 是二进制通道（记忆里的坑：走 shell 文本通道会把二进制转成 CRLF，
 * sqlite3 当场报 malformed）。
 */
object LibrarySource {

    private const val DB_NAME = "redtv.db"

    internal data class Exec(val code: Int, val out: String, val err: String)

    internal fun exec(cmd: List<String>): Exec {
        val pb = ProcessBuilder(cmd)
        pb.redirectErrorStream(false)
        val p = pb.start()
        val out = p.inputStream.readBytes().toString(Charsets.UTF_8)
        val err = p.errorStream.readBytes().toString(Charsets.UTF_8)
        val code = p.waitFor()
        return Exec(code, out, err)
    }

    internal fun execBytes(cmd: List<String>): Pair<Int, ByteArray> {
        val p = ProcessBuilder(cmd).start()
        val bytes = p.inputStream.readBytes()
        p.errorStream.readBytes()
        return p.waitFor() to bytes
    }

    fun forceStop(adb: String, serial: String) {
        val e = exec(listOf(adb, "-s", serial, "shell", "am", "force-stop", ReviewPreflight.PACKAGE))
        require(e.code == 0) { "am force-stop 失败（rc=${e.code}）：${e.err.trim()}" }
    }

    fun pull(adb: String, serial: String, outRoot: File): DeviceLibrary {
        forceStop(adb, serial)
        val dir = File(outRoot, "$serial-${System.currentTimeMillis()}").apply { mkdirs() }
        val db = File(dir, DB_NAME)
        val (code, bytes) = execBytes(
            listOf(adb, "-s", serial, "exec-out", "su", "-c", "cat ${ReviewPreflight.DB_PATH}")
        )
        require(code == 0 && bytes.isNotEmpty()) {
            "拉设备库失败（rc=$code，${bytes.size} 字节）：$serial 上读不到 ${ReviewPreflight.DB_PATH}。" +
                "宁可退出，也不用旧库或 asset 库顶数"
        }
        db.writeBytes(bytes)
        val ls = exec(listOf(adb, "-s", serial, "shell", "ls", ReviewPreflight.DB_DIR))
        val wal: File?
        if (ls.code == 0 && ls.out.lineSequence().any { it.trim() == "$DB_NAME-wal" }) {
            val (wc, wbytes) = execBytes(
                listOf(adb, "-s", serial, "exec-out", "su", "-c", "cat ${ReviewPreflight.DB_DIR}/$DB_NAME-wal")
            )
            require(wc == 0 && wbytes.isNotEmpty()) { "拉 WAL 失败：库有活动事务，缺 WAL 的读出的不是最新数" }
            wal = File(dir, "$DB_NAME-wal").apply { writeBytes(wbytes) }
        } else {
            wal = null
        }
        val live = verifyAndCount(db)
        return DeviceLibrary(dir, db, wal, serial, live, readRows(db))
    }

    /** sqlite-jdbc 的 URL 只认正斜杠；Windows 的反斜杠路径会静默连上一个错库 */
    fun connect(file: File): Connection =
        DriverManager.getConnection("jdbc:sqlite:" + file.path.replace('\\', '/'))

    fun verifyAndCount(file: File): Int = connect(file).use { c ->
        c.createStatement().use { s ->
            s.executeQuery("PRAGMA integrity_check").let { rs ->
                rs.next()
                val verdict = rs.getString(1)
                require(verdict == "ok") { "拉回的库 integrity_check=$verdict：不是可用库" }
            }
        }
        c.createStatement().use { s ->
            s.executeQuery("SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 1").let { rs ->
                rs.next()
                val n = rs.getInt(1)
                require(n > 0) { "拉回的库活条目 0 条：多半是设备刚装完还没铺预置库" }
                n
            }
        }
    }

    fun readRows(file: File): List<VideoRow> = connect(file).use { c ->
        c.createStatement().use { s ->
            s.executeQuery(
                "SELECT v.id, v.title, v.year, v.category, v.type_name, v.description, v.create_time," +
                    " v.deleted, v.status, IFNULL(sn.name, ''), " +
                    "(SELECT COUNT(DISTINCT l.episode_index) FROM tb_play_line l" +
                    "  WHERE l.video_id = v.id AND l.deleted = 0), " +
                    "(SELECT COUNT(DISTINCT l.line_name) FROM tb_play_line l" +
                    "  WHERE l.video_id = v.id AND l.deleted = 0) " +
                    "FROM tb_video v LEFT JOIN tb_source_site sn ON sn.id = v.source_site_id " +
                    "ORDER BY v.id"
            ).let { rs ->
                val out = ArrayList<VideoRow>()
                while (rs.next()) {
                    out.add(
                        VideoRow(
                            id = rs.getLong(1).toString(),
                            title = rs.getString(2) ?: "",
                            year = VideoNormalizer.cleanYear(rs.getString(3) ?: ""),
                            category = rs.getString(4) ?: "",
                            typeName = rs.getString(5) ?: "",
                            description = rs.getString(6) ?: "",
                            createTime = rs.getLong(7),
                            live = rs.getInt(8) == 0 && rs.getInt(9) == 1,
                            sourceName = rs.getString(10) ?: "",
                            episodeCount = rs.getInt(11),
                            lineCount = rs.getInt(12),
                            fromDevice = false
                        )
                    )
                }
                out
            }
        }
    }

    /**
     * 设备优先合并：asset 行统一打 `asset:` 前缀（台账里那两个 id 字段才有唯一含义），
     * 同名同年（按折叠键）以设备行为准——设备才是用户真正在看的那份库。
     */
    fun merge(device: List<VideoRow>, asset: List<VideoRow>): List<VideoRow> {
        val byKey = LinkedHashMap<String, VideoRow>()
        for (r in asset.filter { it.live }) byKey[r.key] = r.copy(id = "asset:${r.id}", fromDevice = false)
        for (r in device.filter { it.live }) byKey[r.key] = r.copy(fromDevice = true)
        return byKey.values.toList()
    }
}
```

`AssetTombstone.kt`：

```kotlin
package com.redtv.tv.trainer

import java.io.File
import java.sql.Connection

sealed class TombstoneChoice {
    data class Single(val id: Long) : TombstoneChoice()
    object None : TombstoneChoice()
    data class Ambiguous(val rows: List<VideoRow>) : TombstoneChoice()
}

sealed class TombstoneOutcome {
    data class Purged(val id: Long, val linesDropped: Int) : TombstoneOutcome()
    object NotLive : TombstoneOutcome()
    data class Refused(val reason: String) : TombstoneOutcome()
}

data class TombstoneApplied(val videosTombstoned: Int, val linesDropped: Int)

/**
 * 直接对 asset 库打墓碑（spec §7.1/§9.2）。口径与 app 侧 `RedLinePurgeMigration` 逐条对齐：
 * 先软删全部线路，再 `deleted=1 且 status=0`（记忆里的 TOMB-STATUS：只写 deleted 会被当成下架），
 * 最后清所有墓碑行的观看痕迹。
 *
 * 落盘只在**计数校验通过之后**发生：`after == before - 1` 不成立就抛，原库一个字节不动。
 */
object AssetTombstone {

    fun choose(liveRows: List<VideoRow>, title: String, year: String?): TombstoneChoice {
        val exact = liveRows.filter { it.title == title && (it.year ?: "") == (year ?: "") }
        if (exact.size == 1) return TombstoneChoice.Single(exact.first().numericId)
        if (exact.size > 1) return TombstoneChoice.Ambiguous(exact)
        val key = mergeKey(title, year)
        val cands = liveRows.filter { it.key == key }
        return when {
            cands.isEmpty() -> TombstoneChoice.None
            cands.size == 1 -> TombstoneChoice.Single(cands.first().numericId)
            else -> TombstoneChoice.Ambiguous(cands)
        }
    }

    /** ids 是 Long（数字主键），拼进 SQL 没有注入面；换成题名就必须用参数化了 */
    fun tombstone(conn: Connection, ids: List<Long>, now: Long): TombstoneApplied {
        require(ids.isNotEmpty()) { "空 id 清单不打墓碑" }
        val oldAuto = conn.autoCommit
        conn.autoCommit = false
        try {
            var lines = 0
            var videos = 0
            conn.createStatement().use { st ->
                for (id in ids) {
                    lines += st.executeUpdate(
                        "UPDATE tb_play_line SET deleted = 1, update_time = $now WHERE video_id = $id AND deleted = 0"
                    )
                    videos += st.executeUpdate(
                        "UPDATE tb_video SET deleted = 1, status = 0, update_time = $now WHERE id = $id"
                    )
                }
                st.executeUpdate(
                    "DELETE FROM tb_watch_progress WHERE video_id IN" +
                        " (SELECT id FROM tb_video WHERE deleted = 1 OR status = 0)"
                )
            }
            conn.commit()
            return TombstoneApplied(videos, lines)
        } catch (e: Exception) {
            conn.rollback()
            throw e
        } finally {
            conn.autoCommit = oldAuto
        }
    }

    fun purge(
        assetDb: File,
        backupRoot: File,
        entry: TitleYearPair,
        now: Long
    ): TombstoneOutcome {
        require(assetDb.isFile) { "找不到 asset 库：$assetDb" }
        backupRoot.mkdirs()
        val stamp = System.currentTimeMillis()
        val backup = File(backupRoot, "asset-backup-$stamp.db")
        assetDb.copyTo(backup, overwrite = true)

        val work = File(assetDb.parentFile, DB_NAME + ".review-work")
        assetDb.copyTo(work, overwrite = true)
        try {
            val before = LibrarySource.verifyAndCount(work)
            val rows = LibrarySource.readRows(work)
            when (val choice = choose(rows.filter { it.live }, entry.title, entry.year)) {
                TombstoneChoice.None -> return TombstoneOutcome.NotLive
                is TombstoneChoice.Ambiguous -> return TombstoneOutcome.Refused(
                    "题名「${entry.title}」在 asset 库里命中 ${choice.rows.size} 行（id=" +
                        choice.rows.joinToString(",") { it.id } + "），歧义不清退"
                )
                is TombstoneChoice.Single -> {
                    val applied = LibrarySource.connect(work).use { tombstone(it, listOf(choice.id), now) }
                    require(applied.videosTombstoned == 1) {
                        "墓碑只该改 1 行，实际 ${applied.videosTombstoned} 行：回滚不写盘"
                    }
                    val after = LibrarySource.verifyAndCount(work)
                    require(after == before - 1) {
                        "活条目从 $before 变成 $after，不是减 1：回滚不写盘"
                    }
                    for (side in listOf("-wal", "-shm")) {
                        val f = File(work.parentFile, work.name + side)
                        if (f.exists()) f.delete()
                    }
                    ReviewIo.atomicReplaceFrom(assetDb, work)
                    require(
                        listOf("-wal", "-shm").none { File(assetDb.parentFile, assetDb.name + it).exists() }
                    ) { "asset 目录里留下了 sidecar：那会被打进 APK" }
                    return TombstoneOutcome.Purged(choice.id, applied.linesDropped)
                }
            }
        } finally {
            // 成功路径上 work 已被改名顶替 asset 库，这里只会删不掉；失败路径必须把它连同自己的 sidecar 一起清走，
            // 绝不让 redtv.db.review-work* 残留在 assets 目录里被打包。
            work.delete()
            listOf("-wal", "-shm").forEach { File(work.parentFile, work.name + it).delete() }
        }
    }

    private const val DB_NAME = "redtv.db"
}
```

> `ReviewIo.atomicReplaceFrom(target, source)` 在 Task 3 里补进 `ReviewIo.kt`：把已 fsync 过的工作文件改名顶上目标，
> 失败回落普通覆盖拷贝，随后 `PRAGMA` 残留（`-wal/-shm`）由调用方负责删。实现：
>
> ```kotlin
> fun atomicReplaceFrom(target: File, source: File) {
>     try {
>         java.nio.file.Files.move(
>             source.toPath(), target.toPath(),
>             StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
>         )
>     } catch (e: AtomicMoveNotSupportedException) {
>         java.nio.file.Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
>     }
> }
> ```

- [ ] **Step 4: 验证 GREEN**

Run: `bash ./gradlew --offline :tools:trainer:test --tests "com.redtv.tv.trainer.ReviewPreflightTest" --tests "com.redtv.tv.trainer.LibrarySourceTest" --tests "com.redtv.tv.trainer.AssetTombstoneTest"`
Expected: PASS，`failures=0 errors=0`（`LibrarySourceTest` 真开 JDBC 连接、真建临时库；没连上 sqlite-jdbc 会整批红，那才是这条测到了东西）。
`pull/forceStop` 的真设备通路**不在本轮单测覆盖内**（不装机不连设备，spec §15）——报告里写清「已实现未实机验证」，不许报成已验。

- [ ] **Step 4.5: 变异取证（2026-10-27 实跑，逐条必须有牙）**

每条=从 `/c/tmp/t3mut/` 取干净副本、`awk` 行号定址改一处、删旧 `build/test-results` 再聚焦跑、
读 XML 的 `tests=/failures=/errors=` 三属性、跑完 `md5sum -c /c/tmp/t3-baseline.md5` 还原核对（四份源码全部 OK）。
**读数口径**同 Task 2：只 grep `failures=` 会把抛异常类失败（记在 `errors=`）误读成无牙，下面所有行都按三属性一起读。

| # | 变异 | 抓到它的用例 | 结果 |
|---|---|---|---|
| P1 | `serials` 去掉 `STATE_WORDS` 过滤（`offline:1234` 当成设备名） | `devices 输出只认 device 状态且吃掉 CRLF` | failures=1 ✓ |
| P2 | `hasRoot` 放宽成 `contains("uid=")` | `root 判据只认 uid=0`、`没开 root 要拦`、`预检把能一并报的问题全报出来` | failures=3 ✓ |
| P3 | `assess` 不拦「多台设备且没点名」 | `多台设备且没点名 serial 要拦` | failures=1 ✓ |
| P4 | `assess` 不拦「点名的 serial 不在表里」 | `点名的 serial 不在表里要拦` | failures=1 ✓ |
| P5 | `hasPackage` 恒真（跳过包名校验） | `设备上没装我们的包要拦`、`只有一台外来实例时靠包名校验拦住`、`预检把能一并报的问题全报出来` | failures=3 ✓ |
| P6 | `unescapeJavaProps` 直接原样返回 | `localProperties 的反斜杠转义要还原` | failures=1 ✓ |
| P7 | `serials` 去掉 `trim()` | — | **failures=0（无牙）**：`lineSequence()` 已按 `\r\n/\n/\r` 切行，`trim()` 对 CRLF 是冗余防御；照实登记，不硬造用例 |
| L1 | `verifyAndCount` 去掉 `integrity_check` 闸 | `可读但页损坏的库也要拒绝` | **首跑 failures=0（无牙）**：垃圾文件在后续 SELECT 也会抛，原有用例分不清「闸拦下」与「查不动」→ 补页手术用例（最后一页填 `0xFF`，活条目仍查得动）后 failures=1 ✓ |
| L2 | 活条目闸从 `n > 0` 放宽到 `n >= 0` | `空库直接报错` | failures=1 ✓ |
| L3 | `live` 判据只看 `deleted = 0`（不看 `status = 1`） | `活条目只算 deleted=0 且 status=1`、`墓碑行也读出来但标成不活` | failures=2 ✓ |
| L4 | 集数子查询去掉 `DISTINCT` | `行里带上集数线路数与源名` | failures=1 ✓ |
| L5 | 线路数子查询去掉 `DISTINCT` | 同一条 | failures=1 ✓ |
| L6 | `merge` 两遍顺序对调（asset 覆盖设备） | `合并时设备行覆盖同名 asset 行` | failures=1 ✓ |
| L7 | asset 行不加 `asset:` 前缀 | `asset 行 id 一律带 asset 前缀` | failures=1 ✓ |
| L8 | `readRows` 的年份不再过 `cleanYear` | `年份非法的行按无年份参与折叠` | failures=1 ✓ |
| T1 | `choose` 同名同年命中多行时挑第一条 | `同名同年两行拒绝而不是挑一条`、`purge 遇到歧义拒绝并且不动库` | failures=2 ✓ |
| T2 | `choose` 去掉折叠键回退 | `归一后同名视为同名` | failures=1 ✓ |
| T3 | 墓碑只写 `deleted = 1` 不写 `status = 0` | `打墓碑同时软删线路并口径一致` | failures=1 ✓ |
| T4 | 线路不软删 | 同一条 | failures=1 ✓ |
| T5 | 不清 `tb_watch_progress` | `清退即清观看痕迹含其它墓碑行` | failures=1 ✓ |
| T6 | 不写备份就改库 | `purge 走完整链备份与工作副本都不留残骸` | failures=1 ✓ |
| T7 | `purge` 只拿第一条活行进 `choose`（`.take(1)`） | `purge 走完整链备份与工作副本都不留残骸`、`purge 遇到歧义拒绝并且不动库` | failures=2 ✓ |
| T8 | `finally` 不清工作副本与 sidecar | `purge 失败也要把工作副本清走` | **首跑 failures=0（无牙）**：成功路径上工作文件已被改名顶替，原有用例只覆盖成功路径 → 补失败路径用例（活条目 0 必抛 → 工作副本与 `-wal/-shm` 都不得残留）后 failures=1 ✓ |

**全模块回归**（先删 `tools/trainer/build/test-results`，`--rerun-tasks`）：15 个 suite、**tests=154 failures=0 errors=0**
= Task 1 的 75 条 + Task 2 的 43 条 + 本批 36 条（`ReviewPreflightTest` 15 / `LibrarySourceTest` 10 / `AssetTombstoneTest` 11）。

### 落地时对计划的修正（Task 3 段代码块已就地改正 4 处：`adbCandidatePath(null)` 返回 `adb`、`serials` 补状态词过滤、夹具给 `tb_play_line` 补 `update_time`、删掉 `SqliteFixture.open()`；其余各条按本表登记）

1. **反引号名带 `.`**：`local.properties 的反斜杠转义要还原` 触发 `Name contains illegal characters: .` → 改名 `localProperties 的反斜杠转义要还原`。
2. **`adbCandidatePath(null, isWindows = true)` 与测试冲突**：计划实现返回 `adb.exe`，计划测试期望 `adb` → 以测试为准改成「没有 sdk.dir 就交给 PATH」（Windows 的 CreateProcess 会自动补 `.exe`）。
3. **`serials` 需要状态词过滤**：`adb devices` 的连接状态词会跑进 serial 列（`offline:1234\tdevice`），计划实现会把它当设备名 → 补 `STATE_WORDS` 前缀过滤（P1 证明有牙）。
4. **夹具缺 `tb_play_line.update_time`**：`tombstone` 的 `UPDATE tb_play_line SET … update_time` 会炸 → 核对 `Entities.kt` 确认真表有该列后补进 `SqliteFixture`。
5. **`SqliteFixture.open()` 无法用于已存在目录**：`require(dir.mkdirs())` 在目录已存在时返回 false 必抛，且无调用方 → 删除该函数，各用例自己 `LibrarySource.connect`。
6. **L1/T8 两条测试原计划无牙**：分别补「可读但页损坏的库也要拒绝」「purge 失败也要把工作副本清走」两条用例（见 Step 4.5）；补后对应变异都变红。
7. **P7 冗余防御**：`serials` 的 `trim()` 对 `lineSequence()` 是冗余的（CRLF 已被切走），去不掉牙，照实登记不硬造用例。
8. **`pull/forceStop` 的真设备通路没有单测**：按 spec §15 本轮不连设备，报告口径固定为「已实现未实机验证」。

- [ ] **Step 5: 请示提交**

报「Task 3 设备侧完成（真设备通路未实机验证），新增 N 条全绿；是否提交」。

---

### Task 4: 裁决窗口（守卫 / 页面 / 会话 / 服务 / 入口）

对应 spec §8（窗口与交互）、§9.1–§9.5（写入顺序与对账面板）、§13.1 第 8 条。
会话层把落盘三件事做成**注入的函数**，这样「非法动作不写盘」「失败时队列不前进」能在 JVM 里用假件真测；
真跑时才接 `ReviewLedger` / `AssetTombstone` / `ReviewPurgeTable`。

**Files:**
- Create: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/RequestGuard.kt`
- Create: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewPage.kt`
- Create: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewSession.kt`
- Create: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewServer.kt`
- Create: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewMain.kt`
- Modify: `tools/trainer/build.gradle.kts`（新增 `review` JavaExec 任务，抄 `train` 那段）
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/RequestGuardTest.kt`
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewPageTest.kt`
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewSessionTest.kt`

**Interfaces:**
- Consumes（Task 1–3 已定义，不得改签名）：
  `Candidate` / `Evidence.gap` / `Verdict` / `TitleYearPair` / `mergeKey` / `VideoRow`、
  `ReviewQueue.build(all, skipped, dropped)`、`ReviewReconcile.compute(...)`、`ReviewIo.formatScore`、
  `ReviewLedger.{parse, upsert, intentOf, negativesOf, LedgerOutcome}`、`ReviewPurgeTable.{derive, drift}`、
  `EvidenceIndex.{load, evidenceOf}`、`ReviewPreflight.{assess, adbCandidatePath, parseLocalProperties}`、
  `LibrarySource.{pull, readRows, merge}`、`AssetTombstone.purge`
- Produces:
  - `class RequestGuard(initialBootstrap: String, port: Int = PORT)`：
    `enum Outcome { SERVE, GRANT_COOKIE, FORBIDDEN }`、`data class Check(outcome, session: String?, reason: String)`、
    `fun check(method, host, origin, cookieHeader, queryToken): Check`、`fun drop(session: String)`、
    `companion { PORT, COOKIE_NAME, hostValue(port), originValue(port), parseCookie(header, name), newToken() }`
  - `object ReviewPage`：`CSP`、`url(token)`、`esc(v)`、`badges(evidence)`、`keyRow(action)`、
    `card(c, sameKey, ruledHint, confirm, error, notice)`、`panel(p)`、`page(body)`
  - `enum class Action(val key: String, val verdict: Verdict?)` + `Action.ofKey(key)`
  - `data class Writers(readLedger, writeLedger, readPurgeTable, writePurgeTable, purgeAsset)`
  - `data class Panel(suspects, unruled, debt, pendingInstall, effective, assetLiveDevicePurged, queueLeft, gateGreen, clear)`
  - `sealed class Outcome { Advanced(nextKey) ; NeedConfirm(text) ; Notice(text) ; Failed(text) }`
  - `class ReviewSession(model, rows, evidence, writers, assetLiveKeys, deviceLiveKeys, deviceKnownKeys, gateGreen, now)`
    成员：`current()` / `queue()` / `panel()` / `actKey(key)` / `confirm()` / `cancel()` / `search(q)` / `pullBack(key)` /
    `startupWarnings()` / `isClear()`
  - `class ReviewServer(session, port = RequestGuard.PORT, bootstrap = RequestGuard.newToken(), onQuit)`：
    `val bootstrap`（公开只读，入口用它拼一次性链接）、`start(): HttpServer` / `stop()`
  - `fun main(args: Array<String>)`（`ReviewMainKt`）

- [ ] **Step 1: 写失败测试**

`RequestGuardTest.kt`（spec §8.1 全部四拒绝路径 + §13.1 第 8 条）：

```kotlin
package com.redtv.tv.trainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestGuardTest {

    private val bootstrap = "b07f1c2a3d4e5f60"
    private fun guard() = RequestGuard(bootstrap)
    private fun cookie(token: String?) = if (token == null) null else "${RequestGuard.COOKIE_NAME}=$token"

    @Test
    fun `bootstrap 首次合法 GET 换会话票据并立即失效`() {
        val g = guard()
        val first = g.check("GET", "127.0.0.1:8777", null, null, bootstrap)
        assertEquals(RequestGuard.Outcome.GRANT_COOKIE, first.outcome)
        val token = first.session
        assertTrue(token != null && token.isNotBlank())
        // 重放同一个 bootstrap token：拒绝，不再发第二张票据
        val replay = g.check("GET", "127.0.0.1:8777", null, null, bootstrap)
        assertEquals(RequestGuard.Outcome.FORBIDDEN, replay.outcome)
        assertNotEquals(token, replay.session)
        // 换来的票据可用
        assertEquals(RequestGuard.Outcome.SERVE, g.check("GET", "127.0.0.1:8777", null, cookie(token), null).outcome)
    }

    @Test
    fun `无 cookie 的普通请求一律 403`() {
        val c = guard().check("GET", "127.0.0.1:8777", null, null, null)
        assertEquals(RequestGuard.Outcome.FORBIDDEN, c.outcome)
        assertTrue(c.reason.isNotBlank())
    }

    @Test
    fun `错 Host 拒绝包括端口不对与外部域名`() {
        val g = guard()
        val token = g.check("GET", "127.0.0.1:8777", null, null, bootstrap).session
        listOf("localhost:8777", "127.0.0.1:8778", "evil.example.com", "127.0.0.1").forEach { bad ->
            assertEquals("$bad 必须被拒", RequestGuard.Outcome.FORBIDDEN, g.check("GET", bad, null, cookie(token), null).outcome)
        }
    }

    @Test
    fun `带 Origin 时必须等于本机窗口地址不带时放行`() {
        val g = guard()
        val token = g.check("GET", "127.0.0.1:8777", null, null, bootstrap).session
        assertEquals(
            RequestGuard.Outcome.FORBIDDEN,
            g.check("POST", "127.0.0.1:8777", "http://evil.example.com", cookie(token), null).outcome
        )
        assertEquals(
            RequestGuard.Outcome.SERVE,
            g.check("POST", "127.0.0.1:8777", "http://127.0.0.1:8777", cookie(token), null).outcome
        )
        // 浏览器不总是发 Origin（同一地址栏导航、部分内嵌 WebView），不能因为它缺失就拒
        assertEquals(RequestGuard.Outcome.SERVE, g.check("POST", "127.0.0.1:8777", null, cookie(token), null).outcome)
    }

    @Test
    fun `伪造与未知票据不能用`() {
        val g = guard()
        val real = g.check("GET", "127.0.0.1:8777", null, null, bootstrap).session
        assertNotEquals(real, g.check("GET", "127.0.0.1:8777", null, cookie("deadbeef"), null).session)
        assertEquals(RequestGuard.Outcome.FORBIDDEN, g.check("GET", "127.0.0.1:8777", null, cookie("deadbeef"), null).outcome)
        assertEquals(RequestGuard.Outcome.SERVE, g.check("GET", "127.0.0.1:8777", null, cookie(real), null).outcome)
    }

    @Test
    fun `票据只在 cookie 的 name 对得上时才算`() {
        val g = guard()
        val token = g.check("GET", "127.0.0.1:8777", null, null, bootstrap).session
        assertNull(RequestGuard.parseCookie("other=$token", RequestGuard.COOKIE_NAME))
        assertEquals(token, RequestGuard.parseCookie("a=1; ${RequestGuard.COOKIE_NAME}=$token; b=2", RequestGuard.COOKIE_NAME))
    }

    @Test
    fun `票据够长且两次不同`() {
        val a = RequestGuard.newToken()
        assertTrue("十六进制票据至少 32 位：短了可被穷举", a.length >= 32)
        assertTrue(a.matches(Regex("^[0-9a-f]+$")))
        assertNotEquals(a, RequestGuard.newToken())
    }

    @Test
    fun `drop 之后票据立刻失效`() {
        val g = guard()
        val token = g.check("GET", "127.0.0.1:8777", null, null, bootstrap).session!!
        g.drop(token)
        assertEquals(RequestGuard.Outcome.FORBIDDEN, g.check("GET", "127.0.0.1:8777", null, cookie(token), null).outcome)
    }

    @Test
    fun `bootstrap 为空串也不能放行`() {
        val g = guard()
        assertEquals(RequestGuard.Outcome.FORBIDDEN, g.check("GET", "127.0.0.1:8777", null, null, "").outcome)
        assertEquals(RequestGuard.Outcome.FORBIDDEN, g.check("GET", "127.0.0.1:8777", null, null, null).outcome)
    }
}
```

`ReviewPageTest.kt`（spec §8.2/§8.3：全文简介、四位小数、徽章、确认文案、转义、无外部资源）：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewPageTest {

    private val model = FilterModel.parse(
        "block_threshold=1.01\npos_count=1\nneg1_count=1\nneg2_count=0\nfeature_count=1\n总裁\t0.9\n"
    )

    private fun row(
        title: String = "总裁的替身新娘",
        year: String? = "2026",
        description: String = "一部讲都市情感的网剧。"
    ) = VideoRow(
        id = "88", title = title, year = year, category = "爱情", typeName = "短剧",
        sourceName = "极速", description = description, episodeCount = 24, lineCount = 2,
        createTime = 1L, live = true, fromDevice = true
    )

    private fun candidate(r: VideoRow = row()) = Candidate(
        row = r,
        score = 0.9312,
        reason = "总裁",
        evidence = Evidence(doubanListed = false, synopsisListed = false, longTitle = true),
        ruled = null
    )

    @Test
    fun `转义覆盖五个会破坏结构的字符`() {
        assertEquals("&amp;&lt;&gt;&quot;&#39;", ReviewPage.esc("&<>\"'"))
        // 数字实体也得转，否则 "4 &lt; 5" 这种原文会在页面上变成裸标签
        assertEquals("&amp;lt;", ReviewPage.esc("&lt;"))
    }

    @Test
    fun `题名里的脚本被转义成文本`() {
        val html = ReviewPage.card(candidate(row(title = "<script>alert(1)</script>")), emptyList(), null, null, null, null)
        assertFalse("库内文本必须转义后输出：$html", html.contains("<script>alert"))
        assertTrue(html.contains("&lt;script&gt;"))
    }

    @Test
    fun `简介全文原样展示不截断`() {
        val long = "第一段。\n" + "字".repeat(900) + "\n最后一段。<b>粗</b>"
        val html = ReviewPage.card(candidate(row(description = long)), emptyList(), null, null, null, null)
        assertTrue("简介必须完整出现", html.contains("字".repeat(900)))
        assertTrue("换行要变成可读的换行", html.contains("<br>"))
        assertTrue("简介里的标签同样要转义", html.contains("&lt;b&gt;"))
    }

    @Test
    fun `模型读数是四位小数并带最高权重片段`() {
        val html = ReviewPage.card(candidate(), emptyList(), null, null, null, null)
        assertTrue(html.contains("0.9312"))
        assertFalse("两位小数会把 0.9912 与 0.9987 印成同一个数", html.contains("score=0.93\"") || html.contains("score=0.93<"))
        assertTrue(html.contains("总裁"))
    }

    @Test
    fun `三枚证据徽章各自说清命中与否`() {
        val hit = ReviewPage.badges(Evidence(true, true, false))
        assertTrue(hit.contains("片单命中") && hit.contains("简介命中") && hit.contains("题名不长"))
        val gap = ReviewPage.badges(Evidence(false, false, true))
        assertTrue(gap.contains("片单未命中") && gap.contains("简介缺失") && gap.contains("长标题"))
    }

    @Test
    fun `同名不同年提示逐行列出`() {
        val html = ReviewPage.card(
            candidate(), listOf("2012 · 活 · 预置库", "2024 · 墓碑 · 设备库"), null, null, null, null
        )
        assertTrue(html.contains("同名不同年"))
        assertTrue(html.contains("2012 · 活 · 预置库") && html.contains("2024 · 墓碑 · 设备库"))
    }

    @Test
    fun `确认态写明双路清退后果与两个出口键`() {
        val confirm = ReviewPage.card(candidate(), emptyList(), null, "《总裁的替身新娘》2026 将从预置片库与设备下次开机时清退，按 Enter 确认，Esc 取消", null, null)
        assertTrue(confirm.contains("预置片库"))
        assertTrue(confirm.contains("设备下次开机"))
        assertTrue(confirm.contains("Enter") && confirm.contains("Esc"))
    }

    @Test
    fun `已有裁决的提示写明原判与本次会改写`() {
        val html = ReviewPage.card(candidate(), emptyList(), "已有裁决：notred（2026-10-12）；本次将改写", null, null, null)
        assertTrue(html.contains("已有裁决：notred（2026-10-12）"))
        assertTrue(html.contains("本次将改写"))
    }

    @Test
    fun `五个按键与 Esc 各有可点标签且动作码对得上`() {
        val keys = Action.values().toList()
        assertEquals(listOf("1", "2", "3", "4", "5", "Esc"), keys.map { it.key })
        assertEquals(
            listOf(Verdict.KEEP, Verdict.NOTRED, Verdict.RED_REJECT, Verdict.FORM_REJECT, Verdict.WRONG_WORK, null),
            keys.map { it.verdict }
        )
        val html = ReviewPage.page("<p>x</p>")
        keys.forEach { assertTrue("页面缺 ${it.key} 号键位", html.contains(it.key)) }
    }

    @Test
    fun `红条只在有错因时出现且原文照抄`() {
        val withError = ReviewPage.card(candidate(), emptyList(), null, null, "asset 库里命中 2 行，歧义不清退", null)
        assertTrue(withError.contains("asset 库里命中 2 行，歧义不清退"))
        assertTrue(withError.contains("class=\"err\""))
        assertFalse(ReviewPage.card(candidate(), emptyList(), null, null, null, null).contains("class=\"err\""))
    }

    @Test
    fun `面板四态各自有数且清零判据写在同一处`() {
        val p = Panel(
            suspects = 0, unruled = 0, debt = 0, pendingInstall = 3, effective = 21,
            assetLiveDevicePurged = 1, gateGreen = true, queueLeft = 0, clear = true
        )
        val html = ReviewPage.panel(p)
        assertTrue(html.contains("待装机生效 3"))
        assertTrue(html.contains("资产活/设备已清 1"))
        assertTrue(html.contains("已生效 21"))
        assertTrue(html.contains("可以收工"))
        assertFalse(
            "待装机不为 0 也不能被写成欠账",
            html.contains("清退欠账 3")
        )
    }

    @Test
    fun `页面无外部资源并带 CSP 常量`() {
        val html = ReviewPage.page("<p>卡片</p>")
        assertFalse("不许引外部脚本", Regex("src\\s*=\\s*\"https?://").containsMatchIn(html))
        assertFalse("不许引外部样式", Regex("href\\s*=\\s*\"https?://").containsMatchIn(html))
        assertEquals(
            "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'",
            ReviewPage.CSP
        )
        assertTrue(ReviewPage.url("tok").startsWith("http://127.0.0.1:8777/?t="))
    }

    @Test
    fun `打分用的模型读数与页面一致`() {
        // 这一条钉住"页面显示的分确实是模型算出来的分"：卡片分数必须由 session 传进来的 score 渲染
        assertEquals(0.5, model.score("无关题名"), 1e-9)
        assertTrue(model.score("总裁的替身新娘") >= 0.5)
    }
}
```

`ReviewSessionTest.kt`（spec §8.3/§8.4/§9.2/§9.3/§9.5；三处写盘全是假件，非法动作必须一个字节都不写）：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewSessionTest {

    private val model = FilterModel.parse(
        "block_threshold=1.01\npos_count=1\nneg1_count=1\nneg2_count=0\nfeature_count=2\n总裁\t0.9\n将军\t0.8\n"
    )

    private class Harness(
        rowsIn: List<VideoRow>,
        ledgerText: String = "",
        tableText: String? = ReviewPurgeTable.derive(emptyList()),
        assetLiveIn: Set<String> = emptySet(),
        deviceLiveIn: Set<String> = emptySet(),
        purgeError: String? = null,
        gateGreen: Boolean = true
    ) {
        var ledger = ledgerText
        var table = tableText
        var ledgerWrites = 0
        var tableWrites = 0
        val purged = ArrayList<String>()
        var assetLiveKeys = assetLiveIn

        private val failPurge = purgeError

        val session = ReviewSession(
            model = model,
            rows = rowsIn,
            evidence = EvidenceIndex(mapOf("真红军长" to setOf("2012")), setOf("真红军长")),
            writers = Writers(
                readLedger = { ledger },
                writeLedger = { ledger = it; ledgerWrites++ },
                readPurgeTable = { table },
                writePurgeTable = { table = it; tableWrites++ },
                purgeAsset = { entry ->
                    if (failPurge != null) failPurge
                    else {
                        purged += mergeKey(entry.title, entry.year)
                        assetLiveKeys = assetLiveKeys - mergeKey(entry.title, entry.year)
                        null
                    }
                }
            ),
            assetLiveKeys = { assetLiveKeys },
            deviceLiveKeys = deviceLiveIn,
            deviceKnownKeys = deviceLiveIn,
            gateGreen = gateGreen,
            now = { "2026-10-26T10:00" }
        )
    }

    private fun video(
        id: String,
        title: String,
        year: String? = "2026",
        description: String = "都市情感网剧，全 24 集。",
        category: String = "爱情",
        live: Boolean = true
    ) = VideoRow(
        id = id, title = title, year = year, category = category, typeName = "",
        sourceName = "极速", description = description, episodeCount = 24, lineCount = 2,
        createTime = id.toLong(), live = live, fromDevice = true
    )

    private val suspect = video("1", "总裁的替身新娘")
    private val gapOnly = video("2", "血色长桥")
    private val clean = video("3", "真红军长", year = "2012", description = "1935 年红军长征途中，指导员带着伤病员翻雪山。")
    private val three = listOf(suspect, gapOnly, clean)

    @Test
    fun `开局队列按分数排且已裁决的不进来`() {
        val h = Harness(three)
        assertEquals(listOf("1", "2"), h.session.queue().map { it.row.id })
        assertEquals("1", h.session.current()?.row?.id)
        // clean 既有片单命中、又有简介、分数还低，压根不该出现
        assertFalse(h.session.queue().any { it.row.id == "3" })
    }

    @Test
    fun `留只写台账不清退不写派生表`() {
        val h = Harness(three)
        val out = h.session.actKey("1")
        assertTrue(out is Outcome.Advanced)
        assertTrue(h.ledger.contains("\tkeep\t"))
        assertTrue("留的那条不该进派生表", !h.table!!.contains("总裁的替身新娘"))
        assertEquals("keep 不该碰 asset 库", emptyList(), h.purged)
        assertEquals("派生表要整表重写一次", 1, h.tableWrites)
    }

    @Test
    fun `不留必须先二次确认且确认前一字不写`() {
        val h = Harness(three, assetLiveIn = setOf(mergeKey("总裁的替身新娘", "2026")))
        val first = h.session.actKey("2")
        assertTrue("不留要先进确认态：$first", first is Outcome.NeedConfirm)
        assertTrue((first as Outcome.NeedConfirm).text.contains("按 Enter 确认"))
        assertEquals("确认前不许写台账", 0, h.ledgerWrites)
        assertEquals("确认前不许清退", emptyList(), h.purged)
        assertEquals(suspect.key, h.session.current()?.row?.key)
    }

    @Test
    fun `确认之后三步按台账墓碑派生表的顺序落地`() {
        val h = Harness(three, assetLiveIn = setOf(mergeKey("总裁的替身新娘", "2026")))
        h.session.actKey("2")
        assertTrue(h.session.confirm() is Outcome.Advanced)
        assertTrue(h.ledger.contains("\tnotred\t"))
        assertEquals(listOf(mergeKey("总裁的替身新娘", "2026")), h.purged)
        assertTrue(h.table!!.contains("总裁的替身新娘\t2026"))
        assertEquals("2", h.session.current()?.row?.id)
    }

    @Test
    fun `取消确认不写任何东西`() {
        val h = Harness(three)
        h.session.actKey("3")
        assertTrue(h.session.cancel() is Outcome.Notice)
        assertEquals(0, h.ledgerWrites)
        assertEquals(emptyList(), h.purged)
        assertEquals("取消后卡片还停在同一条", suspect.key, h.session.current()?.row?.key)
    }

    @Test
    fun `asset 清退失败时卡片停住并给出错因`() {
        val h = Harness(three, purgeError = "asset 库里命中 2 行，歧义不清退")
        h.session.actKey("2")
        val failed = h.session.confirm()
        assertTrue("清退失败必须变红：$failed", failed is Outcome.Failed)
        assertTrue((failed as Outcome.Failed).text.contains("歧义不清退"))
        assertEquals("失败不许推队列", suspect.key, h.session.current()?.row?.key)
        // 台账写了（顺序在前、重试幂等），派生表没写（不掩盖没做完的欠账）
        assertTrue(h.ledger.contains("\tnotred\t"))
        assertEquals(0, h.tableWrites)
        assertTrue("红条要报欠账", h.session.panel().debt >= 1)
    }

    @Test
    fun `跳过只挪队尾且同一轮最多再出现一次`() {
        val h = Harness(three)
        assertTrue(h.session.actKey("Esc") is Outcome.Advanced)
        assertEquals("2", h.session.current()?.row?.id)
        h.session.actKey("Esc")
        assertEquals("跳过两次后回到队首那条", "1", h.session.current()?.row?.id)
        assertTrue(h.session.actKey("Esc") is Outcome.Advanced)
        assertEquals(1, h.session.panel().unruled)
    }

    @Test
    fun `非法按键不写盘`() {
        val h = Harness(three)
        listOf("9", "", "q", "1 ", "Enter").forEach { bad ->
            val out = h.session.actKey(bad)
            assertTrue("$bad 必须被拒：$out", out is Outcome.Failed)
            assertTrue((out as Outcome.Failed).text.contains("不认识"))
        }
        assertEquals(0, h.ledgerWrites)
        assertEquals(0, h.tableWrites)
    }

    @Test
    fun `台账同键两行时拒绝裁决并列出行号`() {
        val dupe = listOf(
            "A\t11\t总裁的替身新娘\t2026\t未比\tnotred\t原判\t2026-10-12T09:00",
            "A\t12\t总裁的替身新娘\t2026\t未比\tkeep\t原判\t2026-10-13T09:00"
        ).joinToString("\n", postfix = "\n")
        val h = Harness(three, ledgerText = dupe)
        // 已经裁过的键不再进队列，所以要用搜索拉回来重裁
        val pulled = h.session.search("总裁")
        assertEquals(1, pulled.size)
        assertTrue(h.session.pullBack(pulled.first().key) is Outcome.Advanced)
        val out = h.session.actKey("1")
        assertTrue("重复行必须拒绝：$out", out is Outcome.Failed)
        assertTrue((out as Outcome.Failed).text.contains("第 1 行"))
        assertTrue(out.text.contains("第 2 行"))
        assertEquals(0, h.ledgerWrites)
    }

    @Test
    fun `改判从搜索拉回卡片显示原判并就地改写`() {
        val ruledText = "E\t1\t总裁的替身新娘\t2026\t未比\tnotred\tscore=0.9312\t2026-10-12T09:00\n"
        val h = Harness(three, ledgerText = ruledText, tableText = ReviewPurgeTable.derive(listOf(TitleYearPair("总裁的替身新娘", "2026"))))
        assertNull(h.session.current()?.takeIf { it.row.id == "1" })
        val hit = h.session.search("总裁").single()
        assertEquals("notred", hit.verdict?.wire)
        assertTrue(h.session.pullBack(hit.key) is Outcome.Advanced)
        assertEquals(suspect.key, h.session.current()?.row?.key)
        assertTrue(h.session.ruledHintOf(suspect.key)!!.contains("已有裁决：notred（2026-10-12）"))
        assertTrue(h.session.actKey("1") is Outcome.Advanced)
        assertFalse("改判是就地改写，不许叠第二行", h.ledger.contains("\nE\t1\t总裁的替身新娘"))
        assertTrue(h.ledger.contains("原判 notred 2026-10-12T09:00 →"))
        assertTrue(h.ledger.contains("\tkeep\t"))
        assertEquals(1, h.ledgerWrites)
    }

    @Test
    fun `改判成留不回滚已清退的条目并在卡片上警示`() {
        val ruledText = "E\t1\t总裁的替身新娘\t2026\t未比\tform-reject\tscore=0.9312\t2026-10-12T09:00\n"
        val h = Harness(three, ledgerText = ruledText, tableText = ReviewPurgeTable.derive(listOf(TitleYearPair("总裁的替身新娘", "2026"))))
        h.session.pullBack(suspect.key)
        val out = h.session.actKey("1")
        assertTrue(out is Outcome.Advanced)
        assertTrue("keep 不回滚清退：${h.session.ruledHintOf(suspect.key)}", h.session.ruledHintOf(suspect.key)!!.contains("不会自动复活"))
        assertEquals("改判成留不许去动 asset 库", emptyList(), h.purged)
    }

    @Test
    fun `派生表整表派生会带走历史负裁决`() {
        val old = "C\t7\t乱世三美人\t1988\t未比\tred-reject\t历史裁决\t2026-10-08T09:00\n"
        val h = Harness(three, ledgerText = old)
        h.session.actKey("2")
        h.session.confirm()
        assertTrue("派生表是整表投影，历史不留也得在里面", h.table!!.contains("乱世三美人\t1988"))
        assertTrue(h.table!!.contains("总裁的替身新娘\t2026"))
    }

    @Test
    fun `盘上派生表被手改时开局给出漂移警告`() {
        val derived = ReviewPurgeTable.derive(listOf(TitleYearPair("总裁的替身新娘", "2026")))
        val tampered = derived.replace("总裁的替身新娘", "总裁的替身新娘X")
        val h = Harness(
            three,
            ledgerText = "E\t1\t总裁的替身新娘\t2026\t未比\tnotred\tscore=0.9312\t2026-10-12T09:00\n",
            tableText = tampered,
            assetLiveIn = emptySet(),
            deviceLiveIn = setOf(mergeKey("总裁的替身新娘", "2026"))
        )
        val warnings = h.session.startupWarnings()
        assertTrue("要报出行号：$warnings", warnings.any { it.contains("第 2 行") })
        assertEquals(ReviewPurgeTable.derive(ReviewLedger.negativesOf(ReviewLedger.parse(h.ledger))), h.session.rebuildTableText())
    }

    @Test
    fun `四态对账分开数欠账与待装机`() {
        val key = mergeKey("总裁的替身新娘", "2026")
        val h = Harness(
            three,
            ledgerText = "E\t1\t总裁的替身新娘\t2026\t未比\tnotred\tnote\t2026-10-25T09:00\n",
            tableText = ReviewPurgeTable.derive(listOf(TitleYearPair("总裁的替身新娘", "2026"))),
            assetLiveIn = setOf(key),
            deviceLiveIn = setOf(key)
        )
        val p = h.session.panel()
        assertEquals(1, p.debt)
        assertEquals(0, p.pendingInstall)
        assertFalse(p.clear)
        // asset 已清、设备还活 = 待装机，不是欠账
        val h2 = Harness(
            three,
            ledgerText = h.ledger,
            tableText = h.table,
            assetLiveIn = emptySet(),
            deviceLiveIn = setOf(key)
        )
        assertEquals(0, h2.session.panel().debt)
        assertEquals(1, h2.session.panel().pendingInstall)
    }

    @Test
    fun `清零要四件同时为真`() {
        val key = mergeKey("总裁的替身新娘", "2026")
        val ruled = "E\t1\t总裁的替身新娘\t2026\t未比\tnotred\tnote\t2026-10-25T09:00\n" +
            "E\t2\t血色长桥\t2026\t未比\tnotred\tnote\t2026-10-25T09:01\n"
        val table = ReviewPurgeTable.derive(
            listOf(TitleYearPair("血色长桥", "2026"), TitleYearPair("总裁的替身新娘", "2026"))
        )
        val h = Harness(three, ledgerText = ruled, tableText = table, assetLiveIn = emptySet(), deviceLiveIn = setOf(key), gateGreen = false)
        val p = h.session.panel()
        assertEquals(0, p.suspects)
        assertEquals(0, p.unruled)
        assertEquals(0, p.debt)
        assertFalse("回测没绿就不能报清零", p.clear)
        val green = Harness(three, ledgerText = ruled, tableText = table, assetLiveIn = emptySet(), deviceLiveIn = setOf(key), gateGreen = true)
        assertTrue(green.session.panel().clear)
        assertEquals("待装机常驻显示", 2, green.session.panel().pendingInstall)
    }

    @Test
    fun `卡片文案自证分数理由证据与来源`() {
        val h = Harness(three)
        val note = h.session.noteOf(h.session.current()!!)
        assertTrue(note.contains("score=0.9312"), note)
        assertTrue(note.contains("reason=总裁"), note)
        assertTrue(note.contains("片单未命中/简介缺失"), note)
        assertTrue(note.contains("设备库"), note)
        assertTrue(note.contains("来源=极速"), note)
        assertTrue(note.contains("分类=爱情"), note)
    }

    @Test
    fun `仅 asset 存在的条目 id 带 asset 前缀`() {
        val assetOnly = video("asset:900", "总裁只在预置库", category = "爱情")
        val h = Harness(listOf(assetOnly))
        val c = h.session.current()!!
        assertEquals("asset:900", c.row.id)
        h.session.actKey("1")
        assertTrue(h.ledger.contains("E\t900\t总裁只在预置库"))
    }

    @Test
    fun `搜索只做题名包含匹配且最多二十条`() {
        val many = (1..30).map { video("${it + 100}", "总裁第${it}季") }
        val h = Harness(many + three)
        assertEquals(20, h.session.search("总裁第").size)
        assertTrue(h.session.search("  ").isEmpty())
        assertTrue(h.session.search("查无此片").isEmpty())
        assertEquals(3, h.session.search("长桥").size - 2)
    }

    @Test
    fun `队列清空后 actKey 报队列空而不是崩`() {
        val h = Harness(listOf(suspect))
        assertTrue(h.session.actKey("1") is Outcome.Advanced)
        assertNull(h.session.current())
        val out = h.session.actKey("1")
        assertTrue("空队列不许当成就裁完了：$out", out is Outcome.Failed)
        assertTrue((out as Outcome.Failed).text.contains("队列已空"))
    }

    @Test
    fun `墓碑行不进队列但仍参与对账`() {
        val dead = video("9", "总裁的替身新娘", live = false)
        val h = Harness(listOf(dead, gapOnly))
        assertTrue("墓碑不进队列", h.session.queue().none { it.row.id == "9" })
        assertNotNull(h.session.search("总裁").singleOrNull())
    }
}
```

> `Harness` 里 `EvidenceIndex(mapOf("真红军长" to setOf("2012")), setOf("真红军长"))` 用的是 `internal` 构造器；
> 单测与 main 同模块，可直接调。片单/简介命中都走 Task 2 定好的键（`normalize` 对纯汉字题名等于原串）。
> `FilterModel.parse(...)` 的权重行口径照 `TrainerSharedTest` 现有写法：元数据五键 + `片段\t权重`。

- [ ] **Step 2: 验证 RED**

Run: `bash ./gradlew --offline :tools:trainer:test --tests "com.redtv.tv.trainer.RequestGuardTest" --tests "com.redtv.tv.trainer.ReviewPageTest" --tests "com.redtv.tv.trainer.ReviewSessionTest"`
Expected: **编译失败**，`unresolved reference: RequestGuard` / `ReviewPage` / `ReviewSession` / `Action` / `Writers` / `Panel` / `Outcome`。
若某条已经能编过，说明它测的是 Task 1–2 已有的东西，不属本 Task。

- [ ] **Step 3: 实现（GREEN）**

`RequestGuard.kt`：

```kotlin
package com.redtv.tv.trainer

import java.security.SecureRandom

/**
 * 本机窗口的访问判定（spec §8.1）。
 *
 * 抽成独立类只为一件事：四条拒绝路径能在 JVM 里逐条测。`HttpServer` 那层只做"取头、调这里、按结论发状态码"，
 * 一旦判定逻辑长在 handler 里，"去掉 token 校验"这种变异就没人能测到。
 *
 * 只绑 127.0.0.1 不等于安全：本机任意进程、浏览器里的任意页面（DNS rebinding / 用户点了外部链接里的
 * `http://127.0.0.1:8777/act`）都可能打过来，所以 Host、Origin、会话 cookie 三样都得校验。
 * Origin 只在浏览器真发的时候校验——同一地址栏导航不发 Origin，硬要求它会把正常用法挡掉。
 */
class RequestGuard(initialBootstrap: String, private val port: Int = PORT) {

    enum class Outcome { SERVE, GRANT_COOKIE, FORBIDDEN }

    data class Check(val outcome: Outcome, val session: String? = null, val reason: String = "")

    private var bootstrap: String? = initialBootstrap.ifBlank { null }
    private val sessions = HashSet<String>()

    fun check(
        method: String,
        host: String?,
        origin: String?,
        cookieHeader: String?,
        queryToken: String?
    ): Check {
        if (host?.trim() != hostValue(port)) {
            return Check(Outcome.FORBIDDEN, reason = "Host 必须是 ${hostValue(port)}，收到 [$host]")
        }
        if (origin != null && origin.trim() != originValue(port)) {
            return Check(Outcome.FORBIDDEN, reason = "Origin 不是本机窗口，收到 [$origin]")
        }
        val session = parseCookie(cookieHeader)
        if (session != null && session in sessions) return Check(Outcome.SERVE, session = session)
        val boot = bootstrap
        if (method.equals("GET", ignoreCase = true) && boot != null && queryToken == boot) {
            bootstrap = null
            val fresh = newToken()
            sessions += fresh
            return Check(Outcome.GRANT_COOKIE, session = fresh)
        }
        return Check(
            Outcome.FORBIDDEN,
            reason = if (session != null) "会话票据不在册（服务重启过要重新点终端里那条链接）"
            else "缺会话 cookie：请用终端里打印的那条带 ?t= 的地址打开"
        )
    }

    fun drop(session: String) {
        sessions.remove(session)
    }

    companion object {

        const val PORT = 8777
        const val COOKIE_NAME = "redtv_review"

        /** 端口是常量还要跟着构造参数走：换端口时 Host 判定不能还钉着 8777 */
        fun hostValue(port: Int = PORT) = "127.0.0.1:$port"

        fun originValue(port: Int = PORT) = "http://127.0.0.1:$port"

        fun parseCookie(header: String?, name: String = COOKIE_NAME): String? =
            header?.split(';')?.asSequence()
                ?.map { it.trim() }
                ?.firstOrNull { it.startsWith("$name=") }
                ?.substringAfter('=')
                ?.takeIf { it.isNotBlank() }

        /** 32 位十六进制 = 128 bit：够用且不依赖任何新依赖 */
        fun newToken(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { String.format(java.util.Locale.US, "%02x", it) }
        }
    }
}
```

`ReviewPage.kt`：

```kotlin
package com.redtv.tv.trainer

/**
 * 单页渲染。全部内联、全部服务端转义：库里的题名/简介是**外部源站写的**，
 * 一条 `<script>` 混进简介就能拿本机窗口的写权限，那不是"显示不好看"而是"能改片库"。
 *
 * Kotlin 原始字符串里不许出现反引号，所以下面 JS 一律用单引号与字符串拼接写。
 */
object ReviewPage {

    const val CSP = "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'"

    fun url(token: String) = "http://${RequestGuard.hostValue()}/?t=$token"

    fun esc(v: String): String = buildString(v.length) {
        for (c in v) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }

    /** 简介/说明里的换行在转义之后再变成 br，免得把用户文本里的 \n 当结构 */
    private fun text(v: String): String = esc(v).replace("\r\n", "\n").replace("\n", "<br>")

    fun badges(e: Evidence): String = listOf(
        if (e.doubanListed) "片单命中" else "片单未命中",
        if (e.synopsisListed) "简介命中" else "简介缺失",
        if (e.longTitle) "长标题" else "题名不长"
    ).joinToString(" · ")

    private val actionRow = Action.values().joinToString("") { a ->
        "<kbd>${a.key}</kbd><span>${a.label()}</span>"
    }

    fun card(
        c: Candidate,
        sameKey: List<String>,
        ruledHint: String?,
        confirm: String?,
        error: String?,
        notice: String?
    ): String = buildString {
        append("<div class=\"card\">")
        if (error != null) append("<div class=\"err\">").append(esc(error)).append("</div>")
        if (notice != null) append("<div class=\"notice\">").append(esc(notice)).append("</div>")
        append("<h2>").append(esc(c.row.title)).append("</h2>")
        append("<p class=\"meta\">年份 ").append(esc(c.row.year ?: "缺失"))
        append(" · 来源 ").append(esc(c.row.sourceName.ifBlank { "未知" }))
        append(" · 分类 ").append(esc(c.row.category.ifBlank { "无" }))
        append(" · 集数 ").append(c.row.episodeCount)
        append(" · 线路 ").append(c.row.lineCount)
        append(" · ").append(if (c.row.fromDevice) "设备库" else "预置库")
        append(" · id ").append(esc(c.row.id)).append("</p>")
        append("<p class=\"score\">模型读数 score=").append(ReviewIo.formatScore(c.score))
        append(" reason=").append(esc(c.reason.ifBlank { "无片段命中" })).append("</p>")
        append("<p class=\"badges\">").append(badges(c.evidence)).append("</p>")
        if (sameKey.isNotEmpty()) {
            append("<p class=\"samekey\">同名不同年：")
            append(sameKey.joinToString(" / ") { esc(it) })
            append("</p>")
        }
        if (ruledHint != null) append("<p class=\"ruled\">").append(esc(ruledHint)).append("</p>")
        append("<div class=\"syn\">").append(text(c.row.description.ifBlank { "（源站无简介）" })).append("</div>")
        if (confirm != null) append("<div class=\"confirm\">").append(esc(confirm)).append("</div>")
        append("<div class=\"keys\">").append(actionRow).append("</div>")
        append("</div>")
    }

    fun panel(p: Panel): String = buildString {
        append("<div class=\"panel\">")
        append("<span>存疑 ").append(p.suspects).append("</span>")
        append("<span>未裁 ").append(p.unruled).append("</span>")
        append("<span>清退欠账 ").append(p.debt).append("</span>")
        append("<span>待装机生效 ").append(p.pendingInstall).append("</span>")
        append("<span>已生效 ").append(p.effective).append("</span>")
        append("<span>资产活/设备已清 ").append(p.assetLiveDevicePurged).append("</span>")
        append("<span>最近一次回测 ").append(if (p.gateGreen) "绿" else "红").append("</span>")
        append("<span class=\"").append(if (p.clear) "ok" else "no").append("\">")
        append(if (p.clear) "可以收工" else "还没清零").append("</span>")
        append("</div>")
    }

    fun page(body: String): String = """
<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><title>MOD-1 人工裁决</title>
<meta http-equiv="Content-Security-Policy" content="$CSP">
<style>
body{font-family:sans-serif;margin:16px;background:#fafafa;color:#111}
.card{background:#fff;border:1px solid #ddd;border-radius:8px;padding:16px;max-width:900px}
.panel{display:flex;flex-wrap:wrap;gap:12px;margin-bottom:12px;font-size:14px}
.panel span{background:#eee;padding:4px 8px;border-radius:4px}
.ok{background:#c8e6c9 !important}.no{background:#ffcdd2 !important}
.err{background:#b71c1c;color:#fff;padding:8px;border-radius:4px}
.notice{background:#fff3cd;padding:8px;border-radius:4px}
.confirm{background:#ffe0b2;padding:10px;border-radius:4px;font-weight:bold}
.syn{border-top:1px solid #eee;padding-top:8px;line-height:1.6;max-height:40vh;overflow:auto}
.keys{margin-top:12px}.keys kbd{background:#333;color:#fff;padding:2px 6px;border-radius:3px}
.keys span{margin:0 12px 0 4px}
.search{margin-bottom:12px}
h2{margin:0 0 6px}
</style></head>
<body>$body
<div class="search"><input id="q" placeholder="题名包含匹配，回车搜索已裁决条目">
<div id="hits"></div></div>
<script>
function post(path, body){
  return fetch(path, {method:'POST', headers:{'Content-Type':'application/x-www-form-urlencoded'},
    body:body, credentials:'same-origin'}).then(function(r){return r.text()}).then(function(t){document.body.innerHTML=t;});
}
document.addEventListener('keydown', function(e){
  var k = e.key === 'Escape' ? 'Esc' : (e.key === 'Enter' ? 'Enter' : e.key);
  if (document.activeElement && document.activeElement.id === 'q') { return; }
  if (['1','2','3','4','5','Esc','Enter'].indexOf(k) >= 0) { e.preventDefault(); post('/act', 'key=' + encodeURIComponent(k)); }
});
function go(){
  var q = document.getElementById('q').value;
  fetch('/search?q=' + encodeURIComponent(q), {credentials:'same-origin'})
    .then(function(r){return r.text()})
    .then(function(t){document.getElementById('hits').innerHTML=t;});
}
document.addEventListener('DOMContentLoaded', function(){
  var i = document.getElementById('q');
  i.addEventListener('keydown', function(e){ if (e.key === 'Enter') { e.preventDefault(); e.stopPropagation(); go(); } });
});
function pull(key){ post('/pull', 'key=' + encodeURIComponent(key)); }
</script>
</body></html>
""".trimIndent()
}
```

> JS 里那条 `document.activeElement.id === 'q'` 的守卫是给搜索框让路的：不判断就会发生"在框里打字
> 打到 `1` 直接把卡片裁了"。`stopPropagation` 保证回车只走搜索，不被全局键位抢去当确认。

- [ ] **Step 3b: 实现会话与服务**

`ReviewSession.kt`：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel

/** 六个键位（spec §8.3）：verdict=null 的那条是跳过，不写台账 */
enum class Action(val key: String, val verdict: Verdict?) {
    KEEP("1", Verdict.KEEP),
    NOTRED("2", Verdict.NOTRED),
    RED_REJECT("3", Verdict.RED_REJECT),
    FORM_REJECT("4", Verdict.FORM_REJECT),
    WRONG_WORK("5", Verdict.WRONG_WORK),
    SKIP("Esc", null);

    fun label(): String = when (this) {
        KEEP -> "留"
        NOTRED -> "不是红色"
        RED_REJECT -> "是红但不要"
        FORM_REJECT -> "形态不符"
        WRONG_WORK -> "挂错简介"
        SKIP -> "跳过"
    }

    /** 跳过要写进队列尾；其余五种都算"已裁" */
    val countsAsRuled: Boolean get() = this != SKIP

    companion object {
        fun ofKey(key: String): Action? = values().firstOrNull { it.key == key }
    }
}

/** 落盘三件事的注入点：单测给假件，`ReviewMain` 给真件（spec §9.3 的写入顺序由会话保证） */
data class Writers(
    val readLedger: () -> String,
    val writeLedger: (String) -> Unit,
    val readPurgeTable: () -> String?,
    val writePurgeTable: (String) -> Unit,
    val purgeAsset: (TitleYearPair) -> String?
)

data class Panel(
    val suspects: Int,
    val unruled: Int,
    val debt: Int,
    val pendingInstall: Int,
    val effective: Int,
    val assetLiveDevicePurged: Int,
    val gateGreen: Boolean,
    val queueLeft: Int,
    val clear: Boolean
)

data class SearchHit(val key: String, val title: String, val year: String?, val verdict: Verdict?)

sealed class Outcome {
    data class Advanced(val nextKey: String?) : Outcome()
    data class NeedConfirm(val text: String) : Outcome()
    data class Notice(val text: String) : Outcome()
    data class Failed(val text: String) : Outcome()
}

/**
 * 一轮裁决的状态机（spec §8/§9）。
 *
 * 队列每问一次现算：台账是唯一事实源，缓存队列就会在改判/并行写盘时读到过期结论，
 * 而这份数据是要拿去清退片库的。整库一千行、每条一次 sigmoid，人眼等不出来。
 *
 * `dropped`（跳过两次）与 `skipped`（跳过一次）分开，就是为了 §9.5 的「未裁」数得对。
 */
class ReviewSession(
    private val model: FilterModel,
    private val rows: List<VideoRow>,
    private val evidence: EvidenceIndex,
    private val writers: Writers,
    private val assetLiveKeys: () -> Set<String>,
    private val deviceLiveKeys: Set<String>,
    private val deviceKnownKeys: Set<String>,
    private val gateGreen: Boolean,
    private val now: () -> String
) {

    private val skipped = HashSet<String>()
    private val dropped = HashSet<String>()
    private val pinned = LinkedHashSet<String>()
    private var pending: Pair<String, Action>? = null

    private fun ruledByKey(): Map<String, Verdict> =
        runCatching { ReviewLedger.parse(writers.readLedger()).associate { it.key to it.verdict } }
            .getOrDefault(emptyMap())

    private fun candidates(): List<Candidate> {
        val ruled = ruledByKey()
        return rows.map { r ->
            val key = r.key
            Candidate(
                row = r,
                score = model.score(r.title),
                reason = model.topReason(r.title) ?: "",
                evidence = evidence.evidenceOf(r.title, r.year),
                ruled = ruled[key]
            )
        }
    }

    fun queue(): List<Candidate> {
        val built = ReviewQueue.build(candidates(), skipped, dropped)
        val head = pinned.toList()
        return head.mapNotNull { k -> built.queue.firstOrNull { it.row.key == k } } +
            built.queue.filter { it.row.key !in pinned }
    }

    fun current(): Candidate? = queue().firstOrNull()

    fun panel(): Panel {
        val all = candidates()
        val built = ReviewQueue.build(all, skipped, dropped)
        val ledgerRows = runCatching { ReviewLedger.parse(writers.readLedger()) }.getOrDefault(emptyList())
        val negatives = ReviewLedger.negativesOf(ledgerRows)
        val tsvKeys = runCatching { ReviewPurgeTable.parse(writers.readPurgeTable() ?: "", "盘上派生表").map { mergeKey(it.title, it.year) }.toSet() }
            .getOrDefault(emptySet())
        val rec = ReviewReconcile.compute(
            negatives = negatives,
            assetLiveKeys = assetLiveKeys(),
            deviceLiveKeys = deviceLiveKeys,
            deviceKnownKeys = deviceKnownKeys,
            tsvKeys = tsvKeys
        )
        val left = built.queue.size
        return Panel(
            suspects = built.suspects,
            unruled = left + dropped.size,
            debt = rec.debt.size,
            pendingInstall = rec.pendingInstall.size,
            effective = rec.effective.size,
            assetLiveDevicePurged = rec.assetLiveDevicePurged.size,
            gateGreen = gateGreen,
            queueLeft = left,
            clear = built.suspects == 0 && left + dropped.size == 0 && rec.debt.isEmpty() && gateGreen
        )
    }

    fun isClear(): Boolean = panel().clear

    /** §9.1 的自证 note：改判时"当初为什么裁它"要留在同一行里 */
    fun noteOf(c: Candidate): String = buildString {
        append("score=").append(ReviewIo.formatScore(c.score))
        append(" reason=").append(c.reason.ifBlank { "无片段命中" })
        append(" · ")
        if (!c.evidence.doubanListed && !c.evidence.synopsisListed) append("片单未命中/简介缺失")
        else if (!c.evidence.doubanListed) append("片单未命中")
        else if (!c.evidence.synopsisListed) append("简介缺失")
        else append("片单与简介都命中")
        if (c.evidence.longTitle) append("/长标题")
        append(" · ").append(if (c.row.fromDevice) "设备库" else "预置库")
        if (c.row.sourceName.isNotBlank()) append(" · 来源=").append(c.row.sourceName)
        if (c.row.category.isNotBlank()) append(" · 分类=").append(c.row.category)
    }

    fun actKey(key: String): Outcome {
        val action = Action.ofKey(key) ?: return Outcome.Failed("不认识的按键 [$key]，只认 1/2/3/4/5/Esc")
        val c = current() ?: return Outcome.Failed("队列已空，没有可裁决的条目")
        return if (action == Action.SKIP) skip(c) else decide(c, action)
    }

    /** Enter：只在确认态里有意义，否则什么都不做 */
    fun confirm(): Outcome {
        val c = current() ?: return Outcome.Failed("队列已空，没有可确认的条目")
        val (key, action) = pending ?: return Outcome.Failed("现在没有等待二次确认的动作")
        if (key != c.row.key) {
            pending = null
            return Outcome.Failed("待确认的条目已经变了（多半是刚才那次失败改了队列），请按原键重来")
        }
        return apply(c, action)
    }

    fun cancel(): Outcome {
        val had = pending != null
        pending = null
        return if (had) Outcome.Notice("已取消，这条还留在卡片上")
        else Outcome.Notice("没有等待确认的动作")
    }

    private fun skip(c: Candidate): Outcome {
        val key = c.row.key
        pending = null
        if (!skipped.add(key)) dropped += key
        pinned.remove(key)
        return Outcome.Advanced(current()?.row?.key)
    }

    private fun decide(c: Candidate, action: Action): Outcome {
        val verdict = action.verdict ?: return Outcome.Failed("这个按键没有对应结论")
        if (verdict.purge && pending?.first != c.row.key) {
            pending = c.row.key to action
            return Outcome.NeedConfirm(confirmText(c, verdict))
        }
        return apply(c, verdict)
    }

    private fun confirmText(c: Candidate, verdict: Verdict): String =
        "《${c.row.title}》${c.row.year ?: "年份缺失"} 将从预置片库与设备下次开机时清退（判由：${verdict.wire}），" +
            "按 Enter 确认，Esc 取消"

    private fun apply(c: Candidate, verdict: Verdict): Outcome {
        val key = c.row.key
        val intent = ReviewLedger.intentOf(c, verdict, noteOf(c), now())
        val text = runCatching { writers.readLedger() }
            .getOrElse { return Outcome.Failed("台账读不到：${it.message}") }
        val outcome = try {
            ReviewLedger.upsert(text, intent)
        } catch (e: Exception) {
            return Outcome.Failed("台账这一行写不成：${e.message}")
        }
        if (outcome is LedgerOutcome.DuplicateRows) {
            return Outcome.Failed(
                "台账里 [${outcome.key}] 有 ${outcome.lineNos.size} 行（第 ${outcome.lineNos.joinToString("、")} 行），" +
                    "工具不改写也不猜：先手工合并那几行再裁"
            )
        }
        if (outcome is LedgerOutcome.AlreadyRuled) {
            pinned.remove(key)
            return Outcome.Notice("已裁决，未重复写入")
        }
        val written = outcome as LedgerOutcome.Written
        try {
            writers.writeLedger(written.text)
        } catch (e: Exception) {
            return Outcome.Failed("台账没落盘（片库一个字没动）：${e.message}")
        }
        pending = null
        if (verdict.purge) {
            val entry = TitleYearPair(c.row.title, c.row.year)
            val err = runCatching { writers.purgeAsset(entry) }.getOrElse { return Outcome.Failed("asset 墓碑写坏：${it.message}") }
            if (err != null) return Outcome.Failed("台账已写、片库还没退：$err（重试幂等，不用重新裁决）")
        }
        val rebuildErr = runCatching { writers.writePurgeTable(rebuildTableText()) }.exceptionOrNull()
        if (rebuildErr != null) return Outcome.Failed("台账和片库都落了、派生表没写成：${rebuildErr.message}")
        skipped.remove(key)
        dropped.remove(key)
        pinned.remove(key)
        return Outcome.Advanced(current()?.row?.key)
    }

    /** 整表派生（spec §10.2）：不是增量追加，labels 才是唯一事实源 */
    fun rebuildTableText(): String =
        ReviewPurgeTable.derive(ReviewLedger.negativesOf(ReviewLedger.parse(writers.readLedger())))

    /** 开局比对盘上派生表与台账派生值：不一致就是被手改过，红条报行号，随后一次重写即对齐 */
    fun startupWarnings(): List<String> {
        val derived = runCatching { rebuildTableText() }.exceptionOrNull()?.let { return listOf("台账读不成：${it.message}") }
        return listOfNotNull(ReviewPurgeTable.drift(runCatching { writers.readPurgeTable() }.getOrNull(), derived!!))
    }

    fun sameKeyLinesOf(c: Candidate): List<String> =
        rows.filter { mergeKey(it.title, it.year) != c.row.key && VideoNormalizer.normTitle(it.title) == VideoNormalizer.normTitle(c.row.title) }
            .sortedBy { it.year ?: "" }
            .map { "${it.year ?: "年份缺失"} · ${if (it.live) "活" else "墓碑"} · ${if (it.fromDevice) "设备库" else "预置库"}" }

    fun ruledHintOf(key: String): String? {
        val row = runCatching { ReviewLedger.parse(writers.readLedger()).firstOrNull { it.key == key } }.getOrNull()
            ?: return null
        val base = "已有裁决：${row.verdict.wire}（${row.labeledAt.take(10)}）；本次将改写"
        return if (row.verdict.purge) "$base · 已清退的条目改判成留也不会自动复活，要复活得走人工恢复流程" else base
    }

    fun search(q: String): List<SearchHit> {
        val needle = q.trim()
        if (needle.isEmpty()) return emptyList()
        val ruled = runCatching { ReviewLedger.parse(writers.readLedger()) }.getOrDefault(emptyList()).associate { it.key to it.verdict }
        return rows.asSequence()
            .filter { it.title.contains(needle, ignoreCase = true) }
            .distinctBy { it.key }
            .sortedBy { it.key }
            .take(MAX_SEARCH_HITS)
            .map { SearchHit(it.key, it.title, it.year, ruled[it.key]) }
            .toList()
    }

    /** 从搜索结果拉回重裁：拉回来的排在卡片流最前 */
    fun pullBack(key: String): Outcome {
        val hit = candidates().firstOrNull { it.row.key == key }
            ?: return Outcome.Failed("台账里查无此键 [$key]")
        if (hit.ruled == null && ReviewQueue.admitted(hit)) return Outcome.Failed("这条还在队列里，不用拉回")
        pinned += key
        return Outcome.Advanced(current()?.row?.key)
    }

    companion object {
        const val MAX_SEARCH_HITS = 20
    }
}
```

`ReviewServer.kt`：

```kotlin
package com.redtv.tv.trainer

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress

/**
 * 把守卫与会话粘起来的一层：只取头、判权限、按结论发状态码，业务一条不在这层。
 *
 * executor 留空（默认在监听线程上串行处理）：裁决会写 labels/asset/派生表三处，
 * 并发跑会出现两次改写同一份台账。单线程最贵的那点响应时间换的是"不会写坏文件"。
 */
class ReviewServer(
    private val session: ReviewSession,
    private val port: Int = RequestGuard.PORT,
    val bootstrap: String = RequestGuard.newToken(),
    private val onQuit: () -> Unit = {}
) {

    private val guard = RequestGuard(bootstrap, port)
    private var server: HttpServer? = null

    fun start(): HttpServer {
        val s = try {
            HttpServer.create(InetSocketAddress("127.0.0.1", port), 0)
        } catch (e: Exception) {
            throw IllegalStateException(
                "端口 $port 打不开：多半已有一个 review 窗口在跑（这个端口同时充当单实例锁）。" +
                    "先关掉那个窗口再重来。原因：${e.message}"
            )
        }
        s.createContext("/") { ex -> handle(ex) }
        s.start()
        server = s
        return s
    }

    fun stop() {
        server?.stop(0)
        server = null
    }

    private fun handle(ex: HttpExchange) {
        try {
            val headers = ex.requestHeaders
            val check = guard.check(
                method = ex.requestMethod,
                host = headers.getFirst("Host"),
                origin = headers.getFirst("Origin"),
                cookieHeader = headers.getFirst("Cookie"),
                queryToken = queryParam(ex.requestURI.query, "t")
            )
            when (check.outcome) {
                RequestGuard.Outcome.GRANT_COOKIE -> {
                    ex.responseHeaders.add(
                        "Set-Cookie",
                        "${RequestGuard.COOKIE_NAME}=${check.session}; HttpOnly; SameSite=Strict; Path=/"
                    )
                    ex.responseHeaders.add("Location", "/")
                    ex.sendResponseHeaders(302, -1)
                }
                RequestGuard.Outcome.FORBIDDEN -> respond(ex, 403, "<h1>403</h1><p>${ReviewPage.esc(check.reason)}</p>")
                RequestGuard.Outcome.SERVE -> route(ex, check.session!!)
            }
        } catch (e: Exception) {
            respond(ex, 500, "<h1>500</h1><p>${ReviewPage.esc(e.message ?: e.toString())}</p>")
        } finally {
            ex.close()
        }
    }

    private fun route(ex: HttpExchange, sessionToken: String) {
        when (ex.requestURI.path) {
            "/" -> respond(ex, 200, render(null))
            "/act" -> {
                val key = if (ex.requestMethod == "POST") formParam(ex, "key") else null
                val out = when {
                    key == null -> Outcome.Failed("缺少 key 参数")
                    key == "Enter" -> session.confirm()
                    else -> session.actKey(key)
                }
                respond(ex, 200, render(out))
            }
            "/pull" -> {
                val key = formParam(ex, "key") ?: ""
                respond(ex, 200, render(session.pullBack(key)))
            }
            "/search" -> respond(ex, 200, renderSearch(ReviewPage.esc(queryParam(ex.requestURI.query, "q") ?: "")))
            "/quit" -> {
                guard.drop(sessionToken)
                respond(ex, 200, "<h1>本轮窗口已关闭</h1>")
                onQuit()
            }
            else -> respond(ex, 404, "<h1>404</h1>")
        }
    }

    private fun render(out: Outcome?): String {
        val card = session.current()
        val confirm = if (out is Outcome.NeedConfirm) out.text else null
        val error = (out as? Outcome.Failed)?.text
        val notice = (out as? Outcome.Notice)?.text
        val body = buildString {
            append(ReviewPage.panel(session.panel()))
            session.startupWarnings().forEach { append("<div class=\"err\">").append(ReviewPage.esc(it)).append("</div>") }
            append(
                if (card == null) "<div class=\"card\"><h2>队列已空</h2><p>能收工就点「重训 + 回测」，欠账不为 0 先点「补齐欠账」。</p>" +
                    "<div class=\"keys\"><kbd>Q</kbd><span>结束本轮</span></div></div>"
                else ReviewPage.card(
                    c = card,
                    sameKey = session.sameKeyLinesOf(card),
                    ruledHint = session.ruledHintOf(card.row.key),
                    confirm = confirm,
                    error = error,
                    notice = notice
                )
            )
        }
        return ReviewPage.page(body)
    }

    private fun renderSearch(escapedQuery: String): String {
        val q = escapedQuery
        val hits = session.search(queryOf(q))
        if (hits.isEmpty()) return "<p>没有命中 [$q]</p>"
        return "<table>" + hits.joinToString("") { h ->
            "<tr><td>${ReviewPage.esc(h.title)}</td><td>${ReviewPage.esc(h.year ?: "缺失")}</td>" +
                "<td>${h.verdict?.wire ?: "未裁"}</td>" +
                "<td><a href=\"#\" onclick=\"pull('${h.key}')\">拉回重裁</a></td></tr>"
        } + "</table>"
    }

    private fun queryOf(escaped: String): String = escaped

    private fun formParam(ex: HttpExchange, name: String): String? {
        val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
        val raw = queryParam(body, name) ?: return null
        return try {
            java.net.URLDecoder.decode(raw, "UTF-8")
        } catch (e: Exception) {
            raw
        }
    }

    private fun queryParam(query: String?, name: String): String? =
        query?.split('&')?.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')

    private fun respond(ex: HttpExchange, status: Int, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        ex.responseHeaders.add("Content-Security-Policy", ReviewPage.CSP)
        ex.responseHeaders.add("X-Frame-Options", "DENY")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        if (status != 304) ex.responseBody.use { it.write(bytes) }
    }
}
```

> `renderSearch` 里那行 `onclick="pull('...')"` 的键是 `mergeKey` 产物（归一题名，只含汉字/字母/数字），
> 不含引号，所以拼进 JS 字面量安全；换任何别的键来源都必须先过 `ReviewPage.esc`。

- [ ] **Step 3c: `ReviewMain.kt` 与 `review` 任务**

`ReviewMain.kt`（真件接线：拉库、打分、起窗口。**这条通路本轮不实机验证**，spec §15 不装机不连设备）：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import java.awt.Desktop
import java.io.File
import java.net.URI

/**
 * 窗口入口（spec §6 取库 + §8 窗口）。顺序固定：preflight → 强制拉库 → 合并 → 打分建队 → 起服务。
 *
 * 每一步失败都直接抛，把原因打在人脸上；绝不退回旧库、绝不"先开着窗口再说"。
 * 工具不 git、不装机、不 push（spec §12.2）。
 */
fun main(args: Array<String>) {
    val root = File(System.getProperty("user.dir")).absoluteFile
    fun at(rel: String) = File(root, rel)
    val outRoot = File(System.getProperty("java.io.tmpdir"), "mod1-review").apply { mkdirs() }

    val props = runCatching { File(root, "local.properties").readText(Charsets.UTF_8) }
        .getOrElse { throw IllegalStateException("读不到 local.properties：不知道 SDK 在哪，没法找 adb") }
    val sdkDir = ReviewPreflight.parseLocalProperties(props)["sdk.dir"]
        ?: throw IllegalStateException("local.properties 里没有 sdk.dir")
    val adb = ReviewPreflight.adbCandidatePath(sdkDir, isWindows = !System.getProperty("os.name").contains("Linux"))
    require(File(adb).isFile) { "adb 不在 [$adb]" }

    val devices = LibrarySource.exec(listOf(adb, "devices"))
    require(devices.code == 0) { "adb devices 失败（rc=${devices.code}）：${devices.err}" }
    val su = LibrarySource.exec(listOf(adb, "shell", "su", "-c", "id"))
    val pmPath = LibrarySource.exec(listOf(adb, "shell", "pm", "path", ReviewPreflight.PACKAGE))
    val problems = ReviewPreflight.assess(devices.out, su.out, pmPath.out, System.getenv("ANDROID_SERIAL"))
    if (problems.isNotEmpty()) {
        println("开不了窗：")
        problems.forEach { println("  - $it") }
        println("照上面修好再重跑 bash ./gradlew --offline :tools:trainer:review")
        return
    }
    val serial = ReviewPreflight.serials(devices.out).first()

    println("强制拉设备库（serial=$serial；会先 force-stop 一次，设备上的采集会停到下次开 App）")
    val device = LibrarySource.pull(adb, serial, outRoot)
    println("设备库：活条目 ${device.liveCount} 条，落在 ${device.dir.path}")
    val assetRows = LibrarySource.readRows(at(TrainingCorpus.PATH_DB))
    val rows = LibrarySource.merge(device.rows, assetRows)
    println("合并后 ${rows.size} 行（活 ${rows.count { it.live }} 条）")

    val model = FilterModel.parse(File(PATH_MODEL).readText(Charsets.UTF_8))
    val evidence = EvidenceIndex.load(File(root, "app/src/main/assets"))
    val ledgerFile = at(ReviewLedger.PATH)
    val tableFile = at(ReviewPurgeTable.PATH)
    val backupRoot = File(outRoot, "asset-backup")
    val session = ReviewSession(
        model = model,
        rows = rows,
        evidence = evidence,
        writers = Writers(
            readLedger = { ledgerFile.readText(Charsets.UTF_8) },
            writeLedger = { ReviewIo.atomicReplace(ledgerFile, it) },
            readPurgeTable = { if (tableFile.isFile) tableFile.readText(Charsets.UTF_8) else null },
            writePurgeTable = { ReviewIo.atomicReplace(tableFile, it) },
            purgeAsset = { entry ->
                when (val o = AssetTombstone.purge(at(TrainingCorpus.PATH_DB), backupRoot, entry, System.currentTimeMillis())) {
                    is TombstoneOutcome.Refused -> o.reason
                    else -> null
                }
            }
        ),
        assetLiveKeys = { LibrarySource.readRows(at(TrainingCorpus.PATH_DB)).filter { it.live }.map { it.key }.toSet() },
        deviceLiveKeys = device.rows.filter { it.live }.map { it.key }.toSet(),
        deviceKnownKeys = device.rows.map { it.key }.toSet(),
        gateGreen = false,
        now = { java.time.LocalDateTime.now().format(STAMP) }
    )
    val server = ReviewServer(session)
    server.start()
    val link = ReviewPage.url(server.bootstrap)
    println("窗口起在 ${RequestGuard.hostValue()}，请用浏览器打开这一条一次性链接（打开过一次即失效）：")
    println(link)
    println("服务退出前不要手动改 labels.tsv 或派生表。")
    openBrowser(link)
    Runtime.getRuntime().addShutdownHook(Thread { server.stop() })
    Thread.currentThread().join()
}

private val STAMP = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")

private fun openBrowser(url: String) {
    val ok = runCatching {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(URI(url)); true
        } else false
    }.getOrDefault(false)
    if (!ok) println("自动打开浏览器失败，手动访问：$url")
}
```

`tools/trainer/build.gradle.kts` 末尾追加（照 `train` 那段的口径抄，`workingDir = rootDir` 让所有相对路径仍按仓库根算）：

```kotlin
tasks.register("review", JavaExec::class.java) {
    group = "redtv"
    description = "MOD-1 人工裁决窗口：强制重拉设备库，本机 8777 上逐条裁决并当场双路清退"
    mainClass.set("com.redtv.tv.trainer.ReviewMainKt")
    classpath = mainRuntimeClasspath
    workingDir = rootDir
    jvmArgs("-Dfile.encoding=UTF-8")
}
```

- [ ] **Step 4: 验证 GREEN**

Run: `bash ./gradlew --offline :tools:trainer:test --tests "com.redtv.tv.trainer.RequestGuardTest" --tests "com.redtv.tv.trainer.ReviewPageTest" --tests "com.redtv.tv.trainer.ReviewSessionTest"`
Expected: PASS，`failures=0 errors=0`。
再跑 `bash ./gradlew --offline :tools:trainer:test` 全模块确认 Task 1–3 的测试仍全绿。
`ReviewServer` / `ReviewMain` **不写常驻单测**（要真端口、真浏览器、真设备）；登记为缺口，
收工报告按 spec §13.3 做一次人工键盘冒烟并写明"唯一不自动化的验收项"。

### 落地时对计划的修正（Task 4 段代码块已就地改正 4 处：`/act` 补 Esc 分支、`/search` 去掉中间的 HTML 转义层、`ReviewMain` 的 `require(File(adb).isFile)` 放行 PATH 兜底、`Thread.currentThread().join()` 换 `CountDownLatch`；其余各条按本表登记）

1. **夹具缺权重段（35 条全红）**：`FilterModel.parse` 要求 `--- weights ---` 段，计划两处夹具（`ReviewPageTest`/`ReviewSessionTest`）都没写 → 补 `FilterModel.WEIGHTS_MARKER`。这不是产品缺陷，是没有这行就一条都跑不起来。
2. **`confirm()` 编译不过**：计划把 `Action` 直接传给要 `Verdict` 的 `apply(c, v)` → 改 `apply(c, action.verdict!!)`（`null` 只可能是 `SKIP`，而 `SKIP` 走不到确认）。
3. **计划测试的两处 JUnit 4 签名反了**：`assertEquals` 里的 `emptyList()` 推断不出泛型（5 处 → `emptyList<String>()`）；`assertTrue(condition, message)` 参数顺序反（5 处 → `assertTrue(note, note.contains(...))`）。
4. **重复行文案与用例自相矛盾**：计划实现写「第 1、2 行」，用例却分别断言含「第 1 行」「第 2 行」→ 文案改逐条 `第 1 行、第 2 行`。
5. **Esc 的两种语义没接上（spec §8.3）**：计划 `/act` 只有 `Enter` 与 `else -> actKey(key)`，确认态按 Esc 会当「跳过」——确认红条还挂着、卡片却先挪走。落地＝新增 `ReviewSession.esc()`（确认态 `cancel()`，平时 `actKey("Esc")`），`/act` 的 Esc 走它；补用例 `Esc 在确认态里是取消平时是跳过`（M4 证明有牙）。
6. **`startupWarnings()` 成功路径必 NPE**：计划 `runCatching{...}.exceptionOrNull()?.let { return ... }` 在成功时 `derived` 仍是 null，下一行 `derived!!` 崩 → 改 `try/catch` 提前 return。
7. **测试夹具捕获了构造参数而不是属性**：`Harness` 的构造参数与可变属性同名时，`purgeAsset` 闭包读的是参数快照，「修好重试」用例改属性完全无效 → `val err = this.purgeError`。
8. **`/search` 的中文查不出东西**：计划先 `ReviewPage.esc(...)` 再把原文交给桩函数 `queryOf`（`= escaped`），百分号编码永不解开、`&`/`<` 还会被转义成实体 → 落地删掉中间那层，`decodeQuery(queryParam(...))` 直接 `URLDecoder.decode`；输出侧照旧 `esc`。
9. **`ReviewMain` 选设备丢掉了 `ANDROID_SERIAL` 的点名**：`assess` 拿 envSerial 判过多设备，下一行 `serials(...).first()` 又回到「挑第一台」→ 落地 `envSerial?.takeIf { it in found } ?: found.first()`。
10. **`require(File(adb).isFile)` 会误杀 PATH 兜底**：没有 `sdk.dir` 时 `adbCandidatePath` 返回 `adb`（Task 3 修正 2），`File("adb").isFile` 恒 false → 改 `adb == "adb" || File(adb).isFile`。
11. **`/quit` 之后进程不退出**：计划用 `Thread.currentThread().join()` 永久挂住，用户得去任务管理器杀 JVM → 落地 `CountDownLatch` + `ReviewServer(onQuit = { quit.countDown() })`，退出时补打「本轮窗口已关上（裁决都已落盘）」。
12. **服务层与入口仍无单测**：`ReviewServer`/`ReviewMain` 要真端口、真浏览器、真设备，按 Step 4 登记为缺口（`REVLOOP-GAP-WIRING`），本轮只做到「编译过 + 全模块绿」，实机冒烟留到 Task 8。

**变异取证（每条都先备份、跑完还原、`md5sum -c` 与基线三件对齐）**：

| 变异 | 期望变红的套件 | 实测 |
|---|---|---|
| M1 去掉 `RequestGuard` 的 Host 校验 | `RequestGuardTest` | `tests=9 failures=1` |
| M2 去掉 `confirm()` 的 `stuck` 赋值 | `ReviewSessionTest` | `tests=22 failures=2` |
| M3 `AlreadyRuled` 无条件短路（不再补清退） | `ReviewSessionTest` | `tests=22 failures=1` |
| M4 `esc()` 直通 `actKey("Esc")` | `ReviewSessionTest` | `tests=22 failures=1` |
| M5 `Action.SKIP` 动作码改成 `Skip` | `ReviewPageTest` | `tests=13 failures=1` |

还原态：聚焦三套件 **44 tests / 0 failures / 0 errors**；全模块 **198 tests / 0 failures / 0 errors**（18 个测试类）。

- [ ] **Step 5: 请示提交**

报「Task 4 窗口完成，N 条全绿；服务层与入口未实机跑（不装机不连设备），是否提交」。

---

### Task 5: 设备侧生效（`ReviewPurgeMigration` + 清单注册 + 首轮派生）

覆盖 spec §10.3（迁移）/ §10.4（生效边界）/ §7.1（派生表落地）与 §13.2 全部八条。

**Files:**
- Create: `app/src/main/java/com/redtv/tv/core/data/ReviewPurgeMigration.kt`
- Create（生成件，由 `--derive-table` 落盘）: `app/src/main/assets/review_purges.tsv`
- Modify: `app/src/main/java/com/redtv/tv/core/data/CatalogMigrations.kt`（注册第 6 条，紧随「红线清退」）
- Modify: `app/src/test/java/com/redtv/tv/core/data/CatalogMigrationsTest.kt`（条数 5→6）
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewMain.kt`（新增 `--derive-table` 分支）
- Test: `app/src/test/java/com/redtv/tv/core/data/ReviewPurgeMigrationTest.kt`
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewPurgeTableAssetTest.kt`

**Interfaces:**
- Consumes：`ReviewLedger.{PATH, parse, negativesOf}`、`ReviewPurgeTable.{PATH, HEADER, derive, parse}`（Task 2）、
  `ReviewIo.atomicReplace`（Task 1）、app 侧 `VideoNormalizer.{normTitle, dedupKey}`、
  `VideoDao.{getActiveIdsByTitleYear, markTombstone}`、`PlayLineDao.softDeleteAllForVideo`、
  `ProgressDao.deleteProgressOfPurged`（既有 SQL，一律不新增查询）
- Produces：
  - `object ReviewPurgeMigration { ASSET_NAME, runIfNeeded(Context), resetMarker(Context) }`
  - `internal data class ReviewPurgeMigration.PurgeRow(title, year)` /
    `Target(row, ids)` + `hit` / `Stats(tableRows, hitRows, videosTombstoned, linesDropped, progressPruned)` + `missedRows`
  - `internal fun ReviewPurgeMigration.parse(text): List<PurgeRow>`（坏行带行号抛 `IllegalArgumentException`）
  - `internal fun ReviewPurgeMigration.sha256(bytes): String`
  - `internal fun ReviewPurgeMigration.selectTargets(rows, liveIdsOf): List<Target>`
  - `internal suspend fun ReviewPurgeMigration.apply(db, rows): Stats`

**为什么行为测试只覆盖 `parse` / `sha256` / `selectTargets`**：`apply` 要 `AppDatabase`（Room），
`runIfNeeded` 要 Android `Context` 与 `Log`，JVM 单测两样都没有——这与
`SiteRoleMigrationTest` / `CatalogMigrationsTest` 面对的是同一件事。所以「SQL 语义、写入顺序、
哈希只在成功后写回」这三类只能走源码守卫（照 `CatalogMigrationsTest` 读 `src/main` 的写法），
而判据本身（`deleted = 0 AND status = 1`）钉在 `Daos.kt` 的查询文本上，因为整张表的幂等重放全靠它。

- [ ] **Step 1: 写失败测试**

`ReviewPurgeMigrationTest.kt`：

```kotlin
package com.redtv.tv.core.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 复查清退迁移的判据。
 *
 * 前 10 条是真行为测试（parse / sha256 / selectTargets 都是纯函数）；后 5 条是源码守卫——
 * `apply` 要 Room 的 AppDatabase、`runIfNeeded` 要 Android Context 与 Log，JVM 单测都拿不到，
 * 而它们要防的错（换 DAO、改写入顺序、事务没成也写哈希）只在源码层面可见。
 * 读源文件的方式照 [CatalogMigrationsTest]：从模块根或仓库根跑都能定位。
 */
class ReviewPurgeMigrationTest {

    private val appMain: File = listOf(File("src/main"), File("app/src/main"))
        .firstOrNull { it.isDirectory }
        ?: error("找不到 app 的 src/main，测试须从模块根或仓库根跑")

    private val trainerMain: File = listOf(
        File("../tools/trainer/src/main"),
        File("tools/trainer/src/main")
    ).firstOrNull { it.isDirectory } ?: error("找不到 trainer 的 src/main")

    private fun migrationSource(): String =
        File(appMain, "java/com/redtv/tv/core/data/ReviewPurgeMigration.kt").readText(Charsets.UTF_8)

    private fun daosSource(): String =
        File(appMain, "java/com/redtv/tv/core/data/local/Daos.kt").readText(Charsets.UTF_8)

    private fun purgeTableSource(): String =
        File(trainerMain, "kotlin/com/redtv/tv/trainer/ReviewPurgeTable.kt").readText(Charsets.UTF_8)

    private val ok = ReviewPurgeMigration.PurgeRow("战火中的青春", "2021")

    @Test
    fun `两列正常行解析并保留原样题名`() {
        val rows = ReviewPurgeMigration.parse("# title\tyear\n战火中的青春\t2021\n")
        assertEquals(listOf(ok), rows)
    }

    @Test
    fun `空年份读成 null 而不是空串`() {
        // SQL 侧用的是 `year IS :year`：空串永远匹配不上 NULL 列，读成 null 才退得了无年份的行
        val rows = ReviewPurgeMigration.parse("# title\tyear\n无年份的片子\t\n")
        assertEquals(1, rows.size)
        assertEquals(null, rows.first().year)
    }

    @Test
    fun `注释行与空行跳过`() {
        val rows = ReviewPurgeMigration.parse("# title\tyear\n\n# 补一句说明\n白发魔女\t1995\n\n")
        assertEquals(listOf(ReviewPurgeMigration.PurgeRow("白发魔女", "1995")), rows)
    }

    @Test
    fun `列数不对的坏行带行号当场抛`() {
        val e = runCatching {
            ReviewPurgeMigration.parse("# title\tyear\n甲\t2020\n乙\t2021\t多出来一列\n")
        }.exceptionOrNull()
        assertTrue("坏行必须抛 IllegalArgumentException，实际 [$e]", e is IllegalArgumentException)
        // 行号按文件实际行号算（表头是第 1 行，坏行是第 3 行）
        assertTrue("报错要指出行号，实际：[${e?.message}]", e!!.message!!.contains("第 3 行"))
    }

    @Test
    fun `题名归一后为空的行拒绝`() {
        // 这种行退不了任何片子，留在表里只会让"表内 N 条"虚高，未命中数也跟着虚高
        val e = runCatching { ReviewPurgeMigration.parse("# title\tyear\n《》\t2020\n") }.exceptionOrNull()
        assertTrue("应当拒绝，实际 [$e]", e is IllegalArgumentException)
        assertTrue(e!!.message!!.contains("归一后为空"))
    }

    @Test
    fun `重复键折叠只留一条`() {
        val rows = ReviewPurgeMigration.parse(
            "# title\tyear\n甲\t2020\n甲\t2020\n甲\t2021\n"
        )
        assertEquals("同名同年折成一条、换年份算另一条", 2, rows.size)
    }

    @Test
    fun `CRLF 行尾不影响解析`() {
        val rows = ReviewPurgeMigration.parse("# title\tyear\r\n甲\t2020\r\n")
        assertEquals(listOf(ReviewPurgeMigration.PurgeRow("甲", "2020")), rows)
    }

    @Test
    fun `sha256 与已知向量一致`() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            ReviewPurgeMigration.sha256("abc".toByteArray(Charsets.UTF_8))
        )
    }

    @Test
    fun `篡改一个字节哈希就变——负向对照：改过的表必须重放`() {
        val a = ReviewPurgeMigration.sha256("# title\tyear\n甲\t2020\n".toByteArray(Charsets.UTF_8))
        val b = ReviewPurgeMigration.sha256("# title\tyear\n甲\t2021\n".toByteArray(Charsets.UTF_8))
        assertNotEquals(a, b)
    }

    @Test
    fun `未命中行算未命中而不是跳过`() {
        val rows = listOf(ok, ReviewPurgeMigration.PurgeRow("库里根本没有的片", "2030"))
        val targets = ReviewPurgeMigration.selectTargets(rows) { row ->
            if (row == ok) listOf(12L) else emptyList()
        }
        assertEquals("表内两条都要出结果", 2, targets.size)
        assertTrue(targets[0].hit)
        assertFalse(targets[1].hit)
        assertEquals(
            "命中/未命中计数必须由同一份结果派生",
            1,
            targets.count { it.hit }
        )
        assertEquals(1, targets.size - targets.count { it.hit })
    }

    @Test
    fun `命中判据仍是标题加年份的活行查询`() {
        // 整张表幂等重放全靠这条 SQL：已经是墓碑（deleted=1）或被拦停（status=0）的行不会被第二次改
        assertTrue(
            "getActiveIdsByTitleYear 的判据变了，必须回来核对重放语义",
            daosSource().contains("WHERE title = :title AND year IS :year AND deleted = 0 AND status = 1")
        )
    }

    @Test
    fun `apply 用同一个 now 软删线路并打墓碑，循环后清观看痕迹`() {
        val s = migrationSource()
        assertTrue("线路软删要带 now", s.contains("softDeleteAllForVideo(id, now)"))
        assertTrue("墓碑要带同一个 now", s.contains("markTombstone(id, now)"))
        assertTrue(
            "痕迹清理必须排在整表之后（本轮新退的也要收）",
            s.indexOf("deleteProgressOfPurged()") > s.indexOf("markTombstone(id, now)")
        )
        assertTrue("now 只能在事务里取一次", Regex("val now = System.currentTimeMillis()").containsMatchIn(s))
    }

    @Test
    fun `apply 不许复活任何条目`() {
        // 派生表是"只减不加"的指令：条目从表里消失（改判 keep）不等于片子回活，回活走人工恢复流程
        val s = migrationSource()
        listOf("restoreFromTombstone", "getTombstonesByTitleYear", "deleted = 0, status = 1").forEach {
            assertFalse("迁移里出现了复活用的 [$it]", s.contains(it))
        }
    }

    @Test
    fun `哈希只在事务成功之后写回`() {
        val s = migrationSource()
        val put = s.indexOf("putString(KEY_APPLIED, current)")
        assertTrue("没写哈希：下次开机整表重放", put > 0)
        val apply = s.indexOf("apply(AppDatabase.getDatabase(context), rows)")
        assertTrue("哈希写在了事务之前：失败一次就永久漏账", put > apply)
        assertTrue(
            "解析失败与读表失败都不许写哈希（两处 return 在 putString 之前）",
            s.indexOf("整表不应用") < put && s.indexOf("本轮无可应用清退") < put
        )
    }

    @Test
    fun `app 侧表名与 trainer 侧派生路径指向同一个文件`() {
        // 两侧各写一次字面量是硬约束（app 编不进 trainer），漂了就变成"电脑写一张、盒子读另一张"
        val assetName = Regex("const val ASSET_NAME = \"([^\"]+)\"")
            .find(migrationSource())!!.groupValues[1]
        val tablePath = Regex("const val PATH = \"([^\"]+)\"")
            .find(purgeTableSource())!!.groupValues[1]
        assertTrue(
            "派生表路径 [$tablePath] 的文件名不是 [$assetName]",
            tablePath.substringAfterLast('/') == assetName
        )
    }
}
```

`ReviewPurgeTableAssetTest.kt`（trainer 侧，钉住生成件与台账同源）：

```kotlin
package com.redtv.tv.trainer

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 派生表是一份**投影**，不是一本人工账。这两条把"投影"钉死：
 * 盘上的文件必须逐字节等于当前台账推出的那张表，且表里每一条在预置库都不能还是活行。
 * 后半句是首轮那张表的真实读数（spec §10.2：165 键在 asset 无活行），
 * 它同时是一条防呆：谁把已判不留的片子又铺回预置库，这里就红。
 */
class ReviewPurgeTableAssetTest {

    private val labels = File(TrainingCorpus.PATH_LABELS)
    private val table = File(ReviewPurgeTable.PATH)
    private val assetDb = File(TrainingCorpus.PATH_DB)

    @Test
    fun `盘上的派生表逐字节等于台账推出的表`() {
        assertTrue("先跑 bash ./gradlew --offline :tools:trainer:review --args=\"--derive-table\"", table.isFile)
        val derived = ReviewPurgeTable.derive(
            ReviewLedger.negativesOf(ReviewLedger.parse(labels.readText(Charsets.UTF_8)))
        )
        assertEquals(
            "派生表被手改过（或台账变了没重派）：差在→" +
                ReviewPurgeTable.drift(table.readText(Charsets.UTF_8), derived),
            derived,
            table.readText(Charsets.UTF_8)
        )
    }

    @Test
    fun `派生表里每一条在预置库都不是活行`() {
        val live = LibrarySource.readRows(assetDb).filter { it.live }.map { it.key }.toSet()
        val rows = ReviewPurgeTable.parse(table.readText(Charsets.UTF_8), ReviewPurgeTable.PATH)
        val offenders = rows.filter { live.contains(mergeKey(it.title, it.year)) }
        assertTrue(
            "这些键在 asset 里还是活行，设备迁移会把预置库的片子也退掉：$offenders",
            offenders.isEmpty()
        )
    }

    @Test
    fun `派生表首行固定为表头且不带时间戳`() {
        val first = table.readLines().first()
        assertEquals(ReviewPurgeTable.HEADER, first)
        assertTrue("表里不许出现日期（哈希每轮都变，开机迁移就每轮白重放）", first.none { it.isDigit() })
    }
}
```

`CatalogMigrationsTest.kt` 的改动（三处，条数 5→6）：

```kotlin
    private val migrations = listOf(
        "站点角色" to "SiteRoleMigration",
        "片库合并" to "LibraryDedupMigration",
        "红线清退" to "RedLinePurgeMigration",
        "复查清退" to "ReviewPurgeMigration",
        "分类校正" to "CategoryFixMigration",
        "封面替换" to "CoverFixMigration",
    )
```

`清单恰好五条且标签顺序固定` 改名为 `清单恰好六条且标签顺序固定`，两处
`assertEquals("run 侧应恰好五条", 5, runs.size)` /
`assertEquals("reset 侧应恰好五条", 5, resets.size)` 的期望值与文案同步改成 6 /「六条」。
其余断言不动：`每条 run 与 reset 同源`、`ServiceLocator 只遍历清单不再直接调用`、
`LibraryBackup 只遍历清单抹 marker` 全部按 `migrations` 列表遍历，加一条自动多校一条。

- [ ] **Step 2: 验证 RED**

Run: `bash ./gradlew --offline :app:testReleaseUnitTest --tests "com.redtv.tv.core.data.ReviewPurgeMigrationTest" --tests "com.redtv.tv.core.data.CatalogMigrationsTest"`
Expected: FAIL——`e: .../ReviewPurgeMigrationTest.kt: Unresolved reference: ReviewPurgeMigration`，编译失败、一个测试都没跑。
`CatalogMigrationsTest` 在同一次编译里也会因清单还没注册而报条数不符（`期望 6、实际 5`）——
只有在这一版实现落地后它才可能绿。
Run: `bash ./gradlew --offline :tools:trainer:test --tests "com.redtv.tv.trainer.ReviewPurgeTableAssetTest"`
Expected: FAIL——盘上还没有 `review_purges.tsv`（`先跑 …--args="--derive-table"`）。
不许为了先跑通而手建那张表（Step 3d 由工具派生）。

- [ ] **Step 3: 实现 `ReviewPurgeMigration.kt`**

```kotlin
package com.redtv.tv.core.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.spider.VideoNormalizer
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 复查闭环的设备侧生效通道（spec §10.3）。
 *
 * 台账（labels.tsv）与 asset 墓碑都只在电脑上，只有这张随包的派生表能告诉盒子
 * 「用户判过哪些片子不留」。它不认 id：老设备的 id 与预置库本来就不一致，
 * 只按「标题 + 年份」定位，与 CategoryFixMigration / RedLinePurgeMigration 同一口径。
 *
 * 幂等靠**内容哈希**而不是版本号。这张表每轮 review 整体重写，写死版本号的那些轮
 * 一旦忘了 bump 就会在设备上静默欠账；内容哈希天然是"变了就重放、没变就不动"。
 * 重放安全的前提是命中判据只取活行（`deleted = 0 AND status = 1`），
 * 已经是墓碑或拦停态的行第二次查不出来——这条由 ReviewPurgeMigrationTest 钉在 Daos.kt 上。
 */
object ReviewPurgeMigration {

    private const val TAG = "ReviewPurge"
    private const val PREFS = "review_purge"
    private const val KEY_APPLIED = "applied_sha256"

    /**
     * 随包表名。app 侧编不进 trainer，`ReviewPurgeTable.PATH` 的目录段搬不过来，
     * 这里只能写文件名——两侧必须指向同一个文件，由 ReviewPurgeMigrationTest 的源码守卫钉住。
     */
    const val ASSET_NAME = "review_purges.tsv"

    /** 表里的一行。年份空串在读取时就归一成 null：SQL 侧的 `year IS :year` 是 NULL 安全比较 */
    internal data class PurgeRow(val title: String, val year: String?)

    /** 一条指令在库里的落点；ids 为空＝未命中，未命中不静默（要进日志） */
    internal data class Target(val row: PurgeRow, val ids: List<Long>) {
        val hit: Boolean get() = ids.isNotEmpty()
    }

    internal data class Stats(
        val tableRows: Int,
        val hitRows: Int,
        val videosTombstoned: Int,
        val linesDropped: Int,
        val progressPruned: Int
    ) {
        val missedRows: Int get() = tableRows - hitRows
    }

    suspend fun runIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val bytes = runCatching {
            withContext(Dispatchers.IO) { context.assets.open(ASSET_NAME).use { it.readBytes() } }
        }.getOrElse {
            // 首轮 review 之前盘上还没有这张表：没有内容可应用，但**不写哈希**——
            // 写了就等于"这台设备永远不需要复查清退"，将来装上带表的新包也读不到账
            Log.i(TAG, "随包还没有 $ASSET_NAME（${it.message}）：本轮无可应用清退")
            return
        }
        val current = sha256(bytes)
        if (prefs.getString(KEY_APPLIED, null) == current) return
        val rows = try {
            parse(String(bytes, Charsets.UTF_8))
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "$ASSET_NAME 解析失败，整表不应用（下次开机重试）: ${e.message}", e)
            return
        }
        val stats = runCatching {
            withContext(Dispatchers.IO) { apply(AppDatabase.getDatabase(context), rows) }
        }.onFailure { Log.e(TAG, "复查清退迁移失败，下次开机重试: ${it.message}", it) }.getOrNull() ?: return
        prefs.edit().putString(KEY_APPLIED, current).apply()
        Log.i(
            TAG,
            "复查清退迁移完成：表内 ${stats.tableRows} 条，命中 ${stats.hitRows} 条、未命中 ${stats.missedRows} 条；" +
                "写墓碑 ${stats.videosTombstoned} 行、软删线路 ${stats.linesDropped} 条、" +
                "清观看痕迹 ${stats.progressPruned} 条（哈希 ${current.take(8)}）"
        )
    }

    /**
     * 抹掉记号，让下一次开机在这份库上重跑一遍（从 U 盘恢复片库时用）。
     *
     * 恢复回来的可能是老包时代导出的片库，里面那些已经判过不留的片子还活着；
     * 不抹记号就等于承认"这台设备上的库不再受裁决约束"。
     */
    fun resetMarker(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_APPLIED).apply()
    }

    /** 严格解析：坏行带行号当场抛。宁可整张表不应用，也不能把"半张表"当成一整张 */
    internal fun parse(text: String): List<PurgeRow> {
        val out = ArrayList<PurgeRow>()
        val seen = HashSet<String>()
        for ((i, raw) in text.split("\n").withIndex()) {
            val line = raw.removeSuffix("\r")
            if (line.isBlank() || line.startsWith("#")) continue
            val c = line.split('\t')
            require(c.size == 2) {
                "$ASSET_NAME 第 ${i + 1} 行应该是「题名⇥年份」两列，实测 ${c.size} 列：[${line}]"
            }
            val title = c[0].trim()
            require(VideoNormalizer.normTitle(title).isNotEmpty()) {
                "$ASSET_NAME 第 ${i + 1} 行题名归一后为空，这一行清退不了任何片子：[${c[0]}]"
            }
            val year = c[1].trim().ifBlank { null }
            // 折叠重复键只为本轮少打一次无用 SQL，不参与"命中/未命中"口径（那条按表内行数算）
            if (seen.add(VideoNormalizer.dedupKey(title, year ?: ""))) out.add(PurgeRow(title, year))
        }
        return out
    }

    internal fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
            String.format(Locale.US, "%02x", it)
        }

    /**
     * 逐条按「标题+年份」取活行。表里每一条都要出结果（哪怕空），因为日志里的
     * 「未命中 K 条」就是从这里数出来的——表内有、库里查不到，只能是设备上的行被改过标题/年份
     * 或本来只在电脑上存在过，两种都必须让人看见（spec §10.3）。
     */
    internal fun selectTargets(rows: List<PurgeRow>, liveIdsOf: (PurgeRow) -> List<Long>): List<Target> =
        rows.map { Target(it, liveIdsOf(it)) }

    /**
     * 单事务整表：中途抛异常就全回滚，哈希也不写，下次开机重来。
     * 痕迹清理放在最后，一句 `deleteProgressOfPurged()` 按墓碑口径扫，本轮新退的和历史上遗留的一并收。
     */
    internal suspend fun apply(db: AppDatabase, rows: List<PurgeRow>): Stats {
        var hitRows = 0
        var videos = 0
        var lines = 0
        var pruned = 0
        db.withTransaction {
            val now = System.currentTimeMillis()
            val lookup: (PurgeRow) -> List<Long> = { row ->
                db.videoDao().getActiveIdsByTitleYear(row.title, row.year)
            }
            for (target in selectTargets(rows, lookup)) {
                if (!target.hit) continue
                hitRows++
                for (id in target.ids) {
                    lines += db.playLineDao().softDeleteAllForVideo(id, now)
                    videos += db.videoDao().markTombstone(id, now)
                }
            }
            pruned = db.progressDao().deleteProgressOfPurged()
        }
        return Stats(rows.size, hitRows, videos, lines, pruned)
    }
}
```

`CatalogMigrations.kt` 的 `ALL` 里插一条，紧跟「红线清退」（顺序即执行顺序：复查清退要在
红线清退之后，否则同一部片子被两处同时改，红线侧的墓碑回滚会认领到本轮刚软删的线路）：

```kotlin
        Entry("红线清退", RedLinePurgeMigration::runIfNeeded, RedLinePurgeMigration::resetMarker),
        Entry("复查清退", ReviewPurgeMigration::runIfNeeded, ReviewPurgeMigration::resetMarker),
        Entry("分类校正", CategoryFixMigration::runIfNeeded, CategoryFixMigration::resetMarker),
```

`ServiceLocator` 与 `LibraryBackup` 不用改：两侧都是 `CatalogMigrations.ALL.forEach`，
条数从清单派生——这正是 T6（开机迁移清单单一来源）当初留的口子。

- [ ] **Step 3b: `ReviewMain` 加 `--derive-table` 分支**

派生表的第一版不能在窗口里才生成：窗口要求有设备、有 root，而这张表只读台账。
给入口加一条不连设备的分支，插在 preflight 之前：

```kotlin
fun main(args: Array<String>) {
    val root = File(System.getProperty("user.dir")).absoluteFile
    fun at(rel: String) = File(root, rel)

    if (args.contains("--derive-table")) {
        deriveTableOnly(::at)
        return
    }
    // …以下与 Task 4 Step 3c 相同：preflight → 拉库 → 建队 → 起窗口
}

/**
 * 只从台账重派生表，不连设备、不起窗口（spec §7.1「派生而非追加」）。
 *
 * 存在的理由有两个：首轮落盘，以及「只改了 labels.tsv、不想为了一张表去连模拟器」。
 * 它写的和窗口每次裁决后写的是同一个 `derive`，所以两条路永远不会推出两张表。
 */
internal fun deriveTableOnly(at: (String) -> File) {
    val negatives = ReviewLedger.negativesOf(
        ReviewLedger.parse(at(ReviewLedger.PATH).readText(Charsets.UTF_8))
    )
    val text = ReviewPurgeTable.derive(negatives)
    ReviewIo.atomicReplace(at(ReviewPurgeTable.PATH), text)
    val rows = text.split("\n").size - 2
    println("derive-table neg=${negatives.size} rows=$rows out=${ReviewPurgeTable.PATH}")
}
```

> `deriveTableOnly` 是 `internal` 顶层函数，因此可测；Task 5 的两条 trainer 测试之外，
> 不再为它单写用例（它唯一的副作用就是调那两个纯函数 + 一次原子写）。

- [ ] **Step 3c: 验证 GREEN（app 侧）**

Run: `bash ./gradlew --offline :app:testReleaseUnitTest --tests "com.redtv.tv.core.data.ReviewPurgeMigrationTest" --tests "com.redtv.tv.core.data.CatalogMigrationsTest"`
Expected: PASS，`failures=0 errors=0`。`CatalogMigrationsTest` 的六条断言全绿，
证明注册与 marker 两侧同源。

- [ ] **Step 3d: 首轮派生并验证 GREEN（trainer 侧）**

Run: `bash ./gradlew --offline :tools:trainer:review --args="--derive-table"`
Expected: 终端一行 `derive-table neg=165 rows=165 out=app/src/main/assets/review_purges.tsv`
（条数以实盘为准，spec §10.2 记的是 165 个不同键 / 165 条负裁决；`neg` 与 `rows` 差多少就说明折叠掉几条重键，
差值必须解释得了，别放过）。
Run: `bash ./gradlew --offline :tools:trainer:test --tests "com.redtv.tv.trainer.ReviewPurgeTableAssetTest"`
Expected: PASS，三条全绿。
再跑 `bash ./gradlew --offline :tools:trainer:test` 全模块确认 Task 1–4 仍全绿。
`ls -l app/src/main/assets/` 只应多出 `review_purges.tsv` 一个文件，不许留下 `.tmp`/`.bak`。

- [ ] **Step 4: 变异取证（每条都要变红，证明测试有牙）**

| # | 变异 | 必须变红的用例 |
|---|---|---|
| 1 | `parse` 里 `c.size == 2` 改成 `>= 2` | `列数不对的坏行带行号当场抛` |
| 2 | `year` 的 `ifBlank { null }` 改成 `ifBlank { "" }` | `空年份读成 null 而不是空串`（且 SQL 侧 `IS` 语义失效） |
| 3 | `sha256` 换成对文本长度取哈希 | `sha256 与已知向量一致` + `篡改一个字节哈希就变` |
| 4 | `selectTargets` 里 `rows.map` 改成 `rows.filter { liveIdsOf(it).isNotEmpty() }.map` | `未命中行算未命中而不是跳过` |
| 5 | `apply` 里 `markTombstone(id, now)` 改成 `markTombstone(id, System.currentTimeMillis())` | `apply 用同一个 now 软删线路并打墓碑…` |
| 6 | 把 `putString(KEY_APPLIED, current)` 挪到 `apply` 之前 | `哈希只在事务成功之后写回` |
| 7 | `ASSET_NAME` 改成 `review_purge.tsv` | `app 侧表名与 trainer 侧派生路径指向同一个文件` |
| 8 | `CatalogMigrations.ALL` 里删掉那条 Entry | `CatalogMigrationsTest` 两条计数断言 |
| 9 | 手工往 `review_purges.tsv` 里加一行已判不留且预置库里还活着的键 | `派生表里每一条在预置库都不是活行`（验完必须删掉并 `--derive-table` 重派生） |

每条改完立刻还原，还原后重跑 Step 3c/3d 的两条聚焦命令，确认回到全绿；
第 9 条额外核对 `review_purges.tsv` 的 md5 与变异前一致（`ReviewPurgeTableAssetTest` 第一条就是逐字节比对）。

### 落地时对计划的修正（Task 5 段代码块已就地改正 1 处：`apply` 里的 `val lookup: (PurgeRow) -> List<Long>` 装不下 suspend DAO，改事务内 `rows.associateWith` 取齐；其余各条按本表登记）

13. **`lookup` 这个函数类型装不进 suspend DAO（编译红）**：计划写
    `val lookup: (PurgeRow) -> List<Long> = { row -> db.videoDao().getActiveIdsByTitleYear(row.title, row.year) }`，
    但 `getActiveIdsByTitleYear` 是 `suspend`，不能赋给普通函数类型（`Suspension functions can be called only within coroutine body`）。
    落地改：在 `db.withTransaction {}` 里 `rows.associateWith { db.videoDao().getActiveIdsByTitleYear(it.title, it.year) }`
    取齐，再交给非 suspend 的 `selectTargets(rows) { liveIds.getValue(it) }`——`selectTargets` 保持纯函数，测试才能不进协程直接调。
14. **顺序守卫被 KDoc 里的同名引用误伤**：`apply 用同一个 now…` 用 `s.indexOf("deleteProgressOfPurged()")`
    判「痕迹清理排在整表之后」，而 `apply` 的 KDoc 先引用了同一句 → 该位置恒在 `markTombstone` 之前，用例假红。
    落地改 `s.lastIndexOf(...)` 并注释说明注释不参与顺序判据；M5 仍能把它打红。
15. **asset-only 变异必须 `--rerun-tasks`**：只改 `review_purges.tsv` 时它不算 Gradle 任务输入，`ReviewPurgeTableAssetTest`
    会被判 UP-TO-DATE（先删 `build/test-results` 也没用）；app 侧 `:app:testReleaseUnitTest` 还会 `FROM-CACHE` 回填旧 XML。
    第 9 条第一次就报过假绿（3/3 通过、674ms）。落地：变异轮与还原轮一律加 `--rerun-tasks`，并核对 XML 的 mtime 与
    `<failure>` 内容，读数只认 `tests=` / `failures=` / `errors=`。

**变异取证（9 条，每条先备份、跑完还原、`md5sum` 对齐基线）**：

| # | 变异 | 实测变红的用例 |
|---|---|---|
| M1 | `c.size == 2` → `>= 2` | `列数不对的坏行带行号当场抛`（1/20 failed） |
| M2 | `ifBlank { null }` → `ifBlank { "" }` | `空年份读成 null 而不是空串`（1/15） |
| M3 | `sha256` → `bytes.size.toString()` | `sha256 与已知向量一致` + `篡改一个字节哈希就变…`（2/15） |
| M4 | `rows.map` → 先 `filter` 掉未命中再 `map` | `未命中行算未命中而不是跳过`（1/15） |
| M5 | `markTombstone(id, now)` → `System.currentTimeMillis()` | `apply 用同一个 now 软删线路并打墓碑，循环后清观看痕迹`（1/15） |
| M6 | `putString(KEY_APPLIED, current)` 挪到 `apply` 之前 | `哈希只在事务成功之后写回`（1/15） |
| M7 | `ASSET_NAME` → `review_purge.tsv` | `app 侧表名与 trainer 侧派生路径指向同一个文件`（1/15） |
| M8 | 删 `CatalogMigrations.ALL` 里的复查清退 Entry | `清单恰好六条且标签顺序固定` + `每条 run 与 reset 同源`（2/20） |
| M9 | 手工追加活键 `血色玫瑰\t2007` | `派生表里每一条在预置库都不是活行` + `盘上的派生表逐字节等于台账推出的表`（2/3，需 `--rerun-tasks`） |

还原态：app 侧聚焦 **20 tests / 0 failures / 0 errors**（`ReviewPurgeMigrationTest` 15 + `CatalogMigrationsTest` 5，`--rerun-tasks` 实跑）；
trainer 聚焦 **3 / 0 / 0**；trainer 全模块 **201 / 0 / 0**（198 + 3）。
首轮派生：`derive-table neg=165 rows=165`（折叠 0 条重键），`app/src/main/assets/review_purges.tsv` 166 行（表头 + 165 数据行），
md5 `1a24e09cebab4177d67b2c6eb149a059`；M9 还原后重跑 `--derive-table` 得到同一 md5（投影幂等），
`app/src/main/assets/` 只多出这一个文件，无 `.tmp` / `.bak`。

- [ ] **Step 5: 请示提交**

报「Task 5 设备侧生效完成：app 侧 N 条 + trainer 侧 M 条全绿、9 条变异逐条变红、首轮派生表已落盘
（K 条）。**设备生效未取证**——spec §10.4：必须装含新 TSV 的包并冷启一次才算落地，放到下一次装机轮按
『版本×机型×轮次×落地数』另报。是否提交」。

---

### Task 6: 重训 + 回测 + 回退（`Retrain.kt` 与窗口「重训 + 回测」按钮）

**覆盖 spec：** §11.1（四条前置）、§11.2（工具只调进程、读报告、判门槛）、§11.3（四道门槛 + 两个边界）、
§11.4（按「磁盘是否被改写」决定回退，不信退出码）、§11.5（四块报告 + 12 列历史行）、§11.6（准确率读数）、
§13.1 #5（回退判据：post-gate 失败后三件工件 md5 与训练前逐一相等）、§12.1 第 3～4 步。

**Files:**

- Create: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Retrain.kt`
- Create: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/RetrainTest.kt`
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainMain.kt`——`private const val PATH_REPORT` 改
  `internal const val PATH_REPORT`（`Retrain` 要读同一份报告，抄第二遍路径就会有两处真相）
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewSession.kt`——`Panel` 加 `retrainReady`
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewPage.kt`——`panel()` 尾部加「重训 + 回测」表单
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewServer.kt`——构造加 `retrain` 注入 + `/retrain` 路由
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewMain.kt`——`gateGreen` 从历史表读、
  把 `Retrain.Session` 接进 server（scratch 根沿用 Task 4 的 `java.io.tmpdir/mod1-review`，与 spec §11.4 的字面
  `C:/tmp` 差在盘符，理由见 Step 4 第 6 条）
- Create（生成件，由工具落盘，D12）：`docs/superpowers/specs/evidence/2026-10-26-review-loop/retrain_history.tsv`
- **不改** `tools/trainer/build.gradle.kts`：编译白名单已含 `com/redtv/tv/trainer/**`，`train` 任务已存在。

**先钉死四条口径（实现者不得改判，spec 没写死、这里写死的部分）：**

1. **历史行只在「四门全绿且新工件留在盘上」那一次追加**；被回退的那次不写行。理由：回退后盘上的模型仍是上一次
   全绿的产物，「最近一次回测绿」必须描述**现在这块盘**，不是描述一次失败的尝试。失败那次的证据在备份目录里的
   `train.log` / `app-gates.log`，红条也会贴日志尾部。
2. **`gateGreen` 的判据是纯函数**：末行 `model_md5` 等于盘上模型当前 md5，**且**末行 `unabsorbed == 0`。
   前半个条件防的是「模型被手改/被别的分支覆盖，台账表还在说绿」——历史行与盘上的东西必须互相对得上，
   否则那一行只是历史。表头对不上、没有数据行、末行列数不对都算红。
3. **「可以收工」比「可以重训」多一个条件**：收工要 `gateGreen`（spec §12.1 第 4 步四件同显），重训不要
   （`retrainReady` 只看前置四条）。不加这条的话第一次重训永远点不动，闭环自己把自己锁死。
4. **子构建带 `--no-daemon`**：spec §11.4 要「超时强杀整个进程树」。带 daemon 时真正在写盘的是 daemon，
   它不在我们的进程树里，`taskkill /T` 杀不掉——`--no-daemon` 让构建就跑在子 JVM 里，杀掉子进程等于杀掉构建。
   代价是每次重训冷启动一次 JVM（分钟级，工具是开发期用的，不换这个便宜）。

**接口（`object Retrain`，全部 `internal` 可见以便 JVM 单测走到）：**

- `PATH_HISTORY = "docs/superpowers/specs/evidence/2026-10-26-review-loop/retrain_history.tsv"`
- `COLUMNS` / `HEADER`（spec §11.5 那 12 列，逐字顺序）
- `ARTIFACTS = listOf(PATH_MODEL, TrainingCorpus.PATH_OUT, PATH_REPORT)`
- `LINE_090 = ScoreLibrary.DEFAULT_THRESHOLD`、`LINE_075 = ReviewQueue.LINE`、`TIMEOUT_MIN = 10L`
- `TRAIN_TASKS` / `GATE_TASKS`（spec §11.2 两条命令的参数化形态）
- `enum class Gate { NONE, TRAIN, READOUT, APP_TESTS, ABSORPTION }`（带 `label`，红条直接印）
- `data class Readout(pos, neg, features, bytes, md5)` / `Textbook(pos, neg1, neg2)`
- `data class HoldoutRow(threshold, killPos, caught)`
- `data class Deltas(suspectsOld, suspectsNew, entered, leftByModel, leftByVerdict, controlOld, controlNew)`
- `data class Run(code, log, timedOut)` + `Run.ok`
- `data class Result(stamp, backupDir, gate, rolledBack, logTail, md5Before, md5Now, readout, textbookBefore,
  textbookAfter, killPos, safeLine, absorption, deltas, batchRejects, trainCalls, gateCalls)` + `Result.kept`
  （`trainCalls`/`gateCalls` 是给单测看的计数器：「train 没跑起来就绝不点到出包门」这条只能靠计数证明）
- 纯函数：`parseTrainStdout` / `textbookCounts` / `holdoutRows` / `killAt` / `bestSafeLine` / `previousDiff` /
  `crossCheck` / `compare` / `suspectsAt` / `controlHitAt` / `historyRow` / `appendHistory` / `lastRow` /
  `gateGreen(historyText, currentModelMd5)` / `needsRollback` / `snapshot` / `stampToDir` / `command` / `logTail` / `html`
- 出盘函数：`exec(cmd, cwd, logFile, timeoutMin, isWindows): Run` / `killTree` / `class Session(...) { fun retrain(...) }`

---

- [ ] **Step 1: 写失败测试**

`tools/trainer/src/test/kotlin/com/redtv/tv/trainer/RetrainTest.kt`（前半：读数与口径，全部纯函数）：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File

/**
 * 重训链路的读数、门槛与回退判据（spec §11 / §13.1 #5）。
 *
 * 全部按「报告与 stdout 是两条独立来源」来验：任何一处读不出正确数字，宁可当场抛，
 * 也不许给默认值——这张表是要拿去判断模型有没有变好的。
 */
class RetrainTest {

    private val goodStdout = """
        textbook=含层② pos=871 neg=210 features=1500
        model=app/src/main/assets/filter_model.txt bytes=46011 md5=9c2b178b06425d4f10a924eb8eeae58e
        corpus=app/src/test/resources/mod1_corpus.tsv
        keep-veto keeps=29 purgeHits=0
        report=docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md
    """.trimIndent()

    /** 与盘上真报告的列式一一对齐的最小样张（表头文字也照抄，改动表格要在这里先红） */
    private val report = """
        # MOD-1 回测报告

        ## 1. 教材规模

        | 侧 | 层 | 条数（折叠后）| 折进来的原始裁决行 |
        |---|---|---|---|
        | 正 | 预置库活条目 | 871 | 879 |
        | 负 | ① 内容非红 | 178 | 186 |
        | 负 | ② 红而用户不收 | 32 | 34 |

        ## 4. 留出集表现（模型没见过留出条目）

        | 阈值 | 误杀留出正样本 | 拦下留出负样本 |
        |---|---|---|
        | 0.50 | 174 | 41/41 |
        | 0.90 | 19 | 14/41 |
        | 1.00 | 0 | 0/41 |

        ## 5. 权重最高的 20 个片段
    """.trimIndent()

    @Test
    fun `stdout 五项读数缺一不可`() {
        val r = Retrain.parseTrainStdout(goodStdout)
        assertEquals(871, r.pos)
        assertEquals(210, r.neg)
        assertEquals(1500, r.features)
        assertEquals(46011, r.bytes)
        assertEquals("9c2b178b06425d4f10a924eb8eeae58e", r.md5)
    }

    @Test
    fun `stdout 少 features 就停住并且点名是哪个字段`() {
        val e = assertThrows(IllegalArgumentException::class.java) {
            Retrain.parseTrainStdout("textbook=含层② pos=871 neg=210\nmodel= x bytes=1 md5=00000000000000000000000000000000\n")
        }
        assertTrue("报错要点名缺的字段：${e.message}", e.message!!.contains("features"))
    }

    @Test
    fun `md5 只认 32 位小写十六进制`() {
        val e = assertThrows(IllegalArgumentException::class.java) {
            Retrain.parseTrainStdout(
                "textbook=含层② pos=1 neg=1 features=1\nmodel=m bytes=1 md5=XYZ\n"
            )
        }
        assertTrue(e.message!!.contains("md5"))
    }

    @Test
    fun `教材三档从报告 §1 取，stdout 只给合计`() {
        val t = Retrain.textbookCounts(report)
        assertEquals(871, t.pos)
        assertEquals(178, t.neg1)
        assertEquals(32, t.neg2)
        // stdout 的 neg 是层①+层②：这条等式是两份来源唯一的交叉点
        assertEquals(Retrain.parseTrainStdout(goodStdout).neg, t.neg1 + t.neg2)
    }

    @Test
    fun `报告 §1 少了层② 那行要停住`() {
        val cut = report.replace("| 负 | ② 红而用户不收 | 32 | 34 |\n", "")
        val e = assertThrows(IllegalArgumentException::class.java) { Retrain.textbookCounts(cut) }
        assertTrue("报错要指名是哪一档读不出：${e.message}", e.message!!.contains("②"))
    }

    @Test
    fun `留出集按阈值取数，1.00 那行的误杀为 0`() {
        val rows = Retrain.holdoutRows(report)
        assertEquals(3, rows.size)
        assertEquals(19, Retrain.killAt(rows, "0.90"))
        assertEquals(0, Retrain.killAt(rows, "1.00"))
        assertEquals("14/41", rows.first { it.threshold == "0.90" }.caught)
    }

    @Test
    fun `没有 0.90 那行时报错而不是回 0`() {
        val cut = report.replace("| 0.90 | 19 | 14/41 |\n", "")
        val e = assertThrows(IllegalArgumentException::class.java) { Retrain.killAt(Retrain.holdoutRows(cut), "0.90") }
        assertTrue(e.message!!.contains("0.90"))
    }

    @Test
    fun `§4 小节整段不见也要停住`() {
        val e = assertThrows(IllegalArgumentException::class.java) { Retrain.holdoutRows("## 1. 教材规模\n") }
        assertTrue(e.message!!.contains("§4"))
    }

    @Test
    fun `§4 列序变了不许按第 2 格硬取`() {
        val shuffled = report.replace("| 0.90 | 19 | 14/41 |", "| 0.90 | 14/41 | 19 |")
        val e = assertThrows(IllegalArgumentException::class.java) { Retrain.holdoutRows(shuffled) }
        assertTrue(e.message!!.contains("第 2 格"))
    }

    @Test
    fun `留出集里误杀为 0 的最高阈值取 1.00`() {
        assertEquals(1.0, Retrain.bestSafeLine(Retrain.holdoutRows(report))!!, 1e-9)
        val noSafe = report.replace("| 1.00 | 0 |", "| 1.00 | 1 |")
        assertNull(Retrain.bestSafeLine(Retrain.holdoutRows(noSafe)))
    }

    @Test
    fun `stdout 与报告对不上时点名是哪一项`() {
        val e = assertThrows(IllegalArgumentException::class.java) {
            Retrain.crossCheck(Retrain.Readout(880, 210, 1500, 46011, "0".repeat(32)), Retrain.textbookCounts(report))
        }
        assertTrue("报错要点名 pos：${e.message}", e.message!!.startsWith("pos"))
        val e2 = assertThrows(IllegalArgumentException::class.java) {
            Retrain.crossCheck(Retrain.Readout(871, 211, 1500, 46011, "0".repeat(32)), Retrain.textbookCounts(report))
        }
        assertTrue("报错要点名 neg：${e2.message}", e2.message!!.startsWith("neg"))
    }

    @Test
    fun `上一版差异原样摘录不重算`() {
        val md = report + "\n\n## 7. 模型文件\n\n- 与上一版差异：旧 md5 `abc`，新增 3 片，移除 1 片，阈值 1.01 → 1.01\n"
        assertEquals(
            "- 与上一版差异：旧 md5 `abc`，新增 3 片，移除 1 片，阈值 1.01 → 1.01",
            Retrain.previousDiff(md)
        )
        assertNull(Retrain.previousDiff(report))
    }

    @Test
    fun `历史行是 spec §11.5 的 12 列且顺序逐字对齐`() {
        assertEquals(
            listOf(
                "time", "model_md5", "model_bytes", "features", "pos", "neg1", "neg2",
                "batch_rejects", "unabsorbed", "holdout_killpos_at_090",
                "suspects_at_090", "control_hit_at_090"
            ),
            Retrain.COLUMNS
        )
        val row = Retrain.historyRow(
            stamp = "2026-10-26T21:30", md5 = "9c2b178b06425d4f10a924eb8eeae58e", bytes = 46011, features = 1500,
            textbook = Retrain.Textbook(865, 182, 34), batchRejects = 6, unabsorbed = 0,
            killPos = 19, suspects = 44, controlHit = 194
        )
        val cells = row.split("\t")
        assertEquals(12, cells.size)
        assertEquals(Retrain.COLUMNS.joinToString("\t"), Retrain.HEADER)
        assertEquals("2026-10-26T21:30", cells[0])
        assertEquals("9c2b178b06425d4f10a924eb8eeae58e", cells[1])
        assertEquals("865", cells[4])
        assertEquals("6", cells[7])
        assertEquals("0", cells[8])
        assertEquals("19", cells[9])
        assertEquals("44", cells[10])
        assertEquals("194", cells[11])
    }

    @Test
    fun `历史行里不许有制表符和换行`() {
        assertThrows(IllegalArgumentException::class.java) {
            Retrain.historyRow(
                stamp = "2026-10-26T21:30", md5 = "a\nb", bytes = 1, features = 1,
                textbook = Retrain.Textbook(1, 1, 1), batchRejects = 0, unabsorbed = 0,
                killPos = 0, suspects = 0, controlHit = 0
            )
        }
    }

    @Test
    fun `盘上还没有历史时补表头`() {
        val out = Retrain.appendHistory(null, "row1")
        assertEquals(Retrain.HEADER + "\nrow1\n", out)
    }

    @Test
    fun `已有表头时只追加，旧行一个字节都不动`() {
        val first = Retrain.appendHistory(null, "row1")
        val second = Retrain.appendHistory(first, "row2")
        assertTrue("追加不能重写已有内容：$second", second.startsWith(first))
        assertEquals(Retrain.HEADER + "\nrow1\nrow2\n", second)
    }

    @Test
    fun `表头对不上就拒绝追加`() {
        val e = assertThrows(IllegalArgumentException::class.java) {
            Retrain.appendHistory("time\tmodel_md5\nx\ty\n", "row")
        }
        assertTrue(e.message!!.contains("表头"))
    }

    @Test
    fun `末行 md5 必须等于盘上模型，未吸收必须为 0`() {
        val m = "9c2b178b06425d4f10a924eb8eeae58e"
        val green = Retrain.appendHistory(
            null, Retrain.historyRow("2026-10-26T21:30", m, 46011, 1500, Retrain.Textbook(865, 182, 34), 6, 0, 19, 44, 194)
        )
        assertTrue(Retrain.gateGreen(green, m))
        assertFalse(Retrain.gateGreen(green, "0".repeat(32)))
        val red = Retrain.appendHistory(
            green, Retrain.historyRow("2026-10-26T22:00", "a".repeat(32), 46011, 1500, Retrain.Textbook(865, 182, 34), 6, 2, 19, 44, 194)
        )
        assertFalse(Retrain.gateGreen(red, "a".repeat(32)))
        assertFalse(Retrain.gateGreen("", m))
        assertFalse(Retrain.gateGreen(Retrain.HEADER + "\n", m))
        assertFalse(Retrain.gateGreen(Retrain.HEADER + "\n只有三列\n", m))
    }

    @Test
    fun `回退只看磁盘有没有被改写`() {
        assertTrue(Retrain.needsRollback(diskWritten = true, gatePassed = false))
        assertFalse(Retrain.needsRollback(diskWritten = true, gatePassed = true))
        assertFalse(Retrain.needsRollback(diskWritten = false, gatePassed = false))
        assertFalse(Retrain.needsRollback(diskWritten = false, gatePassed = true))
    }

    @Test
    fun `命令两平台都带 offline no-daemon plain 与独立缓存目录`() {
        val win = Retrain.command(isWindows = true, cacheDir = "C:/tmp/review-cache", tasks = Retrain.TRAIN_TASKS)
        assertEquals(listOf("cmd.exe", "/c", "gradlew.bat"), win.subList(0, 3))
        val nix = Retrain.command(isWindows = false, cacheDir = "/tmp/review-cache", tasks = Retrain.GATE_TASKS)
        assertEquals(listOf("./gradlew"), nix.subList(0, 1))
        for (c in listOf(win to "C:/tmp/review-cache", nix to "/tmp/review-cache")) {
            val (list, cache) = c
            assertTrue("必须离线跑：$list", list.contains("--offline"))
            assertTrue("必须 no-daemon，否则超时杀不掉真正的构建：$list", list.contains("--no-daemon"))
            assertTrue("日志要纯文本，红条才能贴给人看：$list", list.contains("--console=plain"))
            assertEquals(cache, list[list.indexOf("--project-cache-dir") + 1])
        }
        assertEquals(":tools:trainer:train", win.last())
        assertEquals("com.redtv.tv.core.spider.FilterModelRulingBatchTest", nix.last())
    }

    @Test
    fun `时间戳里的冒号不能带进目录名`() {
        assertEquals("2026-10-26T21-30", Retrain.stampToDir("2026-10-26T21:30"))
    }

    @Test
    fun `日志尾部取末 20 行且保持原顺序`() {
        val text = (1..40).joinToString("\n")
        val tail = Retrain.logTail(text, lines = 20)
        assertEquals(20, tail.lines().size)
        assertEquals("21", tail.lines().first())
        assertEquals("40", tail.lines().last())
        assertEquals("", Retrain.logTail("", lines = 20))
    }
}
```

后半（对照、流程与真实表结构）追加在同一个类里：

```kotlin
    /** 打分对照：同一份快照、两个模型（spec §11.5 第 4 块） */
    @Test
    fun `因本轮清退出队的不算模型功劳`() {
        val before = FilterModel(mapOf("总裁" to 9.0), FilterModel.DISABLED_THRESHOLD)
        val after = FilterModel(emptyMap(), FilterModel.DISABLED_THRESHOLD)
        val rows = listOf(row("总裁爱上我"), row("霸道总裁"), row("志愿军"), row("征途", live = false))
        val d = Retrain.compare(before, after, rows, setOf(mergeKey("霸道总裁", "2020")))
        assertEquals(2, d.suspectsOld)
        assertEquals(0, d.suspectsNew)
        assertEquals(emptyList<String>(), d.entered)
        assertEquals(listOf(mergeKey("总裁爱上我", "2020")), d.leftByModel)
        assertEquals(listOf(mergeKey("霸道总裁", "2020")), d.leftByVerdict)
        assertEquals(0, d.controlOld)
    }

    @Test
    fun `存疑与墓碑对照按活死分侧计数`() {
        val m = FilterModel(mapOf("总裁" to 9.0), FilterModel.DISABLED_THRESHOLD)
        val rows = listOf(row("总裁爱上我"), row("志愿军"), row("旧总裁", live = false))
        assertEquals(1, Retrain.suspectsAt(m, rows, Retrain.LINE_090))
        assertEquals(1, Retrain.controlHitAt(m, rows, Retrain.LINE_090))
    }

    @Test
    fun `盘上真实报告的表结构还能读`() {
        val f = File(PATH_REPORT)
        assertTrue("回测报告不在盘上：$PATH_REPORT", f.isFile)
        val md = f.readText(Charsets.UTF_8)
        val t = Retrain.textbookCounts(md)
        val rows = Retrain.holdoutRows(md)
        assertTrue(t.pos > 0 && t.neg1 > 0)
        // 阈值越高误杀只会更少：这条单调性坏了说明表格列序变了
        assertTrue(Retrain.killAt(rows, "0.90") >= Retrain.killAt(rows, "1.00"))
    }
```

`row(...)` 是测试内私有构造器，放在类末尾：

```kotlin
    private fun row(title: String, live: Boolean = true) = VideoRow(
        id = "asset:1",
        title = title,
        year = "2020",
        category = "",
        typeName = "",
        sourceName = "",
        description = "",
        episodeCount = 1,
        lineCount = 1,
        createTime = 1L,
        live = live,
        fromDevice = false
    )
```

流程用例（同一个类里，紧跟在 `row(...)` 之后）——假 `runCmd`、真文件系统，落点全部在临时目录：

```kotlin
    // ---- 流程：gradle 是假的，文件系统与判定是真的 ------------------------------

    private val tempDirs = mutableListOf<File>()

    private fun tempDir(tag: String): File =
        File(System.getProperty("java.io.tmpdir"), "redtv-retrain-$tag-${System.nanoTime()}").apply {
            assertTrue("建不起临时目录：$path", mkdirs())
            tempDirs += this
        }

    @After
    fun cleanUp() {
        tempDirs.forEach { runCatching { it.deleteRecursively() } }
        tempDirs.clear()
    }

    private fun writeAt(root: File, rel: String, text: String): File =
        File(root, rel).apply {
            parentFile.mkdirs()
            writeText(text, Charsets.UTF_8)
        }

    /** 训练后的报告样张：正样本因本轮清退少了 6 条，层① 多 4 条、层② 多 2 条（合计 +6，与 stdout 的 neg 对得上） */
    private val reportAfter = report
        .replace("| 正 | 预置库活条目 | 871 | 879 |", "| 正 | 预置库活条目 | 865 | 873 |")
        .replace("| 负 | ① 内容非红 | 178 | 186 |", "| 负 | ① 内容非红 | 182 | 190 |")
        .replace("| 负 | ② 红而用户不收 | 32 | 34 |", "| 负 | ② 红而用户不收 | 34 | 36 |") +
        "\n\n## 7. 模型文件\n\n- 与上一版差异：旧 md5 `x`，新增 4 片，移除 1 片，阈值 1.01 → 1.01\n"

    private val newModelBytes = "NEW-MODEL".toByteArray(Charsets.UTF_8)

    /**
     * 假的 gradle 调用。`train` 那条按开关改写三件工件，并在 stdout 里报出**真算出来的** md5——
     * 「stdout 读数 == 盘上文件」这条交叉校验在单测里也必须是真的，否则它就只是摆设。
     */
    private class FakeGradle(
        private val root: File,
        val writesArtifacts: Boolean = true,
        val trainExit: Int = 0,
        val gateExit: Int = 0
    ) {
        var trainCalls = 0
        var gateCalls = 0

        fun run(cmd: List<String>, logFile: File): Run {
            val train = cmd.contains(Retrain.TRAIN_TASKS.single())
            if (train) trainCalls++ else gateCalls++
            if (train && writesArtifacts && trainExit == 0) {
                writeAt(root, PATH_MODEL, String(newModelBytes, Charsets.UTF_8))
                writeAt(root, TrainingCorpus.PATH_OUT, "NEW-CORPUS")
                writeAt(root, PATH_REPORT, reportAfter)
            }
            val body = if (train) {
                "textbook=含层② pos=865 neg=216 features=1500\n" +
                    "model=$PATH_MODEL bytes=${newModelBytes.size} md5=${md5(newModelBytes)}\n" +
                    "corpus=${TrainingCorpus.PATH_OUT}\nkeep-veto keeps=29 purgeHits=0\nreport=$PATH_REPORT\n"
            } else {
                if (gateExit == 0) "> Task :app:testReleaseUnitTest\nBUILD SUCCESSFUL in 12s\n"
                else "> Task :app:testReleaseUnitTest\nFilterModelShippedTest FAILED\nBUILD FAILED in 12s\n"
            }
            logFile.parentFile.mkdirs()
            logFile.writeText(body, Charsets.UTF_8)
            return Run(if (train) trainExit else gateExit, body, false)
        }
    }

    private fun harness(
        root: File,
        fake: FakeGradle,
        parseModel: (String) -> FilterModel = { FilterModel(mapOf("总裁" to 9.0), FilterModel.DISABLED_THRESHOLD) }
    ) = Retrain.Session(
        root = root,
        cacheDir = File(root, "cache").apply { mkdirs() },
        logRoot = File(root, "logs").apply { mkdirs() },
        isWindows = false,
        runCmd = fake::run,
        now = { "2026-10-26T21:30" },
        parseModel = parseModel
    )

    private val beforeModel = FilterModel(emptyMap(), FilterModel.DISABLED_THRESHOLD)
    private val flowRows = listOf(row("总裁爱上我"), row("志愿军"), row("旧总裁", live = false))

    /** 全绿的批次：一条有特征且被新模型认下、一条留、一条形态退（不进分母） */
    private val batchGreen = listOf(
        VerdictRow("总裁爱上我", "2020", Verdict.NOTRED),
        VerdictRow("志愿军", "2020", Verdict.KEEP),
        VerdictRow("某种形态", "2020", Verdict.FORM_REJECT)
    )

    /**
     * 有片段、但新模型一片权重都没学到（score 恒 0.5）的批次：门槛④ 必须红。
     * 题名刻意避开 `harness` 默认新模型里的「总裁」——用了它这道闸就会真的吸收掉，红条用例变成假绿。
     */
    private val batchRed = listOf(VerdictRow("血色长桥", "2020", Verdict.NOTRED))

    @Test
    fun `出包门红则三件工件与训练前逐一相等`() {
        val root = repoRoot()
        val pre = Retrain.snapshot(root)
        val r = harness(root, FakeGradle(root, gateExit = 1)).retrain(beforeModel, flowRows, batchGreen)
        assertEquals(Retrain.Gate.APP_TESTS, r.gate)
        assertTrue("门槛②③ 失败必须回退", r.rolledBack)
        assertEquals("出包门红的时候不许留下新模型", "OLD-MODEL", File(root, PATH_MODEL).readText(Charsets.UTF_8))
        assertEquals("OLD-CORPUS", File(root, TrainingCorpus.PATH_OUT).readText(Charsets.UTF_8))
        assertEquals(report, File(root, PATH_REPORT).readText(Charsets.UTF_8))
        assertEquals(pre, Retrain.snapshot(root))
        assertFalse("被回退的那次不写历史行", File(root, Retrain.PATH_HISTORY).exists())
        assertTrue(r.backupDir, File(r.backupDir).isDirectory)
        assertTrue("红条要能贴出失败的门槛", Retrain.html(r).contains(Retrain.Gate.APP_TESTS.label))
        assertTrue("红条要贴日志尾部给人看", Retrain.html(r).contains("FilterModelShippedTest"))
    }

    @Test
    fun `吸收闸红时还原并且未吸收条目进红条`() {
        val root = repoRoot()
        val pre = Retrain.snapshot(root)
        val r = harness(root, FakeGradle(root)).retrain(beforeModel, flowRows, batchRed)
        assertEquals(Retrain.Gate.ABSORPTION, r.gate)
        assertEquals(1, r.absorption!!.unabsorbed.size)
        assertTrue(r.rolledBack)
        assertEquals(pre, Retrain.snapshot(root))
        val html = Retrain.html(r)
        assertTrue("未吸收清单要点名题名", html.contains("血色长桥"))
        assertTrue("要给出可原地重试的备份目录", html.contains(r.backupDir))
    }

    @Test
    fun `train 一个字节都没写时不回退也不写历史`() {
        val root = repoRoot()
        val pre = Retrain.snapshot(root)
        val r = harness(root, FakeGradle(root, writesArtifacts = false, trainExit = 1))
            .retrain(beforeModel, flowRows, batchGreen)
        assertEquals(Retrain.Gate.TRAIN, r.gate)
        assertFalse("磁盘没动就不需要回退（spec §11.4）", r.rolledBack)
        assertEquals(pre, Retrain.snapshot(root))
        assertFalse(File(root, Retrain.PATH_HISTORY).exists())
        assertEquals(1, r.trainCalls)
        assertEquals(0, r.gateCalls)
        assertTrue(Retrain.html(r).contains("磁盘没动过"))
    }

    @Test
    fun `退出码非零但磁盘被改写仍然按磁盘回退`() {
        val root = repoRoot()
        val pre = Retrain.snapshot(root)
        // writesArtifacts=true 且 trainExit=1：假 gradle 在退出码非零时不写工件，
        // 这里改用「先写成功、再由外层把退出码报成 1」的第三种开关组合
        val fake = FakeGradle(root, trainExit = 0)
        val forced = Retrain.Session(
            root = root,
            cacheDir = File(root, "cache").apply { mkdirs() },
            logRoot = File(root, "logs").apply { mkdirs() },
            isWindows = false,
            runCmd = { cmd, log -> fake.run(cmd, log).copy(code = 1) },
            now = { "2026-10-26T21:30" },
            parseModel = { FilterModel(mapOf("总裁" to 9.0), FilterModel.DISABLED_THRESHOLD) }
        )
        val r = forced.retrain(beforeModel, flowRows, batchGreen)
        assertEquals(Retrain.Gate.TRAIN, r.gate)
        assertTrue("不信退出码，信磁盘", r.rolledBack)
        assertEquals(pre, Retrain.snapshot(root))
        assertEquals(0, r.gateCalls)
    }

    @Test
    fun `四道门槛全绿时新工件留下且历史多一行`() {
        val root = repoRoot()
        val r = harness(root, FakeGradle(root)).retrain(beforeModel, flowRows, batchGreen)
        assertEquals(Retrain.Gate.NONE, r.gate)
        assertTrue(r.kept)
        assertEquals(1, r.trainCalls)
        assertEquals(1, r.gateCalls)
        assertEquals("NEW-MODEL", File(root, PATH_MODEL).readText(Charsets.UTF_8))
        val history = File(root, Retrain.PATH_HISTORY).readText(Charsets.UTF_8)
        val lines = history.trimEnd('\n').split('\n')
        assertEquals(2, lines.size)
        assertEquals(Retrain.HEADER, lines.first())
        val cells = lines[1].split('\t')
        assertEquals(r.readout!!.md5, cells[1])
        assertEquals(r.readout!!.md5, md5(File(root, PATH_MODEL).readBytes()))
        assertEquals("865", cells[4])
        assertEquals("2", cells[7])
        assertEquals("0", cells[8])
        assertEquals("19", cells[9])
        assertEquals(1, cells[10].toInt())
        assertEquals(1, cells[11].toInt())
        assertTrue(Retrain.gateGreen(history, r.readout!!.md5))
        assertEquals(871, r.textbookBefore!!.pos)
        assertEquals(865, r.textbookAfter!!.pos)
        assertEquals(listOf(mergeKey("总裁爱上我", "2020")), r.deltas!!.entered)
        assertEquals(1, r.deltas!!.controlNew)
    }

    @Test
    fun `第二次成功只往历史表追加一行`() {
        val root = repoRoot()
        val fake = FakeGradle(root)
        harness(root, fake).retrain(beforeModel, flowRows, batchGreen)
        val first = File(root, Retrain.PATH_HISTORY).readText(Charsets.UTF_8)
        harness(root, fake).retrain(beforeModel, flowRows, batchGreen)
        val second = File(root, Retrain.PATH_HISTORY).readText(Charsets.UTF_8)
        assertTrue("旧行一个字都不动：$second", second.startsWith(first))
        assertEquals(3, second.trimEnd('\n').split('\n').size)
    }

    @Test
    fun `备份目录名不带冒号且三件旧工件与两份日志都在`() {
        val root = repoRoot()
        val r = harness(root, FakeGradle(root, gateExit = 1)).retrain(beforeModel, flowRows, batchGreen)
        val dir = File(r.backupDir)
        assertEquals(File(root, "logs/pre-train-2026-10-26T21-30"), dir)
        listOf(PATH_MODEL, TrainingCorpus.PATH_OUT, PATH_REPORT).forEach { rel ->
            assertTrue("备份里要有 $rel", File(dir, rel).isFile)
        }
        assertTrue(File(dir, "train.log").isFile)
        assertTrue(File(dir, "app-gates.log").isFile)
    }

    @Test
    fun `读数解析失败按门槛失败处理并回退`() {
        val root = repoRoot()
        val pre = Retrain.snapshot(root)
        // train 退出 0、写了盘，但 stdout 里没有 features= —— 读数坏了不能往下走
        val broken = Retrain.Session(
            root = root,
            cacheDir = File(root, "cache").apply { mkdirs() },
            logRoot = File(root, "logs").apply { mkdirs() },
            isWindows = false,
            runCmd = { cmd, log ->
                val train = cmd.contains(Retrain.TRAIN_TASKS.single())
                if (train) {
                    writeAt(root, PATH_MODEL, "NEW-MODEL")
                    writeAt(root, TrainingCorpus.PATH_OUT, "NEW-CORPUS")
                    writeAt(root, PATH_REPORT, reportAfter)
                    Run(0, "textbook=含层② pos=865 neg=216\n", false)
                } else Run(0, "BUILD SUCCESSFUL\n", false)
            },
            now = { "2026-10-26T21:30" },
            parseModel = { FilterModel(mapOf("总裁" to 9.0), FilterModel.DISABLED_THRESHOLD) }
        )
        val r = broken.retrain(beforeModel, flowRows, batchGreen)
        assertEquals(Retrain.Gate.READOUT, r.gate)
        assertTrue(r.rolledBack)
        assertEquals(pre, Retrain.snapshot(root))
        assertFalse(File(root, Retrain.PATH_HISTORY).exists())
        assertTrue(Retrain.html(r).contains("features"))
    }
```

`ReviewSessionTest` 追加两条（spec §11.1 前三条前置；第 4 条要碰文件系统，归入口的 lambda 复查）：

```kotlin
    @Test
    fun `重训前置不收最近一次回测绿`() {
        val key = mergeKey("总裁的替身新娘", "2026")
        val ruled = "E\t1\t总裁的替身新娘\t2026\t未比\tnotred\tnote\t2026-10-25T09:00\n" +
            "E\t2\t血色长桥\t2026\t未比\tnotred\tnote\t2026-10-25T09:01\n"
        val table = ReviewPurgeTable.derive(
            listOf(TitleYearPair("血色长桥", "2026"), TitleYearPair("总裁的替身新娘", "2026"))
        )
        val h = Harness(
            three, ledgerText = ruled, tableText = table,
            assetLiveIn = emptySet(), deviceLiveIn = setOf(key), gateGreen = false
        )
        val p = h.session.panel()
        assertEquals(0, p.debt)
        assertFalse("回测红的时候不能收工", p.clear)
        assertTrue("但必须能重训，否则第一次永远点不动", p.retrainReady)
    }

    @Test
    fun `还有未裁卡片或欠账就不能重训`() {
        assertFalse(Harness(three).session.panel().retrainReady)
        val key = mergeKey("总裁的替身新娘", "2026")
        val h = Harness(
            emptyList(),
            ledgerText = "E\t1\t总裁的替身新娘\t2026\t未比\tnotred\tnote\t2026-10-25T09:00\n",
            tableText = ReviewPurgeTable.derive(listOf(TitleYearPair("总裁的替身新娘", "2026"))),
            assetLiveIn = setOf(key),
            deviceLiveIn = setOf(key)
        )
        assertEquals(1, h.session.panel().debt)
        assertFalse(h.session.panel().retrainReady)
    }
```

`ReviewPageTest` 追加两条（按钮要**一直在**，不满足时是禁用态——让人看得见自己差哪一条）：

> **为什么不是 `<form action="/retrain">`**：本页 CSP 是 `default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'`，
> `form-action` 缺省回落到 `default-src 'none'`，浏览器会直接拦掉原生表单提交。所以按钮走页面里已有的
> `post()` 助手（`script-src 'unsafe-inline'` 允许内联 `onclick`），断言也就断在 `post('/retrain','')` 这一段上。

```kotlin
    @Test
    fun `四个前置满足时面板给出可用的重训按钮`() {
        val html = ReviewPage.panel(
            Panel(
                suspects = 0, unruled = 0, debt = 0, pendingInstall = 3, effective = 21,
                assetLiveDevicePurged = 1, gateGreen = false, queueLeft = 0, clear = false
            )
        )
        assertTrue(html, html.contains("post('/retrain','')"))
        assertFalse("可以重训时不该带 disabled", html.contains("disabled"))
    }

    @Test
    fun `前置没满足时重训按钮是禁用态而不是消失`() {
        val html = ReviewPage.panel(
            Panel(
                suspects = 7, unruled = 7, debt = 2, pendingInstall = 3, effective = 21,
                assetLiveDevicePurged = 1, gateGreen = false, queueLeft = 7, clear = false
            )
        )
        assertTrue(html, html.contains("post('/retrain','')"))
        assertTrue(html.contains("disabled"))
    }
```

- [ ] **Step 2: 验证 RED**

先删旧结果，避免上一轮的 XML 冒充本轮读数：
`rm -rf tools/trainer/build/test-results/testDebugUnitTest tools/trainer/build/test-results/test 2>/dev/null`

Run: `bash ./gradlew --offline :tools:trainer:test --tests "com.redtv.tv.trainer.RetrainTest"`
Expected：编译失败 `Unresolved reference: Retrain`（`Retrain.kt` 还不存在）。**这就是 RED**，
`RetrainTest` 里那两条 `ReviewPageTest`/`ReviewSessionTest` 追加用例此时也还没落进文件，
它们在 Step 4 接线前一起补进去并**单独跑到红**（`retrainReady` 未定义、`ReviewPage.panel()` 里没有 `post('/retrain','')`）。
读数：贴 `e: file:...  Unresolved reference` 的行数，不许只说"红了"。

- [ ] **Step 3: 写实现 `Retrain.kt`**

`tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Retrain.kt`，全文：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * gradle 一次调用的结果。放在**顶层**而不是 `Retrain` 里：单测里的假 gradle 要直接构造它
 * （`Run(0, "…", false)`），套一层限定名只会让测试更啰嗦。
 */
internal data class Run(val code: Int, val log: String, val timedOut: Boolean) {
    val ok: Boolean get() = code == 0 && !timedOut
}

/**
 * 重训 + 回测 + 回退（spec §11）。工具不做任何统计：调 gradle、读报告、判门槛。
 *
 * 两条反直觉但写死的口径：
 * 1. **回退只看磁盘**（`needsRollback`）。退出码 0 但门槛没过要回退，退出码非零但一个字节没写
 *    就不回退——gradle 的退出码在超时/守护进程/配置失败这些场景里并不能描述盘上发生了什么。
 * 2. **历史行只在全绿那一次追加**。「最近一次回测绿」是描述现在这块盘的，被回退的尝试没资格写它。
 */
internal object Retrain {

    /** spec §11.5 的账本：一行 = 一次全绿的重训。生成件，人不手改（D12） */
    const val PATH_HISTORY = "docs/superpowers/specs/evidence/2026-10-26-review-loop/retrain_history.tsv"

    val COLUMNS = listOf(
        "time", "model_md5", "model_bytes", "features", "pos", "neg1", "neg2",
        "batch_rejects", "unabsorbed", "holdout_killpos_at_090",
        "suspects_at_090", "control_hit_at_090"
    )
    val HEADER: String = COLUMNS.joinToString("\t")

    /** 回退只恢复这三件；labels / asset / 派生表是人的裁决，工具不动（spec §11.4） */
    val ARTIFACTS = listOf(PATH_MODEL, TrainingCorpus.PATH_OUT, PATH_REPORT)

    const val LINE_090 = ScoreLibrary.DEFAULT_THRESHOLD
    const val LINE_075 = ReviewQueue.LINE

    /** spec §11.4：超时就强杀整个进程树，不给"再等等"的余地 */
    const val TIMEOUT_MIN = 10L

    val TRAIN_TASKS = listOf(":tools:trainer:train")
    val GATE_TASKS = listOf(
        ":app:testReleaseUnitTest",
        "--tests", "com.redtv.tv.core.spider.FilterModelShippedTest",
        "--tests", "com.redtv.tv.core.spider.FilterModelRulingBatchTest"
    )

    enum class Gate(val label: String) {
        NONE("—"),
        TRAIN("门槛① 训练进程"),
        READOUT("门槛① 读数"),
        APP_TESTS("门槛②③ 出包门"),
        ABSORPTION("门槛④ 吸收闸")
    }

    /** `train` 的 stdout 读数：五项里任何一项读不出都不许给默认值 */
    data class Readout(val pos: Int, val neg: Int, val features: Int, val bytes: Int, val md5: String)

    /** 报告 §1 的三档规模；stdout 只有合计，所以 `neg = neg1 + neg2` 是两份来源唯一的交叉点 */
    data class Textbook(val pos: Int, val neg1: Int, val neg2: Int)

    data class HoldoutRow(val threshold: String, val killPos: Int, val caught: String)

    data class Deltas(
        val suspectsOld: Int,
        val suspectsNew: Int,
        val entered: List<String>,
        val leftByModel: List<String>,
        val leftByVerdict: List<String>,
        val controlOld: Int,
        val controlNew: Int
    )

    data class Result(
        val stamp: String,
        val backupDir: String,
        val gate: Gate,
        val rolledBack: Boolean,
        val logTail: String,
        val md5Before: String,
        val md5Now: String,
        val readout: Readout?,
        val textbookBefore: Textbook?,
        val textbookAfter: Textbook?,
        val killPos: Int,
        val safeLine: Double?,
        val absorption: ReviewAbsorption.Result?,
        val deltas: Deltas?,
        val batchRejects: Int,
        val trainCalls: Int,
        val gateCalls: Int
    ) {
        val kept: Boolean get() = gate == Gate.NONE && !rolledBack
    }

    // ---- 纯读数 ---------------------------------------------------------------

    private val HEX32 = Regex("[0-9a-f]{32}")

    fun parseTrainStdout(text: String): Readout {
        fun raw(key: String): String? =
            text.split(Regex("\\s+")).firstOrNull { it.startsWith("$key=") }
                ?.substringAfter('=')?.takeIf { it.isNotEmpty() }

        fun number(key: String): Int {
            val v = raw(key)
                ?: throw IllegalArgumentException("stdout 缺读数 [$key]：train 的输出格式变了，不许猜（原文 ${text.take(400)}）")
            return v.toIntOrNull()
                ?: throw IllegalArgumentException("stdout 的 [$key] 不是整数：[$v]")
        }

        val pos = number("pos")
        val neg = number("neg")
        val features = number("features")
        val bytes = number("bytes")
        val md5 = raw("md5") ?: throw IllegalArgumentException("stdout 缺读数 [md5]")
        require(md5.matches(HEX32)) { "stdout 的 md5 不是 32 位小写十六进制：[$md5]" }
        return Readout(pos, neg, features, bytes, md5)
    }

    private fun layerCount(md: String, marker: String, label: String): Int {
        val line = md.lines().firstOrNull { it.trimStart().startsWith(marker) }
            ?: throw IllegalArgumentException("报告 §1 读不出「$label」那一行（应是以 [$marker] 开头的表格行）")
        val cells = line.trim().removeSurrounding("|").split("|").map { it.trim() }
        return cells.getOrNull(2)?.toIntOrNull()
            ?: throw IllegalArgumentException("报告 §1「$label」那行的第 3 格不是数：[${line.trim()}]")
    }

    fun textbookCounts(md: String): Textbook = Textbook(
        pos = layerCount(md, "| 正 |", "正样本"),
        neg1 = layerCount(md, "| 负 | ①", "负① 内容非红"),
        neg2 = layerCount(md, "| 负 | ②", "负② 红而用户不收")
    )

    /** 只认 §4 那一节：§2 和 §3 也是阈值表，列名不同，混着读会读到完全不同的数 */
    fun holdoutRows(md: String): List<HoldoutRow> {
        val start = md.indexOf("\n## 4. ")
        require(start >= 0) { "报告里没有 §4（留出集）小节，读不到留出集误杀数" }
        val section = md.substring(start + 1).let { s ->
            val next = s.indexOf("\n## 5. ", 1)
            if (next >= 0) s.substring(0, next) else s
        }
        val rows = ArrayList<HoldoutRow>()
        for (line in section.lines()) {
            val t = line.trim()
            if (!t.startsWith("|")) continue
            val cells = t.removeSurrounding("|").split("|").map { it.trim() }
            if (cells.size != 3 || cells[0] == "阈值" || cells[0].isEmpty() || cells[0].all { c -> c == '-' }) continue
            val kill = cells[1].toIntOrNull()
                ?: throw IllegalArgumentException("§4 那行的第 2 格不是「误杀留出正样本」：读到 [${cells[1]}]，列序变了不许硬取")
            rows.add(HoldoutRow(cells[0], kill, cells[2]))
        }
        require(rows.isNotEmpty()) { "报告 §4 里一行阈值都没读到" }
        return rows
    }

    fun killAt(rows: List<HoldoutRow>, threshold: String): Int =
        rows.firstOrNull { it.threshold == threshold }?.killPos
            ?: throw IllegalArgumentException("留出集里没有阈值 [$threshold] 那一行（读到的是 ${rows.map { it.threshold }}）")

    /** 误杀为 0 的最高阈值；一行都不为 0 就是 null，交给页面明说「没有可用放行线」 */
    fun bestSafeLine(rows: List<HoldoutRow>): Double? =
        rows.filter { it.killPos == 0 }.mapNotNull { it.threshold.toDoubleOrNull() }.maxOrNull()

    fun previousDiff(md: String): String? =
        md.lines().map { it.trim() }.firstOrNull { it.startsWith("- 与上一版差异") }

    fun crossCheck(r: Readout, t: Textbook) {
        require(r.pos == t.pos) { "pos 对不上：stdout=${r.pos} 报告 §1=${t.pos}" }
        require(r.neg == t.neg1 + t.neg2) { "neg 对不上：stdout=${r.neg} 报告 §1=${t.neg1}+${t.neg2}" }
    }

    /** 存疑侧只看活条目：墓碑是已判死的，它们命中再多也不是模型今天该拦的新东西 */
    fun suspectsAt(m: FilterModel, rows: List<VideoRow>, line: Double): Int =
        rows.count { it.live && m.score(it.title) >= line }

    /** 反向对照只看墓碑：这一路是模型成熟度唯一不掺水的读数 */
    fun controlHitAt(m: FilterModel, rows: List<VideoRow>, line: Double): Int =
        rows.count { !it.live && m.score(it.title) >= line }

    /**
     * 同一份快照、两个模型的对照。
     *
     * 出队的两部要分开记：被本轮裁决清退的那部**不是模型的功劳**（`leftByVerdict`），
     * 混进 `leftByModel` 就会把"人刚判死"读成"模型学会了"。
     */
    fun compare(before: FilterModel, after: FilterModel, rows: List<VideoRow>, purged: Set<String>): Deltas {
        val live = rows.filter { it.live }
        val oldKeys = live.filter { before.score(it.title) >= LINE_075 }.map { it.key }
        val newKeys = live.filter { after.score(it.title) >= LINE_075 }.map { it.key }
        return Deltas(
            suspectsOld = oldKeys.size,
            suspectsNew = newKeys.size,
            entered = newKeys.filter { it !in oldKeys.toSet() },
            leftByModel = oldKeys.filter { it !in newKeys.toSet() && it !in purged },
            leftByVerdict = oldKeys.filter { it in purged && it !in newKeys.toSet() },
            controlOld = controlHitAt(before, rows, LINE_090),
            controlNew = controlHitAt(after, rows, LINE_090)
        )
    }

    // ---- 历史表 ---------------------------------------------------------------

    fun historyRow(
        stamp: String,
        md5: String,
        bytes: Int,
        features: Int,
        textbook: Textbook,
        batchRejects: Int,
        unabsorbed: Int,
        killPos: Int,
        suspects: Int,
        controlHit: Int
    ): String {
        val cells = listOf(
            stamp, md5, bytes.toString(), features.toString(),
            textbook.pos.toString(), textbook.neg1.toString(), textbook.neg2.toString(),
            batchRejects.toString(), unabsorbed.toString(), killPos.toString(),
            suspects.toString(), controlHit.toString()
        )
        cells.forEach { c ->
            require(!c.contains('\t') && !c.contains('\n')) { "历史行的一格不能含制表符或换行：[$c]" }
        }
        return cells.joinToString("\t")
    }

    /** 追加语义：已有内容原样保留，只在尾巴上加一行。表头对不上直接拒绝 */
    fun appendHistory(existing: String?, row: String): String {
        if (existing.isNullOrEmpty()) return "$HEADER\n$row\n"
        val first = existing.substringBefore('\n')
        require(first == HEADER) { "历史表表头和当前 COLUMNS 对不上，先人工对齐再追加：[$first]" }
        val base = if (existing.endsWith("\n")) existing else "$existing\n"
        return "$base$row\n"
    }

    fun lastRow(text: String): List<String>? {
        val line = text.trimEnd('\n').lines().lastOrNull { it.isNotBlank() } ?: return null
        if (line.trim() == HEADER) return null
        val cells = line.split('\t')
        return if (cells.size == COLUMNS.size) cells else null
    }

    /**
     * 「最近一次回测绿」= 末行说的是**现在这块盘**（md5 对得上）且末行未吸收为 0。
     * 只读末行：中间那行曾经绿过，跟当前模型没关系。
     */
    fun gateGreen(historyText: String, currentModelMd5: String): Boolean {
        val row = lastRow(historyText) ?: return false
        return row[1] == currentModelMd5 && row[8] == "0"
    }

    // ---- 判据 ---------------------------------------------------------------

    fun needsRollback(diskWritten: Boolean, gatePassed: Boolean): Boolean = diskWritten && !gatePassed

    /** 三件工件的内容指纹；缺文件记 MISSING，别让"没了"和"没变"长得一样 */
    fun snapshot(root: File): Map<String, String> = ARTIFACTS.associateWith { rel ->
        val f = File(root, rel)
        if (f.isFile) md5(f.readBytes()) else "MISSING"
    }

    /** Windows 目录名不许有冒号，时间戳里有（spec §11.4 的备份目录就叫这个名） */
    fun stampToDir(stamp: String): String = stamp.replace(':', '-')

    /**
     * `--project-cache-dir` 指到仓库外：本工具是从 gradle 里点起来的，同一个工程树再起一次构建会
     * 抢同一份 executionHistory 锁。`--no-daemon` 是为了超时那一下真能杀掉构建（口径 4）。
     */
    fun command(isWindows: Boolean, cacheDir: String, tasks: List<String>): List<String> {
        val head = if (isWindows) listOf("cmd.exe", "/c", "gradlew.bat") else listOf("./gradlew")
        return head + listOf("--offline", "--no-daemon", "--console=plain", "--project-cache-dir", cacheDir) + tasks
    }

    fun logTail(text: String, lines: Int = 20): String {
        if (text.isBlank()) return ""
        return text.trimEnd('\n').lines().takeLast(lines).joinToString("\n")
    }

    // ---- 出盘 ---------------------------------------------------------------

    fun exec(cmd: List<String>, cwd: File, logFile: File, timeoutMin: Long, isWindows: Boolean): Run {
        logFile.parentFile?.mkdirs()
        logFile.writeText("", Charsets.UTF_8)
        val process = ProcessBuilder(cmd).directory(cwd).redirectErrorStream(true).start()
        val pump = Thread({
            process.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                runCatching { logFile.appendText("$line\n", Charsets.UTF_8) }
            }
        }, "mod1-retrain-log").apply { isDaemon = true; start() }
        val finished = process.waitFor(timeoutMin, TimeUnit.MINUTES)
        if (!finished) {
            killTree(process, isWindows)
            pump.join(TimeUnit.SECONDS.toMillis(5))
            return Run(-1, logFile.readTextOrNull(), true)
        }
        pump.join(TimeUnit.SECONDS.toMillis(5))
        return Run(process.exitValue(), logFile.readTextOrNull(), false)
    }

    /** 先按进程树杀（Windows 上 gradlew.bat 会再生出一个 java 子进程），再兜一层强杀自己 */
    fun killTree(process: Process, isWindows: Boolean) {
        if (isWindows) {
            runCatching {
                ProcessBuilder("taskkill", "/F", "/T", "/PID", process.pid().toString())
                    .redirectErrorStream(true).start().waitFor(10, TimeUnit.SECONDS)
            }
        }
        runCatching { process.destroyForcibly().waitFor(5, TimeUnit.SECONDS) }
    }

    private fun File.readTextOrNull(): String = runCatching { readText(Charsets.UTF_8) }.getOrDefault("")

    // ---- 页面（spec §11.5 四块）---------------------------------------------

    fun html(r: Result): String = buildString {
        append("<div class=\"retrain ").append(if (r.kept) "ok" else "no").append("\">")
        append("<h3>")
        if (r.kept) append("重训 + 回测：四道门槛全绿，新工件已留在盘上")
        else append("本轮重训没收口：").append(ReviewPage.esc(r.gate.label))
        append("</h3>")
        append("<p>备份目录 <code>").append(ReviewPage.esc(r.backupDir))
            .append("</code>（三件旧工件与两份日志都在里面，回退只从这儿取）</p>")
        if (r.gate != Gate.NONE && !r.rolledBack) append("<p>磁盘没动过，所以不回退。</p>")
        if (r.rolledBack) append("<p>已按「磁盘被改写」回退：三件工件恢复训练前内容，本轮不写历史行。</p>")
        append("<p>模型 md5 训练前 <code>")
            .append(ReviewPage.esc(r.md5Before)).append("</code> → 现在 <code>")
            .append(ReviewPage.esc(r.md5Now)).append("</code></p>")

        r.readout?.let {
            append("<h4>1. stdout 读数</h4><ul>")
            append("<li>教材 pos=").append(it.pos).append(" neg=").append(it.neg)
                .append("（层①+层②） 特征=").append(it.features).append(" 体积=").append(it.bytes).append(" B</li>")
            append("<li>md5 <code>").append(ReviewPage.esc(it.md5)).append("</code></li></ul>")
        }
        val tb = r.textbookAfter
        if (tb != null) {
            append("<h4>2. 教材规模（报告 §1）</h4><ul><li>正 ").append(tb.pos)
                .append(" / 负① ").append(tb.neg1).append(" / 负② ").append(tb.neg2)
                .append("</li>")
                .append("<li>阈值 0.90 留出集误杀 ").append(r.killPos)
                .append("；误杀为 0 的最高阈值 = ")
                .append(if (r.safeLine == null) "无（这一版没有可用放行线）" else r.safeLine.toString())
                .append("</li></ul>")
        }
        r.deltas?.let { d ->
            append("<h4>3. 同一份快照、两个模型的对照</h4><ul>")
            append("<li>存疑（≥").append(LINE_075).append("） ").append(d.suspectsOld).append(" → ")
                .append(d.suspectsNew).append("</li>")
            append("<li>因模型新入队 ").append(d.entered.size).append(" 部：")
                .append(ReviewPage.esc(d.entered.joinToString("、").ifBlank { "无" })).append("</li>")
            append("<li>因模型出队 ").append(d.leftByModel.size).append(" 部：")
                .append(ReviewPage.esc(d.leftByModel.joinToString("、").ifBlank { "无" })).append("</li>")
            append("<li>因本轮裁决出队 ").append(d.leftByVerdict.size).append(" 部（不算模型的功劳）：")
                .append(ReviewPage.esc(d.leftByVerdict.joinToString("、").ifBlank { "无" })).append("</li>")
            append("<li>墓碑对照（≥").append(LINE_090).append("） ").append(d.controlOld).append(" → ")
                .append(d.controlNew).append("</li></ul>")
        }
        r.absorption?.let { a ->
            if (a.unabsorbed.isNotEmpty() || a.unlearnable.isNotEmpty() || a.ruleOnly.isNotEmpty()) {
                append("<h4>4. 吸收门三种收口</h4><ul>")
                a.unabsorbed.forEach { (title, score) ->
                    append("<li>未吸收：").append(ReviewPage.esc(title)).append(" score=")
                        .append(ReviewIo.formatScore(score)).append("</li>")
                }
                if (a.unlearnable.isNotEmpty()) append("<li>模型学不到（零片段）：")
                    .append(ReviewPage.esc(a.unlearnable.joinToString("、"))).append("</li>")
                if (a.ruleOnly.isNotEmpty()) append("<li>只靠规则（形态拒收，不进教材）：")
                    .append(ReviewPage.esc(a.ruleOnly.joinToString("、"))).append("</li>")
                append("</ul>")
            }
        }
        if (r.kept) {
            append("<h4>5. 已写入历史行</h4><p>本轮一行已追加到 <code>")
                .append(ReviewPage.esc(PATH_HISTORY)).append("</code>（共 ")
                .append(COLUMNS.size).append(" 列）</p>")
        }
        if (r.logTail.isNotBlank()) append("<pre class=\"logtail\">")
            .append(ReviewPage.esc(r.logTail)).append("</pre>")
        append("</div>")
    }

    // ---- 一次重训 -----------------------------------------------------------

    /**
     * @param before 本轮开始时的模型（用来做「两个模型打同一份快照」的对照）
     * @param rows   本轮拉库后的全量快照（活条目 + 墓碑都在里面）
     * @param batch  本轮点过的裁决（含改判），门槛④ 的分母只能用这个，不能用整本台账
     */
    class Session(
        private val root: File,
        private val cacheDir: File,
        private val logRoot: File,
        private val isWindows: Boolean = !System.getProperty("os.name").contains("Linux", ignoreCase = true),
        private val runCmd: (List<String>, File) -> Run = { cmd, log -> exec(cmd, root, log, TIMEOUT_MIN, isWindows) },
        private val now: () -> String = {
            java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"))
        },
        private val parseModel: (String) -> FilterModel = { FilterModel.parse(it) }
    ) {

        fun retrain(before: FilterModel, rows: List<VideoRow>, batch: List<VerdictRow>): Result {
            val stamp = now()
            val backupDir = File(logRoot, "pre-train-${stampToDir(stamp)}").apply { mkdirs() }
            fun at(rel: String) = File(root, rel)
            fun read(rel: String): String = runCatching { at(rel).readText(Charsets.UTF_8) }.getOrDefault("")

            val pre = snapshot(root)
            ARTIFACTS.forEach { rel ->
                val src = at(rel)
                if (src.isFile) src.copyTo(File(backupDir, rel), overwrite = true)
            }
            val textbookBefore = runCatching { textbookCounts(read(PATH_REPORT)) }.getOrNull()

            var gate = Gate.NONE
            var tail = ""
            var trainCalls = 0
            var gateCalls = 0
            var readout: Readout? = null
            var textbookAfter: Textbook? = null
            var absorption: ReviewAbsorption.Result? = null
            var afterModel: FilterModel? = null

            trainCalls++
            val train = runCmd(command(isWindows, cacheDir.path, TRAIN_TASKS), File(backupDir, "train.log"))
            val diskWritten = snapshot(root) != pre
            if (!train.ok) {
                gate = Gate.TRAIN
                tail = logTail(train.log)
            } else {
                runCatching { parseTrainStdout(train.log) }
                    .onSuccess { readout = it }
                    .onFailure { gate = Gate.READOUT; tail = "读数解析失败：${it.message}" }
                if (gate == Gate.NONE) {
                    runCatching { textbookCounts(read(PATH_REPORT)) }
                        .onSuccess { textbookAfter = it }
                        .onFailure { gate = Gate.READOUT; tail = "报告 §1 读数失败：${it.message}" }
                }
                if (gate == Gate.NONE) {
                    runCatching { crossCheck(readout!!, textbookAfter!!) }
                        .onFailure { gate = Gate.READOUT; tail = "stdout 与报告交叉核对不过：${it.message}" }
                }
                if (gate == Gate.NONE) {
                    gateCalls++
                    val g = runCmd(command(isWindows, cacheDir.path, GATE_TASKS), File(backupDir, "app-gates.log"))
                    if (!g.ok) { gate = Gate.APP_TESTS; tail = logTail(g.log) }
                }
                if (gate == Gate.NONE) {
                    runCatching { parseModel(read(PATH_MODEL)) }
                        .onSuccess { afterModel = it }
                        .onFailure { gate = Gate.READOUT; tail = "新模型读不回来：${it.message}" }
                }
                if (gate == Gate.NONE) {
                    val a = ReviewAbsorption.gate(afterModel!!, batch)
                    absorption = a
                    if (!a.passed) { gate = Gate.ABSORPTION; tail = logTail(train.log) }
                }
            }

            val passed = gate == Gate.NONE
            val rolledBack = needsRollback(diskWritten, passed)
            if (rolledBack) {
                ARTIFACTS.forEach { rel ->
                    val b = File(backupDir, rel)
                    if (b.isFile) b.copyTo(at(rel), overwrite = true) else at(rel).delete()
                }
            }

            var killPos = 0
            var safeLine: Double? = null
            var deltas: Deltas? = null
            val batchRejects = batch.count { it.verdict.purge }
            if (passed) {
                val holdout = holdoutRows(read(PATH_REPORT))
                killPos = killAt(holdout, "0.90")
                safeLine = bestSafeLine(holdout)
                val m = afterModel!!
                val purged = batch.filter { it.verdict.purge }.map { mergeKey(it.title, it.year) }.toSet()
                deltas = compare(before, m, rows, purged)
                val line = historyRow(
                    stamp = stamp,
                    md5 = readout!!.md5,
                    bytes = readout!!.bytes,
                    features = readout!!.features,
                    textbook = textbookAfter!!,
                    batchRejects = batchRejects,
                    unabsorbed = absorption!!.unabsorbed.size,
                    killPos = killPos,
                    suspects = suspectsAt(m, rows, LINE_090),
                    controlHit = controlHitAt(m, rows, LINE_090)
                )
                val historyFile = File(root, PATH_HISTORY)
                ReviewIo.atomicReplace(
                    historyFile,
                    appendHistory(runCatching { historyFile.readText(Charsets.UTF_8) }.getOrNull(), line)
                )
            }

            return Result(
                stamp = stamp,
                backupDir = backupDir.path,
                gate = gate,
                rolledBack = rolledBack,
                logTail = tail,
                md5Before = pre[PATH_MODEL] ?: "MISSING",
                md5Now = snapshot(root)[PATH_MODEL] ?: "MISSING",
                readout = readout,
                textbookBefore = textbookBefore,
                textbookAfter = textbookAfter,
                killPos = killPos,
                safeLine = safeLine,
                absorption = absorption,
                deltas = deltas,
                batchRejects = batchRejects,
                trainCalls = trainCalls,
                gateCalls = gateCalls
            )
        }
    }
}
```

三处实现细节写在这里，别留给实现者临场判断：

1. `layerCount` 取第 3 格（下标 2），因为 §1 是「侧 | 层 | 条数（折叠后）| 折进来的原始裁决行」——
   第 4 格是折叠前的原始行数，读错了会把 879 当成 871 写进历史表。
2. `holdoutRows` 用 `\n## 4. ` 起、`\n## 5. ` 止**框住小节**再数表行，不是全文扫「以 | 开头的三格行」：
   §2 是四列、§3 是四列，全文扫会一次性读到 100+ 行假阈值表，`killAt("0.90")` 就会取到 §2 的 44 而不是 §4 的 19。
3. `compare` 里 `entered`/`leftByModel`/`leftByVerdict` 全按快照顺序，不做排序——这张表要和窗口里那批卡片逐条对得上，
   排过序就对不上第二列「因为哪个片段」了。

- [ ] **Step 4: 接线（六处，全是既有文件的改动，逐个给前/后）**

**① `TrainMain.kt`：报告路径收成一处真相**

```kotlin
// 前（TrainMain.kt:91）
private const val PATH_REPORT = "docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md"
// 后
internal const val PATH_REPORT = "docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md"
```

`Retrain` 要读同一份 `backtest.md`；再抄一遍路径，就会出现「`train` 写 A、重训读 B」这种谁也发现不了的错。
`TrainerSharedTest` 只钉「`PATH_MODEL` 与 `md5` 各有一份定义」，改可见性不触发它。

**② `ReviewSession.kt`：`Panel` 加派生属性**（不是构造参数——`ReviewPageTest` 直接手搭 `Panel`，
加参数会让 Task 4 那六条既有用例全改一遍）

```kotlin
data class Panel(
    val suspects: Int,
    val unruled: Int,
    val debt: Int,
    val pendingInstall: Int,
    val effective: Int,
    val assetLiveDevicePurged: Int,
    val gateGreen: Boolean,
    val queueLeft: Int,
    val clear: Boolean
) {
    /**
     * spec §11.1 四条前置：存疑裁完、未裁清零、清退欠账清零、队列为空。
     * **不含「最近一次回测绿」**——第一次重训之前必然还没有绿行，收进来闭环就把自己锁死了（口径 3）。
     */
    val retrainReady: Boolean get() = suspects == 0 && unruled == 0 && debt == 0 && queueLeft == 0
}
```

**③ `ReviewSession.kt`：本轮批次记账**（门槛④ 的分母）

```kotlin
    private val skipped = HashSet<String>()
    private val dropped = HashSet<String>()
    private val pinned = LinkedHashSet<String>()
    private val batch = LinkedHashMap<String, VerdictRow>()
    private var pending: Pair<String, Action>? = null
```

在 `apply(c, verdict)` 里，紧跟台账落盘成功之后插入一行——放在台账写成之后、片库清退之前：

```kotlin
        val written = outcome as LedgerOutcome.Written
        try {
            writers.writeLedger(written.text)
        } catch (e: Exception) {
            return Outcome.Failed("台账没落盘（片库一个字没动）：${e.message}")
        }
        batch[c.row.key] = VerdictRow(c.row.title, c.row.year, verdict)
        pending = null
```

用 `LinkedHashMap` 按键去重：同键改判要覆盖旧结论（否则一条被改判成「留」的片子还会留在吸收门分母里），
保留插入顺序是为了红条能按裁决顺序读。位置选在「台账已落盘」而不是「三处都写完」，是因为
asset 写失败后用户按提示重试时走的是 `AlreadyRuled` 分支，不会再进这里——挂在后面就会漏计这一条。

再加两个只读取数口（`ReviewMain` 接线用）：

```kotlin
    /** 拉库后的全量快照（活 + 墓碑）：重训对照 `compare` 的输入 */
    fun rowsSnapshot(): List<VideoRow> = rows

    /** 本轮点过的裁决（含改判后的最终值）：门槛④ 的分母只能用这个，不能用整本台账 */
    fun batchSnapshot(): List<VerdictRow> = batch.values.toList()
```

**④ `ReviewPage.kt`：面板尾部挂重训按钮**

```kotlin
        append("<span class=\"").append(if (p.clear) "ok" else "no").append("\">")
        append(if (p.clear) "可以收工" else "还没清零").append("</span>")
        append("<span class=\"retrain\">")
        append("<button type=\"button\" ")
        append(if (p.retrainReady) "" else "disabled ")
        append("onclick=\"post('/retrain','')\">重训 + 回测</button>")
        if (!p.retrainReady) {
            append("<span class=\"hint\">前置四条：存疑 0、未裁 0、清退欠账 0、队列为空（回测绿不是前置）</span>")
        }
        append("</span>")
        append("</div>")
```

`<style>` 里补一行 `.hint{color:#b71c1c;font-size:12px;margin-left:8px}`（复用现有配色，不新造样式层）。
禁用态用 `disabled` 属性而不是把按钮抹掉：让人看得见"差哪一条"，也让人看得见这个入口一直都在。

**⑤ `ReviewServer.kt`：注入 + 路由**

```kotlin
class ReviewServer(
    private val session: ReviewSession,
    private val port: Int = RequestGuard.PORT,
    val bootstrap: String = RequestGuard.newToken(),
    private val onQuit: () -> Unit = {},
    private val retrain: (() -> Retrain.Result)? = null
) {
```

`render` 多一个可选项，重训结果就贴在面板下方、卡片上方（裁决队列的上下文不能因为一次点击就消失）：

```kotlin
    private fun render(out: Outcome?, retrainHtml: String = ""): String {
        …
        val body = buildString {
            append(ReviewPage.panel(session.panel()))
            append(retrainHtml)
            session.startupWarnings().forEach { … }
```

`route` 里加一条，**服务端再判一次前置**（页面禁用只是拦手滑，真正的门在这）：

```kotlin
            "/retrain" -> {
                val p = session.panel()
                val blocked = when {
                    retrain == null -> Outcome.Failed("这个窗口没接重训（启动时没建 gradle 缓存目录）")
                    !p.retrainReady -> Outcome.Failed(
                        "四条前置没满足：存疑 ${p.suspects}、未裁 ${p.unruled}、" +
                            "清退欠账 ${p.debt}、队列 ${p.queueLeft}——先裁完再重训"
                    )
                    else -> null
                }
                if (blocked != null) respond(ex, 200, render(blocked))
                else respond(ex, 200, render(null, Retrain.html(retrain!!.invoke())))
            }
```

只接 POST：页面里唯一的调用点是 `post('/retrain','')`，GET 请求同样会走到这条分支，但 `RequestGuard`
现有的 `Origin`/cookie 校验已经把跨站表单挡掉了，本任务不新增第二套门卫。

**⑥ `ReviewMain.kt`：`gateGreen` 从历史表读 + 接 `Retrain.Session`**

```kotlin
    val historyFile = at(Retrain.PATH_HISTORY)
    val modelMd5Now = md5(at(PATH_MODEL).readBytes())
    val gateGreenNow = runCatching { Retrain.gateGreen(historyFile.readText(Charsets.UTF_8), modelMd5Now) }
        .getOrDefault(false)
```

把 `session = ReviewSession(... gateGreen = false, ...)` 里的 `false` 换成 `gateGreenNow`。
然后接上重训会话（`outRoot` 就是 Task 4 已有的 `java.io.tmpdir/mod1-review`；spec §11.4 字面写的是
`C:/tmp/mod1-review/`，这里刻意不钉盘符——ZX-1 可移植性守卫（提交 0b231d3）不接受写死的盘符路径，
本机该变量落在 `AppData\Local\Temp`。**这句差异要原样抄进实现说明**，别让下一个人在两处路径之间"修正"）：

```kotlin
    val retrainCacheDir = File(outRoot, "gradle-cache").apply { mkdirs() }
    val retrainSession = Retrain.Session(root = root, cacheDir = retrainCacheDir, logRoot = outRoot)
    val server = ReviewServer(
        session,
        retrain = {
            println("开始重训：会跑 :tools:trainer:train 与 :app:testReleaseUnitTest，几分钟；这期间窗口点不动（单线程）")
            val r = retrainSession.retrain(model, session.rowsSnapshot(), session.batchSnapshot())
            println("重训收口：gate=${r.gate.label} rolledBack=${r.rolledBack} kept=${r.kept} 备份=${r.backupDir}")
            r
        }
    )
```

启动打印里补一句口径说明（放在现有那条「强制拉设备库」之后）：

```kotlin
    println("「重训 + 回测」按四条前置（存疑/未裁/欠账/队列）判可用；回测绿不是前置，否则第一次重训永远点不动")
    println("重训的三件旧工件备份在 $outRoot/pre-train-<时间戳>/；被回退的那次不写历史行")
```

`Thread.currentThread().join()` 之前不需要额外线程：重训是在单线程 executor 上跑的，浏览器那一头的
请求会转几分钟——这是设计（同一时刻只允许一个动作，防止并发改写台账），红条与历史行同时打印到
stdout，页面万一没等到也能从终端读数。

- [ ] **Step 5: 验证 GREEN**

1. 聚焦：`bash ./gradlew --offline :tools:trainer:test --tests "com.redtv.tv.trainer.RetrainTest" --tests "com.redtv.tv.trainer.ReviewSessionTest" --tests "com.redtv.tv.trainer.ReviewPageTest" --tests "com.redtv.tv.trainer.ReviewServerTest"`
   → 贴 `tests=` / `failures=` / `errors=` 三数。
2. 全模块：`bash ./gradlew --offline :tools:trainer:test` → 与 Step 之前基线比，只允许条数增加、0 失败。
3. app 侧不受影响，但本任务改了 `Panel` 与 `ReviewSession`，收尾仍要跑一遍
   `bash ./gradlew --offline :app:testReleaseUnitTest`（0 失败）确认阶段一复查页那批用例没被带倒。
4. `盘上真实报告的表结构还能读` 这一条**必须在真仓库根跑**（`workingDir = rootDir` 已经保证了），
   它读的是随包 `backtest.md`，不是夹具——夹具绿了但它红，说明表格列序被 `train` 改过而解析器在骗人。

- [ ] **Step 6: 变异取证（每条改完必须看到点名的用例变红，改回后再跑一次全绿）**

先 `rm -rf tools/trainer/build/test-results` 再逐条做，避免上一轮的失败 XML 冒充证据。

| # | 变异 | 必须变红的用例 | 钉住的是哪条口径 |
|---|---|---|---|
| M1 | `needsRollback` 改成 `!gatePassed`（只看门槛，不看磁盘） | `train 一个字节都没写时不回退也不写历史` | spec §11.4「按磁盘决定回退」 |
| M2 | `退出码非零` 时直接 `return`，不做磁盘比对 | `退出码非零但磁盘被改写仍然按磁盘回退` | 同上（反方向） |
| M3 | 回退循环里跳过 `PATH_REPORT`（只恢复模型与教材） | `出包门红则三件工件与训练前逐一相等` | §13.1 #5「三件工件 md5 逐一相等」 |
| M4 | 被回退的那次也追加历史行 | `出包门红…` + `读数解析失败…` 里两条 `assertFalse(history.exists())` | 口径 1 |
| M5 | `gateGreen` 去掉 `row[1] == currentModelMd5` | `末行 md5 必须等于盘上模型，未吸收必须为 0` | 口径 2 前半个条件 |
| M6 | `gateGreen` 去掉 `row[8] == "0"` | 同一条用例的后半 `assertFalse(gateGreen(red, …))` | 口径 2 后半个条件 |
| M7 | `holdoutRows` 改成全文扫三格表行（不框 §4） | `§4 小节整段不见也要停住` + `留出集按阈值取数` | §11.5 读的是留出集，不是随包全量曲线 |
| M8 | `layerCount` 取第 4 格（折叠前原始行数） | `教材三档从报告 §1 取，stdout 只给合计` | 历史表 pos 口径 |
| M9 | `parseTrainStdout` 缺字段时回 0 | `stdout 少 features 就停住并且点名是哪个字段` | 读数不许给默认值 |
| M10 | `appendHistory` 去掉表头校验 | `表头对不上就拒绝追加` | 生成件卫生（D12） |
| M11 | `command` 去掉 `--no-daemon` | `命令两平台都带 offline no-daemon plain 与独立缓存目录` | 口径 4（超时能真杀掉构建） |
| M12 | `stampToDir` 不替换冒号 | `时间戳里的冒号不能带进目录名` + `备份目录名不带冒号…` | Windows 目录名 |
| M13 | `compare` 把 `purged` 混进 `leftByModel` | `因本轮清退出队的不算模型功劳` | §11.6「人判死 ≠ 模型学会」 |
| M14 | `Panel.retrainReady` 末尾 `&& gateGreen` | `重训前置不收最近一次回测绿` | 口径 3 |
| M15 | `retrainReady` 只看 `queueLeft == 0` | `还有未裁卡片或欠账就不能重训` | §11.1 四条前置 |

**登记无牙项**：门槛①②③④ 的执行顺序（先出包门后吸收闸）没有对应用例——`FakeGradle` 里两种顺序都能全绿。
顺序本身是靠 `gate == Gate.NONE` 守卫串起来的，改顺序要变红得再加一条「吸收闸红时出包门不得被调用」的断言；
本轮把它记为缺口，不假装 M13 覆盖了它。

- [ ] **Step 7: 一次性实测（不落常驻测试）**

嵌套构建与超时强杀都不能写成常驻测试（一次几分钟、且会和设备/网络状态纠缠）。这两件按下面做，结果写进
`docs/superpowers/specs/evidence/2026-10-26-review-loop/task-6-report.md`：

1. **锁不互抢**：先在一个终端起 `bash ./gradlew --offline :tools:trainer:test`（会持续几十秒），
   另开一个终端跑 `bash ./gradlew --offline --no-daemon --console=plain --project-cache-dir "$TMP/redtv-nested-cache" :tools:trainer:compileKotlin`。
   观察后者是否报 `Could not get lock` 类错误。不报 = `--project-cache-dir` 这条口径有效；报了 = 换更外层的目录再试并把结论写死在注释里。
2. **超时强杀**：**本轮不做**（要点一个真构建等到 10 分钟，且只有接了设备的全流程才有意义）。
   登记为缺口 `REVLOOP-GAP-TIMEOUT`，随 Task 8 的设备全流程冒烟一并取证。
3. `--no-daemon` 的代价（每次冷启动 JVM）实测一次秒数，写进报告的「运维成本」一行。

- [ ] **Step 8: 请示提交**

向用户报：Task 6 完成——`RetrainTest` N 条（纯读数 X + 流程 Y）、`ReviewSessionTest`/`ReviewPageTest` 各 +2、
变异 15 条逐条点名变红、两个实测结论 + 一条缺口登记；**是否提交（不 push、不打版、不装机）**。
未获放行不 `git commit`。

### 落地时对计划的修正（Task 6 段代码块已就地改正 2 处：`ReviewServer` 改 `internal class`（见 17）、`Retrain.Result` 的 `internal` 可见性；其余各条按本表登记）

16. **仓库里没有 `ReviewServerTest`**：Step 5 的聚焦命令带 `--tests "com.redtv.tv.trainer.ReviewServerTest"`，
    Gradle 对该 filter 无匹配仍返回成功，容易被读成"跑了"。HTTP 层测试实际在 `RequestGuardTest`；
    `/retrain` 的服务端二次校验由 `RequestGuardTest` 与 `ReviewSessionTest` 分头覆盖。
17. **`ReviewServer` 只能是 `internal`**：构造参数含 `internal Retrain.Result`，写成 `public class` 编译报
    `'public' function exposes its 'internal' parameter type argument containing declaration Retrain`。
    已 grep 确认仅 trainer 模块三处引用，改 `internal class ReviewServer` 即可，不影响对外入口 `main()`。
18. **M7 原表无牙，必须补用例**：原夹具的 §1 表是 4 列、会被三格过滤掉，把 `holdoutRows` 改全文扫后 34 条仍全绿。
    补 `留出集只认 §4，前面的三格阈值表不算`（§4 前放一张三格 §2 表）后变异才变红；`RetrainTest` 由 33 条变 34 条。
19. **M4 必须用插入式变异**：把 `if (passed)` 条件反过来会先撞块内多处 `!!` 的 NPE，失败不是断言失败（假血样）。
    实际做法是在回退块后插入一次 `historyRow(..., "0".repeat(32), ...)` 的追加，两条
    `assertFalse(history.exists())` 如实变红，随后整段删除还原。
20. **M12 在 Windows 上红 9 条，比点名范围宽**：目录名带冒号时 `mkdirs()` 直接失败，备份目录建不出来，
    所有走会话流程的用例连带红。变异仍有效（点名的 `时间戳里的冒号不能带进目录名` 与
    `备份目录名不带冒号且三件旧工件与两份日志都在` 都在内），但报告里要写清失败面不是单点。
21. **门槛①②③④ 的执行顺序仍是缺口**：`FakeGradle` 下两种顺序都能全绿，顺序只靠 `gate == Gate.NONE` 守卫串联。
    要补需再加「吸收闸红时出包门不得被调用」的断言；本轮按计划登记为缺口，不假装 M13 覆盖了它。
22. **`--no-daemon` 的代价已实测**：同一 `help` 任务，daemon 热启动 `1.263s`、`--no-daemon` `8.753s`，
    即每次重训多付约 **7.5 秒** JVM 冷启动。换来的收益是超时可真杀掉构建、且与主构建不抢锁。
23. **锁不互抢已实测（有数字）**：外层 `:tools:trainer:test` 24s 与嵌套
    `--project-cache-dir /tmp/redtv-nested-cache :tools:trainer:compileKotlin` 13.6s 重叠约 13 秒，
    两边日志均无 `Could not get lock`；`--project-cache-dir` 指仓库外这条口径有效。
24. **超时强杀仍不做**：登记 `REVLOOP-GAP-TIMEOUT`，随 Task 8 设备全流程冒烟一并取证。

---

### Task 7: 流程固化（工作区根 `agents.md` 新节 + 生成件跨件互校 + 边界守卫）

**Spec:** §12.1（要逐字进 `agents.md` 的那一节）、§12.2（四条边界）、§13.1（不新增纯逻辑用例，本任务补的是 Task 4 没做的负向那一半）、D6 / D12 / D13。

**这一任务不重做 Task 4 的收工面板。** `ReviewPage.panel()` 已经把七件同屏（存疑/未裁/欠账/待装机/已生效/资产活·设备已清/最近一次回测 + 收工文案），
`ReviewSession.panel()` 里的 `clear` 已经是「存疑 0 ∧ 未裁 0 ∧ 欠账 0 ∧ 回测绿」四条与门——spec §12.1 第 4 步的「四件同显」在 Task 4 就是验收项。
本任务只补三件 Task 4 没做的：

1. **负向那一半**：四条里断任一条必须写「还没清零」。Task 4 只有正向用例（`green.session.panel().clear` 为真），
   没有「只断 `gateGreen` 也要红」的用例——把 `clear` 的四个条件删成一个，Task 4 的套件照样全绿，这就是无牙。
2. **§12.1 的流程文本要能被机器核对**，不能只靠人眼盯一段 markdown。
3. **D12「生成件不许手改」要有探测口**（Task 5 那条是单测里比派生值，本任务把它变成开工前的硬门）。

- Modify: **工作区根** `../agents.md`（`C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/agents.md`）——**这个文件不在 git 仓库里**，Step 4 的这处改动**不进本任务的提交**，也不许顺手 `git add`
- Create: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ProcessFlow.kt`
- Create: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/GeneratedHygiene.kt`
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewMain.kt`（`--hygiene` 模式 + 启动硬门，插在 `--derive-table` 分支之后、adb preflight 之前）
- Test: `.../trainer/ProcessFlowTest.kt`（新）
- Test: `.../trainer/GeneratedHygieneTest.kt`（新）
- Test: `.../trainer/ToolBoundaryTest.kt`（新，§12.2 边界）
- Test: `.../trainer/ReviewPageTest.kt`（+1 条负向收工文案）、`.../trainer/ReviewSessionTest.kt`（+1 条只断回测绿）

**Interfaces:**
- Produces:
  - `object ProcessFlow { NAME, REQUIRED: List<String>, check(text): List<String>, agentsFile(repoRoot): File, checkReal(repoRoot): List<String>?, format(problems): String }`
  - `object GeneratedHygiene { data class Finding(file, problem, fatal); data class Input(...); LEDGER_HEADER; LEDGER_COLUMNS; check(input): List<Finding>; ledgerProblems(text): List<String>; scan(root): List<Finding>; format(findings): String }`
  - Consumes（不新增定义）：`PATH_MODEL`（TrainerShared）、`PATH_REPORT`（Task 6 已转 `internal`）、`TrainingCorpus.PATH_OUT`、`ReviewLedger.PATH/parse/negativesOf`、`ReviewPurgeTable.PATH/derive/drift/HEADER`、`Retrain.PATH_HISTORY/HEADER/COLUMNS/textbookCounts/gateGreen`、`FilterModel.parse/DISABLED_THRESHOLD/WEIGHTS_MARKER`、`Verdict.values()/wire`、`md5(bytes)`、`trainerRepoRoot()/trainerRepoFile(vararg)`（Task 2 的测试助手）

**先说清「手改」这件事的口径**（写进 `GeneratedHygiene` 的 KDoc，也是本任务的设计根据）：
单看一份生成件，永远分不清「有人手改」和「教材本来就该随裁决演进」。抓得住的只有一种——
**同一件事实被两处各记一次**，而且这两处由同一次运行写出。2026-10-26 实盘确认这份工具恰好有这一组冗余：

| 事实 | 记在 A 处 | 记在 B 处 | 记在 C 处 |
|---|---|---|---|
| 正样本条数 871 | 模型 meta `pos_count=871` | `mod1_corpus.tsv` 的 `pos` 行数 | 报告 §1「正」第 3 格 |
| 负① 178 / 负② 32 | 模型 meta `neg1_count` / `neg2_count` | corpus 的 `neg1` / `neg2` 行数 | 报告 §1 两行 |
| 模型 md5 `9c2b178b…` | 模型文件自身（算出来的） | 报告 §7 `- md5：**…**` | `retrain_history.tsv` 末行第 2 格 |
| 体积 46011 B / 特征数 1500 | 模型文件的字节数 / `weights.size`（实测算过：46011、1500） | 报告 §7 两行 | 模型 meta `feature_count=1500` |

改任何一格，另一格或两格就对不上；`review_purges.tsv` 则是「台账投影」这一条路上的两处
（`labels.tsv` 的负裁决 vs 盘上表）。**唯一不能这么判的是 `mod1_corpus.tsv` 对比当前裁决源**：
裁决改完到下一次 `train` 之间它必然落后，所以那条只报「过期」不报「手改」，也不拦开工——
这条区别是 `Finding.fatal` 存在的唯一理由。

- [ ] **Step 1: 写失败测试**

`ProcessFlowTest.kt`：

```kotlin
package com.redtv.tv.trainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessFlowTest {

    /** 与 Step 4 要写进 agents.md 的那一节**逐字同源**：这条用例就是那节文字的镜子，改一处必须改两处 */
    private val good = """
## 影视内容过滤闭环（MOD-1，内容类改动必走）

新增/恢复条目、改分类与黑名单、清退、重训模型，一律按同一顺序：

1. `bash ./gradlew --offline :tools:trainer:review` 开窗口，强制从设备重拉片库；
2. 逐条裁决「留 / 不留」；不留当场双路清退（labels → asset 墓碑 → `review_purges.tsv`）；
3. 批次收尾点「重训 + 回测」，四道门槛全绿才算通过；
4. 收工面板必须同时显示：存疑 0、未裁 0、清退欠账 0、最近一次回测绿。

只对内容改动生效；日常构建、临时验证包、纯代码修复不受本条约束。含内容改动的正式交付包必须在清零后打。

生成件不许手改：`review_purges.tsv`、`mod1_corpus.tsv`、`filter_model.txt`、`backtest.md`、
`retrain_history.tsv` 全部由工具生成；`labels.tsv` 是唯一的人手裁决账本。工具不提交、不 push、不装机。
""".trimIndent()

    @Test
    fun `逐字块一条不差才算合规`() {
        ProcessFlow.REQUIRED.forEach {
            assertTrue("正文缺 [$it]", good.contains(it))
        }
        assertTrue("合规文本必须零问题，实测 ${ProcessFlow.check(good)}", ProcessFlow.check(good).isEmpty())
    }

    @Test
    fun `少了收工四件那句就点名它`() {
        val cut = good.replace("4. 收工面板必须同时显示：存疑 0、未裁 0、清退欠账 0、最近一次回测绿。", "4. （略）")
        val p = ProcessFlow.check(cut)
        assertEquals(1, p.size)
        assertTrue("要按缺句报并且点出那句：$p", p[0].contains("缺句") && p[0].contains("存疑 0、未裁 0"))
    }

    @Test
    fun `整节不见了要十六条全报缺句而不是静默`() {
        val p = ProcessFlow.check("# 别的标题\n\n随便写点什么。\n")
        assertEquals(ProcessFlow.REQUIRED.size, p.size)
        assertTrue(p.all { it.contains("缺句") })
    }

    /**
     * 顺序也要管：`review_purges.tsv` 在「不留当场双路清退（…）」里先露过一次脸，
     * 但 REQUIRED 把它排在「生成件不许手改」之后——所以 [ProcessFlow.check] 必须是从上一条命中处
     * 往后找，而不是全文 indexOf。写成全文 indexOf 的话这条用例就红了（它出现在正确位置之前）。
     */
    @Test
    fun `同名短语提前出现不算数必须按顺序往后找`() {
        val reordered = good.replace(
            "4. 收工面板必须同时显示：存疑 0、未裁 0、清退欠账 0、最近一次回测绿。",
            "4. 收工面板必须同时显示：存疑 0、未裁 0、清退欠账 0、最近一次回测绿。（生成件不许手改）"
        )
        assertTrue("零问题：$reordered", ProcessFlow.check(reordered).isEmpty())
        val moved = good.replace(
            "生成件不许手改：`review_purges.tsv`、`mod1_corpus.tsv`、`filter_model.txt`、`backtest.md`、\n`retrain_history.tsv` 全部由工具生成；`labels.tsv` 是唯一的人手裁决账本。工具不提交、不 push、不装机。",
            "生成件不许手改。"
        )
        val p = ProcessFlow.check(moved)
        assertTrue("五件清单被删后要按缺句报：$p", p.any { it.contains("缺句") && it.contains("filter_model.txt") })
    }

    @Test
    fun `清洁检出没有 agents.md 时报 null 而不是空清单`() {
        val absent = java.io.File(System.getProperty("java.io.tmpdir"), "no-such-workspace-${System.nanoTime()}/agents.md")
        assertNull(ProcessFlow.checkReal(absent.parentFile))
    }
}
```

第 1 条故意写成 `REQUIRED.forEach { assertTrue(good.contains(it)) }` 这种平铺形态：
它只断「每条逐字块都在正文里出现过」，真正的「顺序 / 逐字 / 不缺不多」全交给 `ProcessFlow.check(good)` 判空。
别把它改成 `assertEquals(good, …)` 之类的自证写法（拿夹具证明自己证明自己，读三遍还没有牙）。

`GeneratedHygieneTest.kt`（夹具是一份**自洽的五件**，每条用例只改一边）：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeneratedHygieneTest {

    private val md5Ok = "0000000000000000000000000000000a"

    private fun modelText(pos: Int = 3, neg1: Int = 2, neg2: Int = 1, threshold: String = "1.01", featureCount: Int = 2) =
        buildString {
            append("# redtv MOD-1 本地过滤模型（:tools:trainer:train 生成，勿手改）\n")
            append("pos_count=$pos\nneg1_count=$neg1\nneg2_count=$neg2\n")
            append("feature_count=$featureCount\nblock_threshold=$threshold\n")
            append(FilterModel.WEIGHTS_MARKER).append('\n')
            append("总裁\t1.5\t# neg=2 pos=0\n").append("长桥\t1.25\t# neg=1 pos=0\n")
        }

    private fun corpusText(pos: Int = 3, neg1: Int = 2, neg2: Int = 1) = buildString {
        append("# 教材派生表\n")
        append("layer\tnorm_title\ttitle\tyear\trows\tsources\n")
        repeat(pos) { append("pos\tt$it\t题名$it\t2020\t1\tasset:live:2020\n") }
        repeat(neg1) { append("neg1\tn$it\t非红$it\t2019\t1\tlabel#2\n") }
        repeat(neg2) { append("neg2\tr$it\t不收$it\t2018\t1\tlabel#3\n") }
    }

    private fun reportText(pos: Int = 3, neg1: Int = 2, neg2: Int = 1, md5: String = md5Ok, bytes: Int = 999, features: Int = 2) =
        buildString {
            append("# MOD-1 回测报告\n\n## 1. 教材规模\n\n")
            append("| 侧 | 层 | 条数（折叠后）| 折进来的原始裁决行 |\n|---|---|---|---|\n")
            append("| 正 | 预置库活条目 | $pos | 879 |\n")
            append("| 负 | ① 内容非红 | $neg1 | 186 |\n")
            append("| 负 | ② 红而用户不收 | $neg2 | 34 |\n")
            append("\n## 4. 留出集表现（模型没见过留出条目）\n\n")
            append("| 阈值 | 误杀留出正样本 | 拦下留出负样本 |\n|---|---|---|\n| 0.90 | 0 | 1/2 |\n")
            append("\n## 5. 权重最高的 20 个片段\n\n## 7. 模型文件\n\n")
            append("- 体积：**$bytes B**（预算 131072 B）\n")
            append("- md5：**$md5**\n")
            append("- 特征数：$features，出厂 `block_threshold=1.01`（不可达＝阶段二关闭）\n")
        }

    private val ledgerOk = "pool\tid\ttitle\tyear\tsynmatch\tverdict\tnote\tlabeled_at\n" +
        "E\t1\t甲\t2020\t未比\tnotred\tnote\t2026-10-26T10:00\n" +
        "E\t2\t乙\t2021\t未比\tkeep\tnote\t2026-10-26T10:01\n"

    private fun historyOk(md5: String = md5Ok) =
        Retrain.HEADER + "\n" + Retrain.COLUMNS.mapIndexed { i, _ -> if (i == 1) md5 else if (i == 8) "0" else "1" }.joinToString("\t") + "\n"

    private fun input(
        modelText: String = modelText(),
        modelBytes: Int = 999,
        modelMd5: String = md5Ok,
        corpusText: String = corpusText(),
        corpusFresh: String? = corpusText(),
        reportText: String = reportText(),
        ledgerText: String = ledgerOk,
        purgeDisk: String? = ReviewPurgeTable.derive(listOf(TitleYearPair("甲", "2020"))),
        purgeDerived: String = ReviewPurgeTable.derive(listOf(TitleYearPair("甲", "2020"))),
        history: String? = historyOk()
    ) = GeneratedHygiene.Input(
        modelText, modelBytes, modelMd5, corpusText, corpusFresh, reportText, ledgerText, purgeDisk, purgeDerived, history
    )

    @Test
    fun `自洽的五件一个问题也没有`() {
        val f = GeneratedHygiene.check(input())
        assertEquals("不该有问题：\n" + GeneratedHygiene.format(f), emptyList<Finding>(), f)
    }

    @Test
    fun `报告 md5 与盘上模型不符就是致命`() {
        val f = GeneratedHygiene.check(input(reportText = reportText(md5 = "11111111111111111111111111111111")))
        assertEquals(1, f.size)
        assertTrue(f[0].fatal)
        assertTrue("要点名报告：${f[0]}", f[0].file.contains("backtest.md") && f[0].problem.contains("md5"))
    }

    @Test
    fun `手改模型正样本数会让三处互校同时报`() {
        val f = GeneratedHygiene.check(input(modelText = modelText(pos = 4)))
        assertTrue("至少报出模型与报告、模型与教材两处：${f.map { it.problem }}", f.size >= 2)
        assertTrue(f.all { it.fatal })
    }

    @Test
    fun `阈值被改成 0.9 是致命（spec 12.2 不许动 block_threshold）`() {
        val f = GeneratedHygiene.check(input(modelText = modelText(threshold = "0.9")))
        assertEquals(1, f.size)
        assertTrue(f[0].problem.contains("block_threshold"))
        assertTrue(f[0].fatal)
    }

    @Test
    fun `feature_count 与实际片数不符就报`() {
        val f = GeneratedHygiene.check(input(modelText = modelText(featureCount = 777)))
        assertTrue(f.any { it.problem.contains("特征") && it.fatal })
    }

    @Test
    fun `派生表被手改是致命，差在哪一行要写出来`() {
        val tampered = ReviewPurgeTable.derive(listOf(TitleYearPair("甲", "2020"))).replace("甲", "丙")
        val f = GeneratedHygiene.check(input(purgeDisk = tampered))
        assertEquals(1, f.size)
        assertTrue(f[0].fatal && f[0].file.contains("review_purges.tsv"))
        assertTrue("要说第几行：${f[0].problem}", f[0].problem.contains("第 2 行"))
    }

    @Test
    fun `盘上没有派生表也报而不是跳过`() {
        val f = GeneratedHygiene.check(input(purgeDisk = null))
        assertEquals(1, f.size)
        assertTrue(f[0].fatal && f[0].problem.contains("盘上没有派生表"))
    }

    @Test
    fun `教材落后于裁决只报过期不报手改也不拦开工`() {
        val f = GeneratedHygiene.check(input(corpusFresh = corpusText(neg1 = 3)))
        assertEquals(1, f.size)
        assertFalse("过期不是致命：$f", f[0].fatal)
        assertTrue(f[0].problem.contains("过期"))
    }

    @Test
    fun `教材重算不出来时不许冒充成过期`() {
        val f = GeneratedHygiene.check(input(corpusFresh = null))
        assertEquals(1, f.size)
        assertFalse(f[0].fatal)
        assertTrue("要写清是算不出来：${f[0].problem}", f[0].problem.contains("重算失败"))
    }

    @Test
    fun `历史表末行 md5 与盘上模型不符就是手改`() {
        val f = GeneratedHygiene.check(input(history = historyOk("22222222222222222222222222222222")))
        assertTrue(f.any { it.fatal && it.problem.contains("retrain_history") })
    }

    @Test
    fun `历史表还没生成不算问题`() {
        val f = GeneratedHygiene.check(input(history = null))
        assertEquals(emptyList<Finding>(), f)
    }

    @Test
    fun `台账多一个制表符按行号点名`() {
        val bad = ledgerOk.replace("E\t1\t甲\t2020", "E\t1\t甲\t2020\tX")
        val p = GeneratedHygiene.ledgerProblems(bad)
        assertEquals(1, p.size)
        assertTrue("要带行号：$p", p[0].contains("第 2 行"))
    }

    @Test
    fun `台账 verdict 写错也要按行点名`() {
        val p = GeneratedHygiene.ledgerProblems(ledgerOk.replace("notred", "not-red"))
        assertEquals(1, p.size)
        assertTrue(p[0].contains("verdict"))
    }

    @Test
    fun `模型解析不了就停而不是继续吐一串假问题`() {
        val f = GeneratedHygiene.check(input(modelText = "这不是模型\n"))
        assertEquals("只报一条：$f", 1, f.size)
        assertTrue(f[0].fatal && f[0].file.contains("filter_model.txt"))
    }

    @Test
    fun `真仓库五件互校当前全绿`() {
        val root = trainerRepoRoot()
        val f = GeneratedHygiene.scan(root)
        assertEquals("盘上生成件不自洽：\n" + GeneratedHygiene.format(f), emptyList<Finding>(), f.filter { it.fatal })
    }

    /** 实盘锚点：这四个数是 2026-10-26 从文件里读出来的，不是抄 spec */
    @Test
    fun `真仓库的读数就是这几个数`() {
        val root = trainerRepoRoot()
        val model = FilterModel.parse(trainerRepoFile("app", "src", "main", "assets", "filter_model.txt").readText(Charsets.UTF_8))
        assertEquals(871, model.meta.getValue("pos_count").toInt())
        assertEquals(178, model.meta.getValue("neg1_count").toInt())
        assertEquals(32, model.meta.getValue("neg2_count").toInt())
        assertEquals(1500, model.weights.size)
        assertEquals(1.01, model.blockThreshold, 1e-9)
        assertEquals(46011, trainerRepoFile("app", "src", "main", "assets", "filter_model.txt").length().toInt())
    }
}
```

`Finding` 是 `GeneratedHygiene` 的嵌套类，上面 `emptyList<Finding>()` 那两处要写全名
`emptyList<GeneratedHygiene.Finding>()`（或在文件顶 `import ... GeneratedHygiene.Finding` 不行——嵌套类要用限定名）。
实现时统一在测试文件顶加 `private typealias Finding = GeneratedHygiene.Finding`，别把断言写成一长串限定名。

`ToolBoundaryTest.kt`：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/** spec §12.2：这四条边界是「永远不许长出来」的，所以只能靠扫源码钉住，不能靠自觉 */
class ToolBoundaryTest {

    private val bannedInTaskArgs = listOf("git", "push", "commit", "tag", "assemble", "bundle", "install", "adb", "pm")

    @Test
    fun `重训只调训练与出包门不许顺手出包或提交`() {
        (Retrain.TRAIN_TASKS + Retrain.GATE_TASKS).forEach { arg ->
            bannedInTaskArgs.forEach { banned ->
                assertFalse("任务参数里不许出现 [$banned]：$arg", arg.contains(banned, true))
            }
        }
    }

    @Test
    fun `trainer 主源码里没有 git 与设备安装的调用形状`() {
        val dir = trainerRepoFile("tools", "trainer", "src", "main", "kotlin", "com", "redtv", "tv", "trainer")
        val hits = (dir.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }).flatMap { f ->
            f.readText(Charsets.UTF_8).lineSequence()
                .withIndex()
                .filter { (_, l) -> l.contains("\"git\"") || l.contains("\"push\"") || l.contains("\"installRelease\"") || l.contains("\"assembleRelease\"") || l.contains("Runtime.getRuntime().exec(") }
                .map { (i, l) -> "${f.name}:${i + 1} ${l.trim()}" }
                .toList()
        }.toList()
        assertEquals("出现被禁的调用形状：\n${hits.joinToString("\n")}", emptyList<String>(), hits)
    }

    @Test
    fun `出厂阈值仍然钉死在 1.01`() {
        assertEquals(1.01, FilterModel.DISABLED_THRESHOLD, 1e-9)
    }
}
```

两条断言的分工要写清（注释也带上）：**任务参数**那条查的是「实际会被执行的字符串」，改一行任务名就红；
**源码形状**那条只认 ASCII 引号包住的命令词，所以 `println("…不 push…")` 这种中文提示不会误伤——
代价是它抓不到把命令拆成变量拼出来的写法。这就是这条守卫的边界，别当成万能。

`ReviewPageTest` +1、`ReviewSessionTest` +1（Task 4 缺的负向）：

```kotlin
    @Test
    fun `四条清零判据断一条就是还没清零`() {
        val base = Panel(
            suspects = 0, unruled = 0, debt = 0, pendingInstall = 3, effective = 21,
            assetLiveDevicePurged = 1, gateGreen = true, queueLeft = 0, clear = true
        )
        assertTrue(ReviewPage.panel(base).contains("可以收工"))
        val red = base.copy(gateGreen = false, clear = false)
        val html = ReviewPage.panel(red)
        assertTrue("回测红就不能写可以收工", html.contains("还没清零"))
        assertFalse(html.contains("可以收工"))
        assertTrue("回测那一格要写红字", html.contains("最近一次回测 红"))
    }
```

`ReviewSessionTest` 那条（挂在 Task 4 已有的 harness 上，`gateGreen` 由 harness 注入）：

```kotlin
    @Test
    fun `只有回测不绿时也不能收工`() {
        val h = harness(gateGreen = false)
        // 队列裁空、欠账清零，但最近一次回测不绿
        val p = h.session.panel()
        assertEquals(0, p.suspects)
        assertEquals(0, p.debt)
        assertEquals(0, p.queueLeft)
        assertFalse("clear 必须是四条与门，回测绿也算一条", p.clear)
    }
```

- [ ] **Step 2: 跑到 RED**

Run: `bash ./gradlew --offline :tools:trainer:test --tests "com.redtv.tv.trainer.ProcessFlowTest" --tests "com.redtv.tv.trainer.GeneratedHygieneTest" --tests "com.redtv.tv.trainer.ToolBoundaryTest" --tests "com.redtv.tv.trainer.ReviewPageTest" --tests "com.redtv.tv.trainer.ReviewSessionTest"`
Expected: FAIL——`unresolved reference: ProcessFlow` / `GeneratedHygiene`，编译失败，一条测试都没跑。
贴 `BUILD FAILED` + 前两行 `e: file:` 报错原文。

- [ ] **Step 3: 实现 `ProcessFlow.kt`**

```kotlin
package com.redtv.tv.trainer

import java.io.File

/**
 * spec §12.1：MOD-1 闭环是**固定流程**，不是这个工具的一次性产物——所以它得写进项目指令文件，
 * 而且写进去的措辞要能被机器核对。
 *
 * 指令文件在工作区根 `agents.md`，`redtv-tv/` 里没有同名文件，**它不进 git**。所以：
 * - 仓库内的单测只能校验纯函数（喂夹具文本），也就是 [check]；
 * - 真文件的校验挂在 `review` 启动那一刀上（[checkReal]），清洁检出没有这个文件时只提示、不判死。
 * 这条限制登记为缺口 `REVLOOP-GAP-AGENTS`，不做「往仓库里复制一份 agents.md 再比」的假闭环——
 * 复制进去的那一份没人会改，它绿不说明工作区那一份还写着流程。
 */
internal object ProcessFlow {

    const val NAME = "影视内容过滤闭环"

    /**
     * 必须**按顺序**出现，每一条都是「少它流程就走不通」的那句话，不是装饰。
     * `review_purges.tsv` 等五件在正文里露过两次脸（第 2 步的清退括号里、生成件清单里），
     * 所以 [check] 是从上一条命中处往后找——全文 indexOf 会让清单条目「提前满足」。
     */
    val REQUIRED = listOf(
        "## 影视内容过滤闭环（MOD-1，内容类改动必走）",
        ":tools:trainer:review",
        "强制从设备重拉片库",
        "不留当场双路清退",
        "四道门槛全绿",
        "存疑 0、未裁 0、清退欠账 0、最近一次回测绿",
        "只对内容改动生效",
        "含内容改动的正式交付包必须在清零后打",
        "生成件不许手改",
        "review_purges.tsv",
        "mod1_corpus.tsv",
        "filter_model.txt",
        "backtest.md",
        "retrain_history.tsv",
        "唯一的人手裁决账本",
        "工具不提交、不 push、不装机"
    )

    /** 空清单 = 合规。每条问题自己说清是「缺句」还是「顺序不对」 */
    fun check(text: String): List<String> {
        val out = ArrayList<String>()
        var from = 0
        for (s in REQUIRED) {
            val at = text.indexOf(s, from)
            if (at >= 0) {
                from = at + s.length
                continue
            }
            val anywhere = text.indexOf(s)
            out.add(
                if (anywhere < 0) "缺句：[$s]"
                else "顺序不对：[$s] 全文只在第 $anywhere 字出现过，在前一条之后找不到"
            )
        }
        return out
    }

    /** 仓库根的上一级——工作区根。路径由 root 派生，不写盘符（ZX-1 可移植性守卫） */
    fun agentsFile(repoRoot: File): File = File(repoRoot.parentFile, "agents.md")

    /** null 表示这台机器上没有工作区根指令文件（清洁检出）：调用方只能提示，不能据此判死 */
    fun checkReal(repoRoot: File): List<String>? {
        val f = agentsFile(repoRoot)
        return if (f.isFile) check(f.readText(Charsets.UTF_8)) else null
    }

    fun format(problems: List<String>): String = problems.joinToString("\n") { "  ! 流程节：$it" }
}
```

- [ ] **Step 4: 实现 `GeneratedHygiene.kt`**

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import java.io.File

/**
 * D12「生成件不许手改」的机器化（spec §12.1 末段）。
 *
 * 单看一份生成件分不清「手改」和「教材本来就该随裁决演进」。**抓得住的只有一种**：同一件事实
 * 被两处各记一次，而且两处由同一次运行写出。`train` 一次跑同时写模型、教材派生表、回测报告，
 * 三处都带 pos/neg1/neg2，报告和模型文件又各自记了模型的 md5、体积、特征数；派生表则和台账
 * 是同一份负裁决的两面。手改任一边，另一（两）边就对不上。
 *
 * 所以这里是**跨件互校**，不是「和上一次运行比差异」——后者天天报警。
 * 唯一的例外：`mod1_corpus.tsv` 与**当前**裁决源之间允许有时间差（裁决改完到下一次 `train` 之间
 * 必然落后）。那种不一致只报「过期」（fatal=false，提示该重训），也绝不报「手改」。
 * 这条区别就是 [Finding.fatal] 存在的唯一理由。
 *
 * 除 [scan] 之外不做 IO：六份文本由调用方读盘喂进来，判定才是可测的。
 */
internal object GeneratedHygiene {

    data class Finding(val file: String, val problem: String, val fatal: Boolean)

    const val LEDGER_HEADER = "pool\tid\ttitle\tyear\tsynmatch\tverdict\tnote\tlabeled_at"
    const val LEDGER_COLUMNS = 8

    data class Input(
        val modelText: String,
        val modelBytes: Int,
        val modelMd5: String,
        val corpusText: String,
        /** null = 现在重算不出来（asset 库读不到）；这种情况**不许**冒充成「过期」 */
        val corpusFresh: String?,
        val reportText: String,
        val ledgerText: String,
        val purgeDisk: String?,
        /** null = 台账读不出来，派生表没法互校（台账那条问题会另行点名） */
        val purgeDerived: String?,
        val history: String?
    )

    private val MD5_LINE = Regex("- md5：\\*\\*([0-9a-f]{32})\\*\\*")
    private val SIZE_LINE = Regex("- 体积：\\*\\*(\\d+) B\\*\\*")
    private val FEATURES_LINE = Regex("- 特征数：(\\d+)，出厂 `block_threshold=([0-9.]+)`")

    fun check(i: Input): List<Finding> {
        val out = ArrayList<Finding>()

        val model = runCatching { FilterModel.parse(i.modelText) }.getOrNull()
        if (model == null) {
            out.add(Finding(PATH_MODEL, "模型文件解析失败：不像 :tools:trainer:train 写出来的样子", true))
            // 后面每一条都要读它，先停——继续吐出来的只会是一串假问题
            return out
        }
        if (model.blockThreshold != FilterModel.DISABLED_THRESHOLD) {
            out.add(Finding(PATH_MODEL, "block_threshold=${model.blockThreshold}，出厂只能是 ${FilterModel.DISABLED_THRESHOLD}（spec §12.2：开关只能由用户另裁）", true))
        }

        // 1) 模型 meta 自己内部：feature_count vs 实际片数
        val declaredFeatures = model.meta["feature_count"]?.toIntOrNull()
        if (declaredFeatures == null) {
            out.add(Finding(PATH_MODEL, "模型 meta 里读不到 feature_count", true))
        } else if (declaredFeatures != model.weights.size) {
            out.add(Finding(PATH_MODEL, "meta 自报特征数 $declaredFeatures，实际片数 ${model.weights.size}", true))
        }

        // 2) 模型 vs 报告 §7：md5、体积、特征数、阈值字面
        MD5_LINE.find(i.reportText)?.groupValues?.get(1).let {
            when {
                it == null -> out.add(Finding(PATH_REPORT, "报告 §7 读不出 md5 那行", true))
                it != i.modelMd5 -> out.add(Finding(PATH_REPORT, "报告写 md5=$it，盘上模型算出来是 ${i.modelMd5}", true))
            }
        }
        SIZE_LINE.find(i.reportText)?.groupValues?.get(1)?.toIntOrNull().let {
            when {
                it == null -> out.add(Finding(PATH_REPORT, "报告 §7 读不出体积那行", true))
                it != i.modelBytes -> out.add(Finding(PATH_REPORT, "报告写体积 $it B，模型文件实测 ${i.modelBytes} B", true))
            }
        }
        FEATURES_LINE.find(i.reportText)?.let { m ->
            val reported = m.groupValues[1].toIntOrNull()
            if (reported != model.weights.size) {
                out.add(Finding(PATH_REPORT, "报告写特征数 $reported，模型实测 ${model.weights.size}", true))
            }
        } ?: out.add(Finding(PATH_REPORT, "报告 §7 读不出「特征数 …出厂 block_threshold=…」那行", true))

        // 3) 报告 §1 vs 模型 meta vs 教材表——三个来源同一组数
        val tb = runCatching { Retrain.textbookCounts(i.reportText) }.getOrNull()
        if (tb == null) {
            out.add(Finding(PATH_REPORT, "报告 §1 三行读不出来，教材规模没法互校", true))
        } else {
            val metaPos = model.meta["pos_count"]?.toIntOrNull()
            val metaNeg1 = model.meta["neg1_count"]?.toIntOrNull()
            val metaNeg2 = model.meta["neg2_count"]?.toIntOrNull()
            if (metaPos == null || metaNeg1 == null || metaNeg2 == null) {
                out.add(Finding(PATH_MODEL, "模型 meta 缺 pos_count/neg1_count/neg2_count 之一", true))
            } else {
                val fromModel = Retrain.Textbook(metaPos, metaNeg1, metaNeg2)
                val fromCorpus = Retrain.Textbook(
                    layerRows(i.corpusText, "pos"), layerRows(i.corpusText, "neg1"), layerRows(i.corpusText, "neg2")
                )
                if (fromModel != fromCorpus) {
                    out.add(Finding(TrainingCorpus.PATH_OUT, "教材表 ${fromCorpus.pos}/${fromCorpus.neg1}/${fromCorpus.neg2} 与模型 meta ${fromModel.pos}/${fromModel.neg1}/${fromModel.neg2} 不符", true))
                }
                if (fromCorpus != tb) {
                    out.add(Finding(PATH_REPORT, "报告 §1 ${tb.pos}/${tb.neg1}/${tb.neg2} 与教材表 ${fromCorpus.pos}/${fromCorpus.neg1}/${fromCorpus.neg2} 不符", true))
                }
            }
        }

        // 4) 台账：唯一允许手改的文件，所以只查手改有没有把格式改坏
        ledgerProblems(i.ledgerText).forEach {
            out.add(Finding(ReviewLedger.PATH, it, true))
        }

        // 5) 派生表 vs 台账投影：半截写与手改都在这条上露头，都是致命
        if (i.purgeDerived == null) {
            out.add(Finding(ReviewPurgeTable.PATH, "台账读不出来，派生表没法与它互校（先修台账）", false))
        } else {
            ReviewPurgeTable.drift(i.purgeDisk, i.purgeDerived)?.let {
                out.add(Finding(ReviewPurgeTable.PATH, "派生表与台账推出的表不一致：$it", true))
            }
        }

        // 6) 历史表：还没生成过不是问题；生成了就必须结构完整、末行 md5 等于盘上模型
        if (i.history != null) {
            val first = i.history.lineSequence().firstOrNull { it.isNotBlank() }
            if (first != Retrain.HEADER) {
                out.add(Finding(Retrain.PATH_HISTORY, "表头与 Retrain.COLUMNS 不一致（生成件被手改或版本混了）", true))
            } else {
                i.history.split("\n").filter { it.isNotBlank() }.drop(1).forEachIndexed { n, line ->
                    val cells = line.split('\t')
                    if (cells.size != Retrain.COLUMNS.size) {
                        out.add(Finding(Retrain.PATH_HISTORY, "第 ${n + 2} 行 ${cells.size} 列，应为 ${Retrain.COLUMNS.size} 列", true))
                    }
                }
                if (!Retrain.gateGreen(i.history, i.modelMd5)) {
                    out.add(Finding(Retrain.PATH_HISTORY, "末行 md5 与盘上模型不符，或未吸收不为 0：要么手改了模型/历史，要么最近一次重训没落地", true))
                }
            }
        }

        // 7) 教材表 vs 当前裁决源：这一条永远是「过期」，不是「手改」
        if (i.corpusFresh == null) {
            out.add(Finding(TrainingCorpus.PATH_OUT, "教材重算失败（asset 库读不到或裁决源坏了）：这条不判手改", false))
        } else if (i.corpusText != i.corpusFresh) {
            out.add(Finding(TrainingCorpus.PATH_OUT, "教材表与当前裁决源不一致：过期（改过裁决还没重训），下一次 train 会整体重写", false))
        }

        return out
    }

    /** 教材表里某一层的行数（表头/注释不算） */
    private fun layerRows(corpusText: String, layer: String): Int = corpusText.lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .count { it.split('\t').firstOrNull() == layer }

    /**
     * 台账是**唯一允许手改**的文件，所以这里不判内容对不对，只判手改有没有把格式改坏。
     * 一次报全（不抛第一个）：这种检查的价值在于让人一眼看到坏了几行。
     * `ReviewLedger.parse` 用 `>= 8` 是给读旧行留的宽松；这里反过来用 `!= 8`——
     * 多出来的列只能是有人在编辑器里敲了制表符，2026-10-26 实测盘上 223 行数据全是整 8 列。
     */
    fun ledgerProblems(text: String): List<String> {
        val bad = ArrayList<String>()
        for ((i, raw) in text.split("\n").withIndex()) {
            val line = raw.removeSuffix("\r")
            if (line.isBlank() || line.startsWith("#")) continue
            if (line == LEDGER_HEADER) continue
            val c = line.split('\t')
            if (c.size != LEDGER_COLUMNS) {
                bad.add("第 ${i + 1} 行 ${c.size} 列（台账一行 $LEDGER_COLUMNS 列）：[${line.take(60)}]")
            } else if (Verdict.values().none { it.wire == c[5] }) {
                bad.add("第 ${i + 1} 行 verdict=[${c[5]}] 不是 ${Verdict.values().joinToString("/") { v -> v.wire }} 之一")
            }
        }
        return bad
    }

    /**
     * 读盘版。依赖工作目录 = 仓库根（`train`/`review`/`test` 三个任务的 workingDir 都钉在 rootDir），
     * 因为 `TrainingCorpus.build()` 内部用的是相对路径。
     */
    fun scan(root: File): List<Finding> {
        fun read(rel: String): String = File(root, rel).readText(Charsets.UTF_8)
        fun exists(rel: String): Boolean = File(root, rel).isFile

        val modelBytes = File(root, PATH_MODEL).readBytes()
        val ledger = read(ReviewLedger.PATH)
        val negatives = runCatching { ReviewLedger.negativesOf(ReviewLedger.parse(ledger)) }.getOrNull()
        return check(
            Input(
                modelText = String(modelBytes, Charsets.UTF_8),
                modelBytes = modelBytes.size,
                modelMd5 = md5(modelBytes),
                corpusText = read(TrainingCorpus.PATH_OUT),
                corpusFresh = runCatching { TrainingCorpus.toTsv(TrainingCorpus.build()) }.getOrNull(),
                reportText = read(PATH_REPORT),
                ledgerText = ledger,
                purgeDisk = if (exists(ReviewPurgeTable.PATH)) read(ReviewPurgeTable.PATH) else null,
                purgeDerived = negatives?.let { runCatching { ReviewPurgeTable.derive(it) }.getOrNull() },
                history = if (exists(Retrain.PATH_HISTORY)) read(Retrain.PATH_HISTORY) else null
            )
        )
    }

    fun format(findings: List<Finding>): String {
        if (findings.isEmpty()) return "  生成件跨件互校：全绿"
        return findings.joinToString("\n") { "  ${if (it.fatal) "!" else "-"} ${it.file}：${it.problem}" }
    }
}
```

三处**必须在实现时当场验**、不能凭 spec 想象的点：

1. `Retrain.Textbook` 是数据类，`!=` 比较才有意义（Task 6 定义的就是 `data class`）；如果 Task 6 落地时
   把它改成了普通 class，本任务的三条互校会永远报不符——那时改的是 `Textbook`，不是这里。
2. `Retrain.gateHistory` 里那句「或未吸收不为 0」：`gateGreen` 的两个条件（末行 md5 == 盘上模型、第 9 格 == 0）
   在一条 finding 文案里合并了，**别为了拆成两条而给 `gateGreen` 加参数**——Task 6 的 M5/M6 变异正是分别打这两个条件的。
3. `layerRows` 用 `split('\t').firstOrNull() == layer`：教材表第 1 列就是 layer，Task 4 的 `TrainingCorpus.toTsv`
   已核实（实盘 `app/src/test/resources/mod1_corpus.tsv` 第 1 列取值只有 `pos/neg1/neg2`，行数 871/178/32）。

- [ ] **Step 5: 写工作区根 `agents.md` 那一节 + 接 `ReviewMain`**

**(a) `agents.md`**：在文件**末尾**追加下面这一节，与 Step 1 `ProcessFlowTest.good` 夹具**逐字一致**
（差一个空格 `ProcessFlowTest` 就红；这一步是「写文档」，不是「写代码顺便提一句」）：

```markdown
## 影视内容过滤闭环（MOD-1，内容类改动必走）

新增/恢复条目、改分类与黑名单、清退、重训模型，一律按同一顺序：

1. `bash ./gradlew --offline :tools:trainer:review` 开窗口，强制从设备重拉片库；
2. 逐条裁决「留 / 不留」；不留当场双路清退（labels → asset 墓碑 → `review_purges.tsv`）；
3. 批次收尾点「重训 + 回测」，四道门槛全绿才算通过；
4. 收工面板必须同时显示：存疑 0、未裁 0、清退欠账 0、最近一次回测绿。

只对内容改动生效；日常构建、临时验证包、纯代码修复不受本条约束。含内容改动的正式交付包必须在清零后打。

生成件不许手改：`review_purges.tsv`、`mod1_corpus.tsv`、`filter_model.txt`、`backtest.md`、
`retrain_history.tsv` 全部由工具生成；`labels.tsv` 是唯一的人手裁决账本。工具不提交、不 push、不装机。
```

追加后立刻跑 `ProcessFlowTest`，再用 `tail -14 agents.md` 核对落盘（Edit 有可能给出过期视图）。
**这一节不许进 git**（文件本来就在仓库外），Step 7 报告里要写清「`agents.md` 已改、不在提交面」。

**(b) `ReviewMain.kt`**：在 `--derive-table` 分支之后、`val props = runCatching { … local.properties … }` 之前插入——
顺序的理由是**别为一次脏仓库把设备上的采集停一轮**（force-stop 在 preflight 之后就会发生）：

```kotlin
    if (args.contains("--hygiene")) {
        val f = GeneratedHygiene.scan(root)
        println(GeneratedHygiene.format(f))
        if (f.any { it.fatal }) {
            println("hygiene: FAIL（致命 ${f.count { it.fatal }} 条，提示 ${f.count { !it.fatal }} 条）")
            kotlin.system.exitProcess(1)
        }
        println("hygiene: OK")
        return
    }

    val hygiene = GeneratedHygiene.scan(root)
    if (hygiene.isNotEmpty()) println("开工前生成件互校：")
    println(GeneratedHygiene.format(hygiene))
    require(hygiene.none { it.fatal }) {
        "生成件卫生检查没过（致命 ${hygiene.count { it.fatal }} 条）：先弄清是谁手改了哪一件，再开窗口"
    }
    val flow = ProcessFlow.checkReal(root)
    if (flow == null) {
        println("提示：工作区根没有 agents.md（清洁检出），MOD-1 流程节这一轮没被校验")
    } else {
        if (flow.isNotEmpty()) println(ProcessFlow.format(flow))
        require(flow.isEmpty()) { "工作区根 agents.md 的「${ProcessFlow.NAME}」节不完整：照 spec §12.1 补回去" }
    }
```

`--hygiene` 的退出码只由 fatal 决定（教材过期不是错误，是「该重训」的提示）。这两段插在
`outRoot` 计算之后，所以 `--derive-table` 那条早退分支仍然最先、且不会被卫生检查挡回去——
派生表本身就是卫生检查的输入之一，顺序反了会自己咬自己。

- [ ] **Step 6: 验证 GREEN**

1. 聚焦：`bash ./gradlew --offline :tools:trainer:test --tests "com.redtv.tv.trainer.ProcessFlowTest" --tests "com.redtv.tv.trainer.GeneratedHygieneTest" --tests "com.redtv.tv.trainer.ToolBoundaryTest" --tests "com.redtv.tv.trainer.ReviewPageTest" --tests "com.redtv.tv.trainer.ReviewSessionTest"`
   → 贴 `tests=` / `failures=` / `errors=`。
2. 全模块：`bash ./gradlew --offline :tools:trainer:test` → 只允许条数增加、0 失败。
3. `bash ./gradlew --offline :app:testReleaseUnitTest` → 0 失败（本任务只读 app 侧 `FilterModel`，不动它）。
4. 实跑卫生模式：`bash ./gradlew --offline :tools:trainer:review --args="--hygiene"`
   Expected: `hygiene: OK`，且**终端里不许出现 `adb`** —— 这条模式必须在 preflight 之前就 return。
   再用 `bash ./gradlew --offline :tools:trainer:review --args="--hygiene" ; echo rc=$?` 读退出码，应为 `rc=0`。
5. 人为造一次脏：把 `app/src/main/assets/filter_model.txt` 复制成 `.bak`（`cp`），改报告 §7 的 md5 一个字符，
   跑第 4 条 → Expected: `hygiene: FAIL（致命 1 条…）`、`rc=1`；**立刻 `cp` 回来并 `md5sum` 核对等于 `9c2b178b…`**，
   再跑一次第 4 条确认回 `OK`。第 5 条动的是工作树里的既有文件，做完必须当场证明还原干净（`git status --porcelain` 空）。

- [ ] **Step 7: 变异取证（每条改完必须看到点名的用例变红，改回后再跑一次全绿）**

先 `rm -rf tools/trainer/build/test-results`，避免上一轮失败 XML 冒充证据。

| # | 变异 | 必须变红的用例 | 钉住的是哪条口径 |
|---|---|---|---|
| G1 | `ProcessFlow.check` 用全文 `indexOf(s)`（不从上一条往后找） | `同名短语提前出现不算数必须按顺序往后找` | §12.1 措辞的顺序即语义 |
| G2 | `checkReal` 文件不存在时回 `emptyList()` | `清洁检出没有 agents.md 时报 null 而不是空清单` | 没校验≠校验通过（不许假绿） |
| G3 | REQUIRED 里删掉「最近一次回测绿」那句 | `少了收工四件那句就点名它`（夹具仍写着它 → 变成缺句） | 清零判据四条 |
| G4 | `fatal` 一律传 `true`（教材过期也判死） | `教材落后于裁决只报过期不报手改也不拦开工` | 「改完裁决没重训」是常态不是错误 |
| G5 | `corpusFresh == null` 时当「相等」放过 | `教材重算不出来时不许冒充成过期` | 读不出来 ≠ 没问题 |
| G6 | 报告 md5 不符只 `println` 不进 `out` | `报告 md5 与盘上模型不符就是致命` | D12 手改探测 |
| G7 | 模型解析失败后继续跑后面的比较 | `模型解析不了就停而不是继续吐一串假问题` | 假问题串会掩盖真问题 |
| G8 | `ledgerProblems` 的 `!= LEDGER_COLUMNS` 改成 `<` | `台账多一个制表符按行号点名` | 多列也是坏行 |
| G9 | `layerRows` 把表头 `layer` 也算进去（不过滤第 1 列） | `自洽的五件一个问题也没有`（每层多算表头行→与 meta 不符） | 三源同数的口径 |
| G10 | `gateGreen` 那条 finding 去掉（历史表不校 md5） | `历史表末行 md5 与盘上模型不符就是手改` | Task 6 口径 2 的另一半 |
| G11 | `ReviewSession.panel()` 的 `clear` 去掉 `&& gateGreen` | `只有回测不绿时也不能收工` | §12.1 第 4 步四件同真 |
| G12 | `Retrain.GATE_TASKS` 里塞 `assembleRelease` | `重训只调训练与出包门不许顺手出包` | §12.2 不出包 |
| G13 | `ReviewMain` 的卫生检查改成只 println 不 require | （无自动化用例，靠 Step 6 第 5 条的 `rc=1` 实跑证明） | 见下面「无牙登记」 |

**无牙登记**：G13 这类「接线」不在任何单测里——`ReviewMain.main` 不可注入，只能靠 Step 6 第 5 条的一次实跑
（脏文件 → `rc=1`；还原 → `rc=0`）留证。Task 8 的端到端冒烟会再撞一次这条口。别把 Step 6 第 5 条写成「已通过」，
它是**一次性实测**，不进常驻套件。

- [ ] **Step 8: 请示提交**

报：Task 7 完成——`ProcessFlowTest` 5、`GeneratedHygieneTest` 15、`ToolBoundaryTest` 3、
`ReviewPageTest`/`ReviewSessionTest` 各 +1；变异 12 条变红 + 1 条无牙登记 + 1 条一次性实测（含还原核对）；
工作区根 `agents.md` 已追加流程节（**不在提交面**）。缺口 `REVLOOP-GAP-AGENTS` 已登记。
**是否提交（不 push、不打版、不装机）**。
未获放行不 `git commit`。

### 落地时对计划的修正（Task 7 段，编号续 Task 6 段）

24. **`GeneratedHygieneTest` 实为 16 条**（Step 8 报数写 15 是笔误）：`ProcessFlowTest` 5、`ToolBoundaryTest` 3、
    `ReviewPageTest` 16、`ReviewSessionTest` 25，均与计划一致。
25. **G8 原用例无牙，必须换测点**：原夹具把多出的一列插在行中间（`E\t1\t甲\t2020` → `…\tX`），9 列时 `c[5]`
    由 `notred` 变成 `未比`，被 verdict 分支先抓住，`!=` 改成 `<` 时用例照样绿。改为在**行尾**追加列
    （`2026-10-26T10:00` → `2026-10-26T10:00\tX`）后 verdict 位置不动，只有列数分支能抓到；变异才点名叫红。
26. **G9 红面比点名宽**：`.count()` 让 9 条用例同时变红，点名那条在内；变异有效但失败面不是单点。
27. **G1 需要两段式断言才有牙**：只断言「缺句被点名」时全文 `indexOf` 也能满足；
    实际用例同时钉住「同名短语提前出现不算数」（`REQUIRED` 逐条从上一条命中处往后找）。
28. **三源互校要补 `fromModel != tb`**：只比模型与台账不够，教材报告的阈值也必须与模型一致，
    否则「模型换了、台账没重派生」会被放过。
29. **历史表 finding 的文案要含 `retrain_history`**：同目录还有其他表，点名到文件才可操作。
30. **G9 的实现变异用 `.count()`**（而非「表头也算进去」的字面写法）：效果等价、改动最小。
31. **`ToolBoundaryTest` 取目录不能用 `trainerRepoFile`**：该辅助函数隐含 `isFile` 约束，取不到目录；
    扫仓库根要走 `trainerRepoRoot()`。
32. **`ReviewSessionTest` 的夹具形态**是 `Harness(emptyList(), gateGreen = false)`：
    G11 的点名用例靠这个入口造「其余三件都真、只有回测不绿」的局面。
33. **工作区根 `agents.md` 不在 git 仓库内**：流程节已逐字追加，但它不属于提交面，也不许 `git add`；
    清洁检出时 `ProcessFlow.checkReal` 返回 `null`（提示行不拦开工），缺口登记为 `REVLOOP-GAP-AGENTS`。

---

### Task 8: 门禁与冒烟（四道门 + 三条可自动化的冒烟 + 人工键盘冒烟 + 双轴自查）

**Files:**

- Create: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Q6Report.kt`（读 `scoreLibrary` 那份 markdown 的纯解析口）
- Create: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/Q6ReportTest.kt`
- Create: `docs/superpowers/specs/evidence/2026-10-26-review-loop/smoke.md`（四条冒烟 + 四道门的**当场读数**落盘；
  与 Task 6 报告、`retrain_history.tsv` 同目录，别另开一份目录）
- Modify: `docs/PROJECT_GUIDE.md`（§9.2 常用命令补 `:tools:trainer:review`；§10 门禁表补「生成件互校」一行）
- Modify: `docs/superpowers/plans/2026-10-26-mod1-review-loop.md`（本文件末尾追加「执行结果」段）

**Interfaces:**

- Consumes（不新增定义）：`PATH_MODEL`、`TrainingCorpus.PATH_DB`、`ScoreLibrary.DEFAULT_THRESHOLD`、
  `ScoreLibrary` 那份报告的**生成入口**（`ScoreLibrary.kt:126` 的顶层 `main(args)`，只能反射调，见下）、
  `LibrarySource.readRows(File)`、`FilterModel.parse/score`、
  `Retrain.suspectsAt/controlHitAt/LINE_090`、`VideoRow.live/key/numericId`、`trainerRepoRoot()/trainerRepoFile(vararg)`、`md5(bytes)`

**为什么报告侧只能反射调、不能直接写 `main(...)`**：`:tools:trainer` 这个包里**有两个同签名的顶层
`fun main(args: Array<String>)`**——`ScoreLibrary.kt:126` 和 `TrainMain.kt:20`（两个 Gradle JavaExec 任务各自的文件门面
`ScoreLibraryKt` / `TrainMainKt`，JVM 层不冲突，所以模块照样编得过）。后果是：第三个文件里裸写 `main(arrayOf(...))`
是**重载歧义**、`import com.redtv.tv.trainer.main` 是**冲突导入**，两种写法都编译不过；
而 Kotlin 源码又不许把文件门面类 `ScoreLibraryKt` 当标识符引用（那是 Java 侧的名字）。
所以测试里用 `Class.forName("com.redtv.tv.trainer.ScoreLibraryKt")` 反射调那一次 `main`——
**这是「不改 `ScoreLibrary` 一行」这条硬约束逼出来的写法，不是偷懒**。
反射会把 `require(...)` 的失败包成 `InvocationTargetException`，本用例不需要断异常（脏输入的用例走的是解析口），
调用的 `IllegalArgumentException` 原样抛出即可让用例红。
- Produces：
  - `Q6Report.View(threshold: Double, live: Int, tomb: Int, suspectIds: Set<Long>, controlHit: Int)`
  - `Q6Report.parse(md: String, expectThreshold: Double): View`
  - `Q6Report.align(r: View, rows: List<VideoRow>, m: FilterModel): List<String>`（空＝两条实现对得上）

**为什么本任务还要落一个生产侧解析口**：spec §13.3 把「两条独立实现互相校验」列成一次性冒烟，
但一次性眼看对齐不可回归——下一次谁改了 `ScoreLibrary` 的表头、§2 与 §3 的排版，这道校验就静默失效。
所以把它升成常驻用例（本计划「Spec 之外」第 4 处新增）。解析必须落在 main 源里才谈得上变异取证：
`Task 6` 已经为同一件事开过先例（`Retrain.holdoutRows` 按 §4 分节取数，教训在 spec 记录里——
全文扫正则一次能读到 100+ 行假阈值表）。**`ScoreLibrary` 本体一行不改**（功能不变 + UI 不变）。

**两侧口径对照表（写死在这里，实现者不必再猜）：**

| 维度 | 报告侧（`ScoreLibrary`） | 闭环侧（`LibrarySource` + `Retrain`） | 怎么比 |
|---|---|---|---|
| 活条目 | SQL `deleted = 0 AND status = 1` | `VideoRow.live`（同一判据的另一份写法） | 计数相等 |
| 存疑（0.90） | markdown §2「不保留明细」各行 | `model.score(title) >= LINE_090` 的活条目 | **逐行比 id 集合**，不只比数 |
| 墓碑对照命中 | markdown §3「命中 **N 部**」 | `Retrain.controlHitAt` | 计数相等 |
| 库总行数 | `live + tomb` | `rows.size` | 相等；不等就点名差的那些行 |

两个坑先说清：

1. **明细行取 §2 那一节，不许扫全文**：§2 与 §3 用同一个 `appendRow` 版式，行形状一模一样；
   扫全文会把反向对照的前 50 条墓碑 id 混进存疑集合。取法＝`substringAfter("## 2. 不保留明细")` 再
   `substringBefore("## 3. 反向对照")`。
2. **行身份用 id 不用题名**：`ScoreLibrary.cell()` 会把制表符、换行、竖线压成空格再 trim，
   题名里带 `|` 的那几条（本项目实测有，见记忆 [[reference-foreign-jiandian-build]]：《征途》的预置库题名）
   两侧算出的折叠键会不一致。id 是 `Long`，不受清洗影响，才是同一个身份。

**起手实数（2026-10-26 本会话现场量，用于核对；跑的时候以当场读数为准）：**

| 读数 | 值 | 怎么量的 |
|---|---|---|
| asset 库活条目 | 879 | `platform-tools/sqlite3.exe` 直查**临时副本**：`SELECT COUNT(*) … WHERE deleted=0 AND status=1` |
| asset 库墓碑 | 466 | 同上 `deleted=1` |
| `deleted=0 且 status<>1`（拦停行） | **0** | 同上——这条决定下面「适用性守卫」今天会不会咬人 |
| 库总行数 | 1345 | 879 + 466 |
| 随包模型 | md5 `9c2b178b06425d4f10a924eb8eeae58e`、46,011 B、1,500 片 | `md5sum` + 行数 |
| 报告行式的样子 | `library=… live=1301 tomb=468 threshold=0.9000 dropped=139 controlHit=266` | 上一轮对**设备库**跑的 `scoreLibrary`（`docs/superpowers/specs/evidence/2026-10-18-mod1-q6/README.md:26`），只借格式，数字不是今天的 |

- [ ] **Step 1: 起手读数落盘（后面每一步都跟它比）**

```bash
date                                      # 时间戳一律现取，绝不凭记忆写
git rev-parse --short HEAD
md5sum app/src/main/assets/filter_model.txt \
       app/src/test/resources/mod1_corpus.tsv \
       docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md \
       app/src/main/assets/review_purges.tsv \
       docs/superpowers/specs/evidence/2026-10-26-review-loop/retrain_history.tsv
wc -l docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv
```

逐行原样抄进 smoke.md 第 1 节。`review_purges.tsv`、`retrain_history.tsv` 本轮可能还不存在：
`md5sum` 报 `No such file` 就照实记「起手不存在」，Step 11 的核对按「起手不存在 → 主树仍未落盘」判
（副本里造出来的生成件随副本一起丢弃，不拷回主树），
**不许**为了让 md5「相等」而提前跑一次工具把它们造出来。

- [ ] **Step 2: 写失败测试 `Q6ReportTest.kt`**

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.InvocationTargetException

/**
 * spec §13.3 冒烟②的常驻化：同一份库、同一条 0.90 线，两条互不复用代码的实现
 * （报告侧 `ScoreLibrary` 的 markdown、闭环侧 `LibrarySource` + `Retrain` 的行集合）
 * 必须给出同一批条目。对不上就是有一边错了。
 */
class Q6ReportTest {

    @JvmField @Rule val tmp = TemporaryFolder()

    /** 按 ScoreLibrary.renderMarkdown 的真实版式造的最小报告 */
    private fun report(
        live: Int, tomb: Int, threshold: String, control: Int, rows: List<String>
    ): String = buildString {
        append("# Q6 全库模型打分表（交人工复审）\n\n")
        append("- 库：`redtv.db` 活条目 ").append(live).append(" 部、墓碑 ").append(tomb).append(" 部\n")
        append("- 复审线 score ≥ ").append(threshold).append("：不保留 **").append(rows.size).append(" 部**（占活条目 1.7%）\n\n")
        append("## 1. 档位计数（放行线在这张表上画）\n\n| 阈值 | 不保留部数 | 占活条目 |\n|---|---|---|\n")
        append("| 0.9500 | 666 | 88.8% |\n")
        append("\n## 2. 不保留明细（共 ").append(rows.size).append(" 部，分数降序）\n\n")
        if (rows.isEmpty()) append("本轮无条目。\n") else {
            append("| # | id | 题名 | 年份 | 来源分类 | 分数 | 命中片段 |\n|---|---|---|---|---|---|---|\n")
            rows.forEachIndexed { i, r -> append(r).append('\n') }
        }
        append("\n## 3. 反向对照：已清退墓碑侧（模型成熟度读数）\n\n")
        append("墓碑共 ").append(tomb).append(" 部，同一条码路径、同一复审线下命中 **").append(control).append(" 部**（命中率 50.0%）。\n")
        if (control > 0) {
            append("### 反向对照明细（前 ").append(control).append(" 条）\n\n")
            append("| # | id | 题名 | 年份 | 来源分类 | 分数 | 命中片段 |\n|---|---|---|---|---|---|---|\n")
            (1..control).forEach { append("| ").append(it).append(" | 900").append(it).append(" | 墓碑 |  |  | 0.9900 | `片` |\n") }
        }
    }

    @Test
    fun `§2 明细只取第二节不把反向对照的墓碑混进来`() {
        val md = report(3, 2, "0.9000", 2,
            listOf("| 1 | 11 | 甲 | 2001 |  | 0.9500 | `片段` |", "| 2 | 22 | 乙 |  |  | 0.9100 | `片段` |"))
        val v = Q6Report.parse(md, 0.90)
        assertEquals(setOf(11L, 22L), v.suspectIds)
        assertEquals(3, v.live)
        assertEquals(2, v.tomb)
        assertEquals(2, v.controlHit)
    }

    @Test
    fun `本轮无条目那行就是零存疑而不是解析失败`() {
        val v = Q6Report.parse(report(3, 2, "0.9000", 0, emptyList()), 0.90)
        assertTrue("§2 写「本轮无条目。」时集合必须为空", v.suspectIds.isEmpty())
        assertEquals(0, v.controlHit)
    }

    @Test
    fun `读不到活条目那行就报错而不是回 0`() {
        val broken = report(3, 2, "0.9000", 0, emptyList())
            .replace("活条目 3 部、墓碑 2 部", "活条目 ?? 部、墓碑 2 部")
        val e = assertThrows(IllegalArgumentException::class.java) { Q6Report.parse(broken, 0.90) }
        assertTrue(e.message!!.contains("活条目"))
    }

    @Test
    fun `报告阈值与期望线不符就不许当成 0.90 用`() {
        val e = assertThrows(IllegalArgumentException::class.java) {
            Q6Report.parse(report(3, 2, "0.8500", 0, emptyList()), 0.90)
        }
        assertTrue("报错要报出两个数：${e.message}", e.message!!.contains("0.85") && e.message!!.contains("0.9"))
    }

    @Test
    fun `活加墓碑对不上库行数就点名差的那几行`() {
        val rows = listOf(
            row(1, "甲", "2001", live = true), row(2, "乙", null, live = true),
            row(3, "丙", "2003", live = false), row(4, "丁", "2004", live = true)
        )
        val md = report(3, 2, "0.9000", 0, emptyList())   // 报告说共 5 行，库里 4 行
        val problems = Q6Report.align(Q6Report.parse(md, 0.90), rows, flatModel)
        assertTrue("要报出行数差：$problems", problems.any { it.contains("行数") && it.contains("5") && it.contains("4") })
    }

    /**
     * 总数相等、只在「活/墓碑」这一维错位的情形必须单独点名。
     * 这条是 Step 6 里 X4（删掉 `a.live != b.live` 那条比较）的牙——上一条只动总数，删掉这一维照样绿。
     */
    @Test
    fun `总数相等但活这一维错位也要单独点名`() {
        val rows = listOf(
            row(1, "甲", "2001", live = true), row(2, "乙", null, live = true),
            row(3, "丙", "2003", live = false), row(4, "丁", "2004", live = false)
        )                                            // 闭环侧：活 2 + 墓碑 2 = 4
        val md = report(3, 1, "0.9000", 0, emptyList())   // 报告侧：活 3 + 墓碑 1 = 4，总数一样
        val problems = Q6Report.align(Q6Report.parse(md, 0.90), rows, flatModel)
        assertEquals("只许报活条目这一维：$problems",
            listOf("活条目数对不上：报告侧 3、闭环侧 2"), problems)
    }

    /**
     * 墓碑（反向对照）命中数是「模型成熟度」那条读数，也是判据，不许漂。
     * 这条是 X6（删掉 `a.controlHit != b.controlHit`）的牙。
     */
    @Test
    fun `墓碑对照命中数对不上也要点名`() {
        val rows = listOf(row(7, "甲", "2001", live = false))
        val md = report(0, 1, "0.9000", 2, emptyList())   // 报告说命中 2 部；闭环侧同一判据数到 0
        val problems = Q6Report.align(Q6Report.parse(md, 0.90), rows, flatModel)
        assertEquals("只许报墓碑命中这一维：$problems",
            listOf("反向对照命中数对不上：报告侧 2、闭环侧 0"), problems)
    }

    @Test
    fun `两条实现对同一份 asset 库给出同一批存疑条目`() {
        val db = trainerRepoFile(TrainingCorpus.PATH_DB)
        // 一律开副本：readTitles 自己会复制，但 LibrarySource.connect 是就地开库，
        // 在工作树里跑出 -wal/-shm 边车就是给 git 添乱（.gitignore 挡得住，验收挡不住）。
        val copy = File(tmp.root, "asset-copy.db")
        db.copyTo(copy, overwrite = true)
        val out = File(tmp.root, "q6").apply { mkdirs() }
        runScoreLibraryMain(arrayOf("--db", copy.path, "--out", out.path, "--threshold", "0.90"))
        val view = Q6Report.parse(File(out, "q6_review_table.md").readText(Charsets.UTF_8), 0.90)
        val rows = LibrarySource.readRows(copy)
        val model = FilterModel.parse(trainerRepoFile(PATH_MODEL).readText(Charsets.UTF_8))
        val problems = Q6Report.align(view, rows, model)
        assertEquals("两条实现不一致（报告侧 vs 闭环侧）：$problems", emptyList<String>(), problems)
        // 与生产计数对一次账：align 里那份「有意重复」的表达式不许和 Retrain 各漂各的
        assertEquals(Retrain.suspectsAt(model, rows, Retrain.LINE_090), view.suspectIds.size)
        assertEquals(Retrain.controlHitAt(model, rows, Retrain.LINE_090), view.controlHit)
    }

    private fun row(id: Long, title: String, year: String?, live: Boolean) = VideoRow(
        id = id.toString(), title = title, year = year, category = "", typeName = "",
        sourceName = "", description = "", episodeCount = 1, lineCount = 1, createTime = 0L,
        live = live, fromDevice = false
    )

    /**
     * 反射调 `ScoreLibrary.kt` 的顶层 `main`（报告侧的真实生成入口，一行都不改它）。
     * 非直调的原因写在 Task 8 开头的「为什么本任务还要落一个生产侧解析口」那段：
     * 同包里有 `TrainMain.kt` 的另一份同签名顶层 `main`，裸调是重载歧义、`ScoreLibraryKt` 又不是 Kotlin 标识符。
     */
    private fun runScoreLibraryMain(args: Array<String>) {
        val m = Class.forName("com.redtv.tv.trainer.ScoreLibraryKt")
            .getMethod("main", Array<String>::class.java)
        try {
            m.invoke(null, args)
        } catch (e: InvocationTargetException) {
            throw e.targetException   // 让 require 的 IllegalArgumentException 原样露出来，别裹成反射异常
        }
    }

    /** 权重表为空＝所有题名一律 0.5，落在 0.90 线下：夹具里存疑集合只由活/墓碑维度决定 */
    private val flatModel: FilterModel = FilterModel.parse(
        "pos_count=1\nneg1_count=1\nneg2_count=1\nfeature_count=0\nblock_threshold=1.01\n" +
            FilterModel.WEIGHTS_MARKER + "\n"
    )
}
```

临时目录用 JUnit4 的 `@JvmField @Rule val tmp = TemporaryFolder()`（上面已经在类里声明好，取 `tmp.root`）。
最后那条真库用例不新建任何脚本文件——它是 `:tools:trainer:test` 里的一条用例，不是 shell 脚本
（Global Constraints 的「禁止新建脚本文件」管的是往仓库/临时目录扔 `.ps1`/`.sh`，不是禁测试）。

**这条真库用例的代价先认下来**：一次跑要复制 15 MB 的 asset 库、把 1,345 行打一遍分，实测约 2–4 s。
它换来的是「表头一改、校验就哑」这类静默失效被套件天天盯着。若哪天它慢到拖累全量，
处理办法是加 `@Ignore` + 缺口登记，**不是**把断言放宽。

- [ ] **Step 3: 验证 RED**

Run: `bash ./gradlew --offline :tools:trainer:test --tests "com.redtv.tv.trainer.Q6ReportTest"`
Expected: 编译失败（`Q6Report` 未定义）→ 记 `error:` 行数与非零退出码。
若直接 PASS 说明用例没被编进来，回来查 `--tests` 过滤串，别往下走。

- [ ] **Step 4: 实现 `Q6Report.kt`**

包名写 `com.redtv.tv.trainer`，**别写成 `com.redtv.tv.core.trainer`**：那样会静默落到
`tools/trainer/build.gradle.kts` 的 include 白名单（`com/redtv/tv/trainer/**`）之外，main 不编、
test 报未解析引用，排查方向正好被那段注释预言了。新增文件不必改 build。

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import java.util.Locale

/**
 * 读 `scoreLibrary` 那份 markdown 的**只读**解析口（spec §13.3 冒烟②）。
 *
 * 存在的理由只有一条：报告侧和闭环侧是两份独立实现，得有个地方把它们摆到一张桌子上比。
 * 这里不重算任何分数——`FilterModel` 才是打分的地方。
 */
object Q6Report {

    data class View(
        val threshold: Double,
        val live: Int,
        val tomb: Int,
        val suspectIds: Set<Long>,
        val controlHit: Int
    )

    private val LIB_LINE = Regex("活条目 (\\d+) 部、墓碑 (\\d+) 部")
    private val LINE_HEAD = Regex("- 复审线 score ≥ ([0-9.]+)")
    private val CONTROL_LINE = Regex("同一条码路径、同一复审线下命中 \\*\\*(\\d+) 部\\*\\*")
    private val DETAIL_ROW = Regex("^\\| \\d+ \\| (\\d+) \\|", RegexOption.MULTILINE)

    fun parse(md: String, expectThreshold: Double): View {
        val line = LINE_HEAD.find(md)?.groupValues?.get(1)
            ?: throw IllegalArgumentException("报告里没有「复审线 score ≥」那行：版式变了，别硬取")
        val threshold = line.toDoubleOrNull()
            ?: throw IllegalArgumentException("复审线那行读不出数：[$line]")
        require(threshold == expectThreshold) {
            "报告是阈值 $threshold 上跑的，不是期望的 $expectThreshold：重跑 scoreLibrary，别拿别的线比"
        }
        val lib = LIB_LINE.find(md)?.groupValues
            ?: throw IllegalArgumentException("报告里没有「活条目 N 部、墓碑 M 部」那行")
        val control = CONTROL_LINE.find(md)?.groupValues?.get(1)?.toIntOrNull()
            ?: throw IllegalArgumentException("报告 §3 里没有「命中 **N 部**」那行")
        // §2 与 §3 行版式完全相同，先切节再扫——扫全文会把墓碑明细混进存疑集合
        val sec2 = md.substringAfter("## 2. 不保留明细").substringBefore("## 3. 反向对照")
        val ids = DETAIL_ROW.findAll(sec2).map { it.groupValues[1].toLong() }.toSet()
        return View(
            threshold = threshold,
            live = lib[1].toInt(),
            tomb = lib[2].toInt(),
            suspectIds = ids,
            controlHit = control
        )
    }

    /** 空清单＝两条实现对得上；非空＝逐条点名，一条都不许吞 */
    fun align(r: View, rows: List<VideoRow>, m: FilterModel): List<String> = problemsOf(
        r,
        View(
            threshold = r.threshold,
            live = rows.count { it.live },
            tomb = rows.count { !it.live },
            suspectIds = rows.filter { it.live && m.score(it.title) >= r.threshold }
                .map { it.numericId }.toSet(),
            controlHit = rows.count { !it.live && m.score(it.title) >= r.threshold }
        )
    )

    /** 与 `Retrain` 的生产计数对一次账：集合大小 == 计数，挡住重键把明细挤掉 */
    fun problemsOf(a: View, b: View): List<String> = ArrayList<String>().apply {
        val totalA = a.live + a.tomb
        val totalB = b.live + b.tomb
        if (totalA != totalB) {
            add("库行数对不上：报告侧 $totalA 行（活 ${a.live}+墓碑 ${a.tomb}）、闭环侧 $totalB 行。" +
                "闭环侧把「既非活也非墓碑」的行（拦停 status=0）也算进墓碑维，报告侧只认 deleted=1；" +
                "差 ${totalA - totalB} 行就按这个口径去库里数，别放宽断言")
        }
        if (a.live != b.live) add("活条目数对不上：报告侧 ${a.live}、闭环侧 ${b.live}")
        if (a.suspectIds != b.suspectIds) {
            val onlyReport = (a.suspectIds - b.suspectIds).sorted().take(5)
            val onlyLoop = (b.suspectIds - a.suspectIds).sorted().take(5)
            add("存疑条目逐行不齐：报告侧 ${a.suspectIds.size} 条、闭环侧 ${b.suspectIds.size} 条；" +
                "只在报告侧 $onlyReport、只在闭环侧 $onlyLoop")
        }
        if (a.controlHit != b.controlHit) add("反向对照命中数对不上：报告侧 ${a.controlHit}、闭环侧 ${b.controlHit}")
    }

    /** 给人看的一行读数（`--crosscheck` 式实跑记录用，不写盘） */
    fun format(v: View): String = "q6 live=${v.live} tomb=${v.tomb} threshold=${f4(v.threshold)} " +
        "suspects=${v.suspectIds.size} controlHit=${v.controlHit}"

    private fun f4(v: Double) = String.format(Locale.US, "%.4f", v)
}
```

`align` 里那份 `rows.filter { it.live && score >= threshold }` 与 `Retrain.suspectsAt` 是同一条表达式的两种写法——
**这是有意的**：两条独立实现互校本来就要允许写法不同；真正被盯住的是
「`Q6Report.align` 的集合大小 == `Retrain.suspectsAt` 的计数」这条等式（见下面 Step 5 第 3 项），
所以口径漂了照样变红。

- [ ] **Step 5: 验证 GREEN**

1. 聚焦：`bash ./gradlew --offline :tools:trainer:test --tests "com.redtv.tv.trainer.Q6ReportTest"`
   → 贴 `tests=8 failures=0 errors=0`（Step 6 的 X5 还会再加一条常驻用例，那时起变 9，别现在硬凑）。
   真库那条要单列：它一跑就是 15 MB 复制 + 1,345 行打分。
2. 全模块：`bash ./gradlew --offline :tools:trainer:test` → 只允许条数增加、0 失败。
3. **`align` 与 `Retrain` 的重复不许各漂各的**：真库用例里那两句
   `assertEquals(Retrain.suspectsAt(...), view.suspectIds.size)` /
   `assertEquals(Retrain.controlHitAt(...), view.controlHit)` 就是 Step 4 那句「有意重复」的牙，
   已在 Step 2 的夹具里；跑绿即算覆盖，Step 6 的 X7 专门去验这两句**到底有没有牙**——
   真库两边本就一致，删掉它可能照样绿，那就按 X7 的「无牙登记」照实写，别提前当成已证明。
4. asset 库卫生：`git status --porcelain -- app/src/main/assets/` → **必须为空**
   （开过副本没留 `-wal/-shm` 边车；这条每次跑完都要看一眼，不看就等于没验）。

- [ ] **Step 6: 变异取证（Step 4 那份解析口的牙）**

先 `rm -rf tools/trainer/build/test-results`（编译失败不重写 XML，上一轮 failures 会冒充证据）。

| # | 变异 | 必须变红的用例 | 钉住的是哪条口径 |
|---|---|---|---|
| X1 | `parse` 去掉 §2/§3 切节，改成全文 `DETAIL_ROW.findAll(md)` | `§2 明细只取第二节不把反向对照的墓碑混进来` | 墓碑明细不许冒充存疑 |
| X2 | 阈值不符时只 `println` 继续跑 | `报告阈值与期望线不符就不许当成 0.90 用` | 拿 0.85 的表当 0.90 比＝假绿 |
| X3 | `LIB_LINE` 读不到时回 `0 to 0` | `读不到活条目那行就报错而不是回 0` | 读不出来 ≠ 没问题 |
| X4 | `problemsOf` 里 `if (a.live != b.live)` 那行删掉 | `总数相等但活这一维错位也要单独点名` | 总数一样≠两维一样；「活」这一维单独有牙（上一条 `活加墓碑…` 只动总数，拦不住这个变异） |
| X5 | 存疑比对改成 `a.suspectIds.size != b.suspectIds.size`（只比数） | Step 6 末尾新加的那条「同数不同集合」常驻用例 | spec §13.3 要的是**逐行**对齐 |
| X6 | `problemsOf` 里 `if (a.controlHit != b.controlHit)` 那行删掉 | `墓碑对照命中数对不上也要点名` | 墓碑对照命中数也是判据（真库那条两边本就一致，拦不住这个变异） |
| X7 | 真库用例里两句 `assertEquals(生产计数, 集合大小)` 之一删掉 | （它自己就是守卫，反向验：删掉后两句仍全绿 → 说明它没在测东西，要回来改判据） | `align` 与 `Retrain` 不许各漂各的 |

X5 那半需要临时在夹具里加一行「报告侧与闭环侧同数不同集合」的用例：
把 `onlyReport`/`onlyLoop` 各留一个 id 的 fixture 跑一遍（报告 §2 给 `11` 和 `22`、闭环侧的行让 `11` 不活、`22` 活、
再补一条活但 0.5 分的行凑成两侧各 1 条），确认只比数会放过它。
用例名就叫 `同数不同集合不许当成对得上`；加完保留为常驻用例（它就是「逐行」这句话的证物，也是套件从 8 条变 9 条的那一条）。

**X7 是「无牙登记」的候选**：删掉那两句后如果整条用例照旧绿，说明 `align` 本身已经覆盖了同一判据、
那两句是装饰。照实记进 smoke.md 第 7 节（写「X7 无牙：删掉那两句后这条用例仍绿、
套件条数不变（删断言不减用例），原因是…」——**条数本来就不该动，动了反倒说明我删错了地方**），
**不许**为了好看把它写成「已验证」。

每条变异跑完立刻还原，并 `md5sum` 复核 `Q6Report.kt` / `Q6ReportTest.kt` 等于变异前的值。

- [ ] **Step 7: 冒烟①——可复现训练（两次 `train` 只比模型 md5）**

**做在临时副本里，主工作树一行都不动**：第二次 `train` 会改写 `backtest.md` 的「与上一版差异」段，
那是既定行为（spec §13.3 第 1 条），但它不该出现在主工作树的 `git status` 里。副本一次建好，
Step 7 的两次 `train` 与 Step 10 的端到端共用，Step 11 丢弃。

```bash
# 只含已提交内容；未提交的活儿此刻应当已被逐 Task 放行提交
git worktree add --detach /c/tmp/mod1-e2e/repo HEAD
cp local.properties /c/tmp/mod1-e2e/repo/   # gitignore 挡着它，worktree 不会自带，preflight 要用
cd /c/tmp/mod1-e2e/repo
bash ./gradlew --offline :tools:trainer:train 2>&1 | tail -6
md5sum app/src/main/assets/filter_model.txt
bash ./gradlew --offline :tools:trainer:train 2>&1 | tail -6
md5sum app/src/main/assets/filter_model.txt
bash ./gradlew --offline :tools:trainer:review --args="--hygiene"   # Expected: hygiene: OK
cd "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv"
```

Expected: 两次 `train` 都成功；两次模型 md5 **彼此相等**，且等于起手记录的 `9c2b178b…`
（教材没动过就必然复现；若教材被谁改过，这里会给出一个新 md5，那是**事实**不是失败——
照实写进 smoke.md，并在报告里指出是哪一次裁决改的教材）。
**只比模型 md5，不比报告 md5**（第二次 `train` 必然重写 `backtest.md` 的差异段）。
末尾那次互校验的是「模型与报告 §7 的 md5 行自洽」——正是 Task 7 那道门的用武之地。

- [ ] **Step 8: 四道门禁（spec §13.4）**

门禁不是冒烟，别编号成「冒烟③」——它是 spec §13.4 那四条收工线，冒烟③（端到端）在 Step 10。

按顺序跑，每条都把当场读数抄进 smoke.md（**别抄本计划里的基线数**，记忆里的教训：写进文档的事实句要当场取证）：

| # | 命令 | 判据 |
|---|---|---|
| 门 1 | `bash ./gradlew --offline :tools:trainer:test` | `failures=0 errors=0`；条数 = Task 1–8 之和 |
| 门 2 | `bash ./gradlew --offline :app:testReleaseUnitTest` | `failures=0 errors=0` |
| 门 3 | `bash ./gradlew --offline :app:lintRelease` | 退出码 0；再看 `app/build/reports/lint-results-release.txt` 末行 `N issues found, X errors, Y warnings` 里的 **X 必须为 0**。Y 以本次实跑为准，不做基线、不为清零去动（AGENTS.md 门禁条） |
| 门 4 | `bash ./gradlew --offline :app:assembleRelease` | 只作**编译级**验证。记下 APK 路径 / 字节数 / md5；**不复制进 `release/`、不 bump 版本号、不打 tag、不装机** |

门 4 的签名配置由 `~/.gradle/redtv-signing.properties` 提供（仓库外，Gradle 自己读；
我绝不打开那个文件，也不许把口令带进任何输出）。缺配置时 release 任务会直接失败——
那是「不产出未签名包」的既有行为，别绕过。

```bash
# 交付态核对（门 4 之后立刻跑）：本轮没有打版，交付包口径仍按记忆里的 v0.4.75-offline
git status --porcelain -- app/build.gradle.kts RELEASES.md release/
```

Expected: **空**。非空就说明谁在收尾时顺手 bump 或归档了，停下问用户。

- [ ] **Step 9: 请示放行「临时副本端到端 + 人工键盘冒烟」**

这一步要**连真机、开真浏览器**，撞两条既有边界，所以先请示、后动手：

- `LibrarySource.pull` 起手会 `force-stop com.redtv.tv` 一次 → 雷电上的采集会停到下次开 App（spec §14 第 2 行已明示）。
- 拉库是只读取证，不装机、不 `pm clear`、不动设备上任何数据。

请示话术照这段发：
「Task 8 端到端要在**临时副本**里跑一遍完整流程（`git worktree` 一份 detached 树），
需要：① 雷电开机并 `adb root`；② 允许一次 `force-stop com.redtv.tv`（采集会停一轮）；
③ 你在弹出的浏览器窗口里用键盘 1–5/Esc/Enter 裁 3–5 条并点一次『重训 + 回测』。
主工作树全程只读，副本跑完整棵丢弃。是否放行？」

**未放行时**：Step 10/11 记「未覆盖」，登记缺口 `REVLOOP-GAP-E2E`，并留一条命令的恢复口
（Step 7 那句 `git worktree add` + Step 10 那句 `:tools:trainer:review`），别把没跑的写成本计划里的「已通过」。

- [ ] **Step 10: 临时副本端到端（spec §13.3 冒烟③）**

副本在 Step 7 已经建好、且被两次 `train` 动过，本步**复用同一份**，不重建。起手先把副本当前的脏集合抄下来，
后面所有判据都跟它比（否则 Step 7 那两次训练留下的 `M` 会冒充成本步的裁决产物）：

```bash
cd /c/tmp/mod1-e2e/repo
git status --porcelain          # 抄进 smoke.md 作「本步起手」，预期只有 filter_model.txt + backtest.md
# 在副本里跑完整流程（真拉设备库、真起窗口、真重训）
bash ./gradlew --offline :tools:trainer:review
```

在窗口里裁 3–5 条（含至少一条「不留」、一条「留」、一条「改判」——改判那条专门验 §6.2 的「原判 X →」留痕），
点「重训 + 回测」，点结束。然后核对**四处落点全在副本里**（判据一律是「相对本步起手新出现」）：

| 落点 | 命令（都在 `/c/tmp/mod1-e2e/repo` 里跑） | 判据 |
|---|---|---|
| 台账 | `git status --porcelain -- docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv` | 出现且只出现这一个 M；行数 = 起手 + 本次裁决数 |
| 派生表 | `git status --porcelain -- app/src/main/assets/review_purges.tsv` + `head -2 app/src/main/assets/review_purges.tsv` | 表头逐字 `# title\tyear`；无时间戳列 |
| 墓碑 | `platform-tools 的 sqlite3.exe` 查副本内 asset 库副本：被裁「不留」的那几条 `deleted=1` | 逐条命中，一条不落 |
| 训练 | `git status --porcelain -- app/src/main/assets/filter_model.txt docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md` + `ls docs/superpowers/specs/evidence/2026-10-26-review-loop/retrain_history.tsv` | 三件齐；历史表末行 12 列、md5 与盘上模型一致 |

除这四件外，副本的 `git status` 不许多出别的 M/?? ——出现即说明流程写了预期外的文件，停下查。

再跑一次互校（副本里）：`bash ./gradlew --offline :tools:trainer:review --args="--hygiene"`
Expected: `rc=0`。这一轮的生成件互校是在**刚被真实裁决动过的**五个生成件上做的，
和 Task 7 那次人造脏文件不是一回事——两条都要留在 smoke.md 里。

冒烟④（浏览器键盘 1–5/Esc）**在本步同一次会话里完成**：按 Step 9 的承诺，逐键验一遍
（每键一次成对截图，落 `C:/tmp/mod1-e2e/keys/`，**不进 git**，裁定 #481），把「键 → 页面反应」逐行抄进 smoke.md。
这条是本工具唯一不自动化的验收项，无论跑没跑都登记 `REVLOOP-GAP-KEYS`。

- [ ] **Step 11: 丢弃副本 + 主工作树零改动复核**

```bash
cd "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv"
git worktree list                       # 应只剩主工作树 + Step 7 建的那条
git worktree remove --force /c/tmp/mod1-e2e/repo
git worktree prune && git worktree list # 只剩 1 行
```

然后回主工作树做**三件核对**（一次都不许省）：

1. 五件生成物 md5 逐一等于 Step 1 起手读数：`filter_model.txt`、`mod1_corpus.tsv`、`backtest.md`、
   `review_purges.tsv`、`retrain_history.tsv`（后两件若起手不存在、现在仍在主工作树不存在，记「起手不存在 → 主树仍未落盘」；
   副本里造出来的那两份随副本一起丢弃，**不许**为了凑相等把它们拷回主树）。
2. `git status --porcelain` 里**不许**出现 `app/src/main/assets/redtv.db`、`labels.tsv`、`filter_model.txt`。
3. `ls app/src/main/assets/ | grep -c 'redtv.db-'` → 0（没在 asset 库里留 WAL 边车）。

- [ ] **Step 12: 双轴自查（spec §15 第 8 项）**

按 `superpowers:requesting-code-review`（本机走 Read 兜底）派两名审查员，各读一份 `git diff 52bc7ca..HEAD`：

- **标准轴**：命名/重复/死代码/错误处理/日志脱敏（token 原文）、`:tools:trainer` 白名单是否需要同步、
  `ReviewServer`/`ReviewMain` 的不可注入部分有没有被伪造成「已测」。
- **规格轴**：逐条对 spec §3 D1–D15、§12 四边界、§13.4 四门、Global Constraints
  十条（重点：不碰 Room schema、不追加 `RedLinePurgeMigration.PURGES`、不引新依赖、
  labels 唯一台账、生成件不手改、不 push 不打 tag、未放行不装机）。

审查员的结论**不许我代笔**；每条被判「严重」的要落成工单或写进 smoke.md 的「遗留」段，
不许只在对话里说完就算处理。

- [ ] **Step 13: 落盘 smoke.md + 缺口台账 + 文档同步**

`docs/superpowers/specs/evidence/2026-10-26-review-loop/smoke.md` 至少七节，全部是当场读数：

1. 起手身份（Step 1 的 HEAD sha、五件生成物 md5、库/台账/教材计数、`date` 实测的时间戳）
2. 四道门（Step 8 的命令 + `tests/failures/errors` + lint 末行原文 + APK 路径/字节/md5）
3. 冒烟①可复现（Step 7 两次 train 的模型 md5）
4. 冒烟②双实现互校（`Q6Report.format(view)` 那一行 + `align` 的空/非空结论）
5. 冒烟③端到端（副本 worktree 路径、本步起手脏集合、四处落点各自的 `git status` 原文、丢弃后主工作树三件核对）
6. 冒烟④键盘逐键（键 → 反应，截图目录绝对路径，注明不进 git）
7. 缺口与遗留

缺口台账（照 `DEF-QA-ANR-1` 那种一行一条的写法，收进第 7 节）：

| 编号 | 缺口 | 处置 |
|---|---|---|
| `REVLOOP-GAP-AGENTS` | 工作区根 `agents.md` 的流程节不在提交面（清洁检出无从校验） | Task 7 已登记；`ProcessFlowTest` 在缺文件时报 null 而非假绿 |
| `REVLOOP-GAP-KEYS` | 浏览器键盘 1–5/Esc 无自动化（spec §14 第 9 行） | 一次人工冒烟 + 本行常驻登记 |
| `REVLOOP-GAP-WIRING` | `ReviewServer` / `ReviewMain` 真接线无单测（要真端口/真浏览器/真设备） | Task 4 起就登记；靠 Step 8 的门禁实跑与 Step 10 的端到端留证 |
| `REVLOOP-GAP-DEVICE` | 设备侧迁移生效未取证（不装机本轮） | 下一次装机轮按「版本×机型×轮次×落地数」另报 |
| `REVLOOP-GAP-E2E` | 仅当 Step 9 未放行时成立 | 留 Step 7 的 `git worktree add` + Step 10 的 `review` 两行作恢复口 |

`docs/PROJECT_GUIDE.md`：§9.2 的 bash 块里 `:tools:trainer:train` 之后补一行
`bash ./gradlew --offline :tools:trainer:review`（注释「MOD-1 人工裁决窗口，连设备、起本机 8777」），
§10 门禁表补「生成件跨件互校：`review --args="--hygiene"`（fatal 非零退出）」一行。

- [ ] **Step 14: 请示提交**

报（中文，逐条带当场读数，不接受「应该没问题」）：

- Task 1–8 全绿：`:tools:trainer:test` 条数、`:app:testReleaseUnitTest` 条数、lint `X errors`、APK md5/字节；
- 四条冒烟各自的实数（含「哪几条没跑、为什么没跑」）；
- 变异 X1–X7 各自变红与还原核对（X7 若判为「无牙」，照实写）；
- 五个 `REVLOOP-GAP-*`；
- 双轴审查的严重项与去处；
- 交付态没动：`app/build.gradle.kts` / `RELEASES.md` / `release/` 零改动，交付包仍是记忆里的 v0.4.75-offline。

**是否提交（不 push、不打 tag、不装机）**。未获放行不 `git commit`。

- [ ] **Step 15: 记忆更正（收工后）**

更新项目记忆 `project-mod1-local-model-filter.md`：闭环已落地为 `:tools:trainer:review` +
工作区根 `agents.md` 流程节；**并把「对答标注 187 条 / 教材 871+178+32 / 模型 9c2b…」这类会漂的数字
改成指向当场读数（smoke.md），不留快照数字**——记忆写死的快照正是最容易过期的那类。
若 Step 7 复现出一个新 md5，同步改掉本计划「关键事实」表里那一行。

---

### 落地时对计划的修正（Task 8 段，编号续 Task 7 段）

34. **「关键事实」表的读数全部作废重取**：模型 md5 / 体积、正负样本条数、台账行数、片库活条目都随本轮
    裁决 + 重训漂了。表已就地改正（Step 15 本就要求「若复现出新 md5，同步改掉那一行」）；
    原值留在 smoke.md §8.1 作对照，不删改历史判断。
35. **Task 8 的范围被用户裁定扩大**：原计划 Task 8 只做「四道门 + 四条冒烟 + 双轴自查」。实际用户裁定
    把「并回三件 → 修门禁②③ → 重训 → 更新连坐基线 → 全量单测跑绿」整段并进本轮，
    Task 8 因此多出 smoke.md §8–§13 六节。
36. **门禁②③按「收窄到语义判据」改写，等于改了计划 Task 6/Task 7 写下的门禁口径**：被拆掉的读数钉
    （879 / 1501 / 1140 / 529-52-322-174 / 池 D 36-20-16 / D21..D36 / 0.9935358588660986 /
    MIN_REJECT / MAX_KEEP / 3 条 / 5 条）逐条列在 smoke.md §8.2。
    **这一步不是「按计划执行」，是「按用户裁定改口径执行」**，故登记在此而不是当作对计划的忠实实现。
37. **变异取证的手法定为「压平权重表」**：计划 Step 13 只说「变异 X1–X7 各自变红」，没指定手法。
    压平 1500 行权重 ⇒ 模型侧 3 条红、台账侧 8 条全绿——台账语义本就不该被模型权重影响，
    这一绿反而是两组判据各管各的证据。
38. **`retrain_history.tsv` 全仓不存在**：`Retrain.PATH_HISTORY`（`Retrain.kt:26`）指向
    `docs/superpowers/specs/evidence/2026-10-26-review-loop/retrain_history.tsv`，盘上无此文件 ⇒
    `GeneratedHygiene.kt:222` 传 `null` ⇒ 140–156 行整段跳过。成因是本轮走 `:tools:trainer:train`
    而非 review 窗口的「重训 + 回测」。计划 Task 7 登记的「历史表」那一路互校本轮**空跑**，
    新登记 `REVLOOP-GAP-HISTORY`。
39. **Step 10 的副本端到端跑成了，但落点与计划相反**：计划说副本跑完整流程后**丢弃**，且明文
    「不许为了凑相等把它们拷回主树」。实际用户裁定「并回三件，走完整闭环」⇒ 副本的台账 / 片库 /
    墓碑表三件被**拷回主树**（md5 逐字相同，smoke.md §8.1）之后副本才丢。
    计划那条禁令被用户裁定覆盖，如实登记。
40. **冒烟④（键盘逐键）比计划提前单独跑完**：计划说「本步同一次会话里完成」，实际
    2026-10-27 21:19–21:21 单独跑完并逐键落证（smoke.md §6）。
41. **Step 13 的 smoke.md 从「至少七节」变成十三节**：多出的六节是计划没预见的新增范围
    （并回与门禁收窄、变异重做、全量快照、XSS 修法、负样本学不动、历史表空跑、双轴遗留、交付态）。
42. **缺口台账从计划 Step 13 列的 5 条扩到 14 行**：本轮实际多登记 9 条
    （SHOT / KEYEVENT / RELOAD / CHAIN / NOTLIVE / PIN / GATEFILTER / RED / LEDGER），
    其中 PIN、RED、LEDGER 三条**已解**（分别由门禁收窄、连坐基线更新、三件并回解掉），
    E2E 一条因 Step 9 放行而**不成立**。逐行见 smoke.md §7.1。
43. **Step 14 的「未获放行不 `git commit`」被用户预授权覆盖**：用户原话「提交 继续 不用每次都问我」。
    仍遵守：不 push、不打 tag、不装机。
44. **#600 的 Critical（`renderSearch` 把 `h.key` 未转义拼进 `onclick`）由双轴审查员提出、用户当轮放行修掉**：
    计划 Step 12 只要求「把严重项落成工单或写进 smoke.md」，实际没停在工单。
    修法与浏览器 A/B 实测见 smoke.md §9。
45. **交付面零改动、交付包停在 `v0.4.76-offline`**：用户裁定的闭环顺序把「再议打版」放在闭环之后，
    本轮不代劳。

---

### 执行结果（Task 1–8，2026-10-27 / 10-28）

#### 1. 提交链（每 Task 一次提交；全程不 push、不打 tag、不装机）

| Task | 提交 | 落了什么 |
|---|---|---|
| 1 | `37f7f44` | 判据核心：入队 / 排序 / 四态对账 / 吸收门 |
| 2 | `7eca2f5` | 台账、派生表与证据索引 |
| 3 | `9d78860` | 设备侧预检 / 取库 / 墓碑 |
| 4 | `7f4279a` | 裁决窗口：守卫 / 页面 / 会话 / 服务 / 入口 |
| 5 | `6b8486d` | 设备侧清退迁移 + 首轮派生表 |
| 6 | `4c8025b` | 重训回测 + 磁盘判据回退 |
| 7 | `e0183a4` | 流程固化 + 生成件互校 |
| 8 | `28da1dc` `906b5c4` `1f18045` `1e55e04` + 本轮收尾提交 | 门禁与冒烟 + 三处接线修复（序列号 / 拉库 base64 / CSP / 页面级委托）；收尾提交里含 #600 的 XSS 修法、门禁②③收窄、三件并回 |

#### 2. 四道门（当场读数，全文见 smoke.md §13.3）

| 门 | 读数 | 判定 |
|---|---|---|
| ① 出包门 | 阈值 `1.01` 不可达 / 1,500 片 / 46,099 B ≤ 131,072 B | 绿 |
| ② 跨件互校（20 条） | 还原态 20 tests / 0 failures / 0 errors | 绿 |
| ③ 变异对照 | 压平权重 ⇒ rc=1、3 条红；还原 ⇒ rc=0 | 有牙 |
| ④ 全量单测 | trainer 26 套 / 285 用例 + app 96 套 / 863 用例 = 1,148 条，0 failure 0 error | 绿 |

外加 `lintRelease`：rc=0、**0 errors**、14 warnings（报告 mtime 2026-10-28 09:26:05）。
按 AGENTS.md，warning 数以每次实跑报告为准、不做基线、不为清零去动。

#### 3. 本轮内容改动（并回主树的三件 + 派生出的两件）

| 件 | md5 | 规模 |
|---|---|---|
| `docs/…/2026-10-12-mod1/labels.tsv`（唯一人手台账） | `178d628fbfae7a67fe11caaa4efe8082` | 708 行（702 数据行） |
| `app/src/test/resources/mod1_corpus.tsv`（教材派生表） | `5d92204366d3bc71fea93100cadbf567` | 1,108 行（pos 864 / neg1 194 / neg2 47） |
| `app/src/main/assets/review_purges.tsv`（清退墓碑表） | `160df9e7d61f203764d6361f069087be` | 199 行 |
| `app/src/main/assets/redtv.db`（随包片库） | `a889748e64c84d3d59fc287ebdfcd5e0` | 15,364,096 B（活 872 / 墓碑 473 / 总 1,345） |
| `app/src/main/assets/filter_model.txt`（随包模型） | `9210264c87e8d7bf17f832d6f6e58cfa` | 46,099 B |

台账的 702 条裁决由五个池拼成：A 3 / C 184 / D 36 / E 479；裁决词分布
keep 493 / notred 116 / form-reject 56 / red-reject 26 / wrong-work 11。

#### 4. 缺口与遗留（14 行，逐行见 smoke.md §7.1）

本轮**已解**三条：`REVLOOP-GAP-PIN`（门禁收窄）、`REVLOOP-GAP-RED`（连坐基线更新后全量绿）、
`REVLOOP-GAP-LEDGER`（三件并回主树）。
**不成立**一条：`REVLOOP-GAP-E2E`（Step 9 已放行，副本端到端真跑了）。
**常驻开放**：`AGENTS` / `KEYS` / `WIRING` / `DEVICE` / `SHOT` / `KEYEVENT` / `RELOAD` / `CHAIN` /
`NOTLIVE` / `GATEFILTER`，另新登记 `REVLOOP-GAP-HISTORY`（见第 38 条）。

#### 5. 双轴审查（原件在 `C:/tmp/review-loop/`，不进 git）

- **标准轴**：Critical 1 / Major 7 / Minor 12 / Info 8。Critical（C1，`h.key` 未转义）**已由 #600 修掉**；
  M1–M7 全部开放（明细见 smoke.md §12）。
- **规格轴**：Critical 0 / Major 5 / Minor 11 / Info 6，**D1–D15 = 15/15 全部实现、无改判**。
  缺口集中在三处：合并层把墓碑行全丢了、spec 明文要求的三个出口没做、§11.5「窗口展示四块」只落一半。
  另记一处测试侧遮蔽：`ReviewSessionTest.kt:366` 与 `LibrarySourceTest.kt:118` 用手工构造的墓碑行做夹具，
  把第 1 条盖住了。

#### 6. 交付态

`app/build.gradle.kts` / `RELEASES.md` / `release/` **零改动**；版本号仍是 `versionCode = 80` /
`"0.4.76-offline"`；最新交付 tag 仍是 `v0.4.76-offline` → `8d1f7e5`。
`origin/master` = `18b1410`，与本地已分叉，按既有裁定**不覆盖不合并**。
本轮**未 bump 版本、未打 tag、未 push、未装机**；交付包停在 `v0.4.76-offline`，
「再议打版」是用户裁定的下一步。
