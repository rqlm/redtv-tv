# MOD-1 裁决闭环四个遗留缺陷修复计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 按用户四条裁定，清掉 MOD-1 人工裁决闭环工具在 `smoke.md` §7.1 台账里登记为「遗留」的四件缺陷（`REVLOOP-GAP-CHAIN` / `REVLOOP-GAP-NOTLIVE` / `REVLOOP-GAP-GATEFILTER` / `REVLOOP-GAP-RELOAD`）。

**Architecture:** 全部改动落在 `:tools:trainer` 的 review 工具面（纯 JVM、无 Android 依赖）：台账侧改一个私有字符串折叠函数；清退侧把 `Writers.purgeAsset` 从「String? 两态」改成三态 `PurgeOutcome`，让「预置库本就没有这一条」如实上屏而不卡队列；门禁侧把 `Retrain.GATE_TASKS` 的类级过滤去掉；窗口侧让 `GET /` 从会话状态重放待确认横幅（新增 `ReviewSession.pendingConfirmText()`）。四件互不依赖，各自独立可测、独立提交。

**Tech Stack:** Kotlin 1.9 / JUnit 4 / Gradle 8.7（钉死，升级提示一律不接受）/ JDK17（仓库外 `java.home`）；测试全部离线跑（`--offline`）。

**Spec:** 本计划实现 `docs/superpowers/specs/2026-10-26-mod1-review-loop-design.md` §8.3/§8.4/§9.2/§9.3/§9.4/§10.5/§11.2 的既有口径；四件的登记与出处在 `docs/superpowers/specs/evidence/2026-10-26-review-loop/smoke.md` §7.1 台账 + §7.2 B 条 + §7.3 + §8.5。

## Global Constraints

- 仓库根：`C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv`（工作区根不是 git 仓库，所有 git/gradle 命令在此目录内执行）。
- **红线**：非红色主题一律不收；「在片单」≠保留理由；内容裁决权在用户。本轮**零内容改动**，不碰任何片库数据。
- **本轮不做**：不跑 `:tools:trainer:train`（不重训）、不动 `labels.tsv`（唯一人手账本，工具与我都只读）、不改模型/阈值/教材、不出包、不打版、不打 tag、不 `push`、不碰任何设备。
- **生成件字节不许变**：`app/src/main/assets/filter_model.txt`、`app/src/test/resources/mod1_corpus.tsv`、`docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md` 三件起手与收尾 md5 必须逐字相同。
- **git**：提交一律 `git -c user.name=redtv-dev -c user.email=dev@redtv.local`；**禁止 `git add -A` / `git add .`**，只按名 add；工作区根 `agents.md` 不在仓库里、永不 add。
- **门禁口径**：`lintRelease` 只看 error 是否为 0，warning 数以本次实跑报告为准、不为清零去动；门禁②③**只收语义判据，不许新增写死计数钉**（用户 2026-10-28 裁定）。
- **断言纪律**：不许为过编译或为「健壮性」放宽既有断言；加牙可以，放宽不行。
- **取证纪律**：`docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv` 等档案里的历史「实测」数字，引用前当场重测；主树现值以本计划 Task 5 Step 1 的实跑为准。
- **本机坑**：变异取证前先删旧结果目录（编译失败不重写 XML，上一轮 failures 会冒充证据）；测试计数只从 `TEST-*.xml` 聚合，控制台中文乱码不作数；`lint` 报告在 UP-TO-DATE 时不刷新，须先删报告再跑；**禁止新建脚本文件**（只允许 `.sql`/`.txt`/`.tsv` 数据件落 `C:/tmp`）。

---

### Task 1: 台账留痕链折叠（`REVLOOP-GAP-CHAIN`）

**裁定**：超长时从最旧一跳丢，保住最新一跳。

**Files:**
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewLedger.kt`（`:95-99` 的 `stripChain` / `reviseNote` 区块）
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewLedgerTest.kt`（追加用例，既有断言一条不许改）

**Interfaces:**
- Consumes：`ReviewLedger.NOTE_MAX`（=500）、`CHAIN`（`^(原判 [^→]+→ )+`，只剥头部）、`squeeze`、`clamp`、`LedgerRow.note/verdict/labeledAt`、测试夹具 `rowLine(...)` / `intent(...)` / `candidate(...)`。
- Produces：`reviseNote(old: LedgerRow, newNote: String): String`（签名不变，仍是 private）。对外唯一可观察变化是 `upsert` 改判后 `note` 的形状：`原判 <wire> <ts> → <未超预算时保留的最旧段>… · 重裁: <最新一跳>`，且超长时带 ` · 更早 <n> 段留痕已折叠`。
- **必须保住的既有形状**（`ReviewSession.ruledHintOf` 靠它认「已清退过」）：`原判 ${wire} ` 这一前缀逐字不变、且整条 note 里只出现 1 次。

- [ ] **Step 1: 写失败测试**

在 `ReviewLedgerTest.kt` 类末尾（`negativesOf 只吐三种不留` 之后）追加四条：

```kotlin
    @Test
    fun `留痕链超长时丢最旧一跳且最新一跳逐字在场`() {
        var text = rowLine("战争风云", "notred", note = "甲".repeat(150)) + "\n"
        listOf("乙" to Verdict.KEEP, "丙" to Verdict.NOTRED, "丁" to Verdict.KEEP).forEach { (c, v) ->
            text = (ReviewLedger.upsert(text, intent("战争风云", v, c.repeat(150)))
                as LedgerOutcome.Written).text
        }
        val note = ReviewLedger.parse(text).first().note
        assertTrue("最新一跳必须逐字在场：$note", note.contains("丁".repeat(150)))
        assertFalse("最旧的「甲」跳要被折叠掉：$note", note.contains("甲".repeat(150)))
        assertTrue("要留下折叠痕迹：$note", note.contains("更早"))
        assertTrue("note 仍要 <= NOTE_MAX，实测 ${note.length}", note.length <= ReviewLedger.NOTE_MAX)
        assertEquals(1, Regex("原判 ").findAll(note).count())
    }

    @Test
    fun `预算够的时候一个字都不许折叠`() {
        val text = rowLine("战争风云", "notred", note = "简介通篇是民国", at = "2026-10-12T09:00") + "\n"
        val note = ReviewLedger.parse(
            (ReviewLedger.upsert(text, intent("战争风云", Verdict.KEEP, note = "重看确认是红色"))
                as LedgerOutcome.Written).text
        ).first().note
        assertFalse("没超预算就别乱折叠：$note", note.contains("更早"))
        assertTrue(note.contains("简介通篇是民国"))
        assertTrue("最新一跳要落在末尾：$note", note.endsWith("重裁: 重看确认是红色"))
    }

    @Test
    fun `连最新一跳自身都放不下时只截它自己的尾部`() {
        val text = rowLine("战争风云", "notred", note = "甲".repeat(490)) + "\n"
        val note = ReviewLedger.parse(
            (ReviewLedger.upsert(text, intent("战争风云", Verdict.KEEP, note = "乙".repeat(480)))
                as LedgerOutcome.Written).text
        ).first().note
        assertTrue("改判标记必须在场：$note", note.startsWith("原判 notred "))
        assertTrue("最新一跳的前缀必须在场：$note", note.contains("乙".repeat(50)))
        assertTrue("整条仍要 <= NOTE_MAX，实测 ${note.length}", note.length <= ReviewLedger.NOTE_MAX)
        assertTrue("截断要留省略号：$note", note.endsWith("…"))
    }

    @Test
    fun `折叠后原判标记仍然只有一处且改判链不断`() {
        var text = rowLine("战争风云", "notred", note = "甲".repeat(400)) + "\n"
        repeat(6) { i ->
            val v = if (i % 2 == 0) Verdict.KEEP else Verdict.NOTRED
            text = (ReviewLedger.upsert(text, intent("战争风云", v, "段$i".padEnd(120, '填')))
                as LedgerOutcome.Written).text
        }
        val note = ReviewLedger.parse(text).first().note
        assertEquals(1, Regex("原判 ").findAll(note).count())
        assertTrue("最后一跳必须在场：$note", note.contains("段5"))
        assertTrue(note.length <= ReviewLedger.NOTE_MAX)
    }
```

- [ ] **Step 2: 跑到失败**

```bash
rm -rf tools/trainer/build/test-results
bash ./gradlew --offline :tools:trainer:test --tests "*ReviewLedgerTest*" 2>&1 | tail -20
```

Expected: FAIL。四条里至少 `留痕链超长时丢最旧一跳且最新一跳逐字在场` 与 `连最新一跳自身都放不下时只截它自己的尾部` 变红；从 XML 抽原文看 failure message（控制台中文会 GBK 乱码）：

```bash
grep -h 'message=' tools/trainer/build/test-results/test/TEST-com.redtv.tv.trainer.ReviewLedgerTest.xml | head -8
```

- [ ] **Step 3: 写最小实现**

把 `ReviewLedger.kt` 里 `private fun stripChain` 到 `private fun reviseNote` 这一整段（当前 `:95-99`）替换为：

```kotlin
    private fun stripChain(note: String): String = CHAIN.replace(note, "").trim()

    /** 一跳重裁的分隔符。整条形状：`原判 <wire> <ts> → 当初判由 · 重裁: 第一次 · 重裁: 第二次` */
    private const val HOP_SEP = " · 重裁: "

    /** 折叠痕迹：丢掉的必须是链子上最旧的几段（当初判由最旧），绝不许是最新那段 */
    private fun foldMarker(dropped: Int): String = if (dropped == 0) "" else " · 更早 $dropped 段留痕已折叠"

    private fun assemble(head: String, segments: List<String>, from: Int): String {
        val kept = segments.subList(from, segments.size).joinToString(HOP_SEP)
        // 当初判由被丢掉时，第一段保留的仍是「重裁」，所以分隔符要补在开头，不能让裸判由冒充当初判由
        val body = if (from == 0) kept else HOP_SEP + kept
        return head + body + foldMarker(from)
    }

    /**
     * 从最旧一段开始丢，一路丢到只剩最新一跳为止。
     * 上面 `CHAIN` 的注释早就写了「链子不许越叠越长」，但旧实现把这件事交给 `clamp` 从尾部截，
     * 切掉的正是最新一跳——那是本次改判的判由，也是 `ruledHintOf` 之外唯一的痕迹。
     * 只剩最新一跳仍超预算（裁决人自己写满 500 字判由）时，`clamp` 截的是这一跳**自己的尾部**：
     * 这是唯一能动到最新证据的入口，且 `原判 <wire> ` 标记始终保住。
     */
    private fun foldChain(head: String, segments: List<String>): String {
        var from = 0
        while (from < segments.size - 1 && assemble(head, segments, from).length > NOTE_MAX) from++
        return assemble(head, segments, from)
    }

    private fun reviseNote(old: LedgerRow, newNote: String): String = clamp(
        squeeze(
            foldChain(
                "原判 ${old.verdict.wire} ${old.labeledAt} → ",
                stripChain(old.note).split(HOP_SEP) + newNote
            )
        )
    )
```

- [ ] **Step 4: 跑到通过**

```bash
rm -rf tools/trainer/build/test-results
bash ./gradlew --offline :tools:trainer:test --tests "*ReviewLedgerTest*" 2>&1 | tail -10
```

Expected: PASS，且既有的 `改裁决就地改写并留下原判痕迹` / `反复重裁不叠原判链` / `note 超长被截到上限` 三条**不许改动**、仍绿。聚合读数：

```bash
grep -ho '<testsuite [^>]*' tools/trainer/build/test-results/test/*.xml \
  | sed -E 's/.*name="([^"]*)".*tests="([0-9]+)".*failures="([0-9]+)".*errors="([0-9]+)".*/\2 \3 \4/' \
  | awk '{t+=$1;f+=$2;e+=$3} END{print "tests="t" failures="f" errors="e}'
```

- [ ] **Step 5: 证明新测试有牙（变异取证）**

逐条做，每条做完立刻还原并复跑 Step 4：

| 变异 | 做法 | 预期 |
|---|---|---|
| M1 | `foldChain` 的 `while` 条件改成 `false`（等于不折叠，退回旧行为） | `留痕链超长时丢最旧一跳…` 与 `连最新一跳自身都放不下…` 变红 |
| M2 | `assemble` 的 `foldMarker(from)` 改成 `""` | `留痕链超长时…` 的 `contains("更早")` 变红 |
| M3 | `reviseNote` 里 `split(HOP_SEP) + newNote` 改成 `listOf(newNote)`（只保最新一跳、把历史全扔） | `预算够的时候一个字都不许折叠` 变红（`简介通篇是民国` 不在场） |
| M4 | head 改成 `"改判 " + …`（丢掉 `原判 <wire> ` 形状） | `连最新一跳自身都放不下…` 的 `startsWith("原判 notred ")` 变红 |

```bash
rm -rf tools/trainer/build/test-results
bash ./gradlew --offline :tools:trainer:test --tests "*ReviewLedgerTest*" 2>&1 | tail -6
```

变异还原后必须复绿。若某条变异打不红，说明该断言没测到被改的行为——**不许放宽断言蒙过去**，如实记在本任务的执行报告里。

- [ ] **Step 6: 提交**

```bash
bash ./gradlew --offline :tools:trainer:test 2>&1 | tail -6
git -c user.name=redtv-dev -c user.email=dev@redtv.local add \
  tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewLedger.kt \
  tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewLedgerTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "fix(trainer): 台账留痕链超长时从最旧一跳折叠，保住最新判由"
git status --porcelain --untracked-files=no
```

Expected: trainer 全量 0 failure 0 error（计数以本次实跑为准，上一轮登记 334）；`git status --porcelain --untracked-files=no` 空。

---

### Task 2: 预置库查无此条要如实报（`REVLOOP-GAP-NOTLIVE`）

**裁定**：如实报「预置库无此条」，不卡队列；台账与派生表照写。

**现状证据**：`ReviewMain.kt:102-107` 把 `TombstoneOutcome.NotLive`（`AssetTombstone.kt:92`，来自 `TombstoneChoice.None`）和 `Purged` 一起映射成 `null`＝成功；而 `ReviewSession.confirmText`（`ReviewSession.kt:239-241`）与 `ReviewPageTest:99-102` 都承诺「将从预置片库…清退」。对账侧 spec §9.4 已把「asset 无活行（本就不存在也算）」归为**非欠账**，所以这里要修的是**话**，不是账。

**Files:**
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewSession.kt`（`Writers` `:35-41`、`Outcome.Advanced` `:57`、`apply()` 的清退分支）
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewMain.kt:102-107`
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewServer.kt`（`render` 改 internal + notice 取 warn）
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewSessionTest.kt`（Harness 扩一态 + 新用例）
- Create: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewServerRenderTest.kt`

**Interfaces:**
- Produces：
  - `sealed class PurgeOutcome { object Purged; object NotInAsset; data class Failed(val reason: String) }`（定义在 `ReviewSession.kt`，紧邻 `Writers`）
  - `Writers.purgeAsset: (TitleYearPair) -> PurgeOutcome`（**签名变更**：旧的是 `-> String?`）
  - `Outcome.Advanced(val nextKey: String?, val warn: String? = null)`（新增带默认值的第二参数，旧构造点不用改）
  - `ReviewSession.Companion.NOT_IN_ASSET: String`（实话文案唯一来源）
  - `internal fun ReviewServer.render(out: Outcome?, retrainHtml: String = ""): String`（从 private 改 internal：这是「真接线无单测」缺口的最小注入缝）
- Consumes：`AssetTombstone.purge` 返回的 `TombstoneOutcome`（不改 `AssetTombstone.kt` 本身）。

- [ ] **Step 1: 写失败测试**

先改 `ReviewSessionTest.kt` 的 Harness（`:19-63`）：把 `purgeAsset` lambda 换成三态，并加一个可翻转的开关。整段替换：

```kotlin
    private inner class Harness(
        rowsIn: List<VideoRow>,
        ledgerText: String = "",
        tableText: String? = ReviewPurgeTable.derive(emptyList()),
        assetLiveIn: Set<String> = emptySet(),
        deviceLiveIn: Set<String> = emptySet(),
        purgeError: String? = null,
        gateGreen: Boolean = true,
        modelIn: FilterModel = model
    ) {
        var ledger = ledgerText
        var table = tableText
        var ledgerWrites = 0
        var tableWrites = 0
        val purged = ArrayList<String>()
        var assetLiveKeys = assetLiveIn
        var purgeError = purgeError
        var purgeNotInAsset = false

        val session = ReviewSession(
            model = modelIn,
            rows = rowsIn,
            evidence = EvidenceIndex(mapOf("真红军长" to setOf("2012")), setOf("真红军长")),
            writers = Writers(
                readLedger = { ledger },
                writeLedger = { ledger = it; ledgerWrites++ },
                readPurgeTable = { table },
                writePurgeTable = { table = it; tableWrites++ },
                purgeAsset = { entry ->
                    // this. 不能省：同名的构造参数在初始化块里会遮住可变属性，重试测试翻转属性就失效了
                    val err = this.purgeError
                    when {
                        err != null -> PurgeOutcome.Failed(err)
                        this.purgeNotInAsset -> PurgeOutcome.NotInAsset
                        else -> {
                            purged += mergeKey(entry.title, entry.year)
                            assetLiveKeys = assetLiveKeys - mergeKey(entry.title, entry.year)
                            PurgeOutcome.Purged
                        }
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
```

在类末尾追加两条：

```kotlin
    @Test
    fun `预置库查无此条时如实告知且队列照走`() {
        val h = Harness(three)                 // assetLiveIn 为空：预置库里本就没有这一条
        h.purgeNotInAsset = true
        assertTrue("仍要先二次确认", h.session.actKey("2") is Outcome.NeedConfirm)
        val out = h.session.confirm()
        assertTrue("查无此条不是失败，队列必须照走：$out", out is Outcome.Advanced)
        assertEquals("2", h.session.current()?.row?.id)
        assertTrue("台账照写", h.ledger.contains("\tnotred\t"))
        assertTrue("派生表照写（设备指令不能少）", h.table!!.contains("总裁的替身新娘\t2026"))
        assertEquals("asset 一个字节都不该被写成墓碑", emptyList<String>(), h.purged)
        val warn = (out as Outcome.Advanced).warn
        assertTrue("要给出实话：$warn", warn != null && warn.contains("预置片库里本就没有"))
        assertEquals("本就不存在不算欠账（spec §9.4）", 0, h.session.panel().debt)
    }

    @Test
    fun `真清退成功时不许冒出查无此条的话`() {
        val h = Harness(three, assetLiveIn = setOf(mergeKey("总裁的替身新娘", "2026")))
        h.session.actKey("2")
        val out = h.session.confirm() as Outcome.Advanced
        assertNull("成功清退不该带警告：${out.warn}", out.warn)
        assertEquals(listOf(mergeKey("总裁的替身新娘", "2026")), h.purged)
    }
```

（`assertNull` 已在该文件 import 列表里，`ReviewSessionTest.kt:8`。若 Step 1 编译报缺 import 就补 `import org.junit.Assert.assertNull`，别改其它 import。）

新建 `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewServerRenderTest.kt`：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `ReviewServer.render` 的映射层（spec §8.3/§8.4）。
 *
 * 会话把「要说的话」放进 outcome 与自己的状态里，能不能说给人听全在这一层接线。
 * 构造 `ReviewServer` 不调 `start()`，不占端口（8777 同时是单实例锁，测试不许点它）。
 */
class ReviewServerRenderTest {

    private val model = FilterModel.parse(
        "block_threshold=1.01\npos_count=1\nneg1_count=1\nneg2_count=0\nfeature_count=2\n" +
            FilterModel.WEIGHTS_MARKER + "\n总裁\t0.9\n将军\t0.8\n"
    )

    private fun video(id: String, title: String, year: String? = "2026") = VideoRow(
        id = id, title = title, year = year, category = "爱情", typeName = "",
        sourceName = "极速", description = "都市情感网剧，全 24 集。", episodeCount = 24, lineCount = 2,
        createTime = id.toLong(), live = true, fromDevice = true
    )

    private inner class Harness {
        var ledger = ""
        var table: String? = ReviewPurgeTable.derive(emptyList())
        var notInAsset = false

        val session = ReviewSession(
            model = model,
            rows = listOf(video("1", "总裁的替身新娘"), video("2", "血色长桥")),
            evidence = EvidenceIndex(mapOf("真红军长" to setOf("2012")), setOf("真红军长")),
            writers = Writers(
                readLedger = { ledger },
                writeLedger = { ledger = it },
                readPurgeTable = { table },
                writePurgeTable = { table = it },
                purgeAsset = { _ -> if (notInAsset) PurgeOutcome.NotInAsset else PurgeOutcome.Purged }
            ),
            assetLiveKeys = { emptySet() },
            deviceLiveKeys = emptySet(),
            deviceKnownKeys = emptySet(),
            gateGreen = true,
            now = { "2026-10-29T10:00" }
        )
    }

    @Test
    fun `预置库查无此条的实话要上屏`() {
        val h = Harness()
        h.notInAsset = true
        h.session.actKey("2")
        val out = h.session.confirm() as Outcome.Advanced
        val html = ReviewServer(h.session).render(out)
        assertTrue("横幅要说清预置库没动：$html", html.contains("预置片库里本就没有"))
    }
}
```

- [ ] **Step 2: 跑到失败**

```bash
rm -rf tools/trainer/build/test-results
bash ./gradlew --offline :tools:trainer:test --tests "*ReviewSessionTest*" --tests "*ReviewServerRenderTest*" 2>&1 | tail -20
```

Expected: 编译失败——`unresolved reference: PurgeOutcome` / `warn` / `render` 不可见。这就是红。

- [ ] **Step 3: 写最小实现**

`ReviewSession.kt`：在 `data class Writers(...)` 之前插入三态定义，并把 `purgeAsset` 改成返回它。

```kotlin
/**
 * 清退的三种真结果（spec §9.3）。
 *
 * `NotInAsset` **不是失败**：预置库里本就没有这一条，按 spec §9.4 也不算欠账。
 * 但它绝不能被静默当成功——卡片承诺的是「将从预置片库与设备下次开机时清退」，
 * 少说一句就等于让裁决人以为 asset 里已经打过墓碑。
 */
sealed class PurgeOutcome {
    object Purged : PurgeOutcome()
    object NotInAsset : PurgeOutcome()
    data class Failed(val reason: String) : PurgeOutcome()
}

/** 落盘三件事的注入点：单测给假件，`ReviewMain` 给真件（spec §9.3 的写入顺序由会话保证） */
data class Writers(
    val readLedger: () -> String,
    val writeLedger: (String) -> Unit,
    val readPurgeTable: () -> String?,
    val writePurgeTable: (String) -> Unit,
    val purgeAsset: (TitleYearPair) -> PurgeOutcome
)
```

`Outcome.Advanced` 改成：

```kotlin
sealed class Outcome {
    /** `warn`：这一条已经落地了、不需要人再动手，但有一句实话必须当面说（spec §9.3 的「不许看起来答完了」） */
    data class Advanced(val nextKey: String?, val warn: String? = null) : Outcome()
    data class NeedConfirm(val text: String) : Outcome()
    data class Notice(val text: String) : Outcome()
    data class Failed(val text: String) : Outcome()
}
```

`apply()` 里清退分支（当前 `:279-282` 的 `if (verdict.purge) { … }`）改为：

```kotlin
        var warn: String? = null
        if (verdict.purge) {
            val entry = TitleYearPair(c.row.title, c.row.year)
            val purged = runCatching { writers.purgeAsset(entry) }
                .getOrElse { return Outcome.Failed("asset 墓碑写坏：${it.message}") }
            when (purged) {
                is PurgeOutcome.Failed ->
                    return Outcome.Failed("台账已写、片库还没退：${purged.reason}（重试幂等，不用重新裁决）")
                PurgeOutcome.NotInAsset -> warn = NOT_IN_ASSET
                PurgeOutcome.Purged -> Unit
            }
        }
```

并把该方法最后一条返回改为：

```kotlin
        return Outcome.Advanced(current()?.row?.key, warn)
```

`ReviewSession` 的 `companion object` 加文案常量（与 `MAX_SEARCH_HITS` 并列）：

```kotlin
        /** 预置库查无此条时的实话（spec §9.4 不算欠账、§10.5 回采防线不归本工具） */
        const val NOT_IN_ASSET =
            "预置片库里本就没有这一条（题名+年份没命中），没打墓碑；台账与派生表已写，" +
                "装机后设备侧照派生表清退。源站换个年份再带回来不在这一次的射程内，防回采要靠题名黑名单（spec §10.5），本工具不自动动。"
```

`ReviewMain.kt:102-107` 的 `purgeAsset` 闭包改为逐分支映射（**不再写 `else -> 成功`**）：

```kotlin
            purgeAsset = { entry ->
                when (val o = AssetTombstone.purge(at(TrainingCorpus.PATH_DB), backupRoot, entry, System.currentTimeMillis())) {
                    is TombstoneOutcome.Refused -> PurgeOutcome.Failed(o.reason)
                    TombstoneOutcome.NotLive -> PurgeOutcome.NotInAsset
                    is TombstoneOutcome.Purged -> PurgeOutcome.Purged
                }
            }
```

`ReviewServer.kt`：`private fun render` → `internal fun render`，并把 notice 取值改为两条来源都要认：

```kotlin
        val notice = (out as? Outcome.Notice)?.text ?: (out as? Outcome.Advanced)?.warn
```

- [ ] **Step 4: 跑到通过**

```bash
rm -rf tools/trainer/build/test-results
bash ./gradlew --offline :tools:trainer:test --tests "*ReviewSessionTest*" --tests "*ReviewServerRenderTest*" --tests "*AssetTombstoneTest*" 2>&1 | tail -10
```

Expected: PASS。既有 `不留必须先二次确认且确认前一字不写` / `asset 清退失败时卡片停住并给出错因` / `清退失败后修好重试会补做且台账不叠第二行` 三条**不许改**、仍绿。

- [ ] **Step 5: 证明新测试有牙（变异取证）**

| 变异 | 做法 | 预期 |
|---|---|---|
| M1 | `ReviewMain`/Harness 之外，把 `apply()` 的 `PurgeOutcome.NotInAsset -> warn = NOT_IN_ASSET` 改成 `-> Unit`（退回「静默当成功」） | `预置库查无此条时如实告知且队列照走` 的 warn 断言 + `预置库查无此条的实话要上屏` 双双变红 |
| M2 | `apply()` 里把 `NotInAsset` 改成 `return Outcome.Failed("查无此条")` | 同一用例的 `out is Outcome.Advanced` 与 `assertEquals("2", …current())` 变红（证明「不卡队列」这条也受测） |
| M3 | `ReviewServer.render` 的 notice 表达式退回 `(out as? Outcome.Notice)?.text` | `预置库查无此条的实话要上屏` 变红（证明接线层单独有牙，不是只测了会话） |
| M4 | `NOT_IN_ASSET` 里删掉「防回采要靠题名黑名单」这半句 | `要给出实话` 仍绿（合理：该断言只钉「预置片库里本就没有」）——**如实记录这条文案细节当前无断言覆盖**，不许为了让它变红而放宽别的断言 |

```bash
# 每条变异后：删旧结果 → 聚焦跑 → 还原 → 复跑
rm -rf tools/trainer/build/test-results
bash ./gradlew --offline :tools:trainer:test --tests "*ReviewSessionTest*" --tests "*ReviewServerRenderTest*" 2>&1 | tail -6
```

- [ ] **Step 6: 提交**

```bash
bash ./gradlew --offline :tools:trainer:test 2>&1 | tail -6
git -c user.name=redtv-dev -c user.email=dev@redtv.local add \
  tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewSession.kt \
  tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewMain.kt \
  tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewServer.kt \
  tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewSessionTest.kt \
  tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewServerRenderTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "fix(trainer): asset 查无此条不再静默当成功，如实上屏且不卡队列"
git status --porcelain --untracked-files=no
```

---

### Task 3: 门禁改跑 app 全量单测（`REVLOOP-GAP-GATEFILTER`）

**裁定**：`Retrain.GATE_TASKS` 去掉两个 `--tests` 类级过滤，跑完整 `:app:testReleaseUnitTest`，让「门禁绿＝全量绿」。

**Files:**
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Retrain.kt:46-49`
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/RetrainTest.kt:275`（改既有断言）+ 追加一条新用例

**Interfaces:**
- Consumes：`Retrain.command(isWindows, cacheDir, tasks)`（不变）、`Retrain.Gate.APP_TESTS`（不变）、`Retrain.TIMEOUT_MIN = 10L`（**不改**，见 Step 4 的耗时依据）。
- Produces：`val GATE_TASKS: List<String> = listOf(":app:testReleaseUnitTest")`（长度 1）。`ToolBoundaryTest:19` 的禁词扫描仍须绿。

- [ ] **Step 1: 写失败测试（含改既有断言）**

`RetrainTest.kt:275` 现在钉的是类级过滤的最后一个参数，必须改：

```kotlin
        assertEquals(":tools:trainer:train", win.last())
        assertEquals(":app:testReleaseUnitTest", nix.last())
```

并在 `命令两平台都带 offline no-daemon plain 与独立缓存目录` 之后追加：

```kotlin
    @Test
    fun `门禁跑全量单测不许再用类级过滤`() {
        // 类级过滤让「门禁绿」只描述两个类共 20 条用例，视野外的红一概看不见（smoke §7.2 B）
        assertEquals(listOf(":app:testReleaseUnitTest"), Retrain.GATE_TASKS)
        assertFalse("门禁参数里不许出现 --tests：$Retrain.GATE_TASKS", Retrain.GATE_TASKS.contains("--tests"))
    }
```

（`assertFalse` 若未 import，补 `import org.junit.Assert.assertFalse`。）

- [ ] **Step 2: 跑到失败**

```bash
rm -rf tools/trainer/build/test-results
bash ./gradlew --offline :tools:trainer:test --tests "*RetrainTest*" 2>&1 | tail -20
```

Expected: FAIL 两条——`命令两平台…`（`nix.last()` 仍是 `FilterModelRulingBatchTest`）与新用例（`GATE_TASKS` 还带 `--tests`）。

- [ ] **Step 3: 写最小实现**

`Retrain.kt:46-49` 替换为：

```kotlin
    /**
     * 门槛②③：跑**完整** app 单测。旧版用两个 `--tests` 类级过滤，「门禁绿」只等于 20 条绿，
     * 视野外的真失败（smoke §7.2 B 的连坐基线漂）一概看不见。
     * 耗时实测依据：全量 release 单测 `BUILD FAILED in 1m 2s`（858 条含 4 红），`TIMEOUT_MIN=10` 有余量。
     */
    val GATE_TASKS = listOf(":app:testReleaseUnitTest")
```

- [ ] **Step 4: 跑到通过**

```bash
rm -rf tools/trainer/build/test-results
bash ./gradlew --offline :tools:trainer:test --tests "*RetrainTest*" --tests "*ToolBoundaryTest*" 2>&1 | tail -10
```

Expected: PASS。`ToolBoundaryTest` 的禁词表含 `install`，`:app:testReleaseUnitTest` 不含它，仍须绿；`RetrainTest` 里用假件 stdout 的三条（`:447-448` 喂的是 `> Task :app:testReleaseUnitTest` 行）**不用改**——假件本来就按任务名匹配。

- [ ] **Step 5: 证明新测试有牙（变异取证）**

| 变异 | 做法 | 预期 |
|---|---|---|
| M1 | `GATE_TASKS` 恢复成旧的四个参数（含两个 `--tests`） | `门禁跑全量单测不许再用类级过滤` 与 `命令两平台…` 同时变红 |
| M2 | `GATE_TASKS = listOf(":app:testReleaseUnitTest", "--tests", "com.redtv.tv.core.spider.FilterModelShippedTest")`（只留一个类） | 新用例变红（证明 `contains("--tests")` 这条不只是形式） |

- [ ] **Step 6: 提交**

```bash
bash ./gradlew --offline :tools:trainer:test 2>&1 | tail -6
git -c user.name=redtv-dev -c user.email=dev@redtv.local add \
  tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Retrain.kt \
  tools/trainer/src/test/kotlin/com/redtv/tv/trainer/RetrainTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "fix(trainer): 回测门禁改跑 app 全量单测，去掉类级过滤盲区"
git status --porcelain --untracked-files=no
```

---

### Task 4: 刷新重放待确认横幅（`REVLOOP-GAP-RELOAD`）

**裁定**：会话新增 `pendingConfirmText()`，`GET /` 重放，Enter 不再盲确认。

**Files:**
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewSession.kt`（`confirm()` 之后加自报口；`confirmText` 保持 private）
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewServer.kt:116`（`confirm` 取值）
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewSessionTest.kt`、`tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewServerRenderTest.kt`

**Interfaces:**
- Consumes：`pending: Pair<String, Action>?`（`:94`，只活在内存里）、`current()`、`confirmText(c, verdict)`（`:239-241`，private）。
- Produces：`fun ReviewSession.pendingConfirmText(): String?`——有待确认且仍指向当前卡片时返回与 `Outcome.NeedConfirm.text` **逐字相同**的文案，否则 `null`。

- [ ] **Step 1: 写失败测试**

`ReviewSessionTest.kt` 类末尾追加：

```kotlin
    @Test
    fun `待确认态要能被会话自报而不只靠本次按键结果`() {
        val h = Harness(three)
        assertNull("平时没有待确认", h.session.pendingConfirmText())
        val first = h.session.actKey("2") as Outcome.NeedConfirm
        val replay = h.session.pendingConfirmText()
        assertNotNull("刷新要还能看见横幅", replay)
        assertEquals("重放的文案必须与按键结果逐字相同", first.text, replay)
        h.session.cancel()
        assertNull("取消后不许再重放", h.session.pendingConfirmText())
    }
```

`ReviewServerRenderTest.kt` 里追加（`import org.junit.Assert.assertFalse` 和 `import org.junit.Assert.assertNull` 按需补）：

```kotlin
    @Test
    fun `刷新（GET /）要重放待确认横幅`() {
        val h = Harness()
        assertTrue(h.session.actKey("2") is Outcome.NeedConfirm)
        val html = ReviewServer(h.session).render(null)
        assertTrue("按 Enter 确认必须还在：$html", html.contains("按 Enter 确认"))
        assertTrue("横幅要指名清退后果：$html", html.contains("预置片库"))
    }

    @Test
    fun `没有待确认时刷新不许凭空冒出横幅`() {
        val h = Harness()
        assertFalse("平时刷新不该假装有确认在等",
            ReviewServer(h.session).render(null).contains("按 Enter 确认"))
    }
```

- [ ] **Step 2: 跑到失败**

```bash
rm -rf tools/trainer/build/test-results
bash ./gradlew --offline :tools:trainer:test --tests "*ReviewSessionTest*" --tests "*ReviewServerRenderTest*" 2>&1 | tail -20
```

Expected: 先编译红（`pendingConfirmText` 未定义）；补上 `ReviewSession.pendingConfirmText()` 的空实现（`return null`）再跑一次，此时 `刷新（GET /）要重放待确认横幅` 与 `待确认态要能被会话自报…` 须为**行为红**——这一步是为了留下「接线层确实没重放」的证据，不许跳过。

- [ ] **Step 3: 写最小实现**

`ReviewSession.kt`，紧接 `confirm()` 之后插入：

```kotlin
    /**
     * 待确认横幅的自报口（spec §8.3）。
     *
     * 横幅过去只从本次 `Outcome.NeedConfirm` 取，`pending` 却活在会话内存里：刷新（`GET /`）后
     * 横幅消失、pending 还在，用户看不见承诺却只要按 Enter 就真的清退。
     * 条目一旦不再是当前卡片就返回 null——那说明状态已经变了，宁可让人重按原键。
     */
    fun pendingConfirmText(): String? {
        val (key, action) = pending ?: return null
        val verdict = action.verdict ?: return null
        val c = current() ?: return null
        return if (key == c.row.key) confirmText(c, verdict) else null
    }
```

`ReviewServer.kt:116` 的 `confirm` 取值改为：

```kotlin
        val confirm = if (out is Outcome.NeedConfirm) out.text else session.pendingConfirmText()
```

- [ ] **Step 4: 跑到通过**

```bash
rm -rf tools/trainer/build/test-results
bash ./gradlew --offline :tools:trainer:test --tests "*ReviewSessionTest*" --tests "*ReviewServerRenderTest*" --tests "*ReviewPageTest*" 2>&1 | tail -10
```

Expected: PASS。`ReviewPageTest:99-102`（横幅渲染含「预置片库」「设备下次开机」「Enter」「Esc」）**不许改**、仍绿；`不留必须先二次确认且确认前一字不写` 仍绿。

- [ ] **Step 5: 证明新测试有牙（变异取证）**

| 变异 | 做法 | 预期 |
|---|---|---|
| M1 | `pendingConfirmText()` 直接 `return null` | `待确认态要能被会话自报…` 与 `刷新（GET /）要重放…` 变红 |
| M2 | `ReviewServer.render` 的 `confirm` 退回 `if (out is Outcome.NeedConfirm) out.text else null` | `刷新（GET /）要重放待确认横幅` 变红（证明接线与状态两侧各自都有牙） |
| M3 | `pendingConfirmText()` 去掉 `key == c.row.key` 比对（无条件吐横幅） | 三条全绿 ⇒ **如实登记「条目换人后返回 null」这一支当前无断言覆盖**；本轮按裁定不加新用例（要构造 pending 与 current 不一致得先改状态机），只登记不许隐瞒 |
| M4 | `pendingConfirmText()` 里改用 `cancelText`（随便换一句文案） | `assertEquals(first.text, replay)` 变红（证明重放与按键结果同源） |

- [ ] **Step 6: 提交**

```bash
bash ./gradlew --offline :tools:trainer:test 2>&1 | tail -6
git -c user.name=redtv-dev -c user.email=dev@redtv.local add \
  tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewSession.kt \
  tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewServer.kt \
  tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewSessionTest.kt \
  tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewServerRenderTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "fix(trainer): 刷新重放待确认横幅，Enter 不再盲确认"
git status --porcelain --untracked-files=no
```

---

### Task 5: 台账与文档回写 + 全量门禁收口

**Files:**
- Modify: `docs/superpowers/specs/2026-10-26-mod1-review-loop-design.md:418-421`（§11.2 链路命令）
- Modify: `docs/superpowers/specs/evidence/2026-10-26-review-loop/smoke.md`（§7.1 四行、§7.3 处置、§8.5 门禁段）
- 本计划文件：`docs/superpowers/plans/2026-10-29-review-loop-gap-fixes.md`（Task 1-4 执行中的口径漂移就地回写，与既往计划一致）

**Interfaces:**
- Consumes：Task 1-4 的四个提交号（`git log --oneline -5` 现跑取）。
- Produces：§7.1 台账里四行从「遗留」改成「已解（2026-10-29）」并各自带提交号；不新增记忆条目（四件的结案依据全在 `smoke.md` 与 git 里，属可派生信息）。

- [ ] **Step 1: 当场重测台账形状（文档里的数字必须来自本次实跑）**

```bash
cd "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv"
awk -F'\t' '!/^#/ && NF>=8 && $1!="pool" {
  n++; if ($7 ~ /重裁/) { c++; h=gsub(/ · 重裁: /, "|"); if (h>maxh) maxh=h };
  if (length($7)>maxlen) maxlen=length($7); if ($7 ~ /…$/) t++
} END { print "rows="n" chainRows="c" maxHops="maxh" maxNoteLen="maxlen" tailEllipsis="t }' \
  docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv
```

Expected: 与 §7.1 旧行「第 480 行实测出现 3 段『重裁:』」**不一致**（那组数字量的是 `C:/tmp/mod1-e2e/repo` 副本工作树）。把上面这条命令的输出原样抄进文档，**旧数字不许当主树事实引用**。

- [ ] **Step 2: 回写 §7.1 四行**

把 `smoke.md` 里这四行的「处置」列改成下述形状（编号与缺口描述列保持原样，只在处置列改写；`<sha>` 用 Step 6 的 `git log --oneline` 现取短号）：

```markdown
| `REVLOOP-GAP-RELOAD` | ... | **已解（2026-10-29，用户裁定「刷新重放待确认横幅」）**：`ReviewSession.pendingConfirmText()` + `ReviewServer.render` 从会话状态取横幅，提交 `<sha>` |
| `REVLOOP-GAP-CHAIN` | ... | **已解（2026-10-29，用户裁定「超长从最旧一跳丢，保最新」）**：`ReviewLedger.foldChain` 从最旧段折叠并留 ` · 更早 n 段留痕已折叠`，提交 `<sha>`。主树现值（2026-10-29 实跑）：`rows=… chainRows=… maxHops=… maxNoteLen=… tailEllipsis=…`——旧登记那组「第 480 行 3 段重裁」量的是副本工作树，不是主树 |
| `REVLOOP-GAP-NOTLIVE` | ... | **已解（2026-10-29，用户裁定「如实报『预置库无此条』，不卡队列」）**：`Writers.purgeAsset` 改三态 `PurgeOutcome`，`NotInAsset` 走 `Outcome.Advanced.warn` 上屏；台账与派生表照写、队列照走、`panel().debt` 仍为 0（spec §9.4 本就不算欠账），提交 `<sha>` |
| `REVLOOP-GAP-GATEFILTER` | ... | **已解（2026-10-29，用户裁定「门禁改跑 app 全量单测」）**：`Retrain.GATE_TASKS` 去掉两个 `--tests` 类级过滤，提交 `<sha>` |
```

- [ ] **Step 3: 回写 §7.3 与 §8.5**

§7.3 标题下的两条正文**不改**（那是当时代码形状的记录），在小节末尾追加：

```markdown
> **处置（2026-10-29）**：上面两条已在 `docs/superpowers/plans/2026-10-29-review-loop-gap-fixes.md` 的四件修复里结案（§7.1 对应行的提交号）。
> 第 1 条里「台账第 480 行实测 3 段重裁」的出处是副本工作树，主树现值见 §7.1 同行的 2026-10-29 实跑数字。
```

§8.5 那句「门禁命令（`Retrain.kt:46-49`）本轮**未改**，仍是 `--tests` 两个类的类级过滤」后追加：

```markdown
> **后续（2026-10-29）**：门禁命令已改为完整 `:app:testReleaseUnitTest`（`REVLOOP-GAP-GATEFILTER` 结案），「门禁绿＝全量绿」从此成立。
```

- [ ] **Step 4: 同步 spec §11.2 的链路命令**

`docs/superpowers/specs/2026-10-26-mod1-review-loop-design.md:418-421` 的 code fence 内三条行合并成一条，并在 fence 下补一句出处：

```text
bash ./gradlew --offline :tools:trainer:train
bash ./gradlew --offline :app:testReleaseUnitTest
```

```markdown
> 2026-10-29 更新：门槛②③原写作两个 `--tests` 类级过滤（只跑那两个类的用例：2026-10-26 读数 12+8=20；2026-10-29 本树实测 21），实测造成门禁视野盲区（`smoke.md` §7.2 B），现按用户裁定改为完整 app 单测。
```

- [ ] **Step 5: 全量门禁 + 生成件字节核对**

```bash
rm -rf tools/trainer/build/test-results app/build/test-results
rm -f app/build/reports/lint-results-release.html app/build/reports/lint-results-release.xml app/build/reports/lint-results-release.txt
md5sum app/src/main/assets/filter_model.txt app/src/test/resources/mod1_corpus.tsv \
  docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md > /tmp/gap-fixes-md5-before.txt
bash ./gradlew --offline :tools:trainer:test 2>&1 | tail -8
bash ./gradlew --offline :app:testReleaseUnitTest 2>&1 | tail -8
bash ./gradlew --offline :app:lintRelease 2>&1 | tail -8
md5sum -c /tmp/gap-fixes-md5-before.txt
```

Expected（**本轮不跑 `train`，三件生成件必须逐字不变**）：
- `:tools:trainer:test`：0 failure / 0 error；
- `:app:testReleaseUnitTest`：0 failure / 0 error（这正是 Task 3 之后的门禁本体，须实跑，不许引上一轮数字）；
- `lintRelease`：error 数 0（warning 数按本次报告如实记，不为清零去动代码）；
- `md5sum -c`：三件全部 `OK`。

聚合读数（中文断言原文只从 XML 抽）：

```bash
grep -ho '<testsuite [^>]*' app/build/test-results/testReleaseUnitTest/*.xml \
  | sed -E 's/.*tests="([0-9]+)".*failures="([0-9]+)".*errors="([0-9]+)".*/\1 \2 \3/' \
  | awk '{t+=$1;f+=$2;e+=$3} END{print "app tests="t" failures="f" errors="e}'
grep -ho '<testsuite [^>]*' tools/trainer/build/test-results/test/*.xml \
  | sed -E 's/.*tests="([0-9]+)".*failures="([0-9]+)".*errors="([0-9]+)".*/\1 \2 \3/' \
  | awk '{t+=$1;f+=$2;e+=$3} END{print "trainer tests="t" failures="f" errors="e}'
```

- [ ] **Step 6: 提交 + 收口汇报**

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local log --oneline -5
git -c user.name=redtv-dev -c user.email=dev@redtv.local add \
  docs/superpowers/plans/2026-10-29-review-loop-gap-fixes.md \
  docs/superpowers/specs/2026-10-26-mod1-review-loop-design.md \
  docs/superpowers/specs/evidence/2026-10-26-review-loop/smoke.md
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "docs(mod1): 裁决闭环四件遗留缺陷结案，回写缺口台账与门禁命令"
git status --porcelain --untracked-files=no
```

Expected: 干净。汇报口径（中文）：四件各自修法 + 提交短号 + trainer/app 实跑读数 + lint error 数 + 三件生成件 md5 一致 + 变异取证里**打不红的断言如实列出** + 明确声明本轮未 push / 未打 tag / 未出包 / 未装机 / 未动 `labels.tsv`。

---

## 不在本计划范围内（沿用登记，别顺手做）

- `REVLOOP-GAP-AGENTS` / `-KEYS` / `-DEVICE` / `-SHOT` / `-KEYEVENT` / `-HISTORY` 等常驻缺口：本轮不动。
- `REVLOOP-GAP-WIRING` **仍成立**：本轮只给 `render` 开了单测缝，`/act` 网络路径与 `ReviewMain`（真端口/真浏览器/真设备）依旧无单测；Step 6 汇报里要如实这么写。
- 模型侧：留出集 0.90 误杀、d 词表负出处仅 89 条、「模型判不要的及时删除」等仍待模型完善后再议（用户裁定），本轮不碰。
- 不新增任何写死计数钉到门禁里（用户 2026-10-28 裁定）。

---

## 执行期口径修正（2026-10-29）

执行 Task 1–4 期间出现与计划/简报不符的口径，就地回写（与既往计划一致；只记录，不改已完成代码）：

- **Task 1（`55071a7`）**：计划里的折叠轮次/丢弃段数是派单前的手算（末次 `from=2`、`更早 2 段`）；审查员另算得 `from=1`，两者均为手算、并不一致。断言只钉 `contains("更早")` 不钉具体段数，故两种手算都绿——实现按简报逐字落地、未改断言；该数字无断言覆盖，登记为覆盖 Minor。
- **Task 2（`88c0702`）**：计划对 M2 变异的预期「两条断言都变红」在单测粒度上观测不到 —— 同一用例里第一条 `assertTrue`（`out is Outcome.Advanced`）抛出后 JUnit 不再执行后续断言；正确读法是「该用例变红即证明队列照走受测」。
- **Task 3（`eaea5af`）**：简报 KDoc 里的 `1m 2s` / `858 条含 4 红` 是 2026-10-26 的历史读数，已换成当场实测；历史数字的出处记为 `smoke.md` §7.2 B。本轮收口实跑（HEAD `a838b92`）`bash ./gradlew --offline :app:testReleaseUnitTest --rerun-tasks`（`--rerun-tasks` 仅为本次强制真跑；`Retrain.GATE_TASKS` 不含该参数）：`BUILD SUCCESSFUL in 1m 19s`，XML 聚合 `app tests=912 failures=0 errors=0`。
- **Task 4（`a838b92`）**：简报的用例名 `刷新（GET /）…` 含 `/`，不能作 JVM 方法名，改为 `刷新（GET 根路径）要重放待确认横幅`；用例体与断言未动。M3 变异如预期保持全绿：`pendingConfirmText()` 里「pending 已不再指向当前卡片 ⇒ 返回 null」一支当前没有任何断言覆盖，已登记，未粉饰。
- **新登记、本计划不修**：`REVLOOP-GAP-WARNRELOAD` —— `Outcome.Advanced.warn`（如「预置库无此条」这句）只活在当次 `/act` 响应里，刷新即丢；与 `-RELOAD` 同一类缺口，但不在本轮四条裁定范围内。
- **最终审查修复（`5e4fc45`）**：全分支审查提的两条 Important 由一次修复派单收掉——① `ReviewServer.render` 的 `card == null` 分支原先只输出「队列已空」，把 `error`/`notice`（含 `Advanced.warn`）整体丢掉，最后一条清退的实话一次都上不了屏；现将两路提到空队列分支内渲染（`confirm` 仍留在卡片内：`current() == null` 时 `pendingConfirmText()` 必为 null，`card == null && confirm != null` 结构上不可达）。② Task 2 的 `NOT_IN_ASSET` 文案断言式地说「本就没有…没打墓碑」，在「清退成功 + 派生表失败 + 重确认」路径上为假（`NotLive` 实为上一轮已墓碑化）；按裁定**只改文案**使其对两态都成立，不引入已清退状态（要区分须改 `AssetTombstone`，另立缺口）。计划正文 Task 2 代码块里的旧串为派单时原文，保留不动。
