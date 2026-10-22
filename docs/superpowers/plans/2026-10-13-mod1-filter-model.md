# MOD-1 本地小模型过滤 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把「这条片子不像红色主题」的判断从手写词表升级为**由人工裁决训练出来的本地加权 n-gram 分类器**：先在采后复查页按「疑似非红」排序（阶段一，本版开启），代码同时把采集入库口的拦停能力就位但默认关闭（阶段二，开关在模型文件的 `block_threshold` 里）。

**Architecture:** 电脑侧 `:tools:trainer`（JVM）编译 **app 里同一份** `VideoNormalizer.kt / FilterFeatures.kt / FilterModel.kt` 训练并回测，产出明文 `filter_model.txt` 随 APK assets 走；盒子只做本地推理（毫秒级、无网络）。负样本只从既有两份人工裁决数据派生（`ruling_fixture.tsv` 的 111 条清退 + `labels.tsv` 的 95 条逐条裁决），正样本 = 预置库 879 条活条目。拦停形态 = `status=0 AND deleted=0`（实测今天 0 行，语义空闲，不动 schema）。

**Tech Stack:** Kotlin 1.9.22（app 为 android，训练器为 JVM，均钉 JDK17 + Gradle 8.7）、Room 2.6.1、Compose、JUnit4 + mockk + sqlite-jdbc（均已在 app 的 test classpath 里）、opencc4j 1.8.0。

**Spec:** `docs/superpowers/specs/2026-10-12-mod1-filter-model-design.md`（commit `2df95b1`，三节设计已逐节获批；2026-10-13 已就地补上「两套墓碑口径」与 `labels.tsv` 进教材的说明）。教材原始数据：`app/src/test/resources/ruling_fixture.tsv`（`#purges` 111 行）、`docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv`（187 行：92 notred / 3 red-reject → 进负样本；55 form-reject / 11 wrong-work / 26 keep → 不进）。

---

## Global Constraints

逐条来自 spec 的四项裁定、AGENTS.md 与既定纪律，每个 Task 都隐含包含：

1. **红线**：非红色主题一律不收；「在片单」≠保留理由；内容裁决权在用户。模型只能**加强**判断，不能替用户放行任何一部。
2. **裁定 1（两阶段）**：本版只开阶段一（复查页排序 + 角标，**只标不拒**）；阶段二代码就位但出厂 `block_threshold=1.01` 不可达＝关闭。
3. **裁定 2（电脑训、随包走）**：不联网、不做 app 内训练、不下载模型。
4. **裁定 3（零误杀）**：随包模型必须过零误杀 JVM 测试（三份正语料误杀数 `== 0`）＋ 负向对照（阈值压到 0.0 必须变红）；被拦条目留痕可查、一键复活。
5. **裁定 4（方案 A）**：纯 Kotlin 加权词表，**APK 零新依赖**、模型 ≤128 KB、可解释（给出「因为题名里有『××』」）。`:tools:trainer` 的 `sqlite-jdbc` 只进工具模块 classpath，不进包。
6. **不动**：`CATEGORY_PATTERNS` / `TITLE_BLACKLIST` / `NEGATIVE_TITLE`（那 23 条词表冲突另案）；片库 schema 与 Room 迁移版本；首页 / 详情 / 播放器 / 设置页的任何可见元素；`TargetBackfillService` 不挂拦停闸门。
7. **护片库**：禁跑 `connectedAndroidTest`；SQL 口径改动一律用「预置库副本 + node:sqlite 离线验真」。
8. **唯一写闸**：采集与回填仍只经 `SpiderWriteGate`，拦停判定不得绕开它。
9. **体积 / UI 增量豁免（用户 2026-10-12 已给）**：APK 相对 v0.4.69 的 8,114,535 B 会涨，打版时在 `RELEASES.md` 报增量；UI 只动复查页。
10. **git**：不 `push`、不打 tag、不 bump 版本号，除非用户明确放行；提交一律 `git -c user.name=redtv-dev -c user.email=dev@redtv.local`；在 `redtv-tv/` 内执行（本目录不是仓库）。
11. **门禁**：构建 `bash ./gradlew --offline <task>`（JDK17 在 PATH）；`lintRelease` 只看 error，22 warning 是基线不清。
12. **汇报一律中文**；重训是显式动作，绝不静默更新模型。
13. **反引号测试名不许含 ASCII 句点**（JVM 方法名非法字符，照抄必编不过）：小数一律写中文数词（`零点五`），计划里两处原本写成 `0.5` 的名字已在 T2/T7 改正。
14. **asset 库只读也会长边车**：`redtv.db` 是 WAL 模式，`readOnly` 打开照样生成 `redtv.db-wal/-shm`（AGP 会把它们打进包）。任何查库取证必须先复制副本再查副本；副本用完即删。

---

## 文件结构（先定边界，再拆任务）

**新建**

| 文件 | 职责 | 归属 Task |
|---|---|---|
| `app/src/main/java/com/redtv/tv/core/spider/FilterFeatures.kt` | 归一标题 → 字符 n-gram 特征集。**纯 Kotlin，不 import Android**（训练器编这同一份） | T1 |
| `app/src/main/java/com/redtv/tv/core/spider/FilterModel.kt` | 模型文件的解析、打分、理由、拦停判定、空模型兜底。同样纯 Kotlin | T2 |
| `tools/trainer/build.gradle.kts` | JVM 模块；把 app 的三个纯 Kotlin 源编进来（防特征漂移） | T3 |
| `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainMain.kt` | 训练 → 写 `filter_model.txt` + `backtest.md` | T5 |
| `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainingCorpus.kt` | 教材装配：两份裁决源、分层、折叠、冲突剔除 | T4 |
| `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Learner.kt` | 权重生长 + 阈值曲线 + 留出集 | T5 |
| `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/*` | 教材规模 / 分层 / 折叠 / 剔除 / 学习器 / 模型写出 | T4 T5 |
| `app/src/main/assets/filter_model.txt` | 模型（出厂 `block_threshold=1.01`＝阶段二关闭） | T5 |
| `app/src/test/resources/mod1_corpus.tsv` | 教材派生表（明文可 diff，训练器产出） | T4 |
| `docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md` | 回测报告（用户在其上画放行线） | T5 |
| `app/src/main/java/com/redtv/tv/core/spider/FilterModelSource.kt` | 随包模型的唯一读取口（读一次常驻，读坏＝空模型）。**只有它 import Android**，训练器不编它 | T7 |
| `app/src/test/java/com/redtv/tv/core/spider/FilterFeaturesTest.kt` | T1 | |
| `app/src/test/java/com/redtv/tv/core/spider/FilterModelTest.kt` | T2 | |
| `app/src/test/java/com/redtv/tv/core/spider/FilterModelShippedTest.kt` | T6 出包三闸：出厂关闭 / 零误杀 / 负向对照 + assets 卫生 | |
| `app/src/test/java/com/redtv/tv/core/spider/FilterSuspectTest.kt` | T7 `suspectOf`（"算过" 与 "没算" 的分别） | |
| `app/src/test/java/com/redtv/tv/feature/settings/ReviewSuspectBadgeTest.kt` | T7 角标纯函数 | |
| `app/src/test/java/com/redtv/tv/core/data/local/BlockedRowsSqlTest.kt` | T8 拦停分区 / 放行 / 护栏三句 SQL 原样跑在预置库**副本**上 | T8 |

**修改**

| 文件 | 改动 |
|---|---|
| `settings.gradle.kts` | `include(":tools:trainer")` |
| `build.gradle.kts`（根） | 加 `id("org.jetbrains.kotlin.jvm") version "1.9.22" apply false` |
| `core/data/Dtos.kt:96` | `ReviewItemDto` 加 `notRedScore`（-1＝没算）与 `notRedReason`；新增 `BlockedItemDto` / `BlockedPageDto` |
| `core/data/LocalRepository.kt` | 懒加载模型 + 逐条算分（`:288`）；拦停分区查询与放行 |
| `core/data/local/Daos.kt` | 队列 `:235`、计数 `:244`、游标 `:240` 加 `status = 1`；新增拦停分区查询、放行 UPDATE；`getActiveForDedup`（`:166`）加 `status = 1` |
| `core/spider/CollectorService.kt:337` | 入库 `status` 由 `FilterModel.decide` 决定 + 单轮配额 + `blocked` 计数 |
| `core/spider/CollectorService.kt:590` / `CollectWorker.kt:138` | `CollectResult` 加 `blocked: Int = 0`，`outputData()` 跟着带上 |
| `feature/settings/ReviewViewModel.kt:47` | 双键排序 + 拦停分区状态 + 放行动作 |
| `feature/settings/ReviewScreen.kt` | 角标 + 「模型拦截」分区 + 放行按钮 |

---

## Task 0（不属于交付，开工前读一遍）

- 阶段二的**全部代码在本计划里就位**，但出厂阈值不可达 ⇒ 线上行为与今天逐条一致；设备取证有一条硬断言：采集入库的 `status` 必须全为 1。
- 「放行即能播」的前提是拦停行保留线路（线路统计只看 `l.deleted = 0`）——T8 的离线验真必须证明这一点，不要靠推理。
- 模型文件、教材表、回测报告三件都进仓库，明文可 diff；任何重训都要重新跑 T6 的三件验收。

### Task 1: FilterFeatures —— 归一标题到 n-gram 特征集

**Files:**
- Create: `app/src/main/java/com/redtv/tv/core/spider/FilterFeatures.kt`
- Test: `app/src/test/java/com/redtv/tv/core/spider/FilterFeaturesTest.kt`

**Interfaces:**
- Consumes: `VideoNormalizer.normTitle(title: String): String`（已存在）
- Produces: `FilterFeatures.of(normTitle: String): Set<String>`（T2、T4、T5 都靠它，训练侧与推理侧共用这同一份文件）

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 特征域：模型唯一能看的只有**归一化后的标题**，切成 2~4 字的连续片段。
 * 简介一律不进（spec 约束①：正负两侧简介可得率 99% vs 0%，任何简介特征学到的第一条
 * 权重都是"有简介=红、没简介=非红"这个数据结构假象）。
 */
class FilterFeaturesTest {

    @Test
    fun `二字标题只出得到一个特征`() {
        assertEquals(setOf("长征"), FilterFeatures.of("长征"))
    }

    @Test
    fun `三字标题出两个二字片段加一个三字片段`() {
        assertEquals(setOf("长征", "征集", "长征集"), FilterFeatures.of("长征集"))
    }

    @Test
    fun `重复片段只计一次`() {
        assertEquals(setOf("血战", "战血", "血战血", "战血战", "血战血战"), FilterFeatures.of("血战血战"))
    }

    @Test
    fun `不足二字与空串都不出特征`() {
        assertTrue(FilterFeatures.of("").isEmpty())
        assertTrue(FilterFeatures.of("红").isEmpty())
    }

    @Test
    fun `最长片段封顶四字`() {
        val f = FilterFeatures.of("一二三四五")
        assertTrue(f.contains("一二三四"))
        assertTrue(f.none { it.length > 4 })
    }

    /** 与推理侧同一把尺：特征落在 normTitle 之后，标点与书名号不该出现在任何片段里 */
    @Test
    fun `接在归一化后面时不含标点`() {
        val f = FilterFeatures.of(VideoNormalizer.normTitle("《长津湖之水门桥 2022》"))
        assertTrue(f.isNotEmpty())
        assertTrue(f.none { seg -> seg.any { c -> "《》 ()、，。!！?？-".contains(c) } })
    }
}
```

- [ ] **Step 2: 跑到失败**

Run: `bash ./gradlew --offline :app:testDebugUnitTest --tests "*FilterFeaturesTest*"`
Expected: 编译失败，`Unresolved reference: FilterFeatures`。

- [ ] **Step 3: 写最小实现**

```kotlin
package com.redtv.tv.core.spider

/**
 * 模型特征域：**归一化标题**的 2/3/4 字连续片段，同一片段重复出现只计一次。
 *
 * 这份文件必须保持纯 Kotlin（一个 Android import 都不许有）：`:tools:trainer` 直接编这同一份，
 * 否则就会出现"电脑按一种特征训练、盒子按另一种特征打分"的静默漂移。
 */
object FilterFeatures {

    private val SIZES = intArrayOf(2, 3, 4)

    fun of(normTitle: String): Set<String> {
        val out = LinkedHashSet<String>()
        for (n in SIZES) {
            if (normTitle.length < n) continue
            for (i in 0..normTitle.length - n) out.add(normTitle.substring(i, i + n))
        }
        return out
    }
}
```

- [ ] **Step 4: 跑到通过**

Run: `bash ./gradlew --offline :app:testDebugUnitTest --tests "*FilterFeaturesTest*"`
Expected: PASS（6 个用例全绿）。

- [ ] **Step 5: 提交**

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local add \
  app/src/main/java/com/redtv/tv/core/spider/FilterFeatures.kt \
  app/src/test/java/com/redtv/tv/core/spider/FilterFeaturesTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1): 标题 n-gram 特征域（训练与推理共用同一份纯 Kotlin 实现）"
```

---

### Task 2: FilterModel —— 解析、打分、理由、拦停判定

**Files:**
- Create: `app/src/main/java/com/redtv/tv/core/spider/FilterModel.kt`
- Test: `app/src/test/java/com/redtv/tv/core/spider/FilterModelTest.kt`

**Interfaces:**
- Consumes: `FilterFeatures.of(normTitle): Set<String>`（T1）、`VideoNormalizer.normTitle(title: String): String`
- Produces:
  - `data class FilterModel(weights: Map<String, Double>, blockThreshold: Double, meta: Map<String, String> = emptyMap())`
  - `FilterModel.blockingEnabled: Boolean`、`z(title): Double`、`score(title): Double`、`topReason(title): String?`、`blocked(title): Boolean`
  - `FilterModel.decide(title: String, blockedSoFar: Int, quotaPerRound: Int): FilterDecision`
  - `enum class FilterDecision { COLLECT, BLOCK, OVER_QUOTA_COLLECT }`
  - `FilterModel.Companion.parse(text: String): FilterModel`、`FilterModel.Companion.EMPTY`、`ASSET = "filter_model.txt"`、`DISABLED_THRESHOLD = 1.01`、`WEIGHTS_MARKER = "--- weights ---"`（T5 的训练器写文件时复用这两个常量，读写口径同源）

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 模型的对外承诺：能读文件、能打分、能说清"因为哪个词"，并且**出厂状态一定是"不拦"**。
 * 阈值语义只有一条：`block_threshold > 1.0` 是不可达＝关闭（score 永远 ≤1），
 * 阶段二的开关在数据里不在代码里。
 */
class FilterModelTest {

    private val model = FilterModel(
        weights = mapOf("总裁" to 1.8342, "和离" to 1.7011, "特战" to 0.9),
        blockThreshold = FilterModel.DISABLED_THRESHOLD
    )

    @Test
    fun `没有命中特征时 z 为零、分数是中性的零点五`() {
        assertEquals(0.0, model.z("亮剑"), 1e-9)
        assertEquals(0.5, model.score("亮剑"), 1e-9)
        assertFalse(model.blockingEnabled)
    }

    @Test
    fun `命中多个特征时权重求和，分数随之抬高`() {
        assertTrue(model.score("总裁与公主的和离大戏") > model.score("总裁"))
        assertTrue(model.z("总裁与公主的和离大戏") > model.z("总裁"))
    }

    @Test
    fun `topReason 给命中特征里权重最高的那一片`() {
        assertEquals("总裁", model.topReason("总裁与和离"))
        assertEquals("特战", model.topReason("特战行动"))
        assertNull(model.topReason("亮剑"))
    }

    @Test
    fun `出厂阈值不可达，谁都拦不住`() {
        assertFalse(model.blocked("总裁与和离"))
        assertEquals(FilterDecision.COLLECT, model.decide("总裁与和离", blockedSoFar = 0, quotaPerRound = 200))
    }

    @Test
    fun `开了线以后按分数拦，配额用满则照收`() {
        val on = model.copy(blockThreshold = 0.8)
        assertTrue(on.blockingEnabled)
        assertEquals(FilterDecision.BLOCK, on.decide("总裁与和离", 0, 200))
        assertEquals(FilterDecision.COLLECT, on.decide("亮剑", 0, 200))
        assertEquals(FilterDecision.OVER_QUOTA_COLLECT, on.decide("总裁与和离", 200, 200))
    }

    @Test
    fun `空模型等于没装模型：分数中性、永不拦停`() {
        assertEquals(0.5, FilterModel.EMPTY.score("总裁与和离"), 1e-9)
        assertNull(FilterModel.EMPTY.topReason("总裁与和离"))
        assertEquals(FilterDecision.COLLECT, FilterModel.EMPTY.decide("总裁与和离", 0, 200))
    }

    @Test
    fun `parse 读回头部配置与权重表，容忍行内注释`() {
        val text = buildString {
            append("# redtv filter model\n")
            append("model_version=1\n")
            append("feature_domain=title_ngram\n")
            append("block_threshold=1.01        # 出厂不可达\n")
            append(FilterModel.WEIGHTS_MARKER).append("\n")
            append("总裁\t1.8342\n")
            append("和离\t1.7011\n")
        }
        val m = FilterModel.parse(text)
        assertEquals(1.01, m.blockThreshold, 1e-9)
        assertEquals("title_ngram", m.meta["feature_domain"])
        assertEquals(setOf("总裁", "和离"), m.weights.keys)
        assertEquals(1.8342, m.weights["总裁"]!!, 1e-9)
    }

    @Test
    fun `parse 丢掉非正权重与残缺行，不把坏行变成坏模型`() {
        val text = buildString {
            append("block_threshold=1.01\n")
            append(FilterModel.WEIGHTS_MARKER).append("\n")
            append("抗战\t-0.5\n")
            append("孤行\n")
            append("游击\t2.0\n")
        }
        val m = FilterModel.parse(text)
        assertEquals(setOf("游击"), m.weights.keys)
    }

    @Test
    fun `缺权重段的文件直接报错，不静默当成空模型`() {
        try {
            FilterModel.parse("model_version=1\n")
            fail("应当抛 IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("权重段"))
        }
    }
}
```

- [ ] **Step 2: 跑到失败**

Run: `bash ./gradlew --offline :app:testDebugUnitTest --tests "*FilterModelTest*"`
Expected: 编译失败，`Unresolved reference: FilterModel`。

- [ ] **Step 3: 写最小实现**

```kotlin
package com.redtv.tv.core.spider

import kotlin.math.exp

/**
 * 本地过滤模型：一张自动长出来的加权 n-gram 词表。
 *
 * 它是**统计分类器**，不是会读剧情的模型——判断依据只有"题名里出现了哪些在历史裁决里
 * 更常跟着非红片的字"。所以每一分都能追溯到具体片段（[topReason]），这也正是零误杀
 * 承诺敢写的原因：杀错了能一眼看出被哪个词杀的。
 *
 * 纯 Kotlin（不 import Android）：`:tools:trainer` 编这同一份，训练与推理共用口径。
 */
data class FilterModel(
    val weights: Map<String, Double>,
    val blockThreshold: Double,
    val meta: Map<String, String> = emptyMap()
) {

    /** `>1.0` 就是关闭：score 是 sigmoid，永远超不过 1 */
    val blockingEnabled: Boolean get() = blockThreshold <= MAX_SCORE

    fun z(title: String): Double {
        var sum = 0.0
        for (f in FilterFeatures.of(VideoNormalizer.normTitle(title))) sum += weights[f] ?: 0.0
        return sum
    }

    /** 0~1 的「非红置信度」，越大越不像红色主题 */
    fun score(title: String): Double = 1.0 / (1.0 + exp(-z(title)))

    /** 命中特征里权重最高的一片，页面直接写"因为题名里有『总裁』" */
    fun topReason(title: String): String? {
        var best: String? = null
        var bestW = 0.0
        for (f in FilterFeatures.of(VideoNormalizer.normTitle(title))) {
            val w = weights[f] ?: continue
            if (w > bestW) { bestW = w; best = f }
        }
        return best
    }

    fun blocked(title: String): Boolean = blockingEnabled && score(title) >= blockThreshold

    /**
     * 入库口的唯一决策点：模型说非红 **且** 本轮配额没用满才拦；
     * 配额用满时照收（[FilterDecision.OVER_QUOTA_COLLECT]），防的是"模型文件坏了 → 几天内静默把片库长片能力清零"。
     */
    fun decide(title: String, blockedSoFar: Int, quotaPerRound: Int): FilterDecision = when {
        !blocked(title) -> FilterDecision.COLLECT
        blockedSoFar >= quotaPerRound -> FilterDecision.OVER_QUOTA_COLLECT
        else -> FilterDecision.BLOCK
    }

    companion object {

        const val ASSET = "filter_model.txt"

        /** 出厂值：不可达＝阶段二关闭 */
        const val DISABLED_THRESHOLD = 1.01

        const val WEIGHTS_MARKER = "--- weights ---"

        private const val MAX_SCORE = 1.0

        /** 模型文件缺失/损坏时的兜底：分数恒中性、永不拦停，行为等于今天 */
        val EMPTY = FilterModel(emptyMap(), DISABLED_THRESHOLD)

        fun parse(text: String): FilterModel {
            val cut = text.indexOf(WEIGHTS_MARKER)
            require(cut >= 0) { "模型文件缺少权重段（$WEIGHTS_MARKER）" }
            val meta = LinkedHashMap<String, String>()
            text.substring(0, cut).lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .forEach { line ->
                    val eq = line.indexOf('=')
                    if (eq > 0) meta[line.substring(0, eq).trim()] = line.substring(eq + 1).substringBefore('#').trim()
                }
            val weights = LinkedHashMap<String, Double>()
            text.substring(cut + WEIGHTS_MARKER.length).lineSequence().forEach { line ->
                val t = line.trim()
                if (t.isEmpty() || t.startsWith("#")) return@forEach
                val tab = t.indexOf('\t')
                if (tab <= 0) return@forEach
                val w = t.substring(tab + 1).substringBefore('#').trim().toDoubleOrNull() ?: return@forEach
                if (w > 0.0) weights[t.substring(0, tab).trim()] = w
            }
            return FilterModel(
                weights = weights,
                blockThreshold = meta["block_threshold"]?.toDoubleOrNull() ?: DISABLED_THRESHOLD,
                meta = meta
            )
        }
    }
}

/** 入库决策的三种落点：正常收 / 拦停（status=0）/ 超配额照收 */
enum class FilterDecision { COLLECT, BLOCK, OVER_QUOTA_COLLECT }
```

- [ ] **Step 4: 跑到通过**

Run: `bash ./gradlew --offline :app:testDebugUnitTest --tests "*FilterModelTest*"`
Expected: PASS（9 个用例全绿）。

- [ ] **Step 5: 回归不伤既有测试**

Run: `bash ./gradlew --offline :app:testDebugUnitTest`
Expected: 全绿（新增两份测试挂进既有的 [40 个 JVM 测试] 里跑）。

- [ ] **Step 6: 提交**

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local add \
  app/src/main/java/com/redtv/tv/core/spider/FilterModel.kt \
  app/src/test/java/com/redtv/tv/core/spider/FilterModelTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1): 模型解析与打分（出厂阈值不可达，阶段二默认关闭）"
```

---

### Task 3: `:tools:trainer` 模块骨架，把 app 的纯 Kotlin 源编进来

**Files:**
- Modify: `settings.gradle.kts`（`include(":app")` 之后加一行）
- Modify: `build.gradle.kts`（根，plugins 块）
- Create: `tools/trainer/build.gradle.kts`
- Create: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainMain.kt`
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/SharedSourceTest.kt`

**Interfaces:**
- Consumes: `VideoNormalizer`、`FilterFeatures`、`FilterModel`（**app 的原文件**，不复制不改路径）
- Produces: Gradle 任务 `:tools:trainer:train`（JVM main class `com.redtv.tv.trainer.TrainMainKt`，工作目录 = 仓库根，T4/T5 往里长）；依赖清单 `opencc4j 1.8.0` + `sqlite-jdbc 3.41.2.2`（只进工具模块，**不进 APK**——spec 的"零新依赖"守的是包体，正样本要读预置库就得用仓库里已有的那份 sqlite-jdbc）

- [ ] **Step 1: 写失败的测试（证明共享源真的被编进来了）**

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterFeatures
import com.redtv.tv.core.spider.FilterModel
import com.redtv.tv.core.spider.VideoNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 训练器必须用**app 那一份**特征与归一化代码。这条测试的意义不在逻辑，在结构：
 * 它能编译并跑绿，就说明 `:tools:trainer` 的 sourceSet 真的把 app 的三个纯 Kotlin 文件编进来了，
 * 训练侧与推理侧不可能各算各的 n-gram。
 */
class SharedSourceTest {

    @Test
    fun `归一化与特征集来自 app 的同一份源`() {
        assertEquals(setOf("长征"), FilterFeatures.of(VideoNormalizer.normTitle("《长征》")))
        // 繁体也要归一：这是 VideoNormalizer 的既有口径，训练器不能只吃简体片单
        assertEquals(VideoNormalizer.normTitle("長征"), VideoNormalizer.normTitle("长征"))
    }

    @Test
    fun `模型文件读写口径也共用同一份`() {
        val text = "block_threshold=1.01\n" + FilterModel.WEIGHTS_MARKER + "\n总裁\t1.5\n"
        val m = FilterModel.parse(text)
        assertEquals(1.01, m.blockThreshold, 1e-9)
        assertFalse(m.blockingEnabled)
    }
}
```

- [ ] **Step 2: 跑到失败**

Run: `bash ./gradlew --offline :tools:trainer:test`
Expected: 配置期就失败 —— `Project directory ':tools:trainer' not found in root project 'redtv-tv'`（模块还不存在）。

- [ ] **Step 3: 接线**

`settings.gradle.kts` 末行 `include(":app")` 改为：

```kotlin
rootProject.name = "redtv-tv"
include(":app")
// 训练器只在电脑上跑，不参与打包
include(":tools:trainer")
```

根 `build.gradle.kts` 的 plugins 块加一行（版本与 app 的 kotlin 对齐，不引新版本）：

```kotlin
plugins {
    id("com.android.application") version "8.2.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.22" apply false
    id("org.jetbrains.kotlin.jvm") version "1.9.22" apply false
}
```

`tools/trainer/build.gradle.kts` 全文：

```kotlin
plugins {
    kotlin("jvm")
}

kotlin {
    sourceSets {
        named("main") {
            // 只编这三个纯 Kotlin 文件：其余 app 源文件带 Android 依赖，编进 JVM 必炸。
            // include 列表对 srcDir 全局生效，所以训练器自己的包也要列上。
            kotlin.srcDir("../../app/src/main/java")
            kotlin.include(
                "com/redtv/tv/core/spider/VideoNormalizer.kt",
                "com/redtv/tv/core/spider/FilterFeatures.kt",
                "com/redtv/tv/core/spider/FilterModel.kt",
                "com/redtv/tv/trainer/**"
            )
        }
    }
}

dependencies {
    implementation("com.github.houbb:opencc4j:1.8.0")
    implementation("org.xerial:sqlite-jdbc:3.41.2.2")
    testImplementation("junit:junit:4.13.2")
}

tasks.register<JavaExec>("train") {
    group = "redtv"
    description = "重训 MOD-1 本地过滤模型（显式动作，绝不静默跑）"
    mainClass.set("com.redtv.tv.trainer.TrainMainKt")
    classpath = sourceSets["main"].runtimeClasspath
    // 所有数据路径都按仓库根算：app/src/... 与 docs/...
    workingDir = rootDir
}
```

`tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainMain.kt`（本 Task 只要证明链路通，T5 再把主体换掉）：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterFeatures
import com.redtv.tv.core.spider.VideoNormalizer

/** 骨架版自检：共享的归一化与特征代码能不能在 JVM 侧跑起来 */
fun main() {
    val norm = VideoNormalizer.normTitle("《长津湖之水门桥 2022》")
    println("norm=$norm features=${FilterFeatures.of(norm).size}")
}
```

- [ ] **Step 4: 跑到通过**

Run: `bash ./gradlew --offline :tools:trainer:test :tools:trainer:train`
Expected: `SharedSourceTest` 两条 PASS；`train` 打印 `norm=长津湖之水门桥2022 features=…`（非 0）。

- [ ] **Step 5: 确认 app 侧没被带歪**

Run: `bash ./gradlew --offline :app:assembleDebug`
Expected: BUILD SUCCESSFUL，APK 里**没有** trainer 的痕迹（`tools/` 不在 `:app` 的 sourceSet 里）。

- [ ] **Step 6: 提交**

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local add settings.gradle.kts build.gradle.kts tools/trainer
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "build(mod1): 新增 :tools:trainer JVM 模块，直接编 app 的特征与模型源"
```

### Task 4: TrainingCorpus —— 教材装配（两份裁决源、分层、折叠、冲突剔除）

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/spider/VideoNormalizer.kt:19`（只改可见性：`private val CATEGORY_PATTERNS` → `internal val`）
- Modify: `tools/trainer/build.gradle.kts`（给 `test` 任务钉 `workingDir = rootDir`）
- Create: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainingCorpus.kt`
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/TrainingCorpusTest.kt`

**Interfaces:**
- Consumes: `VideoNormalizer.normTitle(String): String`、`VideoNormalizer.cleanYear(String): String?`、`VideoNormalizer.CATEGORY_PATTERNS`（`linkedMapOf<String, Regex>`，本 Task 起 `internal`）
- Produces:
  - `data class Ruling(val title: String, val year: String, val layer: String, val source: String)`
  - `data class CorpusRow(val normTitle: String, val title: String, val year: String, val layer: String, val rows: Int, val sources: String)`
  - `data class Corpus(val positives: List<CorpusRow>, val negatives: List<CorpusRow>, val conflicts: List<String>)`，含 `Corpus.withoutLayer2(): Corpus`
  - `TrainingCorpus.LAYER_POS / LAYER_1 / LAYER_2`（值 `"pos" / "neg1" / "neg2"`）
  - `TrainingCorpus.PATH_RULING / PATH_LABELS / PATH_DB / PATH_OUT`（全部按仓库根算的相对路径）
  - `TrainingCorpus.purgeRulings(text: String): List<Ruling>`、`labelRulings(text: String, sourcePath: String = PATH_LABELS): List<Ruling>`（缺列/空题名**当场 require 失败并报文件+行号**）、`layerOf(normTitle: String): String`、`fold(rulings: List<Ruling>): List<CorpusRow>`、`readLiveTitles(assetDbPath: String = PATH_DB): List<Pair<String, String>>`、`build(overridePositives: List<Pair<String, String>>? = null, overrideNegatives: List<Ruling>? = null): Corpus`、`toTsv(corpus: Corpus): String`
  - 冲突口径（T4 修复轮裁定，2026-10-13）：**归一题名相同 且（年份相同 或 任一侧年空）** 才算撞；检出与剔除都精确到"撞上的那一对"，同名但年份没撞上的行不连坐（项目既有裁定「年异都非空的版本对不连坐」）。`Corpus.conflicts` 公开形状不变 = 去重排序的归一题名清单。

**为什么分层判据不能用 `classify()`**（实测过才这么定的，不是偏好）：`classify()` 先走黑名单与 `NEGATIVE_TITLE`，再按 `CATEGORY_PATTERNS` 顺序匹，"谍战"排在"军旅"前面——《盗梦特工》会被判成"谍战"，一条**内容非红**的片子就此被算进层②，等于用模型去印证词表自己的错。层② 的定义是「红而用户不收」，所以只准拿"军旅""年代"两张词表直接匹归一标题，别的维度一概不看。

**2026-10-13 实测的锚点数字**（下面每条测试都钉在这里，重跑变了就是教材变了，测试会红）：

| 事实 | 数字 |
|---|---|
| `ruling_fixture.tsv` `#purges` 之后的行数 | 111 行 → 去重后 106 个题名（5 对重复：《历史转折中的邓小平》《反恐特战队之猎影》《同学两亿岁》《山海情》《情深深雨濛濛》各 2 行） |
| 111 行里命中军旅/年代词表 | 23 行（军旅词 16 行、年代词 7 行，无一行同时命中两类）→ 去重 21 条 = 层②；其余 88 行 / 85 条 = 层① |
| `labels.tsv` 数据行 | 187 行 → 179 个题名；`notred` 92 行（去重 87 条，5 对重复是同名不同年份的两部剧都判非红）→ 层①；`red-reject` 3 行（《羊城暗哨》1957、《太行山上》2005、《秋蝉》2022）→ 层② |
| 不吃进教材的裁决 | `form-reject` 55、`wrong-work` 11、`keep` 26 = 92 行（层③ 与"留着"的都不进） |
| 两份负样本来源的重名 | **0**（实测 `comm -12` 空） |
| 负样本题名 ∩ 879 条活条目题名 | **0**（实测精确串比对）→ 冲突清洗今天是空转，但它是护栏：以后一旦非空，两边都不进教材 |
| 正样本 879 行里的重名 | **871 个不同题名**：8 组同名对（`id` 1076/1077、655/656、375/376、388/389、471/472、833/834、139/140、641/642），每组**年份都不同或一侧为空**——就是「年异都非空的版本对不连坐」那条裁定留下的合法残留，不是判重坏了。按归一标题折叠后正样本是 **871 条**（`rows` 合计仍是 879） |

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.VideoNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 教材的每一条都是**人工裁决**，这条测试钉住三件事：
 * ① 分层判据只看军旅/年代两张词表（不看 classify 的整体结论）；
 * ② 只吃两份既有裁决源，不手抄片名；
 * ③ 规模数字是探针——教材哪天悄悄变了，这里先红。
 */
class TrainingCorpusTest {

    private val rulingText = File(TrainingCorpus.PATH_RULING).readText()
    private val labelText = File(TrainingCorpus.PATH_LABELS).readText()

    @Test
    fun `军旅与年代词表命中即层二 其余落层一`() {
        assertEquals(TrainingCorpus.LAYER_2, TrainingCorpus.layerOf(VideoNormalizer.normTitle("反恐特战队之猎影")))
        assertEquals(TrainingCorpus.LAYER_2, TrainingCorpus.layerOf(VideoNormalizer.normTitle("号手就位网络版")))
        assertEquals(TrainingCorpus.LAYER_2, TrainingCorpus.layerOf(VideoNormalizer.normTitle("蓝军出击")))
        assertEquals(TrainingCorpus.LAYER_2, TrainingCorpus.layerOf(VideoNormalizer.normTitle("山海情")))
        assertEquals(TrainingCorpus.LAYER_2, TrainingCorpus.layerOf(VideoNormalizer.normTitle("右玉和她的县委书记们")))
        // 内容非红的三行：黑帮、网文短剧、宫斗
        assertEquals(TrainingCorpus.LAYER_1, TrainingCorpus.layerOf(VideoNormalizer.normTitle("谢文东第三季")))
        assertEquals(TrainingCorpus.LAYER_1, TrainingCorpus.layerOf(VideoNormalizer.normTitle("同学两亿岁")))
        assertEquals(TrainingCorpus.LAYER_1, TrainingCorpus.layerOf(VideoNormalizer.normTitle("慈禧外传")))
    }

    @Test
    fun `清退表实测 111 行 层二 23 行 层一 88 行`() {
        val rows = TrainingCorpus.purgeRulings(rulingText)
        assertEquals(111, rows.size)
        assertEquals(23, rows.count { it.layer == TrainingCorpus.LAYER_2 })
        assertEquals(88, rows.count { it.layer == TrainingCorpus.LAYER_1 })
    }

    @Test
    fun `标注表只吃 notred 与 red-reject 其余一律不进`() {
        val rows = TrainingCorpus.labelRulings(labelText)
        assertEquals(95, rows.size)                       // 92 + 3，187 行里其余 92 行不吃
        assertEquals(92, rows.count { it.layer == TrainingCorpus.LAYER_1 })
        assertEquals(3, rows.count { it.layer == TrainingCorpus.LAYER_2 })
    }

    @Test
    fun `同一归一标题的重复裁决折成一条并计数`() {
        val folded = TrainingCorpus.fold(
            listOf(
                Ruling("山海情", "2021", TrainingCorpus.LAYER_2, "purge#1501"),
                Ruling("山海情", "\\N", TrainingCorpus.LAYER_2, "purge#1700"),
                Ruling("谢文东第三季", "2014", TrainingCorpus.LAYER_1, "purge#1345")
            )
        )
        assertEquals(2, folded.size)
        val shanhai = folded.first { it.normTitle == "山海情" }
        assertEquals(2, shanhai.rows)
        assertTrue(shanhai.sources.contains("+"))
        // 同族不同季不是重复行：六条《谢文东》是用户点过名的六条不同墓碑，折叠不去碰它们
        assertEquals(1, folded.first { it.normTitle == "谢文东第三季" }.rows)
    }

    @Test
    fun `同名不同年的两部剧折成一条 教材宁可少一条证据不多数一个名字`() {
        // labels.tsv 里《一触即发》2024 与 2010 是两部都判非红的不同作品，折叠只留一条
        val labeled = TrainingCorpus.fold(TrainingCorpus.labelRulings(labelText))
        val yichujifa = labeled.first { it.normTitle == "一触即发" }
        assertEquals(2, yichujifa.rows)
        assertEquals(TrainingCorpus.LAYER_1, yichujifa.layer)
    }

    @Test
    fun `真实两份裁决源折叠后是 106 与 90 条`() {
        val purge = TrainingCorpus.fold(TrainingCorpus.purgeRulings(rulingText))
        assertEquals(106, purge.size)
        assertEquals(21, purge.count { it.layer == TrainingCorpus.LAYER_2 })
        assertEquals(5, purge.count { it.rows > 1 })
        val labeled = TrainingCorpus.fold(TrainingCorpus.labelRulings(labelText))
        assertEquals(90, labeled.size)
        assertEquals(5, labeled.count { it.rows > 1 })
    }

    @Test
    fun `正反标题撞上时两边都不进教材 并留出处`() {
        val corpus = TrainingCorpus.build()
        // 实测今天没有撞名；撞上时的行为由这个合成用例证明
        assertTrue(corpus.conflicts.isEmpty())
        // 《慈禧外传》实为清退表里的层① 负样本：把它冒充成正样本塞进去，就必须两侧同剔
        val tainted = TrainingCorpus.build(overridePositives = listOf("慈禧外传" to "1986"))
        assertEquals(listOf("慈禧外传"), tainted.conflicts)
        assertTrue(tainted.positives.isEmpty())
        assertTrue(tainted.negatives.none { it.normTitle == "慈禧外传" })
    }

    @Test
    fun `正样本是预置库的 879 条活条目 折叠后 871 个题名`() {
        val live = TrainingCorpus.readLiveTitles()
        assertEquals(879, live.size)
        val corpus = TrainingCorpus.build()
        assertEquals(871, corpus.positives.size)                 // 8 组同名不同年的合法残留折掉 8 条
        assertEquals(879, corpus.positives.sumOf { it.rows })
        assertTrue(corpus.negatives.all { it.layer != TrainingCorpus.LAYER_POS })
        assertEquals(24, corpus.negatives.count { it.layer == TrainingCorpus.LAYER_2 })  // 21 + 3
        assertEquals(172, corpus.negatives.count { it.layer == TrainingCorpus.LAYER_1 }) // 85 + 87
        assertEquals(196, corpus.negatives.size)
    }

    @Test
    fun `不含层二的教材只少掉那 24 条`() {
        val full = TrainingCorpus.build()
        val lean = full.withoutLayer2()
        assertEquals(full.negatives.size - 24, lean.negatives.size)
        assertEquals(full.positives.size, lean.positives.size)
        assertTrue(lean.negatives.none { it.layer == TrainingCorpus.LAYER_2 })
    }

    @Test
    fun `派生表写出来能读回 且标明是派生产物`() {
        val tsv = TrainingCorpus.toTsv(TrainingCorpus.build())
        val lines = tsv.trim().lines()
        assertTrue(lines[0].startsWith("# MOD-1 教材派生表"))
        assertTrue(lines.any { it.startsWith("neg2\t") })
        assertFalse(tsv.contains("\r"))
        assertEquals(1, lines.count { it.startsWith("layer\t") })
    }
}
```

**2026-10-22 教材锚点更正**：上面这段代码转录的是 10-13 那版教材，原样保留不删；并池 D 36 条人工裁决之后，
盘上 `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/TrainingCorpusTest.kt` 的钉值已挪为
层② **32**（21+11，`:235`）、层① **178**（84+94，`:236`）、总数 **210**（`:140,166,237`），
`lean` 那条的差值也跟着从 24 变 **32**（`:244`）；该文件 `@Test` 条数从本计划预期的 10 涨到 **16**。
执行者以当期实跑为准，照抄 24/172/196 会把自己钉死在已过期的数字上。

- [ ] **Step 2: 跑到失败**

Run: `bash ./gradlew --offline :tools:trainer:test`
Expected: 编译失败 —— `Unresolved reference: TrainingCorpus`（另外 `CATEGORY_PATTERNS` 那处如果是 `private` 也会报 `cannot access`）。

- [ ] **Step 3: 写最小实现**

3a. `VideoNormalizer.kt:19`，**只改可见性，一个字的内容都不动**（`TITLE_BLACKLIST` 早就是 `internal` 给测试用的，有先例）：

```kotlin
    /**
     * 分类关键词，按优先级匹配。
     *
     * `internal` 是给 `:tools:trainer` 分层的：MOD-1 教材的层② 判据只认"军旅/年代"两张表，
     * 走 [classify] 会被黑名单和"谍战"抢判，把内容非红的片子错算成"红而用户不收"。
     */
    internal val CATEGORY_PATTERNS = linkedMapOf(
```

3b. `tools/trainer/build.gradle.kts`，在 `tasks.register<JavaExec>("train")` 之前加（不钉这一行，测试里的 `app/src/...` 会按 `tools/trainer` 解析）：

```kotlin
tasks.withType<Test>().configureEach {
    // 教材路径全部按仓库根算：与 train 任务同一口径
    workingDir = rootDir
}
```

3c. `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainingCorpus.kt` 全文：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.VideoNormalizer
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager

/** 一行原始人工裁决（还没折叠） */
data class Ruling(val title: String, val year: String, val layer: String, val source: String)

/** 教材里的一条：一个归一标题 + 层 + 它背后折进来的行数与出处 */
data class CorpusRow(
    val normTitle: String,
    val title: String,
    val year: String,
    val layer: String,
    val rows: Int,
    val sources: String
)

data class Corpus(
    val positives: List<CorpusRow>,
    val negatives: List<CorpusRow>,
    val conflicts: List<String>
) {
    /** 层② 是"红而用户不收"，连坐风险最大；回测一旦证明它杀正样本，就退到这一版重训 */
    fun withoutLayer2(): Corpus = copy(negatives = negatives.filter { it.layer != TrainingCorpus.LAYER_2 })
}

/**
 * 冲突对的内部明细：真正撞上的那一"对"正负行。
 * 只在校验内部使用——`Corpus.conflicts` 的公开形状是测试契约（去重排序的归一题名），不动。
 */
private data class ConflictPair(val positive: CorpusRow, val negative: CorpusRow)

/**
 * MOD-1 教材装配。负样本只有两份来源，都是逐条人工裁决，一个片名都不手抄：
 * `ruling_fixture.tsv` 的 `#purges`（历史清退批次）与 `labels.tsv`（2026-10-13 对答标注轮）。
 *
 * 路径全部相对仓库根（`train` 与 `test` 两个任务都把 workingDir 钉在 rootDir）。
 */
object TrainingCorpus {

    const val PATH_RULING = "app/src/test/resources/ruling_fixture.tsv"
    const val PATH_LABELS = "docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv"
    const val PATH_DB = "app/src/main/assets/redtv.db"
    const val PATH_OUT = "app/src/test/resources/mod1_corpus.tsv"

    const val LAYER_POS = "pos"
    const val LAYER_1 = "neg1"
    const val LAYER_2 = "neg2"

    private const val PURGE_MARKER = "#purges"
    private const val V_NOTRED = "notred"
    private const val V_RED_REJECT = "red-reject"

    /** 层② 判据：只匹"军旅/年代"两张词表，其余一律算内容非红（层①） */
    fun layerOf(normTitle: String): String {
        val military = VideoNormalizer.CATEGORY_PATTERNS.getValue("军旅")
        val period = VideoNormalizer.CATEGORY_PATTERNS.getValue("年代")
        return if (military.containsMatchIn(normTitle) || period.containsMatchIn(normTitle)) LAYER_2 else LAYER_1
    }

    /** `#purges` 之后每行 `id⇥title⇥year`；标记之前的是判重语料，与教材无关 */
    fun purgeRulings(text: String): List<Ruling> {
        val cut = text.indexOf(PURGE_MARKER)
        require(cut >= 0) { "裁决夹具缺少 $PURGE_MARKER 段" }
        return text.substring(cut + PURGE_MARKER.length).lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                val cols = line.split('\t')
                require(cols.size >= 2) { "$PURGE_MARKER 段行格式不对：$line" }
                Ruling(cols[1], cols.getOrElse(2) { "" }, layerOf(VideoNormalizer.normTitle(cols[1])), "purge#${cols[0]}")
            }
            .toList()
    }

    /**
     * 标注表：`pool⇥id⇥title⇥year⇥synmatch⇥verdict⇥note⇥labeled_at`，只吃 notred / red-reject。
     * `sourcePath` 只为把报错定位到文件；缺列/空题名的行**当场 require 失败**，不用 `filter`/`mapNotNull` 静默丢——
     * 静默丢等于偷偷改教材（锚点 196/172/24 会无声变小），而下游零误放判定吃的就是这些数字。
     */
    fun labelRulings(text: String, sourcePath: String = PATH_LABELS): List<Ruling> {
        val out = ArrayList<Ruling>()
        var lineNo = 0
        for (raw in text.lineSequence()) {
            lineNo++
            val line = raw.trimEnd()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("pool")) continue
            val c = line.split('\t')
            require(c.size >= 6) {
                "$sourcePath 第 $lineNo 行缺列（verdict 在第 6 列，实测只有 ${c.size} 列），" +
                    "不能当教材数据行：${c.joinToString("⇥")}"
            }
            val verdict = c[5]
            val layer = when (verdict) {
                V_NOTRED -> LAYER_1
                V_RED_REJECT -> LAYER_2
                else -> null   // keep / wrong-work / form-reject：层③ 与"留着"的都不进教材
            } ?: continue
            require(VideoNormalizer.normTitle(c[2]).isNotEmpty()) {
                "$sourcePath 第 $lineNo 行题名归一后为空（verdict=$verdict），" +
                    "这样的裁决进不了教材：[${c[2]}]"
            }
            out.add(Ruling(c[2], c[3], layer, "label#${c[1]}:$verdict"))
        }
        return out
    }

    /** 折叠键 = 归一标题 + 层：只合"同一个名字的重复裁决"，不同年份的不同作品不并成一条 */
    fun fold(rulings: List<Ruling>): List<CorpusRow> {
        val out = LinkedHashMap<String, CorpusRow>()
        for (r in rulings) {
            val norm = VideoNormalizer.normTitle(r.title)
            // 不 `continue` 掉空题名：那是坏数据，静默丢等于偷偷改教材。手里只有 Ruling，就报它的出处。
            require(norm.isNotEmpty()) { "裁决行题名归一后为空，不能进教材：出处 ${r.source} 题名 [${r.title}]" }
            // 必须写成 ${r.layer}：`"$norm|$r.layer"` 编译成 norm + "|" + r.toString() + ".layer"，
            // 年份和出处被卷进键里，同名重复裁决一条都合不上（106/90 两个锚点会变成 111/95）。
            val key = "$norm|${r.layer}"
            val old = out[key]
            out[key] = if (old == null) {
                CorpusRow(norm, r.title.trim(), VideoNormalizer.cleanYear(r.year) ?: "", r.layer, 1, r.source)
            } else {
                old.copy(rows = old.rows + 1, sources = "${old.sources}+${r.source}")
            }
        }
        return out.values.toMutableList().apply { sortBy { it.normTitle } }
    }

    /**
     * 读预置库活条目做正样本。**必须先复制到临时目录再开**：直接在 `assets` 里开库，
     * sqlite 会长出 `redtv.db-wal` / `redtv.db-shm`，Gradle 打 assets 时把它们一起塞进 APK（这坑踩过五次）。
     */
    fun readLiveTitles(assetDbPath: String = PATH_DB): List<Pair<String, String>> {
        val dir = Files.createTempDirectory("redtv-corpus").toFile()
        val copy = File(dir, "redtv.db")
        try {
            File(assetDbPath).copyTo(copy, overwrite = true)
            // 块体函数不会把末表达式的值自动返回，try/finally 更不行，这里必须显式 return
            // （finally 里的删临时副本照样执行，WAL 残骸不会留在 assets）。
            return DriverManager.getConnection("jdbc:sqlite:" + copy.path.replace('\\', '/')).use { c ->
                c.createStatement().use { st ->
                    st.executeQuery(
                        "SELECT title, year FROM tb_video WHERE deleted = 0 AND status = 1 ORDER BY id"
                    ).let { rs ->
                        val out = ArrayList<Pair<String, String>>()
                        // year 列在库里可为 NULL，JDBC 取回的是 null 而不是空串，而 cleanYear 的入参是非空
                        // String（实测 NPE：Parameter specified as non-null is null），统一兜成空串。
                        while (rs.next()) out.add((rs.getString(1) ?: "") to (rs.getString(2) ?: ""))
                        out
                    }
                }
            }
        } finally {
            copy.delete()
            dir.delete()
        }
    }

    /**
     * 撞名判据：年份相同**或任一侧空年**才算撞上（调用方已保证归一题名相同）。
     * 既有裁定豁免的是"年异**都非空**的版本对"，一侧空年就没法证明不是同一部片，
     * 按红线（宁可少一条证据，也不给模型留下自相矛盾的教材）算冲突。
     */
    private fun collides(posYear: String, negYear: String): Boolean =
        posYear == negYear || posYear.isBlank() || negYear.isBlank()

    /** 正×负逐对判定撞名，产出真正撞上的一对对；题名不同组的一律不进这里 */
    private fun conflictPairs(positives: List<CorpusRow>, negatives: List<CorpusRow>): List<ConflictPair> {
        val negByTitle = negatives.groupBy { it.normTitle }
        return positives.flatMap { p ->
            (negByTitle[p.normTitle] ?: emptyList())
                .filter { collides(p.year, it.year) }
                .map { ConflictPair(p, it) }
        }
    }

    /**
     * `overridePositives` / `overrideNegatives` 只给测试用：真冲突今天不存在，但护栏必须能被踩到；
     * 负样本侧也要能喂合成行，才能验证"只剔撞上的那一对、同名未撞年的行存活"。
     */
    fun build(
        overridePositives: List<Pair<String, String>>? = null,
        overrideNegatives: List<Ruling>? = null
    ): Corpus {
        val live = overridePositives ?: readLiveTitles()
        val positives = fold(live.map { (t, y) ->
            Ruling(t, y, LAYER_POS, "asset:live:${VideoNormalizer.cleanYear(y) ?: "无年"}")
        })
        val negatives = fold(
            overrideNegatives ?: (
                purgeRulings(File(PATH_RULING).readText()) + labelRulings(File(PATH_LABELS).readText())
                )
        )
        // 撞名口径 = 归一标题 + 年份（相同，或任一侧空年）。原先只比题名，与本任务自己的锚点表
        // （"负样本题名 ∩ 879 条活条目题名 = 0"）互相矛盾，实测取与锚点一致的那条口径：
        // 2026-10-13 的今天，196 条负样本与 871 个活条目题名按"只比题名"相撞 26 组，逐组核对**两侧年份都非空且互不相同**
        // （悬崖 判非红 2021 / 库内 2012；一触即发、秋蝉、太行山上、子夜、理发师……），全是"同名不同年的不同作品"，
        // 按项目既有裁定「年异都非空的版本对不连坐」它们不是同一部片，护栏不该动它们。
        // 若按只比题名执行，今天就会连带剔掉 26 条正样本 + 26 条负样本（含 3 条 red-reject 里的 2 条），
        // 锚点 871/196/172/24 全变 845/170/148/22 —— 教材数字是契约，所以改的是这一行判据，不是数字。
        val pairs = conflictPairs(positives, negatives)
        if (pairs.isEmpty()) return Corpus(positives, negatives, emptyList())
        // 检出是成对的，剔除也必须是成对的：只剔真正参与撞对的行，同名但年份没撞上的行留在自己那侧，
        // 否则一条冲突会顺手删掉别个年份版本的合法正样本——正是项目否掉的连坐，而正样本变少会削弱下游零误放。
        // CorpusRow 是数据类，同一侧不会有六字段全等的两行（折叠键不同→sources 必不同），按等值剔除即按行剔除。
        val dropPos = pairs.mapTo(HashSet()) { it.positive }
        val dropNeg = pairs.mapTo(HashSet()) { it.negative }
        return Corpus(
            positives = positives.filterNot { it in dropPos },
            negatives = negatives.filterNot { it in dropNeg },
            // 公开契约不变：去重排序的归一题名清单（成对明细只在上面两个集合里）
            conflicts = pairs.map { it.negative.normTitle }.distinct().sorted()
        )
    }

    /** 派生表：训练用的实际输入，明文可 diff。**改教材 = 改裁决源再重跑，不手改这张表** */
    fun toTsv(corpus: Corpus): String = buildString {
        append("# MOD-1 教材派生表：由 :tools:trainer:train 从两份人工裁决源派生，勿手改\n")
        append("# 正样本=预置库活条目(879) 层neg1=内容非红 层neg2=红而用户不收 rows=折叠进来的裁决行数\n")
        append("layer\tnorm_title\ttitle\tyear\trows\tsources\n")
        (corpus.positives + corpus.negatives).forEach { r ->
            append(r.layer).append('\t').append(r.normTitle).append('\t').append(r.title).append('\t')
                .append(r.year).append('\t').append(r.rows).append('\t').append(r.sources).append('\n')
        }
        if (corpus.conflicts.isNotEmpty()) {
            append("# 冲突剔除（正负两边都不进）：").append(corpus.conflicts.joinToString(",")).append('\n')
        }
    }
}
```

- [ ] **Step 4: 跑到通过**

Run: `bash ./gradlew --offline :tools:trainer:test --tests "*TrainingCorpusTest*"`
Expected: PASS（9 个用例全绿）。若"真实两份裁决源折叠后是 106 与 90 条"变红，**先查裁决源有没有被改过**，不要改期望数字——这些数字就是教材的守门人。

- [ ] **Step 5: 确认 app 侧不受可见性改动影响**

Run: `bash ./gradlew --offline :app:testDebugUnitTest`
Expected: 全绿（`private → internal` 不改变任何行为；`CATEGORY_PATTERNS` 的内容一字节没动）。

- [ ] **Step 6: 提交**

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local add \
  app/src/main/java/com/redtv/tv/core/spider/VideoNormalizer.kt \
  tools/trainer/build.gradle.kts \
  tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainingCorpus.kt \
  tools/trainer/src/test/kotlin/com/redtv/tv/trainer/TrainingCorpusTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1): 教材装配——两份人工裁决源、军旅年代分层、同题折叠、冲突剔除"
```

---

### Task 5: Learner + TrainMain —— 权重生长、回测报告、写出模型

**Files:**
- Create: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Learner.kt`
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainMain.kt`（T3 的骨架版整体换成主体）
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/LearnerTest.kt`
- Create（跑出来的产物，不是手写的）: `app/src/main/assets/filter_model.txt`、`app/src/test/resources/mod1_corpus.tsv`、`docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md`

**Interfaces:**
- Consumes: `TrainingCorpus.build(): Corpus`（T4）、`FilterFeatures.of`（T1）、`FilterModel` + `FilterModel.WEIGHTS_MARKER` + `FilterModel.DISABLED_THRESHOLD`（T2）
- Produces:
  - `data class Feature(val fragment: String, val weight: Double, val negHits: Int, val posHits: Int)`
  - `data class LearnParams(val alpha: Double = 0.5, val minSupport: Int = 1, val maxFeatures: Int = 1500, val holdoutEvery: Int = 5)`
  - `Learner.featuresOf(title): Set<String>`、`grow(posTitles, negTitles, p): List<Feature>`、`splitHoldout(titles, every): Split`、`curve(...)`、`render(features, meta): String`
  - `data class Split(val train: List<String>, val hold: List<String>)`
  - `data class CurvePoint(val threshold: Double, val killPos: Int, val catchNeg: Int, val negTotal: Int)`
  - `TrainMain` 命令行：`:tools:trainer:train`（完整版）/ `--args="--drop-layer2"`（层② 被证伪时的退让版）

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 学习器只有三条承诺：权重公式与 spec 一致、截断口径确定（同输入必同输出）、
 * 写出来的文件能被推理侧的 `FilterModel.parse` 原样读回。
 */
class LearnerTest {

    private val pos = listOf("亮剑", "地道战", "铁道游击队")
    private val neg = listOf("总裁的替身新娘", "总裁在上", "宫斗风云")

    @Test
    fun `权重是 ln 负率比正率 拉普拉斯 alpha 0 点五`() {
        val f = Learner.grow(pos, neg, LearnParams())
        val 总裁 = f.first { it.fragment == "总裁" }
        // 3 条负样本里 2 条含「总裁」、3 条正样本里 0 条：手工套公式核对，不靠实现自证
        val nr = (2 + 0.5) / (3 + 2 * 0.5)
        val pr = (0 + 0.5) / (3 + 2 * 0.5)
        assertEquals(kotlin.math.ln(nr / pr), 总裁.weight, 1e-9)
        assertEquals(2, 总裁.negHits)
        assertEquals(0, 总裁.posHits)
    }

    @Test
    fun `非正权重一律丢掉 红色侧独有的片段不进模型`() {
        val f = Learner.grow(pos, neg, LearnParams())
        assertTrue(f.none { it.fragment == "亮剑" })
        assertTrue(f.all { it.weight > 0.0 })
    }

    @Test
    fun `截断按权重降序 同权重按负命中 再按字典序 可复现`() {
        val p = LearnParams(maxFeatures = 5)
        val a = Learner.grow(pos, neg, p)
        val b = Learner.grow(pos, neg, p)
        assertEquals(5, a.size)
        assertEquals(a.map { it.fragment }, b.map { it.fragment })
        assertEquals(a.sortedWith(
            compareByDescending<Feature> { it.weight }.thenByDescending { it.negHits }.thenBy { it.fragment }
        ).map { it.fragment }, a.map { it.fragment })
    }

    @Test
    fun `留出集每五留一 两侧各自切 不重叠`() {
        val titles = (1..11).map { "片子$it" }
        val s = Learner.splitHoldout(titles, every = 5)
        assertEquals(9, s.train.size)
        assertEquals(listOf("片子5", "片子10"), s.hold)
        assertTrue(s.train.intersect(s.hold.toSet()).isEmpty())
        assertEquals(11, s.train.size + s.hold.size)
    }

    @Test
    fun `render 写出的文件能被推理侧原样读回`() {
        val f = Learner.grow(pos, neg, LearnParams())
        val text = Learner.render(f, mapOf("block_threshold" to "1.01", "model_version" to "1"))
        val m = FilterModel.parse(text)
        assertEquals(1.01, m.blockThreshold, 1e-9)
        assertFalse(m.blockingEnabled)
        assertEquals(f.map { it.fragment }.toSet(), m.weights.keys)
        f.forEach { assertEquals(it.weight, m.weights[it.fragment]!!, 1e-4) }
    }

    @Test
    fun `出厂阈值下曲线不可能杀任何一条`() {
        val model = FilterModel(
            weights = Learner.grow(pos, neg, LearnParams()).associate { it.fragment to it.weight },
            blockThreshold = FilterModel.DISABLED_THRESHOLD
        )
        // 曲线是按阈值参数扫的，与模型自带的 block_threshold 无关
        val points = Learner.curve(model, pos, neg, listOf(0.9, 0.99, FilterModel.DISABLED_THRESHOLD))
        assertEquals(3, points.size)
        assertEquals(0, points.last().killPos)
        assertEquals(0, points.last().catchNeg)
        // 负向对照：阈值压到 0.0，同一份权重立刻开始拦人——证明上面那两个 0 不是空转
        val open = Learner.curve(model, pos, neg, listOf(0.0)).first()
        assertEquals(neg.size, open.catchNeg)
    }
}
```

- [ ] **Step 2: 跑到失败**

Run: `bash ./gradlew --offline :tools:trainer:test --tests "*LearnerTest*"`
Expected: 编译失败 —— `Unresolved reference: Learner`。

- [ ] **Step 3: 写最小实现**

`Learner.kt` 全文：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterFeatures
import com.redtv.tv.core.spider.FilterModel
import com.redtv.tv.core.spider.VideoNormalizer
import kotlin.math.ln

/** 一个 n-gram 片段在教材里的统计结果 */
data class Feature(val fragment: String, val weight: Double, val negHits: Int, val posHits: Int)

data class LearnParams(
    val alpha: Double = 0.5,
    val minSupport: Int = 1,
    val maxFeatures: Int = 1500,
    val holdoutEvery: Int = 5
)

data class Split(val train: List<String>, val hold: List<String>)

/** 阈值 → (误杀正样本数, 拦下负样本数) */
data class CurvePoint(val threshold: Double, val killPos: Int, val catchNeg: Int, val negTotal: Int)

/**
 * 加权词表的生长：`w_f = ln(negRate_f / posRate_f)`，两侧都加拉普拉斯平滑
 * （`(hits + α) / (N + 2α)`）。α 对分子分母同生效，所以未命中的片段拿到的只是一个
 * 固定的负数底，`w <= 0` 一律丢掉——红色侧独有的字永远只会**不加分**，不会加分。
 *
 * 排序口径全确定（权重 → 负命中 → 字典序），同一份教材跑两次必须得到同一份模型。
 */
object Learner {

    fun featuresOf(title: String): Set<String> = FilterFeatures.of(VideoNormalizer.normTitle(title))

    fun grow(posTitles: List<String>, negTitles: List<String>, p: LearnParams = LearnParams()): List<Feature> {
        val posDf = HashMap<String, Int>()
        val negDf = HashMap<String, Int>()
        posTitles.forEach { t -> featuresOf(t).forEach { f -> posDf[f] = (posDf[f] ?: 0) + 1 } }
        negTitles.forEach { t -> featuresOf(t).forEach { f -> negDf[f] = (negDf[f] ?: 0) + 1 } }
        val n = negTitles.size
        val m = posTitles.size
        val posDen = m + 2 * p.alpha
        val negDen = n + 2 * p.alpha
        return (negDf.keys + posDf.keys).map { f ->
            val negRate = ((negDf[f] ?: 0) + p.alpha) / negDen
            val posRate = ((posDf[f] ?: 0) + p.alpha) / posDen
            Feature(f, ln(negRate / posRate), negDf[f] ?: 0, posDf[f] ?: 0)
        }
            .filter { it.weight > 0.0 && it.negHits + it.posHits >= p.minSupport }
            .sortedWith(compareByDescending<Feature> { it.weight }.thenByDescending { it.negHits }.thenBy { it.fragment })
            .take(p.maxFeatures)
    }

    /** 每 `every` 条留一条进留出集；无随机，切法可复现（层由调用方先分开再各自调） */
    fun splitHoldout(titles: List<String>, every: Int = 5): Split {
        val train = ArrayList<String>()
        val hold = ArrayList<String>()
        titles.forEachIndexed { i, t -> if ((i + 1) % every == 0) hold.add(t) else train.add(t) }
        return Split(train, hold)
    }

    fun curve(model: FilterModel, pos: List<String>, neg: List<String>, thresholds: List<Double>): List<CurvePoint> {
        val posScores = pos.map { model.score(it) }
        val negScores = neg.map { model.score(it) }
        return thresholds.map { th ->
            CurvePoint(
                threshold = th,
                killPos = posScores.count { th <= 1.0 && it >= th },
                catchNeg = negScores.count { th <= 1.0 && it >= th },
                negTotal = neg.size
            )
        }
    }

    /** 写出推理侧 [FilterModel.parse] 能读的原格式；权重保留 4 位小数，够排序也够小 */
    fun render(features: List<Feature>, meta: Map<String, String>): String = buildString {
        append("# redtv MOD-1 本地过滤模型（:tools:trainer:train 生成，勿手改）\n")
        append("# 判断依据只有题名里的字符片段；拦停开关就是 block_threshold 这一行\n")
        meta.forEach { (k, v) -> append(k).append('=').append(v).append('\n') }
        append(FilterModel.WEIGHTS_MARKER).append('\n')
        features.forEach { f ->
            append(f.fragment).append('\t').append(String.format("%.4f", f.weight))
                .append("\t# neg=").append(f.negHits).append(" pos=").append(f.posHits).append('\n')
        }
    }
}
```

`TrainMain.kt` 全文（骨架版整份替换）：

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import java.io.File
import java.security.MessageDigest

/**
 * MOD-1 重训入口。**显式动作**：`bash ./gradlew --offline :tools:trainer:train`。
 *
 * 出厂阈值恒为 [FilterModel.DISABLED_THRESHOLD]（不可达＝阶段二关闭），本文件不改任何线上行为；
 * 层② 进不进教材不在这里拍板——数字都写进回测报告，放行线由用户在同一张表上画。
 */
fun main(args: Array<String>) {
    val dropLayer2 = args.contains("--drop-layer2")
    val corpus = if (dropLayer2) TrainingCorpus.build().withoutLayer2() else TrainingCorpus.build()
    val pos = corpus.positives.map { it.title }
    val neg = corpus.negatives.map { it.title }
    val params = LearnParams()

    // 留出集：正样本一份、负样本按层各一份（按层切才能保证层② 也有自己的留出条目）
    val posSplit = Learner.splitHoldout(pos, params.holdoutEvery)
    val negSplits = corpus.negatives.groupBy { it.layer }
        .mapValues { (_, rows) -> Learner.splitHoldout(rows.map { it.title }, params.holdoutEvery) }
    val trainNeg = negSplits.values.flatMap { it.train }
    val holdNeg = negSplits.values.flatMap { it.hold }

    val shipped = Learner.grow(pos, neg, params)              // 随包模型：全教材
    val oos = Learner.grow(posSplit.train, trainNeg, params)  // 只用来报留出表现，不随包

    val meta = linkedMapOf(
        "model_version" to "1",
        "feature_domain" to "title_ngram",
        "feature_sizes" to "2,3,4",
        "laplace_alpha" to params.alpha.toString(),
        "min_support" to params.minSupport.toString(),
        "max_features" to params.maxFeatures.toString(),
        "holdout" to "每${params.holdoutEvery}留1",
        "textbook" to if (dropLayer2) "不含层②" else "含层②",
        "pos_count" to pos.size.toString(),
        "neg1_count" to corpus.negatives.count { it.layer == TrainingCorpus.LAYER_1 }.toString(),
        "neg2_count" to corpus.negatives.count { it.layer == TrainingCorpus.LAYER_2 }.toString(),
        "feature_count" to shipped.size.toString(),
        "block_threshold" to FilterModel.DISABLED_THRESHOLD.toString(),
        "normalizer" to "VideoNormalizer.normTitle（与 app 同一份源）"
    )
    val text = Learner.render(shipped, meta)
    val bytes = text.toByteArray(Charsets.UTF_8)
    check(bytes.size <= MAX_MODEL_BYTES) {
        "模型 ${bytes.size} B 超出预算 ${MAX_MODEL_BYTES} B：加大 max_features 前先看回测报告"
    }

    val asset = File(PATH_MODEL)
    val previous = if (asset.isFile) asset.readText() else null
    File(PATH_CORPUS).writeText(TrainingCorpus.toTsv(corpus), Charsets.UTF_8)
    asset.parentFile?.mkdirs()
    asset.writeText(text, Charsets.UTF_8)

    val model = FilterModel.parse(text)
    check(model.blockThreshold == FilterModel.DISABLED_THRESHOLD && !model.blockingEnabled) {
        "写出的模型竟然可达阈值：拒绝交出货"
    }
    val oosModel = FilterModel(oos.associate { it.fragment to it.weight }, FilterModel.DISABLED_THRESHOLD)

    val report = buildReport(
        corpus = corpus, shippedModel = model, shipped = shipped, oosModel = oosModel,
        holdPos = posSplit.hold, holdNeg = holdNeg, size = bytes.size,
        digest = md5(bytes), previous = previous, dropLayer2 = dropLayer2
    )
    File(PATH_REPORT).apply { parentFile?.mkdirs() }.writeText(report, Charsets.UTF_8)

    println("textbook=${if (dropLayer2) "不含层②" else "含层②"} pos=${pos.size} neg=${neg.size} features=${shipped.size}")
    println("model=$PATH_MODEL bytes=${bytes.size} md5=${md5(bytes)}")
    println("corpus=$PATH_CORPUS")
    println("report=$PATH_REPORT")
}

private const val PATH_MODEL = "app/src/main/assets/filter_model.txt"
private const val PATH_CORPUS = TrainingCorpus.PATH_OUT
private const val PATH_REPORT = "docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md"
private const val MAX_MODEL_BYTES = 128 * 1024

private fun md5(bytes: ByteArray): String =
    MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

/** 可达阈值 0.50~0.99 步长 0.01；出厂 1.01 那一行只在曲线里出现一次（它一定全零） */
private val reachable: List<Double> = (50..99).map { it / 100.0 }
private fun thresholds(): List<Double> = reachable + FilterModel.DISABLED_THRESHOLD

private fun buildReport(
    corpus: Corpus,
    shippedModel: FilterModel,
    shipped: List<Feature>,
    oosModel: FilterModel,
    holdPos: List<String>,
    holdNeg: List<String>,
    size: Int,
    digest: String,
    previous: String?,
    dropLayer2: Boolean
): String = buildString {
    append("# MOD-1 回测报告（2026-10-13）\n\n")
    append("> 由 `bash ./gradlew --offline :tools:trainer:train` 生成。教材改动先改两份裁决源再重跑，")
    append("> 放行线由用户在本表的「误杀」列必须为 0 的前提下画。\n\n")

    append("## 1. 教材规模\n\n")
    append("| 侧 | 层 | 条数（折叠后）| 折进来的原始裁决行 |\n|---|---|---|---|\n")
    append("| 正 | 预置库活条目 | ${corpus.positives.size} | ${corpus.positives.sumOf { it.rows }} |\n")
    listOf(TrainingCorpus.LAYER_1 to "① 内容非红", TrainingCorpus.LAYER_2 to "② 红而用户不收").forEach { (layer, name) ->
        val rows = corpus.negatives.filter { it.layer == layer }
        append("| 负 | $name | ${rows.size} | ${rows.sumOf { it.rows }} |\n")
    }
    append("\n本次教材：**${if (dropLayer2) "不含层②（退让版）" else "含层②（完整版）"}**。")
    append("冲突剔除 ${corpus.conflicts.size} 条")
    if (corpus.conflicts.isNotEmpty()) append("：${corpus.conflicts.joinToString("、")}")
    append("。\n\n")

    append("## 2. 阈值曲线（随包全量模型）\n\n| 阈值 | 误杀正样本 | 拦下负样本 | 负样本拦下率 |\n|---|---|---|---|\n")
    val pos = corpus.positives.map { it.title }
    val neg = corpus.negatives.map { it.title }
    val n1 = corpus.negatives.filter { it.layer == TrainingCorpus.LAYER_1 }.map { it.title }
    val n2 = corpus.negatives.filter { it.layer == TrainingCorpus.LAYER_2 }.map { it.title }
    Learner.curve(shippedModel, pos, neg, thresholds()).forEach { p ->
        val th = if (p.threshold > 1.0) "1.01（出厂＝关闭）" else String.format("%.2f", p.threshold)
        append("| $th | ${p.killPos} | ${p.catchNeg}/${p.negTotal} | ")
        append(String.format("%.1f%%", 100.0 * p.catchNeg / p.negTotal)).append(" |\n")
    }

    append("\n## 3. 层② 的代价（这是它进不进教材的唯一依据）\n\n")
    append("| 阈值 | 层① 拦下 | 层② 拦下 | 误杀正样本 |\n|---|---|---|---|\n")
    reachable.forEach { th ->
        val m = shippedModel.copy(blockThreshold = th)
        append("| ").append(String.format("%.2f", th)).append(" | ")
        append("${n1.count { m.blocked(it) }}/${n1.size} | ")
        append("${n2.count { m.blocked(it) }}/${n2.size} | ")
        append("${pos.count { m.blocked(it) }} |\n")
    }
    if (n2.isEmpty()) append("\n本版不含层②，这一列空。\n")

    append("\n## 4. 留出集表现（模型没见过留出条目）\n\n")
    append("| 阈值 | 误杀留出正样本 | 拦下留出负样本 |\n|---|---|---|\n")
    reachable.forEach { th ->
        val m = oosModel.copy(blockThreshold = th)
        append("| ").append(String.format("%.2f", th)).append(" | ")
        append("${holdPos.count { m.blocked(it) }} | ${holdNeg.count { m.blocked(it) }}/${holdNeg.size} |\n")
    }

    append("\n## 5. 权重最高的 20 个片段\n\n| 片段 | 权重 | 负命中 | 正命中 |\n|---|---|---|---|\n")
    shipped.take(20).forEach {
        append("| `${it.fragment}` | ${String.format("%.4f", it.weight)} | ${it.negHits} | ${it.posHits} |\n")
    }

    append("\n## 6. support 直方图（负命中数 → 片段个数）\n\n| 负命中 | 片段数 |\n|---|---|\n")
    shipped.groupingBy { it.negHits.coerceAtMost(9) }.eachCount().toSortedMap().forEach { (k, v) ->
        append("| ${if (k == 9) "9+" else k} | $v |\n")
    }

    append("\n## 7. 模型文件\n\n")
    append("- 路径：`$PATH_MODEL`\n")
    append("- 体积：**$size B**（预算 131072 B）\n")
    append("- md5：**$digest**\n")
    append("- 特征数：${shipped.size}，出厂 `block_threshold=${FilterModel.DISABLED_THRESHOLD}`（不可达＝阶段二关闭）\n")
    if (previous == null) {
        append("- 与上一版差异：**首版**，无上一版可比\n")
    } else {
        val old = FilterModel.parse(previous)
        val added = shippedModel.weights.keys - old.weights.keys
        val removed = old.weights.keys - shippedModel.weights.keys
        append("- 与上一版差异：旧 md5 `${md5(previous.toByteArray(Charsets.UTF_8))}`，")
        append("新增 ${added.size} 片，移除 ${removed.size} 片，")
        append("阈值 ${old.blockThreshold} → ${shippedModel.blockThreshold}\n")
        if (added.isNotEmpty()) append("  - 新增：${added.take(30).joinToString("、")}\n")
        if (removed.isNotEmpty()) append("  - 移除：${removed.take(30).joinToString("、")}\n")
    }
    append("\n## 8. 放行线（用户在此画）\n\n")
    append("裁定 3：**误杀数必须为 0** 才能出包；上表任何一行「误杀」非 0，该阈值不可用。\n")
    append("阶段二真正打开前，必须先在本节写明选定的是曲线哪一行、该行误杀数与拦下率，")
    append("并把 `block_threshold` 从 1.01 改成那个值。\n")
}
```

- [ ] **Step 4: 跑到通过**

Run: `bash ./gradlew --offline :tools:trainer:test`
Expected: `LearnerTest` 6 条 + `TrainingCorpusTest` 10 条 + `SharedSourceTest` 2 条全绿。

- [ ] **Step 5: 真跑一次训练，产出三件（模型 / 派生表 / 回测报告）**

```bash
bash ./gradlew --offline :tools:trainer:train 2>&1 | tee docs/superpowers/specs/evidence/2026-10-13-mod1/train-run.log
```
Expected: 打印 `textbook=含层② pos=871 neg=196 features=…` 与模型 md5；三件产物落盘。
**2026-10-22 更正**：教材并池 D 36 条之后这一行的实际读数是 `neg=210`（`196` 是本计划写作时那版教材的史实，保留不删）——
执行者照抄 `196` 会把自己钉死在一个已过的数字上，**这一行 Expected 只定"打印这三个字段"的形状，数值一律以当期实跑为准**。
**必须检查** `train-run.log` 与 `backtest.md` 里的数字是这一次跑出来的，不许沿用任何记忆值。

- [ ] **Step 6: 层② 的裁决（按 spec 第 6 节，不预设）**

读 `backtest.md` 第 3 节：若层② 在某阈值下杀掉任何一条正语料条目而层① 不杀，就退回不含层② 的版本重训，并把两次结果都留在报告里：

```bash
bash ./gradlew --offline :tools:trainer:train --args="--drop-layer2" \
  2>&1 | tee docs/superpowers/specs/evidence/2026-10-13-mod1/train-run-droplayer2.log
```
然后把 `filter_model.txt` 恢复成完整版（`train` 不带参数再跑一次），把选择与理由写进**同目录手维护的 `rulings.md`**
（裁决正文的家），**不要写进 `backtest.md`**——那文件每次 `train` 都被整体重写，写进去等于让它活到下一次重训为止；
`backtest.md` 第 8 节只留一句指路。（此处原文写「写进 `backtest.md` 第 8 节」是计划正文的缺陷，T5 审查轮 I5 已改，见 `rulings.md` 第 8 节。）

- [ ] **Step 7: 体积闸门**

Run: `ls -l app/src/main/assets/filter_model.txt && md5sum app/src/main/assets/filter_model.txt`
Expected: ≤ 131072 B；spec 的 27 KB 量级预期若差得远（例如 >100 KB）在报告里说明原因（`max_features` 截断点），不要偷偷调小参数。
**2026-10-22 补一句**：这一条已经触发过——随包模型实测 **46,011 B**（`9c2b178b06425d4f10a924eb8eeae58e`，1517 行），
距 27 KB 量级 1.66 倍、距 131072 B 预算占 35%，原因（`max_features=1500` 触顶 + 中文片段实际 ~30 B/行）写在
`docs/superpowers/specs/evidence/2026-10-13-mod1/rulings.md` 第 5 节；参数一个没调。

- [ ] **Step 8: 提交（模型 + 派生表 + 报告三件一起，明文可 diff）**

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local add \
  tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Learner.kt \
  tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainMain.kt \
  tools/trainer/src/test/kotlin/com/redtv/tv/trainer/LearnerTest.kt \
  app/src/main/assets/filter_model.txt \
  app/src/test/resources/mod1_corpus.tsv \
  docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md \
  docs/superpowers/specs/evidence/2026-10-13-mod1/train-run.log
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1): 训练器与首版随包模型（出厂关闭）+ 教材派生表 + 回测报告"
```

---
### Task 6: 出包门 —— 随包模型的三件验收

**Files:**
- Test: `app/src/test/java/com/redtv/tv/core/spider/FilterModelShippedTest.kt`

**Interfaces:**
- Consumes: `FilterModel.parse(text)` / `.blocked(title)` / `.blockingEnabled` / `.weights` / `.blockThreshold` / `Companion.ASSET` / `Companion.DISABLED_THRESHOLD`（T2）、`VideoNormalizer.normTitle`、三份证据源
- Produces: 不产新对外 API。本 Task 是**闸门**：`app/src/main/assets/filter_model.txt` 哪天不合格，这里先红，`assembleRelease` 之前必须过。

**为什么要有这一份测试（读者必须懂，否则会被当成冗余删掉）**：`score` 是 sigmoid，上界就是 1.0（`z` 够大时 `exp(-z)` 下溢，`score` 会**恰好**等于 1.0，但永远够不到 1.01），而随包阈值是 `1.01` ⇒ `blocked()` 恒为 false ⇒「零误杀」这条断言**天然为真、永远不会红**。一条不会红的断言等于没有断言。所以这个门有三件，缺一不可：① 出厂关闭（阈值不可达、文件够小、特征表非空）；② 零误杀（三份正语料逐条不拦）；③ **负向对照**（把阈值压到 `0.0`，同一批名单必须**全部**变红）。第③件证明的是"链路是活的"——模型真被读进来了、`blocked()` 真在按阈值判；第③件**不**证明选择性，选择性的证据在 T2 的单测（阈值 0.8 时《总裁与和离》变 BLOCK）和 T5 回测报告的阈值曲线里。

**证据源必须与 `RedLineWordCollateralTest` 读同一批东西**（同一个 `assets` 定位、同一份先复制再打开的片库副本、同两个片单 csv、同一张简介总表，
**计数口径等价** = 879 / 1501 / 1140）。helper 允许是精简件（本门只按题名打分，库行不必带 `description`），但**计数的地方必须同源**——
两份尺子不同的话，片库一重打这里就"规模没变但内容全变"，零误杀会变成假绿。

- [ ] **Step 1: 写闸门测试**

```kotlin
package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/**
 * 随包模型的出包门，三件缺一不可：出厂关闭、零误杀、以及「零误杀不是空转」。
 * 最后那件是本页最容易被删掉的一条测试——出厂阈值 1.01 落在 score 的上界之外（sigmoid 最高到 1.0，
 * 就是够不着 1.01），所以「谁都拦不住」这句断言**天生为真**。把它压到 0.0 还能全红，才说明链路是活的。
 *
 * 三份正语料与 RedLineWordCollateralTest 读的是同一批东西：同一份 assets、同样先复制副本再开库、
 * 同两个片单 csv、同一张简介总表，计数口径等价（879 / 1501 / 1140 与那张表当前一致）。
 * helper 本身是有意的精简件，不是逐行同形：本门只按题名打分，所以库行只取 title + 两个状态列，
 * 不像那边多带 description；简介总表多了一道空标题过滤，今天不影响计数（表里没有空题名行）。
 * 语料换源、行数悄悄变化会让这里红；纯改写 helper 的内部形状不会。
 *
 * 一句诚实话：本门只证明「阶段二关闭 + 链路活着」，**不**证明模型本身不误杀——
 * 回测报告 0.50–0.99 没有任何一档误杀为 0（见 evidence/…/rulings.md §1–§2），
 * 所以哪天有人把 `block_threshold` 改成可达值，这条门必须红，而不是放它过。
 */
class FilterModelShippedTest {

    private val assets by lazy {
        val dir = listOf("src/main/assets", "app/src/main/assets")
            .map { File(it) }
            .firstOrNull { it.isDirectory }
            ?: error("找不到 assets 目录，测试须从 app 模块根跑")
        dir
    }

    private val modelFile = File(assets, FilterModel.ASSET)

    /** 每次现读，不缓存：T5 重训完立刻就能验，不留"跑过旧模型"的绿 */
    private fun shipped(): FilterModel = FilterModel.parse(modelFile.readText(Charsets.UTF_8))

    private data class Row(val title: String, val active: Boolean)

    /** 副本打开：只读直开 assets/redtv.db 会长出 -wal/-shm 被打进 APK（已踩五次） */
    private fun library(): List<Row> {
        val copy = File.createTempFile("redtv-shipped", ".db").apply { deleteOnExit() }
        File(assets, "redtv.db").copyTo(copy, overwrite = true)
        val url = "jdbc:sqlite:" + copy.path.replace('\\', '/')
        return DriverManager.getConnection(url).use { c ->
            c.prepareStatement("SELECT title, deleted, status FROM tb_video").use { ps ->
                ps.executeQuery().let { rs ->
                    buildList {
                        while (rs.next()) {
                            add(Row(rs.getString(1) ?: "", rs.getInt(2) == 0 && rs.getInt(3) == 1))
                        }
                    }
                }
            }
        }
    }

    private fun doulistTitles(): List<String> = listOf(
        "douban_doulist_2800791.csv", "douban_doulist_108592425.csv"
    ).flatMap { name ->
        File(assets, name).readLines().drop(1).filter { it.isNotBlank() }
            .mapNotNull { line -> DoubanDoulist.parseRow(line).firstOrNull()?.takeIf { it.isNotBlank() } }
    }

    private fun synopsisTitles(): List<String> =
        File(assets, "douban_synopsis.tsv").readLines().filter { it.isNotBlank() }
            .map { line -> val t = line.indexOf('\t'); if (t <= 0) line.trim() else line.substring(0, t) }
            .filter { it.isNotBlank() }

    /** 三份「都该留着」的语料拼成的名单，不去重（口径与 RedLineWordCollateralTest 一致：行数就是那些数） */
    private fun positiveTitles(): List<String> =
        library().filter { it.active }.map { it.title } + doulistTitles() + synopsisTitles()

    @Test
    fun `随包模型出厂即关闭，体积与特征表都达标`() {
        assertTrue("没有随包模型：先跑 bash ./gradlew --offline :tools:trainer:train", modelFile.isFile)
        val m = shipped()
        assertEquals("出厂阈值必须是不可达的那一个", FilterModel.DISABLED_THRESHOLD, m.blockThreshold, 1e-9)
        assertFalse("阶段二不许随包开启", m.blockingEnabled)
        assertTrue("特征表为空＝模型没长出来", m.weights.isNotEmpty())
        assertTrue("特征表超出 max_features=1500：${m.weights.size}", m.weights.size <= 1500)
        assertTrue("模型 ${modelFile.length()} B 超过 131072 B 上限", modelFile.length() <= 131072L)
    }

    @Test
    fun `三份正语料的规模没有悄悄变化`() {
        assertEquals("预置片库活条目", 879, library().count { it.active })
        assertEquals("豆瓣双片单片名行", 1501, doulistTitles().size)
        assertEquals("简介总表行", 1140, synopsisTitles().size)
    }

    @Test
    fun `随包模型对三份正语料零误杀`() {
        val m = shipped()
        val titles = positiveTitles()
        val killed = titles.filter { m.blocked(it) }.distinct()
        assertEquals("以下该留的条目被随包模型判成拦停：$killed", 0, killed.size)
    }

    /**
     * 上一条的空转守卫：阈值压到可达，同一批名单必须**全红**。
     * 全红这件事本身是算术——`score` 是 sigmoid，下界就是 0.0（`z` 够负时 `exp(-z)` 上溢成 `+Infinity`），
     * 与 0.0 比永远成立，与权重正负、模型好坏无关。所以这条证明的是 `blocked()` 真的在按阈值判（含那层由阈值派生的开关），
     * **不**证明模型对这批名单有任何分辨力；分辨力的问题在 §1–§2 里已经交出去待裁。
     */
    @Test
    fun `负向对照：阈值压到可达，同一批名单必须全部变红`() {
        val live = shipped().copy(blockThreshold = 0.0)
        assertTrue(live.blockingEnabled)
        val titles = positiveTitles()
        assertEquals(
            "这条对不上就说明 blocked() 根本没在按阈值判——上一条的零误杀是假绿",
            titles.size, titles.count { live.blocked(it) }
        )
    }

    /**
     * 训练侧与推理侧必须活在同一个特征域里。键不是 2~4 字，或者键过一遍 normTitle 会变样
     * （繁简、大小写、标点没归一），推理侧就永远命中不了它——这种模型装上去是"看着有、其实空转"。
     */
    @Test
    fun `模型里每个特征都是推理侧产得出的归一片段`() {
        val bad = shipped().weights.keys.filter {
            it.length !in 2..4 || VideoNormalizer.normTitle(it) != it || FilterFeatures.of(it).isEmpty()
        }
        assertEquals("训练与推理的特征口径漂移了：$bad", emptyList<String>(), bad)
    }

    /**
     * assets 卫生：`-wal/-shm/-journal` 一旦被直开读库长出来就会打进 APK。
     * 计划正文（2026-10-13）写这条时它是红的——assets 里既存 `redtv.db-wal`(0 B) 与 `redtv.db-shm`(32768 B)，
     * 不是本计划造的。**用户已明确授权删除**，开工前已删掉，所以今天应当直接绿。
     * 不许为了转绿放宽本条；若它变红，先查是谁直开了 assets 库（只许复制副本再开）。
     */
    @Test
    fun `assets 目录不许有 sqlite 残留文件`() {
        val strays = assets.listFiles().orEmpty()
            .filter { it.name.contains(".db-") }
            .map { "${it.name} (${it.length()} B)" }
            .sorted()
        assertEquals("这些文件会被打进 APK：$strays", emptyList<String>(), strays)
    }
}
```

- [ ] **Step 2: 跑到失败**

Run: `bash ./gradlew --offline :app:testDebugUnitTest --tests "*FilterModelShippedTest*"`
Expected: 6 条里 **5 条红**（都栽在 `FileNotFoundException …/filter_model.txt`，`没有随包模型` 那句消息要在），第 2 条「规模没有悄悄变化」应当**直接绿**——它测的是既有证据源，跟本 Task 无关，绿了才说明尺子没写错；绿不了说明 `879/1501/1140` 三个数与片库现状不符，先停下核对再往下走。

> 若 T5 已经产出模型文件（正常顺序就是 T5 → T6），Step 2 只会剩「残留文件」那条红。这种情况下**必须**用 Step 4 的变异验证替代 Step 2 的失败观察，否则这五条绿是白来的。

- [ ] **Step 3: 补掉真正缺的东西**

本 Task 不写生产代码。除了残留文件那条，其余五条靠 T2 + T5 就已经绿；跑：
Run: `bash ./gradlew --offline :app:testDebugUnitTest --tests "*FilterModelShippedTest*"`
Expected: 前 5 条绿、`assets 目录不许有 sqlite 残留文件` 仍红。

- [ ] **Step 4: 变异验证（本 Task 的核心步骤，不许跳）**

逐个变异跑一遍，每个变异都必须让**至少一条**断言变红，然后**立刻改回原样**（变异只改工作区，绝不提交）：

| 变异 | 期望变红的断言 |
|---|---|
| 把 `assets/filter_model.txt` 头部 `block_threshold=1.01` 改成 `0.5` | `随包模型出厂即关闭…` + `…零误杀` |
| 把权重段整段删空（只留头部） | `随包模型出厂即关闭…`（特征表为空） |
| 把某个键改成 5 字（如 `总裁上上行`） | `模型里每个特征都是推理侧产得出的归一片段` |
| 把 `FilterModel.blocked()` 临时改成 `false = true`（常量返回 false） | `负向对照：阈值压到可达…` |
| 把某片单 csv 删一行 | `三份正语料的规模没有悄悄变化` |

Expected: 五连变异五连红。任何一次"改了没红"就是这条闸门是纸糊的，停下修断言，不要修代码让它过。

- [ ] **Step 5: 残留文件——停下，请用户授权**

```bash
ls -l app/src/main/assets/ | grep '\.db-'
```
现状（2026-10-13 实测）：`redtv.db-wal` 0 B、`redtv.db-shm` 32768 B，都不是本计划造的。**我不擅自删**：向用户报这两枚文件与「会被打进下一个 APK」的后果，得到点头后一次性删除并复跑本条转绿；用户不放行就把这条红留在报告里，本 Task 不提交。

- [ ] **Step 6: 提交（仅在 Step 5 处置完之后）**

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local add \
  app/src/test/java/com/redtv/tv/core/spider/FilterModelShippedTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "test(mod1): 随包模型出包门（出厂关闭/零误杀/负向对照/特征口径/assets 卫生）"
```

---

### Task 7: 阶段一接线 —— 复查页按「疑似非红」排序 + 角标

**Files:**
- Create: `app/src/main/java/com/redtv/tv/core/spider/FilterModelSource.kt`
- Modify: `app/src/main/java/com/redtv/tv/core/spider/FilterModel.kt`（加 `UNSCORED` 与 `suspectOf`，不动已有成员）
- Modify: `app/src/main/java/com/redtv/tv/core/data/Dtos.kt:96`（`ReviewItemDto` 两个新字段 + 默认值）
- Modify: `app/src/main/java/com/redtv/tv/core/data/LocalRepository.kt:252`（取一次模型）与 `:288`（`toReviewDto` 接模型）
- Modify: `app/src/main/java/com/redtv/tv/feature/settings/ReviewViewModel.kt:47`（双键排序）
- Modify: `app/src/main/java/com/redtv/tv/feature/settings/ReviewScreen.kt:104`（角标一行）+ `:170` 附近（`suspectBadge`）
- Test: `app/src/test/java/com/redtv/tv/core/spider/FilterSuspectTest.kt`（新建 3 条）
- Test: `app/src/test/java/com/redtv/tv/feature/settings/ReviewSuspectBadgeTest.kt`（新建 4 条）
- Test: `app/src/test/java/com/redtv/tv/feature/settings/ReviewViewModelTest.kt`（**追加** 2 条，既有断言一条都不改）

**Interfaces:**
- Consumes: `FilterModel`（T2）、`FilterModel.score/topReason/EMPTY/ASSET`、既有 `SynopsisGate` 的懒加载形状
- Produces:
  - `FilterModel.Companion.UNSCORED: Double`（值 `-1.0`，含义「没算」）
  - `FilterModel.suspectOf(title: String): Pair<Double, String>`（`score to topReason`；空模型 → `UNSCORED to ""`）
  - `object FilterModelSource { fun model(context: Context): FilterModel }`
  - `ReviewItemDto.notRedScore: Double`（默认 `FilterModel.UNSCORED`，即 `-1.0`）、`ReviewItemDto.notRedReason: String`（默认 `""`）
  - `internal fun suspectBadge(item: ReviewItemDto): String?`（`ReviewScreen.kt` 内，与 `evidenceText` 同级）

**为什么 `-1` 而不是 `0.5`**：空模型（没装、读坏）时 `score()` 恒为 `0.5`，如果直接把它当分数下发，复查页每一行都会挂上「疑似非红 50%」——那是把"没算"演成"算了、算得很像红"，等于给用户一屏假证据。`UNSCORED = -1.0` 让"没算"在排序里自然落底、在角标上直接不显示，**空模型时这一页的行为与今天逐条一致**，这条是可断言的。

- [ ] **Step 1: 写失败的测试（算分侧）**

```kotlin
package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段一只问两件事：这一条**像不像非红**、以及**像在哪一个字**。
 * 关键口径：「没算」与「算了、很像红」必须能分开——空模型返回 UNSCORED，不返回中性的 0.5。
 */
class FilterSuspectTest {

    private val model = FilterModel(
        weights = mapOf("总裁" to 1.8342, "和离" to 1.7011),
        blockThreshold = FilterModel.DISABLED_THRESHOLD
    )

    @Test
    fun `命中特征时给分数与权重最高的那片`() {
        val (score, reason) = model.suspectOf("总裁与公主的和离大戏")
        assertTrue("命中特征就该高于中性值", score > 0.5)
        assertEquals("总裁", reason)
    }

    @Test
    fun `一个特征都没命中时是零点五与空理由`() {
        val (score, reason) = model.suspectOf("亮剑")
        assertEquals(0.5, score, 1e-9)
        assertEquals("", reason)
    }

    @Test
    fun `空模型是没算过，不是打了对半分`() {
        val (score, reason) = FilterModel.EMPTY.suspectOf("总裁与和离")
        assertEquals(FilterModel.UNSCORED, score, 1e-9)
        assertEquals("", reason)
    }
}
```

- [ ] **Step 2: 写失败的测试（角标侧）**

```kotlin
package com.redtv.tv.feature.settings

import com.redtv.tv.core.data.ReviewItemDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 角标是纯函数：输入只有 DTO 的两个新字段，所以不需要模型、不需要 Android 上下文，
 * 页面上那一行字长什么样在这里就钉死了。
 */
class ReviewSuspectBadgeTest {

    @Test
    fun `没打分时不出角标`() {
        assertNull(suspectBadge(ReviewItemDto(videoId = 1, title = "亮剑")))
    }

    @Test
    fun `打了对半分但没命中任何特征时也不出角标`() {
        assertNull(suspectBadge(ReviewItemDto(videoId = 1, title = "亮剑", notRedScore = 0.5, notRedReason = "")))
    }

    @Test
    fun `命中特征时角标写清分数与原因`() {
        val item = ReviewItemDto(videoId = 1, title = "总裁的替身新娘", notRedScore = 0.78, notRedReason = "总裁")
        assertEquals("疑似非红 78% · 题名里的「总裁」", suspectBadge(item))
    }

    @Test
    fun `分数取整并钳在 0 到 100 之间`() {
        assertEquals(
            "疑似非红 100% · 题名里的「和离」",
            suspectBadge(ReviewItemDto(notRedScore = 0.99999, notRedReason = "和离"))
        )
        assertEquals(
            "疑似非红 0% · 题名里的「特战」",
            suspectBadge(ReviewItemDto(notRedScore = 0.001, notRedReason = "特战"))
        )
    }
}
```

- [ ] **Step 3: 跑到失败**

Run: `bash ./gradlew --offline :app:testDebugUnitTest --tests "*FilterSuspectTest*" --tests "*ReviewSuspectBadgeTest*"`
Expected: 编译失败，`Unresolved reference: suspectOf` / `UNSCORED` / `notRedScore` / `suspectBadge`。

- [ ] **Step 4: 实现算分侧（FilterModel 只加不改）**

`FilterModel` 的 `companion object` 里加一行（放在 `EMPTY` 上面）：

```kotlin
        /** 「没算」：模型没装/读坏时下发的值。用 -1 不用 0.5，别让空模型演成"算了一半像红" */
        const val UNSCORED = -1.0
```

类体内加（紧跟 `topReason`）：

```kotlin
    /**
     * 阶段一（只标不拒）用：返回「非红置信度」与「题名里最像非红的那一片」。
     * 空模型返回 [UNSCORED]——排序时自然落底，页面不挂角标，这一页就等于今天。
     */
    fun suspectOf(title: String): Pair<Double, String> =
        if (weights.isEmpty()) UNSCORED to "" else score(title) to (topReason(title) ?: "")
```

- [ ] **Step 5: 实现读取口（模型这条线上唯一 import Android 的那份）**

```kotlin
package com.redtv.tv.core.spider

import android.content.Context
import android.util.Log

/**
 * 随包模型的唯一读取口：读一次常驻内存，读不到/读坏就当没装（[FilterModel.EMPTY]），
 * 于是复查页退化成今天的样子。形状照 [SynopsisGate]——同样只读 assets、同样"读不到就退回旧行为"。
 *
 * **`:tools:trainer` 白名单四件（`VideoNormalizer`/`FilterFeatures`/`FilterModel`/trainer 整包）里，
 * 模型这条线上只有它 import Android**：include 列表没有它，谁把它加进去，JVM 编译当场炸——这是故意的，不是缺配置。
 * （本句只约束白名单那几件；`core/spider/` 另有七件与模型无关的文件也 import Android，不在其列。）
 */
object FilterModelSource {

    private const val TAG = "FilterModelSource"

    @Volatile
    private var cached: FilterModel? = null

    /** 复查页进页调一次、采集入库口逐条目调；首次触发读 asset，之后是一次易失读 */
    fun model(context: Context): FilterModel =
        cached ?: synchronized(this) { cached ?: load(context).also { cached = it } }

    private fun load(context: Context): FilterModel =
        runCatching {
            val text = context.assets.open(FilterModel.ASSET).bufferedReader().use { it.readText() }
            FilterModel.parse(text).also {
                Log.i(TAG, "过滤模型就位：特征 ${it.weights.size} 条，阈值 ${it.blockThreshold}")
            }
        }.onFailure { Log.e(TAG, "过滤模型读不到或读坏了，按未安装处理（复查页排序退化为今天）", it) }
            .getOrDefault(FilterModel.EMPTY)
}
```

- [ ] **Step 6: 接线 DTO 与 Repository**

`Dtos.kt:96` 的 `ReviewItemDto` 加两个带默认值的字段（默认值保证既有构造点一处都不用改）。「没算」直接复用 `FilterModel.UNSCORED`，不再造第二个同义常量——`Dtos.kt` 本来就引着 `core.spider` 里的 `VideoNormalizer`，但 Kotlin 的 import 按符号逐个生效、引了同包的 `VideoNormalizer` 不等于带上 `FilterModel`，**所以要另起一行 `import com.redtv.tv.core.spider.FilterModel`**，漏了直接编不过。整份改完头部与字段长这样：

```kotlin
package com.redtv.tv.core.data

import com.redtv.tv.core.spider.FilterModel
import com.redtv.tv.core.spider.VideoNormalizer

data class ReviewItemDto(
    val videoId: Long = 0,
    val title: String = "",
    val year: String = "",
    val synopsis: String = "",
    val category: String = "",
    val sourceName: String = "",
    val lineCount: Int = 0,
    val episodeCount: Int = 0,
    val collectedAt: Long = 0,
    val doubanListed: Boolean = false,
    val synopsisListed: Boolean = false,
    /** 模型给出的「非红置信度」，0~1；FilterModel.UNSCORED＝模型没装或读坏了 */
    val notRedScore: Double = FilterModel.UNSCORED,
    /** 题名里最像非红的那一片，空串＝一个特征都没命中 */
    val notRedReason: String = ""
) {
    /** 页面上要标红的三种情形：豆瓣两份证据都查不到这个名字，或者题名长得反常 */
    val needsAttention: Boolean get() = titleTooLong || (!doubanListed && !synopsisListed)

    /** 题名长得不像剧名（归一后 ≥12 字）：第三条独立线索，只标红不拒收。由题名自己算出，不留给调用方忘了传 */
    val titleTooLong: Boolean get() = VideoNormalizer.isLongTitle(title)
}
```

（`needsAttention` / `titleTooLong` 与它们上面的注释都原样保留；`ReviewItemDto` 的 KDoc 里补一句「notRedScore 是模型分，不是豆瓣证据」，免得被读成第三份证据。）

`LocalRepository.getReviewQueue`（`:252`）取一次模型再下发，`toReviewDto`（`:288`）加参数：

```kotlin
            val since = reviewSinceMs()
            val rows = db.videoDao().getReviewRows(since, limit + 1)
            val model = FilterModelSource.model(context)
            ReviewQueueDto(
                items = rows.take(limit).map { it.toReviewDto(model) },
                sinceMs = since,
                truncated = rows.size > limit
            )
```

```kotlin
    private suspend fun ReviewRow.toReviewDto(model: FilterModel): ReviewItemDto {
        val (score, reason) = model.suspectOf(title)
        return ReviewItemDto(
            videoId = id,
            title = title,
            year = year.orEmpty(),
            synopsis = synopsis.orEmpty(),
            category = category.orEmpty(),
            sourceName = sourceName.orEmpty(),
            lineCount = lineCount,
            episodeCount = episodeCount,
            collectedAt = createTime,
            doubanListed = DoubanDoulist.listed(context, title, year),
            synopsisListed = SynopsisGate.listed(context, title),
            notRedScore = score,
            notRedReason = reason
        )
    }
```

- [ ] **Step 7: 排序与角标**

`ReviewViewModel.kt:47`，把单键换成双键（注释里那句"要盯的置顶"要跟着改口径，别留一句谎话）：

```kotlin
            // 模型说最像非红的置顶，其次才是豆瓣双证据缺失/题名反常的那几条。
            // sortedWith 是稳定排序：分数相同（含空模型时的全部 -1）仍是入库时间倒序，等于今天。
            val items = queue.items.sortedWith(
                compareByDescending<ReviewItemDto> { it.notRedScore }.thenByDescending { it.needsAttention }
            )
```

`ReviewScreen.kt` 的 `ReviewCard` 里，在 `evidenceText(item)` 那个 `Text` **前面**插一段（颜色沿用本页既有的 `primary`，不引入第二种红）：

```kotlin
            suspectBadge(item)?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
```

同文件、`evidenceText` 旁边加纯函数：

```kotlin
/**
 * 「疑似非红」角标：只在**模型算过**且**命中了至少一个特征**时出现。
 * 没命中就不挂——一屏 50% 的角标等于没有角标，只会让人以为模型在瞎说。
 */
internal fun suspectBadge(item: ReviewItemDto): String? {
    if (item.notRedScore < 0.0 || item.notRedReason.isEmpty()) return null
    val pct = (item.notRedScore * 100).roundToInt().coerceIn(0, 100)
    return "疑似非红 $pct% · 题名里的「${item.notRedReason}」"
}
```

（`import kotlin.math.roundToInt` 需要补进 `ReviewScreen.kt`。）

- [ ] **Step 8: 追加两条 VM 测试（既有一条都不改）**

```kotlin
    /** 空模型时全批都是 UNSCORED（-1），主键相同 → 顺序必须与今天逐条一致，这条是"零可见变化"的证据 */
    @Test
    fun `模型没打分时顺序与今天一致`() = runTest(testDispatcher) {
        stubQueue(listed, suspect)

        val vm = ReviewViewModel(repo)
        advanceUntilIdle()

        assertEquals(listOf(11L, 12L), vm.uiState.value.items.map { it.videoId })
    }

    /** 阶段一的排序主键是模型分数：豆瓣证据齐全但被模型判定高非红的那条，要顶到标红条目前面 */
    @Test
    fun `模型分数高的排在最前`() = runTest(testDispatcher) {
        val suspectByModel = listed.copy(notRedScore = 0.91, notRedReason = "总裁")
        stubQueue(suspect, suspectByModel)

        val vm = ReviewViewModel(repo)
        advanceUntilIdle()

        assertEquals(listOf(12L, 11L), vm.uiState.value.items.map { it.videoId })
    }
```

Run: `bash ./gradlew --offline :app:testDebugUnitTest --tests "*ReviewViewModelTest*" --tests "*ReviewSuspectBadgeTest*" --tests "*FilterSuspectTest*"`
Expected: 全绿。两条新测试各守一个键，谁都不能省：
- `模型没打分时顺序与今天一致`（主键全是 `-1` ⇒ 必须退回 `needsAttention` 序，`suspect`(11) 在前）守**次键**：把 `thenByDescending { it.needsAttention }` 删掉→ 稳定排序保持入参序 `[12, 11]`→ 本条红。
- `模型分数高的排在最前`（豆瓣证据齐全但模型分 0.91 的那条顶到最前）守**主键**：把 `compareByDescending { it.notRedScore }` 删掉只留次键 → `[11, 12]` → 本条红。

改完必须**手工跑一遍这两个变异**（改一版、跑一次、还原），确认各自真的会红；两条都绿的排序代码不算写完。既有测试的断言一个字都不许动——`进复查页读到的就是上次游标之后的新增` 断言的 `[11L, 12L]` 在新双键下仍然成立（两条都是 `-1`）。

- [ ] **Step 9: 全量回归**

Run: `bash ./gradlew --offline :app:testDebugUnitTest`
Expected: 全绿（新增 3 份测试文件 + 2 条追加，既有断言零修改）。

- [ ] **Step 10: 提交**

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local add \
  app/src/main/java/com/redtv/tv/core/spider/FilterModelSource.kt \
  app/src/main/java/com/redtv/tv/core/spider/FilterModel.kt \
  app/src/main/java/com/redtv/tv/core/data/Dtos.kt \
  app/src/main/java/com/redtv/tv/core/data/LocalRepository.kt \
  app/src/main/java/com/redtv/tv/feature/settings/ReviewViewModel.kt \
  app/src/main/java/com/redtv/tv/feature/settings/ReviewScreen.kt \
  app/src/test/java/com/redtv/tv/core/spider/FilterSuspectTest.kt \
  app/src/test/java/com/redtv/tv/feature/settings/ReviewSuspectBadgeTest.kt \
  app/src/test/java/com/redtv/tv/feature/settings/ReviewViewModelTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1): 阶段一接线——复查页按疑似非红排序并挂可解释角标（空模型时行为不变）"
```

---

### Task 8: 拦停分区的 SQL —— 分区、放行、游标护栏 + 离线验真

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/data/local/Daos.kt`
  - `:235`（`getReviewRows` 的 `WHERE v.deleted = 0 AND v.create_time > :sinceMs`）加 `AND v.status = 1`
  - `:241`（`maxActiveCreateTime`）与 `:245`（`countReviewRows`）的 `WHERE deleted = 0` 加 `AND status = 1`
  - `:166`（`getActiveForDedup`）加 `AND status = 1`——阶段二的硬前提
  - `:246` 之后（`VideoDao` 收尾前）新增 `getBlockedRows` / `countBlockedRows` / `releaseBlocked`
  - `:55` 的 `ReviewRow` 旁边新增 `BlockedRow`
- Modify: `app/src/main/java/com/redtv/tv/core/data/Dtos.kt`（新增 `BlockedItemDto` / `BlockedPageDto`）
- Modify: `app/src/main/java/com/redtv/tv/core/data/LocalRepository.kt`（`getBlockedPage` / `releaseBlocked`）
- Test: `app/src/test/java/com/redtv/tv/core/data/local/BlockedRowsSqlTest.kt`

**Interfaces:**
- Consumes: `tb_video`（`status` / `deleted` 都是 NOT NULL INTEGER，语义见下）、`tb_play_line.deleted`
- Produces:
  - `data class BlockedRow(@ColumnInfo("video_id") id: Long, title: String, year: String?, createTime: Long, lineCount: Int)`
  - `suspend fun VideoDao.getBlockedRows(limit: Int): List<BlockedRow>`、`countBlockedRows(): Int`、`releaseBlocked(id: Long, now: Long): Int`
  - `data class BlockedItemDto(videoId: Long = 0, title: String = "", year: String = "", lineCount: Int = 0, collectedAt: Long = 0)`
  - `data class BlockedPageDto(items: List<BlockedItemDto> = emptyList(), total: Int = 0)`（`total` 是拦停总数，页脚那句「共 N 条，这里显示 M 条」靠它，口径与 Task 10 Step 5 的文案一致）
  - `suspend fun LocalRepository.getBlockedPage(limit: Int = BLOCKED_PAGE_LIMIT): Result<BlockedPageDto>`、`suspend fun LocalRepository.releaseBlocked(videoId: Long): Result<Unit>`
  - `LocalRepository` 的 `companion object` 加 `private const val BLOCKED_PAGE_LIMIT = 50`

**拦停形态为什么是 `status = 0 AND deleted = 0`**（三条既有口径，全部当场读码确认过，不是推理）：

| 口径 | 出处 | 后果 |
|---|---|---|
| 目录 / 详情 / 计数读路径一律 `status = 1 AND deleted = 0` | `Daos.kt:120 / 126 / 133 / 136 / 143` | 拦停行天然不露出，**不用加列、不用迁移** |
| 线路统计子查询只看 `l.deleted = 0` | `Daos.kt:119 / 125 / 132 / 155`，复查队列 `:231` | 拦停行照写线路 ⇒ **放行即能播**（Step 4 实测，不许靠这句话） |
| `findDedupCandidates`（`:160`）不带 status 过滤、`getAllDedupKeys`（`:163`）只过 `deleted = 0` | 同文件 | 拦停行的 `dedup_key` 天然拒回采，**这正是要的** |

今天实测：`SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 0` = **0 行** ⇒ 这块语义是空闲的，`status=0` 只可能来自墓碑（`deleted=1, status=0`，`markTombstone:170`），拦停行与墓碑的区分只看 `deleted`。

**`getActiveForDedup` 必须加 `status = 1`（护栏，今天它是 no-op）**：判重合并的 `pickKeeper` 就在这个池子里选保留方。不加过滤，一条拦停行可能被选中当 keeper，把它那条**用户已经点过头**的重复行 `markTombstone` 掉——人已批准的条目就此静默合进一个不露出的壳里。加了之后拦停行不进池。反过来 `getAllDedupKeys` **绝对不许加**：那是"拒回采"名单，把拦停行摘出去等于允许源站把它重新采回来，阶段二就变成了永动机。

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.redtv.tv.core.data.local

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/**
 * 拦停分区的 SQL 验真：跑在**预置片库副本**上。
 * 为什么不用 androidTest：护片库是硬约束（禁跑 connectedAndroidTest，见记忆）；
 * 为什么不用 node 脚本：用户永久禁止新建任何脚本文件。所以用已在 classpath 上的 sqlite-jdbc。
 *
 * Room 的 @Query 里带命名参数，JVM 侧执行不了，这里跑同一语义的手写版；
 * 每条都配一句「Daos.kt 源码里必须原样出现这段谓词」的守卫——两份 SQL 一旦漂移，守卫先红。
 *
 * 每条测试各拿一份副本（JUnit4 每个方法一个新实例，`conn` 跟着实例走），所以探针互不污染，
 * `出厂预置库里没有任何拦停行` 才不会被别针测试插的探针假红。
 */
class BlockedRowsSqlTest {

    private val assets by lazy {
        val dir = listOf("src/main/assets", "app/src/main/assets")
            .map { File(it) }
            .firstOrNull { it.isDirectory } ?: error("找不到 assets 目录，测试须从 app 模块根跑")
        dir
    }

    private val daoSource by lazy {
        listOf("src/main/java/com/redtv/tv/core/data/local/Daos.kt",
            "app/src/main/java/com/redtv/tv/core/data/local/Daos.kt")
            .map { File(it) }.firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 Daos.kt，守卫失效")
    }

    /**
     * 副本连接：第一次用时打开、@After 关掉。
     * 关它不是为了好看——Windows 上连接没关，deleteOnExit 就删不掉那个 15 MB 临时文件。
     */
    private var conn: java.sql.Connection? = null

    private val db: java.sql.Connection
        get() = conn ?: run {
            val copy = File.createTempFile("redtv-blocked", ".db").apply { deleteOnExit() }
            File(assets, "redtv.db").copyTo(copy, overwrite = true)
            DriverManager.getConnection("jdbc:sqlite:" + copy.path.replace('\\', '/')).also { conn = it }
        }

    @After
    fun closeDb() {
        conn?.close()
        conn = null
    }

    /** 探针行一律 ASCII 题名，绝不与库内 1345 行撞 dedup_key */
    private fun insertProbe(tag: String, status: Int, deleted: Int, createTime: Long): Long {
        val title = "zz-probe-$tag"
        db.prepareStatement(
            "INSERT INTO tb_video (title, dedup_key, red_theme, status, create_time, update_time, deleted) " +
                "VALUES (?,?,?,?,?,?,?)"
        ).use { ps ->
            ps.setString(1, title); ps.setString(2, "$title|"); ps.setInt(3, 1)
            ps.setInt(4, status); ps.setLong(5, createTime); ps.setLong(6, createTime)
            ps.setInt(7, deleted); ps.executeUpdate()
        }
        db.prepareStatement("SELECT last_insert_rowid()").use { ps ->
            ps.executeQuery().let { r -> r.next(); return r.getLong(1) }
        }
    }

    private fun insertLine(videoId: Long, index: Int) {
        db.prepareStatement(
            "INSERT INTO tb_play_line (video_id, source_site_id, line_name, episode_index, episode_name, " +
                "play_url, weight, create_time, update_time, deleted) VALUES (?,?,?,?,?,?,?,?,?,?)"
        ).use { ps ->
            ps.setLong(1, videoId); ps.setLong(2, 1); ps.setString(3, "probe")
            ps.setInt(4, index); ps.setString(5, "第${index}集"); ps.setString(6, "https://probe/x.m3u8")
            ps.setInt(7, 0); ps.setLong(8, 0L); ps.setLong(9, 0L); ps.setInt(10, 0)
            ps.executeUpdate()
        }
    }

    private fun count(sql: String): Int = db.prepareStatement(sql).use { ps ->
        ps.executeQuery().let { r -> r.next(); r.getInt(1) }
    }

    private fun maxTime(sql: String): Long = db.prepareStatement(sql).use { ps ->
        ps.executeQuery().let { r -> r.next(); r.getLong(1) }
    }

    private fun idsOf(sql: String): List<Long> = db.prepareStatement(sql).use { ps ->
        ps.executeQuery().let { r -> buildList { while (r.next()) add(r.getLong(1)) } }
    }

    /** 探针时间放在 2100 年，稳超库内任何 create_time（预置库最新入库在 2026 年）：
     *  这样"谁最大""谁在游标之后"测的都是探针之间的先后，不会被存量行盖掉 */
    private val probeBase = 4_102_444_800_000L

    /** 复查队列的谓词（与 Daos.getReviewRows 同一段） */
    private fun reviewQueueIds(sinceMs: Long): List<Long> = db.prepareStatement(
        "SELECT v.id FROM tb_video v WHERE v.deleted = 0 AND v.status = 1 AND v.create_time > ?"
    ).use { ps ->
        ps.setLong(1, sinceMs)
        ps.executeQuery().let { r -> buildList { while (r.next()) add(r.getLong(1)) } }
    }

    @Test
    fun `出厂预置库里没有任何拦停行`() {
        assertEquals(
            "status=0 且 deleted=0 应当是空闲语义，一旦非空说明本计划的前提变了",
            0, count("SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 0")
        )
    }

    @Test
    fun `拦停行不进复查队列也不计数也不推游标`() {
        val blocked = insertProbe("q1", status = 0, deleted = 0, createTime = probeBase + 1_000)
        val alive = insertProbe("q2", status = 1, deleted = 0, createTime = probeBase)
        val since = probeBase - 1

        assertEquals("复查队列里应当只剩那条活探针", listOf(alive), reviewQueueIds(since))
        assertFalse("拦停行漏进了复查队列", blocked in reviewQueueIds(since))
        assertEquals(
            "待查计数与队列必须同口径（拦停行不算待查）",
            1, count("SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 1 AND create_time > $since")
        )
        // 两条一起读才见得出牙齿：拦停行时间更晚，去掉 status 护栏就会被它把游标推走
        assertEquals("带护栏的游标只认活条目", probeBase, maxTime("SELECT IFNULL(MAX(create_time),0) FROM tb_video WHERE deleted = 0 AND status = 1"))
        assertEquals(
            "对照：不带 status 护栏时游标被拦停行推到更晚，说明本 Task 加的那个条件真的有用",
            probeBase + 1_000, maxTime("SELECT IFNULL(MAX(create_time),0) FROM tb_video WHERE deleted = 0")
        )
    }

    @Test
    fun `拦停行仍在拒回采名单里`() {
        val blocked = insertProbe("d1", status = 0, deleted = 0, createTime = probeBase)
        val keys = db.prepareStatement("SELECT dedup_key FROM tb_video WHERE deleted = 0").use { ps ->
            ps.executeQuery().let { r -> buildList { while (r.next()) add(r.getString(1)) } }
        }
        assertTrue("dedup_key 名单不许过滤 status：$blocked", keys.contains("zz-probe-d1|"))

        // 判重合池（getActiveForDedup）必须排除拦停行；下面那句不过滤的对照证明"排除"来自护栏而不是探针没插进去
        val pool = idsOf("SELECT id FROM tb_video WHERE deleted = 0 AND status = 1")
        assertFalse("拦停行进了 pickKeeper 的池子，会把已批准的重复行静默合掉", blocked in pool)
        assertTrue("对照：探针确实入库了（不过滤 status 时它在池子里）", blocked in idsOf("SELECT id FROM tb_video WHERE deleted = 0"))
    }

    @Test
    fun `放行只改状态，线路一直都在`() {
        val blocked = insertProbe("r1", status = 0, deleted = 0, createTime = probeBase)
        insertLine(blocked, 1); insertLine(blocked, 2)
        assertEquals(2, count("SELECT COUNT(*) FROM tb_play_line WHERE video_id = $blocked AND deleted = 0"))
        assertFalse("放行前它不在复查队列里", blocked in reviewQueueIds(probeBase - 1))

        val changed = db.prepareStatement(
            "UPDATE tb_video SET status = 1, update_time = 7 WHERE id = ? AND deleted = 0 AND status = 0"
        ).use { ps -> ps.setLong(1, blocked); ps.executeUpdate() }
        assertEquals(1, changed)
        assertEquals(
            "放行 UPDATE 必须幂等：第二次改 0 行，不然重复点会把 update_time 反复刷新",
            0,
            db.prepareStatement(
                "UPDATE tb_video SET status = 1, update_time = 8 WHERE id = $blocked AND deleted = 0 AND status = 0"
            ).use { it.executeUpdate() }
        )

        assertTrue("放行后它回到复查队列", blocked in reviewQueueIds(probeBase - 1))
        assertEquals("放行后线路一条都没少", 2, count("SELECT COUNT(*) FROM tb_play_line WHERE video_id = $blocked AND deleted = 0"))
    }

    /** 漂移守卫：测试里的手写 SQL 与 Daos.kt 的 @Query 必须是同一段谓词，改一处就要在这里红 */
    @Test
    fun `Daos 源码里的谓词与本测试一致`() {
        assertTrue("getReviewRows 缺 status=1", daoSource.contains("WHERE v.deleted = 0 AND v.status = 1 AND v.create_time > :sinceMs"))
        assertTrue("countReviewRows 缺 status=1", daoSource.contains("SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 1 AND create_time > :sinceMs"))
        assertTrue("maxActiveCreateTime 缺 status=1", daoSource.contains("SELECT IFNULL(MAX(create_time), 0) FROM tb_video WHERE deleted = 0 AND status = 1"))
        assertTrue("getActiveForDedup 缺 status=1", daoSource.contains("SELECT id, title, year, description FROM tb_video WHERE deleted = 0 AND status = 1"))
        assertTrue("getAllDedupKeys 不许加 status 过滤", daoSource.contains("SELECT dedup_key FROM tb_video WHERE deleted = 0\""))
        assertTrue("拦停分区谓词漂移", daoSource.contains("WHERE v.deleted = 0 AND v.status = 0"))
        assertTrue("countBlockedRows 缺 status=0", daoSource.contains("SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 0"))
        assertTrue("放行 UPDATE 漂移", daoSource.contains("SET status = 1, update_time = :now WHERE id = :id AND deleted = 0 AND status = 0"))
    }
}
```

- [ ] **Step 2: 跑到失败**

Run: `bash ./gradlew --offline :app:testDebugUnitTest --tests "*BlockedRowsSqlTest*"`
Expected: `出厂预置库里没有任何拦停行` 绿（它测的是现状）；`Daos 源码里的谓词与本测试一致` 红在第一条（`getReviewRows 缺 status=1`）。

**四条探针这一步恒绿，这是设计如此、不是测试没牙**（2026-10-14 收工勘误，原判「拦停行必须被排除的两条断言会红」不成立）：探针跑的是本文件里手写的目标形态 SQL，从不调 `VideoDao`，所以 DAO 改没改它们一概看不见；生产与测试之间唯一的栓接是守卫那条 `daoSource.contains(...)`。探针有没有真的把拦停行注进去，由测试自己带的两处对照断言自证：`拦停行仍在拒回采名单里` 里那句「对照：探针确实入库了（不过滤 status 时它在池子里）」，和 `放行只改状态，线路一直都在` 开头那句「放行前它不在复查队列里」。

若 `出厂…` 也红，立刻停下：说明片库里有 status=0/deleted=0 的行，本计划前提失效，向用户报告而不是改断言。

- [ ] **Step 3: 写 DAO**

`Daos.kt` 的 `ReviewRow` 后加：

```kotlin
/** 拦停分区的一行：status=0 且未删，只给人看、不参与任何读路径 */
data class BlockedRow(
    @ColumnInfo(name = "video_id")
    val id: Long,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "year")
    val year: String?,
    @ColumnInfo(name = "createTime")
    val createTime: Long,
    @ColumnInfo(name = "line_count")
    val lineCount: Int
)
```

（`@ColumnInfo` 一律写 `name =`；照 `ReviewRow`（`:55` 起）的逐字形状写，Room 的列名对不上是运行期才炸，测试阶段拦不住。）

四处改动 + 三个新查询：

```kotlin
    /** 拦停分区的一页（拦停＝status=0 且未删；deleted=1 是墓碑，两族不混） */
    @Query("""SELECT v.id AS video_id, v.title, v.year, v.create_time AS createTime,
        IFNULL((SELECT COUNT(*) FROM tb_play_line l WHERE l.video_id = v.id AND l.deleted = 0), 0) AS line_count
        FROM tb_video v
        WHERE v.deleted = 0 AND v.status = 0
        ORDER BY v.create_time DESC LIMIT :limit""")
    suspend fun getBlockedRows(limit: Int): List<BlockedRow>

    /** 拦停总数：谓词必须与 getBlockedRows 同口径，否则页脚的总数和列出的那一页会互相打脸 */
    @Query("SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 0")
    suspend fun countBlockedRows(): Int

    /** 一键复活：只改状态。线路本来就没动，所以放行后立刻能播（T8 Step 1 实测过） */
    @Query("UPDATE tb_video SET status = 1, update_time = :now WHERE id = :id AND deleted = 0 AND status = 0")
    suspend fun releaseBlocked(id: Long, now: Long = System.currentTimeMillis()): Int
```

以及把 `getReviewRows` / `countReviewRows` / `maxActiveCreateTime` / `getActiveForDedup` 四条的 WHERE 按 Step 1 守卫里那几串**逐字**改掉（多一个空格少一个换行都会让守卫红，这是有意的）。

- [ ] **Step 4: 写 DTO 与 Repository**

```kotlin
/** 拦停分区的一行 */
data class BlockedItemDto(
    val videoId: Long = 0,
    val title: String = "",
    val year: String = "",
    val lineCount: Int = 0,
    val collectedAt: Long = 0
)

/** 拦停分区的一页：total 是拦停总数，页脚那句「共 N 条」靠它 */
data class BlockedPageDto(
    val items: List<BlockedItemDto> = emptyList(),
    val total: Int = 0
)
```

```kotlin
    /** 拦停分区（阶段二的账本）：出厂阈值不可达，今天这一页永远是空的 */
    suspend fun getBlockedPage(limit: Int = BLOCKED_PAGE_LIMIT): Result<BlockedPageDto> =
        ioResult("getBlockedPage") {
            val rows = db.videoDao().getBlockedRows(limit)
            BlockedPageDto(
                items = rows.map {
                    BlockedItemDto(
                        videoId = it.id, title = it.title, year = it.year.orEmpty(),
                        lineCount = it.lineCount, collectedAt = it.createTime
                    )
                },
                total = db.videoDao().countBlockedRows()
            )
        }

    /**
     * 放行：**不做二次确认**，与"清退"恰好相反。清退是删除类动作，用户原话要"守卫"；
     * 放行只是把一条不露出的条目放回片库，风险方向不同，加确认只会让人多点一次遥控器。
     */
    suspend fun releaseBlocked(videoId: Long): Result<Unit> = ioResult("releaseBlocked") {
        val changed = db.videoDao().releaseBlocked(videoId)
        Log.i(REVIEW_TAG, "放行 videoId=$videoId 影响 $changed 行")
        Unit
    }
```

- [ ] **Step 5: 跑到通过 + 变异验证**

Run: `bash ./gradlew --offline :app:testDebugUnitTest --tests "*BlockedRowsSqlTest*"`
Expected: 全绿。然后手工变异三次，每次都只看守卫测试红不红：（a）把 `getActiveForDedup` 的 `AND status = 1` 去掉 → 守卫红；（b）把 `getReviewRows` 的 `v.status = 1` 去掉 → 守卫红，**只有守卫红**（2026-10-14 收工勘误：原判「两条红（守卫 + 探针）」在这套架构下恒不成立，理由见 Step 2）；（c）把 `countBlockedRows` 的 `AND status = 0` 去掉 → 守卫红在第 7 条 `countBlockedRows 缺 status=0`。三条变异都只打中守卫，正说明本 Task 的变异面只覆盖「DAO 源码文本 vs 测试手写 SQL」这一层，不覆盖 Room 生成代码的运行层——运行层由 Task 11 的设备轮兜，别把它算进本 Task 的证明范围。每次改回来再跑一遍确认全绿，并用 md5 证明源文件确实复原。

Run: `bash ./gradlew --offline :app:testDebugUnitTest`
Expected: 全绿，既有测试零修改。

- [ ] **Step 6: 提交**

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local add \
  app/src/main/java/com/redtv/tv/core/data/local/Daos.kt \
  app/src/main/java/com/redtv/tv/core/data/Dtos.kt \
  app/src/main/java/com/redtv/tv/core/data/LocalRepository.kt \
  app/src/test/java/com/redtv/tv/core/data/local/BlockedRowsSqlTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1): 拦停分区与放行 SQL，判重合池加 status 护栏（离线副本验真）"
```

---

### Task 9: 采集入库口的拦停闸门（代码就位、出厂关闭）

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt`
  - `companion object` 加 `BLOCK_QUOTA_PER_ROUND` 与 `decideStatus`
  - 类内加实例字段 `private var blockedSoFar = 0`
  - 插入分支 `:349-350`（`status = 1`）改为由 `decideStatus` 决定，并在 `videoId > 0` 之后补一条拦停日志
  - `data class CollectResult`（`:590`）加 `blocked: Int = 0`
  - 返回 `CollectResult` 的那几处把 `blocked = blockedSoFar` 带上
- Modify: `app/src/main/java/com/redtv/tv/core/spider/CollectWorker.kt:138`（`outputData()` 带 `blocked`）
- Test: `app/src/test/java/com/redtv/tv/core/spider/CollectorFilterGateTest.kt`

**Interfaces:**
- Consumes: `FilterModel.decide(title, blockedSoFar, quotaPerRound): FilterDecision`（T2）、`FilterModelSource.model(context)`（T7）
- Produces:
  - `CollectorService.Companion.BLOCK_QUOTA_PER_ROUND: Int`（值 `200`）
  - `internal fun CollectorService.decideStatus(title: String, model: FilterModel, blockedSoFar: Int, quota: Int = BLOCK_QUOTA_PER_ROUND): Pair<Int, Int>`（返回 `status to 新的拦停计数`）
  - `CollectResult.blocked: Int`（默认 0）

**配额的真实口径必须写清**：`blockedSoFar` 是 `CollectorService` 的**实例字段**，而 COL-10A 的分段续跑每段都新建实例（`CollectWorker.kt:33`、`DataInitializer.kt:117`、`TargetBackfillService.kt:29`）。所以 `BLOCK_QUOTA_PER_ROUND = 200` 实际是「**每段 200**」，一轮长跑会按段数放大。这不是 bug——配额防的是"模型文件坏了 → 静默把片库长片能力清零"，按段限同样兜得住，而且改成就地持久化要动 DataStore、超出本 Task。但**注释与回测报告都得按"每段"写**，谁写成"每轮"就是留了一句谎话。

- [ ] **Step 1: 写失败的测试**

```kotlin
package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 入库口的状态判定只剩这一格纯逻辑，所以能钉死四件事：
 * 出厂阈值谁都压不住；命中才压 0；配额满了照收且计数不涨；未命中不涨计数。
 * 第 3 条是防"模型文件坏了 → 一天之内静默把片库长片能力清零"的那道闸。
 */
class CollectorFilterGateTest {

    private val hitModel = FilterModel(mapOf("总裁" to 1.8342), blockThreshold = 0.8)
    private val shipped = FilterModel(mapOf("总裁" to 1.8342), FilterModel.DISABLED_THRESHOLD)

    @Test
    fun `出厂阈值下连命中特征的也照收`() {
        assertEquals(1 to 0, CollectorService.decideStatus("总裁的替身新娘", shipped, blockedSoFar = 0))
        assertEquals(1 to 7, CollectorService.decideStatus("总裁的替身新娘", shipped, blockedSoFar = 7))
    }

    @Test
    fun `开启后命中特征压成拦停态并把计数推进一格`() {
        assertEquals(0 to 1, CollectorService.decideStatus("总裁的替身新娘", hitModel, blockedSoFar = 0))
    }

    @Test
    fun `配额用满时拦停改成照收，计数不再推进`() {
        val quota = CollectorService.BLOCK_QUOTA_PER_ROUND
        assertEquals(
            1 to quota,
            CollectorService.decideStatus("总裁的替身新娘", hitModel, blockedSoFar = quota)
        )
    }

    @Test
    fun `没命中特征的既不收进拦停态也不消耗配额`() {
        assertEquals(1 to 3, CollectorService.decideStatus("亮剑", hitModel, blockedSoFar = 3))
    }
}
```

- [ ] **Step 2: 跑到失败**

Run: `bash ./gradlew --offline :app:testDebugUnitTest --tests "*CollectorFilterGateTest*"`
Expected: 编译失败，`Unresolved reference: decideStatus` / `BLOCK_QUOTA_PER_ROUND`。（`CollectorService` 已经在 `CollectorServiceParseTest` 里被 JVM 测试引用过，`isReturnDefaultValues = true` 也早就开着，所以 companion 函数在 JVM 里点得动。）

- [ ] **Step 3: 写实现**

`CollectorService` 的 `companion object` 里加（与 `ERR_IN_PROGRESS` 同段）：

```kotlin
        /**
         * 拦停配额：真正的保险丝。模型文件坏成一屏误杀时，最多按段拦 200 条就自动恢复照收。
         * **口径是"每段"**——COL-10A 的分段续跑每段新建一个 CollectorService，blockedSoFar 跟着实例走。
         */
        const val BLOCK_QUOTA_PER_ROUND = 200

        /** 入库状态判定：只有 FilterDecision.BLOCK 才写 status=0，其余一律 1（今天的行为） */
        internal fun decideStatus(
            title: String,
            model: FilterModel,
            blockedSoFar: Int,
            quota: Int = BLOCK_QUOTA_PER_ROUND
        ): Pair<Int, Int> = when (model.decide(title, blockedSoFar, quota)) {
            FilterDecision.BLOCK -> 0 to blockedSoFar + 1
            FilterDecision.OVER_QUOTA_COLLECT -> {
                android.util.Log.w("CollectorService", "《$title》命中非红但拦停配额已用满（$quota），照收")
                1 to blockedSoFar
            }
            FilterDecision.COLLECT -> 1 to blockedSoFar
        }
```

类内加字段（与 `rejected` 那批计数放一起）：

```kotlin
    /** 本段拦停数：实例字段，分段续跑每段归零（口径见 BLOCK_QUOTA_PER_ROUND） */
    private var blockedSoFar = 0
```

插入分支改成（`:344` 起的 `} else {` 到 `status = 1` 那段）：

```kotlin
                    } else {
                        // 模型说了算：出厂阈值不可达 ⇒ 这一句今天恒等于 status = 1
                        val (status, nextBlocked) = decideStatus(
                            item.name, FilterModelSource.model(context), blockedSoFar
                        )
                        blockedSoFar = nextBlocked
                        val videoId = db.videoDao().insert(
                            VideoEntity(
                                title = item.name,
                                year = VideoNormalizer.cleanYear(item.year),
                                area = item.area.takeIf { it.isNotBlank() },
                                category = category,
                                coverUrl = item.pic.takeIf { it.isNotBlank() },
                                description = item.desc,
                                dedupKey = dedupKey,
                                remoteVodId = item.vodId,
                                sourceSiteId = site.id,
                                typeName = item.categoryName,
                                redTheme = 1,
                                status = status
                            )
                        )

                        if (videoId > 0) {
                            if (status == 0) {
                                android.util.Log.i(
                                    "CollectorService",
                                    "《${item.name}》(${item.year.ifBlank { "-" }}) 模型判非红，拦停待审（本段第 $blockedSoFar 条）"
                                )
                            } else {
                                newVideos++
                            }
                            // 拦停行照常留线路：放行才立刻能播（T8 实测过的前提，不是可选项）
                            val linesAdded = insertPlayLines(videoId, site.id, item)
                            newLines += linesAdded
                        }
                    }
```

**`insertPlayLines` 必须照常调用**（上面这段刻意保留它）：拦停行留线路，放行才立刻能播——这是 T8 实测过的前提，不是可选项。

`CollectResult`（`:590`）加一个字段，注释必须把"只有这一段"写死（2026-10-14 收工勘误：原文写「截至这一段」是**谎话**，见本节末 Ruling S）：

```kotlin
    /**
     * 模型拦停待审条数（出厂阈值下恒为 0）。**口径只有"这一段"**：分段续跑每段新建一个 CollectorService、
     * 计数跟着实例走，跨段不结转——不像同栏 scanned/newVideos 那样是 done.sumOf 出来的轮次总账。
     * 要看拦停的真实总数查库（countBlockedRows），这个数只供日志与 WorkData 参考。
     * 顺带一句：拦停行的线路照常写入，所以 newLines 是"写入的线路数"，不是"可播的线路数"。
     */
    val blocked: Int = 0,
```

三处构造 `CollectResult(...)` 的地方各补 `blocked = blockedSoFar`（`grep -n "CollectResult(" app/src/main/java/com/redtv/tv/core/spider/` 逐处改，一处都不许漏）。`CollectWorker.kt:138` 的 `outputData()` 加一行：

```kotlin
    "blocked" to blocked,
```

- [ ] **Step 4: 跑到通过**

Run: `bash ./gradlew --offline :app:testDebugUnitTest --tests "*CollectorFilterGateTest*" --tests "*CollectOutcomeTest*" --tests "*CollectRoundTest*" --tests "*CollectorServiceParseTest*"`
Expected: 全绿。后三条是既有采集测试，它们绿了才说明 `CollectResult` 加字段没伤到判定链。

- [ ] **Step 5: 全量回归 + 提交**

Run: `bash ./gradlew --offline :app:testDebugUnitTest`
Expected: 全绿。

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local add \
  app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt \
  app/src/main/java/com/redtv/tv/core/spider/CollectWorker.kt \
  app/src/test/java/com/redtv/tv/core/spider/CollectorFilterGateTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1): 采集入库口接拦停闸门（每段配额 200，出厂阈值下恒为收）"
```

---

**收工勘误（2026-10-14，T9 审查轮，Ruling S）**

审查者查出本 Task 原文给 `CollectResult.blocked` 拟的那句注释是**谎话**：「分段续跑时它是"截至这一段"的数」听着像累计，实际不是。证据链当场核实：

- `CollectRound.kt:80-81` 的编解码是**位置定长**（`SITE_FIELDS = 12` / `PENDING_FIELDS = 14`，制表符分格），`decode` 的口径写在 `:104-107`——「读不懂就返回 null，调用方整轮重开」。
- `SiteOutcome`（`CollectOutcome.kt:10-31`）**没有 `blocked` 字段**，所以 `RoundState.done` 里根本不存拦停数；而 `CollectorService.kt:70` 的 `done = round.done` 会把前段的源账目整段搬回来，`:123-127`/`:158-162` 的 `scanned/newVideos/duplicates/newLines/rejected` 全是 `done.sumOf`＝**跨段的轮次总账**。
- `blockedSoFar` 是每个新实例从 0 起、且从不落盘 ⇒ 轮末交出去的 `blocked` 只是**最后那一段**的数。

两条修法摆在一起：①改注释说真话；②把 `blocked` 塞进 `SiteOutcome` + 编解码，让它真成为轮次口径。②的代价当场算清：**改格数会让升级设备上那条在跑的 round 记录 `decode` 返回 null → 整轮重开**，为了一个诊断数字把 DEEP-1 铺到底的几千页重跑一遍，不值。⇒ **裁定：走 ①**。结转不做，注释按事实改写（本 Task Step 3 的字段块已就地换成真话版），并把「要真实总数查库 `countBlockedRows`」指给 T10——**T10 的任何 UI 数字必须走库，不许读 WorkData 的 `blocked`**。

顺带三条同批裁定：
- **每源/整轮的完成日志不加"拦停 N"**：那会把一个"本段"数字塞进一句轮次总账的句子里，正是本勘误要拆掉的那类混淆。审计轨迹另有其人——逐条目那条「模型判非红，拦停待审（本段第 N 条）」就是留痕，T11 设备轮按它数。
- **拦停行的线路照旧计入 `newLines`，行为不改**：线路是真写进库的、放行立刻能播；错的是把它读成"可播线路新增"。⇒ `newLines` 的口径由字段注释钉死为「写入的线路数」，T10 的文案不许写成"可播"。
- **超配额那条 `Log.w` 逐条刷，不改限流**：保险丝就该响；阶段二出厂关闭，真吵到了由 T11 设备轮按 logcat 实况裁。

另：`FilterModelSource.kt` 的 KDoc 原文「复查页每次进页调一次」在本 Task 之后陈旧（采集入库口现在逐条目调它），已就地改成「复查页进页调一次、采集入库口逐条目调；首次触发读 asset，之后是一次易失读」——本 Task 计划正文上方 T7 的那块代码已同步（字节对拍重跑过）。

---

### Task 10: 复查页的「模型拦截」分区 + 一键放行

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/feature/settings/ReviewViewModel.kt`（`ReviewUiState` 两个新字段、`load()` 读两页、新增 `release()`）
- Modify: `app/src/main/java/com/redtv/tv/feature/settings/ReviewScreen.kt`（`NoticeLine` 之前插入分区）
- Test: `app/src/test/java/com/redtv/tv/feature/settings/ReviewViewModelTest.kt`（追加 2 条 + 给 `stubQueue` 补一句桩）

**Interfaces:**
- Consumes: `LocalRepository.getBlockedPage(limit)` / `releaseBlocked(videoId)`（T8）
- Produces:
  - `ReviewUiState.blocked: List<BlockedItemDto>`（默认 `emptyList()`）、`ReviewUiState.blockedTotal: Int`（默认 `0`）
  - `ReviewViewModel.release(item: BlockedItemDto)`
  - `private fun BlockedCard(item: BlockedItemDto, onRelease: () -> Unit)`（`ReviewScreen.kt` 内）

**为什么出厂状态下这一页"看不出来有任何变化"**：`blockedTotal` 恒为 0 ⇒ 整块分区连标题都不渲染（`if (state.blockedTotal > 0)`）。这不是偷懒，是**优化指令「UI 不变」硬约束**在阶段二代码就位后的唯一合规实现——代码全在，页面上一个像素都没动。放行按钮的可见性是阶段二开启之后的事，本计划只保证它在有数据时长得对（Step 2 的桩就造一条数据出来测）。

- [ ] **Step 1: 先给既有测试补桩（否则既有 16 条里有 15 条全红，会被误读成"我改坏了"）**

`ReviewViewModelTest.stubQueue` 整个换成：

```kotlin
    private fun stubQueue(vararg items: ReviewItemDto, truncated: Boolean = false) {
        coEvery { repo.getReviewQueue() } returns Result.success(
            ReviewQueueDto(items = items.toList(), sinceMs = 999L, truncated = truncated)
        )
        // 拦停分区一并补桩：VM 从现在起会同时读两页，缺这一句凡是走 stubQueue 的测试全红——
        // 那不是它们变了，是新依赖没给桩。既有断言一条都不许动。
        coEvery { repo.getBlockedPage() } returns Result.success(BlockedPageDto())
    }
```

再加 import：`import com.redtv.tv.core.data.BlockedItemDto` 与 `import com.redtv.tv.core.data.BlockedPageDto`。

**还有一条漏网之鱼**（2026-10-14 控制器实测补充，见本节末勘误 ①）：`队列读失败不该把页面卡在加载态` 是全类**唯一**不调 `stubQueue` 的测试（它自己 `coEvery { repo.getReviewQueue() } returns Result.failure(...)`），所以补了 `stubQueue` 也照样漏它——VM 一改去读第二页，它就在 mockk 的"没有桩"上炸掉。给它补一行，且补的是**失败**桩，顺带把"两页一起挂也不许卡加载态"这条新分支真测上：

```kotlin
        coEvery { repo.getReviewQueue() } returns Result.failure(Exception("db locked"))
        coEvery { repo.getBlockedPage() } returns Result.failure(Exception("db locked"))
```

既有那两句断言（`assertFalse(isLoading)`、`assertTrue(items.isEmpty())`）一个字都不动。

Run: `bash ./gradlew --offline :app:testDebugUnitTest --tests "*ReviewViewModelTest*"`
Expected: **仍然全绿**（这一步只补桩，不改行为；此时 VM 还没读拦停分区，`coEvery` 多一个没被调用的桩不违规——本类没有 `confirmVerifiedStations`）。

- [ ] **Step 2: 写失败的测试**

```kotlin
    private val blockedItem = BlockedItemDto(
        videoId = 77, title = "总裁的替身新娘", year = "2024", lineCount = 12, collectedAt = 1_700_000_000_000L
    )

    /** 出厂阈值不可达 ⇒ 这一页永远是空的。这条测的是"空的时候页面不假装有东西" */
    @Test
    fun `没有拦停条目时分区是空的`() = runTest(testDispatcher) {
        stubQueue(suspect)

        val vm = ReviewViewModel(repo)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.blocked.isEmpty())
        assertEquals(0, vm.uiState.value.blockedTotal)
    }

    /** 一键放行：不弹二次确认（放行是"减少限制"的方向，与清退相反），点完重取两页 */
    @Test
    fun `放行按一次仓库并重载`() = runTest(testDispatcher) {
        stubQueue(suspect)
        coEvery { repo.getBlockedPage() } returns Result.success(
            BlockedPageDto(items = listOf(blockedItem), total = 1)
        ) andThen Result.success(BlockedPageDto())
        coEvery { repo.releaseBlocked(77L) } returns Result.success(Unit)

        val vm = ReviewViewModel(repo)
        advanceUntilIdle()
        assertEquals(listOf(77L), vm.uiState.value.blocked.map { it.videoId })

        vm.release(blockedItem)
        advanceUntilIdle()

        coVerify(exactly = 1) { repo.releaseBlocked(77L) }
        assertEquals("已放行《总裁的替身新娘》", vm.uiState.value.notice)
        assertTrue("重载后拦停分区应当清空（stub 的 andThen 第二次返回空页）", vm.uiState.value.blocked.isEmpty())
    }
```

- [ ] **Step 3: 跑到失败**

Run: `bash ./gradlew --offline :app:testDebugUnitTest --tests "*ReviewViewModelTest*"`
Expected: 编译失败，`Unresolved reference: blocked` / `release` / `BlockedItemDto`。

- [ ] **Step 4: 实现 ViewModel**

`ReviewUiState` 加两个字段（**Ruling X2 已裁**：落在 `sinceMs` 之后，保持"队列段/分区段各成一段"这个目的；原文"放在 `truncated` 后面"是笔误——`sinceMs` 同批取自 `queue`、也是队列相关，插到 `truncated` 与 `sinceMs` 之间反而把队列段劈成两半。全仓 `ReviewUiState` 只有无参构造与命名参数 `copy()` 两处，无按位置构造点，字段顺序零影响）：

```kotlin
    /** 拦停分区（阶段二的账本）：出厂阈值不可达，恒空 */
    val blocked: List<BlockedItemDto> = emptyList(),
    /** 拦停总数，可能大于本页条数——页脚那句「共 N 条」用它 */
    val blockedTotal: Int = 0,
```

`load()` 换成（排序那两行是 T7 改好的，原样带上，别回退成单键）：

```kotlin
    fun load() {
        viewModelScope.launch {
            val queue = repository.getReviewQueue().getOrNull() ?: ReviewQueueDto()
            val page = repository.getBlockedPage().getOrNull() ?: BlockedPageDto()
            // 模型说最像非红的置顶，其次才是豆瓣双证据缺失/题名反常的那几条。
            // sortedWith 是稳定排序：分数相同（含空模型时的全部 -1）仍是入库时间倒序，等于今天。
            val items = queue.items.sortedWith(
                compareByDescending<ReviewItemDto> { it.notRedScore }.thenByDescending { it.needsAttention }
            )
            _uiState.update {
                it.copy(
                    isLoading = false, items = items, truncated = queue.truncated, sinceMs = queue.sinceMs,
                    blocked = page.items, blockedTotal = page.total
                )
            }
        }
    }
```

新增动作（放在 `purge` 旁边）：

```kotlin
    /**
     * 放行一条被模型拦停的条目。**故意不弹二次确认**：清退是删除类动作，用户原话要"守卫"；
     * 放行只是把一条不露出的条目放回片库，方向是"更少限制"，多按一次遥控器只会让人以为是卡住了。
     * 放完立刻重取两页，让人当场看见这一条从分区里消失。它会不会同时出现在上面的待查队列里，
     * 取决于入库时间在游标之前还是之后（`getReviewRows` 带 `create_time > :sinceMs`）——
     * 但无论列不列，它都已经回到片库、首页能看见，这一句不打包票。
     */
    fun release(item: BlockedItemDto) {
        viewModelScope.launch {
            val ok = repository.releaseBlocked(item.videoId).isSuccess
            _uiState.update {
                it.copy(notice = if (ok) "已放行《${item.title}》" else "放行失败，稍后再试")
            }
            load()
        }
    }
```

- [ ] **Step 5: 实现 UI**

`ReviewScreen.kt` 里，在 `state.items.isEmpty()` 那个 `if/else` **之后**、`NoticeLine(state.notice)` **之前**插入（顺序有讲究：拦停分区出厂恒空，放最后面就不动本版要人看的那一屏）：

```kotlin
            if (state.blockedTotal > 0) {
                SettingDivider()
                SettingHint(
                    "下面这些是本地模型判成「不像红色主题」、已经被暂存在片库之外的条目。" +
                        "它们不会出现在首页、也播不了；确认想看的按「放行」就放回去。" +
                        "共 ${state.blockedTotal} 条，这里显示 ${state.blocked.size} 条。"
                )
                state.blocked.forEach { item ->
                    BlockedCard(item = item, onRelease = { viewModel.release(item) })
                }
            }
```

同文件加卡片（形状照 `ReviewCard`，少两行证据文本，因为拦停条目不给简介判断的机会）：

```kotlin
@Composable
private fun BlockedCard(item: BlockedItemDto, onRelease: () -> Unit) {
    SettingGroup {
        SettingRow(
            title = item.title,
            value = listOf(item.year, "${item.lineCount}条线路")
                .filter { it.isNotBlank() }
                .joinToString(" · ")
        )
        SettingDivider()
        // 拦停行没有 sourceName 字段（BlockedItemDto 五列里就没它），别去 DTO 里凭空造，直接写「来源未知」
        SettingHint("来源未知 · 入库 " + COLLECTED_AT_FORMAT.format(Date(item.collectedAt)))
        SettingDivider()
        SettingActionRow(text = "放行这一部（放回片库，立刻能播）", onClick = onRelease)
    }
}
```

（`import com.redtv.tv.core.data.BlockedItemDto`；`COLLECTED_AT_FORMAT` 与 `java.util.Date` 这两个符号已经在这个文件里（`:186` / `:25`），同包组件 `SettingGroup/SettingRow/SettingDivider/SettingHint/SettingActionRow` 一个 import 都不必加。「入库时间」那一行已经写在上面的块里了，写法照抄 `ReviewCard:140`——是 `SettingHint` 单行，不是 `Text`，因为这一条不给简介、不给证据，只给"它是谁、什么时候进来的"。）

- [ ] **Step 6: 跑到通过 + 变异验证**

Run: `bash ./gradlew --offline :app:testDebugUnitTest --tests "*ReviewViewModelTest*"`
Expected: 全绿。本类开工前 **16 条**（14:27:20 实跑 XML：`tests=16 skipped=0 failures=0 errors=0`；含 T7 的 2 条），本 Task 加 2 条 ⇒ **18 条**。
（计划初稿写的"既有 6 条 / 预期 10 条"是笔误，见本节末勘误 ②。）

变异（三条，前两条必须当场变红）：

1. 把 `release` 里的 `load()` 注释掉 → `放行按一次仓库并重载` 的最后一条断言（重载后分区清空）必须红。
2. 把 `load()` 里的 `blocked = page.items` 改成 `blocked = emptyList()` → `放行按一次仓库并重载` 的 `assertEquals(listOf(77L), ...)` 必须红。
   （注意：这条**不能**用"`blockedTotal = page.items.size`"来做变异——本 Task 的桩里 `total` 和 `items.size` 都是 1，改了也测不出来；要试就先把桩改成 `total = 7, items = 1 条`，看它红不红。）
3. 把 `if (state.blockedTotal > 0)` 改成 `if (true)` → 编译过、JVM 全绿（本模块没有 Robolectric，`ReviewScreen` 一行都没跑），出厂态会渲染一句"共 0 条"的空分区，**这条只能靠 T11 的设备截图发现**——所以 Step 5 那句顺序安排（出厂恒空 ⇒ 整块不渲染）必须逐字实现，报告里要如实写"没有测试覆盖"。

- [ ] **Step 7: 全量回归 + 提交**

Run: `bash ./gradlew --offline :app:testDebugUnitTest`
Expected: 全绿。

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local add \
  app/src/main/java/com/redtv/tv/feature/settings/ReviewViewModel.kt \
  app/src/main/java/com/redtv/tv/feature/settings/ReviewScreen.kt \
  app/src/test/java/com/redtv/tv/feature/settings/ReviewViewModelTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1): 复查页模型拦截分区与一键放行（出厂恒空时整块不渲染）"
```

---

**收工勘误（2026-10-14，T10 起手，控制器当场取证）**——本节 Step 1/2/5/6 的代码块已按下面五条就地改过，实现方**照改后的块逐字落地**即可：

1. **补桩补不到第 16 条**（计划缺陷）。`stubQueue` 只覆盖调它的测试：本类 `@Test` 共 **16 条**，其中 15 条走 `stubQueue`，唯独 `队列读失败不该把页面卡在加载态`（`ReviewViewModelTest.kt:78`）自己直接 `coEvery { repo.getReviewQueue() } returns Result.failure(...)`，一行桩都不碰 `getBlockedPage`。VM 一改去读第二页，strict mockk 就在那儿炸——所以 Step 1 多给了它一行**失败**桩，顺手把"两页一起挂也不卡加载态"变成真断言。
2. **计数笔误**：原文"既有 6 条 / 预期 10 条"。实测基线（14:27:20，从 XML 读，不看控制台）：`ReviewViewModelTest: tests=16 skipped=0 failures=0 errors=0` ⇒ 本 Task 加 2 条 = **18 条**。
3. **`andThen Every` 这个 mockk 写法不存在**（计划缺陷，照抄必编译失败）。当场拆包取证：`mockk-dsl-jvm 1.13.13` 的 `io.mockk.MockKAdditionalAnswerScope` 公开方法只有 `andThenAnswer / andThen / andThenMany / andThenThrows / andThenThrowsMany / coAndThen`，`MockKStubScope` 只有 `answers / returns / returnsMany / returnsArgument / throws / throwsMany / coAnswers`——没有任何 `Every` 形态。Step 2 的桩改成 `) andThen Result.success(BlockedPageDto())`。默认参数那侧不用操心：`getBlockedPage(limit: Int = BLOCKED_PAGE_LIMIT)` 与既有 `getReviewQueue(limit: Int = REVIEW_PAGE_LIMIT)` 同形，后者在本类里已经这么桩过且跑得绿。
4. **`release()` 的 KDoc 原来会打包票**：「让人当场看见它回到复查队列里」不成立——`getReviewRows` 带 `create_time > :sinceMs`，用户若在本轮已按过「本次复查已完成」，放行的条目入库时间在游标之前，队列里就是看不见（它确实回了片库、上了首页）。就地改成只承诺"从分区里消失"，并写明回不回队列取决于游标。
5. **BlockedCard 的「入库时间」行原本只活在括号里**（不是代码块 ⇒ 破坏字节一致合同）。现在它已写进 Step 5 的块内，位置在两条 `SettingDivider` 之间；`Date` 与 `COLLECTED_AT_FORMAT` 都是本文件既有符号（`:25`、`:186`），五个 `Setting*` 组件同包零 import（签名实测：`SettingRow(title, modifier, value: String? = null, ...)`、`SettingHint(text, modifier)`、`SettingActionRow(text, onClick, modifier)`）。

另外三条**不是缺陷、是口径**，写在这里免得审查轮当成漏改：

- **Ruling U（拦停总数的唯一来源）**：页面上任何"拦停几条"的数字只能来自 `BlockedPageDto.total`（即 `Daos.countBlockedRows()`），**绝不读 WorkData 里 T9 那个 `"blocked"` 键**——Ruling S 已钉死它是"本段"口径、跨段不结转，拿来当总数就是谎话。ViewModel 本来也只走 `repository`，这条是防止后人"顺手"从采集结果里取数。
- **Ruling V（"立刻能播"与"N条线路"的口径）**：拦停行留着的线路是**写入且未删**的（`getBlockedRows` 子查询数 `l.deleted = 0`），从没有过探活结果——整机对**所有**条目都不保证首播成功（没有探活 worker，靠播放失败换线）。所以「放行这一部（放回片库，立刻能播）」= 恢复成普通活条目、与其他片子同命运，不是"保证第一集能放"。文案保持不变（UI 不变硬约束），口径写在这里备查；T9 那句 `newLines` 是"写入的线路数"同一脉络。
- **Ruling W（两条旧风险当场结案）**：① `WatchProgressDao.deleteProgressOfPurged()` 谓词带 `OR status = 0`，会在任何一次清退时连带抹掉拦停行的观看进度——但拦停行**根本不可能有进度行**：全站读路径只有 `VideoDao.getById` 与首页三处卡片查询（`getCatalogBrief` / `getLatestBrief` / `getBriefByIds`）喂 UI，全带 `status = 1`，本仓库没有本地库搜索读路径（`search` 只有 `CmsFetcher.search()` 那条源站搜索）——进不去详情页就播不了，也就不会写进度。放行后它 `status = 1`，永久脱离该谓词。② 拦停行不进判重合并池（`getActiveForDedup` 带 `status = 1`），T8 的 `BlockedRowsSqlTest` 用例 `拦停行仍在拒回采名单里` 已经把它钉成测试；**放行后**它进池、有可能被 `pickKeeper` 判为败方墓碑化，那是"放行＝当普通条目对待"的正确后果（重复行本就该合，口径见 DEDUP-FIX 裁定），不是放行失效。两条都不需要改代码。
  **①的结案理由后来被改写了一句（2026-10-22 核）**：`deleteProgressOfPurged` 现在的 KDoc 不再靠"拦停行不可能有进度行"这条腿，而是明确把 `status = 0` 与 `deleted = 1` 并列为清退态——「这两种条目在读路径上都显示不出来、也点不回去，进度留着只是脏数据」。结论（不需要改代码）不变，依据从"够不着"变成"够着也该清"。

**审查轮落地（2026-10-14 14:5x，控制器；双轴审查两轴全过，无严重项、无遗漏、无范围蔓延）**：

6. **既有 `git checkout --` 复原法在本仓不成立**（工具坑，不是代码缺陷）。本仓 `core.autocrlf=true` 且无 `.gitattributes`：实现方用 Write/Edit 落的工作副本是 **LF**（`ReviewViewModel.kt` md5 `de1c831b…`），`git checkout -- <path>` 复原出来的是 **CRLF**（md5 变成 `d38b66ef…`，而 `git diff` 却是空 ⇒ git 视为未改）。⇒ 以后变异复原**一律用 `git show <rev>:<path> > <path>` 或 Edit 反向改回**，并认 **HEAD blob md5**（`git show bbcf15b:<path> | md5sum`）为准，工作副本 md5 只能与它自己比。这正是 #183（`.gitattributes`）交给用户那一票的具体失败模式。

- **Ruling X1（审查轮补的两条分支测试）**：审查员指出本 Task 新引入的两个分支零覆盖——① `release()` 的失败半边（只测成功的话，"失败也报已放行"这种谎没人拦）；② `load()` 里拦停页单独读失败时 `?: BlockedPageDto()` 的回落。两条都是**测试文件内新增**，既有 16 条断言一个字未动。有牙证据：变异①（`notice` 改成无条件"已放行"）⇒ 仅 `放行失败时说清楚没放行` 红（`failures=1`）；变异②（`getOrNull() ?: BlockedPageDto()` 改成 `getOrThrow()`）⇒ `拦停页读失败时分区回落为空` + `队列读失败不该把页面卡在加载态` 两条红（`failures=2`）。补完后本类 **20 条**（14:57:58 XML：`tests=20 skipped=0 failures=0 errors=0`），全量 **suites=55 tests=509 skipped=0 failures=0 errors=0**（Step 6 那句"⇒ 18 条"是实现轮的史实，收工口径以本条为准）。
- **Ruling X2（字段顺序：保持现状）**：`blocked`/`blockedTotal` 落在 `sinceMs` 之后（`ReviewViewModel.kt:26-29`），Step 4 原文"放在 `truncated` 后面"就地改为说真话——审查员独立核对：全仓 `ReviewUiState` 只有无参默认构造与命名参数 `copy()` 两处，**没有按位置构造点**，字段顺序对调用方零影响；而"各成一段"这个目的只有放在 `sinceMs` 之后才成立。
- **Ruling X3（变异③的归属，不改代码）**：`if (state.blockedTotal > 0)` → `if (true)` 编译过且 JVM 全绿——本模块无 Robolectric，`ReviewScreen` 整棵树在 JVM 侧一行都没跑。这不是本 Task 可修的缺陷（加 Robolectric 撞"零新依赖"裁定），**由 T11 的设备截图承担**：T11 必须出一张出厂态复查页截图，证明页面上没有"共 0 条"的空分区。
- **已知项登记（不修）**：`BlockedCard` 的 `SettingHint("来源未知 · 入库 …")` 用 `+` 拼接、`COLLECTED_AT_FORMAT`（静态 `SimpleDateFormat`）多了一个调用点——两处都是 `ReviewCard` 的既有模式沿用，Compose 主线程读取，非本 Task 引入的风险；文案「放行这一部（放回片库，立刻能播）」按 Ruling V 保持不变。

---

### Task 11: 收工验证 —— 全量门禁、体积、双机取证

**Files:**
- 不新增代码。产物：会话里的验证记录 + `docs/superpowers/specs/evidence/2026-10-13-mod1/` 下的截图与 logcat（取证件，不是脚本）

**Interfaces:**
- Consumes: T1–T10 全部
- Produces: 一份可复核的验收记录（命令 + 输出摘要 + 带时间戳截图 + 独立 logcat），以及最后一次提交

- [ ] **Step 1: 全量单测（两个模块都要跑）**

```bash
bash ./gradlew --offline :app:testDebugUnitTest
bash ./gradlew --offline :tools:trainer:test
```
Expected: 两条都 `BUILD SUCCESSFUL`，0 failures。任何一条红就停下修，不许带红收尾（记忆：声称"完成"之前必须先跑验证、留证据）。

- [ ] **Step 2: 门禁（只看 error）**

```bash
bash ./gradlew --offline :app:lintRelease
```
Expected: **0 error**；22 warning 是基线，不去清（AGENTS.md）。若新增 error 就在本 Task 内修掉，别留到打版。

- [ ] **Step 3: assets 卫生复查（本计划最容易静默劣化的一点）**

```bash
ls -l app/src/main/assets/ | grep '\.db-' ; echo "exit=$?"
```
Expected: 无输出（`exit=1`）。有输出说明某个测试又直开了 `assets/redtv.db` —— 回到 T6 Step 5 的路子：先定位是谁开的（新写的读取口一律走副本），再清文件。

- [ ] **Step 4: 出包与体积增量（只报数，不打版）**

```bash
bash ./gradlew --offline :app:assembleRelease
ls -l app/build/outputs/apk/release/*.apk
```
Expected: 构建成功。相对 v0.4.69 基线 **8,114,535 B** 报出增量（模型文件本身 ≤131072 B，增量应与之同量级；若涨出 200 KB 以上先查是不是多带了 `filter_model.txt` 之外的东西或训练器串进了包）。**不 bump 版本号、不动 `RELEASES.md`、不打 tag**（用户没放行打版）。

- [ ] **Step 5: 设备取证，两台各一轮（硬约束：一次成功不算修好）**

每台**独立** logcat + 成对带时间戳截图，一台只跑一轮，汇总行 `tee` 落盘到 `docs/superpowers/specs/evidence/2026-10-13-mod1/`：

1. 起手对身份：`adb devices` + `adb shell dumpsys window | grep mCurrentFocus`，确认包名/Activity 是我们的（`127.0.0.1:5555` 那个外来 `com.jiandian` 实例禁止触碰）。
2. **装机前先走路线 A 的备份**（设置页「片库备份」导出 → `adb pull`），有验证过的备份才动设备。
3. 装 Step 4 的包（覆盖装，不动片库）。
4. 触发一轮采集，等它跑完（分段续跑会排下一段，属正常）。
5. **硬断言**：拉回设备库，`sqlite3` 直查

   ```bash
   export PATH="$HOME/AppData/Local/Android/Sdk/platform-tools:$PATH"
   sqlite3 device.db "SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 0;"
   ```
   Expected: **0**。非 0 就说明出厂阈值在设备上被走通了 —— 阶段二提前开启，这是 P0，立刻停下报告，不许"再跑一轮看看"。
6. 对照断言：~~首页活条目数与装机前一致（口径见记忆「采后复查判据：新增 0 且首页仍 876」）~~ **该判据已按裁定 5（spec §2）作废**——876 不是本轮任何一台的基线，且与上面第 4 步"触发一轮采集"逻辑互斥。改判为两条更强的、逐条落盘：**(a) 采后拉回库 `deleted=0 AND status=0` = 0 行**（与第 5 步同一查询，两台各查一次）；**(b) 装机前全部活条目按 `dedup_key` 逐条 LEFT JOIN 比对，丢失 / 转碑 / 转拦停 = 0**。另：播放一部老片子满 30 s 无异常。
7. 复查页截图两张：一张列表首屏（看得到角标或确认没有角标），一张页面最底部（确认「模型拦截」分区**没有出现**）。
8. 报数格式：**版本 × 机型 × 轮次 × 落地数**（**`emulator-5556`** 一轮、**`192.168.1.52:5555`**（雷电）一轮，各自独立）。开工当场拍 `adb devices` + `getprop` 三件套 **+ `dumpsys window | grep mCurrentFocus`**。

- [ ] **Step 6: 阶段二冒烟（可选，必须先问用户点头）** — **状态：SKIPPED**（用户裁定④：会改设备片库内容，不做）

只有在用户同意后做，且只在 **`emulator-5556` + debug 包**上做：把 `app/src/main/assets/filter_model.txt` 头部阈值临时改成 `0.5` 出一个 debug 包 → 跑一轮采集 → 确认三件事：① 复查页「模型拦截」分区出现且有条目；② 这些条目不在首页、详情打不开；③ 按「放行」后立刻回活能播。做完**重装出厂阈值包**并把临时文件改回（`git checkout` 那个文件之前先确认它只有这一处改动）。

> 这一步会改设备上的片库内容，所以不在默认交付路径里；它的价值是把 T8/T9/T10 里"出厂不可达、所以恒真"的那几条断言在真 SQL 上压出红色。

- [ ] **Step 7: 收尾提交（证据件一起进仓库）**

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local status --short
git -c user.name=redtv-dev -c user.email=dev@redtv.local add docs/superpowers/plans/2026-10-13-mod1-filter-model.md \
  docs/superpowers/specs/2026-10-12-mod1-filter-model-design.md \
  docs/superpowers/specs/evidence/2026-10-13-mod1/
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "docs(mod1): 实施计划与验收证据（两台取证，出厂阈值下拦停数 0）"
```
Expected: 干净收尾。**不 `push`、不打 tag、不 bump 版本**；`labels.tsv` 与 4 处 spec 修订是否入库取决于用户答复（见"待用户定夺"）。

**收工勘误与裁定（2026-10-14，T11 审查轮）**

- **Ruling Z1（Step 5.6 的字面判据不可达，就地替换为更强的两条）**：Step 5.6 写的「首页活条目数与装机前一致（口径见记忆『新增 0 且首页仍 876』）」在 T11 里**按字面无法满足**，两条独立原因：
  ① **基线不是 876** —— 机 1（`emulator-5556`）装机前活条目 **875**，机 2（雷电）装机前 **1297**，那句 876 是 10-08 那一台的历史读数，不是本轮任何一台的基线；
  ② **Step 5.4 与"新增 0"逻辑互斥** —— Step 5.4 要求"触发一轮采集、等它跑完"，采集必然带新增（本轮实测：机 1 新增 220 条活、机 2 新增 1 条《春的长征》2026）。
  实际判据换成两条更强的、且逐条落盘：**(a) 硬断言** `deleted=0 AND status=0` **= 0**（两台各查一次拉回的采后库）；**(b) 零误杀** 装机前全部活条目按 `dedup_key` 逐条 LEFT JOIN 比对，`丢失 / 转碑 / 转拦停` 计数 **0**（机 1 875 条、机 2 1297 条，两台都是 0 变化）。
  **判据换成了更强的、但和计划写的字面不同，这句话必须留档，不能让后人以为计划那条被原样满足了。**
- **Step 5.8 的机型名是错的**：`emulator-5554` 不是本项目设备（那是会中途换机器的 adb 槽位，本轮该槽挂着外来实例）。实际两台验证机 = **`emulator-5556`**（AVD `redtv_atv` / API 34）+ **`192.168.1.52:5555`**（雷电 LDPlayer9 / API 28），与两份取证记录一致。
- **Step 5.1 的起手身份没按字面留痕**：两台开工时都只跑了 `adb devices` + `getprop` 三件套，**漏了 `dumpsys window | grep mCurrentFocus`**；收工后各补拍一次（机 1 19:24:15、机 2 19:24:15），补拍值与"补拍"这个身份都写进了记录，机 1 那次尤其要注明是**中途崩溃重启之后**的开机。下次设备轮必须开工当场就拍。
- **Step 4 的门禁复跑配方**：`lintRelease` / `testReleaseUnitTest` 在源码未变时会 `UP-TO-DATE`，缓存结果不能当本轮证据。要么用 `git log --since` + 报告 XML 的 mtime 证明它对应本次源码，要么显式 `--rerun`。本机 lint 基线现为 **0 error / 12 warning**（AGENTS.md 里"22 warning"是旧基线，别去清、也别据此判失败）。
- **Step 6 状态：SKIPPED**，按用户裁定④不做阶段二冒烟（会改设备片库内容）。因此"阶段二在真机上不可达"这一条的证据是**四角度的出厂态证据**（logcat 零 `拦停` / 阈值 1.01 / 两台采后库 `status=0 AND deleted=0` 为 0 / 复查页滚到底无「模型拦截」分区），不是冒烟红色证据。Ruling X3 把这一责任明确交给了 T11 的底部截图，已落地。
- **证据件处置**：`T11_5556_playing_20261014-183103.png` 是一张 0 B 的失败截图（md5 即空串 `d41d8cd9…`），随首轮证据误提交，审查轮发现后已 `git rm`；机 1 记录第 5 条改用真正成对的两帧及其 md5。

**收工勘误与裁定（2026-10-14，整枝双轴审查修复轮 FIX-①—⑤）**

- **FIX-①（出包门锚定回测实数）**：`FilterModelShippedTest` 的分布指纹由随包模型**实算钉值**——3520 行名单上命中 1046、不同分数 110、≥0.90 共 344、≥0.99 共 176，另配一条负向对照（权重表压平 ⇒ 四个数一个也对不上），钉的是模型不是常量。语料规模钉值 879/1501/1140 未动。
- **FIX-②（放行不许把 0 行说成成功）**：`releaseBlocked` 返回 `Result<Boolean>`（`changed > 0`），`ReviewViewModel.release` 改三态文案：真改了行才说"已放行"，命中 0 行说"未放行：它已不在拦停分区里，片库没动"，异常才说"放行失败"。有牙证据：抹掉 0 行分支 ⇒ `放行改了 0 行时不许说已放行` 红。
- **FIX-③（开机普查不得吃掉拦停行）**：`getActiveIdsByTitleYear` / `getActiveTitleRows` / `getActiveSingleEpisodeIds` 三条清退普查加 `AND status = 1`。拦停行也是 `deleted = 0`，不隔开就会被写成墓碑，直接推翻裁定 3 的「可查、可一键复活」。`countActiveSeriesWithTitle` **刻意不加**（它数"同名是否已有活行"，拦停行确实占着这个名字），该例外由 `BlockedRowsSqlTest` 的例外声明守卫钉住。
- **FIX-④（曲线补满分档 + 阈值注释说真话 + 报告去死方括号）**：`TrainMain.reachable` 改为 `0.50…1.00` **含满分档**，`thresholds() = reachable + DISABLED_THRESHOLD`。原注释"sigmoid 到不了 1"是错的；报告里的字面 `[validateShipped]` 会被渲染成坏 markdown 链接，一并改。两处变异：从曲线里删掉 1.00 ⇒ `阈值曲线覆盖到满分档，只有出厂值不可达` 红；闸门文案改回方括号 ⇒ `报告里提到出货闸门但不留 markdown 死方括号` 红。改完**显式重跑 `train`** 重生成 `backtest.md`，两次运行逐字节收敛（模型 `7f4a6ecc…` 不变、报告 `6708bec7…`）。
  **2026-10-22 补一句**：这两个 md5 只属于"负 196"那版教材；并池 D 36 条重训后的收敛值换成模型
  `9c2b178b…`、报告 `1201354d…`（仍是"连跑两次逐字节相同"这个性质，不是复现坏了）。按 md5 验收只核
  `filter_model.txt` 与 `mod1_corpus.tsv`，`backtest.md` 第 7 节是状态相关的。见 `rulings.md` 第 4 节。
- **Ruling AB（本轮新发现，交用户裁、我不代签）：`block_threshold = 1.00` 在两个口径上读数不同。** 训练器语料（871 条正样本）上 1.00 误杀 **0**、但只拦下 31/196 = **15.8%** 负样本；出包门那份 3520 行名单上有 **2 部题名打到恰好 1.0**（《来不及说我爱你》《铁甲舰上的男人们》，来自 `douban_doulist_108592425.csv` 与 `douban_synopsis.tsv`，共占 4 行；预置片库里没有它们的任何行——已用 `platform-tools/sqlite3.exe` 查副本库确认）。所以**"1.00 零误杀"是教材的性质，不是阈值的性质**。`rulings.md` 第 1 节原先那句"阶段二在当前参数下无行可选"据此收窄为"0.50–0.99 无行可选；1.00 是唯一在教材口径上零误杀的可达档，出包门口径上不是"，并把"取不取 1.00"列成待裁项（代价：只拦 15.8% 负样本，且永远采不到那 2 部）。测试只负责把两边读数都钉住，不许替用户签字。
  **2026-10-22 两处更正**（本条是 10-14 那一轮的史实记录，原文不删）：
  ① 「31/196 = 15.8%」随教材并池 D 36 条变成 **34/210 = 16.2%**（`backtest.md` 第 2 节 1.00 行）；
  ② 「预置片库里没有它们的任何行」**是假的**——那 2 部各有一行**墓碑**在 `redtv.db` 里
  （`来不及说我爱你|2024` / `来不及说我爱你|2010` / `铁甲舰上的男人们|2015`，均 `status=0 deleted=1`，
  由 `RedLinePurgeMigration.kt` 的 `clearToTombstone` 写入）。当时的"查无此名"是**仪器错**：
  中文条件经 git-bash argv 传给 `sqlite3.exe` 会被 CP_ACP 转码，`WHERE title='中文名'` 恒回 0 行。
  查 CJK 必须把 SQL 落成 UTF-8 文件再用 `<` 重定向。`rulings.md` 第 1 节已按此更正。
- **Ruling AC（FIX-⑤：空权重不得报「就位」）**：`FilterModelSource.load` 按 `weights.isEmpty()` 分叉——空模型走 `Log.w`（"不拦停也不排序，复查页等于没装"），有权重才 `Log.i`"就位：特征 N 条"。RED 时它正是无条件喊 `过滤模型就位：特征 0 条，阈值 1.01`。新 `FilterModelSourceTest` 3 条（空权重 / 有权重 / 读失败），四条变异各变红：`if (false)` ⇒ 空权重条红；`Log.w`→`Log.i` ⇒ warn 计数红；info 去掉条数 ⇒ 就位文案红；有权重分支多打一条 warn ⇒ 报警计数红。复原后两个文件 md5 与变异前逐字节相同。
- **本轮回归口径**：`:app:testReleaseUnitTest` **56 类 / 518 条 / 0 失败**，`:tools:trainer:test` **4 类 / 36 条 / 0 失败**（都带 `--rerun`，不吃 UP-TO-DATE 缓存），`lintRelease` **0 error**。`app/src/main/assets/filter_model.txt` **一个字节都没改**（md5 `7f4a6ecc2e2bed80f4b64e4026f5272d`；`git diff --ignore-cr-at-eol` 为空 ⇒ `git status` 那个 ` M` 是 autocrlf 幻影，不入提交）；`assets/` 无 `-wal/-shm` 残留。**未 push、未打 tag、未 bump 版本。**

**收工勘误与裁定（2026-10-15，七项待裁回复轮：Ruling I / Ruling M）**

七项答复全部落地。其中 AB、Z1 已由用户晋升为 spec §2 的裁定 6、裁定 5；`.gitattributes`（行尾口径）与 RELEASES.md 设备侧记录分别落在 `48c2ea3`、`8d36359`；本节只记本轮动到代码的两项。

- **Ruling I（超配额照收必须有痕迹）**：T9 的配额分支原先**完全无痕**——`OVER_QUOTA_COLLECT` 只在逐条判定里被折成 `status = 1`，既不进日志也不进计数，于是"模型没坏"和"模型坏了但刚好被配额兜住"在结果上同形。现按用户裁定补五处透出：① 逐条 `Log.w("CollectorService", "《$title》命中非红但拦停配额已用满（$quota），照收")`；② `CollectorService.overQuotaSoFar` 实例字段（与 `blockedSoFar` 同为**每段**口径，跨段不结转，见「已知取舍 1」与 Ruling S）；③ `decideStatus` 返回值由裸 `Int` 改为 `data class GateOutcome(status, blockedSoFar, overQuota)`——配额同时影响"写库状态"和"拦停计数"两样，只返一个数就没法把"命中了但没拦"和"没命中"分开；④ `CollectResult.overQuota` + 完成结论行 `CollectOutcome.quotaNote(overQuota)`（0 条返回 null，与 `summary` 同口径）+ `CollectWorker.outputData()` 的 `"overQuota"` 键。**配额 200 一个字没改**。有牙证据（`CollectorFilterGateTest` 5 条 + `CollectOutcomeTest` 1 条新增）：变异①配额用满分支不置 `overQuota` ⇒ `配额用满时拦停改成照收，计数不再推进并打上超配额标记` 红；变异②`quotaNote` 改成无条件返回 ⇒ `超配额照收有数才报一句` 红；变异③`COLLECT` 分支也置 `overQuota = true` ⇒ `照收的另外两种形态都不算超配额` 红。**诚实边界**：`overQuotaSoFar++` 的接线与 `"overQuota"` 键本身没有单测覆盖（与 T9 的 `blocked` 同状态），可观测点是设备 logcat；出厂阈值下恒为 0，设备侧本轮无可验行为。
- **Ruling M（两分区一致性靠守卫，不靠口头）**：用户裁定「加守卫与 KDoc，不动 UI/DTO」——拦停卡片少列是**有意的**，改 DTO 或加栏撞「功能不变 + UI 不变」硬约束。落地三件：① 新建 `BlockedPartitionDtoConsistencyTest`（3 条，JVM `declaredFields` + 滤 `isSynthetic`/`static`，**不引 kotlin-reflect**）钉住"拦停每一列复查都有且同类型""拦停只有那五列""拦停一页只有 items/total"；② `BlockedRowsSqlTest` 追加 2 条——`line_count` 子查询两分区**逐字同段**（出现次数必须为 2，抄漏一侧即红）、`episode_index` 只许出现在复查分区；③ `BlockedItemDto` 的 KDoc 由一行改为说明"少列是有意的 / 「来源未知」是 DTO 真没这一列 / 加列要动 `getBlockedRows` SELECT、`BlockedRow`、这里、`BlockedCard` 四处"。有牙证据（四条变异，**每条跑前先 `rm -rf app/build/test-results/testReleaseUnitTest`**，只允许能编译的变异进证据链）：M1 给 `BlockedItemDto` 加 `episodeCount: Int` ⇒ `拦停分区只声明页面上用得上的五列` 单红（`tests=3 failures=1`，消息 `expected:<[…collectedAt]> but was:<[…collectedAt, episodeCount]>`）；M2 给 `BlockedPageDto` 加 `scanned: Int` ⇒ `拦停一页只有条目和总数两样东西` 单红（`failures=1`）；M3b 把那一列改成 `episodeCount: String`（类型与 `ReviewItemDto` 不一致）⇒ `每一列复查都有且同类型` + `只声明五列` 双红（`failures=2`）；M4 把拦停查询的 `AND l.deleted = 0` 去掉 ⇒ `两分区的线路数子查询逐字相同` 红（实测 `expected:<2> but was:<1>`）。**取证教训**：M3 的第一版把 `year: String` 改成 `Any`，`:app:compileReleaseKotlin` 直接失败、XML 根本不会重写，而我 grep 到的是上一轮遗留的旧文件，差点把"编译失败"报成"测试变红"——已当面向用户更正，并改跑可编译的 M3b。复原后 `Dtos.kt` md5 `4c5f5d25c2741daa5a03a3d994852c98`、`Daos.kt` md5 `c842d1c825a3d4605f1d1d5727961a9f`，与变异前逐字节相同。
- **本轮回归口径**：`:app:testReleaseUnitTest` **57 类 / 525 条 / 0 失败 / 0 错误**（518 + Ruling I 新增 2 + Ruling M 新增 5，与新增数逐条对得上），`:tools:trainer:test` **36 条 / 0 失败**，`lintRelease` **0 error**。`assets/filter_model.txt` 仍未动。**未 push、未打 tag、未 bump 版本。**

---

## 计划自审（writing-plans 三查，逐条对着 spec 复核过）

**① spec 覆盖**——spec 每一节都指得到 Task：

| spec 小节 | Task |
|---|---|
| §2 方案 A（加权 n-gram、纯 Kotlin、零依赖、可解释） | T1 特征域 + T2 打分/理由 + Global Constraints ⑤ |
| §3 特征域只用归一标题、简介不进模型 | T1（`FilterFeaturesTest` 6 条）；理由的可执行守卫在 T4（教材只喂标题） |
| §4 教材：两份裁决源、分层、折叠、冲突剔除 | T4（规模锚点 111/106、23/21、88/85、187/179、92/3、0 重名、871） |
| §5 学习器：`ln(负率/正率)`、α=0.5、`min_support=1`、`max_features=1500`、每 5 留 1 | T5（`LearnerTest` + `TrainingCorpusTest` + `SharedSourceTest`） |
| §6 回测报告与放行线（用户在报告上画线） | T5 Step 6/7（`backtest.md` 阈值曲线 + 出厂关闭那一行） |
| §7 阶段一（复查页排序 + 角标，只标不拒） | T7（算分接线）+ T10（分区） |
| §8 阶段二（入库口拦停、`status=0 AND deleted=0`、配额、判重护栏） | T8（SQL 与护栏）+ T9（闸门与配额）+ Task 0 的取证硬断言 |
| §8.5 拦停可查可一键复活 | T8（`releaseBlocked` 幂等 + 线路不动）+ T10（放行按钮，不二次确认） |
| §9 体积 ≤128 KB / 零新依赖 / APK 增量豁免 | T5 Step 7（写后测字节）+ T6 Step 1（出厂门）+ T11 Step 4（增量报数） |
| §10 重训是显式动作、绝不静默更新模型 | `:tools:trainer:train` 只能手动跑（没有 worker、没有网络）；T5 Step 3 的 `check(阈值不可达)` 拒绝交坏货 |
| 四项裁定 ①两阶段 ②电脑训随包走 ③零误杀 ④方案 A | 分别落在 T7/T9、T3+T5、T6、T1+T2 |

**② 占位符扫描**——全文无 TBD / TODO / "similar to Task N" / "add appropriate error handling"；每个 Step 都带可执行命令与期望输出。`decideStatus`、`suspectOf`、`suspectBadge` 之类的名字在 T2/T7/T9 的 Produces 里各只出现一次定义、其余都是引用。

**③ 类型与命名一致性**——逐条核过：`FilterDecision.{COLLECT, BLOCK, OVER_QUOTA_COLLECT}`（T2 定义，T9 消费）；`FilterModel.{ASSET, DISABLED_THRESHOLD, WEIGHTS_MARKER, UNSCORED, EMPTY, parse, score, z, topReason, blocked, decide, suspectOf}`（T2/T7 定义，T5/T6/T7/T9 消费）；`CollectResult.blocked: Int`（T9 定义）与 `outputData()` 里的 `"blocked"` 键同名；`BlockedItemDto` / `BlockedPageDto`（T8 定义）与 `ReviewUiState.blocked/blockedTotal`、`BlockedCard`（T10）字段一致；`TrainingCorpus.build(): Corpus` / `Learner.grow(pos, neg, params): List<Feature>` / `Learner.render(features, meta): String`（T4/T5）与 T5 Step 里 main 的调用形状一致。

**已知取舍（不是遗漏）**：

1. **配额口径是"每段"不是"每轮"**（T9 详述）：分段续跑每段新建 `CollectorService`，实例字段归零。改成就地持久化要动 DataStore，超出本 Task 范围。
2. **阶段二恒真的那几条断言靠负向对照兜**（T6 Step 1 的阈值 0.0、T8 Step 1 的两处 unfiltered 对照、T11 Step 6 的冒烟）：出厂阈值不可达 ⇒ 大量断言天然为真，没有对照就是假绿。
3. **不新建任何脚本文件**：SQL 验真走 Kotlin（T8），训练器走 `:tools:trainer` 生产模块（T3/T5），取证走 adb + `platform-tools/sqlite3.exe` 命令行（T11）。
4. **UI 只动复查页**，且出厂态整块分区不渲染（T10），以满足「UI 不变」硬约束。
5. **`assets` 里那两枚 `-wal/-shm` 残留**要用户授权才删（T6 Step 5）；本计划不擅自删除不属于我的文件。

---

## 待用户定夺（开工前需要答复，不阻塞本计划评审）

1. `docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv`（187 行标注）是否提交进仓库？T4 的教材直接读它，不提交的话训练器在别人的工作机上跑不出同一份模型。
2. spec 的 4 处就地修订（含 §6「折叠计数」小节的「谢文东 一族占 7 行」→ 实测 6 行 / 6 个不同归一题名 / 折 5 对；正样本 879 行 = 871 题名）是否与计划一起提交？
3. `app/src/main/assets/redtv.db-wal`（0 B）与 `redtv.db-shm`（32768 B）是否授权删除？T6 的 assets 卫生门现在就是红的。
4. T11 Step 6 的阶段二冒烟（临时改阈值 + debug 包 + 只动 `emulator-5556`）做不做？

