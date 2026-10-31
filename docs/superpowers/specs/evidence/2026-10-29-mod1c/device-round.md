# MOD-1C 设备轮报告（雷电 r-B13b-ld-1）

- 轮次：**r-B13b-ld-1**，2026-10-31 08:43–09:16（+0800）
- 设备：雷电 `25060RK16C` / Android 9 / serial `emulator-5554` / `ro.serialno=00efe0af` / `boot_id=b5ea83e5-64e8-40e0-93df-5547ea1581e4`（09:19 复认未变）
- 被测包：`0.4.78-offline`（versionCode 82），覆盖安装于原 `0.4.77-offline`（81），`lastUpdateTime=2026-10-31 08:46:58`，`firstInstallTime=2026-10-10 18:31:44`（数据保留，未 `pm clear` / 未 `uninstall`）
- 证据根目录：`/c/tmp/mod1c/q6/`（取证件不入库）

## 1. 版本 × 机型 × 轮次 × 落地数

| # | 判据 | 落地 | 读数 |
|---|---|---|---|
| 1 | 补判完成数 | **落地** | 日志 1 条：`筛查完成 1255/1255（符合 1228 · 待确认 3 · 不符合 24）`；库内分布同值（见 §5） |
| 2 | 补判前后可见数 | **落地** | 前 1255 → 后 1231（−24，正是被判不符合的 24 条）；`mod1_state=1` 1228；首页 1226 |
| 3 | 复查页两族计数 | **落地** | 设置页「待查 364 部」；复查页拦截分区「共 24 条，这里显示 24 条。」 |
| 4 | 实采一条非红 → 被拦 | **未覆盖** | 本轮采集 A 族（`拦停待审`）0 行、B 族（`拦停配额已用满`）0 行；本轮没有新采到会被模型判不符合的条目 |
| 5 | 实采一条抗战剧 → 正常入库 | **部分落地** | 本轮新增 1 部《真探·一九四九》（id 1779，百度资源），但库内 `category=谍战`（`type_name=大陆剧`、`red_theme=1`），**不是抗战剧**，该形态本轮未覆盖；它 `status=1 AND deleted=0 AND mod1_state=1`、不在 A/B 两族，首页轮播与目录可见（1227 部）；「首页搜得到」半项同 §5.4 未覆盖（App 无搜索 UI） |
| 6 | 待确认不出现在首页与搜索结果 | **部分落地** | 角标、库内状态、读路径谓词三项落地；「首页搜索」半项**未覆盖**（App 无用户可见搜索入口，见 §5.4） |
| 7 | FATAL 0 | **落地** | 3,227 行全量 logcat：`FATAL EXCEPTION` 0、`E AndroidRuntime` 0 |
| 8 | 迁移判据 | **落地** | `user_version=3`、`integrity_check=ok`、`mod1_state` 存在且默认 1、identity_hash 由 `7fe84cbb…` 变为 `4caf5941…`；**本次只执行 V2→V3 一跳** |

旁证（第 9 项）：`FilterModelSource` 两个进程各一条「过滤模型就位」（四份抓取各见 1 次）、零「MOD-1C 资产缺失或读坏」（见 §4.3）。

## 2. 交付件与雷电包（分两行）

| 用途 | 路径 | 字节 | md5 |
|---|---|---|---|
| **交付件**（仅 arm64-v8a + armeabi-v7a） | `/c/tmp/mod1c/dist/redtv-0.4.78-offline-arm64.apk` | **31,463,748** | **`f5a1ded3a4595eb2a1243ab7ebccc0b2`** |
| **雷电验证包**（含 x86_64，**永不进交付/归档**） | `/c/tmp/mod1c/dist/redtv-0.4.78-offline-emu.apk` | **38,924,794** | **`9370edd84a45ae4e5dc4aa5a0811ccc6`** |

- 交付件 31,463,748 B ≤ 36,700,160 B（35 MiB 线），余量 5,236,412 B。
- 设备 `pm path com.redtv.tv` → `adb pull` 得到的 `installed-v0.4.78-base.apk` = 38,924,794 B / md5 `9370edd84a45ae4e5dc4aa5a0811ccc6`，**与 emu 包逐字节相同**。
- 回退用旧包 `old-v0.4.77-base.apk` = 8,200,351 B / md5 `64daece44deb61c08b625bf972d06626`（从设备 `base.apk` 拉回）。
- **md5 与 B13a 台账不同，是重建所致（如实披露）**：B13a 记录的是 31,463,732 B / `20ae5202…`（emu 38,924,769 B / `6a91566d…`）；用户批准把复查页页头改成「简介为主」后（`ReviewScreen.kt:75`，08:41），重跑了门禁并重建两包：app 109 套件 / 965 tests / 0 failures / 0 errors、trainer 27 套件 / 349 tests / 0/0、`lintRelease` 0 errors / 16 warnings（08:44），重建后的字节/md5 即上表。
- 回退开关包 `scratch/redtv-0.4.78-offline-nomod1-emu.apk` = 38,918,273 B / md5 `f7e4587e6480c82907c6bd1b3207d292`，**不在 `dist/`**；B13a 记录的是 38,918,250 B / `ae587895…`，同样因这次页头文案重建而变化（差 23 B）。
- **提交面披露（与简报 §4.2 的偏离）**：提交 `5c96eaf` 实际含 **3 个文件**。除简报所列 `app/build.gradle.kts` 与本报告外，还含 `app/src/main/java/com/redtv/tv/feature/settings/ReviewScreen.kt` 的页头文案一行（`题名像非红` → `简介像非红（简介不足时看题名）`）。该改动是用户在本任务前置四件中放行的第 4 件，非本轮擅改；但它必须与重建后的包同批入库，故提交面比简报的「两件」多一件。
- 披露：`-Pmod1.onnx=false` 只把 `BuildConfig.MOD1_ENABLED` 置 false（`FilterModelSource.mod1()` 直接返回 null），**不会剥离** `assets/mod1/*` 与 `libonnxruntime*.so`；两包体积只差 6,521 B 即是旁证。

## 3. 包内 `lib/` 与模型资产清单

`unzip -l <apk> | grep -E "lib/|assets/mod1"` 现盘实测（未压缩字节）：

| 条目 | 交付件 | 雷电包 |
|---|---:|---:|
| `lib/arm64-v8a/libonnxruntime.so` | 17,571,160 | 17,571,160 |
| `lib/arm64-v8a/libonnxruntime4j_jni.so` | 915,968 | 915,968 |
| `lib/armeabi-v7a/libonnxruntime.so` | 12,294,888 | 12,294,888 |
| `lib/armeabi-v7a/libonnxruntime4j_jni.so` | 778,216 | 778,216 |
| `lib/x86_64/libonnxruntime.so` | — | 20,290,904 |
| `lib/x86_64/libonnxruntime4j_jni.so` | — | 893,360 |
| `assets/mod1/model_int8.onnx` | 13,165,692 | 13,165,692 |
| `assets/mod1/vocab.txt` | 109,540 | 109,540 |

交付件里 **没有 x86_64 目录**；x86_64 只存在于雷电包。压缩后体积分解与 B13a 台账同源（B13a 用 `unzip -v` 实测），本表是交付前对副本的独立复核。

## 4. 日志原文摘录

### 4.1 补判完成（唯一一条；两份重叠抓取的 logcat 各收一次，内容逐字相同）

```
10-31 08:48:21.210  2969  2994 I Mod1Backfill: 筛查完成 1255/1255（符合 1228 · 待确认 3 · 不符合 24）
```

**口径**：分子 `1255/1255` 与三态是**本 run 进程内计数**；整轮分布以 §5 的导出库 SQL 为准，两者本轮恰好一致。

### 4.2 采集判定（A/B 族均 0 行，无原文可摘）

本轮四份 logcat（`logcat-after-install.txt` 68,880 B、`logcat-poll1.txt` 70,801 B、`logcat-collect1.txt` 395,683 B、`logcat-final-20261031-0912.txt` 427,364 B）逐行统计：

```
grep -h "判不符合"        *.txt | wc -l   → 0
grep -h "拦停待审"        *.txt | wc -l   → 0   # A 族 CollectorService.kt:478
grep -h "拦停配额已用满"  *.txt | wc -l   → 0   # B 族 CollectorService.kt:230
```

本轮采集汇总行：

```
10-31 09:00:49.527  2969  2989 I CollectorService: 全量采集完成[ALL_OK]: 总计扫描1533, 新增1, 重复81, 线路694, 拒绝1451
```

⇒ 第 4 项评为**未覆盖**：本轮唯一新增条目是谍战剧《真探·一九四九》（第 5 项），没有新采到被模型判不符合的条目；A/B 两族都不是「闸门失效」，而是本轮样本里没有这一族。**没有用存量 24 条拦停冒充实采。** 简报 §4.1 第 4 件要求的 A 族原文在本轮是空集，故无原文可摘（不是漏贴）。

### 4.3 模型就位

```
10-31 08:47:26.758  2969  2994 I FilterModelSource: 过滤模型就位：特征 3476 条（t:1476 / d:2000），简介通道 开，阈值 1.01
10-31 09:10:01.527  6564  6611 I FilterModelSource: 过滤模型就位：特征 3476 条（t:1476 / d:2000），简介通道 开，阈值 1.01
```

`资产缺失` / `MOD-1C 资产缺失或读坏` 命中 0。**注意**：这里的 `阈值 1.01` 是旧 n-gram 通道的 `FilterModel.blockThreshold`（恒不拦），不是 MOD-1C 的 0.85/0.25 两条档线。

### 4.4 FATAL

```
logcat-final-20261031-0912.txt（3,227 行）
grep -c "FATAL EXCEPTION"   → 0
grep -c "E AndroidRuntime"  → 0
```

## 5. 补判前后计数与三态分布

### 5.1 SQL 原句与读数

```bash
SQLITE=/c/Users/Administrator/AppData/Local/Android/Sdk/platform-tools/sqlite3.exe
"$SQLITE" <db> "PRAGMA user_version; PRAGMA integrity_check; SELECT identity_hash FROM room_master_table;"
"$SQLITE" <db> "SELECT COUNT(*) FROM tb_video WHERE status=1 AND deleted=0;"
"$SQLITE" <db> "SELECT COUNT(*) FROM tb_video WHERE status=1 AND deleted=0 AND mod1_state=1;"
"$SQLITE" <db> "SELECT mod1_state, status, COUNT(*) FROM tb_video WHERE deleted=0 GROUP BY mod1_state, status;"
```

| 库 | user_version | integrity | identity_hash | 活条（status=1,deleted=0） | mod1_state=1 | 进度行 |
|---|---:|---|---|---:|---:|---:|
| `pre/pre-upgrade-20261031-0845.db`（升级前导出，v2） | 2 | ok | `7fe84cbbd3f6579c068e17ffbd56e4c2` | 1255 | 列不存在 | 16 |
| `post-upgrade-20261031-0849.db`（迁移+补判后导出，v3） | 3 | ok | `4caf5941ccb79f4107befcaca44030a3` | 1231 | 1228 | 16 |
| `post-collect-20261031-0907.db`（采集后导出，v3） | 3 | ok | `4caf5941ccb79f4107befcaca44030a3` | 1232 | 1229 | 16 |

三态分布（`deleted=0`）：

| mod1_state | status | 迁移+补判后（08:49） | 采集后（09:07） |
|---:|---:|---:|---:|
| 0 | 0 | 24 | 24 |
| 1 | 1 | 1228 | 1229 |
| 2 | 1 | 3 | 3 |
| 合计 | — | 1255 | 1256 |

- 升级前活条 **1255** 而非简报示例的「872 附近」：872 是随包预置库的活条数（`asset-probe.db`：`user_version=1`、hash `e148e706…`、活条 872），设备上另有自采条目。设备库升级前 `user_version=2`、活条 1255，**符合「设备只走 2→3」的前提**。
- 补判前后差 **24**，正是被判 `mod1_state=0 / status=0` 的拦截分区条目（§1 第 2 项）。

### 5.2 首页可见数算术

- `getCatalogKeys()` = `status=1 AND deleted=0 AND mod1_state=1`（`Daos.kt:209-213`）。
- 采集后 1229 条符合目录谓词；再按 `WatchProgressRules.isFinished`（末集 + ≥85% 时长）剔掉 2 部已看完：`女子军魂`（32/32 集，2719/2719 秒）、`赤途医心`（15/15 集，584/584 秒）。
- 1229 − 2 = **1227**，与首页「全部影视 (1227部)」一致（`ui-w1.xml` 09:04、`ui-w2.xml` 09:04）。采集前为 1228 − 2 = **1226**（`u-home-catalog4.xml` 08:54、`ui-cur.xml` 08:56）。

### 5.3 复查页两族

- 设置页：`待查 364 部`（`ui-s48.xml`，09:16；恢复临时改动后的读数）。
  - 该数是 `countReviewPending()` 的复查候选（`doubtful`：`mod1_state=2` 或「长标题/豆瓣无证据」），不是三态里的 3 条 DOUBT。
- 复查页拦截分区：`共 24 条，这里显示 24 条。`（`ui-sg1.xml`，09:11；`shot-review-blocked24.png` md5 `a8af9cf02fe551397449eeb040ec90d9`）。
- 页头原文（用户批准的「简介为主」版）：`只列模型拿不准的新采条目：简介像非红（简介不足时看题名），或者豆瓣证据有缺口。…`（`ui-s44.xml` 等 4 份 dump）。

### 5.4 待确认（第 6 项）

- 样本：`义海`（id 1641，2017，`status=1 / deleted=0 / mod1_state=2`，`create_time=1792460142649`）。
- 角标原文：`模型判待确认 · 符合度 36%`（`ui-s44.xml`；`shot-review-doubt-yihai.png` md5 `fff7a6394de80c97d04399bfcda08a91`）。
- 读路径：目录/详情/首页数据源谓词均为 `status = 1 AND deleted = 0 AND mod1_state = 1`（`Daos.kt:195/211/218`），`mod1_state=2` 被排除；目录键 1229 = 活条 1232 − 3 条 DOUBT（935 心如铁 / 1630 血色沉香 / 1641 义海）。
- 首页 dump 普查：`义海` 只出现在复查页 dump（`ui-s44.xml`），8 份首页/目录 dump 全为 0 命中（视口证据，仅作旁证；主证据是谓词与计数差）。
- **搜索半项未覆盖**：仓库内无用户可见的搜索 UI（`grep "搜索" app/src/main` 命中均为采集侧注释与焦点几何注释），无法执行「首页搜索该题名 → 0 条」。
- **可逆 prefs 操纵（必须披露）**：复查窗口起点默认取 `firstInstallTime=1791628304000`，窗口 380 行；义海在升序第 267 位、两页之内看不到。为取证，临时把 `review_mark` 设为 `1792460092094`（即 1630 血色沉香创建时间 −1 ms），使 1630/1641 两条 DOUBT 进入首屏。取证后 `force-stop` + 还原：
  - 还原前 `pre/redtv-prefs-before.xml` 1,165 B / md5 `c2d22f94dff79bfb15e712d68dea5d91`（无 `review_mark`）；
  - 临时态 `pre/redtv-prefs-mark.xml` 1,215 B / md5 `9418b45e79a9ccb8da918fd515f3724a`（含 `<long name="review_mark" value="1792460092094" />`）；
  - 还原后设备 `redtv.xml` md5 `c2d22f94dff79bfb15e712d68dea5d91`，`grep -c review_mark` = 0（09:19 复验）；设置页回到「待查 364 部」（`ui-s48.xml`）。

### 5.5 第 5 项样本（真探·一九四九，**谍战**）

```sql
SELECT id,title,year,category,type_name,red_theme,status,deleted,mod1_state,source_site_id,create_time
  FROM tb_video WHERE id=1779;
→ 1779|真探·一九四九|2026|谍战|大陆剧|1|1|0|1|1|1793408233301
```

- **剧种如实**：`category=谍战`、`type_name=大陆剧`；`red_theme=1` 只说明它属红色题材，**不是抗战剧**。简报 §3.5 要求的「实采一条抗战剧」本轮没有样本（升级前库 `MAX(id)=1778`，本轮唯一新增就是 id 1779），故该形态**未覆盖**；本条只能作「同属红线口径的谍战剧正常入库」的正向旁证。
- `source_site_id=1` 与「百度资源 完成: 扫描80, 新增1…」对齐；`create_time` 落在本轮采集窗口内。
- 首页轮播 `ui-r3.xml` 有 `真探·一九四九`，目录计数 1227 已含该条；该条不在 A/B 两族日志中。
- **「首页搜得到」半项未覆盖**：同 §5.4，仓库内无用户可见搜索 UI（`grep "搜索" app/src/main` 无 UI 命中），无法执行搜索验证；以轮播/目录命中 + `mod1_state=1` 作替代旁证。

## 6. 迁移

- 装前：`0.4.77-offline` / 81；导出库 `user_version=2`、`identity_hash=7fe84cbbd3f6579c068e17ffbd56e4c2`、活条 1255、进度 16。
- 装后：`0.4.78-offline` / 82；首启补判日志行出现、导出库 `user_version=3`、`integrity_check=ok`、`identity_hash=4caf5941ccb79f4107befcaca44030a3`。
- 新列：`PRAGMA table_info(tb_video)` → `16|mod1_state|INTEGER|1|1|0`（NOT NULL、默认 **1**）。
- **本次设备实际只执行 V2→V3 一跳**（装前库已是 v2）。V1→V2 那一跳不在本设备轮覆盖范围：它由 `SchemaMigration1To2Test`（instrumented，本项目未跑）与历史装机覆盖；随包 `assets/redtv.db` 仍是 v1，全新安装路径本轮**未验收**。
- **迁移没有完成日志**：`AppMigrations.kt` 内 `Log.` 调用数 = 0（现盘 `grep -c`）。因此「迁移成功」只能由「库能打开 + 库内状态」正面证明，本报告没有编造迁移日志行。
- 日志面唯一相关的行为是补判完成行（§4.1），它是迁移后进程能正常读写新列的间接证据；三态分布（§5.1）直接证明 `mod1_state` 已可读可写。

## 7. 回退路径

- 升级前备份：设备 `/sdcard/redtv/redtv-20261031-0845.db` = 80,556,032 B；拉回本机 `pre/pre-upgrade-20261031-0845.db` = 80,556,032 B / md5 `cbd61dfe21e27ff65ce868038134806f`，`user_version=2`。
- 回退 APK：`old-v0.4.77-base.apk` = 8,200,351 B / md5 `64daece44deb61c08b625bf972d06626`（设备原 `base.apk` 拉回留档）。
- **口径**：这份备份的 `identity_hash` 是 v2 的 `7fe84cbb…`，**不能被新包恢复**（`LibraryBackupGate` 会判 SCHEMA_MISMATCH）；它只能用于「卸载新包 → 装回 `old-v0.4.77-base.apk` → 在设置页恢复」。回退会丢掉升级后新采的条目与补判结果，本轮未执行回退（设备保持 v0.4.78）。
- 升级后导出（旁证）：`/sdcard/redtv/redtv-20261031-0907.db` = 80,764,928 B → 本机 `post-collect-20261031-0907.db` md5 `11f7c058d3734d2d2bf2d228a72e74d7`。

## 8. spec §6.4 收窄说明（按现盘改写，R-B13-1）

`ReviewQueue.LINE`（`ReviewQueue.kt:9`）与 `ScoreLibrary.DEFAULT_THRESHOLD`（`ScoreLibrary.kt:45`）都是 `FilterRouter.REJECT_LINE` 的直接引用，trainer 编译同一份源码，因此「档线两份常量互钉」在编译期即不可能；`Retrain.kt:44-45` 的 `0.90`/`0.75` 是新旧模型 delta 门槛，来源与语义都不同，不参与这个「互钉」问题。

> 括注（按代码实测补正）：`Retrain.kt` 的 `LINE_090`/`LINE_075` 在代码注释里的口径是「**旧 n-gram 通道的非红置信度命中**」（`suspectsAt` 的 `>=` 比较，字面量钉死 `retrain_history.tsv` 的生成口径），不是「新旧模型 delta 门槛」。上句按简报 §4.1 第 8 条逐字保留，此括注仅避免误读。

## 附：本轮未覆盖与已知缺口（照实列出）

1. 第 4 项「实采非红被拦」：本轮 A 族 0 行，未覆盖。
2. 第 5 项「实采一条抗战剧」形态：本轮唯一新增是谍战剧《真探·一九四九》（`category=谍战`），抗战剧形态未覆盖；该条本身入库正常，只能作谍战口径的正向旁证。
3. 第 5 项「首页搜得到」半项与第 6 项「首页搜索」半项：App 无用户可见搜索入口，均未覆盖。
4. V1→V2 迁移与「随包 v1 库全新安装」路径：本设备轮未覆盖（设备只走 V2→V3）。
5. 迁移完成日志：代码内本就没有，只能靠库状态证明。
6. 补判日志分子是 run 本地计数，整轮分布以 §5 SQL 为准。
7. 交付件 `f5a1ded3…`、emu 包 `9370edd8…`、scratch 降级包 `f7e4587e…` 都是页头文案改动后的重建值，与 B13a 台账的 `20ae5202…` / `6a91566d…` / `ae587895…` 不同（原因见 §2）。
8. 提交 `5c96eaf` 为 3 文件（含用户放行的 `ReviewScreen.kt` 页头文案一行），与简报 §4.2 的「两件」不符，已在 §2 披露。
