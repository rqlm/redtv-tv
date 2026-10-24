# FULLQA-R 采后复查页 — 取证报告（附：首页搜索/筛选有无核查）

- **版本**：v0.4.74-offline（versionCode 78，base.apk md5 `a8ddc836e28d1e0493c3145c61682fa8`，8,185,266 B；起手 `adb pull` 复认，本包 `firstInstallTime=2026-10-10 18:31:44` 未变、`lastUpdateTime=2026-10-24 20:44:21`）
- **机型**：雷电 `emulator-5554`，serial `00efe0af`，Android 9（sdk 28），1920×1080，系统时间 CST
- **轮次**：`r1-ld`（FULLQA-R，单独 `logcat -c` 起手，全程遥控器按键）
- **页面数据**：设置页「采集复查」= 待查 **418 部**；复查页最多列 **100 部**；拦停分区 **0 条**
- **落地数**：**6/7 PASS**，另 1 项缺陷（DEF-R-A，见 §三）、1 项无验收对象（§四）

## 一、逐项结论

| # | 判据 | 结果 | 证据 |
|---|---|---|---|
| ① | 设置页进入「采后复查」可打开、有加载态、加载完成 | **PASS** | `r_review_enter.png`（仍在设置）→ `r_review_page.png`（转圈）→ 2s 后列表 |
| ② | 列表首屏内容与库一致（片名/年份/集数/线路/来源/入库时间） | **PASS** | `r_review_page.xml` vs DB（红相册 1733：2024·20 集·40 线·茅台资源；民国秘档 1730：2022·3 集·6 线·茅台资源） |
| ③ | 模型角标 + 豆瓣证据 + 长标题标红按口径出现 | **PASS** | `r_review_page.xml`：两条均「疑似非红 100%」，民国秘档带「题名超过 12 字」且证据行标红 |
| ④ | 长列表遥控器可下到底（100 张卡 = 100 个可聚焦行 + 页脚） | **PASS** | 连按 **110 次【下】** 后 `r_bottom.xml` 落到页脚，无崩溃日志 |
| ⑤ | 截断提示出现且文案与页面上限一致 | **PASS（UI）** | `r_bottom.xml`：「新增超过 100 部，这里只显示最近这些；先把该退的退完，点「本次复查已完成」后再进来接着看剩下的。」 |
| ⑥ | 拦停分区（MOD-1 出厂恒关闭）不出现 | **PASS** | DB `status=0 AND deleted=0` = **0**；页脚无「下面这些是本地模型判成…」段 |
| ⑦ | BACK 从复查页回到设置，待查计数不变 | **PASS** | `r_back.xml`：设置页，rail 仍「采集复查 待查 418 部」 |

### ⑥ 的口径说明

「不出现」由 `state.blockedTotal > 0` 才渲染该段决定（[ReviewScreen.kt:100-110](file:///C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/java/com/redtv/tv/feature/settings/ReviewScreen.kt#L100)），本机 `blockedTotal=0` 与 DB 同口径。**拦停卡的渲染本身未验**（没有拦停数据可验），见 §五。

### 数据口径

- 待查 418 = `SELECT COUNT(*) FROM tb_video WHERE deleted=0 AND status=1 AND create_time > <首次安装时刻>`（`REVIEW_PAGE_LIMIT=100`，[LocalRepository.kt:40](file:///C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/java/com/redtv/tv/core/data/LocalRepository.kt#L40)）。
- 复查页取「最新 101 行、只显示 100 行」，再按 `notRedScore DESC`、`needsAttention DESC` 稳定排序（[ReviewViewModel.kt:53-57](file:///C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/java/com/redtv/tv/feature/settings/ReviewViewModel.kt#L53)）——所以首屏第一条是「最新 100 行里分数最高的那条」，不是全库最新。
- 首屏红相册（10-20 10:32）之所以置顶：它虽不是最新（有 36 行比它新），但落在最新 100 行内且得分 100%。
- 最新 100 行的旧边界 = `create_time=1792460810288`（10-20 09:46:50）；**比它更早的 318 条不在本页**。

## 二、操作披露（避免误读）

1. 本轮**没有按任何**「清退这一部」「放行这一部」「本次复查已完成」。按键集合只有：LEFT/DOWN×N/RIGHT/CENTER（仅用于从设置页打开复查页）、BACK。
2. `CENTER` 只在设置页 rail「采集复查」上按了一次（进入复查页）。复查页内一次 CENTER 都没按。
3. 截图只落 `C:/tmp/fullqa2/`，不进 git；入库的是 XML 结构件：`r_review_page.xml`（首屏）、`r_bottom.xml`（页脚）、`r_back.xml`（返回后设置页）。
4. 库读数来自当天 20:50 的导出件 `C:/tmp/fullqa2/exp20261024.db`（80,154,624 B），与设备 `redtv.db` 同尺寸；本轮只读界面，不改库。

## 三、缺陷 DEF-R-A（已取证，未修，待放行）

**「本次复查已完成」会把未显示的更早待查条目永久跳过，与页脚提示「再进来接着看剩下的」相反。**

- 页脚原话（设备实测，`r_bottom.xml`）：「新增超过 100 部，这里只显示最近这些；先把该退的退完，点「本次复查已完成」后再进来接着看剩下的。」
- 实际行为：`markReviewDone()` 把游标推到 `MAX(create_time)`（[LocalRepository.kt:296-302](file:///C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/java/com/redtv/tv/core/data/LocalRepository.kt#L296) + [Daos.kt:291-292](file:///C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/java/com/redtv/tv/core/data/local/Daos.kt#L291)）；下次队列条件是 `create_time > 游标`。
- 本机实算：游标目标 = `1792731039777`（赤途医心，10-22 最新）；`create_time > 1792731039777` 的活条目 = **0**。也就是说按一次（确认后）之后，**本页没显示的 318 条再也不会出现在复查队列里**。
- 同一文件的注释也写的是「下次进来看的都是这一轮之后再长出来的」（[ReviewViewModel.kt:296-302](file:///C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/java/com/redtv/tv/feature/settings/ReviewViewModel.kt#L296)）——**注释与行为一致，页脚文案与两者矛盾**。
- 影响：红线复查是发到老人家前的人工闸门；当前待查 418、页只列 100，一次「复查已完成」会让 318 条未经查看就退出复查口径（仍在片库、仍上首页）。
- **取证边界**：为避免改动用户复查游标，本轮**没有真的按第二下**。结论来自源码 + 导出库 SQL 复算，属代码级取证；设备级复现需用户放行后单独一轮（按第二下前先备份 `review_mark`）。

### 修复方向（需用户裁定，未实施）

- **A（推荐，行为修）**：`markReviewDone()` 在 `truncated=true` 时把游标推到**本页最旧一条的 `create_time`**（用 `>` 判据时减 1），使下次进来接着显示更早的那批；直到不再 truncated 才推到最新。这样页脚文案成立，418 条都能过目。
- **B（文案修）**：保留「完成后只看新一轮」，把页脚改成「按下后这一批不再列出；接口之后新采的会再进来」，并明说未显示的 318 条会被跳过。
- **C（A+B）**：行为修 + 在页脚显示「本页 100 / 待查 418」。

## 四、首页搜索/筛选：当前版本无此功能（无验收对象）

- `feature/` 下无任何 Search 源文件；全仓 `搜索|筛选|Search|Filter` 命中均为注释（焦点几何搜索）、采集端按片名搜索（`CmsFetcher`/`TargetBackfillService`）或 MOD-1 的 `FilterModel`，没有一处是首页 UI 入口。
- `HomeScreen.kt` 的全部用户可见文案只有：初始化片库、断网横幅、`全部影视 (N部)`、`设置`、`回到顶部`、`继续观看`（[HomeScreen.kt:528-999](file:///C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt#L528)）。
- 结论：#497 标题里的「首页搜索/筛选」在 HEAD 上**不存在**，不是坏了，也没有可测入口；如需该功能属于新需求，按项目约束须先记录、再裁定。

## 五、未覆盖（明确缺口）

1. **清退/放行实际落库**：本轮按红线约束一个都没点；该路径由 `ReviewViewModelTest` + `BlockedRowsSqlTest`（JVM/SQL 口径）覆盖，设备端未验。
2. **「本次复查已完成」的二次确认与 30s 收回**：未在设备上按（会改用户游标），只做了代码级核对。
3. **拦停分区 UI 渲染**：本机 `blockedTotal=0`，只验证了「不渲染该段」；有数据时的卡片/放行未验。
4. **100 张卡逐张内容**：只逐条核对了首两张与末两张，其余靠「可下到底 + 计数一致 + 无崩溃」判定，未逐张截图。
5. **首页搜索/筛选**：无此功能，无验收对象（§四）。

## 六、结论

采后复查页在 v0.4.74-offline × 雷电 Android 9 × `r1-ld` 上 6/7 项 PASS，未发现崩溃；发现 **DEF-R-A**（截断提示承诺与游标行为相反，318 条会被跳过）。本轮未修改任何代码与用户数据。
