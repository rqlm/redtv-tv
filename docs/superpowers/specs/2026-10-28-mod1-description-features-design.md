# MOD-1 判断依据改为简介（双通道）— 设计文档

日期：2026-10-28
基线：HEAD `139f102`（工作区无已跟踪改动；随包模型 `filter_model.txt` md5 `9210264c87e8d7bf17f832d6f6e58cfa`，46,099 B，1500 片）
状态：口径已按节与用户确认（2026-10-28：证据源、名称兜底、只训层①、方案 1 双通道、8 部正样本剔除、§3–§6 无改动）；**本文待用户复核，复核通过前不写实现代码。**
关联：`2026-10-12-mod1-filter-model-design.md`、`2026-10-26-mod1-review-loop-design.md`（本设计废止其 §2.2「不改特征域」与 §11.7）、`docs/superpowers/specs/evidence/2026-10-13-mod1/rulings.md`、同目录 `labels.tsv`。

> 全文数字为 2026-10-28 实读：片库数字来自 `app/src/main/assets/redtv.db` 的临时副本（`C:/tmp/asset-20261028.db`，`integrity_check` 通过），教材数字来自 `app/src/test/resources/mod1_corpus.tsv` 与模型 meta。路径只写文件与符号，不写会漂移的行号。

---

## 1. 背景

用户原话：

> 模型 不能以影视名称来作为过滤的依据。

现状的问题不是「题名不能用」，而是**题名成了唯一证据**：

- `FilterFeatures.of` 只吃 `VideoNormalizer.normTitle(title)` 的 2/3/4 字片段，打分、拦停、复查角标全部只走这一条。
- 题名是人给作品起的名字，不是作品内容。同名字不同年份的两部片在特征上完全重合，模型必然连坐；题名里的字（「血色」「风云」「玫瑰」）反映的是命名习惯，不是题材。
- 片库里的简介是**现成且非题名派生**的证据：872 条活条目简介 100% 非空，均长 311.4 字，586 条超过 200 字，237 条正文里含完整片名。它描述人物、年代、事件，正是判断「是不是红色题材」该看的东西。

本设计把打分依据换成「简介为主、题名为兜底」：一个模型文件、两个命名空间，同一张权重表和同一套对数几率公式；简介可用时题名一分不加。

---

## 2. 目标与非目标

### 2.1 目标

1. 模型的主证据变成简介内容；题名只在简介不可用时兜底，且兜底行为可观测（复查角标写明证据来源）。
2. 训练与推理共用同一份纯 Kotlin 提取器，杜绝「电脑按 A 训、盒子按 B 打分」。
3. 层②（红而用户不收）不再进教材；负样本只训内容非红（层①）。
4. 8 部已由豆瓣核实为非红的条目从正样本剔除，**不放进负样本**（改「无标签」），作用域精确到年份。
5. 旧模型文件仍能读、仍按题名打分，行为与今天完全一致；新旧模型可共存于一份代码。
6. 出厂 `block_threshold` 仍是 `1.01`（不可达＝线上不拦停），本设计不改任何开关。

### 2.2 非目标

- **不改打分公式**：仍是 `score = sigmoid(Σ w)`，仍是只保留 `w > 0` 的片段，仍落在 `[0.5, 1.0]`。
- **不改阈值策略**：`0.90` 仍是开拦前置线，`0.75` 仍是复查存疑线；不新开自动拦截。
- **不改 UI 结构**：复查页布局、角标位置、计数口径不变，只换角标文案里的证据来源。
- **不改 Room schema / 不 bump DB version**：只改查询投影，`getReviewKeys` 多取一列 `SUBSTR(description,1,200)`。
- **不动采集链路的前置闸门**：`SynopsisGate`（空简介/同名异物）、黑名单、形态闸门顺序原样。
- **不做简介的本地清洗入库**（HTML 残留照旧在库），只在模型提取时清洗。
- **不删除任何条目**：本设计只改教材标签，8 部剔除是「不进教材」，片库行原样保留。
- **不自动提交、不 push、不打 tag、不装机**；不跑 `connectedAndroidTest`。

### 2.3 完成判据

- 训练产物内部自洽：`t_feature_count + d_feature_count == feature_count == 模型实读片数`，且与回测报告 §7 逐字对得上；`neg2_count == 0`。
- 同一个教材现场重训两次，模型 md5 相同；体积 ≤ 128 KB。
- `:tools:trainer:test`、`:app:testReleaseUnitTest` 全绿；`lintRelease` error = 0。
- 旧模型回归：改动前的 `filter_model.txt` 经新 `parse` 读入后，对一组固定题名的分数与改动前**逐位相同**。
- 走查复现：`getReviewKeys` 取回的简介就是 `SUBSTR(...,1,200)`；采集时 `decideStatus` 拿到的是 `item.desc`。

---

## 3. 已批准的口径（用户裁定，逐条记录）

| # | 问题 | 用户裁定 |
|---|---|---|
| 1 | 证据源 | **影视名称加简介，同时简介作为主要依据** |
| 2 | 名称权限 | **只做兜底**：简介可用时题名一分不加；简介为空或短到无信息时才走题名 |
| 3 | 负样本口径 | **只训层①（内容非红）**；层②（红但用户不收）不进教材 |
| 4 | 架构 | **方案 1 双通道**：一个模型文件，`t:` / `d:` 两个命名空间 |
| 5 | 教材修正 | **同意把豆瓣已核实为非红的 8 部从正样本剔除（不放进负样本，改「无标签」）** |
| 6 | 其余章节 | §3–§6 **没有要改的地方** |

---

## 4. 现状与实测数字

### 4.1 片库面（`C:/tmp/asset-20261028.db`，2026-10-28 实读）

| 读数 | 值 | 口径 |
|---|---|---|
| 活条目 | **872** | `deleted=0 AND status=1` |
| 简介非空 | **872（100%）** | `TRIM(description) <> ''` |
| 简介 > 200 字 | **586** | `LENGTH(description) > 200` |
| 简介均长 | **311.4 字** | `AVG(LENGTH(description))` |
| 简介含完整片名 | **237** | 正文包含原题名 → 剥片名是硬要求 |
| 归一题名分组数 | **864** | 8 组同名多行（含《面具》2002/2018） |
| 简介有效字数 < 30 | **11 条** | 去 HTML/实体、剥片名、按字母表切段后的字数 |

### 4.2 教材面（`mod1_corpus.tsv` 实读）

| 侧 | 条数 | 本设计后 |
|---|---|---|
| 正样本（预置库活条目折叠后） | 864 | **857**（按年剔 8 部，见 §5.5） |
| 负样本层① 内容非红 | 194 | 194 |
| 负样本层② 红而用户不收 | 47 | **0（不进教材）** |

负样本简介覆盖：194 条层①里，**89 条**在 asset 库中能按原题名找到非空简介（按归一题名匹配的最终值以首次重训读数为准，预计 ≥89）；另外 105 条在库里无行或简介为空，只进题名通道。

### 4.3 模型面

- 权重 1500 片，键为**无前缀**片段；`feature_domain=title_ngram`；`pos_count=864 / neg1_count=194 / neg2_count=47`。
- 权重分布实测：最小 2.3724、最大 4.4927、均值 2.4292，**全部 > 2.37**。这是 864:194 的类别偏斜 + 拉普拉斯平滑的直接结果：只有「在负样本里更常见」的片段才会 `w > 0` 留下来。
- 由此推出一个必须写进验收的事实：**约 4 个命中就能把 sigmoid 推满**。今天的题名模型本来就是「有没有命中」型判据，不是平滑打分器；本设计沿用同一公式，不在此轮改数学（见 §8 的自审发现与 G0 门）。

---

## 5. 设计

### 5.1 双通道特征（`FilterFeatures`）

文件：`app/src/main/java/com/redtv/tv/core/spider/FilterFeatures.kt`（纯 Kotlin，训练器编同一份）。

```kotlin
object FilterFeatures {
    const val TITLE_PREFIX = "t:"
    const val DESC_PREFIX = "d:"
    const val DESC_MAX_CHARS = 200
    const val DESC_MIN_CHARS = 30

    fun of(normTitle: String): Set<String>            // 保留不变：无前缀、无字母表过滤
    fun titleFeatures(title: String): Set<String>     // of(normTitle(title)) 逐片加 "t:"
    data class Synopsis(val features: Set<String>, val effectiveChars: Int)
    fun synopsisFeatures(title: String, rawDesc: String): Synopsis
}
```

`of` 保持原样（现有 `FilterFeaturesTest` 与多个模型测试直接依赖它的无前缀形状）。新函数：

**`titleFeatures(title)`**：`of(VideoNormalizer.normTitle(title))`，每个片段前加 `t:`。

**`synopsisFeatures(title, rawDesc)`** 按以下固定顺序，逐字实现，不许换序（换序会改变片段集合，属于静默漂移）：

1. **截断**：`rawDesc.take(DESC_MAX_CHARS)`（UTF-16 码元截断，与 SQL `SUBSTR(description,1,200)` 口径不同但允许——截断只影响边界，不参与对账；报告里写明两者不要求逐字相等）。
2. **去 HTML 标签**：删除 `<[^>]*>`。
3. **数字实体**：`&#\d+;` 码点落在 `1..0xFFFF` 且非代理区（`0xD800..0xDFFF`）时还原成该字符，否则替换为一个空格。**不许原样保留**（否则 `20013` 这类数字会变成特征）。
4. **命名实体**：`&quot; &amp; &lt; &gt; &apos; &nbsp;`（`&nbsp;` → 空格）。放在数字实体之后，使 `&#38;quot;` 这类双层编码也能还原。
5. **残留实体兜底**：`&[#A-Za-z][A-Za-z0-9]*;` 替换为一个空格（吃掉 `&mdash;`、`&hellip;`、`&#x1F600;` 等）。
6. **再去一次 HTML 标签**：删 `<[^>]*>`，吃掉第 4 步还原出来的真标签（`&lt;em&gt;` → `<em>`）。代价：简介把 `<`/`>` 当比较符时（如 `评分&lt;5分&gt;`）其间正文会被当作标签删掉，接受该取舍。
7. **剥片名**：反复删除原题名与 `normTitle(title)` 的出现（长度 ≥ 2 才删，循环上限 5 次），再 `trimEnd()` 后删除结尾的 `\s*[(（]?\d{4}[)）]?`（trimEnd 不可省：片名被替换成空格后年份可能不贴尾）。
8. **切段**：汉字 `U+4E00–U+9FFF`、ASCII 数字、ASCII 字母为「有效字符」，其余一律当分隔符；连续有效字符为一段。
9. **取片段**：每段取 2/3/4 字连续片段，前加 `d:`；同一片段只记一次。
10. **`effectiveChars`**：第 8 步所有段长度之和。

> `effectiveChars` 是**路由判据**，不是截断后长度；它已经扣掉了 HTML、标点、片名。实读口径下 872 条活条目里 11 条 < 30（§4.1）。

### 5.2 路由

```kotlin
enum class FilterChannel { TITLE, SYNOPSIS }
```

规则（`FilterModel` 内唯一实现）：

| 条件 | 通道 |
|---|---|
| 模型有 `d:` 权重 **且** `synopsisFeatures(...).effectiveChars >= 30` | `SYNOPSIS` |
| 其余（无 `d:` 权重 / 简介为空 / 有效字数 < 30） | `TITLE` |

- `hasDescChannel = weights.keys.any { it.startsWith(DESC_PREFIX) }`，每次由权重表现算，不读 meta（防手改 meta 骗过路由）。
- 旧模型（无 `d:` 权重）自动全走 `TITLE`，**分数与今天逐位相同**。
- 路由是**逐条**的：同一份模型下，长简介条目走 d、短简介条目走 t，互不影响。

**训练与推理的不对称（刻意，写在这里防误读）**：d 通道的**教材纳入**判据是「简介非空」（857 正 / 89 负），不是「有效字数 ≥ 30」；路由判据才是 ≥ 30。理由：训练时短简介也是有效证据，不应浪费；路由阈值只决定「够不够格压过题名」。代价是 2 条有效字数 1–29 的负样本在留出评估时会被 t 通道评分——这是设计使然，不是漏洞。

### 5.3 打分与 API 形状（`FilterModel`）

```kotlin
data class FilterInput(val title: String, val synopsis: String = "")

data class FilterSuspect(
    val score: Double,
    val reason: String,          // 已去掉 t:/d: 前缀，可直接上屏
    val channel: FilterChannel
)

fun z(input: FilterInput): Double
fun score(input: FilterInput): Double
fun evidenceOf(input: FilterInput): Set<String>          // 路由后的片段集合
fun topReason(input: FilterInput): String?
fun suspectOf(input: FilterInput): FilterSuspect         // 空模型 → UNSCORED + TITLE + ""
fun blocked(input: FilterInput): Boolean
fun decide(input: FilterInput, blockedSoFar: Int, quotaPerRound: Int): FilterDecision
val hasDescChannel: Boolean
```

**删除全部以 `title: String` 为唯一参数的旧重载**（`z/score/topReason/suspectOf/blocked/decide`）。理由：留着单参重载就等于给「只按名字打分」留后门，本设计的全部意义是让调用方显式交出简介。测试与训练器一并改签名，不提供兼容 shim。

不变式（沿用，不许变）：

- 权重全为正 ⇒ `z ≥ 0` ⇒ `score ∈ [0.5, 1.0]`；`UNSCORED = -1.0` 只表示「没算」。
- `blockingEnabled = blockThreshold <= 1.0`；出厂 `1.01` 恒关闭。
- `EMPTY` 模型：`hasDescChannel = false`，一律 `TITLE`，`suspectOf` 返回 `UNSCORED`。

### 5.4 模型文件格式与兼容

格式仍是「meta 行 + `--- weights ---` + `片段⇥权重⇥注释`」，变化只在键与 meta：

```
model_version=2
feature_domain=title_ngram+desc_ngram
feature_sizes=2,3,4
t_feature_count=<n_t>
d_feature_count=<n_d>
feature_count=<n_t+n_d>
pos_count=857
neg1_count=194
neg2_count=0
neg2_excluded=47
excluded_pos_count=8
d_pos_count=857
d_neg_count=<首次重训实测>
neg0_gated_out_t=<被 neg>=1 资格闸挡掉的 t 候选片数>
neg0_gated_out_d=<同上，d 通道>
neg0_would_enter_t=<其中落在截断线以内、不加闸就会出货的名额占用片数>
neg0_would_enter_d=<同上，d 通道>
desc_max_chars=200
desc_min_chars=30
block_threshold=1.01
...
--- weights ---
t:长征	2.xxxx	# neg=.. pos=..
...
d:抗日	3.xxxx	# neg=.. pos=..
```

> **首版 v2 实测（2026-10-28 修复轮 1 落地裁定 B 后）**：`t_feature_count=1476`、`d_feature_count=2000`、`feature_count=3476`，文件 113,242 B ≤ 128 KiB 预算。t 通道不满 1500 是**资格闸的必然结果**（neg≥1 的 t 片段只有 1476 片），不是截断掉 24 片；`grep -c 'neg=0'` 在权重区读数 **0**，由 `GeneratedHygiene` 判据 1c 长期守。

- **排序**：先 `t:` 块后 `d:` 块；块内按「4 位小数权重降序 → 负命中降序 → 片段字典序」，与今天一致。
- **`parse` 兼容映射**：键以 `t:` 或 `d:` 开头的原样保留；**其余一律加 `t:` 前缀**（旧文件的无前缀片段即成为题名通道）。映射后模型里不存在无前缀键。
- **不保留无前缀查找路径**：`FilterModel` 的权重表在改动后只认前缀键；单测里手搓的 `FilterModel(mapOf("总裁" to 1.0), ...)` 一律改成 `"t:总裁"`。
- `model_version` 只做记录与卫生检查，不参与解析分支（缺省视为 1）。

### 5.5 教材装配（`TrainingCorpus`）

#### 5.5.1 正样本带简介

- 只开一次库：新增 `readAssetRows(): List<AssetRow(title, year, description)>`（`SELECT title, year, IFNULL(description,'') FROM tb_video`，不筛 `deleted/status`，仍是「先复制到临时目录再开库」），`readLiveTitles` 由它派生（筛 `deleted=0 AND status=1`）。正样本简介与负样本简介都从这一份快照里取，避免两次拷贝看到两份不同的库。
- `data class LiveRow(title, year, description)`；`readLiveTitles` 返回它。
- `CorpusRow` **末尾追加** `val synopsis: String = ""`（带默认值，避免测试的 6 参构造全改）。
- 正样本折叠新增 `foldLive(rows: List<LiveRow>): List<CorpusRow>`（负样本仍走 `fold`，签名不动）：同一组（同一归一题名）取**最长简介**，长度相同取最小 id——保证确定性。折叠键仍是 `归一题名|层`，不引入年份（年异都非空时是否连坐由冲突检查那一步判）。
- 负样本折叠后由 `attachSynopsis(rows, index)` 按 §5.5.3 的索引填简介，找不到保持空串。

#### 5.5.2 8 部正样本剔除（用户已批准）

`TrainingCorpus` 内新增常量（手维护，KDoc 写明出处与作用域）：

```kotlin
// 用户 2026-10-28 批准：豆瓣已核实为非红，从正样本剔除，不进负样本（无标签）。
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
```

应用时机：`readLiveTitles` 之后、`fold` 之前，逐行比对；`build()` 记录实际剔除行数 `excludedPosCount`（应为 8；不是 8 就 `require` 失败并点名对不上的条目——防止片库换代后静默失效）。

**剔除必须按年份作用域**：库里《面具》有 2002 与 2018 两条活行（实读），按题名整组剔会误伤 2018 版。

算账（三个数各有各的口径，报告里要同时出现）：

| 口径 | 值 | 推导 |
|---|---|---|
| 原始活行 | 872 | `deleted=0 AND status=1` |
| 剔除 8 行后的活行 | 864 | 872 − 8 |
| 折叠后的正样本组 | **857** | 原 864 组里，7 部是组内唯一一行 → 整组消失；《面具》组还剩 2018 一行 → 864 − 7 = 857 |

《面具》组剔除后组内只剩 2018 行，简介取它自己的 184 字。

#### 5.5.3 负样本：层②退出、简介检索

- 层②仍由 `labelRulings` 识别（`red-reject` → `LAYER_2`），但装配时**在 `applyKeepVeto` 之后、`fold` 之前整体丢弃**，并把条数记进 `Corpus.excludedNeg2`（实读 47）。
  - 顺序是硬口径：先做 keep 否决的**自相矛盾检查**（同一份 labels 里同名同年既判不留又判留要当场报错），再丢层②。反过来会把已有的结构性校验一起丢掉。
- 负样本简介：从 asset 库**全表**（不筛 `deleted/status`）建 `归一题名 → [(year, description)]` 索引；对每个负样本组，取 `collides(negYear, rowYear)` 的候选里**最长**的简介，同长取最小 id；没有候选就空串。
  - 必须查全表而不是活条目：层①是「内容非红」的已清退/被拦片，它们本就是墓碑或 `status=0`。
- `Corpus.withoutLayer2()` 删除；`TrainMain` 的 `--drop-layer2` 参数删除（层②恒不进教材，这个开关已退化为死代码）。

#### 5.5.4 派生表

`mod1_corpus.tsv` 仍是 **6 列**（`layer/norm_title/title/year/rows/sources`），表头不变。简介不进派生表：d 覆盖由报告 §1 与模型 meta 的 `d_pos_count/d_neg_count` 互校，派生表的职责仍是「教材标题级清单」。

### 5.6 训练（`Learner` / `TrainMain`）

- `Learner.featuresOf(input: FilterInput)` 走路由；`grow` 增加通道参数：
  - **t 通道**：全部正样本 + 全部层①负样本，用 `titleFeatures`。
  - **d 通道**：仅简介非空的行（857 正 / 89 负），用 `synopsisFeatures`。
  - 片段在 `grow` 内加前缀；`Feature.fragment` 一律带前缀。
- 留出：按**行**切（`holdoutEvery = 5`，与今天同一算法），正、负各切一次；两个通道共用同一份留出划分，避免「d 的留出和 t 的留出不是同一批片」。
- 上限与预算：`t_max_features = 1500`（不变），`d_max_features = 2000`；硬预算 `MAX_MODEL_BYTES = 128 * 1024`（131,072 B）不变。
  - 按当前 30.7 B/片（46,099 B ÷ 1500）的实测单价估算，1500 + 2000 片 ≈ 107,565 B ≈ 105 KiB，距预算约 23 KiB。这是**上界**不是预测：两通道各自被 `take(n)` 截断，吃满即为最大体积。
  - 若首次重训超预算：**按 100 递减 d 上限**，直到落进预算，并把最终值写回本 spec 与 `rulings.md`；不允许靠放宽 128 KB 解决。
- **词表资格闸（用户裁定 B，2026-10-28）**：`grow` 在 `w > 0` 之外再加一道 `negHits >= 1`，两通道同一把尺——**只在红色片单里出现过、负样本一次都没碰的片段不许进词表**。题名通道尤其要紧：这类片段就是片名本身，而裁定是「模型不能以影视名称作为过滤依据」。
  - α 平滑的数学性质不变（`neg=0, pos=1` 的片今天仍算得出正权重，见 `Learner` KDoc）；落地的是**词表资格**，不是公式。
  - 实读（首版 v2 重训后）：t 通道 neg≥1 的候选只有 1476 片 < 上限 1500，故 `t_feature_count = 1476`、`feature_count = 3476`；被释放的 9 个名额让此前被截断的 9 片 neg≥1 片段进入，回测 §2 的 `[0.66,0.70)` 档误杀因此从 2 变 3。
  - 可见性同批落地：模型 meta 记 `neg0_gated_out_t/d`（被闸挡掉的候选数）与 `neg0_would_enter_t/d`（若不加闸会占出货名额的片数），报告 §6 从 meta 印出，互校跨件核。
- 确定性沿用：权重先量化到 4 位小数再排序、`Locale.US`、块内 tie-break 固定；同教材两次重训 md5 必须相同。
- 出厂阈值恒 `1.01`，`validateShipped` 的阈值与回读片数校验保留，并新增「每个键都带 `t:`/`d:` 前缀」的校验。

### 5.7 回测报告与生成件互校

`backtest.md` 仍整体重写，结构变化：

| 节 | 变化 |
|---|---|
| §1 教材规模 | 增「剔除 8 部」逐条清单、`层② = 0（47 条不进教材）`、`d 覆盖：正 857 / 负 <实测>` |
| §2 阈值曲线 | 表不变（打分已含路由）；**新增一张分数分布表**：活条目与层①各分 `0.50 恰好` / `(0.50,0.75)` / `[0.75,0.90)` / `[0.90,1.00)` / `恰好 1.00` 五档 |
| §3 | **整节替换**为「通道路由与教材覆盖」：教材内 pos/neg1 走 d 的条数、走 t 的条数；活条目 872 的路由分布；**并派生一行「纳入 d 训练但路由不达标（有效字数 < 30）」**（裁定 A：判据不改训练，但差额必须可见，数值＝纳入数 − 本表走 d 数，算出来不手抄） |
| §4 留出 | 表不变；标题注明「留出条目按推理同一路由打分」 |
| §5 最高权重 | 前 10 个 `t:` + 前 10 个 `d:`，分两张小表 |
| §6 support 直方图 | 按通道分两张；**并加两行裁定 B 的可见性读数**：被资格闸丢弃的 neg=0 候选片数（t/d）、其中不加闸会占出货名额的片数（t/d），全部从模型 meta 印出 |
| §7 模型文件 | 增 `t/d 特征数`、`feature_domain`、预算行 |
| §9 字母表残留 | 增「d 通道」另一半：简介归一后残留的字母表外字符条数与种类 |

`GeneratedHygiene.check` 新增（全部 fatal，除非注明）：

1. 每个权重键以 `t:` 或 `d:` 开头。
2. `t_feature_count + d_feature_count == feature_count == weights.size`（模型内部）。
3. 报告 §7 的 t/d 两数分别等于 meta；§7 的 `feature_count` 仍等于实读片数。
4. 报告 §1 的 d 覆盖两数等于 meta 的 `d_pos_count / d_neg_count`。
5. `neg2_count == 0`；`feature_domain == "title_ngram+desc_ngram"`；`model_version == "2"`；`desc_max_chars == 200`、`desc_min_chars == 30`、`excluded_pos_count == 8`。
   - 后三个是**路由与教材口径的落盘副本**：App 侧的 `FilterFeatures.DESC_MAX_CHARS/DESC_MIN_CHARS` 是编译常量，模型 meta 是训练时的现场值，手改任一侧都意味着推理路由与教材不同源——这正是互校要抓的那类「两处各记一次」。
6. 既有检查（md5 / 体积 / 报告 §1 ↔ 模型 meta ↔ 教材表三方互校 / 台账 / 派生表 / 历史表）全部保留；被比对的 `pos_count / neg1_count / neg2_count` 三数随教材现量（857 / 194 / 0），不写死。

> 首版 v2 的 §7「与上一版差异」会印「新增 3500 片、移除 1500 片」：`previousDiffSection` 按**原始键**做差集，旧模型的无前缀键与新模型的 `t:` 键不相等，全量重命名是必然读数。这是一次性的，不是手改痕迹；从 v2 起差集恢复常态。报告里这一行不改口径——真要按通道比差异，等有了 v2 的上一版再谈。

### 5.8 App 侧接线

| 文件 | 改动 |
|---|---|
| `core/data/local/Daos.kt` | `ReviewKeyRow` 增 `synopsis`（`@ColumnInfo` 无前缀，属性名 `synopsis`）；`getReviewKeys` 的 SELECT 增 `SUBSTR(v.description, 1, 200) AS synopsis` |
| `core/data/LocalRepository.kt` | `countReviewPending`：`model.score(FilterInput(key.title, key.synopsis.orEmpty()))`；`toReviewDto`：`val s = model.suspectOf(FilterInput(title, synopsis.orEmpty()))`，`notRedReason = s.reason`，新增 `notRedReasonSource` |
| `core/data/Dtos.kt` | `ReviewItemDto` 增 `val notRedReasonSource: String = ""`，取值 `""`（无角标）/`"synopsis"`/`"title"`/`"title_fallback"` |
| `feature/settings/ReviewScreen.kt` | `suspectBadge` 按来源分叉：`简介里的「X」` / `题名（简介不足）里的「X」` / `题名里的「X」`（无 d 权重的旧模型） |
| `core/spider/CollectorService.kt` | `decideStatus(input: FilterInput, model, blockedSoFar, quota)`；调用点传 `FilterInput(item.name, item.desc)`（该分支前已有 `SynopsisGate.rejectsBlankSynopsis`，desc 必非空） |
| `core/spider/FilterModelSource.kt` | 只改 `report` 的 info 日志：`特征 N 条` → `特征 N 条（t:x / d:y）`，并附 `hasDescChannel`。否则「就位：特征 3500 条」分不清是两通道还是一通道，查日志的人看不出旧模型是否还挂在盒子上 |

`notRedReasonSource` 的赋值口径（放在 Repository，UI 只读）：

| 情形 | 值 | 角标 |
|---|---|---|
| `suspect.channel == SYNOPSIS` | `synopsis` | 简介里的「X」 |
| `channel == TITLE && model.hasDescChannel` | `title_fallback` | 题名（简介不足）里的「X」 |
| `channel == TITLE && !model.hasDescChannel` | `title` | 题名里的「X」 |
| `notRedScore < 0`（模型缺失/空） | `""` | 不挂角标 |

### 5.9 训练器其余调用面（必须同批改完）

| 文件 | 现状 | 改动 |
|---|---|---|
| `ScoreLibrary.kt` | `LibraryTitle(id,title,year,typeName)`，SQL 只取四列 | 增 `description`；SQL 增 `SUBSTR(description,1,200)`；打分传 `FilterInput` |
| `Q6Report.kt` | `m.score(it.title)`、`topReason(title)` | 传 `FilterInput(row.title, row.description)`；报告里标注证据来源 |
| `ReviewSession.kt` | `model.score(r.title)` / `topReason(r.title)` 上屏 | 传 `FilterInput(r.title, r.description)`；候选行显示通道 |
| `ReviewTypes.kt` | `VerdictRow(title, year, verdict)` 无简介 | 末尾增 `val synopsis: String = ""`；`ReviewSession` 落批时传 `c.row.description` |
| `Retrain.kt` | `suspectsAt/controlHitAt/compare` 用 `VideoRow`、`ReviewAbsorption.gate(afterModel, batch)` | 打分改传 `FilterInput(row.title, row.description)`；吸收门语义见下 |
| `ReviewAbsorption.kt` | `NOTRED, RED_REJECT` 都要求 `score > 0.5` | **`RED_REJECT` 移出「模型可学」桶**（层②不进教材后它永远学不会，吸收门会恒红）；新增 `Result.excludedFromModel`；`NOTRED` 保留要求吸收，且用 `model.evidenceOf(input).isEmpty()` 判 unlearnable |
| `Learner.kt` | `featuresOf(title)` | 改 `featuresOf(input)`；`splitHoldout/curve` 收 `List<FilterInput>` |
| `TrainMain.kt` | `runTraining(dropLayer2, previous)`；meta `feature_domain=title_ngram` | 删 `dropLayer2`；两通道各 `grow` 一次；meta 按 §5.4；报告按 §5.7 |
| `GeneratedHygiene.kt` | 单通道互校 | 按 §5.7 增检查 |

---

## 6. 验收

### 6.1 合入硬门（全部满足才算合入）

1. 全量单测：`:tools:trainer:test` + `:app:testReleaseUnitTest` 全绿；`lintRelease` error = 0（warning 以实跑为准，不设基线）。
2. 生成件互校：`GeneratedHygiene` 全绿（含 §5.7 新增 6 条）。
3. 模型内部：`t + d == feature_count == 实读片数`；`neg2_count == 0`；体积 ≤ 128 KB；同一教材两次重训 md5 相同（两次实跑，不留旧 XML）。
4. 旧模型回归：用改动前 md5 `9210264c87e8d7bf17f832d6f6e58cfa` 的模型文本做 fixture，`parse` 后对固定 10 条题名（不含简介）的 `score` 与改动前逐位相同；`hasDescChannel == false`。
5. 路由实读：有效字数 < 30 而走 `TITLE` 的活条目 **≤ 20 条且逐条列名可复核**（设计期实测 11 条；实现后按当次读数登记，不钉死数字），其余走 `SYNOPSIS`；`ReviewItemDto.notRedReasonSource` 三态各有一条用例。
   - 为什么是「≤20 且列名」而不是钉死 11：清洗实现与设计期的手工口径未必逐字相同（HTML 剥离、实体还原的边界），钉死数字会逼着去凑数；而只写上界会被「清洗全坏、全员兜底」蒙过去——所以必须逐条列名，人能一眼看出该不该走兜底。
6. 教材数字：正样本 857、层① 194、层② 0、`excluded_pos_count = 8`（第 9 条对不上即失败）。

> `FilterModelShippedTest` 钉着随包模型的满分名单与 0.90 线读数，换模型后这些读数必须重取。口径：断言旁留「旧值 → 新值」两列，**只允许更新被钉的读数，不允许放宽断言**——满分名单仍要逐条列名，0.90 线的误杀仍必须是 0。这是一次数据更新，不是判定标准变更。

### 6.2 首次重训诊断门 G0（**先量再接线**）

实现顺序规定：**训练器改完先单独跑一次 `train`，看报告 §2 的分布表，再动 App 侧与其余调用面。**

退化判据（任一命中即停下，把读数报给用户裁定，不许继续接线）：

- 活条目里「恰好 1.00」占 **≥ 90%**；或
- 活条目里「恰好 0.50」占 **≥ 90%**；或
- 层①负样本在 0.90 线上的拦下数与改动前相比下降 **> 30%**。

理由见 §8：权重因类别偏斜全部落在 2.37 以上，200 字简介的命中数一旦变多，`sigmoid(Σw)` 会整体贴顶——这是公式性质，不是实现 bug。G0 是这条风险的成本最低出口：还没接 UI 就能看见。

### 6.3 开拦硬门（沿用，不新开）

- 0.90 线留出集误杀正样本 = **0**（不过则结论写「本版不具备开拦价值」，出厂仍 1.01，不降阈值）。
- 报告 §4 必须同时列出留出集的 `killPos / catchNeg`，缺一不认。

### 6.4 变异取证（每条都要「改坏→变红→还原 md5」）

1. 路由阈值 `30` 改成 `0` → 路由用例变红。**（括号注原文写「题名永远兜底」，方向反了，见 §7 第 20 条：阈值降到 0 是「简介通道恒开、题名永不兜底」。）**
2. `parse` 的前缀映射删掉（无前缀键原样保留）→ 旧模型回归变红。
3. 8 部剔除改成「按题名整组剔」→ 《面具》2018 保留用例变红。
4. 层②丢弃挪到 `applyKeepVeto` 之前（或干脆不丢）→ `neg2_count == 0` 与自相矛盾用例变红。**（本条只有「干脆不丢」那一半有牙；「挪到 veto 之前」这一半在现有形状下无鉴别用例，见 §7 第 22 条。）**
5. `synopsisFeatures` 跳过剥片名 → 「简介只复述片名时不产生 d 证据」用例变红。
6. `d_pos_count` 手改成 856 → 生成件互校变红。
7. 资格闸 `negHits >= 1` 写成 `>= 0`（等于不加闸）→ 裁定 B 的四条用例变红（`LearnerTest` 两通道各一条 + `GeneratedHygieneTest` 的「词表不许有 neg=0」+ `TrainMainTest` 的 §6 与 meta 同源）。**（实跑只有 `LearnerTest` 四条红，后两个套件结构性不可能红，见 §7 第 21 条。）**
8. 把报告 §3「纳入 d 训练但路由不达标」那一行删掉，或把其中一格手改成与 meta 不符的数 → `GeneratedHygiene` 1d 变红（缺行报一次，不拆成两条；差额核不过报「必须是算出来的差额」）。
9. 往模型权重区注入一片注释为 `# neg=0 pos=…` 的片段 → `GeneratedHygiene` 1c 变红（这条同时会被 §7 的 md5 互校抓到，两条各守各的口径，不重复也不替代）。

---

## 7. 自审修正记录（相对已批准 §3–§6）

以下各条是本轮写文档时对已批准设计的补全与修正（1–9 为首轮，10–15 为落盘后二次自审，其后为修复轮裁定、执行期回写与审查结案回写，编号只顺延不自钉条数），逐条列出供复核：

1. **吸收门连带改动**：层②不进教材后，`ReviewAbsorption` 里 `RED_REJECT` 永远拿不到 >0.5，吸收门会恒红。改为把 `RED_REJECT` 移出「模型可学」桶，新增 `excludedFromModel`。
2. **`--drop-layer2` 退化为死代码**：删除参数、`main` 分支与 `Corpus.withoutLayer2()`；报告里不再有「退让版/完整版」二分。
3. **trainer 调用面比原估计多**：除 `Retrain` 外，`ScoreLibrary`、`Q6Report`、`ReviewSession`、`Learner.curve`、`ReviewTypes.VerdictRow` 都要改，已并入 §5.9。
4. **体积预算**：`t 1500 + d 2000` 估算约 107 KB，逼近 128 KB；写入「超预算按 100 递减 d 上限」的确定性处置，不许放宽预算。
5. **8 部剔除必须按年份作用域**：库里《面具》2002 与 2018 都是活行；整组题名剔会误伤 2018 版。实测剔除后正样本是 **857**（不是 864−8=856 的朴素算法，也不是 856 这个先前草稿数字）。
6. **d 教材纳入 vs 推理路由的不对称**：纳入 = 简介非空，路由 = 有效字数 ≥ 30；理由与代价已写进 §5.2。
7. **旧模型兼容的落点**：`parse` 把无前缀键映射成 `t:`，且**不保留**无前缀查找；旧模型的对等性由 fixture 回归测试兜住。
8. **验收硬门分层**：合入硬门（§6.1）/ 首次重训诊断门 G0（§6.2）/ 开拦硬门（§6.3）三档分开，避免「测试全绿」被读成「模型变好了」。
9. **文档同步清单**（见 §10）先于实现落地，避免 spec 之间口径打架。

二次自审（落盘后重读全文，只改口径不自改设计）：

10. **体积估算改正**：单价按 46,099 B ÷ 1500 = 30.7 B/片（原写 30.3），3500 片 ≈ 107,565 B ≈ 105 KiB，距 128 KiB 约 23 KiB；并写明这是**上界**（两通道都吃满 `take(n)`），不是预测值。
11. **互校补齐常量副本**：`desc_max_chars == 200`、`desc_min_chars == 30`、`excluded_pos_count == 8` 也纳入生成件互校——它们与 App 编译常量、教材口径各记一处，正是手改会露头的第三、第四处。
12. **首版 v2 的 §7 差异必然全量重命名**：无前缀键 → `t:` 使 `previousDiffSection` 印「新增 3500 / 移除 1500」。已写明这是一次性读数，不改差集口径。
13. **`FilterModelShippedTest` 的钉值重取口径**：只允许更新被钉的读数（满分名单、0.90 线读数），必须留「旧值 → 新值」，不许放宽断言。
14. **路由实读门不钉死条数**：从「11 条走 TITLE」改为「**≤20 条且逐条列名**」。钉死会逼着凑数；只写上界会被「清洗全坏、全员兜底」蒙过去。
15. **影响面补漏**：`FilterModelSource.report` 的日志加 t/d 分项（否则「特征 3500 条」分不清一通道还是两通道）；`TrainingCorpus` 的影响面补 `AssetRow` / `readAssetRows` / `foldLive` / `attachSynopsis`（首轮误写成未采用的 `readDescriptionsByNormTitle`）。

修复轮 1（2026-10-28，Task 6 审查后，两条用户裁定）：

16. **裁定 B 落地＝词表资格闸，不是改公式**：审查发现随包模型的权重区里有 **33 片 `neg=0 pos=1` 的题名指纹片段**——这些片段只在红色片单里出现、负样本一次没碰，等于让模型拿片名当判据，与「模型不能以影视名称作为过滤依据」的裁定冲突。用户裁「不可接受，t 通道只收 neg≥1」，落地为 `grow` 里两通道统一的 `negHits >= 1` 资格闸（§5.6）。α 平滑的数学性质与出厂阈值口径都不动。
17. **裁定 A 落地＝只可见化，不动训练**：d 通道「进训练」的判据仍是 `简介非空`（负样本保持 89 条，不额外加重「d 词表只来自 89 条简介」这一常驻缺口），但「纳入却不满足路由 ≥30 有效字数」的行数必须在报告 §3 可见（实读 正 11 行 / 层① 6 行），并由 `GeneratedHygiene` 1d 跨件核住——这三格是同一件事记两处，手改任意一处当场对不上（§5.7）。

执行期回写（2026-10-29，Task 9 文档同步）：

18. **训练侧不做路由**：§5.6 的「`Learner.featuresOf(input)` 走路由」在训练期无法成立（路由依赖权重表里有没有 `d:`）。实现取「显式通道参数」：`Learner.featuresOf(input, channel)`，推理侧路由唯一实现在 `FilterModel.route`。`AssetRow` 另带 `live` 标志（原 §5.5.1 的形状无法从「读全部行」派生活条目）。
19. **派生表增两行注释**（生成件）：「剔除正样本（8 行）」与「层② 退出教材 N 条」，供 `Mod1Artifacts.corpusExcludedPositives()` 与出包门「片库多出来的活条目都有解释」互校；表头与数据行仍是 6 列。

审查结案回写（2026-10-29，最终全分支双轴审查后；三条都是 §6.4 文本与实测不符，不是设计变更）：

20. **§6.4 第 1 条的括号注方向反了**：把 `DESC_MIN_CHARS` 从 30 改成 0 的效果是**简介通道恒开、题名永不兜底**，注里写的「题名永远兜底」是相反的那一侧。本轮按字面重跑（历史只跑过反向的 `if (hasDescChannel)` → `if (false)`），app 聚焦 27 tests / 3 failed、trainer 聚焦 41 tests / 2 failed，五条红的断言方向全部是 `expected:<TITLE> but was:<SYNOPSIS>`，与「简介通道恒开」的机理一致 ⇒ 牙是真的，但引用这条证据时不许再照抄括号注。
21. **§6.4 第 7 条把两个不可能红的套件列进了预期**：变异态 `negHits >= 0` 下三套件一次跑 66 tests / 4 failed = `LearnerTest` 16/4 红 + `GeneratedHygieneTest` 36/0 绿 + `TrainMainTest` 14/0 绿。根因（读源码确认）：`GeneratedHygieneTest` 的 neg=0 检查吃的是**内联合成权重串**（纯函数夹具，不经过 `Learner.grow`），`TrainMainTest` 的 §6↔meta 同源断言吃的是**手填 fixture meta**，同样不依赖 `grow` 输出 ⇒ 任何 `grow` 侧源码变异都不可能触发这两处。口径改正为：**第 7 条的牙只有 `LearnerTest` 四条**；「词表不许有 neg=0」由 `GeneratedHygiene` 守的是**盘上模型文件**（§6.4 第 9 条注入变异已证 1c 会红），与 `grow` 是两条独立的腿，不是同一条的两次覆盖。
22. **§6.4 第 4 条「挪到 `applyKeepVeto` 之前」这一半无鉴别用例**：该变体下层②仍然被丢弃（只是更早），`neg2_count` 依旧为 0；而自相矛盾 `require` 吃的是仍留在教材里、带 `#` 标记的行，行已在 veto 之前被丢掉 ⇒ 检查无从触发。`task-4-report.md` §5-c 当场如实登记「自相矛盾用例保持绿」。这一顺序不变量在现有形状下**不可证伪**：要加牙必须给 `TrainingCorpus.build()` 开注入缝（生产码改动），或改 `labels.tsv`（人手裁决账本，本轮禁写）；而 `overrideNegatives` 本来就会整段绕开 veto。本轮 trainer 冻结 ⇒ 只登记，不伪造牙、也不放宽现有断言。「干脆不丢」那一半由 `neg2_count == 0` 守住，是有牙的。

---

## 8. 待用户裁定的自审发现（**唯一未闭合项**）

**现象**：权重表里 1500 个片段全部 `w > 2.37`（实读），原因是 864:194 的类别偏斜 + α=0.5 平滑。`sigmoid` 在 `z ≈ 4` 时已经 0.982，`z ≈ 9` 时 0.9999。也就是说：

- 今天的题名模型：**3–4 个片段命中就贴顶**，实际是「有没有命中」型判据；这已被既有回测与复查页行为证实。
- 换成 200 字简介后，命中数只会变多，不会变少。若 d 表也按 `w > 0` 截前 2000，`Σw` 会更大，**可能出现绝大多数条目都恰好 1.00**，让 `0.75` 的复查线退化成「全量入队」。

**本设计的选择**：**不改公式**（用户批准的是证据源，不是换算法），改用 G0 先量、退化即停。G0 的三条阈值见 §6.2；一旦命中，我带着实测分布回来，给两个候选（按命中的平均权重打分 / 按命中数分档）让用户选，不自行改口径。

**为什么现在不改**：改公式会让「分数 = 非红置信度」的既有语义、`0.90` 开拦线与历史回测读数全部作废，属于另一轮裁定；在当前没有 d 训练读数之前选任何一种归一化都是猜。

---

## 9. 影响面清单（文件 × 符号）

| 文件 | 符号 |
|---|---|
| `app/.../core/spider/FilterFeatures.kt` | `of`（不动）、`titleFeatures`、`synopsisFeatures`、`Synopsis`、四个常量 |
| `app/.../core/spider/FilterModel.kt` | `FilterInput`、`FilterSuspect`、`FilterChannel`、`z/score/evidenceOf/topReason/suspectOf/blocked/decide`（单参重载删除）、`hasDescChannel`、`parse` |
| `app/.../core/data/local/Daos.kt` | `ReviewKeyRow.synopsis`、`getReviewKeys` |
| `app/.../core/data/LocalRepository.kt` | `countReviewPending`、`toReviewDto` |
| `app/.../core/data/Dtos.kt` | `ReviewItemDto.notRedReasonSource` |
| `app/.../feature/settings/ReviewScreen.kt` | `suspectBadge` |
| `app/.../core/spider/CollectorService.kt` | `decideStatus` 与唯一调用点 |
| `app/.../core/spider/FilterModelSource.kt` | `report` 日志（t/d 分项） |
| `tools/trainer/.../TrainingCorpus.kt` | `AssetRow`、`LiveRow`、`CorpusRow.synopsis`、`EXCLUDED_POSITIVES`、`readAssetRows`、`readLiveTitles`、`foldLive`、`attachSynopsis`、`build`、`Corpus.excludedNeg2`（删 `withoutLayer2`） |
| `tools/trainer/.../Learner.kt` | `featuresOf`、`grow`、`splitHoldout`、`curve` |
| `tools/trainer/.../TrainMain.kt` | `runTraining`、`main`、`validateShipped`、`buildReport`、meta |
| `tools/trainer/.../GeneratedHygiene.kt` | `check` |
| `tools/trainer/.../ReviewAbsorption.kt` | `gate`、`Result.excludedFromModel` |
| `tools/trainer/.../ReviewTypes.kt` | `VerdictRow.synopsis` |
| `tools/trainer/.../ReviewSession.kt` | 打分与落批两处 |
| `tools/trainer/.../ScoreLibrary.kt` | `LibraryTitle.description`、SQL、`score` |
| `tools/trainer/.../Q6Report.kt` | 打分两处 |
| `tools/trainer/.../Retrain.kt` | `suspectsAt/controlHitAt/compare`、吸收门调用 |
| 测试 | `FilterFeaturesTest`、`FilterModelTest`、`FilterSuspectTest`、`FilterModelShippedTest`、`FilterModelRulingBatchTest`、`LearnerTest`、`TrainingCorpusTest`、`ReviewAbsorptionTest`、`RetrainTest`、`GeneratedHygieneTest`、`ReviewPageTest`、`ShippedModelFreshnessTest`、新增旧模型 fixture 回归 |

---

## 10. 文档与账本同步（实现批次内完成）

| 文件 | 改动 |
|---|---|
| `docs/PROJECT_GUIDE.md` | 「题名 2/3/4 字 n-gram 统计分类器」「模型只看题名 n-gram」两处改为「简介为主、题名兜底」 |
| `docs/superpowers/specs/2026-10-26-mod1-review-loop-design.md` | §2.2「不改特征域」与 §11.7 加一行「已被 2026-10-28 简介双通道设计废止」；不复写原文 |
| `docs/superpowers/specs/evidence/2026-10-13-mod1/rulings.md` | 教材锚点改 `857 / 194 / 0`，记录 8 部剔除清单与层②退出 |
| `docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md` | 生成件，不许手改；重训后自动更新 |
| `mod1_corpus.tsv` / `filter_model.txt` / `retrain_history.tsv` | 生成件，不许手改 |
| 根 `agents.md` | 流程节不改（命令与四道门槛不变） |
| `RELEASES.md` | 本设计不打版，不动；出包轮另记 |

---

## 11. 风险与回退

| 风险 | 处置 |
|---|---|
| d 通道分数贴顶，复查页退化成全量 | G0 先量；命中即停、报用户裁定（§8） |
| 简介里的通用词让模型「什么都收」 | 回测报告同时看 `killPos`（非红被误判为红）与 `catchNeg`（红被收进来）；G0 第三条钉住层①拦下数不降超过 30% |
| 剥片名不彻底，名字又变成证据 | 变异 5 强制「只复述片名的简介不产生 d 证据」；报告 §9 的 d 侧残留测量同时留痕 |
| 旧模型/旧包混跑 | `parse` 映射 + `hasDescChannel` 路由；旧模型行为逐位回归测试 |
| 体积超预算 | 硬门 128 KB；按 100 递减 d 上限，写回 spec 与 `rulings.md` |
| 层②信息丢失后吸收门误红 | `RED_REJECT` 移出模型可学桶（§7.1） |
| 回退 | 训练器与 app 的改动是**一并提交**的；回退到本设计前的 HEAD 即可（模型文件是生成件，同批重训即可复原 md5） |
