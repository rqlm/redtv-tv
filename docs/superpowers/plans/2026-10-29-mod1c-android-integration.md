# MOD-1C Android 接入（计划 B）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把计划 A 产出的 `model_int8.onnx` + `vocab.txt` 接进 app：简介够长走 ONNX 三态判定，简介不足或模型缺失退回旧 n-gram 题名通道；三态落库、目录过滤、存量补判、trainer 同步切换。

**Architecture:** 新增四个纯 Kotlin 类（`Mod1Text` / `BertTokenizer` / `Mod1Model` / `FilterRouter`），一律不 import Android——`:tools:trainer` 编同一份、JVM 单测直接跑。Android 侧只在 `FilterModelSource` 负责读 assets 与熔断。三态由 `tb_video.mod1_state` 落库，只给目录读路径加过滤，判重/普查路径原样保留。

**Tech Stack:** Kotlin 1.9.22 / AGP 8.2 / Gradle 8.7 / JDK 17 / Room 2.6.1 / WorkManager / ONNX Runtime Android 1.20.0。

**Spec:** `docs/superpowers/specs/2026-10-29-mod1c-onnx-electra-design.md`（§3 契约、§6 安卓接入、§7 验收、§8 回退）

## Global Constraints

- 红线：非红色主题一律不收；「在片单」≠保留理由；内容裁决权在用户；零误杀承诺不变。
- 优化指令：性能/体积/去死代码三线优化；硬约束**功能不变 + UI 不变**；D11 已获批只改复查页角标那一句**措辞**，卡片布局、焦点顺序、条目结构不动。
- 体积：交付包 ≤35 MB；交付 ABI 只有 `arm64-v8a` + `armeabi-v7a`；`x86_64` 只给雷电验证包，**不进交付件**。
- 门禁：`lintRelease` 只看 error 是否为 0（warning 数以实跑为准，不为清零去动）；构建钉 Gradle 8.7 + JDK 17，升级提示一律不接受。
- 阈值写死：符合线 `0.85`、不符合线 `0.25`，任何测试不得为了让某一批过而改这两个数。
- 旧模型的 `blockThreshold` 保持 `1.01`（永不拦停）：它只作题名兜底与解释性参考，新通道才拦。
- git：未经明确要求不 `push`、不打 tag、不改 git config；提交一律 `git -c user.name=redtv-dev -c user.email=dev@redtv.local commit`；禁止 `git add -A` / `git add .`，只按名 add；工作区根 `agents.md` 不在仓库里、永不 add。
- 密钥：`~/tools/redtv-release.keystore`、`~/.gradle/redtv-signing.properties` 归用户，我不读不写。
- 设备：只用雷电；动设备前先确认备份可用；`127.0.0.1:5555` 是外来 `com.jiandian` 实例，禁止触碰；没有验证过的备份绝不卸载或 `pm clear`。
- 生成件不许手改：`review_purges.tsv`、`mod1_corpus.tsv`、`filter_model.txt`、`backtest.md`、`retrain_history.tsv`。
- 本计划**不新建任何脚本文件**；所有 shell 都是可复制的命令行（与记忆里「不新建脚本」的约定不冲突）。
- 本体资产由计划 A 产出并已提交：`app/src/main/assets/mod1/model_int8.onnx`、`app/src/main/assets/mod1/vocab.txt`、`app/src/test/resources/mod1/parity.tsv`、`docs/superpowers/specs/evidence/2026-10-29-mod1c/tokenizer_config.json`。**计划 B 不再重训、不改阈值、不改这三个文件的字节。**

---

## 文件结构

**新增（app，纯 Kotlin，无 Android import）**

| 文件 | 职责 |
|---|---|
| `app/src/main/java/com/redtv/tv/core/spider/Mod1Text.kt` | 384 字截断的清洗入口（唯一实现是 `FilterFeatures.clean`） |
| `app/src/main/java/com/redtv/tv/core/spider/BertTokenizer.kt` | vocab.txt → WordPiece → input_ids（与 HF 逐 token 对齐） |
| `app/src/main/java/com/redtv/tv/core/spider/Mod1Model.kt` | `Mod1Scorer` 接口 + ORT 会话与 softmax |
| `app/src/main/java/com/redtv/tv/core/spider/FilterRouter.kt` | `Verdict` + 三态唯一判定 + 旧通道兜底 |
| `app/src/main/java/com/redtv/tv/core/spider/Mod1BackfillService.kt` | 存量补判：游标、分批、写闸 |
| `app/src/main/java/com/redtv/tv/core/spider/Mod1Scheduler.kt` | 一次性补判工单的排布判据 |

**新增（测试）**

`Mod1CleanTest`、`Mod1TokenizerParityTest`、`FilterRouterTest`、`DaosMod1GuardTest`、`Mod1BackfillPlanTest`（纯逻辑）、`Migration2To3SqlTest`（sqlite-jdbc 跑 SQL）。

**修改**

`FilterFeatures.kt`（`clean` 参数化）、`FilterModelSource.kt`（双资产 + 熔断）、`Entities.kt`（新列）、`Daos.kt`（投影 + 目录过滤 + 补判两条 SQL）、`AppDatabase.kt`（v3）、`AppMigrations.kt`（`V2_TO_V3`）、`CollectorService.kt`（三态写库）、`CollectWorker.kt`（新 Worker + 工厂）、`RedtvApp.kt`（排工单）、`Dtos.kt`（字段语义反转）、`LocalRepository.kt`（只对页内行跑推理）、`ReviewWindow.kt`（判据换列）、`ReviewScreen.kt`（角标换措辞）、`ReviewViewModel.kt`（排序）、`app/build.gradle.kts`、`tools/trainer/build.gradle.kts`、`ScoreLibrary.kt`、`ReviewQueue.kt`、`ReviewSession.kt`、`Retrain.kt`。

---

## Task B1: 依赖、ABI 与构建开关

**Files:**
- Modify: `app/build.gradle.kts`
- Modify: `app/proguard-rules.pro`

**Interfaces:**
- Produces: `BuildConfig.MOD1_ENABLED`（B6 读）；`:app` 能加载 `ai.onnxruntime.*`；交付包只含两套 ABI。

- [ ] **Step 1: 加依赖与 ABI 过滤**

在 `android { defaultConfig { ... } }` 里，`versionName` 之后加：

```kotlin
        // 交付只带两套 ABI；雷电验证包用 -Pmod1.abix86=true 额外加 x86_64，不进交付件
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
        if ((project.findProperty("mod1.abix86") as String?)?.toBoolean() == true) {
            ndk { abiFilters += "x86_64" }
        }
```

在 `buildFeatures { compose = true }` 里补一行：

```kotlin
        buildConfig = true
```

在 `defaultConfig` 末尾加构建开关（默认开，只有显式 `-Pmod1.onnx=false` 才关）：

```kotlin
        val mod1Onnx = (project.findProperty("mod1.onnx") as String?)?.toBoolean() ?: true
        buildConfigField("boolean", "MOD1_ENABLED", mod1Onnx.toString())
```

在 `dependencies { ... }` 里加：

```kotlin
    // ONNX Runtime：full 包（mobile 包 op 集不确定，省的体积不值得），1.20.0 起 minSdk 21 可用
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
```

- [ ] **Step 2: R8 保留 JNI 入口**

在 `app/proguard-rules.pro` 末尾加：

```proguard
# ONNX Runtime 通过 JNI 反查这几个类/方法，R8 裁掉就是运行时 UnsatisfiedLinkError
-keep class ai.onnxruntime.** { *; }
-keepclassmembers class ai.onnxruntime.** { *; }
```

- [ ] **Step 3: 首次联网填充缓存，再用 --offline 复跑**

```bash
./gradlew :app:compileDebugKotlin
./gradlew --offline :app:compileDebugKotlin
```

预期：第一条联网下载 `onnxruntime-android`；第二条 `BUILD SUCCESSFUL`（证明离线仓库已补齐，后续所有命令继续带 `--offline`）。

若出现 `More than one file was found with OS independent path 'META-INF/...'`：把报错里那一行原始路径原样加进 `packaging { resources.excludes += "<路径>" }`，重跑本步，把该路径记进 Step 5 的提交说明。

- [ ] **Step 4: 冒烟：现有全量单测不受影响**

```bash
./gradlew --offline :app:testDebugUnitTest
```

预期：与改造前同样的套件数、0 failures 0 errors（读数记在报告里，不写进测试断言）。

- [ ] **Step 5: 提交**

```bash
git add app/build.gradle.kts app/proguard-rules.pro
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "build(mod1c): 接入 ONNX Runtime、ABI 过滤与 mod1.onnx 开关"
```

---

## Task B2: `FilterFeatures.clean` 参数化（旧路径字节不变）

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/spider/FilterFeatures.kt`
- Test: `app/src/test/java/com/redtv/tv/core/spider/Mod1CleanTest.kt`

**Interfaces:**
- Produces: `FilterFeatures.Cleaned(text: String, effectiveChars: Int)`；`FilterFeatures.clean(title, rawDesc, maxChars, stripTitle): Cleaned`。B3 的 `Mod1Text`、B5 的 `FilterRouter` 直接消费。

- [ ] **Step 1: 写失败测试（新签名 + 旧口径不动）**

```kotlin
package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Test

class Mod1CleanTest {

    @Test fun `384 档不做剥片名，前缀原样保留`() {
        val raw = "本剧讲述" + "抗战".repeat(150) + "（2019）"
        val c = FilterFeatures.clean("抗战", raw, 384, stripTitle = false)
        assertEquals(384, c.text.length)
        assertEquals(c.text.count { it == '抗' || it == '战' }, c.effectiveChars)
    }

    @Test fun `200 档仍然剥片名并删结尾年份`() {
        val raw = "《亮剑》是一部抗战剧（2005）"
        val c = FilterFeatures.clean("亮剑", raw, 200, stripTitle = true)
        assertEquals(false, c.text.contains("亮剑"))
        assertEquals(false, c.text.contains("2005"))
    }

    @Test fun `实体与 HTML 的处理顺序与旧实现一致`() {
        val raw = "<p>A&amp;B&nbsp;&#65;&hellip;</p>"
        val c = FilterFeatures.clean("", raw, 384, stripTitle = false)
        assertEquals("A&B A ", c.text)
    }

    @Test fun `有效字数只数中日韩汉字、数字、英文字母`() {
        val c = FilterFeatures.clean("", "抗战 1937，abc！", 384, stripTitle = false)
        assertEquals(4 + 4 + 3, c.effectiveChars)
    }

    @Test fun `旧 synopsisFeatures 的片段集合与有效字数走同一条清洗`() {
        val title = "亮剑"
        val raw = "《亮剑》李云龙率部抗击日军（2005）"
        val syn = FilterFeatures.synopsisFeatures(title, raw)
        val cleaned = FilterFeatures.clean(title, raw, FilterFeatures.DESC_MAX_CHARS, stripTitle = true)
        assertEquals(cleaned.effectiveChars, syn.effectiveChars)
        assertEquals(true, syn.features.all { it.startsWith(FilterFeatures.DESC_PREFIX) })
    }
}
```

- [ ] **Step 2: 跑到失败**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.Mod1CleanTest"
```

预期：`Unresolved reference: clean` / `Cleaned`，编译失败。

- [ ] **Step 3: 把清洗拆成参数化函数，旧入口改调它**

把 `FilterFeatures.kt` 里 `synopsisFeatures` 的清洗段整体替换成：

```kotlin
    /** 清洗结果：`text` 是已剥离 HTML/实体/（可选）片名/结尾年份的原文；有效字数＝[isEffective] 为真的字符数 */
    data class Cleaned(val text: String, val effectiveChars: Int)

    /**
     * 清洗的唯一实现。顺序是硬口径（换序会改变片段集合，属于静默漂移）：
     * 截 [maxChars] → 去 HTML → 数字实体 → 命名实体 → 残留实体兜底 → 再去一次 HTML
     * → （[stripTitle]）反复剥片名 → `trimEnd()` 后删结尾年份。
     *
     * 旧模型传 (200, true)：字节行为与 MOD-1B 逐字一致，由本文件的既有测试与快照钉住。
     * 新模型传 (384, false)：题名不进简介文本（训练侧就是这么喂的）。
     */
    fun clean(title: String, rawDesc: String, maxChars: Int, stripTitle: Boolean): Cleaned {
        var text = rawDesc.take(maxChars)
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
        if (stripTitle) text = stripTitle(text, title)
        text = TRAILING_YEAR.replace(text.trimEnd(), "")
        return Cleaned(text, text.count { isEffective(it) })
    }

    /** 按字母表切段：标点/空白/HTML 残渣都不进段，所以段长之和恒等于有效字数 */
    private fun segmentsOf(text: String): List<String> {
        val segments = ArrayList<String>()
        val cur = StringBuilder()
        for (c in text) {
            if (isEffective(c)) {
                cur.append(c)
            } else if (cur.isNotEmpty()) {
                segments.add(cur.toString())
                cur.setLength(0)
            }
        }
        if (cur.isNotEmpty()) segments.add(cur.toString())
        return segments
    }

    fun synopsisFeatures(title: String, rawDesc: String): Synopsis {
        val cleaned = clean(title, rawDesc, DESC_MAX_CHARS, stripTitle = true)
        val out = LinkedHashSet<String>()
        for (seg in segmentsOf(cleaned.text)) {
            for (n in SIZES) {
                if (seg.length < n) continue
                for (i in 0..seg.length - n) out.add(DESC_PREFIX + seg.substring(i, i + n))
            }
        }
        return Synopsis(out, cleaned.effectiveChars)
    }
```

删除原来 `synopsisFeatures` 里内联的切段/计数逻辑（`segments`、`total`、`out` 那一段），其余常量与 `stripTitle`/`isEffective` 原样保留。

- [ ] **Step 4: 跑到通过，并证明旧口径没漂**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.Mod1CleanTest" --tests "com.redtv.tv.core.spider.FilterFeatures*"
```

预期：全绿。`FilterFeatures` 既有套件（含简介通道那一批）一条都不能红——红了就是清洗顺序被改坏了。

- [ ] **Step 5: 变异取证（证明新测试有牙）**

把 `clean` 里的 `if (stripTitle)` 临时改成 `if (false)`，重跑 Step 4：`200 档仍然剥片名` 必须红；改回。

把 `text.count { isEffective(it) }` 临时改成 `text.length`，重跑：`有效字数只数…` 必须红；改回。

两次都要把「红→改回→绿」的读数写进报告。

- [ ] **Step 6: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/spider/FilterFeatures.kt app/src/test/java/com/redtv/tv/core/spider/Mod1CleanTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): FilterFeatures.clean 参数化，旧 200 字通道字节不变"
```

---

## Task B3: `Mod1Text` + `BertTokenizer`（50 条 parity 夹具）

**Files:**
- Create: `app/src/main/java/com/redtv/tv/core/spider/Mod1Text.kt`
- Create: `app/src/main/java/com/redtv/tv/core/spider/BertTokenizer.kt`
- Test: `app/src/test/java/com/redtv/tv/core/spider/Mod1TokenizerParityTest.kt`
- Read: `app/src/test/resources/mod1/parity.tsv`、`app/src/main/assets/mod1/vocab.txt`、`docs/superpowers/specs/evidence/2026-10-29-mod1c/tokenizer_config.json`

**Interfaces:**
- Consumes: `FilterFeatures.clean`（B2）。
- Produces: `object Mod1Text { const val MAX_CHARS = 384; fun clean(raw: String): FilterFeatures.Cleaned }`；`class BertTokenizer(vocab: List<String>, doLowerCase: Boolean = true, stripAccents: Boolean? = null, tokenizeChineseChars: Boolean = true, maxLen: Int = 384) { fun encode(text: String): IntArray }`。B4 直接消费。

- [ ] **Step 1: 先核分词器开关，别按默认值硬写**

```bash
grep -E '"(do_lower_case|strip_accents|tokenize_chinese_chars)"' docs/superpowers/specs/evidence/2026-10-29-mod1c/tokenizer_config.json
head -6 app/src/main/assets/mod1/vocab.txt
wc -l app/src/main/assets/mod1/vocab.txt app/src/test/resources/mod1/parity.tsv
```

按输出把 `BertTokenizer` 的三个默认值改成文件里的真值（`null` 表示走 HF 的派生规则：`strip_accents == null` 时跟随 `do_lower_case`）。把这三个实测值写进报告。

- [ ] **Step 2: 写 `Mod1Text`**

```kotlin
package com.redtv.tv.core.spider

/**
 * 新模型的文本入口：384 字截断、不剥片名。
 *
 * 训练侧用的就是 `clean("", raw, 384, stripTitle=False)`（计划 A 的 `common.clean`），
 * 这里一个字都不许多做——两边清洗口径一旦分叉，盒子上的分数就和训练时的分数不是一回事。
 */
object Mod1Text {

    const val MAX_CHARS = 384

    fun clean(rawDescription: String): FilterFeatures.Cleaned =
        FilterFeatures.clean("", rawDescription, MAX_CHARS, stripTitle = false)
}
```

- [ ] **Step 3: 写 parity 测试（先写、先跑红）**

```kotlin
package com.redtv.tv.core.spider

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 分词对齐夹具：Python 侧（Hugging Face `BertTokenizer`）是唯一真值。
 * 50 条真实简介的 `input_ids` 必须逐 token 相等；清洗文本与有效字数同表互校。
 */
class Mod1TokenizerParityTest {

    private val rows: List<Array<String>> by lazy {
        File("src/test/resources/mod1/parity.tsv").readLines(Charsets.UTF_8)
            .drop(1).filter { it.isNotBlank() }.map { it.split('\t') }
    }

    private val tokenizer: BertTokenizer by lazy {
        val vocab = File("src/main/assets/mod1/vocab.txt").readLines(Charsets.UTF_8)
        BertTokenizer(vocab)
    }

    @Test fun `夹具不是空的`() {
        assertEquals(50, rows.size)
    }

    @Test fun `清洗文本与有效字数逐条相等`() {
        rows.forEachIndexed { i, r ->
            val c = Mod1Text.clean(r[0])
            assertEquals("第 $i 条清洗文本", r[1], c.text)
            assertEquals("第 $i 条有效字数", r[2].toInt(), c.effectiveChars)
        }
    }

    @Test fun `input_ids 逐 token 相等`() {
        var bad = 0
        rows.forEachIndexed { i, r ->
            val expect = r[3].split(',').map { it.toInt() }
            val actual = tokenizer.encode(Mod1Text.clean(r[0]).text).toList()
            if (expect != actual) {
                bad++
                if (bad <= 3) {
                    println("第 $i 条不一致：expect=${expect.take(20)}… actual=${actual.take(20)}…")
                }
            }
        }
        assertEquals("不一致条数", 0, bad)
    }

    @Test fun `序列长度不超过 384 且首尾是 CLS SEP`() {
        rows.forEach { r ->
            val ids = tokenizer.encode(Mod1Text.clean(r[0]).text)
            assertTrue(ids.size <= 384)
            assertEquals(101, ids.first())
            assertEquals(102, ids.last())
        }
    }
}
```

- [ ] **Step 4: 跑到失败**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.Mod1TokenizerParityTest"
```

预期：`Unresolved reference: BertTokenizer`，编译失败。

- [ ] **Step 5: 实现 `BertTokenizer`（HF BasicTokenizer + WordpieceTokenizer 的逐条移植）**

```kotlin
package com.redtv.tv.core.spider

import java.text.Normalizer

/**
 * BERT WordPiece 分词器，与 Hugging Face `BertTokenizer` 的输出逐 token 对齐。
 *
 * 为什么自己写：不想为分词背 Hugging Face tokenizers 的 Android 原生库（spec §8.4）。
 * 对齐口径由 [Mod1TokenizerParityTest] 的 50 条夹具钉住——任何"看着差不多"的偏差都会在那里变红。
 *
 * 只用 `java.lang.Character` 与 `java.text.Normalizer`：Android 与桌面同名同义，所以本文件保持纯 Kotlin。
 */
class BertTokenizer(
    vocab: List<String>,
    private val doLowerCase: Boolean = true,
    stripAccents: Boolean? = null,
    private val tokenizeChineseChars: Boolean = true,
    private val maxLen: Int = Mod1Text.MAX_CHARS
) {
    private val ids: Map<String, Int> = HashMap<String, Int>(vocab.size * 2).apply {
        vocab.forEachIndexed { i, t -> put(t, i) }
    }
    private val unkId = ids.getValue("[UNK]")
    private val clsId = ids.getValue("[CLS]")
    private val sepId = ids.getValue("[SEP]")
    private val doStripAccents = stripAccents ?: doLowerCase

    private val maxInputCharsPerWord = 100

    /** [CLS] + 正文（截到 maxLen-2）+ [SEP]，不补 padding：batch=1，序列长度本就动态 */
    fun encode(text: String): IntArray {
        val pieces = ArrayList<String>()
        for (token in basicTokenize(text)) pieces += wordPiece(token)
        val body = if (pieces.size > maxLen - 2) pieces.subList(0, maxLen - 2) else pieces
        val out = IntArray(body.size + 2)
        out[0] = clsId
        for (i in body.indices) out[i + 1] = ids[body[i]] ?: unkId
        out[out.size - 1] = sepId
        return out
    }

    private fun basicTokenize(text: String): List<String> {
        var t = cleanText(text)
        if (tokenizeChineseChars) t = padChineseChars(t)
        val out = ArrayList<String>()
        for (raw in whitespaceTokenize(t)) {
            var token = raw
            if (doLowerCase) {
                token = token.lowercase()
                if (doStripAccents) token = stripAccents(token)
            }
            out += splitOnPunctuation(token)
        }
        return whitespaceTokenize(out.joinToString(" "))
    }

    /** 删控制字符与 NUL/替换符；空白统一成半角空格 */
    private fun cleanText(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (cp == 0 || cp == 0xFFFD || isControl(cp)) continue
            if (isWhitespace(cp)) sb.append(' ') else sb.appendCodePoint(cp)
        }
        return sb.toString()
    }

    /** 中文逐字切开，交给 WordPiece 逐字查表（ELECTRA 词表里没有中文词） */
    private fun padChineseChars(text: String): String {
        val sb = StringBuilder(text.length * 2)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (isChineseChar(cp)) sb.append(' ').appendCodePoint(cp).append(' ')
            else sb.appendCodePoint(cp)
        }
        return sb.toString()
    }

    private fun splitOnPunctuation(token: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < token.length) {
            val cp = token.codePointAt(i)
            i += Character.charCount(cp)
            val s = String(Character.toChars(cp))
            if (isPunctuation(cp)) {
                if (cur.isNotEmpty()) {
                    out.add(cur.toString())
                    cur.setLength(0)
                }
                out.add(s)
            } else {
                cur.append(s)
            }
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return out
    }

    /** 贪心最长匹配；整词超 100 个码点或有一段匹配不上 → 整词退成 [UNK]（与 HF 一致） */
    private fun wordPiece(token: String): List<String> {
        val cps = token.codePoints().toArray()
        if (cps.size > maxInputCharsPerWord) return listOf("[UNK]")
        val out = ArrayList<String>()
        var start = 0
        while (start < cps.size) {
            var end = cps.size
            var hit: String? = null
            while (start < end) {
                val sub = String(cps, start, end - start)
                val piece = if (start > 0) "##$sub" else sub
                if (ids.containsKey(piece)) {
                    hit = piece
                    break
                }
                end--
            }
            if (hit == null) return listOf("[UNK]")
            out.add(hit)
            start = end
        }
        return out
    }

    private fun stripAccents(text: String): String {
        val nfd = Normalizer.normalize(text, Normalizer.Form.NFD)
        val sb = StringBuilder(nfd.length)
        var i = 0
        while (i < nfd.length) {
            val cp = nfd.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.getType(cp) != Character.NON_SPACING_MARK.toInt()) sb.appendCodePoint(cp)
        }
        return sb.toString()
    }

    private fun whitespaceTokenize(text: String): List<String> =
        text.split(' ', '\t', '\n', '\r').filter { it.isNotEmpty() }

    private fun isWhitespace(cp: Int): Boolean =
        cp == ' '.code || cp == '\t'.code || cp == '\n'.code || cp == '\r'.code ||
            Character.getType(cp) == Character.SPACE_SEPARATOR.toInt()

    private fun isControl(cp: Int): Boolean = when (cp) {
        '\t'.code, '\n'.code, '\r'.code -> false
        else -> when (Character.getType(cp)) {
            Character.CONTROL.toInt(),
            Character.FORMAT.toInt(),
            Character.SURROGATE.toInt(),
            Character.PRIVATE_USE.toInt(),
            Character.UNASSIGNED.toInt() -> true
            else -> false
        }
    }

    private fun isPunctuation(cp: Int): Boolean {
        if (cp in 33..47 || cp in 58..64 || cp in 91..96 || cp in 123..126) return true
        return when (Character.getType(cp)) {
            Character.CONNECTOR_PUNCTUATION.toInt(),
            Character.DASH_PUNCTUATION.toInt(),
            Character.START_PUNCTUATION.toInt(),
            Character.END_PUNCTUATION.toInt(),
            Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
            Character.FINAL_QUOTE_PUNCTUATION.toInt(),
            Character.OTHER_PUNCTUATION.toInt() -> true
            else -> false
        }
    }

    private fun isChineseChar(cp: Int): Boolean =
        cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0x20000..0x2A6DF ||
            cp in 0x2A700..0x2B73F || cp in 0x2B740..0x2B81F || cp in 0x2B820..0x2CEAF ||
            cp in 0xF900..0xFAFF || cp in 0x2F800..0x2FA1F
}
```

- [ ] **Step 6: 跑到通过；不一致就逐条修分词器，不许改夹具**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.Mod1TokenizerParityTest"
```

预期：4 条全绿。若 `input_ids 逐 token 相等` 红，按打印的前 3 条差异判断是「清洗」「大小写/去重音」「标点切分」「中文切分」「WordPiece 回溯」哪一层，改分词器再跑；**夹具是 Python 侧真值，一个字节都不许改**。

- [ ] **Step 7: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/spider/Mod1Text.kt app/src/main/java/com/redtv/tv/core/spider/BertTokenizer.kt app/src/test/java/com/redtv/tv/core/spider/Mod1TokenizerParityTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): 384 字清洗入口与 WordPiece 分词器，50 条夹具对齐 HF"
```

---

## Task B4: `Mod1Scorer` / `Mod1Model`

**Files:**
- Create: `app/src/main/java/com/redtv/tv/core/spider/Mod1Model.kt`
- Test: `app/src/test/java/com/redtv/tv/core/spider/Mod1SoftmaxTest.kt`

**Interfaces:**
- Consumes: `BertTokenizer`（B3）。
- Produces: `fun interface Mod1Scorer { fun fit(cleanText: String): Double? }`；`class Mod1Model(vocab: List<String>, modelBytes: ByteArray, maxLen: Int = Mod1Text.MAX_CHARS, log: (String) -> Unit = {}) : Mod1Scorer, AutoCloseable`。B5/B6/B11/B12 消费。

- [ ] **Step 1: 写失败测试（只测纯逻辑，不碰 native）**

```kotlin
package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Test

class Mod1SoftmaxTest {

    @Test fun `两分类 softmax 取正类`() {
        assertEquals(0.5, Mod1Model.softmaxPositive(floatArrayOf(0f, 0f)), 1e-9)
        assertEquals(0.880797, Mod1Model.softmaxPositive(floatArrayOf(0f, 2f)), 1e-6)
        assertEquals(0.119203, Mod1Model.softmaxPositive(floatArrayOf(2f, 0f)), 1e-6)
    }

    @Test fun `极大值不溢出`() {
        assertEquals(1.0, Mod1Model.softmaxPositive(floatArrayOf(-1e30f, 1e30f)), 1e-12)
    }
}
```

- [ ] **Step 2: 跑到失败**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.Mod1SoftmaxTest"
```

预期：`Unresolved reference: Mod1Model`。

- [ ] **Step 3: 实现 `Mod1Model`**

```kotlin
package com.redtv.tv.core.spider

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.LongBuffer

/**
 * 「符合度」打分器。返回 null 表示**这一次算不了**（不是 0 分）：
 * 调用方据此回落旧 n-gram，页面不挂角标，绝不把"算不出"伪装成"算了一半像红"。
 */
fun interface Mod1Scorer {
    fun fit(cleanText: String): Double?
}

/**
 * ONNX 推理本体：懒建会话、进程内单例由 [FilterModelSource] 持有。
 *
 * 纯 Kotlin（只有 `ai.onnxruntime` 这一个外部包）：`:tools:trainer` 编这同一份，
 * 电脑上复核与盒子上拦截走的是同一段前向与同一个 softmax。
 *
 * 熔断：首次推理抛异常就把 [broken] 置真，本进程内不再重试（spec §3.3-2）；
 * 上层只会看到 [fit] 恒返 null，于是逐条回落旧通道——不会一次失败拖慢每一条采集。
 */
class Mod1Model(
    vocab: List<String>,
    modelBytes: ByteArray,
    maxLen: Int = Mod1Text.MAX_CHARS,
    private val log: (String) -> Unit = {}
) : Mod1Scorer, AutoCloseable {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(modelBytes, OrtSession.SessionOptions())
    private val tokenizer = BertTokenizer(vocab, maxLen = maxLen)

    @Volatile
    private var broken = false

    override fun fit(cleanText: String): Double? {
        if (broken) return null
        return try {
            val ids = tokenizer.encode(cleanText)
            val shape = longArrayOf(1, ids.size.toLong())
            OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { ids[it].toLong() }), shape).use { input ->
                OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { 1L }), shape).use { mask ->
                    OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size)), shape).use { types ->
                        session.run(
                            mapOf("input_ids" to input, "attention_mask" to mask, "token_type_ids" to types)
                        ).use { out ->
                            softmaxPositive((out.get(0).value as Array<FloatArray>)[0])
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            broken = true
            log("Mod1 推理失败，本进程内退回旧 n-gram：${t.javaClass.simpleName}: ${t.message}")
            null
        }
    }

    override fun close() {
        runCatching { session.close() }
    }

    companion object {
        /** 2 分类 logits → 正类（符合）概率，先减最大值再取指数 */
        fun softmaxPositive(logits: FloatArray): Double {
            val max = logits.max()
            val e0 = Math.exp((logits[0] - max).toDouble())
            val e1 = Math.exp((logits[1] - max).toDouble())
            return e1 / (e0 + e1)
        }
    }
}
```

- [ ] **Step 4: 跑到通过 + 全量单测**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.Mod1SoftmaxTest"
./gradlew --offline :app:testDebugUnitTest
```

预期：新测试绿；全量 0 failures 0 errors。**本步不构造 `Mod1Model`**：JVM 上没有 Android 版 native，真机加载在 B13 验。

- [ ] **Step 5: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/spider/Mod1Model.kt app/src/test/java/com/redtv/tv/core/spider/Mod1SoftmaxTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): Mod1Scorer 接口与 ONNX 会话（含一次失败即熔断）"
```

---

## Task B5: `FilterRouter` 三态与旧通道兜底

**Files:**
- Create: `app/src/main/java/com/redtv/tv/core/spider/FilterRouter.kt`
- Test: `app/src/test/java/com/redtv/tv/core/spider/FilterRouterTest.kt`

**Interfaces:**
- Consumes: `Mod1Text.clean`、`FilterFeatures.DESC_MIN_CHARS`、`Mod1Scorer`、`FilterModel`。
- Produces: `Verdict(state, status, fit, reason, channel, source)`；`FilterRouter.{STATE_REJECT=0,STATE_FIT=1,STATE_DOUBT=2,FIT_LINE=0.85,REJECT_LINE=0.25,MODEL_SOURCE,judge(...)}`。B6/B8/B9/B11/B12 全部消费。

- [ ] **Step 1: 写失败测试（阈值边界是重点）**

```kotlin
package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterRouterTest {

    private val legacy = FilterModel.EMPTY
    private val longSynopsis = "本剧讲述敌后武工队与日军周旋的故事".repeat(3)

    private fun judge(fit: Double?, synopsis: String = longSynopsis, scorer: Boolean = true): Verdict {
        val s = if (scorer) Mod1Scorer { fit } else null
        return FilterRouter.judge("某剧", synopsis, s, legacy)
    }

    @Test fun `符合线含边界`() {
        assertEquals(FilterRouter.STATE_FIT, judge(0.85).state)
        assertEquals(FilterRouter.STATE_DOUBT, judge(0.849).state)
        assertEquals(1, judge(0.85).status)
    }

    @Test fun `不符合线含边界且 status 归零`() {
        assertEquals(FilterRouter.STATE_REJECT, judge(0.25).state)
        assertEquals(0, judge(0.25).status)
        assertEquals(FilterRouter.STATE_DOUBT, judge(0.251).state)
        assertEquals(1, judge(0.251).status)
    }

    @Test fun `新通道不编造片段证据`() {
        val v = judge(0.93)
        assertEquals(FilterRouter.MODEL_SOURCE, v.source)
        assertEquals("", v.reason)
        assertEquals(FilterChannel.SYNOPSIS, v.channel)
    }

    @Test fun `简介不足 30 有效字时不跑模型`() {
        var calls = 0
        val s = Mod1Scorer { calls++; 0.99 }
        val v = FilterRouter.judge("某剧", "抗战", s, legacy)
        assertEquals(0, calls)
        assertEquals(1, v.status)
        assertEquals(FilterRouter.STATE_FIT, v.state)
        assertTrue(v.source != FilterRouter.MODEL_SOURCE)
    }

    @Test fun `模型没装时退回旧通道且永不拦停`() {
        val v = judge(0.99, scorer = false)
        assertEquals(1, v.status)
        assertEquals(FilterRouter.STATE_FIT, v.state)
    }

    @Test fun `推理返回 null 时退回旧通道`() {
        // 用一张会在题名上命中的旧模型：退回与不退回，source/fit 是两个完全不同的值
        val model = FilterModel(mapOf("t:某剧" to 2.0), blockThreshold = 1.01)
        val v = FilterRouter.judge("某剧", longSynopsis, Mod1Scorer { null }, model)
        assertEquals("title", v.source)
        assertEquals(1.0 - 1.0 / (1.0 + Math.exp(-2.0)), v.fit, 1e-9)
        assertEquals(1, v.status)
        assertEquals(FilterRouter.STATE_FIT, v.state)
    }

    @Test fun `推理返回 NaN 或越界时按未打分处理且不回退旧通道`() {
        // spec §3.3-3：该次 UNSCORED，不排序不拦停。**不许回落旧通道**——
        // 回落就等于替模型编一个它没给出的答案，何况旧通道还会给这条算出个像样的分
        val model = FilterModel(mapOf("t:某剧" to 2.0), blockThreshold = 1.01)
        listOf(Double.NaN, Double.POSITIVE_INFINITY, -0.1, 1.1).forEach { bad ->
            val v = FilterRouter.judge("某剧", longSynopsis, Mod1Scorer { bad }, model)
            assertEquals("fit=$bad", 1, v.status)
            assertEquals("fit=$bad", FilterRouter.STATE_FIT, v.state)
            assertEquals("fit=$bad", FilterModel.UNSCORED, v.fit, 0.0)
            assertEquals("fit=$bad", FilterChannel.SYNOPSIS, v.channel)
            assertTrue("fit=$bad", v.source.isEmpty())
        }
    }

    @Test fun `旧通道的符合度是 1 减非红置信度，仅作页面解释`() {
        val model = FilterModel(mapOf("t:总裁" to 2.0), blockThreshold = 1.01)
        // 简介不足 30 字 ⇒ 走题名
        val v = FilterRouter.judge("总裁的替身", "", Mod1Scorer { 0.99 }, model)
        val expect = 1.0 - 1.0 / (1.0 + Math.exp(-2.0))
        assertEquals(expect, v.fit, 1e-9)
        assertEquals("总裁", v.reason)
        assertEquals(1, v.status)
    }

    @Test fun `空模型时不挂角标但也不拦`() {
        val v = FilterRouter.judge("总裁的替身", "", null, FilterModel.EMPTY)
        assertEquals(FilterModel.UNSCORED, v.fit, 0.0)
        assertEquals(1, v.status)
    }
}
```

- [ ] **Step 2: 跑到失败**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.FilterRouterTest"
```

预期：`Unresolved reference: FilterRouter / Verdict`。

- [ ] **Step 3: 实现 `FilterRouter`**

```kotlin
package com.redtv.tv.core.spider

/**
 * 一次入库判定：三态（写库）、status（可见性）、符合度（页面）、以及旧通道的解释性证据。
 *
 * `source` 取值：`mod1`＝新模型；`synopsis`/`title_fallback`/`title`＝旧 n-gram 的三种来路；
 * 空串＝没算（一个特征都没命中或模型没装）。
 */
data class Verdict(
    val state: Int,
    val status: Int,
    val fit: Double,
    val reason: String,
    val channel: FilterChannel,
    val source: String
)

/**
 * 路由与三态的唯一实现（spec §3.1/§3.2）。
 *
 * 规则只有一句：**简介有效字数 ≥30 且新模型就位**才走 ONNX，否则一律退回旧 n-gram 题名通道。
 * 旧通道永不拦停——`FilterModel.blockThreshold` 恒 1.01，这是"零误杀"那半边保险丝。
 */
object FilterRouter {

    const val STATE_REJECT = 0
    const val STATE_FIT = 1
    const val STATE_DOUBT = 2

    /** 写死，不参与训练搜索（spec §4.4） */
    const val FIT_LINE = 0.85
    const val REJECT_LINE = 0.25

    const val MODEL_SOURCE = "mod1"

    fun judge(title: String, synopsis: String, mod1: Mod1Scorer?, legacy: FilterModel): Verdict {
        val cleaned = Mod1Text.clean(synopsis)
        if (mod1 != null && cleaned.effectiveChars >= FilterFeatures.DESC_MIN_CHARS) {
            // null＝模型没装或首次推理已炸：这一次退回旧通道（spec §3.3-1/2）
            val fit = mod1.fit(cleaned.text) ?: return legacyVerdict(title, synopsis, legacy)
            // 给了数但不可信（NaN/∞/越界）：按未打分处理（spec §3.3-3），**不回退旧通道**——
            // 回退等于替模型编一个它没给出的答案，旧通道还会给这条算出个像样的分
            if (!fit.isFinite() || fit !in 0.0..1.0) {
                return Verdict(STATE_FIT, 1, FilterModel.UNSCORED, "", FilterChannel.SYNOPSIS, "")
            }
            val state = when {
                fit >= FIT_LINE -> STATE_FIT
                fit <= REJECT_LINE -> STATE_REJECT
                else -> STATE_DOUBT
            }
            return Verdict(
                state = state,
                status = if (state == STATE_REJECT) 0 else 1,
                fit = fit,
                reason = "",
                channel = FilterChannel.SYNOPSIS,
                source = MODEL_SOURCE
            )
        }
        return legacyVerdict(title, synopsis, legacy)
    }

    /**
     * 旧 n-gram 兜底：分与通道仍按 `FilterModel.suspectOf` 算，**但永不拦停**。
     * `fit = 1 - 非红置信度` 只为让页面用同一个「符合度」刻度说话（复查页角标再按 100 - pct 还原）。
     */
    private fun legacyVerdict(title: String, synopsis: String, model: FilterModel): Verdict {
        val s = model.suspectOf(FilterInput(title, synopsis))
        if (s.score < 0.0) {
            return Verdict(STATE_FIT, 1, FilterModel.UNSCORED, "", s.channel, "")
        }
        val source = when {
            s.channel == FilterChannel.SYNOPSIS -> "synopsis"
            model.hasDescChannel -> "title_fallback"
            else -> "title"
        }
        return Verdict(STATE_FIT, 1, 1.0 - s.score, s.reason, s.channel, source)
    }
}
```

- [ ] **Step 4: 跑到通过**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.FilterRouterTest"
```

预期：9 条全绿。

- [ ] **Step 5: 变异取证**

把 `fit >= FIT_LINE` 改成 `fit > FIT_LINE`：`符合线含边界` 必须红；改回。
把 `cleaned.effectiveChars >= FilterFeatures.DESC_MIN_CHARS` 改成 `> 0`：`简介不足 30 有效字时不跑模型` 必须红；改回。
把 `status = if (state == STATE_REJECT) 0 else 1` 改成 `status = 1`：`不符合线含边界` 必须红；改回。
把 `if (!fit.isFinite() || fit !in 0.0..1.0) { ... }` 整段删掉：`推理返回 NaN 或越界时按未打分处理且不回退旧通道` 必须红（NaN 会落进 `when` 的 else 支变 DOUBT）；改回。
把 `?: return legacyVerdict(...)` 改成 `?: 0.0`：`推理返回 null 时退回旧通道` 必须红；改回。

- [ ] **Step 6: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/spider/FilterRouter.kt app/src/test/java/com/redtv/tv/core/spider/FilterRouterTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): FilterRouter 三态判定与旧题名通道兜底"
```

---

## Task B6: `FilterModelSource` 双资产加载与熔断

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/spider/FilterModelSource.kt`
- Test: `app/src/test/java/com/redtv/tv/core/spider/Mod1PackTest.kt`

**Interfaces:**
- Consumes: `Mod1Model`、`BuildConfig.MOD1_ENABLED`。
- Produces: `FilterModelSource.mod1(context): Mod1Scorer?`（读不到/关闭/读坏一律 null，**只尝试一次**）；`internal FilterModelSource.buildMod1(vocabText: String, modelBytes: ByteArray, log: (String) -> Unit): Mod1Scorer?`（纯函数，JVM 可测）。

- [ ] **Step 1: 写失败测试（只测纯函数，不碰 assets/native）**

```kotlin
package com.redtv.tv.core.spider

import org.junit.Assert.assertNull
import org.junit.Test

class Mod1PackTest {

    @Test fun `词表为空时判未就位`() {
        assertNull(FilterModelSource.buildMod1(vocabText = "", modelBytes = ByteArray(4), log = {}))
    }

    @Test fun `词表缺特殊符号时判未就位`() {
        val vocab = listOf("[PAD]", "[UNK]", "抗", "战").joinToString("\n")
        assertNull(FilterModelSource.buildMod1(vocab, ByteArray(4), log = {}))
    }

    @Test fun `模型字节为空时判未就位`() {
        val vocab = listOf("[PAD]", "[UNK]", "[CLS]", "[SEP]", "抗").joinToString("\n")
        assertNull(FilterModelSource.buildMod1(vocab, ByteArray(0), log = {}))
    }
}
```

- [ ] **Step 2: 跑到失败**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.Mod1PackTest"
```

预期：`Unresolved reference: buildMod1`。

- [ ] **Step 3: 改 `FilterModelSource`**

在 `object FilterModelSource {` 里补常量与缓存：

```kotlin
    const val MOD1_MODEL = "mod1/model_int8.onnx"
    const val MOD1_VOCAB = "mod1/vocab.txt"

    @Volatile
    private var mod1Cached: Mod1Scorer? = null

    @Volatile
    private var mod1Tried = false
```

在 `model(context)` 之后加：

```kotlin
    /**
     * 新通道的取用口：**只尝试一次**。
     *
     * 读不到、读坏、或构建开关关掉，都返回 null，调用方逐条回落旧 n-gram——
     * 这是"阶段二不生效"的唯一表现，不是全拦。
     */
    fun mod1(context: Context): Mod1Scorer? {
        if (!BuildConfig.MOD1_ENABLED) return null
        if (mod1Tried) return mod1Cached
        synchronized(this) {
            if (!mod1Tried) {
                mod1Cached = runCatching {
                    val vocab = context.assets.open(MOD1_VOCAB).bufferedReader().use { it.readText() }
                    val bytes = context.assets.open(MOD1_MODEL).use { it.readBytes() }
                    buildMod1(vocab, bytes, { Log.w(TAG, it) })
                }.onFailure {
                    Log.e(TAG, "MOD-1C 资产缺失或读坏，本进程退回旧 n-gram 题名通道", it)
                }.getOrNull()
                mod1Tried = true
            }
        }
        return mod1Cached
    }

    /** 纯函数版本（JVM 可测）：词表必须含四个特殊符号，模型字节必须非空 */
    internal fun buildMod1(vocabText: String, modelBytes: ByteArray, log: (String) -> Unit): Mod1Scorer? {
        if (modelBytes.isEmpty()) return null
        val vocab = vocabText.lineSequence().map { it.trimEnd('\r', '\n') }
            .filter { it.isNotEmpty() }.toList()
        if (vocab.size < 5) return null
        val required = listOf("[PAD]", "[UNK]", "[CLS]", "[SEP]")
        if (!required.all { it in vocab }) return null
        return Mod1Model(vocab, modelBytes, Mod1Text.MAX_CHARS, log)
    }
```

补 import：

```kotlin
import com.redtv.tv.BuildConfig
```

并在 `load()` 的 `report(...)` 之后什么都不加——旧通道的日志口径不动。

- [ ] **Step 4: 跑到通过**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.Mod1PackTest"
```

预期：3 条全绿。

- [ ] **Step 5: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/spider/FilterModelSource.kt app/src/test/java/com/redtv/tv/core/spider/Mod1PackTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): FilterModelSource 双资产加载，失败一次即判未就位"
```

---

## Task B7: schema v3、目录过滤与守卫单测

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/data/local/Entities.kt`
- Modify: `app/src/main/java/com/redtv/tv/core/data/local/AppMigrations.kt`
- Modify: `app/src/main/java/com/redtv/tv/core/data/local/AppDatabase.kt`
- Modify: `app/src/main/java/com/redtv/tv/core/data/local/Daos.kt`
- Create: `app/src/test/java/com/redtv/tv/core/data/local/DaosMod1GuardTest.kt`
- Create: `app/src/test/java/com/redtv/tv/core/data/local/Migration2To3SqlTest.kt`

**Interfaces:**
- Produces: `VideoEntity.mod1State`；`AppMigrations.V2_TO_V3` 与 `AppMigrations.ADD_MOD1_STATE_SQL`；`ReviewRow.mod1State`/`ReviewKeyRow.mod1State`；`VideoDao.getMod1BackfillRows` / `applyMod1`（B11 消费）；目录查询带 `mod1_state = 1`。

- [ ] **Step 1: 写守卫测试（先写、先跑红）**

```kotlin
package com.redtv.tv.core.data.local

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 目录查询守卫（spec §6.2）：`tb_video` 里带 `status = 1` 的查询必须被**分类**，
 * 目录读路径必须带 `mod1_state = 1`，判重/普查/复查路径必须不带。
 *
 * 判据是"每个查询都被分过类"，不是写死条数：以后新增一条 `status = 1` 查询，忘了归类的测试会红。
 */
class DaosMod1GuardTest {

    private val src = File("src/main/java/com/redtv/tv/core/data/local/Daos.kt").readText()

    private val catalog = setOf("getLatestBrief", "getCatalogKeys", "getBriefByIds", "getById")

    /**
     * 判重/普查/复查路径：刻意**不**过滤 mod1_state——待确认行仍是已入库条目，
     * 拦在判重之外就会被重复采集。`getMod1BackfillRows` 要读的正是还没判的那批，更不能过滤。
     *
     * 名单必须与 `Daos.kt` 里真实的 `tb_video` + `status = 1` 查询一一对应：
     * 多一个，第二条测试会 `getValue` 抛异常；少一个，第一条测试立刻报"未被归类"。
     */
    private val exempt = setOf(
        "countActive",
        "getActiveForDedup",
        "getActiveIdsByTitleYear",
        "getActiveTitleRows",
        "getActiveSingleEpisodeIds",
        "normalizeTombstoneStatus",
        "getReviewRows",
        "getReviewKeys",
        "countReviewRows",
        "getMod1BackfillRows",
        "restoreFromTombstone",
        "releaseBlocked"
    )

    /** 把 Daos.kt 按 @Query 切开，取紧随其后的 fun 名与那一段 SQL */
    private fun queries(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (chunk in src.split("@Query(").drop(1)) {
            val name = Regex("""fun\s+(\w+)\s*\(""").find(chunk)?.groupValues?.get(1) ?: continue
            val sql = chunk.substringBefore("fun ")
            if ("tb_video" in sql && "status = 1" in sql) out[name] = sql
        }
        return out
    }

    @Test fun `目录查询必须过滤 mod1_state 且清单覆盖全部 status=1 查询`() {
        val q = queries()
        assertEquals("未被归类的 status=1 查询", emptySet<String>(), q.keys - catalog - exempt)
        catalog.forEach { name ->
            assertTrue("$name 不在 status=1 查询里（改名了？）", name in q)
            assertTrue("$name 缺 mod1_state = 1", "mod1_state = 1" in q.getValue(name))
        }
    }

    @Test fun `非目录查询不许混进 mod1_state 过滤`() {
        val q = queries()
        // 这两条 UPDATE 的任务就是把状态写回 1，天然带 `mod1_state = 1` 这五个字符，不参与这条判据
        (exempt - setOf("releaseBlocked", "restoreFromTombstone")).forEach { name ->
            assertTrue("$name 不在 status=1 查询里（改名了？）", name in q)
            assertTrue("$name 不该过滤 mod1_state", "mod1_state = 1" !in q.getValue(name))
        }
    }
}
```

- [ ] **Step 2: 跑到失败**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.data.local.DaosMod1GuardTest"
```

预期：红（目录四条缺 `mod1_state = 1`）。

- [ ] **Step 3: 实体、迁移、版本号**

`Entities.kt` 的 `VideoEntity` 在 `deleted` 之后加：

```kotlin
    /** MOD-1C 三态：1 符合 / 2 待确认（已入库但不进目录）/ 0 不符合（与 status=0 同批进拦停分区） */
    @ColumnInfo(name = "mod1_state")
    val mod1State: Int = 1
```

`AppMigrations.kt` 加：

```kotlin
    /**
     * v2→v3：给 tb_video 加 MOD-1C 三态列。
     *
     * DEFAULT 必须写：不带默认值时老行是 NULL，而实体里 mod1_state 是非空 Int，读出来当场崩；
     * 默认 1 还保证"升级瞬间全部可见"，补判 Worker 之后才逐条改。
     *
     * SQL 单独抽成常量：`Migration2To3SqlTest` 用 sqlite-jdbc 在预置库的副本上跑它，
     * 这样不碰设备也能证明"老行读出来是 1"。
     */
    const val ADD_MOD1_STATE_SQL =
        "ALTER TABLE `tb_video` ADD COLUMN `mod1_state` INTEGER NOT NULL DEFAULT 1"

    val V2_TO_V3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(ADD_MOD1_STATE_SQL)
        }
    }
```

`AppDatabase.kt`：`version = 2` → `version = 3`，`.addMigrations(AppMigrations.V1_TO_V2)` → 追加 V2_TO_V3：

```kotlin
                        .addMigrations(AppMigrations.V1_TO_V2, AppMigrations.V2_TO_V3)
```

- [ ] **Step 4: 改目录查询与两处 UPDATE**

`getLatestBrief`、`getCatalogKeys`、`getBriefByIds`、`getById` 的 `WHERE` 里，`v.status = 1` 后补 `AND v.mod1_state = 1`（`getById` 没有表别名，写 `AND mod1_state = 1`）。

`restoreFromTombstone` 与 `releaseBlocked` 两条 UPDATE 补 `, mod1_state = 1`：

```kotlin
    @Query("UPDATE tb_video SET deleted = 0, status = 1, mod1_state = 1, update_time = :now WHERE id = :id")
    suspend fun restoreFromTombstone(id: Long, now: Long): Int

    /** 一键复活：只改状态。线路本来就没动，所以放行后立刻能播（T8 Step 1 实测过） */
    @Query("UPDATE tb_video SET status = 1, mod1_state = 1, update_time = :now WHERE id = :id AND deleted = 0 AND status = 0")
    suspend fun releaseBlocked(id: Long, now: Long = System.currentTimeMillis()): Int
```

- [ ] **Step 5: 复查两处投影加列、宽度改 384**

`ReviewRow` 与 `ReviewKeyRow` 各加：

```kotlin
    @ColumnInfo(name = "mod1_state")
    val mod1State: Int,
```

`getReviewRows` 的 SELECT 加 `v.mod1_state,`，`getReviewKeys` 的 SELECT 加 `v.mod1_state`；两处 `SUBSTR(v.description, 1, 200)` 一律改 `SUBSTR(v.description, 1, 384)`，并把这句注释一起改成：

```kotlin
    /**
     * 简介取前 384 字：新模型按 384 字窗口打分，投影比它窄就会算出第二个分，
     * 于是"采集时判待确认、复查页显示另一档"（两边宽度由 `ReviewSynopsisWiringTest` 钉住）。
     */
```

同步把 `getReviewKeys` 上那段"与 getReviewRows 截同一个宽度（`SUBSTR(..., 1, 200)`）"的注释里的 200 改成 384。

- [ ] **Step 6: 补判两条 SQL（B11 用，先落地便于本步一次验完）**

在 `VideoDao` 里加：

```kotlin
    /** 存量补判的一批：按 id 升序、游标可中断续跑；只判"活且可见"的行，拦停行不重复判 */
    @Query("""SELECT id, title, description FROM tb_video
        WHERE deleted = 0 AND status = 1 AND id > :afterId
        ORDER BY id ASC LIMIT :limit""")
    suspend fun getMod1BackfillRows(afterId: Long, limit: Int): List<Mod1BackfillRow>

    /** 补判写回：三态与可见性同一次落盘，避免"状态写了、可见性没写"的半截行 */
    @Query("UPDATE tb_video SET mod1_state = :state, status = :status, update_time = :now WHERE id = :id")
    suspend fun applyMod1(id: Long, state: Int, status: Int, now: Long): Int
```

并在 `Daos.kt` 顶部数据类区加：

```kotlin
/** 存量补判的一行：只要打分用的三列 */
data class Mod1BackfillRow(
    @ColumnInfo(name = "id")
    val id: Long,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "description")
    val description: String?
)
```

- [ ] **Step 7: 迁移 SQL 的离线验证**

```kotlin
package com.redtv.tv.core.data.local

import java.io.File
import java.sql.DriverManager
import org.junit.Assert.assertEquals
import org.junit.Test

/** 不碰设备：把预置片库复制一份，跑 V2→V3 那句 SQL，验默认值与老行可读 */
class Migration2To3SqlTest {

    @Test fun `加列后老行 mod1_state 一律是 1 且非空`() {
        val tmp = File.createTempFile("mod1c-mig", ".db").apply { deleteOnExit() }
        File("src/main/assets/redtv.db").copyTo(tmp, overwrite = true)
        DriverManager.getConnection("jdbc:sqlite:${tmp.absolutePath}").use { c ->
            val before = c.createStatement().executeQuery("SELECT COUNT(*) FROM tb_video").use { r ->
                r.next(); r.getInt(1)
            }
            c.createStatement().execute(AppMigrations.ADD_MOD1_STATE_SQL)
            c.createStatement().executeQuery(
                "SELECT COUNT(*) FROM tb_video WHERE mod1_state IS NULL OR mod1_state <> 1"
            ).use { r ->
                r.next(); assertEquals(0, r.getInt(1))
            }
            c.createStatement().executeQuery("PRAGMA table_info(tb_video)").use { r ->
                var notNull = -1
                var dflt: String? = null
                while (r.next()) {
                    if (r.getString("name") == "mod1_state") {
                        notNull = r.getInt("notnull")
                        dflt = r.getString("dflt_value")
                    }
                }
                assertEquals(1, notNull)
                assertEquals("1", dflt)
            }
            // 只证明"复制到的是真库"：不钉具体行数，片库行数随清退一直在动
            assertTrue("预置库副本没有行", before > 0)
        }
    }
}
```

补 `import org.junit.Assert.assertTrue`。

- [ ] **Step 8: 跑到通过 + 全量单测**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.data.local.DaosMod1GuardTest" --tests "com.redtv.tv.core.data.local.Migration2To3SqlTest"
./gradlew --offline :app:testDebugUnitTest
```

预期：守卫与迁移测试绿。全量里若有既有测试因 `ReviewRow`/`ReviewKeyRow` 多一列编译失败，按新签名补 `mod1State = 1`，不许删断言。

- [ ] **Step 9: 变异取证**

把 `getLatestBrief` 的 `AND v.mod1_state = 1` 删掉 → 守卫必须红；改回。
把 `ADD_MOD1_STATE_SQL` 的 `DEFAULT 1` 删掉 → `Migration2To3SqlTest` 必须红；改回。

- [ ] **Step 10: 让 Room 重新导出 schema 并提交**

```bash
./gradlew --offline :app:kspDebugKotlin
ls app/schemas/com.redtv.tv.core.data.local.AppDatabase/
```

预期：出现 `3.json`。随后：

```bash
git add app/src/main/java/com/redtv/tv/core/data/local/Entities.kt app/src/main/java/com/redtv/tv/core/data/local/AppMigrations.kt app/src/main/java/com/redtv/tv/core/data/local/AppDatabase.kt app/src/main/java/com/redtv/tv/core/data/local/Daos.kt app/src/test/java/com/redtv/tv/core/data/local/DaosMod1GuardTest.kt app/src/test/java/com/redtv/tv/core/data/local/Migration2To3SqlTest.kt app/schemas/com.redtv.tv.core.data.local.AppDatabase/3.json
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): schema v3 加 mod1_state，目录过滤与守卫单测"
```

---

## Task B8: 采集入库三态写库

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt`
- Test: `app/src/test/java/com/redtv/tv/core/spider/CollectorFilterGateTest.kt`（既有文件，追加/改写）

**Interfaces:**
- Consumes: `FilterRouter.judge`、`FilterModelSource.mod1`、`VideoEntity.mod1State`（B7）。
- Produces: `GateOutcome(status, mod1State, fit, blockedSoFar, overQuota)`。

- [ ] **Step 1: 改写测试（三条出口 + 待确认可见）**

把既有 `CollectorFilterGateTest` 里针对 `decideStatus(FilterInput, FilterModel, Int)` 的用例改成新签名，并补三条：

```kotlin
    private val fitAll = Mod1Scorer { 0.99 }
    private val rejectAll = Mod1Scorer { 0.10 }
    private val longSynopsis = "本剧讲述敌后武工队与日军周旋的故事".repeat(3)

    @Test fun `符合入库为可见且 mod1_state=1`() {
        val g = CollectorService.decideStatus("某剧", longSynopsis, fitAll, FilterModel.EMPTY, blockedSoFar = 0)
        assertEquals(1, g.status)
        assertEquals(FilterRouter.STATE_FIT, g.mod1State)
        assertEquals(0, g.blockedSoFar)
    }

    @Test fun `不符合拦停为 status=0 且 mod1_state=0`() {
        val g = CollectorService.decideStatus("某剧", longSynopsis, rejectAll, FilterModel.EMPTY, blockedSoFar = 3)
        assertEquals(0, g.status)
        assertEquals(FilterRouter.STATE_REJECT, g.mod1State)
        assertEquals(4, g.blockedSoFar)
    }

    @Test fun `待确认仍然入库可见`() {
        val g = CollectorService.decideStatus("某剧", longSynopsis, Mod1Scorer { 0.5 }, FilterModel.EMPTY, 0)
        assertEquals(1, g.status)
        assertEquals(FilterRouter.STATE_DOUBT, g.mod1State)
    }

    @Test fun `配额用满照收且可见为符合态`() {
        val g = CollectorService.decideStatus("某剧", longSynopsis, rejectAll, FilterModel.EMPTY, blockedSoFar = 200, quota = 200)
        assertEquals(1, g.status)
        assertEquals(FilterRouter.STATE_FIT, g.mod1State)
        assertEquals(true, g.overQuota)
        assertEquals(200, g.blockedSoFar)
    }

    @Test fun `模型没装时旧通道永不拦停`() {
        val g = CollectorService.decideStatus("总裁的替身", "", null, FilterModel(mapOf("t:总裁" to 5.0), 1.01), 0)
        assertEquals(1, g.status)
        assertEquals(FilterRouter.STATE_FIT, g.mod1State)
    }
```

- [ ] **Step 2: 跑到失败**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.CollectorFilterGateTest"
```

预期：编译失败（签名不符）。

- [ ] **Step 3: 改 `decideStatus` 与 `GateOutcome`**

替换 `decideStatus` 的实现与注释：

```kotlin
        /**
         * 入库判定（spec §6.2）：三态落库、拦停配额照旧。
         *
         * - 符合 / 待确认 → status=1 照收（待确认只是不进目录，仍是已入库条目，判重照常）；
         * - 不符合 → status=0 进拦停分区，本段计数 +1；
         * - 配额用满 → 照收，但**必须报 overQuota**：这是"模型坏了不会把片库长片能力清零"的保险丝，
         *   痕迹靠这条计数 + 日志，不许静默。
         */
        internal fun decideStatus(
            title: String,
            synopsis: String,
            mod1: Mod1Scorer?,
            legacy: FilterModel,
            blockedSoFar: Int,
            quota: Int = BLOCK_QUOTA_PER_ROUND
        ): GateOutcome {
            val verdict = FilterRouter.judge(title, synopsis, mod1, legacy)
            return when {
                verdict.status != 0 -> GateOutcome(
                    status = 1,
                    mod1State = verdict.state,
                    fit = verdict.fit,
                    blockedSoFar = blockedSoFar
                )
                blockedSoFar >= quota -> {
                    android.util.Log.w(
                        "CollectorService",
                        "《$title》判不符合但拦停配额已用满（$quota），照收"
                    )
                    GateOutcome(
                        status = 1,
                        mod1State = FilterRouter.STATE_FIT,
                        fit = verdict.fit,
                        blockedSoFar = blockedSoFar,
                        overQuota = true
                    )
                }
                else -> GateOutcome(
                    status = 0,
                    mod1State = FilterRouter.STATE_REJECT,
                    fit = verdict.fit,
                    blockedSoFar = blockedSoFar + 1
                )
            }
        }
```

`GateOutcome` 改成：

```kotlin
data class GateOutcome(
    val status: Int,
    /** 1 符合 / 2 待确认 / 0 不符合；随 status 一起写进 tb_video.mod1_state */
    val mod1State: Int = FilterRouter.STATE_FIT,
    /** 符合度；[FilterModel.UNSCORED]＝没算（旧通道空模型） */
    val fit: Double = FilterModel.UNSCORED,
    val blockedSoFar: Int,
    val overQuota: Boolean = false
)
```

- [ ] **Step 4: 改调用点与入库**

```kotlin
                        val gate = decideStatus(
                            item.name,
                            item.desc.orEmpty(),
                            FilterModelSource.mod1(context),
                            FilterModelSource.model(context),
                            blockedSoFar
                        )
                        val status = gate.status
                        blockedSoFar = gate.blockedSoFar
                        if (gate.overQuota) overQuotaSoFar++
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
                                status = status,
                                mod1State = gate.mod1State
                            )
                        )
```

拦停日志改成带符合度的版本：

```kotlin
                            if (status == 0) {
                                android.util.Log.i(
                                    "CollectorService",
                                    "《${item.name}》(${item.year.ifBlank { "-" }}) 模型判不符合（符合度 ${"%.3f".format(gate.fit)}），拦停待审（本段第 $blockedSoFar 条）"
                                )
                            } else {
                                newVideos++
                            }
```

- [ ] **Step 5: 跑到通过 + 全量**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.CollectorFilterGateTest"
./gradlew --offline :app:testDebugUnitTest
```

预期：全绿。

- [ ] **Step 6: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt app/src/test/java/com/redtv/tv/core/spider/CollectorFilterGateTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): 采集入库按三态落库，超配额照收留痕"
```

---

## Task B9: 复查队列改按库内状态筛，只对页内行跑推理

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/data/Dtos.kt`
- Modify: `app/src/main/java/com/redtv/tv/core/data/ReviewWindow.kt`
- Modify: `app/src/main/java/com/redtv/tv/core/data/LocalRepository.kt`
- Test: `app/src/test/java/com/redtv/tv/core/data/ReviewDoubtWindowTest.kt`（既有，改写）

**Interfaces:**
- Consumes: `FilterRouter.judge`、`ReviewRow.mod1State`、`ReviewKeyRow.mod1State`（B7）。
- Produces: `ReviewItemDto.redFit`（符合度）、`ReviewItemDto.mod1State`、`ReviewItemDto.withVerdict(v)`；`doubtful` 改由库内状态判定。

- [ ] **Step 1: 改写测试**

`ReviewDoubtWindowTest` 里凡是构造 `ReviewItemDto(notRedScore = 0.8)` 的地方改为 `ReviewItemDto(mod1State = 2)`，并把两条判据钉成：

```kotlin
    @Test fun `待确认进队列`() {
        assertTrue(ReviewItemDto(title = "某剧", mod1State = FilterRouter.STATE_DOUBT).doubtful)
    }

    @Test fun `符合且有豆瓣证据的不进队列`() {
        val item = ReviewItemDto(
            title = "某剧",
            doubanListed = true,
            synopsisListed = true,
            mod1State = FilterRouter.STATE_FIT
        )
        assertFalse(item.doubtful)
    }

    @Test fun `符合但证据缺口仍进队列`() {
        val item = ReviewItemDto(title = "某剧", mod1State = FilterRouter.STATE_FIT)
        assertTrue(item.doubtful)
    }
```

- [ ] **Step 2: 跑到失败**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.data.ReviewDoubtWindowTest"
```

预期：`Unresolved reference: mod1State`。

- [ ] **Step 3: 改 `Dtos.kt`**

`ReviewItemDto` 的字段区改成：

```kotlin
    /** 符合度 0~1；[FilterModel.UNSCORED]＝没算（模型没装或这一条没命中任何通道） */
    val redFit: Double = FilterModel.UNSCORED,
    /** 最像非红的那一片（去掉了通道前缀），空串＝新通道或不曾命中 */
    val notRedReason: String = "",
    /**
     * 那一片是从哪儿来的：`mod1`＝新模型（无片段证据，页面不编）/
     * `synopsis`＝旧模型简介通道 / `title_fallback`＝旧模型但本条简介不足 / `title`＝旧模型无简介通道 / 空＝没算。
     */
    val notRedReasonSource: String = "",
    /** 库内三态：1 符合 / 2 待确认 / 0 不符合（本页只列 1 与 2） */
    val mod1State: Int = FilterRouter.STATE_FIT
) {
```

`doubtful` 改成：

```kotlin
    /** 库内判「待确认」，或证据有缺口：与 SQL 的 `mod1_state = 2` 同口径 */
    val doubtful: Boolean get() = mod1State == FilterRouter.STATE_DOUBT || needsAttention
```

删掉 `DOUBT_LINE` 常量与文件末尾的 `isDoubtful(...)` 函数；`needsAttentionOf` 保留。补 import `com.redtv.tv.core.spider.FilterRouter`。

加一个把判定贴回 DTO 的函数（放 Dtos.kt 末尾）：

```kotlin
/** 把一次 [Verdict] 贴进展示字段：分数、理由、来路、三态同源，不会出现"分数是新的、理由是旧的" */
internal fun ReviewItemDto.withVerdict(v: Verdict): ReviewItemDto = copy(
    redFit = v.fit,
    notRedReason = v.reason,
    notRedReasonSource = v.source,
    mod1State = v.state
)
```

- [ ] **Step 4: 改 `LocalRepository`**

`countReviewPending()` 整段替换：

```kotlin
    /**
     * 设置页那一行报的「待查几部」：与复查页**同一判据、同一扇窗**。
     *
     * MOD-1C 起判据落在库里的 `mod1_state` 上（2＝待确认），不再逐条跑模型——
     * 1000 行 × 一次 ONNX 推理会让设置页卡二十秒，而这一行数字只需要一个 COUNT 语义的读数。
     * 新模型没就位时退回今天那句口径：游标之后有几条活条目就报几部（页面这时也不筛）。
     */
    suspend fun countReviewPending(): Result<Int> = ioResult("countReviewPending") {
        val since = reviewSinceMs()
        if (FilterModelSource.mod1(context) == null) return@ioResult db.videoDao().countReviewRows(since)
        db.videoDao().getReviewKeys(since, ReviewWindow.SCAN_LIMIT).count { key ->
            key.mod1State == FilterRouter.STATE_DOUBT || needsAttentionOf(
                key.title,
                doubanListed = DoubanDoulist.listed(context, key.title, key.year),
                synopsisListed = SynopsisGate.listed(context, key.title)
            )
        }
    }
```

`getReviewQueue()` 整段替换：

```kotlin
    /**
     * 一页复查队列（最早在前）。
     *
     * 三件事的次序不能换：
     * 1. 先按库内 `mod1_state` 与证据缺口筛窗（纯 SQL 读数，不跑模型）；
     * 2. 再用 [ReviewWindow.pick] 定这一页与游标；
     * 3. **最后**只对这一页的行跑一次路由（推理 10–30ms/条，整窗跑就是二十秒）。
     */
    suspend fun getReviewQueue(limit: Int = REVIEW_PAGE_LIMIT): Result<ReviewQueueDto> =
        ioResult("getReviewQueue") {
            val since = reviewSinceMs()
            val mod1 = FilterModelSource.mod1(context)
            val modelMissing = mod1 == null
            val queryLimit = ReviewWindow.queryLimit(modelMissing, limit)
            val rows = db.videoDao().getReviewRows(since, queryLimit).map { it.toReviewDto() }
            val picked = ReviewWindow.pick(rows, pageLimit = limit, modelMissing = modelMissing)
            val legacy = FilterModelSource.model(context)
            val items = if (modelMissing) picked.items else picked.items.map { dto ->
                dto.withVerdict(FilterRouter.judge(dto.title, dto.synopsis, mod1, legacy))
            }
            ReviewQueueDto(
                items = items,
                sinceMs = since,
                truncated = picked.truncated,
                scannedUntilMs = picked.scannedUntilMs,
                modelMissing = modelMissing
            )
        }
```

`toReviewDto` 改成无参版本（不再需要 model）：

```kotlin
    private fun ReviewRow.toReviewDto(): ReviewItemDto = ReviewItemDto(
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
        mod1State = mod1State
    )
```

删掉文件末尾的 `reasonSource(...)` 函数与随之无用的 import（`FilterChannel`、`FilterSuspect`）。补 import `com.redtv.tv.core.spider.FilterRouter`。

- [ ] **Step 5: `ReviewWindow` 注释对齐**

`pick` 的 `@param modelMissing` 注释改成：

```kotlin
     * @param modelMissing 新模型未就位：不筛，退回「列出全部新增」（今天的行为）
```

逻辑不动。

- [ ] **Step 6: 跑到通过 + 全量**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.data.*"
./gradlew --offline :app:testDebugUnitTest
```

预期：全绿。若既有测试引用 `reasonSource`、`isDoubtful`、`DOUBT_LINE`、`notRedScore`，按新名字改写；不许为了让编译过而删断言。

- [ ] **Step 7: 变异取证**

把 `getReviewQueue` 里 `picked.items.map { ... }` 改成 `rows.map { ... }`（整窗推理）：`ReviewDoubtWindowTest` 不会红——这是**性能**变异，不进单测断言；改为在报告里记录代码走查结论：推理只发生在 `picked.items` 上，行数 ≤ `REVIEW_PAGE_LIMIT`。

把 `key.mod1State == FilterRouter.STATE_DOUBT` 改成 `true`：`countReviewPending` 相关用例（若有）应变红；没有就补一条。

- [ ] **Step 8: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/data/Dtos.kt app/src/main/java/com/redtv/tv/core/data/ReviewWindow.kt app/src/main/java/com/redtv/tv/core/data/LocalRepository.kt app/src/test/java/com/redtv/tv/core/data/ReviewDoubtWindowTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): 复查队列按库内三态筛窗，只对页内行跑推理"
```

---

## Task B10: 复查页角标与排序

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/feature/settings/ReviewScreen.kt`
- Modify: `app/src/main/java/com/redtv/tv/feature/settings/ReviewViewModel.kt`
- Test: `app/src/test/java/com/redtv/tv/feature/settings/ReviewBadgeTest.kt`（既有，改写）

**Interfaces:**
- Consumes: `ReviewItemDto.redFit` / `mod1State` / `notRedReasonSource`（B9）。

- [ ] **Step 1: 改写角标测试**

```kotlin
    @Test fun `新通道只报符合度不编片段`() {
        val item = ReviewItemDto(
            redFit = 0.42,
            notRedReason = "",
            notRedReasonSource = "mod1",
            mod1State = FilterRouter.STATE_DOUBT
        )
        assertEquals("模型判待确认 · 符合度 42%", suspectBadge(item))
    }

    @Test fun `新通道判符合时也说得清分数`() {
        val item = ReviewItemDto(redFit = 0.93, notRedReasonSource = "mod1", mod1State = FilterRouter.STATE_FIT)
        assertEquals("模型判符合 · 符合度 93%", suspectBadge(item))
    }

    @Test fun `旧通道保留原句且百分比仍是疑似非红`() {
        val item = ReviewItemDto(
            redFit = 1.0 - 0.91,
            notRedReason = "总裁",
            notRedReasonSource = "title",
            mod1State = FilterRouter.STATE_FIT
        )
        assertEquals("疑似非红 91% · 题名里的「总裁」", suspectBadge(item))
    }

    @Test fun `没算就不挂角标`() {
        assertNull(suspectBadge(ReviewItemDto(redFit = FilterModel.UNSCORED, notRedReasonSource = "")))
    }
```

- [ ] **Step 2: 跑到失败**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.feature.settings.ReviewBadgeTest"
```

预期：`Unresolved reference: redFit`。

- [ ] **Step 3: 改 `suspectBadge`**

```kotlin
internal fun suspectBadge(item: ReviewItemDto): String? {
    if (item.redFit < 0.0) return null
    val pct = (item.redFit * 100).roundToInt().coerceIn(0, 100)
    if (item.notRedReasonSource == FilterRouter.MODEL_SOURCE) {
        val state = when (item.mod1State) {
            FilterRouter.STATE_FIT -> "符合"
            FilterRouter.STATE_DOUBT -> "待确认"
            else -> "不符合"
        }
        return "模型判$state · 符合度 $pct%"
    }
    if (item.notRedReason.isEmpty()) return null
    val where = when (item.notRedReasonSource) {
        "synopsis" -> "简介里的"
        "title_fallback" -> "题名（简介不足）里的"
        else -> "题名里的"
    }
    return "疑似非红 ${100 - pct}% · $where「${item.notRedReason}」"
}
```

同步把上面的 KDoc 里 "`notRedScore`" 改成 "红色证据分"→改为"符合度"，并把 `ReviewItemDto.notRedReasonSource` 的链接保留。补 import `com.redtv.tv.core.spider.FilterRouter`。

- [ ] **Step 4: 改排序**

`ReviewViewModel.load()` 里：

```kotlin
            // 符合度升序＝最像非红的在前（旧通道 fit = 1 - 非红置信度，所以顺序与改造前逐条相同）。
            // sortedWith 是稳定排序：同分仍是入库时间倒序，等于今天。
            val items = queue.items.sortedWith(
                compareBy<ReviewItemDto> { it.redFit }.thenByDescending { it.needsAttention }
            )
```

- [ ] **Step 5: 跑到通过 + 全量 + lint**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.feature.settings.ReviewBadgeTest"
./gradlew --offline :app:testDebugUnitTest
./gradlew --offline :app:lintDebug
```

预期：测试全绿；lint 不因本次改动新增 error（只看 error）。

- [ ] **Step 6: 提交**

```bash
git add app/src/main/java/com/redtv/tv/feature/settings/ReviewScreen.kt app/src/main/java/com/redtv/tv/feature/settings/ReviewViewModel.kt app/src/test/java/com/redtv/tv/feature/settings/ReviewBadgeTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): 复查页角标按三态换措辞，排序改符合度升序"
```

---

## Task B11: 存量补判 Worker

**Files:**
- Create: `app/src/main/java/com/redtv/tv/core/spider/Mod1BackfillService.kt`
- Create: `app/src/main/java/com/redtv/tv/core/spider/Mod1Scheduler.kt`
- Modify: `app/src/main/java/com/redtv/tv/core/spider/CollectWorker.kt`（新 Worker + 工厂）
- Modify: `app/src/main/java/com/redtv/tv/RedtvApp.kt`
- Test: `app/src/test/java/com/redtv/tv/core/spider/Mod1BackfillPlanTest.kt`

**Interfaces:**
- Consumes: `VideoDao.getMod1BackfillRows` / `applyMod1`（B7）、`FilterRouter.judge`、`SpiderWriteGate`。
- Produces: `Mod1BackfillService.run(): Batch`；`Mod1BackfillWorker`（`WORK_NAME = "mod1_backfill"`）；`Mod1Scheduler.scheduleIfNeeded(context)`。

- [ ] **Step 1: 写失败测试（只钉纯判据）**

```kotlin
package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Mod1BackfillPlanTest {

    @Test fun `游标只前进到本批最后一条`() {
        assertEquals(120L, Mod1BackfillService.nextCursor(0L, listOf(10L, 50L, 120L)))
    }

    @Test fun `空批不推游标`() {
        assertEquals(87L, Mod1BackfillService.nextCursor(87L, emptyList()))
    }

    @Test fun `不足一批就是跑完了`() {
        assertTrue(Mod1BackfillService.isDone(rows = 7, batch = 20))
        assertFalse(Mod1BackfillService.isDone(rows = 20, batch = 20))
    }
}
```

- [ ] **Step 2: 跑到失败**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.Mod1BackfillPlanTest"
```

预期：`Unresolved reference: Mod1BackfillService`。

- [ ] **Step 3: 写 `Mod1BackfillService`**

```kotlin
package com.redtv.tv.core.spider

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.redtv.tv.core.data.local.AppDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * 存量补判（spec §6.3）：把迁移后仍是 `DEFAULT 1` 的活条目逐批判一次，写回三态。
 *
 * 三件承重设计：
 * - **id 游标**：不用 `mod1_state` 当"已判"标记——默认值 1 与"判为符合"同形，分不开；
 * - **中断可续**：每批写完立刻落游标，工单被杀只会重跑本批，不会从头来；
 * - **写闸**：一次只写一批并持 [SpiderWriteGate]，与采集/回填不并发写 tb_video。
 */
class Mod1BackfillService(private val context: Context) {

    data class Batch(
        val done: Boolean,
        val deferred: Boolean,
        val judged: Int,
        val fit: Int,
        val doubt: Int,
        val reject: Int,
        val total: Int
    )

    suspend fun run(): Batch = withContext(Dispatchers.IO) {
        val db = AppDatabase.getDatabase(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var cursor = prefs.getLong(KEY_CURSOR, 0L)
        var judged = 0
        var fit = 0
        var doubt = 0
        var reject = 0
        val total = db.videoDao().countActive()
        val mod1 = FilterModelSource.mod1(context)
        val legacy = FilterModelSource.model(context)

        while (true) {
            coroutineContext.ensureActive()
            val rows = db.videoDao().getMod1BackfillRows(cursor, BATCH)
            if (rows.isEmpty()) {
                prefs.edit().putLong(KEY_CURSOR, cursor).putBoolean(KEY_DONE, true).apply()
                Log.i(TAG, "筛查完成 $judged/$total（符合 $fit · 待确认 $doubt · 不符合 $reject）")
                return@withContext Batch(true, false, judged, fit, doubt, reject, total)
            }
            val verdicts = rows.map { r ->
                r.id to FilterRouter.judge(r.title, r.description.orEmpty(), mod1, legacy)
            }
            if (!SpiderWriteGate.tryEnter()) {
                Log.i(TAG, "写闸忙，补判让路（已判 $judged/$total）")
                return@withContext Batch(false, true, judged, fit, doubt, reject, total)
            }
            val now = System.currentTimeMillis()
            try {
                db.withTransaction {
                    for ((id, v) in verdicts) db.videoDao().applyMod1(id, v.state, v.status, now)
                }
            } finally {
                SpiderWriteGate.leave()
            }
            cursor = nextCursor(cursor, rows.map { it.id })
            prefs.edit().putLong(KEY_CURSOR, cursor).apply()
            judged += rows.size
            fit += verdicts.count { it.second.state == FilterRouter.STATE_FIT }
            doubt += verdicts.count { it.second.state == FilterRouter.STATE_DOUBT }
            reject += verdicts.count { it.second.state == FilterRouter.STATE_REJECT }
            if (isDone(rows.size, BATCH)) {
                prefs.edit().putBoolean(KEY_DONE, true).apply()
                Log.i(TAG, "筛查完成 $judged/$total（符合 $fit · 待确认 $doubt · 不符合 $reject）")
                return@withContext Batch(true, false, judged, fit, doubt, reject, total)
            }
        }
        @Suppress("UNREACHABLE_CODE")
        Batch(false, false, judged, fit, doubt, reject, total)
    }

    companion object {
        private const val TAG = "Mod1Backfill"

        /** 文件名与完成标记要跨类读，所以是 internal：两处各抄一份字面量，抄错就变成"永远重排" */
        internal const val PREFS = "mod1"
        internal const val KEY_DONE = "backfill_done"
        private const val KEY_CURSOR = "backfill_cursor"

        /** 一批 20 条：872 条约 44 批，整轮 30–90 秒（spec §6.3） */
        internal const val BATCH = 20

        /** 游标只前进到本批最后一条；空批原样返回（不许把游标推给"没看见过的行"） */
        internal fun nextCursor(current: Long, ids: List<Long>): Long =
            if (ids.isEmpty()) current else ids.max()

        internal fun isDone(rows: Int, batch: Int): Boolean = rows < batch
    }
}
```

- [ ] **Step 4: 写 Worker 与调度**

在 `CollectWorker.kt` 末尾（`CollectWorkerFactory` 之前）加：

```kotlin
/**
 * 存量补判 Worker：一次跑完整个游标（872 条约 30–90 秒），写闸忙就 retry。
 * 进度与完成标记都在 prefs 里，工单被杀最多重跑当前一批。
 */
class Mod1BackfillWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = try {
        val batch = Mod1BackfillService(applicationContext).run()
        if (batch.deferred) {
            Result.retry()
        } else {
            Result.success(
                workDataOf(
                    "judged" to batch.judged,
                    "fit" to batch.fit,
                    "doubt" to batch.doubt,
                    "reject" to batch.reject,
                    "total" to batch.total
                )
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.e("Mod1Backfill", "补判批次异常，稍后重试", e)
        Result.retry()
    }

    companion object {
        const val WORK_NAME = "mod1_backfill"
    }
}
```

`CollectWorkerFactory.createWorker` 的 `when` 里加一行：

```kotlin
            Mod1BackfillWorker::class.java.name -> Mod1BackfillWorker(appContext, parameters)
```

新建 `Mod1Scheduler.kt`：

```kotlin
package com.redtv.tv.core.spider

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager

/**
 * 补判工单的排布判据：只排一次，完成标记落盘后不再排。
 * 用 KEEP 而不是 REPLACE：并发触发时后来者直接丢弃，绝不叠两条链抢同一个游标。
 */
object Mod1Scheduler {

    fun scheduleIfNeeded(context: Context) {
        // 文件名与键都从 Service 的常量取：两处各写一份字面量，抄错就变成"完成标记写了没人读"，每次启动都重排
        val prefs = context.getSharedPreferences(Mod1BackfillService.PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(Mod1BackfillService.KEY_DONE, false)) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            Mod1BackfillWorker.WORK_NAME,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<Mod1BackfillWorker>().build()
        )
    }
}
```

- [ ] **Step 5: 接进启动链**

`RedtvApp.onCreate()` 里 `cancelLegacyDailyCollect()` 之后加：

```kotlin
        runCatching { Mod1Scheduler.scheduleIfNeeded(this) }
            .onFailure { Log.w(TAG, "补判工单排布失败（不影响启动）: ${it.message}") }
```

补 import `com.redtv.tv.core.spider.Mod1Scheduler`。

- [ ] **Step 6: 跑到通过 + 全量**

```bash
./gradlew --offline :app:testDebugUnitTest --tests "com.redtv.tv.core.spider.Mod1BackfillPlanTest"
./gradlew --offline :app:testDebugUnitTest
```

预期：全绿。

- [ ] **Step 7: 提交**

```bash
git add app/src/main/java/com/redtv/tv/core/spider/Mod1BackfillService.kt app/src/main/java/com/redtv/tv/core/spider/Mod1Scheduler.kt app/src/main/java/com/redtv/tv/core/spider/CollectWorker.kt app/src/main/java/com/redtv/tv/RedtvApp.kt app/src/test/java/com/redtv/tv/core/spider/Mod1BackfillPlanTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): 存量补判 Worker（id 游标、写闸、20 条一批）"
```

---

## Task B12: trainer 切到 ONNX 模型

**Files:**
- Modify: `tools/trainer/build.gradle.kts`
- Create: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Mod1Scoring.kt`
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ScoreLibrary.kt`
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewQueue.kt`
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewSession.kt`
- Modify: `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Retrain.kt`
- Test: `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewQueueTest.kt`、`ScoreLibraryTest.kt`（既有，改判据）

**Interfaces:**
- Consumes: `Mod1Model` / `FilterRouter`（B4/B5）、资产 `app/src/main/assets/mod1/{model_int8.onnx,vocab.txt}`。
- Produces: `Mod1Scoring.judge(title, description): Verdict`、`Mod1Scoring.score(title, description): Double`（符合度）、`Mod1Scoring.load(root: File): Mod1Scoring`。

**关于 spec §6.4「两个模块各存一份常量并互相钉住」**：本计划让 `:tools:trainer` 直接编译 app 的 `FilterRouter.kt`（Step 1 白名单），阈值只剩**一份**常量，漂移在编译期就不可能发生——比"两份 + 一条互钉测试"更硬。这是对 spec 的**收窄实现**，不是偏离语义；B13 Step 7 的报告里要写明这一句。

- [ ] **Step 1: 白名单与依赖**

`tools/trainer/build.gradle.kts` 的 `kotlin.include(...)` 加四个 app 文件：

```kotlin
                "com/redtv/tv/core/spider/Mod1Text.kt",
                "com/redtv/tv/core/spider/BertTokenizer.kt",
                "com/redtv/tv/core/spider/Mod1Model.kt",
                "com/redtv/tv/core/spider/FilterRouter.kt",
```

`dependencies` 加：

```kotlin
    // 桌面版 ONNX Runtime：复核窗口在电脑上跑的是与盒子同一份 model_int8.onnx
    "implementation"("com.microsoft.onnxruntime:onnxruntime:1.20.0")
```

同时把文件头那句"只编这三个纯 Kotlin 文件"改成"只编这几个纯 Kotlin 文件"。

- [ ] **Step 2: 写 `Mod1Scoring`**

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import com.redtv.tv.core.spider.FilterRouter
import com.redtv.tv.core.spider.Mod1Model
import com.redtv.tv.core.spider.Mod1Scorer
import java.io.File

/**
 * 复核工具的打分口：与盒子上的 [FilterRouter.judge] 同源，不重算任何东西。
 * `score` 一律是**符合度**（越大越像红色题材），与旧版"非红置信度"方向相反。
 */
class Mod1Scoring(private val scorer: Mod1Scorer?, private val legacy: FilterModel) {

    fun judge(title: String, description: String) =
        FilterRouter.judge(title, description, scorer, legacy)

    fun score(title: String, description: String): Double = judge(title, description).fit

    companion object {
        /**
         * 从仓库根加载随包资产。模型读不到时 [scorer] 为 null，全部退回旧题名通道——
         * 与盒子上的退化路径完全一样，不给工具单独开一条"更聪明"的路。
         */
        fun load(root: File): Mod1Scoring {
            val legacy = runCatching {
                FilterModel.parse(File(root, "app/src/main/assets/filter_model.txt").readText(Charsets.UTF_8))
            }.getOrDefault(FilterModel.EMPTY)
            val vocabFile = File(root, "app/src/main/assets/mod1/vocab.txt")
            val modelFile = File(root, "app/src/main/assets/mod1/model_int8.onnx")
            val scorer = runCatching {
                if (!vocabFile.isFile || !modelFile.isFile) return@runCatching null
                Mod1Model(vocabFile.readLines(Charsets.UTF_8), modelFile.readBytes())
            }.getOrNull()
            return Mod1Scoring(scorer, legacy)
        }
    }
}
```

**不要再 import `com.redtv.tv.core.spider.FilterModelSource`**：该类 import 了 Android 的 `Context`，白名单里没有它，引进来 trainer 编译必炸。

- [ ] **Step 3: 改 `ScoreLibrary`**

- `DEFAULT_THRESHOLD = 0.90` → `DEFAULT_THRESHOLD = FilterRouter.REJECT_LINE`（0.25），注释改成"默认复审线＝不符合线（符合度 ≤0.25 判不保留）"。
- `BANDS` 改成符合度刻度：`listOf(0.00, 0.10, 0.25, 0.50, 0.75, 0.85, 0.90)`；上面那句注释「分数落在闭区间 [0.5, 1.0]，所以只列 0.5 以上的档」改成「符合度落在闭区间 [0.0, 1.0]，只列 0.5 以下的档更密（那是裁量区）」。
- `scoreAll(model: FilterModel, ...)` 改成 `scoreAll(scoring: Mod1Scoring, ...)`，函数体：

```kotlin
    fun scoreAll(scoring: Mod1Scoring, titles: List<LibraryTitle>): List<ScoredTitle> =
        titles.map { ScoredTitle(it, scoring.score(it.title, it.description), "") }
            .sortedWith(compareBy<ScoredTitle> { it.score }.thenBy { it.row.id })
```

（新通道没有片段证据，`reason` 一律空串；旧通道的片段不再进这张表，避免两套口径混排。）

- `dropped` 改成"符合度 ≤ 线"：

```kotlin
    /** 含边界：`score == threshold` 算不保留（符合度越低越该退） */
    fun dropped(scored: List<ScoredTitle>, threshold: Double): List<ScoredTitle> =
        scored.filter { it.score <= threshold }
```

- `renderTsv` 与 `renderMarkdown` 里 `it.score >= r.threshold` 改 `it.score <= r.threshold`；`renderMarkdown` 的标题句 `"复审线 score ≥ "` 改 `"复审线 符合度 ≤ "`，口径句改成：

```kotlin
            append("- 口径：分数是**符合度**（越大越像红色题材），由随包 ONNX 模型对简介打；" +
                "简介有效字数不足 30 的那条退回旧 n-gram 题名通道，该通道不参与拦停\n\n")
```

`compute`/`main` 里原来传 `FilterModel` 的地方改传 `Mod1Scoring.load(File("."))`。

`main()` 里那条范围闸要跟着换成符合度的可达区间，否则默认 0.25 一进来就被自己的 `require` 拦死：

```kotlin
    require(threshold in 0.0..1.0) { "--threshold 必须落在符合度区间 [0.0, 1.0]，当前 $threshold" }
```

- [ ] **Step 4: 改 `ReviewQueue`**

```kotlin
object ReviewQueue {

    /** 不符合线：与复查页/采集闸门同一档（`FilterRouter.REJECT_LINE`） */
    const val LINE = FilterRouter.REJECT_LINE

    fun admitted(c: Candidate): Boolean = c.row.live && c.ruled == null &&
        (c.score <= LINE || c.evidence.gap)
```

排序改成符合度升序：

```kotlin
    private val order = compareBy<Candidate> { it.score }
        .thenByDescending { it.evidence.gap }
        .thenBy { it.row.createTime }
        .thenBy { it.row.key }
```

`suspects = open.count { it.score <= LINE }`。

- [ ] **Step 5: 改 `ReviewSession.candidates()`**

```kotlin
            val v = scoring.judge(r.title, r.description)
            Candidate(
                row = r,
                score = v.fit,
                reason = v.reason,
                evidence = evidence.evidenceOf(r.title, r.year),
                ruled = ruled[key],
                channel = v.channel
            )
```

构造参数 `model: FilterModel` 换成 `scoring: Mod1Scoring`（`ReviewSession` 里所有 `model.` 调用点一并改；`rg -n "model\." tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewSession.kt` 逐个确认）。

- [ ] **Step 6: 改 `Retrain.kt` 的阈值与打分**

`LINE_090` / `LINE_075` 这两个名字带的是旧阈值，改成：

```kotlin
    const val FIT_LINE = FilterRouter.FIT_LINE
    const val REJECT_LINE = FilterRouter.REJECT_LINE
```

`rg -n "LINE_090|LINE_075" tools/trainer/src` 把每一处替换：`LINE_090` → `FIT_LINE`，`LINE_075` → `REJECT_LINE`；所有 `>= line` / `>= LINE_*` 比较改成 `<=`；报告里的 `（≥0.90）` / `（≥0.75）` 改成 `（符合度 ≤0.25）` / `（符合度 ≥0.85）`（按该行实际语义选，改完逐行读一遍）。

`m.score(FilterInput(...))` 的调用改成 `scoring.score(title, description)`（`Retrain` 的函数签名里把 `m: FilterModel` 换成 `scoring: Mod1Scoring`）。

- [ ] **Step 7: 改两套既有测试**

`ReviewQueueTest`：把 `score = 0.9` 一类构造改成符合度语义（0.9 ＝"很像红色"→ 不进队），断言按新判据；至少保留三条：

```kotlin
    @Test fun `符合度低于不符合线才进队`() { /* score = 0.10 + 无 gap → admitted */ }
    @Test fun `符合度高于不符合线且无缺口不进队`() { /* score = 0.90 → !admitted */ }
    @Test fun `证据缺口一律进队`() { /* score = 0.99 + gap → admitted */ }
```

`ScoreLibraryTest` 是**整份重写**，不是改几处断言：`scoreAll` 首参换类型后每一处调用都编译不过，而旧的「命中片段」「双通道命中 `d:` 权重」三组用例在新架构下已不成立（模型通道不产片段）。整份替换成下面这份；运行目录是仓库根（`tools/trainer/build.gradle.kts` 已把 `tasks.withType<Test>().workingDir` 钉在 `rootDir`），所以 `main()` 里的 `File(".")` 能读到 `app/src/main/assets/...`。

```kotlin
package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import com.redtv.tv.core.spider.Mod1Scorer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Q6 全库打分出表。这里只用一个按简介关键词给分的假打分器，不碰真实 ONNX 与真实库：
 * 要钉的是"排序口径（符合度升序）、阈值含边界、表里只有不保留的那批"这三件事。
 */
class ScoreLibraryTest {

    /** 32 个有效字，够 `FilterFeatures.DESC_MIN_CHARS`（30）才会被路由到模型通道 */
    private val longDesc = "乡下出生的少年十岁进城打工，二十年后再回故乡，母亲那间面馆已经关了门。"

    /**
     * 假打分器：按简介里出现的关键词给分，一个都没命中就落 fallback。
     * 键必须写成 `Mod1Text.clean` 不会动的纯中文——它收到的正是清洗后的简介。
     */
    private fun scoring(vararg pairs: Pair<String, Double>, fallback: Double = 0.50): Mod1Scoring =
        Mod1Scoring(
            Mod1Scorer { text -> pairs.firstOrNull { text.contains(it.first) }?.second ?: fallback },
            FilterModel.EMPTY
        )

    private fun t(id: Long, title: String, year: String = "2020", type: String = "", desc: String = longDesc) =
        LibraryTitle(id, title, year, type, desc)

    /** 分数：11=0.05、12=0.20、13=0.85、14 与 7 都落 fallback 0.50（同分时验 id 兜底排序） */
    private val titles = listOf(
        t(11, "总裁的契约新娘", "2021", "国产剧", longDesc + "总裁"),
        t(12, "总裁与我", "2019", "", longDesc + "契约"),
        t(13, "英雄儿女", "1964", "", longDesc + "英雄"),
        t(14, "普通名字甲", "2000", ""),
        t(7, "另一个普通", "2000", "")
    )

    private val judge = scoring("总裁" to 0.05, "契约" to 0.20, "英雄" to 0.85)

    @Test
    fun sortedByScoreAscThenIdAsc() {
        val scored = ScoreLibrary.scoreAll(judge, titles)
        assertEquals(listOf(11L, 12L, 7L, 14L, 13L), scored.map { it.row.id })
        assertTrue(scored.first().score < scored.last().score)
    }

    @Test
    fun droppedIsInclusiveAtThreshold() {
        val scored = ScoreLibrary.scoreAll(judge, titles)
        assertEquals(0, ScoreLibrary.dropped(scored, scored.first().score - 0.0001).size)
        assertEquals(1, ScoreLibrary.dropped(scored, scored.first().score).size)
        assertEquals(4, ScoreLibrary.dropped(scored, 0.50).size)
        assertEquals(scored.size, ScoreLibrary.dropped(scored, scored.last().score).size)
    }

    @Test
    fun thresholdCountsMatchDroppedSizes() {
        val scored = ScoreLibrary.scoreAll(judge, titles)
        val cuts = listOf(0.05, 0.20, 0.50, 0.85)
        val counts = ScoreLibrary.thresholdCounts(scored, cuts)
        // 字面数，不是 `dropped()` 再算一遍：两侧同源的话，dropped 里的 <= 改成 < 也照样绿
        assertEquals(listOf(1, 2, 4, 5), counts.map { it.second })
        assertTrue(counts.map { it.second }.zipWithNext().all { (a, b) -> a <= b })
    }

    @Test
    fun reasonIsNeverFabricated() {
        // 新通道没有片段证据：表里任何一行的"命中片段"都必须是空串，
        // 一旦有值就是拿旧 n-gram 的解释冒充模型输出
        assertTrue(ScoreLibrary.scoreAll(judge, titles).all { it.reason.isEmpty() })
    }

    @Test
    fun tsvCarriesEveryRowIncludingKeptOnes() {
        val r = report(ScoreLibrary.DEFAULT_THRESHOLD)
        val lines = ScoreLibrary.renderTsv(r).trimEnd().lines()
        assertEquals(1 + titles.size, lines.size)
        assertTrue(lines[0].startsWith("id\t"))
        assertTrue(lines[1].startsWith("11\t"))
        assertTrue(lines.any { it.startsWith("13\t") })
    }

    @Test
    fun markdownListsOnlyDroppedRowsAndReportsControl() {
        val r = report(0.0499)
        val md = ScoreLibrary.renderMarkdown(r)
        assertFalse(md.contains("总裁的契约新娘"))
        assertFalse(md.contains("反向对照明细"))
        assertTrue(md.contains("反向对照"))
        assertTrue(md.contains("不保留 **0 部**"))
    }

    @Test
    fun markdownSecondRowAppearsWhenThresholdRaises() {
        val r = report(0.20)
        val md = ScoreLibrary.renderMarkdown(r)
        assertTrue(md.contains("总裁的契约新娘"))
        assertTrue(md.contains("总裁与我"))
        assertFalse(md.contains("英雄儿女"))
        assertTrue(md.contains("反向对照明细"))
        assertTrue(md.contains("总裁的私生子"))   // 墓碑侧同一条码路径，命中就点名
    }

    @Test
    fun emptyLibraryPrintsDashNotNaN() {
        val empty = ScoreLibrary.scoreAll(judge, emptyList())
        assertTrue(empty.isEmpty())
        val md = ScoreLibrary.renderMarkdown(
            ScoreReport("库 0 部", "模型 x", ScoreLibrary.DEFAULT_THRESHOLD, empty, empty, ScoreLibrary.BANDS)
        )
        // `100.0 * n / 0` 是 Double 除法，不抛异常、直接印 NaN% —— 所以必须钉住破折号本身
        assertTrue(md, md.contains("占活条目 —"))
        assertFalse(md.contains("NaN"))
        assertFalse(md.contains("Infinity"))
    }

    @Test
    fun `短简介退回旧题名通道，分数按 1 减非红置信度`() {
        // 旧模型在题名上命中「总裁」；简介只有 4 个字，走不到模型通道
        val legacy = FilterModel(mapOf("t:总裁" to 5.0), blockThreshold = FilterModel.DISABLED_THRESHOLD)
        val s = ScoreLibrary.scoreAll(Mod1Scoring(null, legacy), listOf(t(1, "总裁的契约新娘", desc = "乡下少女")))
            .single()
        assertEquals(1.0 - 1.0 / (1.0 + Math.exp(-5.0)), s.score, 1e-9)
    }

    @Test
    fun `口径行要说清分数是模型的符合度`() {
        val md = ScoreLibrary.renderMarkdown(report(0.20))
        assertTrue("口径行还在说旧 n-gram：$md", md.contains("符合度"))
        assertFalse(md.contains("非红置信度"))
    }

    /**
     * 真模型冒烟：同一题名的两条，一条空简介、一条长简介，交随包 ONNX 后必须打出不同的分。
     * 一旦 `readTitles` 没把 description 读回来，两条会一模一样。
     */
    @Test
    fun `readTitles 把 description 读回来交给模型`() {
        val db = File(System.getProperty("java.io.tmpdir"), "redtv-score-desc-${System.nanoTime()}.db")
        LibrarySource.connect(db).use { conn ->
            SqliteFixture.create(conn)
            SqliteFixture.insertSite(conn, 1L, "极速")
            SqliteFixture.insertVideo(conn, 21L, "甲乙丙丁戊", "2001", description = "")
            SqliteFixture.insertVideo(conn, 22L, "甲乙丙丁戊", "2001", description = longDesc)
        }
        val out = File(System.getProperty("java.io.tmpdir"), "redtv-score-desc-out-${System.nanoTime()}")
        try {
            val m = Class.forName("com.redtv.tv.trainer.ScoreLibraryKt")
                .getMethod("main", Array<String>::class.java)
            m.invoke(null, arrayOf("--db", db.path, "--out", out.path, "--threshold", "0.25"))
            val rows = File(out, "q6_score_full.tsv").readText(Charsets.UTF_8)
                .trimEnd().lines().drop(1).associate {
                    val c = it.split('\t')
                    c[0] to c[4]
                }
            assertEquals(2, rows.size)
            assertNotEquals(
                "同一题名、只有简介不同 ⇒ 分数必须不同（两边都是 ${rows.getValue("21")} 就是没把简介交给模型）",
                rows.getValue("21"), rows.getValue("22")
            )
        } finally {
            db.delete()
            out.deleteRecursively()
        }
    }

    private fun report(threshold: Double) = ScoreReport(
        libraryLabel = "测试库 5 部",
        modelLabel = "测试模型",
        threshold = threshold,
        scored = ScoreLibrary.scoreAll(judge, titles),
        control = ScoreLibrary.scoreAll(judge, listOf(t(99, "总裁的私生子", "2022", "港台剧", longDesc + "总裁"))),
        thresholds = ScoreLibrary.BANDS
    )
}
```

被删掉的三组旧用例（`reasonIsTheTopWeightedFragment`、`带简介的条目走简介通道…`、`空简介仍走题名兜底，逐位不变`）判据在 B5 的 `FilterRouterTest` 与上面两个新用例里已经覆盖：路由只做一次，测试不该在打分工具里再抄一遍。

- [ ] **Step 8: 跑 trainer 全量**

```bash
./gradlew --offline :tools:trainer:test
```

预期：全绿（结案基线 347 tests 量级；具体数以实跑为准，不写死进断言）。

- [ ] **Step 9: 冒烟：`scoreLibrary` 在真库上跑通**

```bash
./gradlew --offline :tools:trainer:scoreLibrary -Pdb=<导出的 redtv-*.db> -Pout=C:/tmp/mod1c/q6
head -3 C:/tmp/mod1c/q6/*.tsv
```

预期：表头含 `score`（符合度），前几行分数接近 0（最像红色的排前面）。把「模型就位与否」与总条数写进报告。

- [ ] **Step 10: 提交**

```bash
git add tools/trainer/build.gradle.kts tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Mod1Scoring.kt tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ScoreLibrary.kt tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewQueue.kt tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewSession.kt tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Retrain.kt tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewQueueTest.kt tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ScoreLibraryTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): trainer 复核口切到 ONNX 符合度语义"
```

---

## Task B13: 门禁、出包与雷电设备轮

**Files:**
- Modify: `app/build.gradle.kts`（versionCode / versionName）
- Create: `docs/superpowers/specs/evidence/2026-10-29-mod1c/device-round.md`

**Interfaces:**
- Consumes: 前面全部任务。

- [ ] **Step 1: 全量门禁**

```bash
./gradlew --offline :app:testDebugUnitTest
./gradlew --offline :tools:trainer:test
./gradlew --offline :app:lintRelease
```

预期：单测两套全绿（读数记报告）；`lintRelease` **error = 0**（warning 数照实记，不动）。

- [ ] **Step 2: bump 版本并出交付包**

`app/build.gradle.kts`：`versionCode = 82`、`versionName = "0.4.78-offline"`。

```bash
./gradlew --offline :app:assembleRelease
mkdir -p /c/tmp/mod1c/dist
cp app/build/outputs/apk/release/app-release.apk /c/tmp/mod1c/dist/redtv-0.4.78-offline-arm64.apk
ls -l /c/tmp/mod1c/dist/ && md5sum /c/tmp/mod1c/dist/*.apk
```

预期：交付件字节数 ≤ 35 MB（35 × 1024 × 1024 = 36,700,160）。**必须当场复制出去**：下一步的雷电包会覆盖同一个输出路径，交付件只剩这份副本。把实测字节数与 md5 记进报告。

- [ ] **Step 3: 包内不变量核对（对交付件副本）**

```bash
unzip -l /c/tmp/mod1c/dist/redtv-0.4.78-offline-arm64.apk | grep -E "lib/|assets/mod1/"
```

预期：`lib/arm64-v8a/`、`lib/armeabi-v7a/` 各含 `libonnxruntime.so`（或 `libonnxruntime4j_jni.so`），**没有** `lib/x86_64/`；`assets/mod1/model_int8.onnx`、`assets/mod1/vocab.txt` 各一条。

```bash
unzip -p /c/tmp/mod1c/dist/redtv-0.4.78-offline-arm64.apk assets/mod1/model_int8.onnx | md5sum
md5sum app/src/main/assets/mod1/model_int8.onnx
```

预期：两个 md5 相同。

- [ ] **Step 3b: 单独出雷电包（含 x86_64，不进交付件）**

雷电是 x86_64 机器：交付件里没有那套 native，装上会在加载 ORT 时崩。所以设备轮必须用另一个包，**它永远不进交付件、不进归档**。

```bash
./gradlew --offline :app:assembleRelease -Pmod1.abix86=true
cp app/build/outputs/apk/release/app-release.apk /c/tmp/mod1c/dist/redtv-0.4.78-offline-emu.apk
unzip -l /c/tmp/mod1c/dist/redtv-0.4.78-offline-emu.apk | grep "lib/x86_64/"
md5sum /c/tmp/mod1c/dist/redtv-0.4.78-offline-emu.apk
```

预期：`lib/x86_64/` 下有 ORT 的 .so；两套 arm ABI 仍在（同一份代码，只多一套）。两个 APK 的 md5 必然不同——报告里分开记，别拿 emu 的 md5 当交付件。

- [ ] **Step 4: 安装到雷电（动设备前先确认备份可用）**

先验回退通道（spec §8.1）：打开设备的设置页「片库备份」分组，导出一次并确认落盘（记路径与字节数）。**加列会改 Room schema 哈希，旧包不能覆盖安装**，没有可用备份就不许装。

```bash
adb devices
adb -s <serial> install -r /c/tmp/mod1c/dist/redtv-0.4.78-offline-emu.apk
adb -s <serial> shell dumpsys package com.redtv.tv | grep -E "versionName|versionCode"
adb -s <serial> logcat -c
```

预期：versionName 0.4.78-offline / versionCode 82；安装是覆盖升级（数据保留）。

补判前的库内前值要先量下来：`LibraryBackup` 导出的库拉到本机，用 platform-tools 自带 `sqlite3.exe` 查，**别用首页表头当分母**（表头是当前页统计，不是库内条数）：

```bash
adb -s <serial> exec-out run-as com.redtv.tv cat files/redtv.db > /c/tmp/mod1c/q6/before.db   # 或走备份导出件
sqlite3 /c/tmp/mod1c/q6/before.db "SELECT COUNT(*) FROM tb_video WHERE status=1 AND deleted=0;"
```

预期：得到补判前的可见条数（当前片库口径约 872，**以实查为准，不写死**）。

- [ ] **Step 5: 设备轮七项取证（spec §7.3）**

按顺序做，每项都留日志或截图，写进 `device-round.md`：

1. **补判完成数**：等 1–3 分钟，`adb -s <serial> logcat -d -s Mod1Backfill` → 必须出现 `筛查完成 N/M（符合 x · 待确认 y · 不符合 z）`，记 N/M 与三态分布（spec §8.2 要的 872 条参考分布就是这三个数）；
2. **首页可见数变化**：补判后再拉一次库，`SELECT COUNT(*) FROM tb_video WHERE status=1 AND deleted=0 AND mod1_state=1;`，与 Step 4 的前值一起写进报告；首页表头数字只作旁证（它按当前页统计，不是全库）；
3. **复查页两族计数**：进设置 → 采后复查，记「待查」数字与拦停分区总数；
4. **实采一条非红 → 被拦**：触发一次采集或等定时触发，`logcat -d -s CollectorService | grep 判不符合` 出现至少一条，且该条不在首页；
5. **实采一条抗战剧 → 正常入库**：`grep 模型判不符合` 里**没有**它，且首页搜得到；
6. **待确认不出现在首页与搜索结果**：从复查页找到一条角标含「待确认」的条目，首页搜索它的片名 → 0 条；
7. **FATAL 0**：`adb -s <serial> logcat -d | grep -c "FATAL EXCEPTION"` → 0。

另记一条：`logcat -d -s FilterModelSource` 必须出现 `过滤模型就位`（旧模型）与**没有**「MOD-1C 资产缺失」；新通道就位与否以首条采集的判定为准。

- [ ] **Step 6: 回退开关冒烟（同版本内）**

```bash
./gradlew --offline :app:assembleRelease -Pmod1.onnx=false -Pmod1.abix86=true
```

预期：能出包（`BuildConfig.MOD1_ENABLED=false`）；**不必装机**，只在报告里记「开关可编译、可在同版本内关掉新通道」。

- [ ] **Step 7: 写设备轮报告并提交**

`docs/superpowers/specs/evidence/2026-10-29-mod1c/device-round.md` 至少包含：

- 版本×机型×轮次、上面七项的落地数；
- **交付件**的字节数与 md5（与 emu 包分开两行，注明 emu 包含 x86_64、不进交付）；
- `lib/` 清单、两条日志摘录（补判完成行、采集判定行）；
- 补判前/后的库内条数（两条 sqlite 查询的原句与读数）；
- 一句对 spec §6.4 的收窄说明：`ReviewQueue` / `ScoreLibrary` / `Retrain` 三处阈值都直接引用 `FilterRouter` 那一份常量（trainer 编译同一份源码），因此不存在"两份常量互钉"的需要，常量漂移在编译期即不可能。

```bash
git add app/build.gradle.kts docs/superpowers/specs/evidence/2026-10-29-mod1c/device-round.md
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "chore(mod1c): bump v0.4.78-offline，设备轮七项取证"
```

**不打 tag、不 push、不打包归档——交付时机由用户定。**

---

## 收口判定（计划 B 完成的标准）

1. 计划 A 的三件资产逐字节未变（`md5sum` 与 `artifact_manifest.txt` 一致）；
2. `:app:testDebugUnitTest` 与 `:tools:trainer:test` 全绿；
3. `lintRelease` error = 0；
4. 交付件 ABI 只有两套、≤35 MB、包内 model md5 与源文件一致；**设备轮跑的是另一份带 x86_64 的包，两份 md5 都进了报告、且只有前一份算交付**；
5. 雷电设备轮七项都有读数（含补判三态分布与前后库内条数），`FATAL 0`；
6. 回退路径写清：**加列改变 Room schema 哈希 ⇒ 旧包不能覆盖安装**，回退＝导出片库备份 → 卸载 → 装旧包 → 恢复备份（Step 4 已实跑一次导出，不是纸面承诺）。
