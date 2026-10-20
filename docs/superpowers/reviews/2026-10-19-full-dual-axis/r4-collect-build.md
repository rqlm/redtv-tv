# r4 双轴审查：采集引擎与过滤 / 本地小模型 / 设置页与片库备份 / 构建与体积

- 仓库：`C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv`，审查基线 git HEAD `351b332`（工作区中其他 agent 的 WIP 不在审查范围）。
- 性质：只读审查。全程未改动仓库内任何文件；本报告写到仓库外 `C:/tmp/review19/`。
- 证据纪律：每条发现给 file:line 与实际读到的代码；指控误杀/漏拦/静默丢数据前先核对单测是否已覆盖（绿的不报）；设备行为无装机取证的，一律标注「设备侧未取证，仅静态推断」。
- 结论速览：**未发现 [严重] 级缺陷**。标准轴 14 组硬约束全部有代码+测试双证据；遗留 3 条 [建议]（重复代码/隐式来源）。规格轴 2 条 [遗漏]（其一为交付记录缺失、其一为待用户裁决项）+ 2 条 [建议]（文档口径漂移）。另有 4 条早期疑点经取证后**撤回**，列在文末以证清白。

---

## 轴一 · 标准轴（仓库既定规范 + 坏味道）

### 1.1 硬约束合规账（全部 [确认]，附证据）

1. **[确认] 采集轮 10 分钟硬限时 → 分段续排 + 游标。**
   `CollectRound.kt:19` `SEGMENT_BUDGET_MS = 5 * 60 * 1000L`（预算留一半余量对 600s 硬限时）；`:25 outOfBudget`。收段时 `CollectorService.kt:124` 先 `saveRound` 落断点再 `CollectScheduler.scheduleNextSegment(context)` 续排；Worker 路径由 `CollectWorker.kt:45,54` 调 `continuePausedRound`。段间隔恒定 60s 且用 REPLACE（`CollectScheduler.kt:52,68-69`），刻意区别于真重试的 LINEAR 退避——重试计数归零不污染退避阶梯。`scheduleNextSegment` 的 KEEP 策略（`CollectScheduler.kt:41-43`）KDoc 写明「只服务'没有运行中的工单'的场景」，实际由 `DataInitializer.kt:117-118` 启动路径使用，是活路径非死代码。
2. **[确认] 分段暂停的 WorkManager 记账诚实。**
   `CollectWorker.kt`：pausedCursor 段「半轮还没采完，按成功记就是撒谎」→ success 但不写下次时间戳；`ERR_RECOVERY_BLOCKED` → failout 不写时间戳；ALL_FAILED → retry；PARTIAL → `onCollectFinished(partial=true)`（COL-1 部分失败不伪装完全成功）。失败也计入节流、线程优先级 finally 还原（FLOW-11）均在 `doWork` 结构里读到。
3. **[确认] 采集/回填写库唯一写闸。**
   `SpiderWriteGate.kt:12` 进程级 `AtomicBoolean`，`:15 tryEnter() = compareAndSet(false,true)`。CollectorService 与 `TargetBackfillService` 均挂闸：后者写批遇 `ERR_IN_PROGRESS` 延后重试、批量 `deferred` 亦重试；回填另有 runId 纪元守卫（FLOW-3）与 8 分钟自限 deadline，过期回填不得覆盖新采集。
4. **[确认] 水位线分页语义。**
   `Watermark.kt:15-17` 站×分类 `newestSeenMs + deepDone + 分类名陈旧`；`Watermark.decide`（`:40-41`）同秒 `<=` 保留、取 max 不回退。落盘只在铺底：`CollectorService.kt:455-458` `if (bottomLaid)` 才 `upsert(deepDone=true)`——收段暂停刻意不写水位线（plan 更正 #9/#10 明文）。`timeUnknown` 无 item 时间时不写水位线，回落头部窗口：`CollectorService.kt:418-419` `newestSeenMs==0 && depthLimit>SITE_FEED_PAGES → PageWindow.headWindow(typeId, pageCount)`；`PageWindow.kt:13,16,38-40,49` 钉 `HARD_PAGE_CAP=5000`、`SITE_FEED_PAGES=200`、t=0 全站混排恒保 200、pageCount 0/-1 分口径（更正 #7）。`forgetSite` 已删（plan 文档记录），`SourceCursorDao` 用 `INSERT OR REPLACE` 兼容 Android<10 无 UPSERT 语法。
5. **[确认] 体裁词闸门与连坐核查（血战到底教训制度化）。**
   `VideoNormalizer.kt:109-115` `TITLE_BLACKLIST` 锚定 `^血战到底$`，注释逐字记录误杀《川军团血战到底》的取证过程（双片单在列、8.3 分、19 站 14 家有货年份对齐）；`:69,78,81` `NEGATIVE_TITLE` 及其「收了就连坐」逐词核注释；`:100-102` 预告片词组只作用标题不进黑名单的理由；`:155,160` 「黎明」不锚会连坐 22 条活条目、锚定词须库内零命中的口径。`internal` 字段专供 `RedLineWordCollateralTest` 连坐回归（`:80,90`），该测试在 `app/src/test` 存在且为绿。「在片单 ≠ 保留理由」：`ReviewScreen.kt:185-186` evidenceText 注释原文。
6. **[确认] MOD-1 八裁定落地。**
   - 出厂阈值恒 1.01 关闭：`FilterModel.kt:74 DISABLED_THRESHOLD=1.01`，`:78 MAX_SCORE=1.0`，`:28 blockingEnabled = blockThreshold <= MAX_SCORE`（`:25` 注释明说 1.00 是「开到底」不是关闭），`:108` meta 缺 `block_threshold` 时默认取 DISABLED。
   - 裁决纯函数：`CollectorService.kt:194-202` `decideStatus(GateOutcome)` → BLOCK/COLLECT/OVER_QUOTA 映射 status 0/1/1；`FilterModel.kt:57 blocked()`。
   - 超配额拦截必须有痕迹：`BLOCK_QUOTA_PER_ROUND=200`，`:22 blockedSoFar`/`:25 overQuotaSoFar` 段内实例计数、`:154 quotaNote` 走 `Log.w`、WorkData `overQuota` 键透出（RULING-I）、`CollectWorker` outputData 含 verdict；被拦行照常 `insertPlayLines`（放行即能播）。
   - 两分区靠守卫区分：`Daos.kt:259` `getReviewRows`（`deleted=0 AND status=1 AND create_time>:sinceMs`）与 `:275/:279` `getBlockedRows/countBlockedRows`（`deleted=0 AND status=0`，同口径注释在 `:277`）；放行 `:283 releaseBlocked` 带 `AND status=0` 条件，`LocalRepository.releaseBlocked` 如实返回 changed>0。spec §8.5 的自动组守卫：`:181 getActiveForDedup` 限 `deleted=0 AND status=1`（拦停行不参与去重合并）。
   - 零误杀优先/字符分类器/两阶段/电脑训练随包走：见下条出包门与 §trainer。
7. **[确认] 出包门三件验收（plan T6）全部钉成测试。**
   `FilterModelShippedTest.kt`：①出厂关闭（threshold 1.01 不拦任何标题）②零误杀（正语料全放行）③负向对照（阈值 0.0 全红）；另钉 879/1501/1140 三语料规模（`:91` 一带，与 `RedLineWordCollateralTest` 同源口径）、随包分数分布 `listOf(1046,110,344,176)`、饱和证明（「来不及说我爱你」「铁甲舰上的男人们」两条恰 1.0 → 阈值 1.00 不安全）、分数下限 0.5、`assets 目录不许有 sqlite 残留文件`。测试为绿，不再另报。
8. **[确认] trainer 只在电脑、不进包。**
   `settings.gradle.kts:42` `include(":tools:trainer")` 注释「训练器只在电脑上跑，不参与打包」；`:app` 无对 trainer 依赖。`TrainMain` 写模型前先 `validateShipped`、128KB 上限、UTF-8 钉死（T3 修复轮）；`TrainingCorpus` 对 WAL 库先拷临时副本再读（注释「这坑踩过五次」）、折叠键 norm|layer、同名冲突成对剔除（T4 裁定 B/C/D）。
9. **[确认]  Learner 权重公式按 spec 原样实现。**
   `Learner.kt` Laplace `w_f = ln(negRate/posRate)`、α=0.5、只收 w>0；正例不对称放大问题在 KDoc 诚实记录并用 `LearnerTest` 钉住（详见规格轴第 2 条，属待裁项非隐瞒）。
10. **[确认] SRC-6 role 只影响选线排序不影响采集。**
    选线：`Daos.kt:303` `ORDER BY CASE WHEN IFNULL(s.role,0)=1 THEN 1 ELSE 0 END ASC, l.weight DESC`；采集侧 `SourceSiteDao.getAllActive` 仅 `WHERE status=1 ORDER BY id`，全库 grep 证明 role 未进入采集路径。SRC-5 计划本身即零生产代码变更任务。
11. **[确认] 采后复查/恢复的二次确认。**
    复查页「本次复查已完成」双按：`ReviewScreen.kt:87` 「再按一次：结束本轮复查」+ `ReviewViewModel.kt:151 MARK_DONE_CONFIRM_WINDOW_MS=30_000L`、`:126` 超时自动解除；放行三态提示、清退为既有用户口径的一键操作（不属越界自动清退）。恢复双按：`SettingsScreen.kt:482,556,561` + `SettingsViewModel.kt:285-290 armed` 状态机，arm 后 30s 提示自动过期。
12. **[确认] 备份门禁（BK 系列 + 路线 D）。**
    导出必须 checkpoint WAL：`LibraryBackup.kt:90` 与恢复校验 `:212` 都走 `checkpointVerified()`（`:367-372/:395-401`，`PRAGMA wal_checkpoint(TRUNCATE)` 且验 `busy==0 && log==checkpointed`，3 次×250ms 仍失败抛 IOException——BK-6「结果被丢弃」缺陷已修）；`.part`+rename 原子落盘；暂存恢复 `applyPendingRestore` 在 Room 开库前执行、`commit()` 后才允许进程退出；换库重置迁移标记 `:282 resetMigrationMarkers()`（5 个 marker）；device_id 换绑 `:390 updateRetag` 用 `IS NOT` 口径。`LibraryBackupGateTest` 覆盖门禁纯逻辑。
13. **[确认] 构建钉版、密钥、可移植、lint、体积口径。**
    - `gradle/wrapper/gradle-wrapper.properties`：`gradle-8.7-bin.zip` + `distributionSha256Sum=544c35d6…`。
    - JDK17 硬闸：`settings.gradle.kts:29-31` `buildJvmMajor != 17 → error(...)`，位于 `:40 include(":app")` 之前——`BuildConfigPortabilityTest` 专门钉这条顺序。
    - `gradle.properties` 无 `org.gradle.java.home`（注释说明理由）；`FAIL_ON_PROJECT_REPOS` + aliyun 镜像。
    - release 正式密钥缺失必 fail：`app/build.gradle.kts:24` 读 `~/.gradle/redtv-signing.properties`（自写解析避免反斜杠吞噬，注释在案）、`:28 require(缺字段)`、`:36-41 taskGraph.whenReady 抛 GradleException`，无 debug 回落、无未签名 APK。
    - R8：`:79-80` release `isMinifyEnabled=true`、`isShrinkResources=true`；proguard keep Worker 构造器（类名字符串注册）与 houbb 反射；`packaging` 排除 opencc4j 大词典（word_freq_dict/chinese_ts_char）。
    - lintRelease 只看 error（entries 记录 0 error/12-13 warning）。
    - 可移植性守卫：`BuildConfigPortabilityTest.kt` 5 条断言（官方 URL+SHA、无 java.home、JDK 闸在 include 前、8 个入库构建文件无盘符/Administrator 路径）。spec §9 允许 evidence `.mjs` 脚本带本机路径供复跑，且不在守卫文件清单内——不构成违规。
14. **[确认] 打包数据卫生与墓碑口径。**
    `Daos.kt:185 markTombstone` 同写 `deleted=1, status=0`（TOMB-STATUS 口径），清退同清播放进度（HIST-2）；asset 库实测（HEAD 态临时副本 sqlite3 查询）`tb_watch_progress` 0 行、活 879、拦停 0 行——打包前清空进度成立；覆盖升级不重拷 asset 库：`AppDatabase.kt:48 createFromAsset` 仅库文件不存在时生效，多个迁移 KDoc（`LibraryDedupMigration.kt:16`、`CoverFixMigration.kt:28` 等）明说「同一份修复双路写 asset」。`LibraryIntegrity.kt:17` 在 Room 之前先处置拷库中断残骸（LIB-2 复制+重铺+横幅+暂停采集）。

### 1.2 标准轴发现（无 [严重]）

- **[建议] 两套 SQLite 包装的私有辅助函数三件成对复制。**
  `app/src/main/java/com/redtv/tv/core/data/LibraryBackup.kt:367-401`：`checkpointVerified`/`scalar`/`scalarText` 对 `SupportSQLiteDatabase`（`:367,374,379`）与框架 `SQLiteDatabase`（`:382,387,395`）各写一份，仅游标 API 不同。可读性尚可（体量小、就地注释全），但三对六处属 DRY 坏味道；将来 checkpoint 验证口径再变（BK-6 就是这类缺陷的历史案发现场）容易只改一边。建议抽公共逻辑进接收 `Crosstouch`/lambda 的单一实现。非缺陷，不阻塞。
- **[建议] trainer 两入口重复定义 `PATH_MODEL` 与 `md5()`。**
  `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainMain.kt:82,91-92` 与 `ScoreLibrary.kt:167,174-175` 各自 `private const val PATH_MODEL = "app/src/main/assets/filter_model.txt"` 并复制同一 md5 十六进制实现（两者都注释了 Locale.US 钉死理由）。模型路径若挪动，两文件必须手改同步——`ScoreLibrary.kt:134,136` 还以该路径读回打分。建议提为 trainer 模块内共享常量。[建议] 级。
- **[建议] 根构建脚本 buildscript 依赖来源隐式。**
  根 `build.gradle.kts` 的 buildscript classpath（kotlin-gradle-plugin）注释自认「实际靠 settings 的 pluginManagement 兜底解析（离线可用，但来源是隐式的）」。行为正确、有注释留痕（T5 修复轮 Minor 收口），但可移植性上属「能跑但来历要说清」的尾巴，建议后续在注释里点名落到 pluginManagement 的具体仓库项。[建议] 级，改动收益低，可维持现状。

---

## 轴二 · 规格轴（对照 docs/superpowers specs、plans、RELEASES.md）

对照文本：`specs/2026-10-12-mod1-filter-model-design.md`（含八裁定表、§7 钉测清单、§8.2、§10 体积豁免:228、§12 不做清单）、`plans/2026-10-13-mod1-filter-model.md`（T6 出包门三件、语料计数 879/1501/1140 同源要求）、`plans/2026-10-11-collect-window-watermark.md`（落地状态 + 更正 #6/#7/#9/#10 + forgetSite 删除记录）、`plans/2026-10-12-src5-site-value-rerank.md`、`RELEASES.md` v0.4.70/v0.4.71 条目、`specs/evidence/2026-10-13-mod1/rulings.md`。

1. **[遗漏] MOD-1 主线交付从未记入 RELEASES.md，§10 承诺的「打版时报增量」未兑现。**
   spec `:228` 白纸黑字：「模型 ≤128 KB + 新增 Kotlin 代码……打版时在 `RELEASES.md` 报增量」。`RELEASES.md:119-125` v0.4.70 条目把全部增量归给 BUG-2（`:121` 「相对 v0.4.69 +18,515 B」、`:125` 「本版内容 = BUG-2 …即 f37fbe6 之后 65 条提交的全部产品改动」）。但取证显示随包模型 `app/src/main/assets/filter_model.txt`（45,704 B）在 `169aa3e`（2026-10-13）已入库，且是 v0.4.70（`8226267`）与 v0.4.71（`fb57bba`）的共同祖先——即 v0.4.70 的包实际已携带 MOD-1 全部生产代码与随包教材模型，而 RELEASES.md 全文 grep `MOD-1|模型|filter_model|出包门|拦停|小模型|1.01` 只在 `:79/:99`（v0.4.71 的 Q6 打分工具条目）命中，**没有任何一条 MOD-1 交付记录，也没有按 §10 口径报模型体积增量**（18,515 B 总增量里含未具名的模型代码与压缩后资产；45,704 B 原始文本进 APK 必然占一块）。影响：交付叙事与包内容不一致，后来者按 RELEASES.md 读不出 v0.4.70 起拦停闸门已随包存在（尽管出厂恒关、行为无差——`FilterModelShippedTest` 保证了安全面，缺的是记录面）。**属验收判据未实现**（§10 是用户豁免体积的前提条件）。设备行为无另行取证必要：拦停恒关闭已由 R13 设备轮与出厂阈值测试双重覆盖。
2. **[遗漏/待裁] Learner 正例不对称放大（+0.3890 tied 段）超出八裁定覆盖，裁决悬置。**
   `tools/trainer/.../Learner.kt` KDoc（:28-34 一带）诚实记录：教材 m=871 ≥ 3n+2=590（n=196）时，仅出现于正例的片段获得正权重 +0.3890，随包模型有 108 行权重并列该值（`rulings.md` §46-68 载 99→284 演变与三个候选 remedy，其一「降 max_features 把 0.3890 的 tied 段挤出名额」）。该行为被 `LearnerTest` 钉住、注释明言「是否算规格缺陷归用户裁决，本文件按 spec 的公式原样实现、不做修正」。**这不是隐瞒，是待裁**：八裁定与出包门三件验收都约束不住它（出厂阈值 1.01 关闭态下零实际影响；一旦将来调阈值开拦，这 108 个正例来源片段会推高非红线标题的分数，属潜在误杀面）。规格上缺一条裁决记录——建议向用户点名催裁并把结果写回 rulings.md。当前按「绿测试已钉 + 用户口径未知」不升级为缺陷。
3. **[建议] spec §5 模型头部字段名与随包实现有命名漂移。**
   设计 spec 的头部示例用 `corpus_pos/corpus_neg` 语域（spec 正文 §5），随包 `filter_model.txt` 头部与 `FilterModel.kt:108` 解析的是 `pos_count/neg_count` 等 meta 键。语义等价、解析测试为绿，属文档-实现命名不同步；建议 spec 修订一行对齐，防止后人拿 spec 样例文本喂解析器。[建议] 级。
4. **[建议] spec/注释中「带简介墓碑」计数 207 与 208 两处口径不一。**
   spec 正文一处记 207，`VideoNormalizer.kt` 注释链（连坐核口径段）一处记 208。两者都来自历史快照，不同清点时点；现存测试锚定的是 879/1501/1140（未受影响）。仅文档卫生问题，[建议]。
5. **[确认·无范围蔓延] 未发现超出裁定的自动清退能力。**
   全 scope 内条目状态变更只有四条路：用户双按清退/放行（ReviewViewModel、releaseBlocked）、用户触发的复查结束、显式迁移批次（历史上均有工单与放行记录）、以及 MOD-1 的「拦停=入待查区不删除」。水位线、探活、回填路径均无自动删除/自动改 status 的代码。超配额照收 + 五处痕迹与裁定 I 一致。回填不挂拦停闸门（`TargetBackfillService` status=1 直插）为 spec §8.2:169 与 §12 不做清单 #7 明文规定，不是绕过。
6. **[确认] 水位线/分段计划与实现一致性。**
   `plans/2026-10-11-collect-window-watermark.md` 的更正 #7（pageLimit/hitCap 带 typeId、pageCount 0/-1 分口径）、#9（收段不写水位线）、#10（noItemTime 回落头部 200 页）、#6（删公平轮转）、forgetSite 删除——逐条在代码中读到对应实现（见标准轴第 4 条行号），计划「落地状态」节与 HEAD 一致，无未兑现承诺。SRC-5 计划声明零生产代码变更，核对为真。

### 取证后撤回的疑点（不列为发现，留档防复审回锅）

- ~~TargetBackfillService 硬编码 status=1 绕过拦停闸门~~ → spec §8.2:169、§12 #7 明文豁免。
- ~~CollectScheduler.scheduleNextSegment 的 KEEP 是死路径~~ → `DataInitializer.kt:117-118` 启动路径在用，KDoc 已写明适用场景。
- ~~CollectorService 两处 `val stored` 变量遮蔽~~ → `:62`（collectAll）与 `:274`（collectFromSite）分属不同函数，非遮蔽。
- ~~871/879 数字陈旧~~ → 879=asset 库活行（`FilterModelShippedTest:91` 锚定），871=折叠后训练正例（Learner/rulings.md），分母不同、各自为真。

---

## 附：证据与方法

- 全部行号取自 HEAD `351b332` 工作区文件实读；trainer、settings、Daos、spider、构建四组文件整读，其余按符号定位后上下文精读。
- asset 片库断言（进度 0 行/879 活/拦停 0）为 sqlite3 对 HEAD 包内 `redtv.db` 临时副本实查，副本已删，仓库零改动。
- 单测证据仅静态阅读（未跑全量回归）：`FilterModelShippedTest`、`RedLineWordCollateralTest`、`LearnerTest`、`LibraryBackupGateTest`、`BuildConfigPortabilityTest`、`SpiderWriteGateTest` 等测试文件存在且断言与指控面一一对应；历史工单记录其为绿。
- 设备侧结论：本版范围内除 T11/R13 证据文件（`docs/superpowers/specs/evidence/2026-10-13-mod1/`）已覆盖项外，凡涉运行时行为处已标注「设备侧未取证，仅静态推断」。
