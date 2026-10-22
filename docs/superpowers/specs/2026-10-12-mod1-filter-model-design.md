# MOD-1 本地小模型过滤 — 设计文档

- **任务**：#221 MOD-1 本地小模型过滤
- **日期**：2026-10-12
- **状态**：三节设计已逐节呈报并获批准；体积 / 复查页 UI 增量豁免已由用户给出（原话「OK，按这个方案推进」）
- **上游需求（用户原话）**：「最好可以在app内训练出一个本地小模型可以用来过滤影视」「加强学习」
- **流程**：superpowers:brainstorming（architectural 路径）→ 本文档 → 用户审文档 → superpowers:writing-plans

---

## 1. 目标与非目标

**目标**：让"这条片子不像红色主题"的判断，从纯手写词表升级为**由人工裁决训练出来的本地加权词表**，并且这个判断可以随用户每一轮复查裁决而变准——不需要网络、不需要服务器、不需要新依赖。

**非目标**：见第 12 节「明确不做」。

---

## 2. 裁定（用户逐个确认，不可由实现者改判）

| # | 议题 | 裁定 |
|---|---|---|
| 1 | 模型定位 | **两阶段**：先做复查页排序（零风险），准了再上自动拦截 |
| 2 | 训练位置 | **电脑训好、随 app 走**：训练器在电脑上用现成教材跑，模型文件打进 APK，盒子只做本地推理 |
| 3 | 放行门槛 | **零误杀才放行**：回测报告里真红被误拦数必须为 0 才允许开自动拦截；被拦条目留痕可查、可一键复活 |
| 4 | 技术路线 | **方案 A：轻量字符分类器**。模型 = 自动生长出的加权词表，几十 KB 级，纯 Kotlin 零新依赖，可解释（能给出"为什么判非红"） |
| 5 | 设备侧验收判据（原 Ruling Z1，2026-10-14 提出、2026-10-15 用户晋升为正式裁定） | **「首页活条目数与装机前一致」作废**，两处不可达：① 876 不是本轮任何一台的基线（实为 `emulator-5556` 875 / 雷电 1297）；② 该断言与「触发一轮采集并等它跑完」逻辑互斥——采集必然带新增（本轮实测机 1 +220 活、机 2 +1 活）。**改判为两条更强且逐条落盘的断言：(a) 采后拉回库硬断言 `deleted=0 AND status=0` = 0 行；(b) 装机前全部活条目按 `dedup_key` 逐条 LEFT JOIN 比对，丢失 / 转碑 / 转拦停 = 0。** |
| 6 | 阶段二出厂态（原 Ruling AB，2026-10-15 用户裁定） | **出厂恒为 `block_threshold = 1.01`（关闭）**。1.00 虽在教材口径（871 条正样本）误杀 0，但出包门 3520 行名单上有 2 部题名打到恰好 1.0——**零误杀是教材的性质，不是阈值的性质**，不足以作为开启依据。开启需显式重训 + 重新出包 + 重新装机（见第 7 节「阈值曲线」）。 |
| 7 | 超配额照收的可观测性（原 Ruling I，2026-10-15 用户裁定「补计数透出」） | 阶段二开启后，「命中非红但拦停配额已用满、于是照收」是本模型**唯一的坏行为痕迹**，必须处处可见：逐条 `Log.w`（题名 + 配额数）、段级 `overQuota` 计数、`CollectResult.overQuota` 字段、采集完成结论行 `quotaNote()`（0 条不报，与 `summary` 同口径）、WorkData `"overQuota"` 键。**配额本身不改**（仍是每段 200，口径见第 8.4 节与 Ruling S）。出厂阈值下这一计数恒为 0，设备侧无可验行为，验证只能靠单测与变异。 |
| 8 | 拦停/复查两分区的一致性（原 Ruling M，2026-10-15 用户裁定「加守卫与 KDoc，不动 UI/DTO」） | `BlockedItemDto` 比 `ReviewItemDto` 少列是**有意的**（拦停区间只回答"它是谁、什么时候进来的、几条线路"），「来源未知」是 DTO 真没有 `sourceName` 这一列、不是页面漏显示。这一意图由两处守卫钉住：`BlockedPartitionDtoConsistencyTest`（JVM 反射比对字段清单，加列须先让测试红）+ `BlockedRowsSqlTest`（`line_count` 子查询两分区逐字同段、`episode_index` 只许出现在复查分区）。**不引入 kotlin-reflect、不改 UI、不改 DTO 现状**，符合「功能不变 + UI 不变」硬约束。 |

---

## 3. 现状取证（2026-10-12 当场复测，脚本见附录 A）

| 量 | 结果 | 对设计的约束 |
|---|---|---|
| 111 条裁决清退在预置库里的认领率 | **111/111**（按 标题+年份） | 负样本可稳定复现 |
| 上述 111 条在预置库里的简介 | **0/111 全空**（RULING-1b 写的是合成墓碑） | 见约束① |
| 上述 111 条在简介总表 1140 行的命中 | **0/111**（总表只收红色片单） | 负样本无简介可补 |
| 879 条活条目在简介总表的命中 | **874/879（99%）**，自身缺简介仅 5 条 | 正负两侧简介可得率 **99% vs 0%** |
| 466 条墓碑的简介分布 | **两套口径**：按「简介长度 ≥20」= 273 无 / 193 有；按「简介非空」= 259 无 / **207 有** | 下文所有「有简介」一律指非空口径（207），它是标注池 C 的取数口径 |
| 有简介墓碑命中红色证据 | 严口径（原名逐字 × 仅简介总表）：**170/193**；宽口径（归一化标题 × 总表∪豆瓣双片单）：**184/207** | 两个数都对，差在匹配宽严与证据面；墓碑里一大半是「红而被退」，见约束②。184 即 2026-10-13 对答标注轮的 C 池规模 |
| `status=0 AND deleted=0` 现状行数 | **0** | 拦停态语义空闲，不需要加列 |
| 军旅词表关键词 × 111 条清退 | 命中 6 词、牵动 **16 条**：`特战`(9)、`号手就位`(2)、`蓝军`(2)、`火蓝刀锋`、`鹰隼`、`顺溜` | 见约束③ |
| 年代词表关键词 × 111 条清退 | 命中 6 词、牵动 **7 条**：`山海情`(2)、`焦裕禄`、`谷文昌`、`右玉`、`五星红旗`、`功勋` | 合计 **23 条**你判死的片子，标题正带着闸门"见词就收"的那个词 |

**约束①　特征域只用归一化标题，简介一律不进模型。**
正负两侧简介可得率是 99% vs 0%。任何简介特征学到的第一条权重都是"有简介=红、没简介=非红"——那是数据结构的假象而不是题材信号，而采集端大量条目本就不带简介，等于给它们判死刑。简介侧的红色信号继续由现有 `VideoNormalizer.DESC_PATTERNS` 承担，模型不碰。

**约束②　教材只收"内容判死"，形态 / 重复判死一律不进。**
`core/spider/VideoNormalizer.kt` 里 `TITLE_BLACKLIST` 那段标着「v17 防回采」的注释已把 208 条墓碑逐条过三道形态闸门，并点名 `长征1996 / 地道战 / 地雷战 / 英雄虎胆` 是"只因电影形态被退的经典红色片"。通用"墓碑同名即拒"会把这些永久锁死，同理把它们当非红教材就是教模型去杀红色老电影。甄别**复用同一套 v17 判据，不另写第二套口径**。

**约束③　词表与裁决互相打脸，是模型的增量所在，也是最危险的连坐区。**
`core/spider/VideoNormalizer.kt` 里 `DESC_PATTERNS` 的「军旅」与「年代」两项硬编码的收片关键词，有 12 个正出现在你逐条判死的 23 部片子上。这 23 部今天只靠"标题+年份"的墓碑挡着，而"源站换个年份回带同一部就会作为新行复活"是代码注释里写明的既往事实（同文件 `TITLE_BLACKLIST` 里标着「守卫测试补漏」的那段注释，点名 川岛芳子/螳螂/猎人 已实测发生过）。同一个"五星红旗"也是《横空出世》那一类的收片理由——所以这批负样本能不能进教材**不预设结论，由第 7 节的零误杀回测裁决**。

---

## 4. 架构：两阶段闭环

```
【电脑 · 一次性 / 每轮重训】
  教材 TSV（正/负分层，明文进仓库）
        │  :tools:trainer（JVM，编 app 的同一份 FilterFeatures.kt）
        ▼
  filter_model.txt（加权词表 + block_threshold）  +  backtest.md（回测报告）
        │  随 APK assets 走                       │  用户划线放行
        ▼                                          ▼
【盒子 · 本地推理】FilterModel.score(标题) → 0~1 非红置信度（毫秒级，无网络）
        ├─ 阶段一：复查页排序（本版开启）
        └─ 阶段二：采集入库口拦停（代码就位，开关=模型文件里的 block_threshold）

【回路】复查页逐条清退/放行 → 设置页「片库备份」导出库（U 盘）→ 电脑重训 → 覆盖升级装机
```

`createFromAsset` 只在设备库文件不存在时才拷片库（`core/data/local/AppDatabase.kt` 里 builder 的 `.createFromAsset(DB_NAME)`），所以**片库只对新装生效、模型随覆盖升级换新**：这条回路不需要重装、不需要网络。

---

## 5. 模型定义（方案 A 的具体算法）

- **特征域**：`VideoNormalizer.normTitle(title)` 之后的字符 n-gram，`n ∈ {2,3,4}`；同一特征在标题里重复出现只计一次。除标题外的字段一律不作特征（约束①）——顺带一条实测：`red_theme` 列在预置库 1345 行里恒为 1，本身零区分度。
- **学习**：每个特征 f 统计负样本出现率 `negRate` 与正样本出现率 `posRate`（拉普拉斯平滑 α=0.5），权重 `w_f = ln((negRate+ε)/(posRate+ε))`；只保留 `w_f > 0` 的特征，按权重降序截断到 `max_features`。
- **打分**：`z = Σ w_f`（命中的特征求和），`score = 1/(1+e^-z)`。`score ≥ block_threshold` 即"模型判非红"。
- **可解释**：`topReason` = 命中特征里权重最高的那一片（2~4 字中文片段），页面直接显示"因为题名里有『总裁』"。
- **训练配置**（写在训练器顶部一个 config 块里，实际取值回写进模型文件头部，作为复现依据）：
  `ngram=2,3,4`、`alpha=0.5`、`min_support=1`、`max_features=1500`。
- **文件体积**：本节原文写「1500 行 × 约 18 字节 ≈ **27 KB**，加上头部字段远小于 128 KB 预算」——
  **2026-10-22 更正**：18 字节/行是按纯 ASCII 估的下界，实际片段是中文，随包模型实测 **46011 B / 1517 行**
  （头部 17 行 481 B，1500 行权重 45530 B ⇒ 平均 **30.4 B/行**），是 27 KB 量级的 1.66 倍。
  **预算 131072 B 仍在范围内**（占 35%），超的只是"量级"这一句估算；差额来源与出路记在
  `evidence/2026-10-13-mod1/rulings.md` 第 5 节（要回 27 KB 只能降 `max_features` 或去注释段，属参数裁决）。
- **模型文件格式**（明文、可 diff、可人工审，与 258 条裁决表同风格。下例只定字段名与顺序，`corpus_*` / 权重数值以训练器实跑回写为准）：

```
# redtv filter model
model_version=1
trained_at=2026-10-12
feature_domain=title_ngram
ngram=2,3,4
alpha=0.5
min_support=1
max_features=1500
corpus_pos=879
corpus_neg=73
backtest_report=docs/superpowers/specs/evidence/2026-10-12-mod1/backtest.md
block_threshold=1.01        # 出厂恒为关闭值（>1.0）；开启阶段二须显式重训写实数并重新出包
--- weights ---
总裁	1.8342
和离	1.7011
```

- **阈值语义**：`block_threshold > 1.0` 是唯一的"关闭"表示法（score 不可能 >1）。阶段二的开关**在数据里不在代码里**，不引入 SharedPreferences、不引入设置页开关。

---

## 6. 教材编制

| 层 | 定义 | 来源 | 处置 |
|---|---|---|---|
| 正样本 | 用户裁决留下的红色主题 | 预置库 **879 条活条目**（`deleted=0 AND status=1`，实测）。放行救回的 5 部里 4 部本就是其中的活行（`id` 996《侦探成旭之千年迷局》/ 1045《侦探成旭之龙城岁月》/ 302《大染坊续》/ 1041《闯关东前传》），**不再另加**；《闯关东2》只在设备库（回填所得），随导出库重训时自然进入 | 进训练，且作零误杀验收主体 |
| ① 内容非红 | 网文短剧 / 古装宫斗 / 言情 / 境外 / 黑帮（盗梦特工、同学两亿岁、谢文东族、狐族公主的乱世基建、我的老婆是特工、特工千金归来、山楂树之恋、深宫谍影…） | `ruling_fixture.tsv` `#purges`（第 3266 行起 111 行）+ `TITLE_BLACKLIST` 里内容判死的条目 + **2026-10-13 对答标注轮 `labels.tsv` 的 92 条 `notred`** | **进教材** |
| ② 红而用户不收 | 当代军旅（反恐特战队族、特战行动、特战荣耀、陆军特战队、号手就位、蓝军出击、火蓝刀锋、鹰隼大队、维和步兵营、阿麦从军…）+ 英模扶贫主旋律（焦裕禄、谷文昌、山海情、红旗渠族、右玉和她的县委书记们、黄文秀、最美的乡村、我们这十年、历史转折中的邓小平、五星红旗迎风飘扬2、知青、太行赤子、高山清渠…） | 同上 111 条清退 + **`labels.tsv` 的 3 条 `red-reject`**；111 条的层归属按第 3 节约束③ 的「军旅/年代词表命中」判据自动分层 | **进教材，但由回测裁决**：一旦杀掉任何一条正语料条目，退回不含层②的版本重训 |
| ③ 形态 / 重复判死 | 地道战、地雷战、长征1996、英雄虎胆、校歌2025、上海大风暴粤语版… | 466 条墓碑按 v17 三道形态闸门甄别 + **`labels.tsv` 的 55 条 `form-reject` 与 11 条 `wrong-work`** | **不进教材**（`labels.tsv` 的 26 条 `keep` 同理不进，它是正侧证据） |

- **折叠计数**：111 行里有同族的重复行（`谢文东` 一族占 7 行；`山海情`/`号手就位`/`蓝军出击`/`反恐特战队之猎影`/`特工任务`/`历史转折中的邓小平` 都带一条 `\N` 或"网络版"重复行）。按归一标题折叠成一条并计数，避免一个名字被数七遍。
- **冲突清洗**：同一归一标题同时落在正负两侧 → 剔除出教材，并在报告里列"剔除清单 + 各自出处"。这批就是口径演化的边缘条目，教材不吃边缘。
- **层② 的处置不预设**：它既是被 3 节约束③ 认定的唯一增量来源，也是连坐风险最大的一层；谁进谁出由回测数字决定，不由设计者拍板。
- **负样本两份来源，都是人工裁决，不另抄片名**：`ruling_fixture.tsv` 的 111 条清退（批次裁决）与 `labels.tsv` 的 95 条（2026-10-13 逐条对答裁决：92 `notred` → 层①，3 `red-reject` → 层②）。两份按归一标题合并去重，同一部两边都出现只算一次。
- 教材 TSV 与模型文件、回测报告三件**都进仓库**，明文可 diff。重训是显式动作，绝不静默更新。

---

## 7. 零误杀验收

- **语料三份，沿用已批准的连坐口径，不新造**（`RedLineWordCollateralTest` 用的同一批）：
  ① 879 条活条目的标题 + 简介；② 豆瓣双片单 1501 行标题（两份 CSV 484 + 1019，去掉两份表头，与 `TITLE_BLACKLIST` 注释里的连坐口径同一个数）；③ 简介总表 1140 行标题（`assets/douban_synopsis.tsv`，实测行数）。
- **误杀定义**：正语料某条被模型 `score ≥ block_threshold`。
- **放行线**：**误杀清单必须为空**。清单里每一条要能追到"被哪个词杀掉的"（加权词表直接给得出，这是方案 A 相对黑盒模型的核心优势）。
- **阈值曲线**：一张表，若干候选阈值 ×（误杀数 / 层①漏放数 / 层②漏放数），供用户在报告上看数画线。**画线本身不改变任何行为**：要把某个值落成开关，必须显式重训把该数写进 `block_threshold`、重新出包、重新装机——改 asset 就是换模型，是交付动作不是运行时动作。**出厂值恒为关闭态 1.01**（裁定 6）。
- **留出集**：层① 与层② 各留 20% 不参与训练，只在回测时看；放行线仍打在**全量**正语料上。留出集唯一能回答的是"它学到了词，还是记住了片名"。
- **拦停收益**（负样本拦下率）分层报出，**不做硬断言**——它是收益，不是承诺。
- **报告必须包含**：教材规模（正/负/各层，折叠前后行数）、与上一版模型的差异（误杀数、各层拦下率、新学到 / 丢失的 top 特征词）、support 直方图（`min_support` 调整依据）、模型文件 md5。

### 钉成测试，不是报告里一句话

1. **零误杀 JVM 测试**：加载随包的 `app/src/main/assets/filter_model.txt` → 三份正语料逐条打分 → 断言误杀数 `== 0`。每次构建都跑；模型退步立刻红。
2. **负向对照**：把 `block_threshold` 改成 0.0（或喂一份只含负样本的权重）跑同一批正语料，断言**必须变红**。不变红说明第 1 条是假绿（照"PASS 要配负向对照"的既定纪律）。
3. 教材 `mod1_corpus.tsv` 的负样本一律**由既有两份裁决数据派生**（`ruling_fixture.tsv` `#purges` + `labels.tsv`，分层标注不另抄片名），零误杀测试的规模锚定沿用夹具自身的 meta（`rows=1557 / merges=147 / purges=111`，`RulingTablesFixtureTest` 已在断言）＋ `labels.tsv` 的计数（187 行 = 92 notred / 55 form-reject / 26 keep / 11 wrong-work / 3 red-reject）——裁决原始数据只有这两份，`mod1_corpus.tsv` 是它的派生产物，改教材=改裁决源再重跑，不手改派生表。
4. 分区/放行/拦停相关 SQL 用「预置库副本 + node:sqlite 离线验真」，**禁跑 `connectedAndroidTest`**（护片库既定纪律）。

---

## 8. app 内接线

### 8.1 阶段一（本版开启）

1. `LocalRepository` 懒加载读 `assets/filter_model.txt`（一次，实测 46011 B——本句原写「约 27 KB」，
   2026-10-22 按随包模型实测更正，见第 6 节体积那条；解析仍是毫秒级），对每条复查项算 `notRedScore` + `topReason`（接线点 `LocalRepository.kt` 的 `ReviewRow.toReviewDto()`）。
2. `ReviewViewModel.load()` 原来的 `sortedByDescending { it.needsAttention }` 已改为 `(notRedScore, needsAttention)` **双键排序**（现符号：`ReviewViewModel.kt` 的 `sortedWith(compareByDescending { notRedScore }.thenByDescending { needsAttention })`，由 `ReviewViewModelTest` 的用例 `模型分数高的排在最前` 钉住）。**只挪位置，一条不删**：待查数、游标口径、一键清退、"本次复查已完成"的二次确认（30 s 窗口）全部原样。
3. `ReviewScreen.kt` 每行加一枚角标"疑似非红 78%"与理由词，沿用 FILTER-F4a"长标题只标不拒"的先例：**只标不拒，不参与任何入库判定**。

### 8.2 阶段二（代码就位、默认不拦）：拦停 = `status=0` 且 `deleted=0`

选这个形态不是省一次 schema 变更，是三条现成口径正好都站在它这边：

| 现成口径 | 出处 | 收益 |
|---|---|---|
| 首页 / 详情 / 网格 / 计数一律 `v.status = 1 AND v.deleted = 0` | `core/data/local/Daos.kt` 的 `VideoDao`：`getCatalogBrief` / `getLatestBrief` / `getBriefByIds` / `getById` / `countActive` 五条查询同一口径 | 老人那边零泄漏 |
| 线路统计只看 `l.deleted = 0`，不看 `video.status` | 同文件里 `getReviewRows` / `getBlockedRows` 的 `line_count` 子查询（`FROM tb_play_line l WHERE l.video_id = v.id AND l.deleted = 0`） | 拦停行保留线路，**放行即能播**，不用回源补线 |
| `findDedupCandidates` 不带任何 deleted/status 过滤 | `VideoDao.findDedupCandidates`（注释：含墓碑行，命中即永久拒绝） | 拦停行天然留在判重池，源站换年份回带同一部会先被判重拒掉——白送一层防回采 |

- 写入点：`core/spider/CollectorService.kt` 里 `videoDao().insert(VideoEntity(...))` 那一处，`status` 由 `FilterModel` 决定——判定收在 `CollectorService` companion object 的 `decideStatus()`（纯函数，测试类 `CollectorFilterGateTest` 钉它），配额常量同处 `BLOCK_QUOTA_PER_ROUND`；仍走 `SpiderWriteGate`（唯一写闸，既定纪律）。
- **`TargetBackfillService` 不挂拦停闸门**：片单驱动回填的条目本身来自人工整理的红色目标清单，模型在这里只有误杀风险、没有收益。阶段一的排序会照常显示这些条目，人看得见。

### 8.3 复查页分两区 + 一键放行

- 现队列查询与设置页计数原本只判 `deleted = 0`，拦停行会混进"待查 N 部" → 两处都已加上 `v.status = 1`：`core/data/local/Daos.kt` 的 `getReviewRows`（队列）与 `countReviewRows`（设置页那一行计数），推游标的 `maxActiveCreateTime` 同口径。钉在 `BlockedRowsSqlTest` 的 `拦停行不进复查队列也不计数也不推游标`，谓词本身由 `Daos 源码里的谓词与本测试一致` 防漂移。
- "模型拦截"分区查询已落地为 `getBlockedRows` / `countBlockedRows`：`WHERE deleted = 0 AND status = 0 ORDER BY create_time DESC LIMIT`，两分区共用的 `line_count` 子查询由 `两分区的线路数子查询逐字相同` 钉成逐字一段，DTO 列的一致性由 `BlockedPartitionDtoConsistencyTest` 钉。**这一区不跟随复查游标**——否则"留痕可查"是空话：一按"本次复查已完成"，被拦的片子就再也找不着了。
- 放行 DAO 已落地为 `releaseBlocked`，与既有 `restoreFromTombstone` 同型：
  `UPDATE tb_video SET status = 1, update_time = :now WHERE id = :id AND deleted = 0 AND status = 0`。
  **一键、无二次确认**——零误杀承诺的兑现路径必须比清退还顺。"第二次点只改 0 行"的幂等与"放行后线路一条没少"一起钉在 `放行只改状态，线路一直都在`。
- `normalizeTombstoneStatus`（同文件，`UPDATE tb_video SET status = 0 WHERE deleted = 1 AND status = 1`）口径不变：它只动 `deleted = 1` 的行，碰不到拦停态。

### 8.4 两道护栏

1. **出厂阈值不可达**（`block_threshold=1.01`）：阶段二默认关闭，此时采集入库的 `status` 恒为 1，行为与今天逐条一致。
2. **单轮拦停配额** `BLOCK_QUOTA_PER_ROUND = 200`：超出配额的条目照收（`status=1`）并记一条 warning 日志。防的是"模型文件坏了 → 几天内静默把片库成长能力清零"这种没人会在老人电视前发现的失效模式。配额触发情况通过复查页既有 `notice` 字段呈现，**不加新 UI 元素**。

### 8.5 合并迁移的硬前提（阶段二开启前必须先堵）

合并迁移读入的 `getActiveForDedup()` 原本只过滤 `deleted = 0`，`pickKeeper` 再从同组里挑保留方、`mergeOne` 把落败方墓碑化（三处都在 `core/data/LibraryDedupMigration.kt`，池子取自 `db.videoDao().getActiveForDedup()`）。库里一旦出现"`status=0` 但 `deleted=0`"的行，它就可能被选成 keeper，真红剧被并进去后墓碑化 → **首页看不见的静默丢片**。
（这不是假想：v0.4.69 设备侧记录里，auto-group 就抢在点名批次之前把《谢文东第三季》并进了《风云再起》，导致 v20 报 110 而非 111。）

处置已落地：auto-group 的输入 `getActiveForDedup` 带上了 `status = 1`。今天这条是个 no-op（第 3 节实测该形态 0 行），不可能改动既有行为，只在模型真开始拦停后起作用。点名表一侧不动——`Alias` / `ALIASES` 里人工裁定的保留方仍是权威。

有意留下的例外，写进守卫而不是留给口头解释：`getAllDedupKeys()`（`TargetBackfillService` 用它压住已知题名）与形态闸门用的 `countActiveSeriesWithTitle()`（唯一调用方 `VideoDedup.kt`）**都不加** `status` 过滤——拦停行照样占住自己的判重键，同名新条目依旧拒收，这正是 §8.2 说的"白送一层防回采"。谁在那两条 @Query 里补 `status`，`BlockedRowsSqlTest` 的 `拦停行仍在拒回采名单里` 与 `形态闸门那条查询有意不带 status 过滤` 当场变红。

---

## 9. 模块与文件结构

**新建**

| 文件 | 职责 |
|---|---|
| `settings.gradle.kts`（改） | `include(":tools:trainer")` |
| `tools/trainer/build.gradle.kts` | `org.jetbrains.kotlin.jvm` 1.9.22（与 app 的 kotlin 版本对齐），依赖只有 app 已有的 opencc4j；sourceSet 直接引 app 的 `FilterFeatures.kt` + `VideoNormalizer.kt` |
| `tools/trainer/src/main/kotlin/TrainMain.kt` | 读教材 TSV → 生长加权词表 → 写 `filter_model.txt` + 回测报告 |
| `tools/trainer/src/main/kotlin/TrainingCorpus.kt` | 教材装配：分层、v17 形态甄别、归一标题折叠、正负冲突剔除 |
| `tools/trainer/src/test/kotlin/*` | 教材规模、甄别分层、冲突剔除、零误杀、负向对照 |
| `app/src/main/java/com/redtv/tv/core/spider/FilterFeatures.kt` | 归一标题 → n-gram 特征集。**纯 Kotlin，不 import Android**；训练器编这同一份文件（防口径漂移） |
| `app/src/main/assets/filter_model.txt` | 模型 + `block_threshold` |
| `app/src/test/resources/mod1_corpus.tsv` | 教材（分层标注，明文） |
| `docs/superpowers/specs/evidence/2026-10-12-mod1/backtest.md` | 回测报告（训练器产出，用户在其上画放行线） |
| `docs/superpowers/specs/evidence/2026-10-12-mod1/*.mjs` | 第 3 节的取证脚本（本机绝对路径，供复跑） |

**修改**

| 文件 | 改动 |
|---|---|
| `core/spider/FilterModel.kt`（新建，与 FilterFeatures 同包） | 加载模型文件、`score(title)`、`topReason(title)` |
| `core/data/Dtos.kt` 的 `ReviewItemDto` | 加 `notRedScore: Double`、`topReason: String?`、`blocked: Boolean`（拦停分区另有 `BlockedItemDto`） |
| `core/data/LocalRepository.kt` | 算分接线（`ReviewRow.toReviewDto()`）；拦停分区读取与 `releaseBlocked()` 调用 |
| `core/data/local/Daos.kt` | 队列查询与计数加 `status = 1`（`getReviewRows` / `countReviewRows` / `maxActiveCreateTime`）；新增 `getBlockedRows` / `countBlockedRows` 分区查询；新增 `releaseBlocked` 放行 UPDATE；`getActiveForDedup` 加 `status = 1`。谓词漂移由 `BlockedRowsSqlTest` 的 `Daos 源码里的谓词与本测试一致` 拦住 |
| `core/spider/CollectorService.kt` | 入库 `status` 由模型决定（`decideStatus`）+ 单轮配额 `BLOCK_QUOTA_PER_ROUND` |
| `feature/settings/ReviewViewModel.kt` | 双键排序（`sortedWith(compareByDescending { notRedScore }.thenByDescending { needsAttention })`）+ 分区状态（`blocked` / `blockedTotal`）+ 放行动作，钉在 `ReviewViewModelTest` |
| `feature/settings/ReviewScreen.kt` | 角标 + "模型拦截"分区 + 放行按钮 |

---

## 10. 交付边界

- 模型走 assets，随**覆盖升级**换新（`core/data/local/AppDatabase.kt` 的 `.createFromAsset(DB_NAME)`）。
- **体积豁免（用户 2026-10-12 已给）**：模型 ≤128 KB + 新增 Kotlin 代码，APK 相对 v0.4.69 的 8,114,535 B 会涨。这属于新功能，不在「体积只减不增」的优化轨口径内；打版时在 `RELEASES.md` 报增量。
- **UI 豁免**：只动复查页（运维用的那一页）——角标、分区、放行按钮。首页 / 详情 / 播放器 / 设置页外观一律不变。
- 不 `push`、不打 tag、不 bump 版本号，除非用户明确放行；提交用 `git -c user.name=redtv-dev -c user.email=dev@redtv.local`。
- 构建钉 Gradle 8.7 + JDK17；`lintRelease` 只看 error；warning 数以每次实跑为准，不设基线、不为清零去动（用户 2026-10-20 R-3）。

---

## 11. 验收线与取证

- **JVM**：零误杀断言 + 负向对照 + 教材分层/折叠/冲突剔除 + 模型加载与打分 + 双键排序 + 放行 UPDATE 行为。
- **SQL 口径**：预置库副本 + node:sqlite 离线验真（分区查询、`status=1` 过滤后待查数不被污染）。
- **设备**：**`emulator-5556`**（AVD `redtv_atv` / API 34）与 **`192.168.1.52:5555`**（雷电 LDPlayer9 / API 28）各一轮，独立 logcat + 带时间戳截图，按「版本×机型×轮次×落地数」报。开工当场拍 `adb devices` + `getprop` 三件套 **加 `dumpsys window | grep mCurrentFocus`**（缺一即算留痕不完整）。
  - 阶段一验：排序变了、**条数没变**、清退与游标行为不变。
  - 阶段二验：按裁定 5 的两条断言（采后库 `deleted=0 AND status=0` = 0 行；装机前活条目零变化），**不再使用"首页活条目数与装机前一致"这句已作废的判据**。
- 一台设备只跑一轮；后台完成通知不等于结果已读。

---

## 12. 明确不做（防范围蔓延）

1. 不改 `CATEGORY_PATTERNS` / `TITLE_BLACKLIST` / `NEGATIVE_TITLE`——第 3 节约束③ 那 23 条词表冲突另案裁决。
2. 不做形态判定（单集/电影形态仍由既有三道形态闸门负责）。
3. 不做网络下载模型、不做 app 内训练（裁定 2）。
4. 不给设置页加"模型开关"（开关只在模型文件的阈值字段里）。
5. 不动片库 schema、不加 Room 迁移版本（除非实施时证实必须，须回到本文档改设计）。
6. 不给首页 / 播放器 / 详情页增加任何可见元素。
7. `TargetBackfillService`（片单驱动回填）不挂拦停闸门。

---

## 13. 开放风险与另案

| 风险 | 处置 |
|---|---|
| 层② 进教材后连坐杀掉正语料（"五星红旗"这类） | 回测裁决：退回不含层② 的版本；该版本仍能靠层① 拿到大部分收益 |
| 教材只有 111 条负样本，特征稀疏 | 留出集 + `max_features` 截断 + 每轮复查清退自动扩教材（回路见第 4 节） |
| 老人家里没人复查，模型坏掉无人察觉 | 单轮配额 200 + 复查页 `notice` 行 + 阶段二装机验收线 |
| 词表与裁决的 23 条冲突 | 另案（用户裁决后单独动 `CATEGORY_PATTERNS`），本设计不碰 |
| 雷电路线 A 之外的老设备拿不到新模型 | 覆盖升级即可拿到；未升级设备沿用旧模型，行为不劣于今天 |

---

## 附录 A　取证脚本与复现

脚本位置：`docs/superpowers/specs/evidence/2026-10-12-mod1/`（内含本机绝对路径，复跑前先改路径；本机 `/tmp` 实为 `%LOCALAPPDATA%\Temp`）

| 脚本 | 产出 |
|---|---|
| `status_probe.mjs` | 预置库总行 1345 / 活 879 / 墓碑 466 / `status=0&deleted=0` = 0 |
| `desc_probe.mjs` | 111 条清退简介 0/111；活条目 874/879 有简介 |
| `syn_cover.mjs` | 111 条清退 × 简介总表：0/111 命中 |
| `syn_control.mjs` | 活 874/879 命中总表；墓碑 239/466；**严口径**：有简介（≥20 字）墓碑 170/193 命中总表 |
| `keyword_collide.mjs` | 军旅 6 词 / 16 条，年代 6 词 / 7 条 |
| `pool_queue.mjs` | **宽口径**标注池：墓碑非空简介 207 条，其中归一化标题命中「总表 ∪ 豆瓣双片单」的 **184** 条 = C 池；加 A 池 3 条活条目薄证据 = 187 行队列 |

第 3 节的两组墓碑数字**不是互相推翻，是两套口径**：`syn_control.mjs` 用「简介 ≥20 字 + 原名逐字 × 仅总表」，`pool_queue.mjs` 用「简介非空 + 归一化标题 × 总表∪双片单」。标注轮（2026-10-13，187/187 全裁完）取的是后者，产出在同目录 `labels.tsv`（92 notred / 55 form-reject / 26 keep / 11 wrong-work / 3 red-reject）。

运行方式：`node <script>`（本机 node 为 `C:\Users\Administrator\bin\node` 转发到 Electron-as-node，`node:sqlite` 可用）。

## 附录 B　术语

- **教材**：训练用的分层样本集，明文 TSV，进仓库。
- **层①/②/③**：内容非红 / 红而用户不收 / 形态与重复判死。只有①②进教材。
- **误杀**：正语料条目被模型判到拦停阈值之上。放行线要求其为 0。
- **连坐**：一个特征词杀掉本不该受它影响的条目。
- **拦停**：`status=0 AND deleted=0` 的入库形态，UI 不可见、线路保留、一键可放行。
- **放行**：拦停行改回 `status=1`，不改 `deleted`，即刻可播。
