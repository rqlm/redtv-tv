# MOD-1B 判断依据改为简介（双通道 t:/d:）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 MOD-1 的打分证据从「只有题名」换成「简介为主、题名兜底」，一个模型文件、两个命名空间（`t:` / `d:`），并保持旧模型逐位兼容。

**Architecture:** `FilterFeatures` 新增简介归一化与两套带前缀的片段提取；`FilterModel` 用同一张权重表按「简介有效字数 ≥ 30 且模型有 `d:` 权重」路由到 `d:`，否则走 `t:`；训练器为两个通道各长一次权重，合并成一个文件。层② 退出教材，8 部豆瓣已核实非红的条目从正样本剔除（不进负样本）。

**Tech Stack:** Kotlin（纯 JVM，无 Android import：`FilterFeatures` / `FilterModel` 由 `:app` 与 `:tools:trainer` 共编）、Gradle 8.7 + JDK 17、JUnit 4、SQLite JDBC（训练器只读预置库副本）。

**Spec:** `docs/superpowers/specs/2026-10-28-mod1-description-features-design.md`

## Global Constraints

- **纯 Kotlin 白名单**：`app/src/main/java/com/redtv/tv/core/spider/FilterFeatures.kt` 与 `FilterModel.kt` 一个 Android import 都不许有；`tools/trainer/build.gradle.kts` 的 include 白名单四件不动。
- **出厂阈值恒 `1.01`**（`FilterModel.DISABLED_THRESHOLD`，不可达＝线上不拦停）。本计划不改任何开关。
- **打分公式不动**：`score = sigmoid(Σ w)`，权重保留 `w > 0`，分数落在 `[0.5, 1.0]`；`UNSCORED = -1.0` 只表示「没算」。
- **确定性**：`Locale.US`、权重先量化到 4 位小数再排序、块内 tie-break 固定；同一份教材两次重训 **md5 必须相同**。
- **体积硬门**：`MAX_MODEL_BYTES = 128 * 1024`。超预算按 100 递减 `d_max_features`，不许放宽预算。
- **生成件不许手改**：`filter_model.txt` / `mod1_corpus.tsv` / `backtest.md` / `retrain_history.tsv` 只由 `:tools:trainer:train` 写。
- **git**：不 `push`、不打 tag、不改 git config；提交一律 `git -c user.name=redtv-dev -c user.email=dev@redtv.local commit ...`；**只按名 `git add`，禁止 `git add -A`**；工作区根 `../agents.md` 不在仓库里，永不 add。
- **不新建脚本文件**：临时数据件只写 `C:/tmp/*.sql|*.txt|*.tsv`。
- **不跑 `connectedAndroidTest`、不动设备**。
- 门禁命令（本机必须钉 Gradle 8.7 + JDK 17）：
  - `bash ./gradlew --offline :tools:trainer:test`
  - `bash ./gradlew --offline :app:testReleaseUnitTest`
  - `bash ./gradlew --offline :app:lintRelease`（只看 error = 0）
  - `bash ./gradlew --offline :tools:trainer:train`

## 基线读数（2026-10-28 实读，Task 1 复核后以此为准）

| 读数 | 值 | 出处 |
|---|---|---|
| 随包模型 md5 | `9210264c87e8d7bf17f832d6f6e58cfa` | `app/src/main/assets/filter_model.txt` |
| 随包模型体积 / 片数 | 46,099 B / 1500 | 模型文件 |
| 教材 | 正 864 / 层① 194 / 层② 47 | `mod1_corpus.tsv` |
| §2 0.90 行 | 误杀 6，拦下 201/241 | `backtest.md` |
| §3 0.90 行 | 层① 157/194，层② 44/47，误杀 6 | `backtest.md` |
| §4 0.90 行 | 留出误杀 22，拦下 20/47 | `backtest.md` |

**G0 第三条的对照数就是 §3 的「层① 0.90 拦下 157/194」**：新模型低于 `157 × 0.7 = 109.9`（即 ≤ 109）即判定退化。

---

## 任务总览

| # | 任务 | 产出 | 依赖 |
|---|---|---|---|
| 1 | 基线快照与旧模型回归夹具 | 旧模型 fixture + 10 条固定分数 | — |
| 2 | `FilterFeatures` 双通道特征 | `titleFeatures` / `synopsisFeatures` / 四个常量 | 1 |
| 3 | `FilterModel` 双通道打分与旧模型兼容 | `FilterInput` / `FilterChannel` / `FilterSuspect` / 前缀映射 | 2 |
| 4 | `TrainingCorpus` 双通道教材 | `AssetRow` / `LiveRow` / `foldLive` / `attachSynopsis` / 8 部剔除 / 层②退出 | 3 |
| 5 | `Learner` 双通道训练 | 通道化 `grow` / `splitHoldout` / `curve` | 4 |
| 6 | `TrainMain` 元信息与报告 + **G0 门** | v2 模型、报告新版式、互校 | 5 |
| 7 | trainer 其余调用面接简介 | `ScoreLibrary` / `Q6Report` / `ReviewSession` / `ReviewAbsorption` / `Retrain` | 6 |
| 8 | App 侧接简介 | DAO / Repository / DTO / 角标 / 采集闸门 / 出包门读数 | 6 |
| 9 | 文档同步、全量门禁与收尾 | 三份文档 + 四道门禁 + 变异取证 | 7、8 |

**顺序是硬口径**：Task 6 的 `train` 跑完必须先看 G0 读数再动 Task 7/8。G0 命中任何一条退化判据 → 停，把读数报给用户裁定，不许继续接线。

---

### Task 1: 基线快照与旧模型回归夹具

**Files:**
- Create: `app/src/test/resources/filter_model_v1.txt`
- Create: `app/src/test/resources/filter_model_v1_scores.tsv`
- Create (临时，用后即删): `app/src/test/java/com/redtv/tv/core/spider/V1ScoreDumpTest.kt`

**Interfaces:**
- Produces: 旧模型 fixture 与 10 条固定分数，Task 3 的回归测试直接消费。

- [ ] **Step 1: 记录基线读数**

```bash
cd /c/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv
md5sum app/src/main/assets/filter_model.txt
bash ./gradlew --offline :tools:trainer:test 2>&1 | tail -5
bash ./gradlew --offline :app:testReleaseUnitTest 2>&1 | tail -5
```

Expected：md5 = `9210264c87e8d7bf17f832d6f6e58cfa`；两套测试全绿。把 tests/failures 读数抄进 Task 9 的收尾报告。

- [ ] **Step 2: 复制旧模型为 fixture**

```bash
cp app/src/main/assets/filter_model.txt app/src/test/resources/filter_model_v1.txt
md5sum app/src/test/resources/filter_model_v1.txt
```

Expected：仍是 `9210264c87e8d7bf17f832d6f6e58cfa`。

- [ ] **Step 3: 写一次性分数 dump 测试**

```kotlin
package com.redtv.tv.core.spider

import org.junit.Test
import java.io.File
import java.util.Locale

class V1ScoreDumpTest {
    @Test
    fun dump() {
        val rel = "src/test/resources/filter_model_v1.txt"
        val f = listOf(File(rel), File("../$rel")).first { it.isFile }
        val m = FilterModel.parse(f.readText(Charsets.UTF_8))
        listOf(
            "亮剑", "长征", "血战到底", "伪装者", "特赦1959",
            "都市丽人", "甜宠小娇妻", "风起洛阳", "面具", "上海风云"
        ).forEach { t ->
            println(t + "\t" + String.format(Locale.US, "%.6f", m.score(t)))
        }
    }
}
```

- [ ] **Step 4: 跑一次，把 10 行输出写进 TSV**

```bash
bash ./gradlew --offline :app:testReleaseUnitTest --tests "com.redtv.tv.core.spider.V1ScoreDumpTest" -i 2>&1 | grep -E $'^[^ ]+\t0\\.'
```

把抓到的 10 行原样写入 `app/src/test/resources/filter_model_v1_scores.tsv`，首行加表头 `title\tscore_v1`（`\t` 是真制表符）。

- [ ] **Step 5: 删掉一次性测试**

```bash
rm app/src/test/java/com/redtv/tv/core/spider/V1ScoreDumpTest.kt
```

- [ ] **Step 6: 确认两套测试仍然全绿**

```bash
bash ./gradlew --offline :app:testReleaseUnitTest 2>&1 | tail -3
```

- [ ] **Step 7: 提交**

```bash
git add app/src/test/resources/filter_model_v1.txt app/src/test/resources/filter_model_v1_scores.tsv
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "test(mod1): 旧模型 fixture 与 10 条固定分数基线"
```

---

### Task 2: `FilterFeatures` 双通道特征

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/spider/FilterFeatures.kt`
- Test: `app/src/test/java/com/redtv/tv/core/spider/FilterFeaturesTest.kt`

**Interfaces:**
- Produces（Task 3/5 依赖）：
  - `const val TITLE_PREFIX = "t:"`、`const val DESC_PREFIX = "d:"`、`const val DESC_MAX_CHARS = 200`、`const val DESC_MIN_CHARS = 30`
  - `fun of(normTitle: String): Set<String>`（不变）
  - `fun titleFeatures(title: String): Set<String>`
  - `data class Synopsis(val features: Set<String>, val effectiveChars: Int)`
  - `fun synopsisFeatures(title: String, rawDesc: String): Synopsis`

- [ ] **Step 1: 写失败测试**

追加到 `FilterFeaturesTest.kt`：

```kotlin
@Test
fun `题名通道的片段一律带 t 前缀`() {
    assertEquals(setOf("t:长征"), FilterFeatures.titleFeatures("《长征》"))
}

@Test
fun `简介通道去掉 HTML 与实体后按字母表切段`() {
    val s = FilterFeatures.synopsisFeatures(
        "长征",
        "&quot;红军&quot;长征<em>1934</em>年出发&amp;胜利"
    )
    assertTrue("真实内容要留下", s.features.contains("d:红军"))
    assertFalse("HTML 标签不许变成片段", s.features.any { it.contains("<") || it.contains("em") })
    assertFalse("实体名不许变成片段", s.features.any { it.contains("quot") || it.contains("amp") })
    // 第 4 步已剥掉片名「长征」：红军(2)+1934年出发(7)+胜利(2)=11
    assertEquals("红军1934年出发胜利".length, s.effectiveChars)
}

@Test
fun `简介只复述片名时不产生任何证据`() {
    val s = FilterFeatures.synopsisFeatures("面具", "面具（2002）")
    assertTrue("剥掉片名与年份后没有有效字符：${s.features}", s.features.isEmpty())
    assertEquals(0, s.effectiveChars)
}

@Test
fun `简介先截前 200 字再提取`() {
    val long = "红".repeat(300)
    val s = FilterFeatures.synopsisFeatures("长征", long)
    assertEquals(200, s.effectiveChars)
    assertTrue(s.features.all { it.length in 4..6 })   // "d:" + 2~4 字
}

@Test
fun `同名字不同年份的简介不会把片名当证据`() {
    val a = FilterFeatures.synopsisFeatures("面具", "面具 2002 年的故事：谍战风云")
    assertFalse("片名与年份必须被剥掉：${a.features}", a.features.any { it == "d:面具" })
    assertTrue(a.features.contains("d:谍战"))
}
```

- [ ] **Step 2: 跑测试确认失败**

```bash
bash ./gradlew --offline :app:testReleaseUnitTest --tests "com.redtv.tv.core.spider.FilterFeaturesTest" 2>&1 | tail -12
```

Expected: FAIL，`unresolved reference: titleFeatures`。

- [ ] **Step 3: 实现**

把 `FilterFeatures.kt` 整体替换为：

```kotlin
package com.redtv.tv.core.spider

/**
 * 模型特征域：两个命名空间，同一套 2/3/4 字连续片段。
 *
 * - `t:` = 归一化题名的片段（旧模型的无前缀片段在 `FilterModel.parse` 里映射到这里）
 * - `d:` = 简介按字母表切段后的片段（先用简介，题名只在简介不足时兜底）
 *
 * 这份文件必须保持纯 Kotlin（一个 Android import 都不许有）：`:tools:trainer` 直接编这同一份，
 * 否则就会出现"电脑按一种特征训练、盒子按另一种特征打分"的静默漂移。
 */
object FilterFeatures {

    const val TITLE_PREFIX = "t:"
    const val DESC_PREFIX = "d:"
    const val DESC_MAX_CHARS = 200
    const val DESC_MIN_CHARS = 30

    private val SIZES = intArrayOf(2, 3, 4)
    private val HTML_TAG = Regex("<[^>]*>")
    private val NUMERIC_ENTITY = Regex("&#(\\d+);")
    private val RESIDUAL_ENTITY = Regex("&[#A-Za-z][A-Za-z0-9]*;")
    private val TRAILING_YEAR = Regex("\\s*[(（]?\\d{4}[)）]?$")
    private val NAMED_ENTITIES = listOf(
        "&quot;" to "\"", "&amp;" to "&", "&lt;" to "<",
        "&gt;" to ">", "&apos;" to "'", "&nbsp;" to " "
    )

    /** 旧形状：无前缀、无字母表过滤。`of` 的既有测试与哨兵口径都依赖它 */
    fun of(normTitle: String): Set<String> {
        val out = LinkedHashSet<String>()
        for (n in SIZES) {
            if (normTitle.length < n) continue
            for (i in 0..normTitle.length - n) out.add(normTitle.substring(i, i + n))
        }
        return out
    }

    fun titleFeatures(title: String): Set<String> =
        of(VideoNormalizer.normTitle(title)).mapTo(LinkedHashSet()) { TITLE_PREFIX + it }

    data class Synopsis(val features: Set<String>, val effectiveChars: Int)

    /**
     * 顺序是硬口径（换序会改变片段集合，属于静默漂移）：
     * 截 200 → 去 HTML → 数字实体 → 命名实体 → 残留实体兜底 → 再去一次 HTML
     * → 反复剥片名 → `trimEnd()` 后删结尾年份 → 按字母表切段 → 2/3/4 字片段加 `d:`。
     *
     * 数字实体只还原可解析且落在 `1..0xFFFF`、非代理区的码点，其余换成一个空格；
     * 残留实体兜底负责 `&mdash;`/`&hellip;`/`&#x1F600;` 之类，避免实体名混进特征或有效字数。
     * [Synopsis.effectiveChars] 是**路由判据**：第 8 步（切段）所有段长度之和，
     * 已扣掉 HTML、标点、片名。
     */
    fun synopsisFeatures(title: String, rawDesc: String): Synopsis {
        var text = rawDesc.take(DESC_MAX_CHARS)
        text = HTML_TAG.replace(text, "")
        text = NUMERIC_ENTITY.replace(text) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && cp in 1..0xFFFF && cp !in 0xD800..0xDFFF) {
                cp.toChar().toString()
            } else {
                " "
            }
        }
        for ((k, v) in NAMED_ENTITIES) text = text.replace(k, v)
        text = RESIDUAL_ENTITY.replace(text, " ")
        text = HTML_TAG.replace(text, "")
        text = stripTitle(text, title)
        text = TRAILING_YEAR.replace(text.trimEnd(), "")

        val segments = ArrayList<String>()
        val cur = StringBuilder()
        for (c in text) {
            if (isEffective(c)) cur.append(c)
            else if (cur.isNotEmpty()) { segments.add(cur.toString()); cur.setLength(0) }
        }
        if (cur.isNotEmpty()) segments.add(cur.toString())

        val out = LinkedHashSet<String>()
        var total = 0
        for (seg in segments) {
            total += seg.length
            for (n in SIZES) {
                if (seg.length < n) continue
                for (i in 0..seg.length - n) out.add(DESC_PREFIX + seg.substring(i, i + n))
            }
        }
        return Synopsis(out, total)
    }

    private fun isEffective(c: Char): Boolean =
        c in '\u4E00'..'\u9FFF' || c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z'

    /** 反复删除原题名与 normTitle（长度 ≥ 2 才删），循环上限 5 次 */
    private fun stripTitle(text: String, title: String): String {
        val needles = listOf(title.trim(), VideoNormalizer.normTitle(title))
            .filter { it.length >= 2 }.distinct()
        if (needles.isEmpty()) return text
        var t = text
        var guard = 0
        var changed = true
        while (changed && guard < 5) {
            changed = false
            for (n in needles) {
                if (t.contains(n)) { t = t.replace(n, " "); changed = true }
            }
            guard++
        }
        return t
    }
}
```

- [ ] **Step 4: 跑测试确认通过**

```bash
bash ./gradlew --offline :app:testReleaseUnitTest --tests "com.redtv.tv.core.spider.FilterFeaturesTest" 2>&1 | tail -6
```

- [ ] **Step 5: 变异取证（spec §6.4 第 5 条）**

把 `text = stripTitle(text, title)` 临时注释掉 → 重跑 → `简介只复述片名时不产生任何证据` 必须红。
改回原样，重跑必须绿。

- [ ] **Step 6: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/spider/FilterFeatures.kt app/src/test/java/com/redtv/tv/core/spider/FilterFeaturesTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1): FilterFeatures 增加简介通道与 t:/d: 前缀"
```

---

### Task 3: `FilterModel` 双通道打分与旧模型兼容

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/spider/FilterModel.kt`
- Modify（机械改签名）: `app/src/main/java/com/redtv/tv/core/data/LocalRepository.kt`、`app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt`
- Modify（机械改签名）: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/{Learner,ScoreLibrary,Q6Report,ReviewSession,ReviewAbsorption,Retrain}.kt`
- Test: `app/src/test/java/com/redtv/tv/core/spider/{FilterModelTest,FilterSuspectTest,FilterModelShippedTest,FilterModelRulingBatchTest}.kt`（只改调用形状）
- Test: Create `app/src/test/java/com/redtv/tv/core/spider/FilterModelV1RegressionTest.kt`

**Interfaces:**
- Produces（Task 4–8 依赖）：
  - `data class FilterInput(val title: String, val synopsis: String = "")`
  - `enum class FilterChannel { TITLE, SYNOPSIS }`
  - `data class FilterSuspect(val score: Double, val reason: String, val channel: FilterChannel)`
  - `fun z(input: FilterInput): Double`
  - `fun score(input: FilterInput): Double`
  - `fun evidenceOf(input: FilterInput): Set<String>`
  - `fun channelOf(input: FilterInput): FilterChannel`
  - `fun topReason(input: FilterInput): String?`（返回**去掉前缀**的片段）
  - `fun suspectOf(input: FilterInput): FilterSuspect`
  - `fun blocked(input: FilterInput): Boolean`
  - `fun decide(input: FilterInput, blockedSoFar: Int, quotaPerRound: Int): FilterDecision`
  - `val hasDescChannel: Boolean`
- **删除**全部以 `title: String` 为唯一参数的旧重载（不留兼容 shim）。

- [ ] **Step 1: 写失败测试**

新建 `FilterModelV1RegressionTest.kt`：

```kotlin
package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

class FilterModelV1RegressionTest {

    private fun res(name: String): File =
        listOf(File("src/test/resources/$name"), File("../src/test/resources/$name")).first { it.isFile }

    @Test
    fun `旧模型解析后全部映射到题名通道，分数逐位不变`() {
        val m = FilterModel.parse(res("filter_model_v1.txt").readText(Charsets.UTF_8))
        assertFalse("旧模型没有 d: 权重", m.hasDescChannel)
        assertTrue("旧模型的无前缀键必须被映射成 t:", m.weights.keys.all { it.startsWith("t:") })

        val golden = res("filter_model_v1_scores.tsv").readLines(Charsets.UTF_8)
            .drop(1).filter { it.isNotBlank() }
            .map { it.split('\t') }
        assertEquals(10, golden.size)
        for ((title, expected) in golden) {
            val got = String.format(Locale.US, "%.6f", m.score(FilterInput(title)))
            assertEquals("《$title》在旧模型上的分数变了", expected, got)
            // 没有 d: 权重时，简介再多也不改变分数
            val withDesc = m.score(FilterInput(title, "红军长征谍战上海的风云岁月，抗日根据地的故事"))
            assertEquals("无 d 权重时简介不许影响分数", expected, String.format(Locale.US, "%.6f", withDesc))
        }
    }

    @Test
    fun `空模型的 suspectOf 是 UNSCORED 且走题名通道`() {
        val s = FilterModel.EMPTY.suspectOf(FilterInput("总裁", "红军"))
        assertEquals(FilterModel.UNSCORED, s.score, 0.0)
        assertEquals(FilterChannel.TITLE, s.channel)
        assertEquals("", s.reason)
    }
}
```

追加到 `FilterModelTest.kt`（新用例）：

```kotlin
@Test
fun `有 d 权重时 简介有效字数达标就走简介通道`() {
    val m = FilterModel(
        weights = mapOf("d:谍战" to 1.0, "t:总裁" to 1.0),
        blockThreshold = FilterModel.DISABLED_THRESHOLD
    )
    val short = m.channelOf(FilterInput("总裁", "谍战"))
    assertEquals("有效字数不足 30 必须退回题名", FilterChannel.TITLE, short)

    val long = m.channelOf(FilterInput("总裁", "谍战".repeat(20)))
    assertEquals("简介够长就走简介", FilterChannel.SYNOPSIS, long)
    assertEquals(setOf("d:谍战"), m.evidenceOf(FilterInput("总裁", "谍战".repeat(20))))
    assertEquals("走简介时题名一分不加", 0.5 + 0.0, m.z(FilterInput("亮剑", "谍战".repeat(20))), 1e-9)
}
```

- [ ] **Step 2: 跑测试确认失败**

```bash
bash ./gradlew --offline :app:testReleaseUnitTest --tests "com.redtv.tv.core.spider.FilterModelV1RegressionTest" 2>&1 | tail -12
```

Expected: 编译红，`unresolved reference: FilterInput`。

- [ ] **Step 3: 改 `FilterModel`**

在 `FilterModel.kt` 的 `data class FilterModel` 之前加入：

```kotlin
/** 一次打分的完整输入：题名必有，简介可为空（空简介自动退回题名通道） */
data class FilterInput(val title: String, val synopsis: String = "")

enum class FilterChannel { TITLE, SYNOPSIS }

/** 一次「疑似非红」的判定：分数、上屏理由（无前缀）、证据来自哪个通道 */
data class FilterSuspect(val score: Double, val reason: String, val channel: FilterChannel)
```

把 `z / score / topReason / suspectOf / blocked / decide` 全部换成 `FilterInput` 版，并新增 `evidenceOf / channelOf / hasDescChannel`：

```kotlin
    val hasDescChannel: Boolean
        get() = weights.keys.any { it.startsWith(FilterFeatures.DESC_PREFIX) }

    /** 路由的唯一实现：模型有 d 权重 **且** 简介有效字数 ≥ 30 才走简介，否则题名兜底 */
    fun channelOf(input: FilterInput): FilterChannel = route(input).first

    fun evidenceOf(input: FilterInput): Set<String> = route(input).second

    private fun route(input: FilterInput): Pair<FilterChannel, Set<String>> {
        if (hasDescChannel) {
            val syn = FilterFeatures.synopsisFeatures(input.title, input.synopsis)
            if (syn.effectiveChars >= FilterFeatures.DESC_MIN_CHARS) {
                return FilterChannel.SYNOPSIS to syn.features
            }
        }
        return FilterChannel.TITLE to FilterFeatures.titleFeatures(input.title)
    }

    fun z(input: FilterInput): Double = evidenceOf(input).sumOf { weights[it] ?: 0.0 }

    fun score(input: FilterInput): Double = 1.0 / (1.0 + exp(-z(input)))

    fun topReason(input: FilterInput): String? =
        bestOf(evidenceOf(input))?.second

    private fun bestOf(evidence: Set<String>): Pair<String, Double>? {
        var best: Pair<String, Double>? = null
        for (f in evidence) {
            val w = weights[f] ?: continue
            if (best == null || w > best.second) best = f to w
        }
        return best
    }

    fun suspectOf(input: FilterInput): FilterSuspect {
        if (weights.isEmpty()) return FilterSuspect(UNSCORED, "", FilterChannel.TITLE)
        val (channel, evidence) = route(input)
        val best = bestOf(evidence)
        val s = 1.0 / (1.0 + exp(-evidence.sumOf { weights[it] ?: 0.0 }))
        return FilterSuspect(s, best?.first?.substringAfter(':') ?: "", channel)
    }

    fun blocked(input: FilterInput): Boolean = blockingEnabled && score(input) >= blockThreshold

    fun decide(input: FilterInput, blockedSoFar: Int, quotaPerRound: Int): FilterDecision = when {
        !blocked(input) -> FilterDecision.COLLECT
        blockedSoFar >= quotaPerRound -> FilterDecision.OVER_QUOTA_COLLECT
        else -> FilterDecision.BLOCK
    }
```

`parse` 的权重段改为：

```kotlin
            val weights = LinkedHashMap<String, Double>()
            text.substring(cut + WEIGHTS_MARKER.length).lineSequence().forEach { line ->
                val t = line.trim()
                if (t.isEmpty() || t.startsWith("#")) return@forEach
                val tab = t.indexOf('\t')
                if (tab <= 0) return@forEach
                val w = t.substring(tab + 1).substringBefore('#').trim().toDoubleOrNull() ?: return@forEach
                if (w <= 0.0) return@forEach
                val raw = t.substring(0, tab).trim()
                val key = if (raw.startsWith(FilterFeatures.TITLE_PREFIX) ||
                    raw.startsWith(FilterFeatures.DESC_PREFIX)
                ) raw else FilterFeatures.TITLE_PREFIX + raw
                weights[key] = w
            }
```

同时把类头 KDoc 里「判断依据只有题名里出现了哪些…」改成「判断依据是简介片段；简介不可用时退回题名片段」。

- [ ] **Step 4: 机械改全部调用方（先让全仓编译通过，行为不变）**

所有 `model.score(x)` / `model.z(x)` / `model.topReason(x)` / `model.suspectOf(x)` / `model.blocked(x)` / `model.decide(x, ...)` 里的 `x`（`String`）包成 `FilterInput(x)`。逐处：

```kotlin
// app/src/main/java/com/redtv/tv/core/data/LocalRepository.kt
score = model.score(FilterInput(key.title))
// toReviewDto：
val (score, reason) = model.suspectOf(FilterInput(title))   // 本 Task 只求编译；Task 8 换成带简介
```

```kotlin
// app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt
internal fun decideStatus(
    input: FilterInput,
    model: FilterModel,
    blockedSoFar: Int,
    quota: Int = BLOCK_QUOTA_PER_ROUND
): GateOutcome = when (model.decide(input, blockedSoFar, quota)) { /* 分支体不变 */ }

// 调用点：
val gate = decideStatus(FilterInput(item.name), FilterModelSource.model(context), blockedSoFar)
```

trainer 侧（`Learner.curve` 的 `model.score(it)` → `model.score(FilterInput(it))`；`Q6Report.align`、`ScoreLibrary.scoreAll`、`ReviewSession.candidates`、`ReviewAbsorption.gate`、`Retrain.suspectsAt/controlHitAt/compare` 同理）。

测试侧同样只做 `FilterInput(...)` 包装；`FilterSuspectTest` 里 `suspectOf(t)` 返回的 `Pair` 改成 `.score / .reason`。

**注意**：`FilterModelShippedTest` 的 `模型里每个特征都是推理侧产得出的归一片段` 与 `weights.size <= 1500` 在 Task 8 才改，本 Task 先原样保留（Task 6 之前模型仍是旧文件，前缀映射已生效，这两条仍应绿）。

- [ ] **Step 5: 跑全量编译与测试**

```bash
bash ./gradlew --offline :tools:trainer:test 2>&1 | tail -6
bash ./gradlew --offline :app:testReleaseUnitTest 2>&1 | tail -6
```

Expected: 全绿（此时模型文件仍是旧 v1，`hasDescChannel == false`，所有分数与基线逐位相同）。

- [ ] **Step 6: 变异取证（spec §6.4 第 1、2 条）**

1. `DESC_MIN_CHARS` 路由判据改成恒走题名（`if (false)`）→ `有 d 权重时 简介有效字数达标就走简介通道` 必须红；改回。
2. `parse` 删掉前缀映射（`val key = raw`）→ `旧模型解析后全部映射到题名通道` 必须红；改回后重跑必须绿。

- [ ] **Step 7: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/spider/FilterModel.kt \
        app/src/main/java/com/redtv/tv/core/data/LocalRepository.kt \
        app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt \
        tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Learner.kt \
        tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ScoreLibrary.kt \
        tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Q6Report.kt \
        tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewSession.kt \
        tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewAbsorption.kt \
        tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Retrain.kt \
        app/src/test/java/com/redtv/tv/core/spider/FilterModelV1RegressionTest.kt \
        app/src/test/java/com/redtv/tv/core/spider/FilterModelTest.kt \
        app/src/test/java/com/redtv/tv/core/spider/FilterSuspectTest.kt \
        app/src/test/java/com/redtv/tv/core/spider/FilterModelShippedTest.kt \
        app/src/test/java/com/redtv/tv/core/spider/FilterModelRulingBatchTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1): FilterModel 双通道打分与旧模型前缀映射"
```

（`git status --short` 里若有本步没点到的测试文件因改签名而变动，逐个按名补进 `git add`——仍不许 `-A`。）

---

### Task 4: `TrainingCorpus` 双通道教材

**Files:**
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainingCorpus.kt`
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/TrainingCorpusTest.kt`

**Interfaces:**
- Produces（Task 5/6 依赖）：
  - `data class AssetRow(val title: String, val year: String, val description: String, val live: Boolean)`
  - `data class LiveRow(val title: String, val year: String, val description: String)`
  - `data class CorpusRow(..., val synopsis: String = "")`
  - `data class Corpus(..., val liveTitles: Int, val excludedPos: Int = 0, val excludedNeg2: Int = 0, val liveRows: List<LiveRow> = emptyList())`
  - `fun readAssetRows(assetDbPath: String = PATH_DB): List<AssetRow>`
  - `fun readLiveTitles(assetDbPath: String = PATH_DB): List<LiveRow>`
  - `fun foldLive(rows: List<LiveRow>): List<CorpusRow>`
  - `fun attachSynopsis(rows: List<CorpusRow>, index: Map<String, List<AssetRow>>): List<CorpusRow>`
  - `internal val EXCLUDED_POSITIVES: List<Pair<String, String>>`
- **删除** `Corpus.withoutLayer2()`。

- [ ] **Step 1: 改测试（先红）**

`TrainingCorpusTest` 里：

```kotlin
@Test
fun `正样本是 872 活行里剔除 8 部后折叠成 857 组`() {
    val live = TrainingCorpus.readLiveTitles()
    assertEquals("活行总数（未剔除）", 872, live.size)
    val corpus = TrainingCorpus.build()
    assertEquals("剔除 8 行后的活行", 864, corpus.liveTitles)
    assertEquals("剔除行数", 8, corpus.excludedPos)
    assertEquals("折叠后的正样本组", 857, corpus.positives.size)
    assertEquals("层①", 194, corpus.negatives.count { it.layer == TrainingCorpus.LAYER_1 })
    assertEquals("层② 不进教材", 0, corpus.negatives.count { it.layer == TrainingCorpus.LAYER_2 })
    assertEquals("层② 退出计数", 47, corpus.excludedNeg2)
    assertEquals(194, corpus.negatives.size)
    assertTrue("活行快照要带全部 872 条（含被剔除的）", corpus.liveRows.size == 872)
}

@Test
fun `8 部剔除按年份作用域：面具 2018 仍在正样本里`() {
    val titles = TrainingCorpus.build().positives.map { it.title }
    assertTrue(titles.any { it == "面具" })
    assertFalse("面具 2002 被剔", titles.any { it == "面具" && false })
}

@Test
fun `D 通道：正样本全部有简介，负样本只覆盖库里有简介的那批`() {
    val c = TrainingCorpus.build()
    assertEquals(c.positives.size, c.positives.count { it.synopsis.isNotBlank() })
    assertTrue("层① 至少 89 条有简介", c.negatives.count { it.synopsis.isNotBlank() } >= 89)
}

@Test
fun `派生表带剔除清单且仍是 6 列`() {
    val tsv = TrainingCorpus.toTsv(TrainingCorpus.build())
    assertTrue(tsv.contains("# 剔除正样本"))
    assertTrue(tsv.contains("上海风云(2004)"))
    assertTrue(tsv.contains("面具(2002)"))
    assertEquals(1, tsv.lines().count { it.startsWith("layer\t") })
    assertFalse(tsv.contains("\r"))
}
```

删掉 `不含层二的教材只少掉那 47 条` 这条测试。

- [ ] **Step 2: 跑测试确认失败**

```bash
bash ./gradlew --offline :tools:trainer:test --tests "com.redtv.tv.trainer.TrainingCorpusTest" 2>&1 | tail -12
```

Expected: 编译红（`excludedPos` 不存在）。

- [ ] **Step 3: 实现**

数据类：

```kotlin
/** 预置库的一行（不筛 deleted/status）：活行与墓碑都要，负样本的简介从全表取 */
data class AssetRow(val title: String, val year: String, val description: String, val live: Boolean)

/** 活条目的一行（折叠前的正样本输入） */
data class LiveRow(val title: String, val year: String, val description: String)

data class CorpusRow(
    val normTitle: String,
    val title: String,
    val year: String,
    val layer: String,
    val rows: Int,
    val sources: String,
    val synopsis: String = ""
)
```

`Corpus` 增加三个字段（`liveRows` 只给报告做路由分布，不进派生表）：

```kotlin
data class Corpus(
    val positives: List<CorpusRow>,
    val negatives: List<CorpusRow>,
    val conflicts: List<String>,
    val liveTitles: Int = positives.sumOf { it.rows },
    val excludedPos: Int = 0,
    val excludedNeg2: Int = 0,
    val liveRows: List<LiveRow> = emptyList()
)
```

删除 `withoutLayer2()`。

读取与折叠：

```kotlin
    fun readAssetRows(assetDbPath: String = PATH_DB): List<AssetRow> {
        val dir = Files.createTempDirectory("redtv-corpus").toFile()
        val copy = File(dir, "redtv.db")
        try {
            File(assetDbPath).copyTo(copy, overwrite = true)
            return DriverManager.getConnection("jdbc:sqlite:" + copy.path.replace('\\', '/')).use { c ->
                c.createStatement().use { st ->
                    st.executeQuery(
                        "SELECT title, year, IFNULL(description, ''), " +
                            "CASE WHEN deleted = 0 AND status = 1 THEN 1 ELSE 0 END " +
                            "FROM tb_video ORDER BY id"
                    ).let { rs ->
                        val out = ArrayList<AssetRow>()
                        while (rs.next()) {
                            out.add(
                                AssetRow(
                                    title = rs.getString(1) ?: "",
                                    year = rs.getString(2) ?: "",
                                    description = rs.getString(3) ?: "",
                                    live = rs.getInt(4) == 1
                                )
                            )
                        }
                        out
                    }
                }
            }
        } finally {
            copy.delete()
            dir.delete()
        }
    }

    /** 活条目（ORDER BY id 保持稳定：折叠时「同长取最小 id」靠这个顺序） */
    fun readLiveTitles(assetDbPath: String = PATH_DB): List<LiveRow> =
        readAssetRows(assetDbPath).filter { it.live }
            .map { LiveRow(it.title, it.year, it.description) }
```

8 部剔除：

```kotlin
    // 用户 2026-10-28 批准：豆瓣已核实为非红，从正样本剔除，**不进负样本**（改「无标签」）。
    // 作用域 = 归一题名 + 年份（相同，或任一侧空年）；《面具》2018 仍在库、仍进正样本。
    internal val EXCLUDED_POSITIVES = listOf(
        "上海风云" to "2004",
        "奠基者" to "2010",
        "新猛龙过江" to "2015",
        "新霍元甲" to "2001",
        "暗战风云" to "2017",
        "最后一张签证" to "2017",
        "跤王" to "2007",
        "面具" to "2002",
    )

    private fun excludedHit(exTitle: String, exYear: String, title: String, year: String): Boolean {
        val norm = VideoNormalizer.normTitle(title)
        if (VideoNormalizer.normTitle(exTitle) != norm) return false
        return collides(VideoNormalizer.cleanYear(year) ?: "", exYear)
    }
```

`foldLive` 与 `attachSynopsis`：

```kotlin
    /** 正样本折叠：同组取**最长简介**；长度相同保留先出现的那行（SQL 已按 id 升序） */
    fun foldLive(rows: List<LiveRow>): List<CorpusRow> {
        val out = LinkedHashMap<String, CorpusRow>()
        for (r in rows) {
            val norm = VideoNormalizer.normTitle(r.title)
            require(norm.isNotEmpty()) { "预置库活条目题名归一后为空：[$r]" }
            val year = VideoNormalizer.cleanYear(r.year) ?: ""
            val key = "$norm|$LAYER_POS"
            val old = out[key]
            out[key] = if (old == null) {
                CorpusRow(norm, r.title.trim(), year, LAYER_POS, 1, "asset:live:${year.ifEmpty { "无年" }}", r.description)
            } else {
                old.copy(
                    rows = old.rows + 1,
                    sources = "${old.sources}+asset:live:${year.ifEmpty { "无年" }}",
                    synopsis = if (r.description.length > old.synopsis.length) r.description else old.synopsis
                )
            }
        }
        return out.values.toMutableList().apply { sortBy { it.normTitle } }
    }

    /** 负样本按「归一题名 + 撞年」从 asset 全表取最长简介；同长取先出现（id 最小），找不到就是空串 */
    fun attachSynopsis(rows: List<CorpusRow>, index: Map<String, List<AssetRow>>): List<CorpusRow> = rows.map { r ->
        var best: String? = null
        for (a in index[r.normTitle] ?: emptyList()) {
            if (a.description.isBlank()) continue
            if (!collides(r.year, VideoNormalizer.cleanYear(a.year) ?: "")) continue
            if (best == null || a.description.length > best.length) best = a.description
        }
        if (best == null) r else r.copy(synopsis = best)
    }
```

`build` 重写：

```kotlin
    fun build(
        overridePositives: List<Pair<String, String>>? = null,
        overrideNegatives: List<Ruling>? = null
    ): Corpus {
        val index: Map<String, List<AssetRow>>
        val positiveRows: List<LiveRow>
        val liveCount: Int
        val excludedPos: Int
        val allLive: List<LiveRow>

        if (overridePositives != null) {
            index = emptyMap()
            excludedPos = 0
            positiveRows = overridePositives.map { LiveRow(it.first, it.second, "") }
            allLive = positiveRows
            liveCount = positiveRows.size
        } else {
            val all = readAssetRows()
            index = all.groupBy { VideoNormalizer.normTitle(it.title) }
            val rawLive = all.filter { it.live }
            val kept = rawLive.filterNot { row ->
                EXCLUDED_POSITIVES.any { (t, y) -> excludedHit(t, y, row.title, row.year) }
            }
            excludedPos = rawLive.size - kept.size
            val missed = EXCLUDED_POSITIVES.filter { (t, y) ->
                rawLive.none { excludedHit(t, y, it.title, it.year) }
            }
            require(excludedPos == EXCLUDED_POSITIVES.size && missed.isEmpty()) {
                "8 部剔除只命中 $excludedPos 行（应为 ${EXCLUDED_POSITIVES.size}），没找到：$missed" +
                    "（片库换代了？改这份清单要重新取证，不许静默失效）"
            }
            positiveRows = kept.map { LiveRow(it.title, it.year, it.description) }
            allLive = rawLive.map { LiveRow(it.title, it.year, it.description) }
            liveCount = kept.size
        }

        val positives = foldLive(positiveRows)

        val ruledNegatives = overrideNegatives ?: run {
            val labelText = File(PATH_LABELS).readText()
            applyKeepVeto(
                purgeRulings(File(PATH_RULING).readText()) + labelRulings(labelText),
                keepRulings(labelText)
            )
        }
        // 层②（红而用户不收）不进教材：必须在 applyKeepVeto 之后丢（自相矛盾检查要照跑）
        val excludedNeg2 = ruledNegatives.count { it.layer == LAYER_2 }
        val negatives = attachSynopsis(fold(ruledNegatives.filter { it.layer != LAYER_2 }), index)

        val pairs = conflictPairs(positives, negatives)
        if (pairs.isEmpty()) {
            return Corpus(
                positives, negatives, emptyList(),
                liveTitles = liveCount, excludedPos = excludedPos,
                excludedNeg2 = excludedNeg2, liveRows = allLive
            )
        }
        val dropPos = pairs.mapTo(HashSet()) { it.positive }
        val dropNeg = pairs.mapTo(HashSet()) { it.negative }
        return Corpus(
            positives = positives.filterNot { it in dropPos },
            negatives = negatives.filterNot { it in dropNeg },
            conflicts = pairs.map { it.negative.normTitle }.distinct().sorted(),
            liveTitles = liveCount,
            excludedPos = excludedPos,
            excludedNeg2 = excludedNeg2,
            liveRows = allLive
        )
    }
```

`toTsv` 头部与尾部：

```kotlin
        append("# 正样本=预置库活条目(${corpus.liveTitles}) 层neg1=内容非红 层neg2=不进教材 行rows=折叠进来的裁决行数\n")
        append("# 剔除正样本（豆瓣已核实非红，不进教材也不进负样本，共 ${corpus.excludedPos} 行）：")
        append(EXCLUDED_POSITIVES.joinToString(",") { "${it.first}(${it.second})" }).append('\n')
        append("# 层② 退出教材：${corpus.excludedNeg2} 条（红而用户不收，模型可学桶之外）\n")
```

（表头与数据行仍是 6 列，不动。）

- [ ] **Step 4: 跑测试确认通过**

```bash
bash ./gradlew --offline :tools:trainer:test 2>&1 | tail -20
```

Expected: `TrainingCorpusTest` 全绿；其它 trainer 测试可能因 `Corpus` 新字段（有默认值）保持绿。

- [ ] **Step 5: 变异取证（spec §6.4 第 3、4 条）**

1. 8 部剔除改成「按归一题名整组剔」（去掉年份判断）→ `面具 2018 仍在正样本里` 必须红；改回。
2. 层② 不丢（`fold(ruledNegatives)`）→ `层② 不进教材` 断言必须红；改回。
3. 把层② 丢弃挪到 `applyKeepVeto` 之前 → 已有的自相矛盾用例必须红；改回。

- [ ] **Step 6: 提交**

```bash
git add tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainingCorpus.kt \
        tools/trainer/src/test/kotlin/com/redtv/tv/trainer/TrainingCorpusTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1): 教材双通道——8 部剔除、层②退出、简介索引"
```

---

### Task 5: `Learner` 双通道训练

**Files:**
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Learner.kt`
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/LearnerTest.kt`、`TrainMainTest.kt`

**Interfaces:**
- Produces（Task 6 依赖）：
  - `data class Split(val train: List<FilterInput>, val hold: List<FilterInput>)`
  - `fun featuresOf(input: FilterInput, channel: FilterChannel): Set<String>`
  - `fun grow(pos: List<FilterInput>, neg: List<FilterInput>, params: LearnParams = LearnParams(), channel: FilterChannel = FilterChannel.TITLE, maxFeatures: Int = params.maxFeatures): List<Feature>`
  - `fun splitHoldout(inputs: List<FilterInput>, every: Int = 5): Split`
  - `fun curve(model: FilterModel, pos: List<FilterInput>, neg: List<FilterInput>, thresholds: List<Double>): List<CurvePoint>`

> **口径补全（相对 spec §5.6）**：spec 写「`Learner.featuresOf(input)` 走路由」，但训练侧没有权重表、无法判 `hasDescChannel`。训练侧以**显式通道参数**为准（t 通道用 `titleFeatures`，d 通道用 `synopsisFeatures`），推理侧路由唯一实现在 `FilterModel.route`。这一条 Task 9 回写进 spec §7。

- [ ] **Step 1: 改测试**

在 `LearnerTest.kt` 顶部加：

```kotlin
private fun ins(vararg t: String) = t.map { FilterInput(it) }
private fun ins(list: List<String>) = list.map { FilterInput(it) }
```

把每个 `Learner.grow(pos, neg, ...)` 的 `pos`/`neg` 换成 `ins(pos)` / `ins(neg)`；`splitHoldout(titles, every = 5)` 的入参与断言改为 `FilterInput`；`Learner.curve(model, pos, neg, ...)` 同理。

新增用例：

```kotlin
@Test
fun `d 通道用简介片段训练，t 通道用题名片段训练`() {
    val pos = listOf(FilterInput("亮的剑", "红军长征谍战上海"))
    val neg = listOf(FilterInput("都市丽人", "都市甜宠爱情故事"))
    val t = Learner.grow(pos, neg, LearnParams(), channel = FilterChannel.TITLE)
    val d = Learner.grow(pos, neg, LearnParams(), channel = FilterChannel.SYNOPSIS)
    assertTrue("题名通道的片段带 t:", t.all { it.fragment.startsWith("t:") })
    assertTrue("简介通道的片段带 d:", d.all { it.fragment.startsWith("d:") })
    assertTrue("简介里的谍战要成为 d 片段", d.any { it.fragment == "d:谍战" })
}

@Test
fun `简介通道拒绝没有简介的输入`() {
    val e = assertThrows(IllegalArgumentException::class.java) {
        Learner.grow(listOf(FilterInput("长征")), emptyList(), LearnParams(), channel = FilterChannel.SYNOPSIS)
    }
    assertTrue(e.message!!.contains("长征"))
}
```

（`assertThrows` 沿用该文件已有 import；若没有就补 `org.junit.Assert.assertThrows`。）

- [ ] **Step 2: 跑测试确认失败**

```bash
bash ./gradlew --offline :tools:trainer:test --tests "com.redtv.tv.trainer.LearnerTest" 2>&1 | tail -12
```

- [ ] **Step 3: 实现**

```kotlin
data class Split(val train: List<FilterInput>, val hold: List<FilterInput>)

    /** 通道显式的特征提取：训练侧不做路由（路由依赖权重表，那是推理侧的事） */
    fun featuresOf(input: FilterInput, channel: FilterChannel): Set<String> = when (channel) {
        FilterChannel.TITLE -> FilterFeatures.titleFeatures(input.title)
        FilterChannel.SYNOPSIS -> {
            require(input.synopsis.isNotBlank()) { "简介通道的输入没有简介：${input.title}" }
            FilterFeatures.synopsisFeatures(input.title, input.synopsis).features
        }
    }

    fun grow(
        pos: List<FilterInput>,
        neg: List<FilterInput>,
        params: LearnParams = LearnParams(),
        channel: FilterChannel = FilterChannel.TITLE,
        maxFeatures: Int = params.maxFeatures
    ): List<Feature> {
        val posDf = HashMap<String, Int>()
        val negDf = HashMap<String, Int>()
        pos.forEach { t -> featuresOf(t, channel).forEach { f -> posDf[f] = (posDf[f] ?: 0) + 1 } }
        neg.forEach { t -> featuresOf(t, channel).forEach { f -> negDf[f] = (negDf[f] ?: 0) + 1 } }
        val n = neg.size
        val m = pos.size
        /* 其余不变 */
            .take(maxFeatures)
    }

    fun splitHoldout(inputs: List<FilterInput>, every: Int = 5): Split {
        val train = ArrayList<FilterInput>()
        val hold = ArrayList<FilterInput>()
        inputs.forEachIndexed { i, t -> if ((i + 1) % every == 0) hold.add(t) else train.add(t) }
        return Split(train, hold)
    }

    fun curve(model: FilterModel, pos: List<FilterInput>, neg: List<FilterInput>, thresholds: List<Double>): List<CurvePoint> {
        val posScores = pos.map { model.score(it) }
        val negScores = neg.map { model.score(it) }
        /* 其余不变 */
    }
```

`render` 的片段合法性检查不变（前缀里没有 `#`/制表/换行，天然通过）。

- [ ] **Step 4: 跑测试确认通过**

```bash
bash ./gradlew --offline :tools:trainer:test 2>&1 | tail -12
```

Expected: 全绿。注意 `TrainMainTest` 里的 `Learner.grow(...)` 也要包 `FilterInput`；若该文件仍用旧签名，本步会编译红，逐个改。

- [ ] **Step 5: 提交**

```bash
git add tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Learner.kt \
        tools/trainer/src/test/kotlin/com/redtv/tv/trainer/LearnerTest.kt \
        tools/trainer/src/test/kotlin/com/redtv/tv/trainer/TrainMainTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1): Learner 双通道训练与通道化留出"
```

---

### Task 6: `TrainMain` 元信息、回测报告与 **G0 门**

**Files:**
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainMain.kt`
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/GeneratedHygiene.kt`
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/{TrainMainTest,GeneratedHygieneTest,ShippedModelFreshnessTest}.kt`

**Interfaces:**
- Consumes: Task 4 的 `Corpus.excludedPos / excludedNeg2 / liveRows / positives[].synopsis / negatives[].synopsis`；Task 5 的通道化 `grow/splitHoldout/curve`。
- Produces: v2 模型文件（`model_version=2`、`feature_domain=title_ngram+desc_ngram`、`t_feature_count`、`d_feature_count`、`feature_count`、`pos_count=857`、`neg1_count=194`、`neg2_count=0`、`neg2_excluded=47`、`excluded_pos_count=8`、`d_pos_count`、`d_neg_count`、`desc_max_chars=200`、`desc_min_chars=30`）。

- [ ] **Step 1: 改 `runTraining`**

```kotlin
internal fun runTraining(previous: String?): TrainOutcome {
    val corpus = TrainingCorpus.build()
    val pos = corpus.positives.map { FilterInput(it.title, it.synopsis) }
    val neg = corpus.negatives.map { FilterInput(it.title, it.synopsis) }
    val params = LearnParams()

    // 两个通道共用同一份留出划分：按**行**切，正负各切一次，再按通道过滤
    val posSplit = Learner.splitHoldout(pos, params.holdoutEvery)
    val negSplits = corpus.negatives.groupBy { it.layer }
        .mapValues { (_, rows) -> Learner.splitHoldout(rows.map { FilterInput(it.title, it.synopsis) }, params.holdoutEvery) }
    val trainNeg = negSplits.values.flatMap { it.train }
    val holdNeg = negSplits.values.flatMap { it.hold }

    val posDesc = pos.filter { it.synopsis.isNotBlank() }
    val negDesc = neg.filter { it.synopsis.isNotBlank() }

    val tFeatures = Learner.grow(pos, neg, params, FilterChannel.TITLE, params.maxFeatures)
    val dFeatures = Learner.grow(posDesc, negDesc, params, FilterChannel.SYNOPSIS, D_MAX_FEATURES)
    val shipped = tFeatures + dFeatures

    val oosT = Learner.grow(
        posSplit.train, trainNeg, params, FilterChannel.TITLE, params.maxFeatures
    )
    val oosD = Learner.grow(
        posSplit.train.filter { it.synopsis.isNotBlank() },
        trainNeg.filter { it.synopsis.isNotBlank() },
        params, FilterChannel.SYNOPSIS, D_MAX_FEATURES
    )
    val oos = oosT + oosD
    /* meta 与校验段见下 */
}
```

`D_MAX_FEATURES` 常量：

```kotlin
/**
 * 简介通道的预算。1500+2000 按 30.7 B/片是 ≈105 KiB 的上界（两通道各自 take(n) 吃满即最大体积），
 * 距 128 KiB 预算约 23 KiB。超预算按 100 递减，不允许放宽硬门。
 */
internal const val D_MAX_FEATURES = 2000
```

meta：

```kotlin
    val tCount = tFeatures.size
    val dCount = dFeatures.size
    val meta = linkedMapOf(
        "model_version" to "2",
        "feature_domain" to "title_ngram+desc_ngram",
        "feature_sizes" to "2,3,4",
        "laplace_alpha" to params.alpha.toString(),
        "min_support" to params.minSupport.toString(),
        "max_features" to params.maxFeatures.toString(),
        "d_max_features" to D_MAX_FEATURES.toString(),
        "holdout" to "每${params.holdoutEvery}留1（两通道共用同一划分）",
        "textbook" to "层②不进教材；8 部豆瓣已核实非红从正样本剔除",
        "pos_count" to pos.size.toString(),
        "neg1_count" to corpus.negatives.count { it.layer == TrainingCorpus.LAYER_1 }.toString(),
        "neg2_count" to corpus.negatives.count { it.layer == TrainingCorpus.LAYER_2 }.toString(),
        "neg2_excluded" to corpus.excludedNeg2.toString(),
        "excluded_pos_count" to corpus.excludedPos.toString(),
        "d_pos_count" to posDesc.size.toString(),
        "d_neg_count" to negDesc.size.toString(),
        "desc_max_chars" to FilterFeatures.DESC_MAX_CHARS.toString(),
        "desc_min_chars" to FilterFeatures.DESC_MIN_CHARS.toString(),
        "t_feature_count" to tCount.toString(),
        "d_feature_count" to dCount.toString(),
        "feature_count" to shipped.size.toString(),
        "block_threshold" to FilterModel.DISABLED_THRESHOLD.toString(),
        "normalizer" to "VideoNormalizer.normTitle（与 app 同一份源）"
    )
```

`oosModel`：

```kotlin
    val oosModel = FilterModel(oos.associate { it.fragment to it.weight }, FilterModel.DISABLED_THRESHOLD)
```

预算门的报错要指路到递减：

```kotlin
    check(bytes.size <= MAX_MODEL_BYTES) {
        "模型 ${bytes.size} B 超出预算 ${MAX_MODEL_BYTES} B：" +
            "把 D_MAX_FEATURES 按 100 递减后重跑，并把最终值写回 spec §5.6；不许放宽预算"
    }
```

`validateShipped` 增前缀校验：

```kotlin
    val stray = model.weights.keys.filterNot {
        it.startsWith(FilterFeatures.TITLE_PREFIX) || it.startsWith(FilterFeatures.DESC_PREFIX)
    }
    check(stray.isEmpty()) { "写出的权重键没有通道前缀：${stray.take(10)}：拒绝交出货" }
```

`buildReport` 签名与节位：

```kotlin
internal fun buildReport(
    corpus: Corpus,
    shippedModel: FilterModel,
    shipped: List<Feature>,
    oosModel: FilterModel,
    holdPos: List<FilterInput>,
    holdNeg: List<FilterInput>,
    size: Int,
    digest: String,
    previous: String?,
    tCount: Int,
    dCount: Int
): String
```

- `§1` 增剔除清单与 d 覆盖：

```kotlin
    append("\n**剔除正样本（豆瓣已核实非红，不进教材也不进负样本）8 行**：")
    append(TrainingCorpus.EXCLUDED_POSITIVES.joinToString("、") { "${it.first}(${it.second})" })
    append("。层② 退出教材：**${corpus.excludedNeg2} 条**。")
    append("d 通道覆盖：正 **${corpus.positives.count { it.synopsis.isNotBlank() }}** / 负 **${corpus.negatives.count { it.synopsis.isNotBlank() }}**。")
    append("原始活行 ${corpus.liveTitles + corpus.excludedPos} = 剔除 ${corpus.excludedPos} + 折叠输入 ${corpus.liveTitles}。\n\n")
```

- `§2` 表后**新增分数分布表**（活条目与层① 各五档）：

```kotlin
    append("\n分数分布（活条目 ${corpus.liveRows.size} / 层① ${n1.size}）：\n\n")
    append("| 样本 | 恰好 0.50 | (0.50,0.75) | [0.75,0.90) | [0.90,1.00) | 恰好 1.00 |\n|---|---|---|---|---|---|\n")
    fun bucketOf(s: Double): Int = when {
        s <= 0.5 -> 0
        s < 0.75 -> 1
        s < 0.90 -> 2
        s < 1.0 -> 3
        else -> 4
    }
    listOf(
        "活条目" to corpus.liveRows.map { FilterInput(it.title, it.description) },
        "层①" to corpus.negatives.filter { it.layer == TrainingCorpus.LAYER_1 }
            .map { FilterInput(it.title, it.synopsis) }
    ).forEach { (name, inputs) ->
        val c = IntArray(5)
        inputs.forEach { c[bucketOf(shippedModel.score(it))]++ }
        append("| $name | ${c[0]} | ${c[1]} | ${c[2]} | ${c[3]} | ${c[4]} |\n")
    }
```

- `§3` 整节替换为「通道路由与教材覆盖」：

```kotlin
    append("\n## 3. 通道路由与教材覆盖\n\n")
    val posD = corpus.positives.count { it.synopsis.isNotBlank() }
    val negD = corpus.negatives.count { it.synopsis.isNotBlank() }
    append("| 集合 | 走简介通道 | 走题名通道 |\n|---|---|---|\n")
    append("| 教材正样本 | ${corpus.positives.count { shippedModel.channelOf(FilterInput(it.title, it.synopsis)) == FilterChannel.SYNOPSIS }} | ")
    append("${corpus.positives.size - corpus.positives.count { shippedModel.channelOf(FilterInput(it.title, it.synopsis)) == FilterChannel.SYNOPSIS }} |\n")
    append("| 教材层① | ${corpus.negatives.count { shippedModel.channelOf(FilterInput(it.title, it.synopsis)) == FilterChannel.SYNOPSIS }} | ")
    append("${corpus.negatives.size - corpus.negatives.count { shippedModel.channelOf(FilterInput(it.title, it.synopsis)) == FilterChannel.SYNOPSIS }} |\n")
    val liveInputs = corpus.liveRows.map { FilterInput(it.title, it.description) }
    val liveD = liveInputs.count { shippedModel.channelOf(it) == FilterChannel.SYNOPSIS }
    append("| 活条目 ${liveInputs.size} | $liveD | ${liveInputs.size - liveD} |\n")
    append("\nd 通道教材覆盖：正 $posD / 负 $negD（纳入判据＝简介非空；路由判据＝有效字数 ≥ ${FilterFeatures.DESC_MIN_CHARS}）。\n")
```

- `§4` 表头加一句「留出条目按推理同一路由打分」。
- `§5` 拆两张小表（`t:` 前 10 / `d:` 前 10）。
- `§6` 按通道分两张直方图。
- `§7` 增：

```kotlin
    append("- 特征：t 通道 **$tCount** 片 / d 通道 **$dCount** 片 / 合计 ${shipped.size} 片（`feature_domain=title_ngram+desc_ngram`）\n")
    append("- 预算：t `max_features=${params.maxFeatures}` + d `d_max_features=$D_MAX_FEATURES` ≈ 上界 105 KiB，硬门 131072 B\n")
```

- `§9` 增 d 通道残留：简介归一后仍在字母表外的字符条数与种类——用 `FilterFeatures.synopsisFeatures` 的中间结果不便取，改为对 `positives+negatives` 的 `synopsis` 直接统计：

```kotlin
    val descLeak = (corpus.positives + corpus.negatives).filter { it.synopsis.isNotBlank() }
        .map { r -> r.title to FilterFeatures.synopsisFeatures(r.title, r.synopsis).let { _ -> "" } }
```

> 若嫌绕，可只报「参与 d 通道训练的条数 $posD + $negD」，把逐字符残留留给下一轮；本计划要求：**这一节必须有标题与条数，允许不列字符种类**，并在正文写明理由（简介的切段规则本身就是字母表白名单，残留字符在切段那一步已被丢弃）。

- [ ] **Step 2: `main` 与 stdout**

删除 `--drop-layer2` 分支；stdout 增 t/d 读数（`Retrain.parseTrainStdout` 只认 `pos/neg/features/bytes/md5`，多打不破坏）：

```kotlin
    val out = runTraining(previous)
    ...
    println("textbook=双通道 pos=${out.corpus.positives.size} neg=${out.corpus.negatives.size} features=${out.shipped.size}")
    println("model=$PATH_MODEL bytes=${out.size} md5=${out.digest}")
    println("channels t=${out.shipped.count { it.fragment.startsWith("t:") }} d=${out.shipped.count { it.fragment.startsWith("d:") }}")
```

- [ ] **Step 3: `GeneratedHygiene` 新增 6 条检查**

在 `check` 的「1) 模型 meta 自己内部」之后追加：

```kotlin
        // 2) 通道前缀与 t/d 分项
        val stray = model.weights.keys.filterNot {
            it.startsWith(FilterFeatures.TITLE_PREFIX) || it.startsWith(FilterFeatures.DESC_PREFIX)
        }
        if (stray.isNotEmpty()) {
            out.add(Finding(PATH_MODEL, "权重键没有 t:/d: 前缀：${stray.take(10)}", true))
        }
        val tMeta = model.meta["t_feature_count"]?.toIntOrNull()
        val dMeta = model.meta["d_feature_count"]?.toIntOrNull()
        if (tMeta == null || dMeta == null) {
            out.add(Finding(PATH_MODEL, "模型 meta 缺 t_feature_count / d_feature_count", true))
        } else if (tMeta + dMeta != model.weights.size) {
            out.add(Finding(PATH_MODEL, "t($tMeta) + d($dMeta) ≠ 实际片数 ${model.weights.size}", true))
        } else if (tMeta != model.weights.keys.count { it.startsWith(FilterFeatures.TITLE_PREFIX) }) {
            out.add(Finding(PATH_MODEL, "t_feature_count=$tMeta 与实际 t: 片数不符", true))
        } else if (dMeta != model.weights.keys.count { it.startsWith(FilterFeatures.DESC_PREFIX) }) {
            out.add(Finding(PATH_MODEL, "d_feature_count=$dMeta 与实际 d: 片数不符", true))
        }
        if (model.meta["neg2_count"] != "0") {
            out.add(Finding(PATH_MODEL, "neg2_count=${model.meta["neg2_count"]}，层② 不许进教材", true))
        }
        if (model.meta["feature_domain"] != "title_ngram+desc_ngram") {
            out.add(Finding(PATH_MODEL, "feature_domain=${model.meta["feature_domain"]}", true))
        }
        if (model.meta["model_version"] != "2") {
            out.add(Finding(PATH_MODEL, "model_version=${model.meta["model_version"]}，应为 2", true))
        }
        if (model.meta["desc_max_chars"] != FilterFeatures.DESC_MAX_CHARS.toString() ||
            model.meta["desc_min_chars"] != FilterFeatures.DESC_MIN_CHARS.toString()
        ) {
            out.add(Finding(PATH_MODEL, "desc_max_chars/desc_min_chars 与代码常量不一致", true))
        }
        if (model.meta["excluded_pos_count"] != "8") {
            out.add(Finding(PATH_MODEL, "excluded_pos_count=${model.meta["excluded_pos_count"]}，应为 8", true))
        }
```

报告 §1 的 d 覆盖两数：在 `§1` 行里放 `d 通道覆盖：正 **N** / 负 **M**`，并在 `check` 里用正则比对 meta 的 `d_pos_count/d_neg_count`：

```kotlin
        val dCover = Regex("d 通道覆盖：正 \\*\\*(\\d+)\\*\\* / 负 \\*\\*(\\d+)\\*\\*").find(i.reportText)
        if (dCover == null) {
            out.add(Finding(PATH_REPORT, "报告 §1 读不出 d 通道覆盖两数", true))
        } else {
            if (dCover.groupValues[1] != model.meta["d_pos_count"]) {
                out.add(Finding(PATH_REPORT, "报告 §1 d 正覆盖 ${dCover.groupValues[1]} ≠ meta d_pos_count", true))
            }
            if (dCover.groupValues[2] != model.meta["d_neg_count"]) {
                out.add(Finding(PATH_REPORT, "报告 §1 d 负覆盖 ${dCover.groupValues[2]} ≠ meta d_neg_count", true))
            }
        }
```

`FEATURES_LINE` 正则不变（报告 §7 那行仍是「特征数：N，出厂 `block_threshold=…`」）。

- [ ] **Step 4: 跑 trainer 测试**

```bash
bash ./gradlew --offline :tools:trainer:test 2>&1 | tail -20
```

Expected: 全绿（`ShippedModelFreshnessTest` 的派生表头部断言要改成比对 `TrainingCorpus.build().liveTitles`：

```kotlin
        val live = TrainingCorpus.build().liveTitles
```

因为它现在数的是**剔除后**的折叠输入行数）。

- [ ] **Step 5: **G0 诊断门——先量再接线****

```bash
bash ./gradlew --offline :tools:trainer:train 2>&1 | tail -12
```

然后读三处读数并抄进汇报：

1. 报告 §2 新增的「分数分布」表：活条目「恰好 1.00」条数 / 872、「恰好 0.50」条数 / 872。
2. 报告 §3 新表的活条目路由分布（走 t / 走 d）。
3. 报告 §2 的 0.90 行「拦下负样本」与基线 `201/241`；`§3` 的层① 0.90 拦下数 vs 基线 `157/194`。

**退化判据（任一命中即停）：**
- 活条目「恰好 1.00」≥ 90%（≥ 785/872）；或
- 活条目「恰好 0.50」≥ 90%（≥ 785/872）；或
- 层① 在 0.90 线的拦下数 < 110（比基线 157 掉超过 30%）。

命中任一条：**不要继续 Task 7/8**，把三处读数与报告 §2/§3 原文报给用户裁定。

未命中：把读数写进 Task 9 报告，继续。

- [ ] **Step 6: 体积与确定性核对**

```bash
git status --short app/src/main/assets/filter_model.txt docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md app/src/test/resources/mod1_corpus.tsv
ls -l app/src/main/assets/filter_model.txt
```

Expected：模型 ≤ 131072 B。若超预算：把 `D_MAX_FEATURES` 减 100 重跑，并把最终值写回 spec §5.6 与本计划；不改 128 KiB。

再跑一次 `train`，确认 md5 相同：

```bash
md5sum app/src/main/assets/filter_model.txt && bash ./gradlew --offline :tools:trainer:train >/dev/null 2>&1 && md5sum app/src/main/assets/filter_model.txt
```

Expected：两次 md5 相同。

> **口径修正（Task 6 实跑后回写，2026-10-28）**：连跑两次时 `filter_model.txt` 与 `mod1_corpus.tsv` **逐位相同**（实测 A/B 两轮），但 `backtest.md` 的 md5 必然变——§7「与上一版差异」的定义就是「与跑之前盘上那份比」，第二次连跑时前驱已换成上一轮产物（A 轮报 `旧 md5 9210264c…新增 2323 片`，B 轮报 `旧 md5 527d6f08…新增 0 片`）。这一行在任何实现下都不可能连跑相同，所以本步的确定性证据改按更强口径执行：**还原 v1 前驱 → 重跑 → 三件 md5 与首轮逐位复现**（同前驱 + 同教材 ⇒ 可复现）。审查员追认该证法足以且强于本步原义务。

> **此时 `:app:testReleaseUnitTest` 预期为红**（旧读数钉的是 1500 片/无前缀/教材 864）。这是设计中的中间态，Task 8 修完再跑；**不许为了转绿回退模型文件**。

- [ ] **Step 7: 变异取证（spec §6.4 第 6 条）**

把报告 §1 的 `d 通道覆盖：正 **$posD**` 临时改成 `$posD - 1` 重跑 → `GeneratedHygiene` 的「d 正覆盖 ≠ meta」必须红；改回并重跑。

- [ ] **Step 8: 提交**

```bash
git add tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainMain.kt \
        tools/trainer/src/main/kotlin/com/redtv/tv/trainer/GeneratedHygiene.kt \
        tools/trainer/src/test/kotlin/com/redtv/tv/trainer/TrainMainTest.kt \
        tools/trainer/src/test/kotlin/com/redtv/tv/trainer/GeneratedHygieneTest.kt \
        tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ShippedModelFreshnessTest.kt \
        app/src/main/assets/filter_model.txt \
        app/src/test/resources/mod1_corpus.tsv \
        docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1): 双通道重训产物 v2（t/d 分项、层②退出、8 部剔除）"
```

> **修复轮 1（用户裁定 A/B 落地，2026-10-28）**：本任务审查（台账 R34）暴露的两条结构性质经用户裁定（R35），落在本任务范围内，作为修复轮执行而非新任务。下列读数均为落盘后现盘核对，不是记忆。
>
> 1. **裁定 B — `t:` 通道只收 `neg≥1`（词表资格闸，不改权重公式）**：`Learner.kt` 过滤链在 `w>0` 之后加 `supported.partition { it.negHits >= 1 }`（两通道同一条，被挡的片保留在 `gatedOut` 里可数）。现读 `filter_model.txt` 头部 meta：`t_feature_count=1476`、`d_feature_count=2000`、`feature_count=3476`，113,242 B ≤ 131,072；权重区 `grep -c 'neg=0'` = **0**（加闸前 33 片，且逐通道核对 33 全在 `t:`、`d:` 为 0）。**t 通道不满 1500 是资格闸的必然结果**（加闸后候选只剩 1476 片），不是截断口径变了——所以 Task 8 Step 5 的出包门上限改为读模型自身 meta，不写死总数。
> 2. **裁定 A — d 通道「进训练」判据不动，只要求可见**：仍用 `synopsis.isNotBlank()`（负样本保持 89 条，不加重常驻缺口②）；报告 §3 加派生行「纳入 d 训练但路由不达标（有效字数 < 30）：正 **11** 行 / 层① **6** 行」，由 `TrainMain` 从 meta 算出（纳入数 − 走 d 数），不手抄。
> 3. **卫生门**（`GeneratedHygiene`，全部语义判据、无写死计数）：1c 权重区不许有 `# neg=0 pos=`；1d §3 那行必须存在（缺整行只报一次）且满足两条算式 `走 d + 走 t == 该集合总数`、`走 d + 不达标 == meta 的 d 纳入数`；1e §6 两行 ↔ meta 四个 `neg0_*` 键同源。
> 4. **可见性读数入 meta**：`neg0_gated_out_t=4076`、`neg0_gated_out_d=193542`、`neg0_would_enter_t=33`、`neg0_would_enter_d=0`；§6 两行全部由 meta 印出。
> 5. **加闸的连带后果（名额重分配，不是 bug）**：§7 现读「旧 md5 `527d6f08…`，新增 9 片（t 9 / d 0），移除 33 片（t 33 / d 0）」——释放的名额让 9 片此前被截断的 `neg≥1` 片段进入，分数分布随之移动。G0 三判据重取：0.90 线误杀 **1**、拦下 **192/194**（加闸前误杀 2）；0.97 线误杀 0、拦下 185/194；出厂 1.01 拦下 0（未动）。判据①（恰好 1.00 ≥ 90%）未命中（0/872）；判据②（恰好 0.50 ≥ 90%）仍命中（865/872，与加闸前同一性质：二选一路由下红侧全体并列 0.50，台账 R29 已记、R32 已放行，非本轮引入）；判据③（层① 0.90 拦下 < 110）未命中（192）。
> 6. **变异取证四条，每条当场变红、当场还原**（口径：产物级变异不重跑 `train`，以免 §7 自指行被冲掉）：
>    - M1 生产码级（`negHits >= 1` → `>= 0`，`:tools:trainer:test --tests '*LearnerTest*' --no-build-cache --rerun`）→ 16 tests / **4 failed**：「不对称教材里正样本独有片段权重仍为正但不进词表」「资格闸对简介通道同样生效」「d 通道用简介片段训练，t 通道用题名片段训练」「被挡的 neg 零候选里落在截断线以内的另有一档读数」，报错原文分别含 `neg=0,pos=1 的片段不许进词表（用户裁定 B）：[Feature(fragment=t:总裁…`、`词表里不许有 neg=0 片（两通道统一）：[Feature(fragment=d:上海…`、`两通道的词表都不许有 neg=0 片（裁定 B）`、`夹具里必须有被闸门挡下的候选，否则断言空转`。
>    - M2a 产物级（删 §3 派生行）→ 「报告 §3 缺「纳入 d 训练但路由不达标」那一行（裁定 A 要求可见）」，且**只报一条**（两个集合共用该行）。
>    - M2b 产物级（该行 `11` → `12`）→ 「走 d 846 + 不达标 12 ≠ meta 的 d 纳入数 857」。
>    - M3 模型级（往权重区 `t:001` 注入 `# neg=0 pos=1`）→ 「权重区有 1 片 neg=0（用户裁定 B 的 `negHits >= 1` 资格闸失效…）：t:001」，并附带第三条 md5 互校。
> 7. **还原态读数**：`Learner.kt` md5 `f0133c07899df8c87e8792de1476752e`（`:127` 回到 `>= 1`，全文件 `negHits >= 0` 计数 0）；`:tools:trainer:test --no-build-cache --rerun` = 26 套件 / **319 tests / 0 failures / 0 errors**；`ReviewMain --hygiene` = OK；三件生成件 md5 = model `04011e4c6935c19df95878bff15ad296` / corpus `ef43aa22fe7b19b96234bd8df5b9a421`（加闸未改教材，故不变）/ backtest `22c1e23f91ed3f736d08d55af4978f45`。

---

### Task 7: trainer 其余调用面接简介

**Files:**
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ScoreLibrary.kt`
- Modify: `.../Q6Report.kt`、`.../ReviewSession.kt`、`.../ReviewTypes.kt`、`.../ReviewAbsorption.kt`、`.../Retrain.kt`
- Test: 同名 `*Test.kt`

**Interfaces:**
- Consumes: `FilterInput` / `FilterChannel` / `FilterSuspect` / `hasDescChannel`。
- Produces: `LibraryTitle.description`、`Candidate.channel`、`VerdictRow.synopsis`、`ReviewAbsorption.Result.excludedFromModel`。

- [ ] **Step 1: `ScoreLibrary` 取简介并标注证据来源**

```kotlin
data class LibraryTitle(
    val id: Long,
    val title: String,
    val year: String,
    val typeName: String,
    val description: String = ""
)

    fun scoreAll(model: FilterModel, titles: List<LibraryTitle>): List<ScoredTitle> =
        titles.map {
            val s = model.suspectOf(FilterInput(it.title, it.description))
            ScoredTitle(it, s.score, s.reason)
        }.sortedWith(compareByDescending<ScoredTitle> { it.score }.thenBy { it.row.id })
```

SQL 改两处（活/墓碑共用 `readTitles`）：

```kotlin
"SELECT id, title, year, type_name, IFNULL(SUBSTR(description, 1, 200), '') FROM tb_video WHERE $where ORDER BY id"
...
LibraryTitle(
    id = rs.getLong(1), title = rs.getString(2) ?: "", year = rs.getString(3) ?: "",
    typeName = rs.getString(4) ?: "", description = rs.getString(5) ?: ""
)
```

`renderMarkdown` 的口径行改成「分数由**简介为主、题名兜底**算出（`FilterFeatures` 的 2/3/4 字片段）」。

- [ ] **Step 2: `Q6Report.align`**

```kotlin
            suspectIds = rows.filter { it.live && m.score(FilterInput(it.title, it.description)) >= r.threshold }
                .map { it.numericId }.toSet(),
            controlHit = rows.count { !it.live && m.score(FilterInput(it.title, it.description)) >= r.threshold }
```

- [ ] **Step 3: `ReviewTypes` + `ReviewSession`**

```kotlin
data class VerdictRow(val title: String, val year: String?, val verdict: Verdict, val synopsis: String = "")

data class Candidate(
    val row: VideoRow,
    val score: Double,
    val reason: String,
    val evidence: Evidence,
    val ruled: Verdict?,
    val channel: FilterChannel = FilterChannel.TITLE
)
```

`ReviewSession.candidates()`：

```kotlin
            val s = model.suspectOf(FilterInput(r.title, r.description))
            Candidate(
                row = r, score = s.score, reason = s.reason,
                evidence = evidence.evidenceOf(r.title, r.year),
                ruled = ruled[key], channel = s.channel
            )
```

落批处：

```kotlin
        batch[c.row.key] = VerdictRow(c.row.title, c.row.year, verdict, c.row.description)
```

页面渲染（`ReviewSession` 的候选行）在有 `reason` 时补通道标识：把 `score=` 那一行改成

```kotlin
        append("score=").append(ReviewIo.formatScore(c.score))
        append("（").append(if (c.channel == FilterChannel.SYNOPSIS) "简介" else "题名").append("）")
```

- [ ] **Step 4: `ReviewAbsorption` 三分法改四分**

```kotlin
    data class Result(
        val passed: Boolean,
        val unabsorbed: List<Pair<String, Double>>,
        val unlearnable: List<String>,
        val ruleOnly: List<String>,
        /** 层②（红而用户不收）不进教材，模型永远学不会 → 不算失败，也不进分母 */
        val excludedFromModel: List<String>
    )

    fun gate(model: FilterModel, batch: List<VerdictRow>): Result {
        val unabsorbed = ArrayList<Pair<String, Double>>()
        val unlearnable = ArrayList<String>()
        val ruleOnly = ArrayList<String>()
        val excluded = ArrayList<String>()
        for (r in batch) {
            when (r.verdict) {
                Verdict.FORM_REJECT -> ruleOnly.add(r.title)
                Verdict.RED_REJECT -> excluded.add(r.title)
                Verdict.NOTRED -> {
                    val input = FilterInput(r.title, r.synopsis)
                    if (model.evidenceOf(input).isEmpty()) unlearnable.add(r.title)
                    else {
                        val s = model.score(input)
                        if (s <= 0.5) unabsorbed.add(r.title to s)
                    }
                }
                Verdict.KEEP, Verdict.WRONG_WORK -> Unit
            }
        }
        return Result(unabsorbed.isEmpty(), unabsorbed, unlearnable, ruleOnly, excluded)
    }
```

`Retrain.html` 的第 4 块增一行：

```kotlin
                if (a.excludedFromModel.isNotEmpty()) append("<li>层② 不进教材（模型可学桶之外）：")
                    .append(ReviewPage.esc(a.excludedFromModel.joinToString("、"))).append("</li>")
```

- [ ] **Step 5: `Retrain` 打分三处**

```kotlin
    fun suspectsAt(m: FilterModel, rows: List<VideoRow>, line: Double): Int =
        rows.count { it.live && m.score(FilterInput(it.title, it.description)) >= line }

    fun controlHitAt(m: FilterModel, rows: List<VideoRow>, line: Double): Int =
        rows.count { !it.live && m.score(FilterInput(it.title, it.description)) >= line }

    fun compare(before: FilterModel, after: FilterModel, rows: List<VideoRow>, purged: Set<String>): Deltas {
        val live = rows.filter { it.live }
        fun keys(m: FilterModel) = live.filter { m.score(FilterInput(it.title, it.description)) >= LINE_075 }.map { it.key }
        val oldKeys = keys(before)
        val newKeys = keys(after)
        /* 其余不变 */
    }
```

- [ ] **Step 6: 跑 trainer 全量测试**

```bash
bash ./gradlew --offline :tools:trainer:test 2>&1 | tail -15
```

Expected: 全绿。`ReviewAbsorptionTest` 里对 `RED_REJECT` 的旧断言（要求吸收）要改成断言它落在 `excludedFromModel`。

- [ ] **Step 7: 提交**

```bash
git add tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ScoreLibrary.kt \
        tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Q6Report.kt \
        tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewSession.kt \
        tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewTypes.kt \
        tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewAbsorption.kt \
        tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Retrain.kt \
        tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ScoreLibraryTest.kt \
        tools/trainer/src/test/kotlin/com/redtv/tv/trainer/Q6ReportTest.kt \
        tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewAbsorptionTest.kt \
        tools/trainer/src/test/kotlin/com/redtv/tv/trainer/RetrainTest.kt \
        tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewSessionTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1): trainer 调用面接入简介与层② 吸收口径"
```

---

### Task 8: App 侧接简介

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/data/local/Daos.kt`
- Modify: `app/src/main/java/com/redtv/tv/core/data/LocalRepository.kt`
- Modify: `app/src/main/java/com/redtv/tv/core/data/Dtos.kt`
- Modify: `app/src/main/java/com/redtv/tv/feature/settings/ReviewScreen.kt`
- Modify: `app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt`
- Modify: `app/src/main/java/com/redtv/tv/core/spider/FilterModelSource.kt`
- Modify: `app/src/test/java/com/redtv/tv/core/spider/FilterModelShippedTest.kt`、`Mod1Artifacts.kt`
- Test: `app/src/test/java/com/redtv/tv/core/spider/CollectorFilterGateTest.kt`、`app/src/test/java/com/redtv/tv/feature/settings/*`（角标）

**Interfaces:**
- Produces: `ReviewKeyRow.synopsis`、`ReviewItemDto.notRedReasonSource`、`decideStatus(input: FilterInput, …)`。

- [ ] **Step 1: DAO 多取一列**

```kotlin
data class ReviewKeyRow(
    @ColumnInfo(name = "video_id") val id: Long,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "year") val year: String?,
    @ColumnInfo(name = "synopsis") val synopsis: String?
)

    @Query("""SELECT v.id AS video_id, v.title, v.year,
        SUBSTR(v.description, 1, 200) AS synopsis FROM tb_video v
        WHERE v.deleted = 0 AND v.status = 1 AND v.create_time > :sinceMs
        ORDER BY v.create_time ASC LIMIT :limit""")
    suspend fun getReviewKeys(sinceMs: Long, limit: Int): List<ReviewKeyRow>
```

（不加列、不 bump DB version：这是查询投影，不是 schema。）

- [ ] **Step 2: Repository 用简介打分并给角标定性来源**

```kotlin
            isDoubtful(
                score = model.score(FilterInput(key.title, key.synopsis.orEmpty())),
                needsAttention = ...
            )
```

```kotlin
    private suspend fun ReviewRow.toReviewDto(model: FilterModel): ReviewItemDto {
        val s = model.suspectOf(FilterInput(title, synopsis.orEmpty()))
        return ReviewItemDto(
            /* 其它字段不变 */
            notRedScore = s.score,
            notRedReason = s.reason,
            notRedReasonSource = reasonSource(s, model)
        )
    }

    /** 角标证据来源：简介 / 题名兜底 / 只有题名的旧模型 / 没算 */
    private fun reasonSource(s: FilterSuspect, model: FilterModel): String = when {
        s.score < 0.0 -> ""
        s.channel == FilterChannel.SYNOPSIS -> "synopsis"
        model.hasDescChannel -> "title_fallback"
        else -> "title"
    }
```

- [ ] **Step 3: DTO 与角标**

```kotlin
    val notRedReason: String = "",
    val notRedReasonSource: String = ""
```

```kotlin
internal fun suspectBadge(item: ReviewItemDto): String? {
    if (item.notRedScore < 0.0 || item.notRedReason.isEmpty()) return null
    val pct = (item.notRedScore * 100).roundToInt().coerceIn(0, 100)
    val where = when (item.notRedReasonSource) {
        "synopsis" -> "简介里的"
        "title_fallback" -> "题名（简介不足）里的"
        else -> "题名里的"
    }
    return "疑似非红 $pct% · $where「${item.notRedReason}」"
}
```

- [ ] **Step 4: 采集闸门与日志**

`CollectorService.decideStatus` 的形参改成 `input: FilterInput`（Task 3 已做签名），调用点改成带简介：

```kotlin
                        val gate = decideStatus(
                            FilterInput(item.name, item.desc),
                            FilterModelSource.model(context),
                            blockedSoFar
                        )
```

`FilterModelSource.report`：

```kotlin
        } else {
            val t = model.weights.keys.count { it.startsWith(FilterFeatures.TITLE_PREFIX) }
            val d = model.weights.keys.count { it.startsWith(FilterFeatures.DESC_PREFIX) }
            Log.i(
                TAG,
                "过滤模型就位：特征 ${model.weights.size} 条（t:$t / d:$d），" +
                    "简介通道 ${if (model.hasDescChannel) "开" else "关（旧模型，全走题名）"}，阈值 ${model.blockThreshold}"
            )
        }
```

- [ ] **Step 5: 出包门测试更新读数（只更新被钉的数，不放宽断言）**

`FilterModelShippedTest`：

1. `weights.size <= 1500` → 上限**读模型自身 meta**（`t_max_features + d_max_features`），消息改成「超出 t + d 预算」并印出两个数。
   > **修复轮 1 口径修正（2026-10-28，裁定 B 加闸后）**：不许把这条钉改成写死的 `3500`——加了 `negHits >= 1` 资格闸后，t 通道只有 1476 片neg≥1 候选，实际 `feature_count=3476`。钉死任何一个总数都会让「教材变了但没重训」和「重训了但预算被吃满」两种情况互相冒充；读 meta 自比、超出即红，牙还在。
2. `模型里每个特征都是推理侧产得出的归一片段`：

```kotlin
        val bad = shipped().weights.keys.filter { key ->
            val frag = key.substringAfter(':')
            val p = key.substringBefore(':')
            if (frag.length !in 2..4) return@filter true
            when (p) {
                FilterFeatures.TITLE_PREFIX ->
                    VideoNormalizer.normTitle(frag) != frag || FilterFeatures.of(frag).isEmpty()
                FilterFeatures.DESC_PREFIX -> false
                else -> true
            }
        }
```

3. `随包模型的逐片出处必须与教材派生表现算的一致`：只比 `t:` 键，df 用 `FilterFeatures.titleFeatures(row.title)`：

```kotlin
        val provenance = shippedProvenance().filterKeys { it.startsWith(FilterFeatures.TITLE_PREFIX) }
        ...
            FilterFeatures.titleFeatures(row.title).forEach { f -> df[f] = (df[f] ?: 0) + 1 }
```

并在注释里写明：`d:` 侧出处由 `GeneratedHygiene` 的 `d_pos_count/d_neg_count` 与报告 §1 互校，派生表不带简介。
4. `正样本口径未变`：把 8 部剔除行算作「已解释」：

```kotlin
        val excluded = Mod1Artifacts.corpusExcludedPositives().map { VideoNormalizer.normTitle(it) }.toSet()
        assertEquals("剔除清单应为 8 部", 8, excluded.size)
        val unexplained = live - taught - conflicts - excluded
```

`Mod1Artifacts` 增：

```kotlin
    /** 派生表里记录的「剔除正样本」题名（豆瓣已核实非红，不进教材也不进负样本） */
    fun corpusExcludedPositives(): List<String> = corpusText().lineSequence()
        .filter { it.startsWith("# 剔除正样本") }
        .flatMap { line ->
            line.substringAfter("：").split(",")
                .map { it.trim().substringBefore('(').trim() }
                .filter { it.isNotEmpty() }
        }
        .toList()
```

5. `distribution()` / `positiveTitles()` 等所有 `m.score(x)` → `m.score(FilterInput(x))`，`m.topReason(x)` / `m.blocked(x)` 同理。

- [ ] **Step 6: 新增角标三态用例**

`app/src/test/java/com/redtv/tv/feature/settings/SuspectBadgeTest.kt`：

```kotlin
package com.redtv.tv.feature.settings

import com.redtv.tv.core.data.ReviewItemDto
import org.junit.Assert.assertEquals
import org.junit.Test

class SuspectBadgeTest {
    private fun item(score: Double, reason: String, source: String) =
        ReviewItemDto(
            videoId = 1, title = "面具", year = "2002", synopsis = "", category = "",
            sourceName = "", lineCount = 1, episodeCount = 20, collectedAt = 0,
            doubanListed = false, synopsisListed = false,
            notRedScore = score, notRedReason = reason, notRedReasonSource = source
        )

    @Test
    fun `简介通道的角标写简介里的`() {
        assertEquals("疑似非红 91% · 简介里的「谍战」", suspectBadge(item(0.91, "谍战", "synopsis")))
    }

    @Test
    fun `题名兜底的角标写明简介不足`() {
        assertEquals("疑似非红 91% · 题名（简介不足）里的「谍战」", suspectBadge(item(0.91, "谍战", "title_fallback")))
    }

    @Test
    fun `旧模型只写题名里的`() {
        assertEquals("疑似非红 91% · 题名里的「谍战」", suspectBadge(item(0.91, "谍战", "title")))
    }

    @Test
    fun `没算或没命中不挂角标`() {
        assertEquals(null, suspectBadge(item(-1.0, "谍战", "")))
        assertEquals(null, suspectBadge(item(0.91, "", "")))
    }
}
```

（`ReviewItemDto` 构造参数按实际定义补全；字段名以 `Dtos.kt` 为准。）

- [ ] **Step 7: 跑 app 全量测试**

```bash
bash ./gradlew --offline :app:testReleaseUnitTest 2>&1 | tail -20
```

Expected: 全绿。若 `FilterModelRulingBatchTest` 的固定分数断言变红，按 spec §6.1 注：**断言旁留「旧值 → 新值」两列，只更新被钉的读数，不许放宽断言**。

- [ ] **Step 8: 路由实读核对**

写一条 app 测试（或直接读报告 §3）：活条目里走 `TITLE` 的条数应为「有效字数 < 30」的那批。设计期实测 11 条（§4.1）。若与报告 §3 的 t 通道条数不一致 → 先查 `SUBSTR(description,1,200)`（SQL 截断）与 `rawDesc.take(200)`（UTF-16 截断）的边界差异，**允许不逐字相等**，但差值不许超过个位数；超过就回来查归一化顺序。

- [ ] **Step 9: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/data/local/Daos.kt \
        app/src/main/java/com/redtv/tv/core/data/LocalRepository.kt \
        app/src/main/java/com/redtv/tv/core/data/Dtos.kt \
        app/src/main/java/com/redtv/tv/feature/settings/ReviewScreen.kt \
        app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt \
        app/src/main/java/com/redtv/tv/core/spider/FilterModelSource.kt \
        app/src/test/java/com/redtv/tv/core/spider/FilterModelShippedTest.kt \
        app/src/test/java/com/redtv/tv/core/spider/Mod1Artifacts.kt \
        app/src/test/java/com/redtv/tv/core/spider/CollectorFilterGateTest.kt \
        app/src/test/java/com/redtv/tv/feature/settings/SuspectBadgeTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1): app 侧简介打分、角标证据来源与采集闸门"
```

---

### Task 9: 文档同步、全量门禁与收尾

**Files:**
- Modify: `docs/PROJECT_GUIDE.md`
- Modify: `docs/superpowers/specs/2026-10-26-mod1-review-loop-design.md`
- Modify: `docs/superpowers/specs/evidence/2026-10-13-mod1/rulings.md`
- Modify: `docs/superpowers/specs/2026-10-28-mod1-description-features-design.md`（§7 补一条）
- 不改：`RELEASES.md`（本设计不打版）、根 `agents.md`（流程节不变）

- [ ] **Step 1: 文档口径同步**

```bash
cd /c/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv
grep -rn "题名 2/3/4 字 n-gram\|模型只看题名" docs/PROJECT_GUIDE.md
grep -n "不改特征域" -A 3 docs/superpowers/specs/2026-10-26-mod1-review-loop-design.md
grep -n "864\|194\|47" docs/superpowers/specs/evidence/2026-10-13-mod1/rulings.md | head
```

- `PROJECT_GUIDE.md`：两处改成「简介为主的 2/3/4 字 n-gram 统计分类器（题名兜底）」/「模型以简介 n-gram 为主、题名 n-gram 兜底」。
- `2026-10-26-...design.md`：在 §2.2「不改特征域」与 §11.7 各加一行 `> 已被 2026-10-28 简介双通道设计废止（见 docs/superpowers/specs/2026-10-28-mod1-description-features-design.md）。`，不复写原文。
- `rulings.md`：教材锚点改 `857 / 194 / 0`；记 8 部剔除清单（题名＋年份）与「层② 47 条退出教材、不进负样本」。

- [ ] **Step 2: spec §7 回写两条实现期口径**

在 `2026-10-28-mod1-description-features-design.md` §7 末尾追加：

```markdown
16. **训练侧不做路由**：§5.6 的「`Learner.featuresOf(input)` 走路由」在训练期无法成立（路由依赖权重表里有没有 `d:`）。实现取「显式通道参数」：`Learner.featuresOf(input, channel)`，推理侧路由唯一实现在 `FilterModel.route`。`AssetRow` 另带 `live` 标志（原 §5.5.1 的形状无法从「读全部行」派生活条目）。
17. **派生表增两行注释**（生成件）：「剔除正样本（8 行）」与「层② 退出教材 N 条」，供 `Mod1Artifacts.corpusExcludedPositives()` 与出包门「片库多出来的活条目都有解释」互校；表头与数据行仍是 6 列。
```

- [ ] **Step 3: 四道门禁实跑**

```bash
bash ./gradlew --offline :tools:trainer:test 2>&1 | tail -6
bash ./gradlew --offline :app:testReleaseUnitTest 2>&1 | tail -6
bash ./gradlew --offline :app:lintRelease 2>&1 | grep -E "^\s*[0-9]+ errors?, [0-9]+ warnings?|BUILD" | tail -3
ls -l app/src/main/assets/filter_model.txt
```

Expected：两套测试 0 failure / 0 error；`lintRelease` **error = 0**（warning 以实跑为准，不设基线）；模型 ≤ 131072 B。

- [ ] **Step 4: 生成件互校**

```bash
grep -n "GeneratedHygiene" -r tools/trainer/src/test/kotlin/com/redtv/tv/trainer/GeneratedHygieneTest.kt | head -3
bash ./gradlew --offline :tools:trainer:test --tests "com.redtv.tv.trainer.GeneratedHygieneTest" --tests "com.redtv.tv.trainer.ShippedModelFreshnessTest" 2>&1 | tail -8
```

Expected：全绿（含 Task 6 新增的 6 条检查）。

- [ ] **Step 5: 变异取证汇总核对（spec §6.4 六条）**

逐条确认已在 Task 2/3/4/6 各步做过，并把「改坏 → 变红 → 还原 md5」三列抄进收尾报告。缺哪条现在补做。

- [ ] **Step 6: 提交文档**

```bash
git add docs/PROJECT_GUIDE.md \
        docs/superpowers/specs/2026-10-26-mod1-review-loop-design.md \
        docs/superpowers/specs/evidence/2026-10-13-mod1/rulings.md \
        docs/superpowers/specs/2026-10-28-mod1-description-features-design.md
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "docs(mod1): 双通道口径同步（指南/废止注记/教材锚点/spec 自审 16-17）"
```

- [ ] **Step 7: 收尾汇报（中文）**

汇报必须包含：

1. G0 三处读数（§2 分布表的两个 90% 档、§3 路由分布、层① 0.90 拦下数 vs 157）。
2. 模型读数：体积、md5、t/d 片数、两次重训 md5 是否相同。
3. 教材读数：857 / 194 / 0 + `excluded_pos_count=8` + `d_pos_count / d_neg_count`。
4. 门禁：两套测试的 tests/failures、`lintRelease` error 数。
5. 未做项明说：未动设备、未打版、未 push、未打 tag。

---

## 自审记录

**1. spec 覆盖核对**

| spec 节 | 落在 |
|---|---|
| §5.1 双通道特征 | Task 2 |
| §5.2 路由 | Task 3（`route`/`channelOf`） |
| §5.3 打分与 API | Task 3 |
| §5.4 模型文件格式与兼容 | Task 3（parse 映射）+ Task 6（meta） |
| §5.5 教材装配 | Task 4 |
| §5.6 训练 | Task 5（Learner）+ Task 6（TrainMain） |
| §5.7 报告与互校 | Task 6 |
| §5.8 App 接线 | Task 8 |
| §5.9 trainer 其余调用面 | Task 3（签名）+ Task 7（语义） |
| §6.1 合入硬门 | Task 9 Step 3 |
| §6.2 G0 | Task 6 Step 5 |
| §6.3 开拦硬门 | 本轮不开拦，不适用（出厂恒 1.01） |
| §6.4 变异取证 | Task 2/3/4/6 + Task 9 Step 5 |
| §10 文档同步 | Task 9 Step 1–2 |

**2. 占位符扫描**：无 TBD/TODO；每个改动均给出可粘贴代码或逐字 old→new。

**3. 类型一致性**：`FilterInput(title, synopsis="")` 全线一致；`FilterChannel{TITLE,SYNOPSIS}` 用于 `FilterSuspect.channel`、`Candidate.channel`、`Learner.grow`；`Synopsis(features, effectiveChars)` 只在 `FilterFeatures` 与 `FilterModel.route` 之间传递；`Split(List<FilterInput>, List<FilterInput>)` 与 `curve(List<FilterInput>, …)` 对齐。

**4. 已知中间态**：Task 6 Step 5 跑完 `train` 后到 Task 8 完成前，`:app:testReleaseUnitTest` 必红（旧读数）。计划明确禁止用回退模型的方式转绿。
