# R3 播放器模块双轴审查报告

- 基线：git master HEAD `351b332`（与审计任务声明一致）
- 范围：`app/src/main/java/com/redtv/tv/feature/player/**`（PlayerScreen.kt 753 行 / PlayerViewModel.kt 194 行 / PlayerContract.kt / PlayerBackPlan.kt）＋相关 core（HlsAdSkimmer、LineSpeedTester、WatchProgressRules、PlaybackGate、LocalRepository 播放段、Daos 进度段、HttpClient 探针、Theme、AppNav Q1 接线）＋对应 JVM 测试
- 方式：逐文件全量通读；Media3 行为用 gradle 缓存 sources jar 反证；所有 file:line 均实读核对。只读审计，未改任何仓库文件。

## 一、标准轴发现（仓库规范 + Fowler 异味基线）

### 1. [严重] 广告跳过轮询无任何播放状态守卫，暂停期间照样 seekTo（已知问题核实并深化）
- 证据：`PlayerScreen.kt:414-426` — `LaunchedEffect(Unit)` 内 500ms 轮询，`val pos = player.currentPosition.coerceAtLeast(0L)`（417）命中广告窗即 `player.seekTo(win.last + 200)`（418-419）。整段没有 `player.isPlaying` / `userPaused`（156）/ `errorMessage` / `playbackState` 任何一项守卫。
- 深化点（均为静态推断，设备侧未取证）：
  1. 用户主动暂停（`userPaused=true`，192）且暂停点落进广告窗时，画面每被跳到窗尾——违背仓库口径「播放器一切跳转动机只能是用户或线路健康」；FIN-1 专门把「已暂停」收归用户主动语义（`RELEASES.md:891-893`），这条轮询却仍在暂停态驱动播放器。
  2. `seekTo` 异步生效，Media3 位置回写在缓冲/切源瞬间可能滞后——位置仍留在广告窗时每 500ms 重复 seekTo＋重复 `Log` 行（420 附近），无幂等标记（不像 `HlsAdSkimmer` 侧有窗表去重）。
  3. 该 `LaunchedEffect(Unit)` 永不停止：错误页（`errorMessage != null`）期间 `adWindows` 已在换流时清空（405），所以此处是"侥幸无害"而非"有守卫"；将来任何在错误态仍残留窗表的改动都会直接踩雷。
  4. 一个协程 fused 三职责（广告跳过＋positionMs 刷新 422＋durationMs 刷新），键为 `Unit` 永不重启——与仓库"纯函数抽取+可测"惯例（`SkipAccumulator`、`shouldAbandonLine`）相反，这段核心行为完全无 JVM 测试。
- 建议：轮询体内加 `if (!player.isPlaying) return@…`（或改监听 `onIsPlayingChanged`），并给每次跳窗加一次性标记防重播。

### 2. [严重] 错误页/加载页上第一键【返回】空转（两段式 BACK 的偏差）
- 证据：`PlayerScreen.kt:244-246` `BackHandler { if (controlsVisible) controlsVisible = false else onBack() }`；`controlsVisible` 初值 true（151）。而 OSD 渲染守卫是 `controlsVisible && state.streamUrl != null && state.errorMessage == null`（543）。
- 后果（静态推断，设备侧未取证）：错误页（711 起）、下架页（681 起）、加载中（714 起）根本没有可见控制层，第一键【返回】只是把不可见的 `controlsVisible` 置 false——画面毫无反应，用户要盲按两次才能退出。对"老人用遥控器"的目标用户是明显的失联键。
- 建议：守卫与 BACK 判定共用同一条件（OSD 不可见时直接 `onBack()`）。

### 3. [建议] sniffHls 串行探测不计入 15 秒起播看门狗，首线判死最坏约 39 秒
- 证据：`PlayerScreen.kt:373-377` 起播 effect 先 `withContext(Dispatchers.IO) { sniffHls(url) }` 再 `player.prepare()`（392）；15 秒看门狗循环在 394-400（`START_TIMEOUT_MS`=15_000，94）。`sniffHls`（738-752）两次尝试，`HttpClient.probeClient` callTimeout 12 秒（`HttpClient.kt:33-37,48`）＋400ms 重试间隔——嗅探最坏 ≈24.4 秒，全部不计 watchdog。
- 对照规格：`RELEASES.md:1181` 口径"播放器报错或 15 秒看门狗超时即切下一条线路"；半死 CDN 上实际首线判死可达 ~39 秒，用户面对无提示黑屏。
- 既有台账：PEND3（工单 #87「sniffHls 串行探测优化（未批未动项）」、#119 FLOW-4）——本条不重复要账，只补"探测耗时不计看门狗"这一新量化事实。

### 4. [建议] 卡顿看门狗取续播点未夹 TIME_UNSET，可能污染"失败位置"
- 证据：`PlayerScreen.kt:343` `failLine(reason, (player.currentPosition / 1000).toInt())` 无 `coerceAtLeast(0L)`；同文件其余四处读 `currentPosition/duration` 都夹了（228-229、299、312、417、422），且 312 行注释自己确认"报错后 currentPosition 可能是 TIME_UNSET（负数极大值）"。
- 后果（概率低，静态推断）：负/乱码 `resumeSec` 写入状态（`PlayerViewModel.kt:107`）后，`state.resumeSec > 0` 守卫（387）跳过续播定位 → 换线/重试从头播，违背 FLOW-9「重试要保留失败位置」口径。补一行夹取即可对齐其余四处。

### 5. [建议] 错误页「重试」BigButton 的 onClick 是死路径，且与按键路径重复实现
- 证据：根 Box `onPreviewKeyEvent` 先于子节点消费 `DirectionCenter/Spacebar`（511-527，preview 事件父先），命中即 `togglePlay()` → 错误分支 `viewModel.play(state.episodeIndex, state.resumeSec)`（188-190）；`BigButton(text = "重试", onClick = { viewModel.play(state.episodeIndex, state.resumeSec) })`（711）在电视上永远轮不到自己的 onClick（焦点持留在根 Box，248 处只对根 requestFocus）。
- 功能等价（两条路径同一动作），属"重复代码＋不可达分支"异味；设备侧未取证，按键分发顺序为 Compose 确定语义。

### 6. [建议] PlayerViewModel.init 静默吞掉非下架类 getDetail 失败
- 证据：`PlayerViewModel.kt:49-71` — 只处理 `VideoGoneException`（50-56）；其它异常既不进 `onSuccess` 也无提示，直接 `play(...)`（71）。此时 `lines` 为空列表，`switchToNextLine` 候选为空（155-159）→ 首条线路一旦失败即"所有线路都无法播放"错误页，连一次自动换源的机会都没有，标题也空。
- 建议：失败至少置一条可见 notice/errorMessage，口径上与 `ErrorClassifier` 一致。

### 7. [建议] 跨集失败线路清零 + 线路快照不重排：同一死线每集重烧一次看门狗
- 证据：`play()` 每次切集 `failedLines.clear()`（`PlayerViewModel.kt:76-79`，注释声明是刻意"再给一次机会"）；`lines` 只在 init 的 getDetail 里取一次（62-68），`reportLineFail` 降权（153）落库但本会话不重取——死线在列表里仍居原位，下一集自动换源还会先撞它，再烧 15 秒起播超时（`PlayerScreen.kt:394-400`）。
- 属设计权衡，非违约；若要做，换集时按本地 `failedLines` 把该线沉底即可，不必重新 getDetail。

### 8. [建议] 生产 DAO 暴露绕过单调守卫的 `upsert`，实际仅测试在用
- 证据：`Daos.kt:396-397` `@Insert(REPLACE) suspend fun upsert(...)`；main 源码无任何调用（全仓 grep 仅 androidTest 使用）。生产进度写路径唯一收口在 `reportMonotonic`（400-445，`bumpMonotonic` 的 `WHERE update_time <= :updateTime` 即 FLOW-7 守卫，KDoc 完整）——守卫本身核验无缺口。
- 风险：后来者误用 `upsert` 即绕开 FLOW-7。建议挪进测试 fixture 或加 KDoc 限定"仅测试可用"。

### 9. [建议] PlayerScreen 巨型 composable：753 行、13 个 effect、双轨状态获取
- 证据：常量 76-113、状态约 15 个、`LaunchedEffect/DisposableEffect` 13 处集中在单一无 Preview 测试的函数（414 见 #1）。仓库已有"把可测逻辑抽成纯函数"的成熟惯例（`SkipAccumulator`、`AbandonGuard`、`PlayerBackPlan`、`WatchProgressRules` 均被抽出并各有测试），广告跳轮询/两段 BACK 落点/看门狗计时这三块是仅剩的未抽段。
- 另有小卫生项：`sniffHls` 用全限定 `android.util.Log.w("PlayerScreen", …)`（751）而文件已 import Log 且约定用 `STALL_TAG` 常量（113）。

### 已核实、不列为发现（证据纪律）
- **release 后 removeListener**：从 gradle 缓存 sources jar 实证——`ExoPlayerImpl.release()`（约 1028-1050）后 `removeListener` 不抛（release 里已 `setThrowsWhenUsingWrongThread(false)`）、`ListenerSet` 的 CopyOnWriteArrayList 不被 release 清空、remove 仍生效；`DisposableEffect` 按声明序 dispose（277 release → 285 removeListener），**不泄漏、不崩，非缺陷**。
- **reportScope 独立不随 viewModelScope 取消**：`PlayerViewModel.kt:42-44` 注释已声明刻意（最后一报不丢），已裁定项，按要求不再报。
- **错误/下架页不透明底**：`Theme.kt:16` `Bg = Color(0xFF150E0C)` 全不透明；两页整页铺 `colorScheme.background`（683-686/692-694）✓。
- **提示不压正常画面**：判死前 `shouldAbandonLine(READY, isPlaying)` 复核（213）、终态摘流（`PlayerViewModel.kt:159-174`）＋ `player.stop()`（368-370）、opaque 错误页在 Box 后声明盖住 notice/气泡（665 < 690）✓。
- **进度单调守卫全覆盖**：生产唯一写路径 `reportMonotonic`，时间戳在上报时刻取（`LocalRepository.kt:370-377` 注释＋实现）✓；「播满 30s 顺带改片库」走 `STABLE_PLAY_SEC=30` 且 `player.isPlaying` 门（104、495-503，卡顿即清零）✓；重试保留失败位置主路径成立（106-108、189）✓；「已暂停」只由 `userPaused` 决定（154-156、192-195、390、600）✓；片尾提示 3 秒退回＋任意键截胡（91、477-483、511-516）✓；换线/换集泄漏面复查无实例级泄漏（player 随入口 dispose 释放，PlayerView detach 自释放）。

## 二、规格轴发现（对照 RELEASES.md 与 docs/ 核查忠实度）

> docs/ 下无任何播放器专项 spec/plan（仅 route-d-library-backup 与 mod1/bug2/src5/collect-window 计划）；播放器条目的规格出处＝`RELEASES.md` ＋工单台账。凡引用处均已给行号。

| 条目 | 出处 | 判定 |
|---|---|---|
| AD-SKIP 中插广告 | `RELEASES.md:1183`（四道时长阈值） | **忠实**：`HlsAdSkimmer.kt:20-27` AD_MIN_MS/AD_MAX_MS/ISOLATION_MS/EDGE_RATIO 与 99-102 逐条对应，36 行「宁可不跳，不可乱跳」异常全回空表 ✓；唯一缺口在消费端轮询守卫 → 已列标准轴 #1 |
| SKIP-MERGE 连按合并 | `RELEASES.md:1187`（0.3s 窗口、落点记首拍、抵消不落地） | **忠实**：`PlayerScreen.kt:79` SKIP_MERGE_MS=300、`SkipAccumulator`（204 peekAt/440 commitAt）；`SkipAccumulatorTest` 在测 ✓ |
| SKIP-UX2 分+秒气泡 | `RELEASES.md:1192` | **忠实**：气泡文案分+秒、`FLASH_MIN_MS=600/FLASH_MAX_MS=2500`（82-85、449-459），`pendingSeekMs` 同步进度条落点 ✓ |
| ERR-OVERLAY | `RELEASES.md:1189-1190` | **忠实**（判死复核/摘流/停机/不透明底全部核见标准轴"已核实"清单）；无遗漏判据 |
| FIN-1 片尾不误显已暂停 | `RELEASES.md:887-908` | **忠实**：`userPaused` 显式化（891-893 所述修法已落）、末帧 OSD 无「已暂停」（600 条件）、`DOWN` 末集回执「已经是最后一集」（523）、任何 KeyDown 截胡收场（514）✓ |
| ENDW-1 片尾即写 finished | `RELEASES.md:95` | **忠实**：仅末集 ENDED 调 `endOfSeriesPoint`（`PlayerScreen.kt:294-300`），duration 未知回 0 → 规则返 null 不写；`SeriesEndProgressTest` 存在（core/data 侧）✓ |
| HIST-4 末集 85% | `RELEASES.md:86` | **忠实**：`WatchProgressRules.kt:15-36` FINISHED_RATIO_PERCENT=85，复用 isFinished；CW-1 作废的"屏蔽"一半确已从首页两栏移除，播放器侧无涉 |
| BACK-1 可见返回 | `RELEASES.md:561`（播放器按裁定不加） | **忠实**：PlayerScreen 无返回按钮，两段式 BACK 自持；但错误页空转一键是对其"第一键收 OSD"语义的偏离 → 标准轴 #2 |
| Q1 播放器返回改跳详情 | `RELEASES.md:90`（NAV-1 行） | **忠实**：`PlayerBackPlan.decide` 纯函数单出口，`AppNav.kt:31/75/101-107` 两处 navigate 同走 decide；`PlayerBackPlanTest` 在测 ✓。FIN-1「退回进入前的那一屏」与 Q1「改跳详情页」的措辞差属后案覆盖前案的裁定演进，非缺陷 |
| SPEED-1 测速选优 / L1 记住线路 | `RELEASES.md:717`、`1273` | **忠实**：`PlayerViewModel.kt:59-61` 显式选线 > `resumeLineKey` > 排序首条；测速只写 weight（LineSpeedTester→DAO），不抢选中 ✓ |
| 首报 5 秒留痕 | `RELEASES.md:1104` | **基本忠实**：`FIRST_REPORT_MS=5000`（107、485-493）；小缺口——5 秒到点若正在缓冲，`player.isPlaying` 门（489）跳过该报，下一条要再等 15 秒，弱线（实测首帧 8-24s）上"留痕"可能推迟到 ~20 秒。[建议] |

### 遗漏需求 / 判据未实现
1. **[遗漏] FLOW-4 验收判据只存在于工单台账**：#119 题名「sniffHls 异常不再静默按 HLS」——代码是"两次探测失败后 `Log.w` 再默认按 HLS"（`PlayerScreen.kt:746-752`），按"不再静默=要留痕"理解已满足；但 `RELEASES.md`/`docs/` 查无此条（grep "sniffHls/FLOW-4" 零命中）→ **无 spec 出处**，验收语义无法对文档复核。
2. **[遗漏] 看门狗窗口不含嗅探期**：`RELEASES.md:1181` 承诺的"15 秒看门狗超时即换线"未定义探测耗时归属，实现把 sniff 排除在计时外（标准轴 #3）——按承诺字面读属判据未完全实现。
3. **[遗漏] 错误页盲按两次返回**：两段式 BACK 与 BACK-1 的裁定均以"第一键有可见效果"为前提（`RELEASES.md:561`、90 行 r2 取证口径），错误/加载态不满足前提（标准轴 #2）。

### 范围蔓延
- **未发现**。逐项溯源：加大缓冲 30/60s `DefaultLoadControl`（`PlayerScreen.kt:135`）← `RELEASES.md:1182` 卡顿二轮治理；间歇卡顿阈值 10s/120s 窗 25s（97-101）← 1182；`PlayerStall` 埋点 TAG（113）← 1182；下架页 1.5s 自动退（88）← FLOW-17 体系（1190 页描述）；广告窗延迟 2 秒错开首帧解析（403-411 注释）是 AD-SKIP 的保护性衍生。均有出处，无越权功能。

## 三、汇总
- 标准轴：严重 2（#1 广告跳轮询无守卫、#2 错误页返回空转）、建议 7（#3-#9）。
- 规格轴：忠实 11 项、遗漏 3 项（其一为无 spec 出处类）、范围蔓延 0。
- 行为类结论（#1/#2/#4/#5 的触发后果）设备侧未取证，均为静态推断；关键行号与 Media3 语义均已按证据纪律先行核实。
