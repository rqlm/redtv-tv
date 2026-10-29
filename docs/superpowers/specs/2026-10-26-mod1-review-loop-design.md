# MOD-1 人工裁决闭环 — 设计文档

日期：2026-10-26
基线：HEAD `71984d5`（v0.4.76-offline / versionCode 80；交付包提交 `8d1f7e5`，未 push）
状态：设计已按节与用户确认（2026-10-26，六节均答“可以”）；**本文待用户复核，复核通过前不写实现代码。**
关联：`2026-10-12-mod1-filter-model-design.md`、`docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md`、同目录 `rulings.md`、`docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv`。

> 基线数字均为 2026-10-26 实读 `backtest.md` 所得；路径只写文件与符号，不写会漂移的行号。

---

## 1. 背景

用户原话：

> 先用本地模型过滤所有影视；再把有疑虑的影视一个一个地用对答方式来训练模型；把影视名称加介绍告诉我，给一个窗口让我选择是留还是不留；我要求在开发时要固定这种流程，用来提高模型过滤影视的准确率。

现状：

- MOD-1 模型只看题名的 char 2/3/4 字片段，`score = sigmoid(z) ∈ [0.5, 1.0]`；出厂 `block_threshold = 1.01`，即阶段二恒关闭。
- 采后复查页只做一次性提示，人的裁决不回流教材；「拉库 → 打分 → 裁决 → 清退 → 重训 → 回测」没有闭环。
- `labels.tsv` 是人工裁决账本，训练器只认它和 `ruling_fixture.tsv`；裁决与片库是否真的清退没有对账。
- 清退底账 `RedLinePurgeMigration.PURGES` 被硬计数与黑名单守卫钉死，不能随手追加。

本设计把这条链路压成一个 PC 侧开发工具：一条命令开窗口，逐条对答，不留即双路清退，批次收尾重训回测；并把流程写进项目指令文件，使“没走完”成为可检测的状态。

---

## 2. 目标与验收

### 2.1 目标

1. 一条命令启动本地窗口，**每轮强制从设备重拉片库**，不拿旧库顶替。
2. 随包模型给全部活条目打分，按「高分 ∪ 证据缺口」排队，已裁决条目跳过。
3. 浏览器逐条展示题名、年份、来源、分类、集数/线路数、**简介全文**、模型分数与证据徽章；用键盘选择留或不留。
4. 判「不留」当场执行双路清退：asset 库写墓碑 + 生成 `review_purges.tsv`，设备下次冷启由新迁移生效。
5. 批次收尾点「重训 + 回测」，四道门槛全过才认这一版模型；不过则退回上一版。
6. 固定流程写入工作区根 `agents.md`，收工面板以「存疑 0 / 未裁 0 / 清退欠账 0 / 最近回测绿」为清零判据。
7. 用可复算的读数衡量准确率：队列命中率、吸收率、留出集误杀、墓碑反向对照命中率。

### 2.2 非目标（本轮明确不做）

- **不改特征域**：仍只按题名打分，不把简介、分类并入特征（见 §11.7）。
  > 已被 2026-10-28 简介双通道设计废止（见 docs/superpowers/specs/2026-10-28-mod1-description-features-design.md）。
- **不改拦停阈值**：出厂恒 `1.01`，本工具不做自动拦截。
- **不写运行中的设备库**：设备侧只由安装新包后的开机迁移改。
- **不提供撤销/复活**：已清退条目不会因改判或 TSV 删除而恢复。
- **不自动提交、不 push、不打 tag、不装机**。
- **不改 Room schema / 不 bump DB version**。
- **不新建第二本裁决账本**，不做批量勾选清退。
- **不引入新依赖**（HTTP 用 JDK 自带 `com.sun.net.httpserver`）。
- **不同步 GitHub**；不跑 `connectedAndroidTest`。

### 2.3 完成判据

- 一条命令能拉起窗口；preflight 失败即停，绝不回落到旧库。
- 清退后 asset 库 `integrity_check = ok`、活条目数恰好减少、assets 目录无 `-wal/-shm`。
- 收工面板四项同时为绿；「待装机生效」可单独大于 0，但必须如实显示。
- 重训后模型确定可复现（同输入两次 md5 相同）；四道门槛全过；失败回退后三件工件 md5 与训练前逐一相等。
- `:tools:trainer:test` 与 `:app:testReleaseUnitTest` 全绿；`lintRelease` error = 0。
- 设备侧清退是否生效**不在本工单声称**，留给下一次装机轮按「版本×机型×轮次×落地数」取证。

---

## 3. 用户裁定（实现者不得改判）

| # | 裁定 | 来源 |
|---|---|---|
| D1 | 窗口是 PC 侧开发工具，不做到电视上 | 用户 2026-10-26 |
| D2 | 形态是本地网页（Kotlin 本地 HTTP 服务 + 浏览器） | 用户 |
| D3 | 队列 = 高嫌疑优先 + 证据缺口 | 用户 |
| D4 | 「不留」立即自动清退 | 用户 |
| D5 | 每轮强制拉设备库 | 用户 |
| D6 | 流程固化到 `agents.md` + 收工前清零；不阻塞日常构建与临时验证包 | 用户 |
| D7 | 采用方案 A：工具内闭环（拉库→打分→逐条裁决→双路清退→重训回测），一条命令进窗口 | 用户批准 |
| D8 | 雷电模拟器已开 root，取库走 root 直拉 | 用户 2026-10-26 |
| D9 | 清退不追加 `PURGES`，另起 `ReviewPurgeMigration` + 生成表 | 设计第 4 节，用户确认 |
| D10 | `labels.tsv` 为唯一裁决事实源；同键改判原位改写，不追加第二行 | 设计第 3 节，用户确认 |
| D11 | 不做撤销；改判只能从搜索入口重新裁决 | 设计第 2/3 节，用户确认 |
| D12 | 出厂阈值恒 `1.01`，重训不改阈值 | 设计第 5 节，用户确认 |
| D13 | 生成件不许手改：TSV、教材、模型、回测报告、历史表 | 设计第 6 节，用户确认 |
| D14 | 设备侧清退要装新包并冷启一次才生效；工具不装机 | 设计第 4/6 节，用户确认 |
| D15 | 简介/分类等特征扩展本轮不做，记录为下一轮候选 | 本文 §11.7 |

---

## 4. 现状与事实更正

### 4.1 root 取库

`docs/superpowers/specs/2026-10-16-bug2-home-grid-lazy-floor-design.md` 里“release 包不可 debuggable、无 root”的结论只对**非 root 通道**成立。用户 2026-10-26 明确雷电模拟器已开 root，因此本轮取库走 `su` 直拉；release 包仍不能 `run-as`，这一点不变。

### 4.2 模型与教材现状

`backtest.md` 现值（报告标题日期 2026-10-13；盘上最后一次生成 2026-10-22，mtime 实读）：

| 项 | 值 |
|---|---|
| 正样本 | 871 条折叠 / 879 行 |
| 负① 内容非红 | 178 条折叠 / 186 行 |
| 负② 红而用户不收 | 32 条折叠 / 34 行 |
| 特征数 | 1500 |
| 模型体积 | 46,011 B（预算 131,072 B） |
| 模型 md5 | `9c2b178b06425d4f10a924eb8eeae58e` |
| 出厂阈值 | 1.01（不可达＝关闭） |

教材映射沿用现状：`notred → 层①`、`red-reject → 层②`；`keep`、`wrong-work`、`form-reject` 不进教材。`keep` 只用于否决 `ruling_fixture.tsv #purges` 的同键负样本；同一键同时存在 `keep` 与负样本会 `require` 报错。

### 4.3 既有守卫

`RedLinePurgeMigration.PURGES` 不能追加，原因有三：

1. `RedLinePurgeMigrationTest` 钉死 `PURGES.size + RESTORES.size == 193`；
2. 每条清退必须进标题黑名单，或进 `NOT_BLACKLISTED` 豁免；
3. 黑名单锚定项必须反向对得上 `PURGES`。

因此新清退走独立表 `review_purges.tsv` 与独立迁移，历史底账不动。

### 4.4 相关符号

- 数据库名：`AppDatabase.DB_NAME = "redtv.db"`。
- 既有清退 prefs：`library_purge` / `purged_version`；新迁移另用 `review_purge`。
- 开机迁移唯一清单：`CatalogMigrations.ALL`，执行与抹 marker 两侧共用。
- 简介闸门 `SynopsisGate` 的判定核心依赖 Android `Context`，训练器白名单编不进去；本工具不复刻，`synmatch` 一律记「未比」。
- `VideoNormalizer.normTitle` / `cleanYear` 已在训练器白名单内，与 app 同一份源。

---

## 5. 总体架构

```text
┌──────────────────────── PC（dev-time）────────────────────────┐
│  :tools:trainer:review                                         │
│                                                                │
│  Preflight ──► root 拉库 ──► 与 asset 合并 ──► 模型打分        │
│       │                                      │                 │
│       │                                      ▼                 │
│       │                          127.0.0.1 HTTP + 浏览器        │
│       │                                      │                 │
│       │                                      ▼                 │
│       │                          逐条裁决（键盘 1–5/Esc）      │
│       │                                      │                 │
│       │                    ┌─────────────────┴──────────────┐  │
│       │                    ▼                                ▼  │
│       │              labels.tsv 追加/改写          留：仅记 keep │
│       │                    │                                │  │
│       │                    ▼（不留）                          │  │
│       │        asset 墓碑（副本改→校验→原子替换）             │  │
│       │                    │                                   │
│       │                    ▼                                   │
│       │        review_purges.tsv（从 labels 全表派生）         │  │
│       │                    │                                   │
│       │                    ▼                                   │
│       └────────► 重训 + 回测（四道门槛 / 失败回退）            │
└────────────────────────────────────────────────────────────────┘
                              │
                              ▼ 装含新 TSV 的包 + 冷启
┌──────────────────────── 设备侧 ────────────────────────────────┐
│ ReviewPurgeMigration：按标题+年份清退 → 线路软删 → 墓碑         │
│                       → 观看痕迹清理 → 记录文件 SHA-256        │
└────────────────────────────────────────────────────────────────┘
```

组件职责：

| 组件 | 职责 | 不做什么 |
|---|---|---|
| Preflight/Puller | 设备身份、root 校验、force-stop、拉 db/wal、副本回放与完整性检查 | 不回落旧库、不碰设备数据 |
| Merge/Queue | 设备库 ∪ asset 库，按归一题名+年份去重；打分排队 | 不改库、不裁决 |
| HTTP/UI | 单页卡片、键盘、确认态、搜索改判、红条 | 不提交、不装机 |
| Ledger | labels 追加/原位改写、欠账对账 | 不写第二本账 |
| AssetTombstoner | 副本改墓碑、线路软删、完整性校验、原子替换、备份 | 不原地开 asset 库 |
| PurgeTable | 从 labels 全表派生 `review_purges.tsv` | 不做增量、不手改 |
| RetrainRunner | 调 `train`、跑出包门、吸收闸、回退、报告 | 不改阈值、不自动开拦 |
| ReviewPurgeMigration | 设备开机按 TSV 清退，内容哈希幂等 | 不改 schema、不恢复条目 |

---

## 6. 取库与合并

### 6.1 preflight

工具启动先做，任一条不满足即停并打印原因：

1. `adb devices` 恰有一台设备；多台时必须用 `ANDROID_SERIAL` 指定，工具不猜。
2. `adb shell su -c id` 含 `uid=0`。
3. 目标包存在：`adb shell pm path com.redtv.tv` 有输出。

### 6.2 拉库

```text
adb shell am force-stop com.redtv.tv
adb exec-out su -c "cat /data/data/com.redtv.tv/databases/redtv.db"     > <tmp>/redtv.db
adb exec-out su -c "cat /data/data/com.redtv.tv/databases/redtv.db-wal" > <tmp>/redtv.db-wal   # 存在才拉
```

- 必须先 `force-stop`：Room 的 WAL 里可能挂着未并回主文件的写入，进程活着时三件文件可能互相错位。工具在开跑时明说：采集/探活会停到下次打开 App。
- 必须用 `exec-out`：`adb shell` 通道会把二进制字节改写。
- 设备库只读，一个字节都不改。

### 6.3 副本校验

在 `C:/tmp/mod1-review/<yyyyMMdd-HHmmss>/` 打开副本（read-write，让 SQLite 回放 WAL），跑：

- `PRAGMA integrity_check` 必须为 `ok`；
- 活条目计数（`deleted=0 AND status=1`）> 0；
- 记录 db/wal 字节数与 SHA-256。

校验不过即中止本轮，不带着半份库往下走任何一步。

### 6.4 合并

- 输入：设备库 ∪ `app/src/main/assets/redtv.db`。
- 键：`VideoNormalizer.normTitle(title)` + `VideoNormalizer.cleanYear(year)`（空年统一为 `null`）。
- 同键时**设备库那行为准**（题名、简介、分类、集数、线路数都取设备侧）。
- 任一侧 `deleted=1` 或 `status=0` 的键不进队列；`status=0` 是拦停行，出厂阈值关闭时现网没有这类行，仍按原口径排除。
- 这条规则会顺带隐藏「asset 活、设备已墓碑」的键。它们不进队列，但计入 §9.4 的「资产活/设备已清」，避免预置库活行被静默漏掉。
- 只存在于 asset 的条目也进队列，`id` 记为 `asset:<id>`；设备条目 `id` 记数字 videoId。

---

## 7. 打分与队列

### 7.1 打分

- 模型固定读 `app/src/main/assets/filter_model.txt`，走 app 侧同一份 `FilterModel.score()` 与 `topReason()`，不重算统计量。
- 打分只问题名；简介、年份、分类、来源不参与。
- 分数落在 `[0.5, 1.0]`；未命中任何片段为 `0.5`。

### 7.2 进队条件

命中任一条件即进队：

1. `score ≥ 0.75`（高嫌疑；这是**复审队列线**，与 `block_threshold = 1.01` 无关）；
2. 证据缺口：豆瓣片单与豆瓣简介两份本地证据都没有，或归一题名长度 ≥ 12 字（与 `ReviewItemDto.needsAttention` 同口径）。

证据全部从本地 assets 现场算，PC 端不联网：

- `assets/douban_doulist_2800791.csv`、`assets/douban_doulist_108592425.csv`；
- `assets/douban_synopsis.tsv`。

### 7.3 跳过与排序

- 已在 `labels.tsv` 中有同键（归一题名+年份）裁决的条目自动跳过。
- 排序：`score` 降序 → 证据缺口优先 → 入库时间升序。
- 顶部常驻：`本轮存疑 N 部 · 已裁决 M 部 · 跳过 K 部`。

### 7.4 模型之外仍要人看的部分

「模型没判高分、证据也齐全」的条目视为通过，不进队列、不需要人工裁决；这是“先用模型过滤所有影视”的落地方式。队列命中率与通过率在收工报告里如实给出，不把“没进队”说成“已人工确认”。

---

## 8. 窗口与交互

### 8.1 启动与安全

- `:tools:trainer` 新增 `review` 任务（`JavaExec`，与 `train`/`scoreLibrary` 同模块、`workingDir = 仓库根`、`-Dfile.encoding=UTF-8`）。
- 用 JDK `com.sun.net.httpserver.HttpServer`，只绑 `127.0.0.1:8777`；端口被占则拒绝启动（同时充当单实例锁）。
- 启动时生成一次性 bootstrap token，打开 `http://127.0.0.1:8777/?t=<token>`：
  - 首次合法 GET 校验 token 后，换取 `HttpOnly; SameSite=Strict; Path=/` 会话 cookie，重定向到干净 URL；
  - bootstrap token 随即失效，重放返回 403；
  - 所有 POST 必须带会话 cookie，并校验 `Host` 为 `127.0.0.1[:8777]`；缺 cookie / 错 Host 一律 403。若请求带 `Origin`，必须等于 `http://127.0.0.1:8777`；不强制浏览器一定发 Origin（不同浏览器/内嵌 WebView 行为有差异）。
- 页面无外部资源，使用内联 HTML/CSS/JS；所有库内文本（题名、简介、分类、来源）服务端 HTML 转义，响应带 `Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'`。
- 浏览器优先 `Desktop.browse`，失败则打印 URL 让人手动打开。
- 顶部「结束本轮」按钮：二次确认后停服务、任务退出；不代替清零判定。

### 8.2 卡片内容

上半屏判断依据：

- 题名、年份、来源站点、分类、集数 / 线路数；
- **简介全文**（`tb_video.description` 原样，不截 200 字）；
- 模型读数：`score`（四位小数）+ 最高权重片段 `topReason`；
- 证据徽章：豆瓣片单命中/未命中、豆瓣简介命中/缺失、归一题名长度；
- **同名不同年提示**：同归一题名的其它行（年份、活/墓碑、设备/预置来源）全部列出。

下半屏按键区。一条答完才出下一条，不做批量勾选。

### 8.3 按键

| 键 | 动作 | verdict | 是否清退 |
|---|---|---|---|
| 1 | 留 | `keep` | 否 |
| 2 | 不是红色 | `notred` | 是 |
| 3 | 是红但不要 | `red-reject` | 是 |
| 4 | 形态不符（电影/单集等） | `form-reject` | 是 |
| 5 | 挂错简介（同名异物/数据错） | `wrong-work` | 否，只登记待修数据 |
| Esc | 跳过，稍后再问 | 不写 | 否 |

2/3/4 进入二次确认态：卡片写明「《X》YYYY 将从预置片库与设备下次开机时清退，按 Enter 确认，Esc 取消」；确认后才执行。1/5/Esc 立即生效。

跳过只把该条挪到队尾，本轮最多再出现一次；仍跳过则计入「未裁」。

已裁决条目立即离开队列；不提供撤销。改判只能从顶部搜索框（题名包含匹配，最多 20 条）拉回重裁，卡片显示「已有裁决：notred（2026-10-12）；本次将改写」。

### 8.4 失败

清退写入或 labels 追加失败时，卡片停住、红条显示错因、队列不前进；不允许“看起来答完了、实际没落盘”。

---

## 9. 裁决账本与对账

### 9.1 行格式

沿用现有 8 列，`pool = E`：

```text
E<TAB><id><TAB><题名><TAB><年份><TAB>未比<TAB><verdict><TAB><note><TAB><yyyy-MM-ddTHH:mm>
```

- `id`：设备 videoId；仅 asset 存在的条目写 `asset:<id>`。
- `synmatch` 一律「未比」；改写既有非 E 行时保留原 `synmatch`。
- `note` 自证：`score=0.9312 reason=总裁 · 片单未命中/简介缺失 · 设备库 · 来源=极速 · 分类=谍战`。
- 制表符、换行、竖线写入前压成空格；`note` 上限 500 字。
- 时间用本机时区、精确到分钟。

### 9.2 写入规则

- 首次裁决：追加。
- 再次裁决且结论相同：不写，窗口提示「已裁决，未重复写入」。
- 再次裁决且结论不同：原位改写该行的 `verdict / note / labeled_at`；旧结论以 `原判 <verdict> <labeled_at> → ` 前缀保留。多次改判按时间叠加，超长截断并留 `…`。
- 写盘方式：读全文 → 逐行替换 → 同目录 `.tmp` → rename；失败时原文件一个字节不动。
- 同键出现两行以上：工具不猜、不改写，列出文件行号要求人工先合并。

### 9.3 写入顺序

`labels.tsv`（意图）→ asset 墓碑（后果）→ `review_purges.tsv`（设备指令）。

任一步失败：卡片停住、账本标红、重试幂等。先写 labels 的理由是避免“片已经没了、却不知道为什么没了的墓碑”。

### 9.4 对账口径

四类数分清楚，不能混：

| 项 | 定义 | 是否阻塞清零 |
|---|---|---|
| **清退欠账** | 负裁决（`notred / red-reject / form-reject`）且 asset 仍有活行（精确标题+年份；精确未命中时按归一题名+年份找候选，有活行同样算），或 TSV 缺该键 | 是，必须 0 |
| **待装机生效** | asset 无活行（本就不存在也算）、TSV 已含、但**设备快照仍为活行** | 否，单独显示 |
| **已生效** | 设备快照里该键已非活行 | 否 |
| **资产活/设备已清** | 无负裁决，但 asset 有活行、设备快照该键非活 | 否，仅提示 |

对账刻意**不套用队列的墓碑过滤**：队列里任一侧面墓碑就不进队，若同样口径拿来算欠账，“asset 已清、设备还活”会被误判成 0。启动时按上面的定义分别计算并显示。

对账在启动时与每次裁决、改判、补齐后重算。欠账 >0 时顶部红条给「补齐欠账」按钮：按负裁决重放 asset 墓碑与 TSV 生成（幂等），不需要重新裁决。

负裁决与历史 `RESTORES` 的冲突不参与对账：`labels.tsv` 是更新的、唯一的人手事实源；历史恢复记录只属于旧底账。

### 9.5 清零判据

`存疑 0` + `未裁 0` + `清退欠账 0` + `最近一次回测绿`。四项同时为真才算本批次完成；`待装机生效 > 0` 不阻止完成，但必须显示。

---

## 10. 清退双路

### 10.1 asset 库写墓碑

1. 把 `app/src/main/assets/redtv.db` 复制到 `C:/tmp/mod1-review/asset-backup-<时间戳>.db`，打印前后 md5 与活条目数。
2. 在 assets 同目录做工作副本（保证同卷原子替换），**绝不原地开 asset 库**。
3. 按「标题 + `year IS :year` + `deleted = 0 AND status = 1`」找活行；与设备迁移同一口径，`status=0` 的拦停行不动。精确标题未命中时，按归一题名+年份找候选：唯一候选才处理，多于一条则拒绝并列出候选标题交人工。
4. 对每个命中 id：
   - `tb_video`：`deleted = 1`, `status = 0`, `update_time = now`；
   - 其名下线路按同一 `now` 软删；
   - 观看进度痕迹按既有清退 SQL 清掉（`tb_watch_progress` 中指向墓碑的行）。
5. 关闭连接后跑 `PRAGMA integrity_check`；核对「活条目数恰好减少 N」；收走工作副本的 `-wal/-shm`。
6. 原子替换 `redtv.db`，再次确认 assets 目录无旁挂文件。

### 10.2 `review_purges.tsv`

- 位置：`app/src/main/assets/review_purges.tsv`。
- 内容：由 `labels.tsv` 全部 `notred / red-reject / form-reject` 行**整表派生**，不是增量追加。
- 列：`title<TAB>year`；`year` 空写空串，读取时归一为 `null`；键按归一题名 + 年份排序，保证同输入逐字节相同。
- 写临时文件再 rename；文件首行固定 `# title<TAB>year`，不放时间戳（否则哈希每轮都变），解析时跳过 `#` 开头的行。
- 标题或年份含制表/换行则拒绝生成，指出行号。
- 派生而非追加，保证 labels 是唯一事实源；下一轮启动时自动补齐上轮欠账。
- 首轮会把历史负裁决一并带入：现盘 `labels.tsv` 共 165 条负裁决（99 `notred` / 55 `form-reject` / 11 `red-reject`，165 个不同键）。2026-10-26 按标题+年份精确比对，asset 中这 165 个键**没有活行**，所以首轮对 asset 无实际清退；设备侧若仍有活行，属于既有裁决的补执行，迁移日志逐条报命中。

### 10.3 `ReviewPurgeMigration`

在 `CatalogMigrations.ALL` 中紧随 `RedLinePurgeMigration` 之后注册，执行与抹 marker 两侧自动共用。

- 读 assets 里的 TSV；严格解析：注释/表头跳过，重复键折叠，空年归一 `null`，坏行带行号报错并**整表不应用**。
- 每次开机比对文件 SHA-256 与 prefs `review_purge` / `applied_sha256`；相同直接返回。
- 变了才在单事务里逐条：按「标题+年份」取活行（排除 `status=0`）→ 线路同时间戳软删 → 写墓碑 → 清理观看痕迹。
- 日志报「命中 N 行 / 表内 M 条 / 未命中 K 条」；未命中不静默。
- 只有事务成功才写回哈希；失败则下次开机重试。
- `reset()` 删除哈希，供片库恢复后重跑。
- 不改 schema、不 bump DB version。

### 10.4 生效边界

PC 上清退立刻落到源码与 asset；设备上必须**装含新 TSV 的包并冷启一次**才生效。工具不装机、不推送，收工时明说这一句。

### 10.5 回采防线（诚实版）

- 墓碑的 `dedup_key` 只挡「同名同年」再次入库。
- 「源站换个年份回带」不在墓碑射程内；自动改标题黑名单有连坐风险，工具**不自动动**。
- 收工报告单列本批新清退里「不在 `TITLE_BLACKLIST`」的条目，注明「换年份回带未设防」，交用户决定；进黑名单前按项目规矩做连坐核查。

---

## 11. 重训与回测

### 11.1 触发与前置

批次收尾由窗口底部「重训 + 回测」按钮触发；只有以下全部成立才可点：

1. 本轮卡片没有未处理项；
2. 清退欠账为 0；
3. labels 写入、asset 墓碑、TSV 生成三步均成功；
4. 本轮拉回的设备库仍在且有效。

### 11.2 链路

```text
bash ./gradlew --offline :tools:trainer:train
bash ./gradlew --offline :app:testReleaseUnitTest
```

> 2026-10-29 更新：门槛②③原写作两个 `--tests` 类级过滤（只跑那两个类的用例），实测造成门禁视野盲区（`smoke.md` §7.2 B），现按用户裁定改为完整 app 单测。两个具名类仍是全量里的普通一员（本树实测 `FilterModelShippedTest` 13 条 + `FilterModelRulingBatchTest` 8 条，共 912 条里的 21 条），门槛②③的语义判据未变，只是门禁不再只看这 21 条。

- 工具只调进程、读报告、判门槛；模型生成仍由 `TrainMain` 决定。
- `train` 的原子性照旧：`mod1_corpus.tsv`、`assets/filter_model.txt`、`backtest.md` 三件工件在体积预算、`validateShipped` 回读片数、阈值恒 1.01、旧模型可解析四条校验全过之前，一个字节都不写。
- 裁决来源仍是 `labels.tsv` + `ruling_fixture.tsv #purges`；review 工具不新建教材源。

### 11.3 四道门槛

| # | 门槛 | 不过时 |
|---|---|---|
| 1 | `train` 内部校验（预算 131,072 B、回读片数、阈值 1.01、旧模型可解析） | 三件工件未写，窗口红条贴 stdout/stderr 尾部 |
| 2 | `FilterModelShippedTest`：阈值仍 1.01、`blockingEnabled=false`、权重非空、正样本口径未变 | 模型退回上一版 |
| 3 | `FilterModelRulingBatchTest`：池 D 16 条不留分数不得停在 0.5；出厂阈值下 36 条 0 拦停；负向对照阈值 0.0 时全红 | 模型退回上一版 |
| 4 | **本批吸收闸**：本批 `notred` / `red-reject` 裁决，归一后有特征的题名必须 `score > 0.5` | 模型退回上一版，列出未吸收条目与分数 |

吸收闸的两个边界：

- **`form-reject` 不进教材，因此不参与吸收闸**；面板单列为「规则清退」。这是 `TrainingCorpus` 的现状语义，本轮不改。
- 归一后零特征的题名不算训练失败，单列「模型学不到」，建议走标题黑名单人工规则；它们仍由 TSV 清退，不依赖模型。
- 吸收不等于拦停；出厂阈值仍 1.01，本批次不打开自动拦截。

### 11.4 回退

工具在动手前把三件工件复制到 `C:/tmp/mod1-review/pre-train-<时间戳>/`。post-gate 任一不过：

1. 原样写回三件工件，模型 md5 恢复训练前值；
2. `labels.tsv`、asset 墓碑、`review_purges.tsv` **不回退**——裁决是人已经作出的；
3. 窗口红条给出失败门槛、未吸收清单、回退后 md5，可原地重试。

`train` 自身失败时磁盘本来没动，不需要回退。超时 10 分钟强杀整个进程树，再按“磁盘是否被改写”决定回退，而不是相信退出码。

### 11.5 报告

窗口展示四块，正文仍以 `backtest.md` 为准：

1. **教材变化**：正样本 871 → 新值（本轮清退会减少，注明“因本轮清退减少 N 条，恢复片库时自动回来”）、负样本两块增减；
2. **留出集**：第 4 节表原样摘录，标出「误杀留出正样本 = 0 的最高可达阈值」，但**不改 `block_threshold`**；
3. **模型变化**：md5 旧→新、体积、片数、第 7 节新增/移除片段摘要；
4. **队列变化**：用新模型对同一份设备快照重打分，报整库打分对照线 0.90（`ScoreLibrary.DEFAULT_THRESHOLD`）上的存疑部数变化、人工队列线 0.75（§7.2）下的新进队/出队条目、墓碑反向对照命中率变化。因成墓碑而出队单独标注，不算模型功劳。

追加一行到 `docs/superpowers/specs/evidence/2026-10-26-review-loop/retrain_history.tsv`：

```text
time<TAB>model_md5<TAB>model_bytes<TAB>features<TAB>pos<TAB>neg1<TAB>neg2<TAB>batch_rejects<TAB>unabsorbed<TAB>holdout_killpos_at_090<TAB>suspects_at_090<TAB>control_hit_at_090
```

`backtest.md` 每次整体重写、没有历史；这一行是跨轮看准确率是否真在涨的唯一凭据。

### 11.6 准确率读数

- **队列命中率** = 本批「不留」/ 已裁决；
- **吸收率** = 本批可学习的不留条目中 `score > 0.5` 的比例；
- **留出集**：每个可达阈值的误杀数；
- **墓碑反向对照**：同一套码打到已清退墓碑上的命中率；
- **存疑数量趋势**：同一库、同一整库打分对照线 0.90 下逐轮变化。

这些数只用于判断模型是否变好，不用于自动开拦。

### 11.7 提高准确率的候选（记录，本轮不实施）

1. **简介 + 分类入特征**（预期收益最大，未回测）：简介里的“日军/抗战/牺牲”是最强正信号；但会改特征域与模型契约，还要先把 `SynopsisGate` 的纯核心从 Android 依赖里抽出来，必须单独设计与回测。
   > 简介入特征已被 2026-10-28 设计实施（见 docs/superpowers/specs/2026-10-28-mod1-description-features-design.md）；分类入特征本轮仍未做。
2. **不确定度排序**：队列从“高分优先”细化为“离复审线最近优先”，主动学习价值更高；本轮已用高分 ∪ 证据缺口，属于同一方向。
3. **硬负样本挖掘**：把每次误放的高分条目自动进下一轮队列；本轮由用户裁决自然完成，不额外加机制。
4. **规则词表前置级联**：明显非红的标题先用规则挡掉，模型只判灰区；会改变采集链结构，另立工单。
5. **双人抽检一致性**：当前只有一位裁决人，暂无可比对象。
6. **线性模型/更强分类器**：会牺牲可解释性，收益在当前特征域下未证。

本轮边界不动：只按题名打分、出厂阈值 1.01、模型不自动拦截。

---

## 12. 流程固化

### 12.1 写进 `agents.md`

项目指令文件在工作区根 `agents.md`（`redtv-tv/` 内没有同名文件），新增一节：

> **影视内容过滤闭环（固定流程，内容类改动必走）**
>
> 新增/恢复条目、改分类与黑名单、清退、重训模型，一律按同一顺序：
> 1. `bash ./gradlew --offline :tools:trainer:review` 开窗口，强制从设备重拉片库；
> 2. 逐条裁决「留 / 不留」；不留当场双路清退（labels → asset 墓碑 → `review_purges.tsv`）；
> 3. 批次收尾点「重训 + 回测」，§11.3 四道门槛全绿才算通过；
> 4. 收工面板必须同时显示：存疑 0、未裁 0、清退欠账 0、最近一次回测绿。
>
> 只对内容改动生效；日常构建、临时验证包、纯代码修复不受本条约束。含内容改动的正式交付包必须在清零后打。
>
> 生成件不许手改：`review_purges.tsv`、`mod1_corpus.tsv`、`filter_model.txt`、`backtest.md`、`retrain_history.tsv` 全部由工具生成；`labels.tsv` 是唯一的人手裁决账本。工具不提交、不 push、不装机。

### 12.2 边界

- 工具不自动 git 提交、不 push、不打 tag、不装机。
- 不做定时/后台自动重训；重训永远显式点击。
- 不改 `block_threshold`（恒 1.01）。
- 设备侧清退取证放到下一次装机轮，按既有「版本×机型×轮次×落地数」口径另报。

---

## 13. 测试与验收

### 13.1 纯逻辑单测（`tools/trainer/src/test/kotlin/com/redtv/tv/trainer/`）

| # | 用例 | 变异对照（必须变红） |
|---|---|---|
| 1 | 队列排序：分数降序、同分缺口优先、入库时间升序 | 颠倒排序 |
| 2 | 欠账对账：asset 活=欠账；asset 墓碑+设备活=待装机；设备墓碑=已生效；无裁决但 asset 活+设备清=仅提示 | 把待装机算成欠账或反过来 |
| 3 | 同键改判原位改写并保留 `原判 … →`；两行以上报行号拒绝 | 追加第二行 |
| 4 | 吸收闸：有特征的不留必须 >0.5；零特征单列；`form-reject` 不进闸 | 闸门改成 ≥0.5 或把 form-reject 算进去 |
| 5 | 回退：post-gate 失败后三件工件 md5 与训练前逐一相等 | 跳过回退 |
| 6 | TSV 派生：同输入两次逐字节相同；手改一行后与派生值不符 | 改成增量追加 |
| 7 | preflight 解析：非 root、无设备、多设备三种输出都拒绝且不回落旧库 | 任一情况回落旧库 |
| 8 | HTTP 契约：无 cookie / 错 Host / 带错 Origin / 重放 bootstrap token → 403；非法动作不写盘 | 去掉 token 校验 |

### 13.2 `ReviewPurgeMigration` 测试

- 只对 `title+year` 命中的活行生效；墓碑/拦停行不动；
- 线路同时间戳软删、观看痕迹清理；
- 内容哈希不变不重跑；变了整表重放（幂等），TSV 里消失的条目不复活；
- 坏行整表不应用，哈希不写回；
- marker 随 `CatalogMigrations.ALL` 重置；
- 负向对照：marker 在、TSV 被篡改 → 按新内容重算并执行。

### 13.3 冒烟（不写成常驻测试）

- 当前教材跑两次 `train`，模型 md5 必须相同（现基线 `9c2b…`），证明可复现。第二次 `train` 会改写 `backtest.md` 的「与上一版差异」段，因此只比模型 md5，不比报告 md5。
- 同一份库、阈值 0.90：窗口以 0.90 对照线重算的存疑数与 `scoreLibrary` 报告逐行对齐，墓碑对照命中数一致。两条独立实现互相校验，对不上就是有一边错了。
- 在**仓库临时副本**里跑一遍完整流程（拉库副本、造几条裁决、检查 labels/TSV/墓碑/训练四处落点），跑完丢弃，不碰工作树。
- 浏览器键盘 1–5/Esc 做一次人工冒烟；截图按裁定 #481 不进 git。这是本工具唯一不自动化的验收项，登记为缺口。

### 13.4 门禁

- `:tools:trainer:test`
- `:app:testReleaseUnitTest`
- `lintRelease`（只看 error = 0）
- `assembleRelease` 编译级验证（不装机、不打版、不提交）

---

## 14. 风险与缺口

| 风险/缺口 | 影响 | 处置 |
|---|---|---|
| adb/root 不稳定 | 拉库失败 | preflight 停住；不回落旧库；打印重试命令 |
| force-stop 中断采集 | 设备采集停到下次开 App | 开跑前明示；本轮完成即结束 |
| WAL 半截/库损坏 | 打分与清退依据错 | 副本回放 WAL + `integrity_check` + 计数；不过即停 |
| asset 原子替换失败 | 片库损坏 | 工作副本 + 完整性校验 + 同卷 rename；失败保留备份与红条 |
| labels 历史脏行 | 改判错行 | 同键 >1 行即拒绝并报行号 |
| TSV 被手改 | 设备清退异常 | 每次从 labels 全量派生；测试比对派生值；迁移严格解析 |
| 模型过拟合新裁决 | 误杀上升 | 留出集 + 吸收闸 + 回测报告；不自动开拦 |
| 清退不可逆 | 误判无法一键恢复 | 二次确认；无撤销；改判只影响后续教材，不复活片库 |
| 浏览器键盘无自动化 | 交互回归可能漏 | 一次人工冒烟并登记缺口 |
| 设备侧未取证 | 不知迁移是否落地 | 下一次装机轮按「版本×机型×轮次×落地数」另报 |
| `synmatch` 未比 | 同名异物证据缺一维 | 徽章展示片单/简介；`SynopsisGate` 纯核心另立工单 |
| `form-reject` 不进教材 | 模型学不到形态拒收 | 单列「规则清退」；是否入教材另裁 |
| 换年份回采 | 清退条目回归 | 墓碑只挡同名同年；报告点名；不自动改黑名单 |
| 改判 keep 不回滚 | 条目仍处清退态 | 卡片明示；需要复活走人工恢复流程 |

---

## 15. 实施顺序（供 writing-plans 拆任务）

1. **T1 纯核心**：队列排序、对账四态、labels 读写、TSV 派生、吸收闸、preflight 输出解析；全部先写失败测试。
2. **T2 取库与合并**：root 拉库、副本回放、完整性检查、设备∪asset 合并。
3. **T3 窗口**：HttpServer、token/cookie、单页卡片、键盘、确认态、搜索改判、红条、结束按钮。
4. **T4 asset 墓碑**：副本改写、线路/进度清理、校验、原子替换、备份。
5. **T5 设备迁移**：`ReviewPurgeMigration` + `CatalogMigrations.ALL` 注册 + 单测。
6. **T6 重训回测**：调 `train`、跑出包门、吸收闸、回退、报告、历史表。
7. **T7 流程固化**：`agents.md` 新增节、清零面板、生成件卫生检查。
8. **T8 门禁与冒烟**：全量单测、lint、出包编译验证、临时仓库端到端、人工键盘冒烟、双轴自查。

T1–T8 全程遵循 TDD；未获用户放行前不装机、不提交、不打版。

---

## 16. 文件与符号锚点

| 用途 | 路径 / 符号 |
|---|---|
| 随包模型 | `app/src/main/assets/filter_model.txt`；`FilterModel`、`FilterFeatures`、`VideoNormalizer` |
| 裁决账本 | `docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv` |
| 历史清退底账 | `app/src/test/resources/ruling_fixture.tsv #purges`、`RedLinePurgeMigration.PURGES/RESTORES` |
| 回测报告 | `docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md` |
| 训练入口 | `tools/trainer/.../TrainMain.kt`、`TrainingCorpus.kt`、`Learner.kt` |
| 只读整库打分 | `tools/trainer/.../ScoreLibrary.kt` |
| 训练器构建 | `tools/trainer/build.gradle.kts`（`train` / `scoreLibrary` 任务） |
| asset 库 | `app/src/main/assets/redtv.db` |
| 设备数据库名 | `AppDatabase.DB_NAME = "redtv.db"` |
| 开机迁移清单 | `CatalogMigrations.ALL` |
| 既有清退语义 | `Daos.getActiveIdsByTitleYear`、`markTombstone`、`softDeleteAllForVideo` |
| 复查页口径 | `ReviewItemDto.needsAttention` |
| 项目指令文件 | 工作区根 `agents.md` |

---

## 17. 待用户复核的明确事项

1. `agents.md` 新增节的措辞，以及“含内容改动的正式交付包必须清零后打”的边界；
2. 吸收闸只覆盖 `notred` / `red-reject`，`form-reject` 单列「规则清退」；
3. 改判 `keep` 不回滚已清退条目，只在卡片上警示；
4. 待装机生效与「资产活/设备已清」不算欠账，但必须在面板常驻显示；
5. §11.7 的准确率候选本轮全部不实施，只记录。
