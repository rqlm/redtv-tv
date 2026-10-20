# R2 首页 / 导航双轴审查（当前磁盘态）

- 范围：`feature/home/**`、`feature/detail|search`（仅首页返回栈/焦点牵连部分）、`MainActivity.kt` 导航返回栈与冷启动焦点、`app/src/test/.../feature/home/**`；牵连到的 `ui/AppNav.kt`、`feature/player/PlayerBackPlan.kt`（NAV-1 返回栈根因所在，纳入读全）。
- 基准：git master HEAD `351b332`；**磁盘态含未提交改动**——`HomeScreen.kt` 已改、`HomeBackToTopFocus.kt` + `HomeBackToTopFocusTest.kt` 为新增（未跟踪），对应工单 #361（task #389「接线」in_progress、#391 设备轮 pending、#392 收工 pending）。
- 实跑取证（静态+离线）：`bash ./gradlew --offline :app:testDebugUnitTest --tests HomeBackToTopFocusTest/HomeGridTest/HomeRailFocusTest/HomeFocusRestoreTest` → **BUILD SUCCESSFUL**，`compileDebugKotlin UP-TO-DATE`（当前磁盘含未提交改动可编）。Gradle 8.7 / JDK 17 已核。
- 证据纪律：行为类结论一律标「设备侧未取证，仅静态推断」；被守卫/被注释说明的焦点/内存/重组问题不报；已裁定四项（见文末「已裁定复核确认」）只确认不当新问题。

---

## 标准轴（仓库自有规范 + Fowler 异味基线）

**总结**：磁盘态硬约束全部守住（整页单 LazyColumn、先滚后聚焦、焦点判据事件驱动、轮播 ScrollState 载体、冷启动兜底口径、单 LazyColumn、Compose 无违规），**无严重项**；建议级 5 条，集中在焦点键前缀双写、回顶焦点缺事件校验、步长换算含测量偏差、可 remember 的 Modifier、参数泥团。

### 硬约束逐条核对（均通过，登记以备后续）
- **整页只允许一个 LazyColumn，网格每行 4 张占一个 item**：`HomeScreen.kt:549` 全文件唯一 `LazyColumn`；网格行 `items(count = rowCount)` 每行 `HomeGrid.rowSlice(...)` 4 张（`HomeScreen.kt:658-688`、`HomeGrid.kt:34-50`）。✓
- **横向两行「先滚后聚焦」双载体、轮播载体 ScrollState+Row(horizontalScroll)**：轮播 `FeaturedBanner` 用 `Modifier.horizontalScroll(hScroll)`（`HomeScreen.kt:868`，hScroll=页面层 `bannerScroll` `rememberSaveable(ScrollState.Saver)` `HomeScreen.kt:200`）；两条横向栏用 `latestHScroll`/`resumeHScroll`（`HomeScreen.kt:214-215`）配 `Row+horizontalScroll`（`HomeScreen.kt:983-985`，`SectionRow` 同构）。均为已批准载体，**未建议改 HorizontalPager**。✓
- **焦点落地判定只能由焦点事件驱动、Android 9 先 composeView.requestFocus()**：冷启动循环 `HomeScreen.kt:269-277`（先 `if(!composeView.isFocused) composeView.requestFocus()`，成功判据 `last==targetKey`）；恢复循环 `HomeScreen.kt:360-380`（`evented=focusEventTick 变化` 交给 `HomeFocusRestore.decide`，Landed 要求 `evented && last==key`）；横向栏 `landOnRail` `HomeScreen.kt:466-470`（`evented && lastFocusedKey==landing.focusKey`）。`requestFocus 不抛异常` 一律不当成功。✓（**例外见下 S3**）
- **冷启动兜底＝强制高亮 + Activity 级【确定】续播**：`viewModel.coldStartHighlight=true`（`HomeScreen.kt:239`）+ `ColdStartResume.action` 挂载（`HomeScreen.kt:313-322`）+ `MainActivity.dispatchKeyEvent` 接管 ENTER（`MainActivity.kt:34-44`）。焦点落地即交棒（`HomeScreen.kt:441-444`）。口径符合。✓
- **Compose 规矩：@Composable 里不许在 remember{} 计算参数内读 CompositionLocal**：全文 `LocalDensity`/`LocalView`/`LocalLifecycleOwner` 均在函数体顶层读取（`HomeScreen.kt:768、133、176、970`），未出现在 `remember{}` 的参数计算中；`focusMod=remember(viewModel){...}`（`HomeScreen.kt:432`）lambda 内仅现读 VM。未发现违规。✓
- **Lazy 项里 requestFocus 需节点已组合（继续观看行不用 LazyRow）**：恢复循环每轮先 `scrollToItem(target)` 再 requestFocus（`HomeScreen.kt:359-361`）；继续观看行用非懒 `Row`（`HomeScreen.kt:981-982` 注释 + 实现），**未建议换回 LazyRow**。✓
- **lintRelease 只看 error / 构建钉 Gradle 8.7+JDK17**：本轮不改门禁；未引入 `verticalScroll`/`AllVideosGrid`/`homeScrollState`/`GRID_PAGE_SIZE` 残留（grep 于改造已收口）。✓

### 发现

- **[建议] S1｜焦点键前缀双写、无单一来源（易发散弹式/发散式改动）**
  网格/横向栏的焦点键在 `HomeScreen.kt` 里用**字面量**拼装：`"resume-${item.videoId}"`（`HomeScreen.kt:1009`）、`"latest-${it.id}"`（`HomeScreen.kt:638`）、`"grid-${video.id}"`（`HomeScreen.kt:1045`）、`"banner"`（`HomeScreen.kt:607`）、`"settings"`（`HomeScreen.kt:583`）。而解析端依赖**常量**：`HomeGrid.GRID_PREFIX="grid-"`（`HomeGrid.kt:18`）、`HomeRailFocus.RESUME_PREFIX/LATEST_PREFIX`（`HomeRailFocus.kt:21-24`）。`HomeRailFocus.kt:20` 注释称「与 HomeScreen 里 focusMod 写的键同源」，但代码并未共享常量——改一端不报错、只在运行期静默错位（`focusKeyToRowItem` 返回 null、`landing` 不接管）。属可维护性异味，非崩溃。（证据：以上行号读全；影响面：键格式一旦漂移→焦点恢复/回顶左出口/横向栏下出口三条都失效。）

- **[建议] S2｜`railDownMod` 未 `remember`，每次重组新建**
  `val railDownMod = Modifier.onPreviewKeyEvent{...}`（`HomeScreen.kt:491`）在 `HomeScreen` 体顶层每次重组都产新实例，传给 `ContinueWatchRow`（`HomeScreen.kt:628`）与 `SectionRow`（`HomeScreen.kt:641`）。对比 `focusMod` 特意 `remember`（`HomeScreen.kt:432-433` 附「否则整棵首页树随任意 state 变化全量重组」的说明）。blast radius 只有两个行容器（非每卡），影响远小于 focusMod，故仅建议级；如追求一致性可同样 `remember`。

- **[建议] S3｜回顶焦点请求是唯一「不校验落地、不重试」的抢焦路径；且 requester 取不到时回落到第 0 张，可能静默复发 #361**
  回顶 onClick（`HomeScreen.kt:719-739`）：`animateScrollToItem(0,0)` → 计算 `index`（`HomeScreen.kt:726-727`）→ `val requester = if(index==0) resumeFocusRequester else resumeCardRequesters[index] ?: resumeFocusRequester`（`HomeScreen.kt:728-729`）→ `delay(FOCUS_LAND_CHECK_MS)` → `runCatching{ requester.requestFocus() }` → 仅打日志（`HomeScreen.kt:733-738`）。**没有像冷启动/恢复/`landOnRail` 那样用 `focusEventTick`/`lastFocusedKey` 判定落地，也没有逃逸与重试**。这与硬约束「焦点落地判定只能由焦点事件驱动」的精神有出入——此处严格说没有做「判定」（是 fire-and-log），因此不判严重，但：
  1. 慢设备（Android 9 开机首启类）若这一发 requestFocus 未落地，无兜底，横向位保持目标不达成——**设备侧未取证，仅静态推断**（#361 设备轮 R361-E 仍 pending）。
  2. `?: resumeFocusRequester` 回落：当 `index!=0` 但 `resumeCardRequesters[index]` 缺席（该卡从未组合过）时，焦点交回第 0 张，正是 bringIntoView 把行拖回首张、即本工单要治的毛病。实际里第 0 帧进首页会把整行（非懒 Row，≤20 张）全组合并 `getOrPut` 满表（`HomeScreen.kt:619-621、989`），故正常路径不会触发；但这是「靠先前组合」的隐式假设，值得显式化或在缺 entry 时不强抢。
  建议：要么按恢复循环补事件校验+1 次重试，要么在注释里写明「回顶焦点不校验」的理由（用户正在按遥控器、焦点树已活跃，风险低于冷启动），避免后续被当漏项重复审计。

- **[建议] S4｜步长换算未计入横向 24dp 左内边距，与「完整可见」定义存在恒定偏移**
  `ContinueWatchRow` 的 `Row` 为 `.horizontalScroll(hScrollState).padding(horizontal = 24.dp)`（`HomeScreen.kt:983-985`），而报给换算器的步长仅 `cardWidthPx + spacingPx`（`HomeScreen.kt:970-972`，`ResumeCardSpacing=16.dp` 于 `HomeScreen.kt:951`），**不含 24dp 起始 padding**。于是 `HomeBackToTopFocus.visibleIndex(scrollPx, stridePx, count)`（`HomeBackToTopFocus.kt:22-28`）算出的下标与「真实第一张完整可见卡」存在最多约一张的恒定偏移（`HomeBackToTopFocusTest.kt:49-52` 中 `scrollPx=1` 本应仍完整可见第 0 张、却按规则返回 1）。TV 视口能容多张 180dp 卡、所选下标多落在可见带内，bringIntoView 仍近似空操作，故**功能后果大概率良性且与工单 #361 给定的数字判据一致**（该判据本身就没写 padding），不判遗漏；作为「测量成本/精度」类建议登记，**设备侧未取证**。

- **[建议] S5｜`headerItemCount` 三布尔参数在多处重复组装（轻度数据泥团）**
  `(hasOfflineNotice=!snapshot.isOnline, hasContinueWatch=..., hasGrid=...)` 的取三现算模式在恢复循环（`HomeScreen.kt:350-354`）、回顶左出口（`HomeScreen.kt:766-770`）、以及 `HomeRailFocus.landing` 内部（`HomeRailFocus.kt:52-57`）各写一遍；逻辑本身已收在 `HomeGrid.headerItemCount`（`HomeGrid.kt:28-31`）单点，无行为风险，仅重复调用样板。可考虑抽一个 `HomeGrid.headerCountOf(state)` 小助手。优先级低。

### 已裁定复核确认（不作为新发现，仅确认现状）
- `rowEscapeRequesters`（`HomeScreen.kt:157、665`）随网格行数增长、`resumeCardRequesters`（`HomeScreen.kt:165、621`）≤20 有上界——按 index 缓存 FocusRequester 的 HashMap 增长=**建议级**（前次已裁）。
- `bannerMounted`（`HomeScreen.kt:209、590-593`）与 `bannerFocused`（`HomeScreen.kt:204、858`）两标志确实不对称，但轮换循环 `HomeScreen.kt:225-233` 已同时以两者为闸——**后果未取证，只能作「需补证」不判严重**（前次已裁）。
- 继续观看行不用 LazyRow（`HomeScreen.kt:981-982`）＝有意为之（焦点恢复需已组合节点），已确认。
- 「贴回保存的 ScrollState.value 再聚焦」＝已否决（焦点环落屏外），未再提议。

---

## 规格轴（对照 spec / plan / RELEASES / 工单逐条核忠实度）

**总结**：首页/导航在**审scope内**的条目全部忠实实现（#361 数字判据与接线、NAV-1、DEF-Q2A、Q3/Q4/Q5、BUG-2 Lazy 口径）；**唯一规格缺口是 #361 的设备验收（版本×机型×轮次×落地数）与提交尚未发生**（R361-E/F pending、改动未提交）；数据层/player/content 类条目落点在本审文件范围外，未取全文件故不下结论，标「范围外未取证」而非遗漏。

### 发现

- **[忠实·确认] #361 回顶焦点交「当前完整可见那张」的数字判据**
  `HomeBackToTopFocus.visibleIndex`（`HomeBackToTopFocus.kt:22-28`）逐条命中工单口径：`count<=0 || stridePx<=0 → 0`（量不到步长/行空回第 0 张）；整步 `scrollPx % stridePx == 0 → leftmost=floor`、非整步 `→ floor+1`；`coerceIn(0, count-1)`（钳制）。`HomeBackToTopFocusTest.kt:21-65` 覆盖空/负步长、整步、半步跳过半露张、滚到底钳位、回归闸「滚过之后绝不再交第 0 张」——实跑全绿（见上）。**忠实**。

- **[忠实·确认] #361 接线范围正确限定在继续观看行、冷启动分支一字未动**
  仅回顶 onClick 改用 `visibleIndex` + 逐张 requester（`HomeScreen.kt:719-739`）；`index==0` 仍交 `resumeFocusRequester`，冷启动抢焦循环（`HomeScreen.kt:234-308`）不动，符合「冷启动续播焦点口径已钉死」。最新入库行横向位由提升到页面层的 `latestHScroll`（`HomeScreen.kt:214`）自持、轮播位由 `bannerScroll`（`rememberSaveable` `HomeScreen.kt:200`）+ `lastBannerPage` 兜底（`HomeScreen.kt:594-599`），均无需改动即保住。**接线无范围蔓延**。

- **[遗漏] #361 设备验收缺失 + 改动未提交（这是磁盘态最大规格风险）**
  AGENTS.md 验收线：焦点/时序类改动必须报「版本×机型×轮次×落地数」、每轮独立 logcat+带时间戳截图；一次成功不算修好。当前仅有 JVM 证据，task #391「R361-E 设备轮：回顶后横向签名保持」pending、#392「收工」pending，且 `git status` 显示 `HomeScreen.kt` modified、`HomeBackToTopFocus.kt(+Test)` 未跟踪、`RELEASES.md` 亦 modified 但无 #361 落地条目。**结论**：#361 在磁盘态是「已实现已单测、未设备验证、未提交」的半成品，不满足仓库行为类改动的完成判据。（此非代码缺陷，是验收/交付缺口。）

- **[说明·出处] #361 数字判据无独立 spec/plan 文档，出处＝工单口径 + 测试/实现自证**
  `RELEASES.md` 关于 R5③ 只记「判为改造前即未满足的需求、另开工单单独取证」（`RELEASES.md:58-65`）与机制归因（旧/新包同句 `resumeFocusRequester.requestFocus()` 触发 bringIntoView 拖回首张），**未写「整步 floor / 非整步 floor+1 / 钳制 / 量不到回 0」这套数字规则**；`docs/superpowers/specs/`、`plans/` 下亦无 #361 专门文档（`ls evidence` 无 361/R5③ 目录，grep 数字规则仅命中 BUG-2 spec 的 `bringIntoView` 泛述）。故该判据的权威出处＝本工单 #361 裁定口径（随任务书给定）+ `HomeBackToTopFocusTest.kt:6-16` 与 `HomeBackToTopFocus.kt:3-12` 的自证注释。**实现忠实于该口径，但严格意义上「数字规则无独立 spec 文档出处」**——据实登记，不编造。

- **[忠实·确认] NAV-1「返回栈双按」根因＝nav 布尔只认 true/false**
  `PlayerBackPlan.playerRoute` 用 `append("?fromDetail=").append(fromDetail)`（Kotlin Boolean→"true"/"false" 字面量，`PlayerBackPlan.kt:37`），`decide` 依 `fromDetail` 选 `Pop`/`OpenDetail`（`PlayerBackPlan.kt:48-49`），`AppNav` 两处进播放器共用此出口（首页续播 `fromDetail=false` `AppNav.kt:31`、详情播放 `fromDetail=true` `AppNav.kt:75`）。与 RELEASES ①「`fromDetail=1` 被 `BoolType` 拒收→异常被吞→defaultValue 静默生效→多压一格详情」根因一致。`PlayerBackPlanTest.kt` 存在。**忠实**。（详情→首页单次返回由 `AppNav.kt:79/112` 的 `popBackStack("home", false)` 承接。）

- **[忠实·确认] ③ DEF-Q2A 焦点恢复逃逸分支**
  `HomeFocusRestore.decide` 六出口 Landed/Yielded/KeyCleared/CardGone/NeverComposed/Retry、`NEVER_COMPOSED_STREAK=2`（`HomeFocusRestore.kt:31-48`），`HomeScreen.kt:366-413` 接线并按出口打独立日志；`HomeFocusRestoreTest.kt` 7 条覆盖 r4（CardGone）/r5（NeverComposed）首轮不认输等，实跑绿。与 RELEASES ③ 相符。**忠实**。（RELEASES 亦记「NeverComposed 设备侧未覆盖」——属设备取证台账，非代码问题。）

- **[忠实·确认] Q3 横向栏按【下】落到下一栏 / Q4 回顶按钮补【左】出口 / Q5 设置按钮随页滚动**
  Q3：`HomeRailFocus.landing` 按前缀选下一栏、算 `scrollToItem` 与落点键（`HomeRailFocus.kt:34-65`），`railDownMod` 接管 DirectionDown、算不出落点返回 false 交回默认（`HomeScreen.kt:491-504`）、`landOnRail` 首轮不滚二轮补滚+事件判落地（`HomeScreen.kt:459-486`）；`HomeRailFocusTest.kt` 实跑绿。**忠实**。
  Q4：`BackToTopButton` 的 `onPreviewKeyEvent` 处理 DirectionLeft→`focusKeyToRowIndex`→`rowEscapeRequesters[rowIndex]`，取不到（行已回收）先 `scrollToItem` 再二次请求、二次仍失败即放弃不吞键（`HomeScreen.kt:749-780`）；`focusKeyToRowIndex`（`HomeGrid.kt:75-81`）+ `HomeGridTest.kt:134-158` 覆盖。**忠实**。
  Q5：`SettingsChip` 移入 `item(key="title")` 的 Row 内随页滚（`HomeScreen.kt:564-586、786-806`），并按注释删除原轮播→设置的显式 `up` 边（`HomeScreen.kt:153-154`），避免解析到未挂载 requester 崩溃（BUG-3 类）。**忠实**。

- **[说明·范围外未取证] ②CW-1/HIST-4 半作废、④DEF-Q2B 轮播补过滤、⑤全部影视栏隐藏补证、⑥ENDW-1、⑦PURGE-17**
  落点在数据层/播放器/content：`WatchProgressRules.kt`（②去掉首页两栏对 finished 屏蔽、排序/保留规则不动，`RELEASES.md:86`）、`LocalRepository` featured 组装（④⑤）、`PlayerScreen` 片尾落 finished（⑥）、`VideoNormalizer`+开机迁移 v21（⑦），**均不在本审 read 全的文件集**。按证据纪律不下结论，仅标「跨域、本审未取全文件」，非遗漏；如需核查请另派数据层/player 审查员（参见 task #399–#401 的 R3 播放器轮）。

- **[说明] 首页不存在 search 模块，任务书假设的 search↔home 耦合不成立**
  `feature/` 目录实测仅 `detail/home/player/settings`（无 `search/`），`feature/home/` 内 grep `search` 零命中，`AppNav` 无 search 路由。首页返回栈只与 detail/player 牵连（经 `navController.popBackStack("home",false)` 与 VM 层 `lastFocusedKey/resumeFocusDone`）。故 detail/search 与首页的耦合，本轮实际只有 detail/player 一条，已在上 NAV-1/②段覆盖。

---

## 计数与建议处置顺序
- 严重 0；建议 5（S1–S5，其中 S3/S4 附「设备侧未取证，仅静态推断」）；规格 8 条（4 忠实确认 + 1 遗漏 + 1 出处说明 + 1 范围外 + 1 无 search 说明）。
- 建议优先：先补 **#361 设备轮（版本×机型×轮次×落地数）并提交**（唯一完成判据缺口），再落 S1（键前缀收单常量）、S3（回顶焦点校验/注释）。S2/S4/S5 可与后续顺带处理。
