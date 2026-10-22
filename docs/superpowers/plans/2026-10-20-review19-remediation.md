# 2026-10-19 全面双轴审查 · 修复实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**审查原件（2026-10-20 从 `C:\tmp` 归档进仓，五份 md5 已逐份核对一致）**：
`docs/superpowers/reviews/2026-10-19-full-dual-axis/` — `merged-2026-10-19.md`（合并报告，严重 3 / 建议 28 / 遗漏 9 / 待裁 1 / 范围蔓延 0）、`r1-data.md`（数据层与启动链）、`r2-home.md`（首页/导航/焦点）、`r3-player.md`（播放器）、`r4-collect-build.md`（采集/过滤/trainer/设置备份/构建）。
本计划**不转述**原件全文，只把条目转成可执行任务；每条任务标出它对应原件的哪一条。

**Goal:** 把审查判出的 **3 条 [严重]** 修掉（暂停期广告误跳、错误/加载/下架页首键返回空转、片库恢复盖库前不复检且原库直接 `delete()`），并把 **28 条 [建议]** 里当场可修的部分与 **9 条 [遗漏]** 的文档/记录面一次清完，全程守住「功能不变 + UI 不变」。

**Architecture:** 三条严重全部走仓库既有惯例——**判据抽成纯函数 + JVM 单测 + 接线 + 变异对照**（`SkipAccumulator` / `PlayerBackPlan` / `WatchProgressRules` / `HomeBackToTopFocus` 都是这个形状）。恢复盖库那段原本是 Android 类里的私有方法串（依赖 `Context`），本计划给它切一条**只用 `java.io.File` + 注入复检函数**的 IO 缝 `LibrarySwap`，让"坏暂存件必须在覆盖前被拒"这条判据能在 JVM 里跑负向用例——这是三条严重里唯一需要新造 seam 的一条。

**Tech Stack:** Kotlin 1.9.22、Jetpack Compose BOM 2024.02.00（foundation 1.6.1）、Media3（`ExoPlayer.currentTime/seekTo/isPlaying/STATE_READY`）、Room 2.6.x + 平台 `SQLiteDatabase`/`SupportSQLiteDatabase`、JUnit **4**、Gradle **8.7** + JDK17（钉死，升级提示一律不接受）、`--offline` 构建。

**Spec:** 无独立 spec 文件——本计划的规格来源就是上面那份合并审查报告 + `RELEASES.md` 的既有裁定条目（BACK-1 / FIN-1 / AD-SKIP / ERR-OVERLAY / BK 系列 / MOD-1 八裁定）。审查报告本身是"规格轴的产物"，所以规格轴遗漏类任务（T10）以 `RELEASES.md` 与 `docs/` 为对照面。

---

## 复查更正（2026-10-20 在 HEAD `06bc39f` 逐条重跑锚点后的四处更正，执行时以本节为准）

1. **审查给的 `core/di/ServiceLocator.kt` 路径不存在。** 实际在 `app/src/main/java/com/redtv/tv/ServiceLocator.kt`（根包，没有 `core/di`）。核对后的事实与审查结论一致：`:91 backup.applyPendingRestore()` 确实先于 `:93 LibraryIntegrity.checkAndRecover(...)`；`:122-126` 是五条 `runStage` 迁移。
2. **`r1` 建议里的「给 `tb_source_site.api_url` 加唯一索引」不能按原文实施。** 现网 schema 是 `version = 1`、`identity_hash = e148e706…`，且 v0.4.66 起已删掉 `fallbackToDestructiveMigration()`——往实体上加 `@Index` 会改 identity_hash，**所有在跑设备的开库当场崩**，这正是当初删掉破坏性回退时要防的那件事。本计划改为只做**事务化**（同进程 check-then-insert 收进一个 `@Transaction`）；**加唯一索引这条本轮不做**（已列入下文"明确不做"）——它不是"待裁四条"之一，而是需要一份带 identity_hash 变更 + 全量在跑设备升级方案的独立工单，不能塞进本轮文档批。
3. **处置顺序第 1 条（#361 设备轮 + 提交）今天已 closure，不再排期。** 修复提交 `06bc39f`；设备轮 雷电 × r6fix/r7fix 各 1/1 保持，负向对照 `4d98c92c`（交付包）× r4neg/r5neg 2/2 被拖回第 0 张；全量 JVM 601 例 0 失败现场重跑。证据：`docs/superpowers/specs/evidence/2026-10-20-r361-backtotop-hscroll/README.md`。审查的 r2/S3 因此**改指向新提交代码**（`HomeScreen.kt:729`），已并入 T4。
4. **`rulings.md` 的锚点与措辞按现文件更正（今日重读全文）。** 真实路径 `docs/superpowers/specs/evidence/2026-10-13-mod1/rulings.md`（审查只写裸文件名）。合并报告"待裁"段那句「`rulings.md:46-68` 载有三个候选 remedy」**内容成立、锚点偏宽**：三条出路实际列在 §2 内的 `:66-68`（`min_support` 提到 2 / 两侧平滑分母同一个 N / 降 `max_features` 挤出 `0.3890` tied 段），引导句在 `:64`，原文用词是「下列任一出路」而非"候选 remedy"；`:46` 起是 §2 的根因推导。**该文件小节实为 §1 放行线 / §2 根因 / §3 层②保留 / §4 复现性与验收口径 / §5 体积豁免 / §6 教材锚点 / §7 T4 Minor / §8 实现偏差**——R-2 落地的前置门加在 §2 末尾（`:68` 之后），别插在 §1。

---

## Global Constraints

逐条来自 AGENTS.md、优化指令与既定纪律，每个 Task 都隐含包含：

1. **硬约束：功能不变 + UI 不变。** 三条严重的修法都是"给已有行为加判据/守卫"，不许顺手改观感：OSD 样式、进度条、气泡文案、错误页布局、设置页文案一律不动。
2. **红线**：非红色主题一律不收，内容裁决权在用户——本计划不碰片库数据、不碰过滤词表与阈值（`filter_model.txt` 与出厂阈值 1.01 恒关闭态不动）。
3. **打版由用户当场放行**：本计划不 bump `versionName/versionCode`、不出包、不 `push`、不打 tag。提交一律 `git -c user.name=redtv-dev -c user.email=dev@redtv.local`，且在 `redtv-tv/` 内执行（外层目录不是仓库）。
4. **验收线**：设备行为类改动（播放器时序、焦点、启动换库）必须报「版本×机型×轮次×落地数」，每轮独立 logcat（`logcat -c` 起手 + 分段 `logcat -d` 落盘）+ 带时间戳截图 + 汇总行落盘；**一次成功不算修好**；**PASS 必配负向对照**（拆掉被验逻辑看断言会不会变红）。机型按 10-19 裁定**只用雷电**，`redtv_atv` 读数作废。
5. **判在装版本只认 md5**，版号会说谎；核设备上包先 `adb shell pm path com.redtv.tv` 再取 base.apk。
6. **设备纪律**：没有验证过的备份绝不卸载或 `pm clear`；`127.0.0.1:5555` 是外来 `com.jiandian` 实例，禁止触碰；覆盖升级只用 `adb install -r`（不重拷 asset 库）。**清数据必须先导出、验回读，再单独一步做**（10-19 事故教训，见 R361 证据 README）。
7. **护片库**：禁跑 `connectedAndroidTest`；涉及真实 SQL 的判据用"预置库副本 + node:sqlite 离线验真 SQL"。
8. **TDD 例外的口径**：composable 接线本仓没有 JVM 测试基建（无 `ui-test-junit4`），所以 T4 的接线部分判据 = 编译通过 + 全量 JVM 单测保持绿 + 设备轮断言（含负向对照）；纯函数部分一律严格红-绿。
9. **门禁**：构建一律 `bash ./gradlew --offline <task>`；`lintRelease` **只看 error 是否为 0**。**R-3 已裁定（10-20 用户「按你推荐的来」）= 三份文档一律不再写死 warning 数字**，口径统一为"warning 数以每次实跑报告为准，不做基线、不为清零去动"（今日实跑 0 error / 13 warning，改由 T10 落地，`AGENTS.md:43` 的修改已获放行）。取数必须 `--rerun-tasks`：`--rerun` 只重跑报告任务，`lintAnalyzeRelease` 会被判 UP-TO-DATE、报告 mtime 不动，拿到的是上一份。
10. **报告诚实性**：写时间戳前先 `date`；"没进入那个状态"的绿是假绿；量不到的判据要留一条命令的取证口；文档里的事实句当场取证。
11. **引用口径**：本计划一律用「符号名 + 今日核对的行号」，不再像两份 MOD-1 文档那样只写行号（审查遗漏 #5）。行号若漂移，以符号名为准。
12. **并行会话纪律**：每次提交前 `git log --oneline -1` 确认上一条是我的 commit；不是就停下来报告，不改写历史、不 `rebase`。
13. **密钥**：release keystore 口令与文件内容绝不进上下文（`assembleRelease` 由 gradle 自己读 `~/.gradle/redtv-signing.properties`，我不打开）。
14. **汇报一律中文。**
15. **R-4 已裁定 = 本轮不拆 `PlayerScreen`**（用户 10-20「按你推荐的来」）：不许为"行数/结构整洁"单开重构任务或设备轮；T1/T2/T7 只把各自那一条判据抽成纯函数，其余 608 行组合体原样保留。若执行中有人提议整拆，一律回本条裁定拒绝。

> **2026-10-22 判据更正（S-1 追认，用户「按你的建议来」）**：GC2 的「`filter_model.txt` 不动」与 T9 的「模型 md5 不变」在**本计划实现轮当时**成立；批次终态另含独立重训工单 `9a6b872`（池 D 36 条裁决，2026-10-22 09:42），已把随包模型由 `7f4a6ecc…`（45,704 B）换为 `9c2b178b…`（46,011 B）。该重训经用户 10-22 明确追认并入本批；出厂阈值仍 1.01 恒关闭、`spider/` 判据代码零改动、清退集合与批次起点逐条相同 ⇒ 内容红线未变。历史原文保留不改。

---

## 文件结构（先定边界，再拆任务）

| 文件 | 本计划里的职责 | 任务 |
|---|---|---|
| `feature/player/AdSkipGuard.kt`（新增，internal object） | 广告跳窗的**纯判据**：这一拍该不该跳、跳到哪、这个窗是否已经作废 | T1 |
| `feature/player/PlayerScreen.kt` | 两处接线：`:413-425` 轮询体、`:244-245` BackHandler | T1 T2 |
| `feature/player/PlayerBackPlan.kt` | 增一条纯判据：第一键【返回】在**当前态**该藏 OSD 还是该退页 | T2 |
| `core/data/LibrarySwap.kt`（新增，internal object，只依赖 `java.io.File` + 注入的复检 lambda） | 盖库的三步（拷→护原库→改名）与失败复原 | T3 |
| `core/data/LibraryBackup.kt` | `applyPendingRestore()` 改为：先对 `staged` 复检五道闸，再走 `LibrarySwap` | T3 |
| `core/data/LibraryBackup.kt`（`export()` 段，`:74-105`） | 导出持 `SpiderWriteGate` + 导出件当场自验、不过改名 `.rejected`（与 T3 同文件不同段，**T3b 单独提交以免互相污染 diff**） | T3b |
| `core/data/LibraryBackupGate.kt` | 复用现成 `restoreVerdict(...)`，不新增判据 | T3 |
| `feature/home/HomeFocusKeys.kt`（新增，或并入 `HomeGrid` 伴生） | 焦点键前缀唯一来源 | T4 |
| `feature/home/HomeScreen.kt` | S1/S2/S3/S5 四小处 | T4 |
| `core/data/local/Daos.kt`、`Entities.kt`、`LocalRepository.kt`、`AppDatabase.kt`、`SiteRoleMigration.kt`、`RedLinePurgeMigration.kt` | 数据层小批 | T5 |
| `core/data/CatalogMigrations.kt`（新增，清单单一来源） + `ServiceLocator.kt` + `LibraryBackup.kt` | 五条开机迁移：跑与抹同一份清单 | T6 |
| `feature/player/PlayerScreen.kt`（看门狗/错误页）、`feature/player/PlayerViewModel.kt` | 播放器健壮小批 | T7 T8 |
| `tools/trainer/.../TrainMain.kt`、`ScoreLibrary.kt`（+ 新 `TrainerPaths.kt`） | 常量与 md5 收单 | T9 |
| `RELEASES.md`、`docs/route-d-library-backup.md`、MOD-1 spec/plan、本仓 reviews 目录 | 记录面 | T10 |

**明确不做**（守"功能不变"）：不给 `tb_source_site` 加唯一索引（见更正 2）；不并发化 `sniffHls`（工单 #87 已挂"未批未动"，属性能改动、需另立实测轮）；不拆 `PlayerScreen`（753 行单函数这条属结构建议，改动面覆盖整个播放页，与"功能不变 + UI 不变"的当期硬约束冲突，**R-4 已裁定 = A 本轮不拆**，见 Global Constraints 15）；不动 `reportScope`、不动 PlaybackGate 让路策略、不清 lint warning。

---

## T1 [严重①] 广告跳过轮询补播放态守卫 + 每窗一次性作废

对应合并报告"严重 1"。现状（`PlayerScreen.kt:413-425`，今日复读）：`LaunchedEffect(Unit)` 内 500ms 轮询，命中 `adWindows` 即 `player.seekTo(win.last + 200)`，整段不看 `isPlaying`；无"这个窗已跳过"的标记，`seekTo` 回写滞后时每拍重复跳 + 重复日志。与 FIN-1（`RELEASES.md` 已把「已暂停」收归用户主动语义）冲突。

**Files:** 新增 `app/src/main/java/com/redtv/tv/feature/player/AdSkipGuard.kt`、`app/src/test/java/com/redtv/tv/feature/player/AdSkipGuardTest.kt`；改 `PlayerScreen.kt:413-425`、`:405`（`adWindows` 清空处一并清空已跳集合）。

- [ ] **Step 1（RED）** 写失败测试，钉四条判据（一次一个行为，四个 `@Test`）：
  1. `notPlaying → 不跳`（暂停态即使位置落在窗内也返回 null）；
  2. `已作废的窗不再跳`（同一窗第二次调用返回 null）；
  3. `位置在窗外 → 不跳`，返回目标 = `win.last + 200`（把 200ms 余量作为常量暴露给测试）；
  4. `窗集合换新（换流/换集）时作废集合重置`——用 `decide(pos, isPlaying, windows, skipped)` 的返回值驱动，不许在纯函数里藏全局态。
- [ ] **Step 2** 跑到失败，确认是"函数不存在/返回不该跳"，不是编译错。
- [ ] **Step 3（GREEN）** 实现：
  ```kotlin
  internal object AdSkipGuard {
      const val LAND_OFFSET_MS = 200L
      fun decide(posMs: Long, isPlaying: Boolean, windows: List<LongRange>, skipped: Set<LongRange>): LongRange?
  }
  ```
  纯函数只返回"该跳的那个窗"，落点由调用方算，便于断言。
- [ ] **Step 4** 接线：轮询体内先取 `val isPlaying = player.isPlaying`，`AdSkipGuard.decide(...) ?: 跳过` → `player.seekTo(win.last + LAND_OFFSET_MS)` 并把该窗加进 `skipped`（轮询协程内的局部 `mutableStateOf<Set<LongRange>>` 或普通 `mutableSetOf`）；`:405` 换流清空 `adWindows` 处同时清空 `skipped`。
- [ ] **Step 5 变异对照（memory 纪律）** 三处各变异一次、每次必须变红：删掉 `isPlaying` 判断；删掉 `skipped` 判断；把 `win.last` 换成 `win.first`。复原后 `HomeBackToTopFocus.kt` 同款做法记 md5：对 `AdSkipGuard.kt` 变异前后各 `md5sum` 一次，确认回到同一份。
- [ ] **Step 6** `bash ./gradlew --offline :app:testDebugUnitTest --tests "*AdSkipGuard*"` 绿，再跑全量（新跑，不许引用别的轮的 601 数字）。
- [ ] **Step 7 设备轮（时序类，验收线适用）** 雷电一轮：选一部 AD-SKIP 已证实有广告窗的剧（`HlsAdSkimmer` 日志会打"本集中插广告 N 段"），走三条：①正常播放到窗内自动跳一次且只跳一次（logcat 里同一窗的"跳过中插广告"只出现一行）②**暂停在窗内 → 画面不自己动**③恢复播放后立即跳。起手 `logcat -c`、按 pid 过滤，证据件落 `redtv-tv/.test/qa-<yyyymmdd>-adskip-guard-r1/`，成对截图带时间戳，`identity.txt` 当场拍 serial + boot_id + `pm path` 指向的 base.apk md5。
- [ ] **Step 8** 提交（只含 3 个文件），消息注明"对应 2026-10-19 双轴审查 严重①"。

**判据**：暂停期间 `player.seekTo` 不再被广告轮询触发；同一窗日志一行。

---

## T2 [严重②] 错误页/加载中/下架页的第一键【返回】不再空转

对应合并报告"严重 2"。现状：`PlayerScreen.kt:244-245` `BackHandler { if (controlsVisible) controlsVisible = false else onBack() }`，`controlsVisible` 初值 `:151` true；而 OSD 渲染守卫是 `:543` `if (controlsVisible && state.streamUrl != null && state.errorMessage == null)`。三页里没有可见控制层，第一键只把不可见的布尔置 false——画面毫无反应，需盲按两次。

**Files:** 改 `PlayerBackPlan.kt`（加一条纯判据）、`PlayerBackPlanTest.kt`、`PlayerScreen.kt:244-245`。

- [ ] **Step 1（RED）** 在 `PlayerBackPlanTest` 加失败测试，钉「BACK 判定与 OSD 守卫共用同一条件」：
  `fun osdShown(controlsVisible: Boolean, streamUrl: String?, errorMessage: String?): Boolean`
  用例：①可见 + 有流 + 无错 = true；②有错 → false；③无流（加载中/下架）→ false；④`controlsVisible=false` → false。断言"`osdShown == false` 时第一键必须走 `onBack`"。
- [ ] **Step 2** 跑到失败。
- [ ] **Step 3（GREEN）** 把 `osdShown` 实现为纯函数，**`:543` 的渲染守卫改成调用它**——两处共用一个条件是这条修复的本体，不许写成两份等价表达式（否则下次漂移又回来）。
- [ ] **Step 4** 接线 `BackHandler`：`if (PlayerBackPlan.osdShown(controlsVisible, state.streamUrl, state.errorMessage)) controlsVisible = false else onBack()`。
- [ ] **Step 5 变异对照** 把 `:543` 改回原来的三条件硬写（不共用），断言必须变红；复原后 md5 核对。
- [ ] **Step 6** 全量 JVM 绿。
- [ ] **Step 7 设备轮** 雷电一轮三态各两按：①错误页（断网起播或用已知死线）②加载中 ③下架页。判据：**第一键就退出播放器**（回详情页/首页），logcat 里 `BackHandler` 那条路径 + 截图对上一键前后画面。另跑一条对照：正常播放页第一键仍只藏 OSD、第二键才退——**这条不许退化**。
- [ ] **Step 8** 提交。

---

## T3 [严重③] 恢复盖库前复检 + 原库先改名不删除

对应合并报告"严重 3"。现状 `LibraryBackup.kt:242-280`：盖库前只查 `staged.exists() && length > 0`（`:245`），随后 `staged.copyTo(preparing)`（`:255`）→ `target.delete()`（`:256`，本机唯一片库在此消失）→ `preparing.renameTo(target)`（`:257`）。五道闸只在**暂存时刻**跑（`validateAndRetag()` `:194-221`）。与 `LibraryBackupGate.restoreVerdict` 的 KDoc（"必须在覆盖之前拒掉，因为覆盖是不可逆的"）和 `docs/route-d-library-backup.md:33` 同一条规则冲突——代码把"之前"实现成了"暂存那次之前"。

**Files:** 新增 `app/src/main/java/com/redtv/tv/core/data/LibrarySwap.kt`、`app/src/test/java/com/redtv/tv/core/data/LibrarySwapTest.kt`；改 `LibraryBackup.kt:229-280`（`applyPendingRestore` + `hasSqliteHeader`/`integrity` 复检的暴露方式）。

- [ ] **Step 1（RED）** 先给可测缝写失败测试。`LibrarySwap` 只依赖 `java.io.File` 与注入 lambda，JVM 可跑：
  ```kotlin
  internal object LibrarySwap {
      sealed class Result { object Swapped; data class Refused(val why: String); data class Failed(val why: String) }
      fun swap(
          staged: File, target: File,
          recheck: (File) -> Boolean,      // 盖之前跑五道闸里的内容级两道
          beforeName: String = "redtv.db.before-restore"
      ): Result
  }
  ```
  用例（临时目录，造真文件）：①复检返回 false → **`target` 原字节不变**、`.restoring` 不残留、标记由调用方保留；②复检 true → `target` 内容 == staged、原库改名到 `beforeName` 仍在盘上；③`renameTo(target)` 失败（把 `beforeName` 占位造成同名目录）→ `target` 恢复成原库、`Refused/Failed` 报得出原因；④拷完长度对不上（`staged` 被截断）→ 不盖。
- [ ] **Step 2** 跑到失败。
- [ ] **Step 3（GREEN）** 实现：`recheck(staged)` → `staged.copyTo(preparing, overwrite=true)` + **`fd.sync()` 与长度比对**（照 `LibrarySelfCheck.copyAside` 的口径）→ `target.renameTo(before)`（**不再 `delete()`**）→ `preparing.renameTo(target)`；任一失败 `before.renameTo(target)` 复原，最后由调用方删 `before`。
- [ ] **Step 4** 接线 `applyPendingRestore()`：把 `:245` 的"exists + length>0"换成 `LibraryBackupGate.restoreVerdict(...)` 的**内容级复检**（`hasSqliteHeader(staged)` + 开库跑 `PRAGMA integrity_check` + `identity_hash` 与 `currentIdentityHash()` 相等），通过才交给 `LibrarySwap.swap(...)`。**判据写法要按实测形态**：坏库不是"返回一行非 ok"，而是**开库/查表当场抛异常**（见 Step 5 的实测），所以复检必须 `runCatching` 包住——抛异常与非 ok 同等判 `Refused`，不许让异常穿出去把启动路径打死。恢复是一次性动作，几百毫秒的复检不算代价。
- [ ] **Step 5 负向用例（诚实分层）**：JVM 侧覆盖**判据接线**——`LibrarySwapTest` 里 `recheck` 返回 false 时 `swap` 必须 `Refused` 且 `target` 字节不变、`.restoring` 不残留（这已钉住"坏暂存件不许盖"这条规则本身）。**内容级复检真身**在 Android `SQLiteDatabase` 上，JVM 跑不了，改由两条覆盖：①离线用 `platform-tools/sqlite3.exe` 或 node:sqlite 对一份尾部截断 4 KB 的库副本实跑 `PRAGMA integrity_check`，把"截断库确实报不出 ok"这条前提钉成实测（当场做，不落设备）；②设备轮 Step 9 的注入用例。不许用"JVM 全绿"冒充内容级复检已验。
- [ ] **Step 6** 更正 `:239-240` 那条与实现不符的注释：原文"中途任何一步失败，本机原库都还是完整的那一份"对**内容坏掉**不成立——改成本次做完的实际口径（内容级复检在盖之前拒 + 原库改名不删除 + 改名失败可复原）。
- [ ] **Step 7 变异对照**：去掉 `recheck`、把 `renameTo(before)` 换回 `delete()`，两次都必须变红。
- [ ] **Step 8** 全量 JVM 绿 + `lintRelease` 0 error。
- [ ] **Step 9 设备轮（route-D 语义，不可逆路径，必须实机）** 雷电一轮：①正常导出→U 盘（用现成 `archive/` 落点）→暂存恢复→重启，验换库 + 五条迁移补跑 + 继续观看在数；②**注入坏暂存件**（把 staged 尾部截断 4 KB），重启后判据：横幅/日志报"拒绝覆盖"、**首页片库仍是原来那一份**、标记还在、第二次开机依旧拒绝。起手备份 + `pm path` md5 + logcat 按 pid 过滤 + `identity.txt`。
- [ ] **Step 10** 提交；`docs/route-d-library-backup.md` §3 加这条"覆盖前复检"的裁定行（与 T10 的文档批合并提交也行，但 T3 的代码与文档同 commit 更好追溯）。

---

## T3b [R-1 裁定落地] 导出侧持写闸 + 导出件当场自验（方案 C，A+B 都做）

对应 `r1` 建议 1 / 规格轴遗漏 7。用户 10-20 裁定「按推荐的 C」。两处都只在 `LibraryBackup.kt` 的导出路径，**必须在 T3 之后做**——B 半边要用 T3 抽出来的那三个内容级探针。今日核对的事实：`export()` 在 `:74-105`，先 `checkpointVerified()` 并 WAL、再 `copyTo(part)` → `renameTo(dest)`，全程不碰 `SpiderWriteGate`（`core/spider/SpiderWriteGate.kt:15` 只有 `tryEnter()/leave()`，现由 `CollectorService:34`、`TargetBackfillService:48` 持有）；`Failure` 枚举 `:65` 已有 `LIBRARY_NOT_READY`，其文案在 `SettingsViewModel.kt:329`「片库还没准备好，稍等片刻再试一次」，当前仅 `:78`（库文件不存在）返回。

**Files:** 改 `core/data/LibraryBackup.kt`（`export()`）、`app/src/test/java/com/redtv/tv/core/data/LibraryBackupGateTest.kt`；`docs/route-d-library-backup.md` §3/§4 回写裁定。

- [ ] **Step 1 半边 A（持写闸）**：`export()` 进 `withContext(Dispatchers.IO)` 后第一件事 `if (!SpiderWriteGate.tryEnter()) return@withContext Export.Failed(Failure.LIBRARY_NOT_READY)`，随后整段包 `try { ... } finally { SpiderWriteGate.leave() }`。**`finally` 不许省**：现在这条路径上有 `runCatching` + `fold`，异常/提前 return 有好几条，漏一条就把写闸永久占死，采集再也不跑（这是 BK-6 那类"静默留下坏状态"的同形状坑）。
- [ ] **Step 2 复用文案，不新增枚举值**：判据用现成的 `Failure.LIBRARY_NOT_READY` ⇒ 设置页文案、`SettingsViewModel` 的 `when` 分支、UI 一律不动（守 Global Constraints 1）。
- [ ] **Step 3 半边 B（导出件自验）**：`renameTo(dest)` 成功之后，对 **U 盘上的 `dest`** 跑 T3 那三个探针（`hasSqliteHeader` + 开库 `PRAGMA integrity_check` + `identity_hash == currentIdentityHash()`，一律 `runCatching` 包住——坏库是抛异常不是返回非 ok，见 T3 Step 4），把三个布尔喂给现成的纯函数 `LibraryBackupGate.restoreVerdict(...)`（`:39-52`）。
- [ ] **Step 4 自验不过的处理 = 改名不是删除**：verdict 非 `OK` 时把 `dest` 改名成 `"${dest.name}.rejected"`，并返回 `Export.Failed(Failure.IO_ERROR)`。**为什么用改名而不是删除**：`LibraryBackupGate.stampOf()`（`:20`）是 `FILE_NAME.matchEntire(name)`，`redtv-20261020-1530.db.rejected` 匹配不上 ⇒ 既不会被 `listBackups()`（`:131`）列进恢复列表、也留在盘上供用户把这份坏件拿下来看；直接 `delete()` 等于把证据抹了（BK-6 的教训是"看起来合法的文件比没有文件更危险"，反过来说"看得见的坏文件比悄悄消失的坏文件更可查"）。
- [ ] **Step 5 守卫用例（性质说明：这是钉既有不变量的守卫测试，不是红-绿——它首次就会绿，别拿它当 RED 证据）**：`LibraryBackupGateTest` 加两条——① `stampOf("redtv-20261020-1530.db.rejected") == null`；② `stampOf(LibraryBackupGate.fileName("20261020-1530")) == "20261020-1530"`（正向对照，防①因为规则整体坏掉而假绿）。
- [ ] **Step 6 变异对照**：①把 `tryEnter()` 那两行摘掉 ⇒ Step 7 的设备轮"采集忙时导出"必须变成能导出（证明这道闸在挡）；②把 `.rejected` 改名换成 `delete()` ⇒ 断言盘上文件数不对（证明自验失败的产物确实留痕）；③把 verdict 非 OK 也当成功返回 ⇒ 设置页显示成功。**三处变异都要复原后 md5 核对。**
- [ ] **Step 7 设备轮（雷电，一轮跑三件）**：①**采集轮进行中**（起一次分段采集，10 分钟窗口内）点【导出片库】⇒ 判据=横幅那句"片库还没准备好，稍等片刻再试一次"、U 盘 `redtv/` 目录**没有新文件**；②采集空闲时正常导出 ⇒ 成功横幅 + 盘上恰有一个 `redtv-<stamp>.db` 且**没有** `.rejected`；③**自验负向**：导出前先手工把库搞坏不可行（会牵动别的路径），改判据为"把已导出的 `dest` 在 PC 上截断 4 KB，再点【暂存恢复】⇒ 由 T3 Step 9 那条判据接住"，本任务只在日志里核对 Step 3 的复检函数**在正常导出这一趟里被真正调用过一次**（`Log.i` 一条含 verdict 的行，按 pid 过滤）。起手备份 + `pm path` md5 + `identity.txt` + 独立 logcat + 成对截图。
- [ ] **Step 8 文档回写（遗漏 7 要的正式裁定）**：`docs/route-d-library-backup.md` §3 加一行"导出=持写闸 + 导出件当场内容级复检，不过则改名 `.rejected` 不入恢复列表"；§4 未证明点里把"导出侧并发"这条**划掉并注明已裁定**（原来只登记了恢复侧）。
- [ ] **Step 9** 全量 JVM 绿 + `lintRelease` 0 error ⇒ 单独一个 commit（与 T3 同链路但不同文件段，分开放好追溯）。

---

## T4 [建议 首页 S1/S2/S3/S5] 四件小收口（含今日新提交的 `HomeScreen.kt`）

对应 `r2-home.md` S1、S2、S3、S5（S4 已由合并方裁定为"不必改"，见下"已裁定不再重报"）。

- [ ] **S1 焦点键前缀收单常量**：`HomeScreen.kt:638` `focusMod("latest-${it.id}")`、`:1045` `.then(focusMod("grid-${video.id}"))` 与 `HomeGrid.GRID_PREFIX`/`HomeRailFocus.LATEST_PREFIX` 双写。改为引用常量拼接（今日核对：常量在 `HomeGrid.kt:18`、`HomeRailFocus.kt:24`；字面量在两处接线）。判据：`grep -n '"grid-\|"latest-' app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt` 只剩 `item(key = "latest")`/`"gridTitle"`/`"gridrow-"` 这三个**不是焦点键**的 LazyColumn item key（它们不受前缀函数约束，别误改）。
- [ ] **S2 `railDownMod` 补 `remember`**（`:491` 每次组合重建 `Modifier.onPreviewKeyEvent`）。
- [ ] **S3 回顶焦点不再静默回落第 0 张**（`:729` `?: resumeFocusRequester`）：拿不到该下标的 requester 时，改为**不抢焦、只记一行 warn 日志**（`回顶聚焦 目标卡未组合 idx=… count=…`），把"静默复发 #361"变成"可观测的不动作"。改动前先在 `HomeBackToTopFocusTest` 之外加一条说明注释解释为什么这里不重试（与冷启动 `resumeFocusRequester` 分支刻意不同）。
- [ ] **S5 `headerItemCount` 三个布尔参数**（`HomeScreen.kt:350`、`:766` 两处重复组装）：收成一个 `data class HomeHeaderFlags(showLatest, showBanner, showSettings)`，两处从同一处构造；`HomeGrid.headerItemCount` 签名相应改掉，`HomeGridTest` 里既有用例同步。
- [ ] 全量 JVM 绿 + 雷电**一轮**走查（焦点行为类：回顶、按【下】换栏、按【左】出回顶按钮三件事各一次，成对截图 + logcat）；S1/S2/S5 属等价重构，判据是"走查读数与 T1 的 r6fix 轮同形"。
- [ ] 提交。

---

## T5 [建议 数据层小批] 死代码、口径注释、事务化（同形状批量，一次提交）

对应 `r1-data.md` 建议 2、7、11、12、13、以及"NULL 两套写法/`(title,year)` 泥团/AppDatabase 注释规模"。

- [ ] 删 `Daos.kt` 的 `SourceSiteDao.countByUrl`（今日核对：定义在 `:484`，全仓 `grep countByUrl app/src` 只命中定义本身，main 零调用 → 死代码确认成立）。
- [ ] `deleteProgressOfPurged`（`Daos.kt:465-470`）：KDoc 写"活条目的进度一行都不碰"，SQL 是 `deleted = 1 OR status = 0`——**行为已被 Ruling W 裁定为对**，缺的是口径。改 KDoc 为"墓碑 + 拦停（status=0）都算清退态"，并把这条删语句加进 `BlockedRowsSqlTest` 的源码守卫清单（今日核对该文件 `:209` 只守 `countBlockedRows`，`:245-256` 守 `getBlockedRows`/`line_count`，这条没有）。加守卫后跑变异：把 `OR status = 0` 去掉，守卫必须变红。
- [ ] `tb_source_site` 两条写路径（`DataInitializer` 补种、`LocalRepository.addSource` 设置页）各自 check-then-insert 且该表无唯一索引：把每条收进 `@Transaction`（或调用方套 `SpiderWriteGate`），**不加索引**（见更正 2）。androidTest 里那条 `upsert` 绕过 FLOW-7 的问题：加 KDoc 注明"仅 androidTest 用，生产不许调"，并把它挪到 `@VisibleForTesting`+独立扩展，不与生产 DAO 混签名。
- [ ] `RedLinePurgeMigration` 与 `Daos` 里 NULL 匹配两套写法（`IS` vs `IFNULL(...,'##NULL##')`，今日核对 `grep -rn "##NULL##" app/src` = **9 处命中**）：统一到 `IS`，并把 `IFNULL` 那处的注释改成解释"为什么这里必须留在 SQL 里"（若确有必须）。`(title, year)` 参数泥团（`Daos.kt` 多条查询 + `RedLinePurgeMigration` 各写一遍）：抽 `data class TitleYear(val title: String, val year: String?)`，DAO 参数收拢——**纯签名整理，SQL 语义一字不动**，靠 `BlockedRowsSqlTest`/既有迁移单测守住。
- [ ] `SiteRoleMigration`：`selectBackupIds(rows)`（`:60-62`，被 `SiteRoleMigrationTest:38/:44` 钉住）与生产真正执行的 `applyRoles(db)`（`:84-94`）**各写了一遍同一条筛选**——`applyRoles` 自己重建 `targets` 再 `filter { in targets && role != 1 }`，没有调 `selectBackupIds`，所以改一处不会让另一处红。改法：`applyRoles` 内改成 `selectBackupIds(db.sourceSiteDao().getAll())`，删掉那份内联复制（今日核对：两处归一化口径同为 `trim().lowercase()`，语义等价，可安全合并）。
- [ ] `AppDatabase.kt:30` 预置库规模注释（停在 975+105，实际总行 1345 / 活 879 / 墓碑 466）：更新数字并注明口径出处（记忆 `project-red-theme-baseline` v20 段）。
- [ ] 全量 JVM 绿 + 离线验真 SQL（预置库副本 + node:sqlite，禁跑 connectedAndroidTest）：跑 `deleteProgressOfPurged` 改前改后的删除行数一致。
- [ ] 提交（一批一次）。

---

## T6 [建议③ + 遗漏④ 同根] 开机迁移清单单一来源

一条根因两处症状：加第 6 条迁移要同改 `ServiceLocator.kt:122-126`（跑）与 `LibraryBackup.kt:282-288`（抹 marker），而 `docs/route-d-library-backup.md:19/:37/:66` 还写着"四条"。

- [ ] 新增 `core/data/CatalogMigrations.kt`：`val ALL = listOf(Entry(标签="站点角色", run=SiteRoleMigration::runIfNeeded, reset=SiteRoleMigration::resetMarker), Entry("片库合并", …), Entry("红线清退", …), Entry("分类校正", …), Entry("封面替换", …))` ——每项同时携带 `runIfNeeded(context)` 与 `resetMarker(context)` 两个引用与日志标签，顺序按 `ServiceLocator` 现在的 `runStage` 顺序。
- [ ] `ServiceLocator` 的五个 `runStage` 与 `resetMigrationMarkers()` 都改为遍历 `ALL`；日志文案由清单长度派生（`"${CatalogMigrations.ALL.size} 条开机迁移待重跑"`），把 `LibraryBackup.kt:263`（注释）与 `:272`（日志）两处写死的"五条"干掉。**注意两处现有顺序不同**：跑是 站点角色→片库合并→红线清退→分类校正→封面替换（`ServiceLocator.kt:122-126`），抹是 片库合并→红线清退→分类校正→封面替换→站点角色（`LibraryBackup.kt:283-287`）。marker 抹除彼此无关，统一成跑的那份顺序即可，但要在清单注释里写明这是**有意的单一顺序**，免得下次有人以为漂移。
- [ ] 加守卫测试 `CatalogMigrationsTest`：断言 `ALL.size == 5`、每个 Entry 的 run 与 reset 都非空、且 `resetMarker` 集合与 `runIfNeeded` 集合**同源**（一条 SQL/清单守卫，照 `BlockedRowsSqlTest` 的写法）。变异：从清单删一项 → 守卫红。
- [ ] `docs/route-d-library-backup.md` 三处"四条"改为"五条（并写明清单以 `CatalogMigrations.ALL` 为准）"。
- [ ] 全量 JVM 绿；设备轮**不需要**（恢复链路已由 T3 覆盖，本任务不改变执行顺序与内容）——此判定要在提交消息里写明理由。
- [ ] 提交。

---

## T7 [建议 播放器小批] 看门狗夹取 + 错误页不可达分支 + 首报留痕

对应 `r3-player.md` 建议 2、3、6。

- [ ] `PlayerScreen.kt:343`（卡顿看门狗续播点）：`(player.currentPosition / 1000)` 补 `.coerceAtLeast(0L)`——同文件 `:312/:417/:422/:203` 四处都夹了，只这一处漏；报错后 `currentPosition` 可为 `TIME_UNSET`（极大负数），不夹会把续播点冲成 0。判据：抽不出纯函数（一行），改在 `AbandonGuardTest` 加一条注释说明该值的来源，并靠设备轮负向对照（播放中断网报错→重试后位置不回 0）。
- [ ] `:511-527` 错误页「重试」`BigButton.onClick`：电视上不可达且与按键路径（`:711`）重复。**保留按钮、把点击与按键收进同一个 `retryOnce()` 局部函数**，不删按钮（删=UI 变，违反硬约束）。
- [ ] `:489/:500` 首报 5 秒到点若在缓冲则跳过、下一条再等 15 秒：把"留痕"改成不等满 15 秒即记一行 warn（弱线首帧实测 8–24s），判据抽进纯函数 `FirstReportPlan`（若成本过高则记录为"不改，附理由"，不许静默跳过）。
- [ ] 全量 JVM 绿 + 雷电一轮：错误页重试一次、断网重试用键、弱线首条留痕日志三件读数。
- [ ] 提交。

---

## T8 [建议 播放器④] `PlayerViewModel.init` 不再静默吞非下架类失败

对应 `r3-player.md` 建议 4（`:49-71`）。现状：`getDetail` 非下架类失败被吞 → 线路列表为空 → 首线一失败即"所有线路都无法播放"，连一次自动换源机会都没有。

- [ ] RED：`PlayerViewModelTest`（文件已存在）加失败用例——mock `getDetail` 抛网络类异常，断言 `state.errorMessage` 为可见错误（而不是空线路列表继续走播放路径）。
- [ ] GREEN：区分下架（保持现语义，走下架页）与其他失败（置错误态、错误文案与 ERR-OVERLAY 口径一致）。
- [ ] 变异对照 + 全量 JVM 绿 + 雷电一轮（拔网线进详情→错误页；恢复后重试→正常起播）。
- [ ] 提交。

---

## T9 [建议 采集/trainer/构建②③] 常量与 md5 收单 + 两套 SQLite 包装收单

对应 `r4-collect-build.md` 建议 2、1（建议 3 buildscript 依赖来源有注释留痕，维持现状）。

- [ ] `tools/trainer`：`PATH_MODEL`（`TrainMain.kt:82` 与 `ScoreLibrary.kt:167` 各定义一次，值相同）与 `md5()`（`:91` / `:174` 两份实现）收进 `TrainerShared.kt`；trainer 侧测试跑 `:tools:trainer:test` 绿 + `train` 任务实跑输出与归档 `filter_model.txt` **md5 不变**（模型字节不许动，这是出包门的硬判据）。**2026-10-22 追认更正**：这条门在 T9 收口（`12bed2f`）时成立；批次终态模型已由用户追认的独立工单 `9a6b872` 改为 `9c2b178b…`（46,011 B），T9 收单本身（两份 `PATH_MODEL`/`md5` 合一）不受影响。
- [ ] `LibraryBackup.kt:367-401`：`SupportSQLiteDatabase` 与 `SQLiteDatabase` 两套 `checkpointVerified`/`scalar`/`scalarText` 成对复制（BK-6 就是这条链的历史现场）。收成一个 `interface RowProbe { fun scalarInt(sql: String, vararg args: String): Int; ... }` + 两个适配器，判据（`LibraryBackupGate.checkpointComplete`）保持唯一一份、不许复制。
- [ ] `LibraryBackupGateTest` 现有用例保持绿；变异：把 `checkpointComplete` 调用改成"只看 busy"，守卫必须变红。
- [ ] 提交。

---

## T10 [遗漏 记录面] 文档批一次清完

对应合并报告"规格轴 遗漏 2/3/4/5/6/8/9"（4 已由 T6 承接，1 已 closure，7 已由 T3b 承接；6 = R-3 已于 10-20 裁定，落地在本批最后两条）。

- [ ] **遗漏 2 — `RELEASES.md` 的「`loadHome` 并行化」这句（今日核对：`RELEASES.md:1236`）与实现不符。** 复核结论保持：`LocalRepository.getHomeScreen()`（`:82`，文件里没有 `loadHome` 这个符号）是 6 次串行挂起查询，`async(` 全仓只出现在 `core/player/LineSpeedTester.kt:64`（v0.4.58 详情页测速）。**改文档，不改实现**（并行化属性能改动、要另立设备轮）：把这条摘要改成实际做到的两件事（`briefByIds` 把 N+1 收成一次 IN、`getHome`/`getCatalog` 合一），并在 `PEND2` 工单口径里注明"并行那一半未做"。
- [ ] **遗漏 3 — MOD-1 主线交付从未记入 `RELEASES.md`。** 补一段：`app/src/main/assets/filter_model.txt` 45,704 B 自 `169aa3e` 入库，是 v0.4.70/v0.4.71 的共同增量；行为安全面由 `FilterModelShippedTest` 兜住（出厂阈值恒 1.01 关闭）；兑现 spec §10 承诺的"打版报增量"。
- [ ] **遗漏 5 — MOD-1 两份文档行锚整体漂移**：spec `:178`→`Daos.kt:244`、spec `:168`→`CollectorService.kt:380-395`、plan `:2812` 三处。改法按本计划约束 11：把引用改成「符号名 + 守卫测试名」，别再写行号（一次批量替换，不改语义）。
- [ ] **遗漏 8 — 三条播放器判据无 spec 出处**：FLOW-4「sniffHls 异常不再静默」在 `RELEASES.md`/`docs/` grep 零命中；"15 秒看门狗即换线"未定义探测耗时归属（实现把 sniff 排除在计时外）；"两段式 BACK 第一键要有可见效果"的前提在错误/加载态不成立（本计划 T2 修的正是第三条）。三条各补一条裁定行进 `RELEASES.md` 对应段落。
- [ ] **遗漏 9 — #361 的数字判据没有独立 spec/plan 文档**：据实登记（整步 floor / 非整步 floor+1 / 钳制 / 量不到回 0），出处补一份 `docs/superpowers/specs/2026-10-20-r361-backtotop-criterion.md` 或直接在 `HomeBackToTopFocus.kt` KDoc + 证据 README 之间互相指认，不许再只靠工单口径自证。
- [ ] **R-3 落地（遗漏 6）— lint 口径三份统一，不再写死数字**：今日全量实跑取证 = **0 error / 13 warning**（构成为 `ModifierParameter`×4、`StaticFieldLeak`×2、`GradleDependency`×2、`BatteryLife`×2、`ObsoleteLintCustomCheck`×1、`DataExtractionRules`×1、`ApplySharedPref`×1），而 `AGENTS.md:43` 写 22、`docs/route-d-library-backup.md:56` 写 22、BUG-2 spec 附录 C-6 写 12。改法（用户 10-20 放行改 `AGENTS.md`）：三处一律改成「`lintRelease` 只看 error 是否为 0；warning 数以每次实跑报告为准，不做基线、不为清零去动」，**删掉写死的 warning 数字**。改 `AGENTS.md` 只改这一行，别的一行不碰；**注意 `AGENTS.md` 在工作区根 `ae672c2c/`，不在 `redtv-tv` git 仓库内**（今日核对：`redtv-tv/AGENTS.md` 不存在），所以这处改动**不会进本计划的任何 commit**，改完单独向用户报一句"根目录 AGENTS.md 已改，仓库外"；改完把这一行 diff 单独给用户看一眼。
- [ ] **R-2 落地 — 把「开拦停前的前置门」写进 `docs/superpowers/specs/evidence/2026-10-13-mod1/rulings.md`**：该文件 §2（`:44` 起）在 `:64-68` 列了三条出路（`min_support` 提 2 / 两侧分母同一个 N / 降 `max_features` 挤出 `0.3890` tied 段），但只是**记载**、没有约束力。新增一条硬门加在 §2 末尾（`:68` 之后，别插进 §1）：「阶段二把 `block_threshold` 从 1.01 往下调之前，必须先重跑 `:tools:trainer:train` 拿阈值曲线，逐条核对"只在正例出现的片段"（+0.3890 tied 段 108 行）把哪些非红线标题推过候选阈值；有则先处理再加阈值」。代码与模型 md5 一律不动（与 T9「模型 md5 不许变」一致）。**只加文档这一条，不做 B/C 的重训。** **2026-10-22 追认更正**：本任务落地当时确实零代码、零模型改动；批次终态另含独立工单 `9a6b872`（方案 C，改教材重训，模型换为 `9c2b178b…`），经用户「按你的建议来」追认并入本批。这条前置门本身未改，出厂阈值仍 1.01 恒关闭。
- [ ] 本计划文件与审查归档同批提交。

---

## T11 收工：全量验证 + 双轴复审 + 交付态核对

- [ ] `bash ./gradlew --offline assembleDebug :app:testDebugUnitTest lintRelease` ——**现场重跑**，报数要写清 executed / FROM-CACHE，不许引用别的轮次。
- [ ] 判据：JVM 0 失败；`lintRelease` **0 error**（warning 数照实报，不清）。
- [ ] 出**验证包**（不 bump、不进 `release/`），`md5sum` 记进 RELEASES 段落；雷电 `install -r`，判在装版本只认 md5。
- [ ] 按 code-review 双轴复审一次改动面（标准轴 + 规格轴各自报告），严重项必须为 0。
- [ ] 记忆更正：交付态（HEAD 领先交付包 N 条）、三条严重修复的口径与设备轮数字。
- [ ] 汇报用户：改动面、设备轮「版本×机型×轮次×落地数」、四条裁定各自的落地结果、是否放行打版。

---

## 四条待裁 → 裁定登记（2026-10-20，用户原话「按你推荐的来」）

**R-1 = C（导出侧持写闸 + 导出件当场自验）→ 落 T3b** ｜ **R-2 = A（只加开拦前置门，代码与模型 md5 不动）→ 落 T10** ｜ **R-3 = A（三份文档一律不写死 warning 数字）→ 落 T10，另改 `AGENTS.md:43` 一行（已获放行）** ｜ **R-4 = A（本轮不拆 `PlayerScreen`）→ 落 Global Constraints 15**。
（**2026-10-22 追认更正**：R-2 的「代码与模型 md5 不动」指 T10 落地当时；批次终态另含用户追认的独立重训工单 `9a6b872`。）

下面每条保留当时的取证与备选方案，是为了让"为什么选它"可复核；执行时**按上面已裁定的方案做，不再重开选项**。

- **R-1 导出撞上采集正在跑（`r1` 建议 1 / 遗漏 7）→ 裁定 C**：`LibraryBackup.kt:74-105` 导出先 `checkpointVerified()` 并 WAL，再 `copyTo(part)`，中间不取 `SpiderWriteGate`（`core/spider/SpiderWriteGate.kt:15` 只有 `tryEnter()/leave()`，现由 `CollectorService:34`、`TargetBackfillService:48` 持有）。合并方判"建议"不判"严重"。
  - 方案 A：导出入口 `tryEnter()`，失败复用现成的 `Failure.LIBRARY_NOT_READY`（`SettingsViewModel.kt:329` 那句"片库还没准备好，稍等片刻再试一次"，今日核对只在 `:78` 库文件缺失时返回）→ **不加枚举值、不加文案、UI 一行不动**；代价=采集轮进行中的导出会报这句。
  - 方案 B：导出成功后对 U 盘上的 `dest` 跑一遍 T3 那三个内容级探针 + `restoreVerdict`，不过即报 IO_ERROR。不治根因，但把"交出去坏备份"变成"当场知道"；`integrity_check` 抓撕裂页概率高但不是全部。
  - 方案 C = A + B（两侧共用同一套探针，B 近乎免费）。方案 D（`VACUUM INTO` 一致性快照）**已排除**：minSdk 21 的 SQLite 3.8 无此语法（需 3.27+/API 30）。
  - **裁定 = C（A + B 都做）**；落地见 **T3b**（含 `finally { leave() }`、`.rejected` 改名不删除、守卫用例、三处变异、雷电一轮三件），结论须回写 `route-d §3/§4`（遗漏 7 要求的那条正式裁定）。
- **R-2 Learner 正例不对称放大（+0.3890 tied 段 108 行权重）→ 裁定 A**：`tools/trainer/.../Learner.kt:26-36` KDoc 诚实记录（α=0.5 时为负底要求 `m < 3n+2`；随包教材 m=871、n=196 ⇒ `871 ≥ 590`，正例独有片段拿正权重），`LearnerTest` 钉住。出厂恒关态下零实际影响；一旦将来调阈值开拦，这批片段会推高非红线标题分数。
  - 现状补充（今日核对）：风险**已部分量化**——`TrainMain.kt:180` 的阈值曲线就是"随包全量模型 × 误杀正样本数"，`:237` 载有裁定 3「误杀数必须为 0 才能出包」，`:143-144` 记着 3520 行名单里 2 部打到满分并由 `FilterModelShippedTest` 钉住。
  - 方案 A：代码不动，把"开拦停阈值之前必须重跑 `train` 拿曲线并核这批正例独有片段"升级为 `rulings.md` 里的一条**开拦前置门**。零成本、零 md5 变化。
  - 方案 B：现在改权重口径（独占片段打折/封顶）。代价=模型 md5 必变，与 T9「模型 md5 不许变」冲突，要重训 + 重跑三件验收 + 重钉 `FilterModelShippedTest`。
  - 方案 C：改公式不动、改教材（给独占片段在负例侧补覆盖使回到负底）。代价=重训重出包，且教材一动，连坐/留出验收全重跑。
  - **裁定 = A**；落地见 T10 的 R-2 条。B/C 留到真要调阈值那天（B/C 都要动模型 md5，与 T9 冲突）。
    （**2026-10-22 追认更正**：B 未做；C 的「改教材重训」已由独立工单 `9a6b872` 执行并经用户追认并入本批，但**没有开拦**——阈值仍 1.01、`blockingEnabled=false`。）
- **R-3 lint warning 基线三份口径矛盾 → 裁定 A**：`AGENTS.md:43`「22 warning 是基线，不去清」/ `route-d:56`「0 error / 22 warning」/ BUG-2 spec 附录 C-6「实跑 0 error / 12 warning，AGENTS.md 那行已过时」。**今日实跑取证**：`bash ./gradlew lintRelease --offline --rerun-tasks`（15:39 落报告，`lintAnalyzeRelease` 真跑非 UP-TO-DATE、BUILD 1m2s）= **0 error / 13 warning**，构成为 `ModifierParameter`×4、`StaticFieldLeak`×2、`GradleDependency`×2、`BatteryLife`×2、`ObsoleteLintCustomCheck`×1、`DataExtractionRules`×1、`ApplySharedPref`×1。注：`--rerun` 只重跑报告任务、分析任务被判 UP-TO-DATE（BUILD 1s），拿到的是上一份文件——钉数字必须用 `--rerun-tasks`。
  - 方案 A：三份都不写死数字，统一改成「lintRelease 只看 error；warning 数以每次实跑报告为准，不做基线、不清理」。**需用户放行改 `AGENTS.md`。**
  - 方案 B：把今天的 13 钉成新基线写进三份。代价=下次新增 Compose 文件即再漂，矛盾重埋一次。
  - 方案 C：文档不动，只记口径。代价=每轮审查重报，且仍无文件规定以谁为准。
  - **裁定 = A**（22→12→13 的漂移本身证明"写死数字"是错口径；warning 在门禁里没有约束力，不该占基线位）。落地见 T10 的 R-3 条 + Global Constraints 9。
- **R-4 `PlayerScreen` 753 行单函数 13 个 effect（`r3` 建议 7）→ 裁定 A**：今日核对待定形态——全文件 753 行，`@Composable fun PlayerScreen` 从 `:117` 到约 `:724`（单函数 ≈608 行），文件里只有 `fmtTime`（`:725`）一个 private 顶层函数；广告跳、两段 BACK、看门狗三块的判据由 T1/T2/T7 先抽成纯函数（其余 `SkipAccumulator`/`PlayerBackPlan`/`WatchProgressRules` 都抽了且各有测试）。
  - 方案 A：本轮不拆。收益（可测试）已由 T1/T2/T7 拿到，剩下只是行数，代价 0。
  - 方案 B：单立一轮纯重构 + 设备轮。收益只落在审查成本；风险是 `LaunchedEffect`/`snapshotFlow` 外提会改 recomposition 作用域与键位置 ⇒ 属时序改动，必须按验收线烧整轮焦点/时序走查 + 负向对照。
  - 方案 C（机会主义）：不单立，在 Global Constraints 加一句「以后因功能改动碰 `PlayerScreen` 时顺手抽那一块，不为拆分单独开设备轮」。
  - **裁定 = A**（B 不值——本仓验收线让"纯重构"也要付设备轮代价，而 753 行没有门禁卡它；C 作为 A 的补充已写进 Global Constraints 15 那句"不许单开重构任务"）。落地见 Global Constraints 15。

> 四条已于 2026-10-20 由用户裁定（原话「按你推荐的来」），落点固定为：**R-1 → 新增 T3b**（并入 T3 同一链路的导出侧）、**R-2 → T10 文档批**（`rulings.md` §2 末加开拦前置门）、**R-3 → T10 文档批 + `AGENTS.md:43` 一行 + Global Constraints 9**、**R-4 → Global Constraints 15**。执行时不得重开选项；要改裁定须用户重新点头。

## 已裁定、本轮不再重报（四个审查员一致确认 + 合并方追加）

`reportScope` 独立于 `viewModelScope`（刻意+注释）；"主键/重复行"类指控（实体 PK 唯一）；PlaybackGate 采集让路；按 index 缓存 FocusRequester 的 HashMap 增长；继续观看行不用 LazyRow；"贴回保存的 ScrollState 再聚焦"（已否决）；Media3 `release()` 后 `removeListener`（从 sources jar 实证，非缺陷）；**r2/S4 步长换算漏 24dp padding——合并方已用不等式证明选中的卡恒在视口内，方向安全，判为不必改**。

## 交付态提醒

执行期间 HEAD 会持续领先交付包 `v0.4.71-offline`（`fb57bba`，md5 `4d98c92c…`）；本计划**不含 bump、不含 push、不含 tag**。10-20 起在装态＝雷电跑交付包 `4d98c92c`，每轮装机取证先 `pm path` 再取 base.apk 对 md5，报数按「版本×机型×轮次×落地数」。
