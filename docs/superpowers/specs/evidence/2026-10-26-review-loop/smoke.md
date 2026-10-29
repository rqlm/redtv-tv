# Task 8 门禁与冒烟：当场读数

> 全部数字都是本会话现取，不抄计划里的基线。时间戳一律 `date` 实读。

## 1. 起手身份（2026-10-27 11:46 现取）

```
$ date
Tue Oct 27 11:46:09     2026

$ git rev-parse --short HEAD
e0183a4
```

五件生成物（`md5sum` 原样）：

```
9c2b178b06425d4f10a924eb8eeae58e *app/src/main/assets/filter_model.txt
b10a73e8f6861dbeadc550c837dd9a5b *app/src/test/resources/mod1_corpus.tsv
1201354d8794f413e490cf84f056ab12 *docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md
1a24e09cebab4177d67b2c6eb149a059 *app/src/main/assets/review_purges.tsv
md5sum: docs/superpowers/specs/evidence/2026-10-26-review-loop/retrain_history.tsv: No such file or directory
rc=1
```

→ `retrain_history.tsv` **起手不存在**（本轮尚未跑过重训；按计划记「起手不存在」，
Step 11 按「起手不存在 → 主树仍未落盘」核，副本里造出来的随副本丢弃）。

计数：

| 读数 | 值 | 怎么量的 |
|---|---|---|
| `labels.tsv` 行数 | 229 | `wc -l docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv` |
| 教材 `mod1_corpus.tsv` 行数 | 1084 | `wc -l app/src/test/resources/mod1_corpus.tsv` |
| 随包模型字节 | 46,011 | `stat -c '%s'` |
| asset 库总行数 | 1345 | 临时副本 `SELECT COUNT(*) FROM tb_video` |
| asset 库活条目（`deleted=0 AND status=1`） | 879 | 同上 |
| asset 库墓碑（`deleted=1`） | 466 | 同上 |
| 拦停行（`deleted=0 AND status<>1`） | 0 | 同上——「适用性守卫」今天不咬人 |

库计数取法（**临时副本**，主工作树不碰）：

```bash
cp app/src/main/assets/redtv.db /c/tmp/mod1-e2e/redtv-copy.db
platform-tools/sqlite3.exe /c/tmp/mod1-e2e/redtv-copy.db \
  "SELECT 'total',COUNT(*) FROM tb_video;
   SELECT 'live',COUNT(*) FROM tb_video WHERE deleted=0 AND status=1;
   SELECT 'tomb',COUNT(*) FROM tb_video WHERE deleted=1;
   SELECT 'halted',COUNT(*) FROM tb_video WHERE deleted=0 AND status<>1;"
```

asset 库卫生起手：`git status --porcelain -- app/src/main/assets/` = 0 行；`ls app/src/main/assets/ | grep -c 'redtv.db-'` = 0。

## 2. 四道门（2026-10-27 11:52–11:55 现取）

| # | 命令 | 当场读数 |
|---|---|---|
| 门 1 | `bash ./gradlew --offline :tools:trainer:test` | `BUILD SUCCESSFUL in 7s`，rc=0；**24 suites / 274 tests / 0 skipped / 0 failures / 0 errors** |
| 门 2 | `bash ./gradlew --offline :app:testReleaseUnitTest --no-build-cache --rerun-tasks` | 首次未带参数跑出 `FROM-CACHE`（**不算数**），按要求重跑真执行：`BUILD SUCCESSFUL in 1m 27s`，`.executed=26`；**96 suites / 858 tests / 0 skipped / 0 failures / 0 errors** |
| 门 3 | `bash ./gradlew --offline :app:lintRelease` | rc=0；`app/build/reports/lint-results-release.txt` 末行原文：`0 errors, 14 warnings`（warning 数只记本次实跑，不做基线） |
| 门 4 | `bash ./gradlew --offline :app:assembleRelease` | `BUILD SUCCESSFUL in 1m 16s`；`app/build/outputs/apk/release/app-release.apk`，**8,199,917 B**，md5 `1d689918e4cbf32eb49a685cf3b10d1f`。**未复制进 `release/`、未 bump、未打 tag、未装机** |

> 门 2 首次 `FROM-CACHE` 的处置理由：缓存命中＝没真跑，按本项目既有口径（UP-TO-DATE → FROM-CACHE → 真跑三层假绿）必须重跑到 `.executed` 全量。

交付态核对（门 4 之后立刻跑）：

```
$ git status --porcelain -- app/build.gradle.kts RELEASES.md release/
（空）
```

当前树版本号是 HEAD 既有的 `versionCode = 80` / `versionName = "0.4.76-offline"`，本轮一个字没动；交付包口径未受本轮影响。

asset 库卫生（本步复跑）：`git status --porcelain -- app/src/main/assets/` = 0 行；`ls app/src/main/assets/ | grep -c 'redtv.db-'` = 0。

## 3. 冒烟①：可复现训练（2026-10-27 11:51 现取）

副本工作树：`C:/tmp/mod1-e2e/repo`（`git worktree add --detach ... HEAD` → `HEAD is now at e0183a4`），`local.properties` 已拷入副本。

| 动作 | 命令 | 模型 md5 |
|---|---|---|
| 起手 | `md5sum app/src/main/assets/filter_model.txt`（副本） | `9c2b178b06425d4f10a924eb8eeae58e` |
| 第 1 次 train | `bash ./gradlew --offline :tools:trainer:train` | `9c2b178b06425d4f10a924eb8eeae58e` |
| 第 2 次 train | 同上 | `9c2b178b06425d4f10a924eb8eeae58e` |

两次 `BUILD SUCCESSFUL`（2s）。**只比模型 md5**：两次彼此相等，且等于起手读数（＝Step 1 记的 `9c2b178b…`）。

额外事实（不是判据，如实记）：两次 train 之后副本 `git status --porcelain` = **0 行**——连计划预告「第二次 train 必会改写差异段」的 `backtest.md` 都与 HEAD 字节一致。也就是说本轮训练连报告都是可复现的。

互校：

```
$ bash ./gradlew --offline :tools:trainer:review --args="--hygiene"
hygiene: OK
rc=0
```

（控制台中文显示为 GBK 乱码是 Gradle 启动层再编码的既有显示假象，见 `tools/trainer/build.gradle.kts` 里 T5 的注释；判据取 `hygiene: OK` 这一行 ASCII。）

## 4. 冒烟②：双实现互校（2026-10-27 11:56 现取）

在 asset 库副本上跑 `scoreLibrary`（只读副本，主工作树不碰）：

```
$ bash ./gradlew --offline :tools:trainer:scoreLibrary -Pdb=C:/tmp/mod1-e2e/redtv-copy.db -Pout=C:/tmp/mod1-e2e/q6
dropped=44 controlHit=263
```

`Q6Report.format(view)` 那一行（jshell 直接调 `Q6Report`，读同一份 `q6_review_table.md`）：

```
q6 live=879 tomb=466 threshold=0.9000 suspects=44 controlHit=263
```

- `align` 结论：真库用例 `两条实现对同一份 asset 库给出同一批存疑条目` 断言 `problems == emptyList` 跑绿 → **两份实现对得上**（报告侧 44 条存疑、墓碑侧 263 条命中，与闭环侧按 `Retrain` 口径重算一致）。
- 读数自洽：`suspects=44` == `scoreLibrary` 的 `dropped=44`；`controlHit=263` == `controlHit=263`。

### 变异取证 X1–X7（每条改完即 `rm -rf tools/trainer/build/test-results` 再跑）

基线：聚焦 `tests="9" skipped="0" failures="0" errors="0"`；`Q6Report.kt` md5 `f12757b9a39c45ab53993af43de0c80b`、`Q6ReportTest.kt` md5 `686b8bf9f9f3fa39d705e0857296cd6d`。

| # | 变异 | 结果 |
|---|---|---|
| X1 | `parse` 去掉 §2/§3 切节，全文扫 `DETAIL_ROW` | rc=1；红面 4 条，含目标 `§2 明细只取第二节不把反向对照的墓碑混进来`（红面偏宽是计划已预告的现象） |
| X2 | 阈值不符时只 `println` 继续 | rc=1；RED `报告阈值与期望线不符就不许当成本轮复审线用` |
| X3 | `LIB_LINE` 读不到回 `0 to 0` | rc=1；RED `读不到活条目那行就报错而不是回 0` |
| X4 | 删 `if (a.live != b.live)` 那行 | rc=1；RED `总数相等但活这一维错位也要单独点名` |
| X5 | 存疑比对改成只比 `size` | rc=1；RED `同数不同集合不许当成对得上`（本条为按计划新增的第 9 条常驻用例） |
| X6 | 删 `if (a.controlHit != b.controlHit)` 那行 | rc=1；`tests="9" failures="1"`；RED `墓碑对照命中数对不上也要点名` |
| X7 | 真库用例两句 `assertEquals(生产计数, 集合大小)` 各删一句（两向都试） | **两次都仍绿**（`tests="9" failures="0" errors="0"`），套件条数不变 → **X7 无牙**，见第 7 节 |

每次变异后还原并复核 md5 回到上面两个基线值。X7 两向复原后再次复核：`f12757b9a39c45ab53993af43de0c80b` / `686b8bf9f9f3fa39d705e0857296cd6d`，聚焦 9/0/0/0，全模块 24 suites / 274 tests / 0/0。

## 5. 冒烟③：端到端（副本 `C:/tmp/mod1-e2e/repo`，2026-10-27 19:58–21:16 现取）

### 5.1 副本工作树与本步起手脏集合

副本工作树：`C:/tmp/mod1-e2e/repo`（`git worktree add --detach` → `HEAD is now at e0183a4`），`local.properties` 已拷入副本。
主工作树全程只读（本步没在主树写过任何字节）。

**本步起手脏集合与计划预告不一致，如实记**：

| 落点 | 计划预告的起手脏集合 | 实测起手（20:50:01 快照） | 原因 |
|---|---|---|---|
| `filter_model.txt` | M（Step 7 两次 train 留下的） | **不脏**（与 HEAD 字节一致，md5 `9c2b178b…`） | 重训已回退，模型恢复成 HEAD 版 |
| `docs/…/2026-10-13-mod1/backtest.md` | M | **不脏**（与 HEAD 字节一致，md5 `1201354d…`） | 同上 |
| `docs/…/2026-10-12-mod1/labels.tsv` | 预期不脏 | **M**（708 行 / 161,191 B / md5 `178d628f…`） | 19:58 起的裁决窗口在**副本**里跑完两批人工裁决（196 + 283 = 479 条），落点正是台账 |
| `app/src/main/assets/review_purges.tsv` | 预期不脏 | **M**（199 行 / 3,747 B / md5 `160df9e7…`） | 同上（派生表） |
| `app/src/main/assets/redtv.db` | 预期不脏 | **M**（15,364,096 B / md5 `a889748e…`） | 同上（7 条「不留」写墓碑） |

⇒ 判据一律按「**相对本步起手新出现**」比；Step 7 那两次 train 的 `M` 已经不在（模型/报告被回退成 HEAD 字节），
冒烟工件（21:11 一批 + 21:19 冒烟④ 5 条）也已在冒烟④ 之后回滚掉。

### 5.2 四处落点（判据取「相对本步起手新出现」，原文照抄）

```
$ cd /c/tmp/mod1-e2e/repo

# 台账
$ git status --porcelain -- docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv
 M docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv
$ wc -l docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv
708 docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv

# 派生表
$ git status --porcelain -- app/src/main/assets/review_purges.tsv
 M app/src/main/assets/review_purges.tsv
$ head -2 app/src/main/assets/review_purges.tsv
# title	year
51号兵站	1961

# 训练三件
$ git status --porcelain -- app/src/main/assets/filter_model.txt docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md
（空）
$ ls docs/superpowers/specs/evidence/2026-10-26-review-loop/retrain_history.tsv
ls: cannot access '.../retrain_history.tsv': No such file or directory

# 全量
$ git status --porcelain
 M app/src/main/assets/redtv.db
 M app/src/main/assets/review_purges.tsv
 M docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv
```

| 落点 | 计划判据 | 实测 | 结论 |
|---|---|---|---|
| 台账 | 出现且只出现这一个 M；行数 = 起手 + 本次裁决数 | 1 个 M；708 行 | 落点在、M 唯一；行数与起手相同（479 条裁决发生在本步起手之前） |
| 派生表 | 表头逐字 `# title\tyear`；无时间戳列 | `# title	year` / `51号兵站	1961`；199 行；无时间戳列 | 逐字合 |
| 墓碑 | 被裁「不留」的那几条 `deleted=1`，逐条命中 | 7 条全部命中（见 5.3） | 一条不落 |
| 训练 | 三件齐；历史表末行 12 列、md5 与盘上模型一致 | 模型/报告不脏、`retrain_history.tsv` 未生成 | **不成立**——重训实跑后门槛②③红，按 spec §11.4 已回退（三件恢复训练前内容），本轮不写历史行 |

除这四件外副本 `git status` 没有多出别的 M/??。

### 5.3 墓碑逐条命中（7 条「不留」，`sqlite3` 直查副本 asset 库）

主树 HEAD 版 asset 库（`audit-main.db`，md5 `7d1e24f7…`，879 活 / 466 墓碑）→ 副本批次末库（md5 `a889748e…`，872 活 / 473 墓碑），
差 7 条 `deleted 0→1`：

| id | 题名 | 年 | 台账判由 | 在派生表里 |
|---|---|---|---|---|
| 1069 | 谍战之特殊较量 | 2004 | notred | 是 |
| 968 | 上海，上海 | 2010 | notred | 是 |
| 943 | 警察世家 | 2001 | notred | 是 |
| 778 | 烽火线 | 2017 | red-reject | 是 |
| 513 | 凯旋在子夜 | 1987 | red-reject | 是 |
| 751 | 上海滩喋血枭雄 | 2013 | red-reject | 是 |
| 85 | 五星红旗迎风飘扬 | 2011 | red-reject | 是 |

（`notred` ×3 + `red-reject` ×4 = 7；派生表只收负例，7 条全部在表内，一致。）

### 5.4 重训实跑与回退（20:42–20:47 现取）

面板输出（`retrain-out.html` 抄出的原文）：`回测 红`、`门槛②③ 出包门`、`回退：三件工件恢复训练前内容，本轮不写历史行。`

门禁②③红面（`C:/tmp/mod1-e2e/evid/*.xml`，UTF-8 读 `tests=/failures=/errors=`）：

| 套件 | tests | failures | 红面用例 |
|---|---|---|---|
| `FilterModelShippedTest` | 9 | 3 | `随包模型在正语料上的分数分布钉在实测位`、`三份正语料的规模没有悄悄变化` 等 |
| `FilterModelRulingBatchTest` | 6 | 2 | `三份证据源都读得到，规模对得上` 等 |

回退后复核：`filter_model.txt` md5 回到 `9c2b178b…`、`backtest.md` 回到 `1201354d…`、`mod1_corpus.tsv` 回到 `b10a73e8…`，
`git status --porcelain --` 这两件 = 空，`retrain_history.tsv` 未生成（被回退的尝试没资格写历史行）。

### 5.5 丢弃后主工作树三件核对（21:33 现取，Step 11 实跑）

丢弃动作：`git worktree remove --force /c/tmp/mod1-e2e/repo` → rc=255
（`error: failed to delete 'C:/tmp/mod1-e2e/repo': Permission denied`）；
**git 侧的 worktree 注册已注销**：`git worktree list` 只剩主树 1 行，`git worktree prune` 后仍 1 行。
目录删除失败＝有进程占着句柄（现场：gradle daemon PID 14456、kotlin daemon PID 18064），登记为 §7.5 遗留。

主工作树核对（`cd` 主树，`date` = `Tue Oct 27 21:33:52 2026`，HEAD = `1e55e04`）：

```
$ md5sum app/src/main/assets/filter_model.txt \
         app/src/test/resources/mod1_corpus.tsv \
         docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md \
         app/src/main/assets/review_purges.tsv
9c2b178b06425d4f10a924eb8eeae58e *app/src/main/assets/filter_model.txt
b10a73e8f6861dbeadc550c837dd9a5b *app/src/test/resources/mod1_corpus.tsv
1201354d8794f413e490cf84f056ab12 *docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md
1a24e09cebab4177d67b2c6eb149a059 *app/src/main/assets/review_purges.tsv
md5sum: docs/superpowers/specs/evidence/2026-10-26-review-loop/retrain_history.tsv: No such file or directory
rc=1
```

四件 md5 与 §1 起手读数逐字相同；`retrain_history.tsv` 仍「起手不存在」⇒ 主树从未落盘历史行
（副本里那次被回退的重训没资格写历史行，丢弃后不可能凭空长出来）。

```
$ git status --porcelain | grep -E "redtv\.db|labels\.tsv|filter_model\.txt|review_purges|backtest\.md"
（空）

$ ls app/src/main/assets/ | grep -c 'redtv.db-'
0

$ git status --porcelain --untracked-files=no
（空＝主树零改动）

$ wc -l docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv app/src/main/assets/review_purges.tsv
 229 docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv
 166 app/src/main/assets/review_purges.tsv
```

台账 229 行、派生表 166 行＝**主树仍是未裁决态**（副本批次末是 708 行 / 199 行）。
⇒ 副本里跑出来的 479 条人工裁决 + 7 条清退**没有留在主树**，也没被回滚覆盖掉任何主树内容。

**保全件（不进 git）**：`C:/tmp/mod1-e2e/merge-candidate/` 存着副本批次末的三件
（labels `178d628fbfae7a67fe11caaa4efe8082`、review_purges `160df9e7d61f203764d6361f069087be`、
redtv.db `a889748e64c84d3d59fc287ebdfcd5e0`），
即「worktree 丢弃」丢掉的只是检出目录，用户裁决成果另有一份在 tmp 里等着并回与否的裁定。

## 6. 冒烟④：键盘逐键（2026-10-27 21:19–21:21 现取）

> 取证方式：**MCP 浏览器没有可见视口**（`NATIVE_BROWSER_VIEWPORT_UNAVAILABLE: viewport=0x0, visible=false, attached=false, visibilityState=hidden`），
> 计划要求的「每键一次成对截图」**不可得**；且 `press_key` 不派发真实按键事件。
> 改走页面自身的 keydown 委托：`document.dispatchEvent(new KeyboardEvent('keydown',{key,bubbles:true,cancelable:true}))`，
> 每次派发后 `await sleep(1600)` 再当场读 DOM（`.card h2` / `.confirm` / `.notice` / `.err` / `.ruled` / `.panel span`）。
> 完整读数表落 `C:/tmp/mod1-e2e/keys/keys-table.txt`（**不进 git**）。

### 6.1 起手

```
$ date
Tue Oct 27 21:19:25     2026

panel: 存疑 0 | 未裁 0 | 清退欠账 0 | 待装机生效 44 | 已生效 154 | 资产活/设备已清 1 | 最近一次回测 红 | 还没清零
card : 队列已空
```

队列已空 ⇒ 按键没有卡可裁。先走搜索页「拉回重裁」把 5 条已裁决条目拉回队首（`pull(key)` → `POST /pull`）：
我是红军|2016、五星红旗迎风飘扬|2011、潜行者翟天临版|2015、东方红1949|2009、民国秘档：乱世人物与惊天谜案|2022。

### 6.2 键 → 页面反应（逐行当场读数）

| # | 键 | 卡片题名 | 页面反应 | 面板变化 | 落盘后 md5（labels / purges / redtv.db） |
|---|---|---|---|---|---|
| 1 | `4` | 我是红军 | confirm：「《我是红军》2016 将从预置片库与设备下次开机时清退（判由：form-reject），按 Enter 确认，Esc 取消」；卡片不换 | 未裁 5 不变 | — |
| 2 | `Esc` | 我是红军 | confirm 消失；notice：「已取消，这条还留在卡片上」；卡片仍是《我是红军》 | 未裁 5 不变 | — |
| 3 | `4` | 我是红军 | 第二次进确认态，confirm 文案同上 | 未裁 5 不变 | — |
| 4 | `Enter` | 我是红军→五星红旗迎风飘扬 | 落盘，**无横幅**（`Outcome.Advanced` 不带文案）；卡片前进 | 未裁 5→4，待装机 44→45 | `0b7dd056…` / `6c06e588…` / `b052f116…`（库未动） |
| 5 | `2` | 五星红旗迎风飘扬 | confirm：「…（判由：notred），按 Enter 确认，Esc 取消」 | 未裁 4 不变 | — |
| 6 | `Esc` | 五星红旗迎风飘扬 | notice：「已取消，这条还留在卡片上」 | 未裁 4 不变 | — |
| 7 | `2` | 五星红旗迎风飘扬 | 第二次进确认态 | 未裁 4 不变 | — |
| 8 | `Enter` | 五星红旗迎风飘扬→潜行者翟天临版 | 落盘，无横幅；卡片前进 | 未裁 4→3，待装机 45→45（该条已退过，待装机不增） | `3a4aec7d…` / `6c06e588…`（表未变：form-reject→notred 同属负例）/ `b052f116…` |
| 9 | `3` | 潜行者翟天临版 | confirm：「…（判由：red-reject），按 Enter 确认，Esc 取消」 | 未裁 3 不变 | — |
| 10 | `Enter` | 潜行者翟天临版→东方红1949 | 落盘，无横幅；卡片前进 | 未裁 3→2，待装机 45→46 | `ea989ca0…` / `4843be34…`（wrong-work→red-reject ⇒ 派生表多一行）/ `b052f116…` |
| 11 | `5` | 东方红1949 | **无二次确认**，直落盘；无横幅；卡片前进到《民国秘档》 | 未裁 2→1，待装机 46→46 | `31507536…` / `4843be34…`（表未变：wrong-work 不是负例） |
| 12 | `1` | 民国秘档：乱世人物与惊天谜案 | **无二次确认**，直落盘；无横幅；卡片变成「队列已空」 | 未裁 1→0，待装机 46→45（不再是负例 ⇒ 派生表少一行） | `31507536…` / `db786b9c…` |

末态（21:21:06）三件 md5：`labels 315075368a50f4bf6ca6772e1cc7f0dc` / `purges db786b9c92f914088e17b87017113cbf` / `redtv.db b052f1164073828d764bd66af1efa342`。

**逐键行为小结（全部有当场读数）**：键 `2`/`3`/`4` 是清退判 ⇒ 必须二次 `Enter` 才落盘，`Esc` 取消且卡片不动；
键 `1`/`5` 不清退 ⇒ 无二次确认、直落盘。落盘成功时页面**没有横幅**（`Outcome.Advanced` 不带文案）。

### 6.3 台账落点与改判留痕（末态 grep 原文）

```
18:C	116	川岛芳子	1990	keep
227:D	D34	民国秘档：乱世人物与惊天迷案		notred        ← 另一条同名不同年，没动
231:E	1730	民国秘档：乱世人物与惊天谜案	2022	keep
235:E	85	五星红旗迎风飘扬	2011	notred
480:E	1443	我是红军	2016	form-reject
674:E	1713	潜行者翟天临版	2015	red-reject
709:E	893	东方红1949	2009	wrong-work
```

改判留痕（第 480 行原文，截断显示）：

```
原判 wrong-work 2026-10-27T21:11 → score=0.5000 reason=无片段命中 · 片单未命中/简介缺失 · 设备库 · 来源=火狐资源 · 分类=革命历史 · 重裁: … · 重裁: … · 重裁: …
```

派生表末态含这五条里的三条：五星红旗迎风飘扬|2011、我是红军|2016、潜行者翟天临版|2015；
东方红1949（wrong-work）与民国秘档（keep）不在表内 ⇒ 派生表只收负例。

### 6.4 redtv.db 为什么一个字节都没动

冒烟④ 起手（21:19:25）到末态（21:21:06），`redtv.db` md5 恒为 `b052f1164073828d764bd66af1efa342`，文件 mtime 恒为 21:11:23（早于冒烟④ 起点 ⇒ 冒烟④ 期间无写入）。

这 5 条在预置片库（asset 库）里一条都查不到：id 85、893 早就是墓碑，其余 3 条压根不在库里。
⇒ 键 2/3/4 的 asset 清退走 `TombstoneChoice.None` 分支，**静默当成功，库不变**；
面板「待装机生效」的增减来自台账/派生表侧，不是库侧。见第 7 节 `REVLOOP-GAP-NOTLIVE`。

### 6.5 冒烟工件回滚

冒烟④ 的 5 条裁决、以及 21:11 那一批，全是冒烟工件（不是人的裁决：判据是同一行在一分钟内被反复改判，且行 480/709 的原判时间戳晚于 20:50 批次末快照）。
冒烟④ 之后把副本三件回滚到批次末快照 `C:/tmp/mod1-e2e/keys-snap/`，复核 md5 回到：

```
178d628fbfae7a67fe11caaa4efe8082 *docs/…/2026-10-12-mod1/labels.tsv   （708 行）
160df9e7d61f203764d6361f069087be *app/src/main/assets/review_purges.tsv（199 行）
a889748e64c84d3d59fc287ebdfcd5e0 *app/src/main/assets/redtv.db          （15,364,096 B / 872 活 / 473 墓碑）
```

## 7. 缺口与遗留

### 7.1 缺口台账

| 编号 | 缺口 | 处置 |
|---|---|---|
| `REVLOOP-GAP-AGENTS` | 工作区根 `agents.md` 的流程节不在提交面（清洁检出无从校验） | Task 7 已登记；`ProcessFlowTest` 在缺文件时报 null 而非假绿 |
| `REVLOOP-GAP-KEYS` | 浏览器键盘 1–5/Esc 无自动化（spec §14 第 9 行） | 一次人工冒烟（本节 §6）+ 本行常驻登记 |
| `REVLOOP-GAP-WIRING` | `ReviewServer` / `ReviewMain` 真接线无单测（要真端口/真浏览器/真设备） | Task 4 起就登记；靠 Step 8 的门禁实跑与 Step 10 的端到端留证 |
| `REVLOOP-GAP-DEVICE` | 设备侧迁移生效未取证（不装机本轮） | 下一次装机轮按「版本×机型×轮次×落地数」另报 |
| `REVLOOP-GAP-E2E` | 仅当 Step 9 未放行时成立 | **本轮已放行 ⇒ 不成立** |
| `REVLOOP-GAP-SHOT` | MCP 浏览器无可见视口（`viewport=0x0 / visibilityState=hidden`）⇒ 计划要求的「每键一次成对截图」不可得 | 改以逐键 DOM 读数表代替（`C:/tmp/mod1-e2e/keys/keys-table.txt`），本行常驻登记 |
| `REVLOOP-GAP-KEYEVENT` | MCP 浏览器 `press_key` 不派发真实按键事件 | 改走页面自身 keydown 委托（`document.dispatchEvent(new KeyboardEvent(...))`）派发，页面行为与真人按键同路径 |
| `REVLOOP-GAP-RELOAD` | `GET /` 刷新不重放任何 outcome 文案：确认态刷新后横幅消失但服务端 pending 仍在 ⇒ 用户再按 `Enter` 会盲确认 | **已解（2026-10-29，用户裁定「刷新重放待确认横幅」）**：`ReviewSession.pendingConfirmText()` + `ReviewServer.render` 从会话状态取横幅，提交 `a838b92` |
| `REVLOOP-GAP-WARNRELOAD` | `Outcome.Advanced.warn`（如「预置片库里没有可清退的活行」这句实话）只活在当次 `/act` 响应里；`GET /` 只重放 confirm 与待确认状态，上一次的 warn 刷新即丢 | 与 `-RELOAD` 同构，不在 2026-10-29 四条裁定范围内，本轮只登记不修 |
| `REVLOOP-GAP-CHAIN` | 改判留痕链越叠越长：`stripChain` 只剥 `原判 … → ` 前缀，不剥尾部的 ` · 重裁: …` 链；`NOTE_MAX=500` 的 `clamp` 叠够后从尾部截断，会把最新「重裁:」证据切掉 | **已解（2026-10-29，用户裁定「超长从最旧一跳丢，保最新」）**：`ReviewLedger.foldChain` 从最旧段折叠并留 ` · 更早 n 段留痕已折叠`，提交 `55071a7`。主树现值（2026-10-29 15:19 实跑）：`rows=702 chainRows=2 maxHops=1 maxNoteLen=333 tailEllipsis=0`（原始 awk 在零命中时打印空串，此处记为 `0`）——旧登记那组「第 480 行 3 段重裁」量的是副本工作树，不是主树 |
| `REVLOOP-GAP-NOTLIVE` | asset 清退走 `TombstoneChoice.None` 时**静默当成功**：库里没有该条目，面板照说「将从预置片库与设备下次开机时清退」，实际库一个字节没动 | **已解（2026-10-29，用户裁定「如实报『预置库无此条』，不卡队列」）**：`Writers.purgeAsset` 改三态 `PurgeOutcome`，`NotInAsset` 走 `Outcome.Advanced.warn` 上屏；台账与派生表照写、队列照走、`panel().debt` 仍为 0（spec §9.4 本就不算欠账），提交 `88c0702`；队列排到最后一条时同样上屏（`ReviewServer.render` 在 `card == null` 分支不再丢 error/notice）；文案对「题名+年份从未命中」与「上一轮已经清退过（重试路径）」两态都成立。 |
| `REVLOOP-GAP-PIN` | 门禁②③的「读数钉」与人工裁决互锁：任何一次裁决改动教材/片库后，硬编码的计数钉必红 | **已解（2026-10-28，用户裁定「门禁收窄到语义判据」）**：钉死的计数与分布指纹全拆，改钉跨件互校（见 §8.2） |
| `REVLOOP-GAP-GATEFILTER` | 门禁命令是**类级过滤**（`--tests` 两个类，共 20 条 = `FilterModelShippedTest` 12 + `FilterModelRulingBatchTest` 8），门禁视野外的真实失败看不见 | **已解（2026-10-29，用户裁定「门禁改跑 app 全量单测」）**：`Retrain.GATE_TASKS` 去掉两个 `--tests` 类级过滤，提交 `eaea5af`。2026-10-29 实跑：`FilterModelShippedTest` 13 条 + `FilterModelRulingBatchTest` 8 条 = 21 条，app 全量 912 条；缺口描述里的「20 = 12 + 8」是 2026-10-26 读数 |
| `REVLOOP-GAP-RED` | 本轮裁决后 app 全量单测 **858 tests / 4 failed** ⇒ 按 AGENTS.md 现在不能打交付包 | **已解（2026-10-28）**：连坐基线随裁决更新后全量 **863 tests / 0 failed / 0 error**（§8.4） |
| `REVLOOP-GAP-LEDGER` | 479 条人工裁决 + 7 条清退只存在于副本工作树，未并回主树 | **已解（2026-10-28，用户裁定「并回三件，走完整闭环」）**：三件已并回主树，md5 与保全件逐字相同（§8.1） |

### 7.2 三条严重发现（当场读数）

**A. 门禁②③的读数钉与裁决互锁（严重）**
重训后的门禁红面：

```
FilterModelShippedTest  :: 随包模型在正语料上的分数分布钉在实测位
    expected:<[529, 52, 322, 174]> but was:<[522, 52, 320, 173]>
FilterModelShippedTest  :: 三份正语料的规模没有悄悄变化
    预置片库活条目 expected:<879> but was:<871>
FilterModelRulingBatchTest :: 三份证据源都读得到，规模对得上
    预置片库活条目 expected:<879> but was:<871>
```

spec §11.3 门槛②的原话是「正样本口径未变」，实现翻译成了「计数钉死」。人工裁决一旦改动教材或片库规模，
钉死的计数必红 ⇒ 裁决与重训互锁，闭环走不到「四道门全绿」。
三个修法（须用户裁定）：**(i)** 门禁收窄到 spec §11.3 明写的语义判据，把「读数钉」移出门禁；
**(ii)** 读数钉改为从 `backtest.md` 现场推导，不再写死；
**(iii)** 每次裁决后人工更新 5 处钉值。

> **处置（2026-10-28）**：用户裁定 **修法 (i)「门禁收窄到语义判据」**。
> 钉死的计数（879/1501/1140）与分布指纹（529/52/322/174）**全拆**，
> 换成四条跨件互校（§8.2），并用变异取证证明新门禁仍有牙（§8.3）。本段红面原文留档，不再是现状。

**B. 门禁命令是类级过滤，掩盖门禁视野外的真实失败（严重）**
门禁命令（`Retrain.kt` 第 47–48 行 / 计划第 5481–5485 行）：

```
:app:testReleaseUnitTest --tests com.redtv.tv.core.spider.FilterModelShippedTest
                           --tests com.redtv.tv.core.spider.FilterModelRulingBatchTest
```

只跑 15 条用例。同一份代码全量真跑（`--no-build-cache --rerun-tasks`，`858 tests completed, 4 failed`，`BUILD FAILED in 1m 2s`），
4 条失败里有 **2 条在门禁视野外**：

```
com.redtv.tv.core.spider.RedLineWordCollateralTest > 体裁排除词的连坐实况与基线一致 FAILED
    expected:<[…|婚|标题0|简介80|…]> but was:<[…|婚|标题0|简介78|…]>（另：暗恋 简介12→11）
```

⇒ 门禁绿 ≠ 全量绿。本轮门禁视野内的红是「钉与裁决互锁」，视野外的红是「连坐基线随裁决漂」。

> **处置（2026-10-28）**：**盲区仍在**（门禁命令本轮未改，仍是 `--tests` 两个类），
> 登记为 `REVLOOP-GAP-GATEFILTER` 常驻行。
> 但「视野外的红」本身已消：连坐基线随裁决更新后，全量跑绿（trainer 285 + app 863 = 1148 条，0 failure 0 error，§8.4）。

**C. 本轮裁决把 app 全量单测打成红 ⇒ 现在不能打交付包**
全量 4 条失败全部与本轮裁决后的片库/教材变化同源（活条目 879→871、连坐基线 婚 80→78 / 暗恋 12→11）。
按 AGENTS.md「交付态：HEAD ≠ 交付包；含内容改动的正式交付包必须在清零后打」，**本轮不打版、不装机**；
交付包仍是记忆里的 v0.4.75-offline。

> **处置（2026-10-28）**：**红已清**（§8.4 全量 0 failure 0 error）。
> 但**仍不打版、不装机**：用户裁定的闭环顺序是「并回三件 → 修门禁 → 重训 → 更新连坐基线 → 全量绿 → **再议打版**」，
> 「再议打版」这一步尚未发生。交付包仍是 v0.4.75-offline（§13.2 复核）。

### 7.3 两条代码级遗留（不改，留给后续任务）（2026-10-29 已解，见节末）

1. **改判留痕链越叠越长 + 500 字截断**（`ReviewLedger.stripChain` / `reviseNote`）：
   `stripChain` 用 `CHAIN.replace(note, "")` 只剥掉 `原判 … → ` 前缀，尾部的 ` · 重裁: …` 段每改判一次叠一段，
   与代码注释「链子不许越叠越长」相反；`NOTE_MAX=500` 的 `clamp` 叠够后从尾部截断，最新的「重裁:」证据会被切掉。
   台账第 480 行实测：`原判 wrong-work … · 重裁: … · 重裁: … · 重裁: …`。
2. **asset 清退 `None` 分支静默当成功**（`ReviewMain` 的 `purgeAsset` 闭包：`TombstoneOutcome.Refused` 之外一律 `null`）：
   `TombstoneChoice.None`（库里查不到该条目）被当成功返回 ⇒ 面板说「已清退」，库不变，「待装机生效」的数也不是库侧的真账。

> **处置（2026-10-29）**：上面两条已在 `docs/superpowers/plans/2026-10-29-review-loop-gap-fixes.md` 的四件修复里结案（§7.1 对应行的提交号）。
> 第 1 条提到的「第 480 行 3 段重裁」出自副本工作树，主树现值见 §7.1 同行的 2026-10-29 实跑数字。

### 7.4 交付态与未动的东西

- `app/build.gradle.kts` / `RELEASES.md` / `release/` 本轮零改动（`git status --porcelain -- app/build.gradle.kts RELEASES.md release/` = 空）。
- 未 bump 版本号、未打 tag、未 push、未装机。
- 主工作树全程只读；所有冒烟改动都发生在 `C:/tmp/mod1-e2e/repo` 副本里，并已回滚到批次末快照。
- `C:/tmp/mod1-e2e/keys/keys-table.txt`（逐键读数表）落 `C:/tmp`，**不进 git**。

### 7.5 现场残留（不影响主树）

| 残留 | 现状 | 说明 |
|---|---|---|
| `C:/tmp/mod1-e2e/repo` | 空目录，`rmdir` 与 `mv` 均报 `Device or resource busy` | worktree 注册已注销（`git worktree list` 只剩主树），只是目录句柄被 gradle/kotlin daemon 占着；两个 daemon 退出后可再删，**未删**（删除会碰用户进程，不代劳） |
| `C:/tmp/mod1-e2e/merge-candidate/` | 三件保全件在 | 等「479 条裁决 + 7 条清退是否并回主树」的裁定 |
| `C:/tmp/mod1-e2e/` 其余现场件 | 在 | `asset-*.db`、`evid/*.xml`、`full-app-tests.log`、`backup-labels-*.tsv` 等取证件，不进 git |

## 8. 并回三件 → 门禁收窄 → 重训 → 全量绿（2026-10-28 当场读数）

本节记的是用户裁定的闭环顺序落地后的状态：**三件并回主树 → 门禁②③收窄到语义判据 → 重训 →
连坐基线更新 → 全量单测跑绿**。全部读数当场重跑，不是引用上一轮的。

### 8.1 三件并回核对（md5 逐字相同）

主树五件生成件（`md5sum` 现算）：

| 件 | 路径 | md5 | 规模 |
|---|---|---|---|
| 台账（唯一人手件） | `docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv` | `178d628fbfae7a67fe11caaa4efe8082` | 708 行 |
| 教材派生表 | `app/src/test/resources/mod1_corpus.tsv` | `5d92204366d3bc71fea93100cadbf567` | 1108 行 |
| 清退墓碑表 | `app/src/main/assets/review_purges.tsv` | `160df9e7d61f203764d6361f069087be` | 199 行 |
| 随包片库 | `app/src/main/assets/redtv.db` | `a889748e64c84d3d59fc287ebdfcd5e0` | 15,364,096 B |
| 随包模型 | `app/src/main/assets/filter_model.txt` | `9210264c87e8d7bf17f832d6f6e58cfa` | 46,099 B |

并回来源 `C:/tmp/mod1-e2e/merge-candidate/` 的三件（台账 / 片库 / 墓碑表）与主树**逐字相同**：

```
178d628fbfae7a67fe11caaa4efe8082  merge-candidate/labels.tsv  ==  主树 labels.tsv
a889748e64c84d3d59fc287ebdfcd5e0  merge-candidate/redtv.db    ==  主树 redtv.db
160df9e7d61f203764d6361f069087be  merge-candidate/review_purges.tsv == 主树 review_purges.tsv
```

### 8.2 门禁②③收窄：写死的计数钉全拆，换成语义判据

用户裁定的修法是「门禁收窄到语义判据」：把写死的计数钉换成**口径自洽**判据。
被拆掉的读数钉：正样本条数 879、证据源条数 1501 / 1140、分布指纹 529/52/322/174、
池 D 的 36 / 20 / 16、编号区间 D21..D36、两条翻案的精确分数 0.9935358588660986、
两栏端点 MIN_REJECT / MAX_KEEP、连带拦停名单 3 条 / 5 条。

拆完之后落在**六条跨件互校**上（`FilterModelShippedTest` 12 条 + `FilterModelRulingBatchTest` 8 条）：

| 判据（用例名逐字） | 量的东西 |
|---|---|
| `正样本口径未变：教材教的都还活着，片库多出来的都有冲突记录` | **集合**口径，不是计数：教材还在教的正样本必须仍在活条目里；片库多出来的活条目必须有冲突剔除记录解释 |
| `两份外部证据源一行都不许被解析器静默丢掉` | 每一行都得解析出题名（少一行＝解析器把它吞了） |
| `随包模型、教材派生表、回测报告三处互校` | 模型 meta 的 `pos_count`/`neg1_count`/`neg2_count`/`feature_count` ↔ 教材派生表层行数；报告 §1 三个条数 ↔ 教材派生表；报告 §7 的 md5 ↔ 盘上模型 |
| `随包模型的逐片出处必须与教材派生表现算的一致` | 模型每行 `# neg=N pos=M` ↔ 教材派生表现算的 df，**逐片相等**（这是原分布指纹的语义替代，且不受 1500 名截断影响） |
| `回测报告的阈值曲线必须与随包模型在教材正样本上的实测逐档相等` | 报告印的每一档误杀数＝这个模型在这批正样本上真会杀出来的数 |
| `正语料的分数分布不是退化的：压平权重表必须改变它` | 分布指纹改成**与退化模型的对照**：权重表整体压平成「每片都算 1.0」（等价于模型退回只会数命中个数），同一批名单的分布必须对不上 |

台账侧同样改成语义判据（8 条全在 `FilterModelRulingBatchTest`）：台账自洽（裁决词合法 / 编号唯一 /
留与不留都在）、台账判「不留」**逐条**落进教材对应层、台账判「留」不得在负样本层同名同年出现、
随包模型对负样本层有判别力（**方向 + 中位数分离 + 抽掉负证据必须变红**的负向对照）、
出厂阈值下台账一条都不拦停、阈值压到可达时台账全部变红（空转守卫）、
翻案是**逐片段**生效（负证据不许悬空 + 共享片段的仍被连坐）、两栏在分数上不可分。

> 一并记一条**推掉的**判据：曾有一条「凡模型收录了某条负样本的任一片段，该负样本就必须被判离下界」。
> 权重全为正 ⇒ 只要命中任一片段就有 `z>0` ⇒ 分数必然 > 0.5 ⇒ 那条判据**结构上不可能变红**，
> 属于假装有牙的门，2026-10-28 删掉。

### 8.3 变异取证：压平权重表必须变红（本次已重做）

**变异手法**：把随包模型的 1500 行权重全部改成 `1.0`（其余格式一字不动）。
模型 md5 由 `9210264c87e8d7bf17f832d6f6e58cfa` 变成 `cc743d9e3053422c5e11eeed4f56b5a1`。

**跑法**（先删旧结果目录 + `--no-build-cache --rerun-tasks`，避免 FROM-CACHE 假绿）：

```
rm -rf app/build/test-results/testReleaseUnitTest
bash ./gradlew --offline --no-build-cache --rerun-tasks :app:testReleaseUnitTest \
  --tests com.redtv.tv.core.spider.FilterModelShippedTest \
  --tests com.redtv.tv.core.spider.FilterModelRulingBatchTest
```

**变异态结果**：rc=1，`20 tests completed, 3 failed`，`BUILD FAILED in 29s`。
三条红的原文（取自 `mut/TEST-…FilterModelShippedTest.xml`）：

```
正语料的分数分布不是退化的：压平权重表必须改变它
  java.lang.AssertionError: 压平权重表都动不了分布，说明这条判据量的是语料不是模型. Actual: [191, 15, 104, 79]

回测报告的阈值曲线必须与随包模型在教材正样本上的实测逐档相等
  java.lang.AssertionError: 阈值 0.74 这一档：报告写误杀 6 条，模型实测 2 条 expected:<2> but was:<6>

随包模型、教材派生表、回测报告三处互校
  org.junit.ComparisonFailure: 报告 §7 的 md5 与盘上模型算出来的不符（模型被手改或报告过期）
    expected:<[cc743d9e3053422c5e11eeed4f56b5a1]> but was:<[9210264c87e8d7bf17f832d6f6e58cfa]>
```

`FilterModelRulingBatchTest` 的 8 条**全绿**——变异只碰模型权重、不碰台账语义，
这一侧本来就不该红，红了才说明台账侧的判据在量模型。

**还原态**：模型 md5 回到 `9210264c87e8d7bf17f832d6f6e58cfa`，同一条命令 ⇒ rc=0，
`20 tests / 0 failures / 0 errors`，`BUILD SUCCESSFUL in 27s`。

证据目录（不进 git）：`C:/tmp/mod1evid/` — `mut/`（变异态 2 个 XML + `mut-run.log`）、
`gate/`（还原态 2 个 XML + `gate-run.log`）、`full-app/`（96 个 XML）、
`full-trainer/`（26 个 XML）。全量 XML 是**先快照**再做的变异，避免变异跑动冲掉上一批读数。

### 8.4 全量单测读数（同批快照）

| 套件 | XML 份数 | 用例 | failure | error | XML mtime |
|---|---|---|---|---|---|
| trainer（`:tools:trainer:test`） | 26 | 285 | 0 | 0 | 2026-10-28 09:28:55 |
| app（`:app:testReleaseUnitTest`） | 96 | 863 | 0 | 0 | 2026-10-28 09:29:40 |

两批 XML 的 mtime **distinct = 1**（各自同一批），不是跨批混读。
§7.2 记的「本轮裁决把 app 全量单测打成红（4 条失败，其中 2 条在门禁视野外）」至此**清零**：
连坐基线随裁决更新后全量跑绿。

### 8.5 门禁视野本身的盲区仍在（登记为常驻行 `REVLOOP-GAP-GATEFILTER`）（2026-10-29 已改，见节末）

门禁命令（`Retrain.kt:46-49`）本轮**未改**，仍是 `--tests` 两个类的类级过滤 ⇒ 只跑 20 条，
全量 1148 条里的其余 1128 条不在门禁视野内。§8.3 的变异取证是在**门禁视野内**做的，
所以只能证明「门禁视野内的那 20 条仍有牙」，不能证明「全量对模型变化敏感」。
这与 §7.2-B 是同一件事的两面，如实登记，不在本轮修。

> **后续（2026-10-29）**：门禁命令已改为完整 `:app:testReleaseUnitTest`（`REVLOOP-GAP-GATEFILTER` 结案），「门禁绿＝app 单测全量绿」从此成立；trainer 单测仍不在 `GATE_TASKS` 里，按另行实跑计。

## 9. #600 XSS 修法与浏览器 A/B（2026-10-28 当场读数）

### 9.1 缺陷与修法

**缺陷（Critical）**：`ReviewServer.renderSearch` 把命中键 `h.key` **未转义**拼进 inline handler
的 JS 字面量。键 = `normTitle(题名) + "|" + 年份`，而 `VideoNormalizer.normTitle` 只去空白与成对括号，
**不滤 `"` `<` `>` `=`**：源站题名 `x"onmouseover="alert(1)` 归一后原样保留双引号。
键一旦闭合属性就能塞进事件属性；页面 CSP 是 `script-src 'unsafe-inline'`（放行），
于是爬来的题名能在有同源写权限的裁决窗口里执行脚本（改台账 / 清退片库 / 触发重训）。

**修法**：键**不再进 JS 源码**，只以 HTML 转义后的 `data-key` 属性传，JS 侧从属性取回
（`tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewPage.kt:85-90`）：

```kotlin
"<td><a href=\"#\" data-key=\"${esc(h.key)}\" " +
    "onclick=\"pull(this.getAttribute('data-key'))\">拉回重裁</a></td></tr>"
```

### 9.2 浏览器 A/B（Chromium，现场读数）

底座：一份 node 内联服务器同时供两份渲染页（`C:/tmp/mod1ui/page-good-marker.txt` = 修后，
`page-bad-marker.txt` = 修前），POST `/pull` 原样回显 body；命中键取
`x"onmouseover="window.__pwned=1//|2026`。

**修前（bad）**：浏览器把锚点解析成**两个**属性——

```
onclick=pull('x
onmouseover=window.__pwned=1//|2026')
```

| 读数 | 结果 |
|---|---|
| 悬停前 `window.__pwned` | `undefined` |
| 悬停后 `window.__pwned` | **`1`**（`//` 把尾巴注释掉，脚本执行成功） |
| 点击 | **没有任何 POST 发出**（body 原样不变，服务器零回显） |
| 点击时的错误 | `Uncaught SyntaxError: Failed to execute 'click' on 'HTMLElement': Invalid or unexpected token @http://127.0.0.1:8800/bad:24:164` |

即：**悬停即执行任意脚本**，而「拉回重裁」这条正常功能**同时被打断**（onclick 成了半截 JS）。

**修后（good）**：

| 读数 | 结果 |
|---|---|
| 锚点属性 | `href` / `data-key` / `onclick` 三个，**没有 `onmouseover`** |
| `data-key` 解码后 | `x"onmouseover="window.__pwned=1//|2026`（与原键**逐字相同**） |
| 悬停前 / 悬停后 `window.__pwned` | `undefined` / **`undefined`**（未执行） |
| 点击 | **POST `/pull` 正常发出**，body 原样往返：`key=x%22onmouseover%3D%22window.__pwned%3D1%2F%2F%7C2026` |

⇒ 修法同时做到两件事：**恶意键不再是代码**（只当属性值），**功能不回归**（键原样到达服务端）。

### 9.3 回归护栏

`tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewSearchRenderTest.kt`（5 条）：

- 键不许拼进 JS 字面量（`pull('` 不许出现在产物里）；
- `data-key` 经一次浏览器属性往返必须**逐字**回到原键（否则拉回重裁查无此键）；
- `onclick` 必须从 `data-key` 取键、不得出现字面量键；
- 题名里的标签必须转义（不许出现 `<script>`）；
- **源码形状守卫**：渲染路径的 `.kt` 源码里不许再出现 `pull('${` 这一形状
  （盯的是接线，单元测试盯的是产物，两者分工不同，缺一不可）。

## 10. 40 条负样本学不动：1500 名截断是「零误杀」的必要代价（2026-10-28 当场测量）

### 10.1 口径

用 jshell 现场复刻 `Learner.grow` 的语义（α=0.5 拉普拉斯平滑、只收 `weight > 0.0`、
排序＝量化到 4 位小数 → 负命中降序 → 片段字典序、最后 `take(max_features=1500)`），
教材取主树 `mod1_corpus.tsv`（训练用第 3 列 title），模型取随包 `filter_model.txt`。
classpath 与训练侧同一把尺（app release 类 + trainer 类 + opencc4j/heaven/nlp-common，
因为 `normTitle` 要调 `ZhConverterUtil.toSimple`）。

### 10.2 读数

| 量 | 读数 |
|---|---|
| 教材 | 正 864 / 负 241（层① 194 + 层② 47） |
| 教材里出现过的**全部**不同片段 | 6397 |
| `weight > 0` 的片段 | 5961 |
| 进模型的（1500 名截断后） | 1500 |
| **被 `max_features` 截断掉** | **4461** |
| 截断线（第 1500 名的权重） | `2.3724040694433026` |
| 随包模型下**负样本分数恰为下界 0.5**（= 模型没见过它） | **40** 条（层① 37 / 层② 3） |
| 这 40 条里，放开截断后**仍**无正权重片段 | 2 条（《英雄》《黎明》，纯被正样本压过） |
| 这 40 条里，放开截断后**能被救回**的 | 38 条 |
| 放开截断（5961 全进）后 0.51 档 | **误杀正样本 808/864**、拦下负样本 239/241 |
| 放开截断后的模型体积（与 `TrainMain` 同款 15 键 meta 重渲） | **181,967 B > 131,072 B 预算** |

交叉自洽：backtest §2 里 241−201 = **40**，与「随包模型下 40 条负样本恰为下界」完全一致。

### 10.3 结论（两条都否）

- **放开截断在「误杀」这条上不成立**：0.51 档误杀正样本从 6 条涨到 808/864，「零误杀」当场破。
- **放开截断在「体积」这条上也不成立**：5961 行权重渲出来 181,967 B，超预算 50,895 B。

⇒ **1500 名截断是当前架构下「零误杀」的必要代价**，不是偷工减料。
真正要解决的是「负样本学不动」这件事本身（教材从 210 条负样本长到 241 条后，
`neg=1/pos=1` 那一档权重由 1.4189 降到 ≈1.2737，1500 名的线切进这一档），
属**另立任务**，本轮不动。

## 11. `retrain_history.tsv` 不存在 ⇒ 卫生互校的「历史表」那一路空跑（2026-10-28 当场核对）

`Retrain.PATH_HISTORY = "docs/superpowers/specs/evidence/2026-10-26-review-loop/retrain_history.tsv"`
（`Retrain.kt:26`）。**全仓 `find` 找不到任何 `retrain_history*` 文件**。

于是 `GeneratedHygiene.kt:222` 这一行：

```kotlin
history = if (exists(Retrain.PATH_HISTORY)) read(Retrain.PATH_HISTORY) else null
```

传进去的是 `null`，而历史表那一侧的检查（`GeneratedHygiene.kt:140-156`：表头列数、逐行列数、
末行 md5 与盘上模型是否相符、第 9 格「未吸收」是否非 0）整段被 `if (i.history != null)` 跳过。

**成因**：本轮重训走的是 `:tools:trainer:train`（一次性训练），**不是** `review` 窗口里的
「重训 + 回测」按钮——只有后者会写历史行（`Retrain.kt:496` 附近）。所以这不是坏了，
是「这一路今天没被走到」。如实登记：**卫生互校今天只覆盖了模型 / 派生表 / 报告 / 台账 / 墓碑表五件，
历史表那一腿是空跑**。

## 12. 双轴审查员遗留（如实登记，不在本轮修）

两份审查报告原件在 `C:/tmp/review-loop/`（`spec-axis.md` / `standards-axis.md`，**不进 git**）。

**标准轴**（结论：不建议直接合并；Critical 1 / Major 7 / Minor 12 / Info 8）：

| 编号 | 级别 | 内容 | 状态 |
|---|---|---|---|
| C1 | Critical | `renderSearch` 把 `h.key` 未转义拼进 `onclick` ⇒ 本机窗口内可执行任意 JS | **已由 #600 修掉**（§9） |
| M1 | Major | 重训收口阶段 `holdoutRows`/`killAt` 没包 try/catch：异常逃出去时磁盘已是「新工件 + 没有历史行」 | 开放 |
| M2 | Major | 回退用非原子的 `copyTo`，且回退结果从不校验 | 开放 |
| M3 | Major | 台账解析失败被静默吞成「没有裁决」⇒ 面板会把「清退欠账」报成 0 | 开放 |
| M4 | Major | 工具写的第六个文件 `app/src/main/assets/redtv.db` 既不在生成件白名单里，也不在卫生互校覆盖面内 | 开放 |
| M5 | Major | 打开随包资产库用「就地开」，与另一处「先拷副本再开」口径相反 | 开放 |
| M6 | Major | `ReviewServer` 与 `ReviewMain` 零测试覆盖 | 开放（§9 只补了 `ReviewPage.searchHits` 的渲染侧） |
| M7 | Major | `LibrarySource.exec` 先读 stdout 再读 stderr 且无超时 | 开放 |

**规格轴**（结论：主干忠实、边缘有系统性缺口；Critical 0 / Major 5 / Minor 11 / Info 6；
**D1–D15 = 15/15 全部实现，无改判**）——缺口集中在三处：

1. **合并层把墓碑行全丢了**（§11.5 / §11.6 的墓碑反向对照命中率在生产路径恒 0；
   §8.2 活/墓碑列表永远没有墓碑；§6.4「任一侧墓碑的键不进队列」被违反）。
   ⚠️ **这与 §11 的空跑同源**：合并层丢的是墓碑行，而墓碑正是「清退」那一侧的证据。
2. **spec 明文要求的三个出口没做**：§9.4「补齐欠账」按钮、§10.5 回采防线点名报告、
   §11.6 队列命中率 / 吸收率两个读数。
3. **§11.5「窗口展示四块」只落一半**：教材前后对比、留出集表原样摘录、§7 片段摘要、
   0.90 线上的存疑变化这四项没进报告。

另记一处**测试侧「文档里有、代码里漏了」**：`ReviewSessionTest.kt:366` 与 `LibrarySourceTest.kt:118`
用**手工构造的墓碑行**做夹具，把上面第 1 条的丢失盖住了。

## 13. 交付态与最终门禁读数（2026-10-28 当场核对）

### 13.1 交付面

| 项 | 读数 |
|---|---|
| `git status --porcelain -- app/build.gradle.kts RELEASES.md release/` | **空**（零改动） |
| 仓库当前版本号 | `versionCode = 80` / `versionName = "0.4.76-offline"`（`app/build.gradle.kts:57-58`） |
| 最新交付 tag | `v0.4.76-offline` → `8d1f7e5`（上一版 `v0.4.75-offline` → `2eab3e7`） |
| 本分支 | `master`，HEAD `1e55e0466f0cbb9453b67fd4ee6ebf33146fdf29` |
| 远端 | `origin/master` = `18b1410`（与本地已分叉，按既有裁定**不覆盖不合并**） |
| 本轮是否 bump 版本 / 打 tag / push / 装机 | **否 / 否 / 否 / 否** |

### 13.2 交付口径

本轮**不打交付包**：用户裁定的闭环顺序是「并回三件 → 修门禁 → 重训 → 更新连坐基线 → 全量绿 → **再议打版**」，
「再议打版」这一步尚未发生；且本轮含内容改动（台账 / 派生表 / 片库 / 模型四件都是内容件），
按 AGENTS.md「含内容改动的正式交付包必须在清零后打」——清零已达成（§8.4），
但**打版与否是用户裁定的下一步**，不由本轮代劳。交付包仍停在 `v0.4.76-offline`。

### 13.3 本轮四道门

| 门 | 读数 | 判定 |
|---|---|---|
| ① 出包门（模型三件：出厂阈值 / 特征表 / 体积） | 阈值 `1.01` 不可达、1500 片、46,099 B ≤ 131,072 B | 绿 |
| ② 跨件互校（§8.2 六条） | 还原态 20 tests / 0 failures | 绿 |
| ③ 变异对照（§8.3） | 压平 ⇒ rc=1、3 条红；还原 ⇒ rc=0 | 有牙 |
| ④ 全量单测（§8.4） | trainer 285 + app 863 = 1148 条，0 failure 0 error | 绿 |

外加 `lintRelease`：rc=0、**0 errors**、14 warnings（报告 mtime 2026-10-28 09:26:05）。
按 AGENTS.md，warning 数以每次实跑报告为准、不做基线、不为清零去动。

