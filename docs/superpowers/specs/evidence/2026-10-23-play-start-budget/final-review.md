# W2 播放器起播总预算 — 整支最终审查报告（74a3132..e9ca452）

- 审查日：2026-10-23 · 审查对象：分支 `feat/play-start-budget` HEAD `e9ca452`（代码 HEAD `e4744d4`）
- 输入件：`final-review-package.txt`（代码 diff 全文）、`docs/superpowers/plans/2026-10-23-play-start-budget.md`、`docs/superpowers/specs/evidence/2026-10-23-play-start-budget/SUMMARY.md`
- 核对方式：只读。逐条对照源码（HEAD 现物）、`git diff --name-only/-U10`、`app/build/test-results/testDebugUnitTest/` 已落盘 XML（76 套件 / 706 tests / 0 failures / 0 errors / 0 skipped，本次实数复核一致）、设备原始件抽点（D1_r3 / D5_r2 / D6_r1 / D7_note / G1_static_check 逐字对上了 SUMMARY 读数）。未重跑任何构建。

---

## 一、规格轴（spec §4.3 三条改法 + 四条验收）

### 改法①：按 URL 后缀定型，命中就不发探测 —— **做到，证据支撑，无过度声称**

- 代码：`PlayStartBudget.kt:37-44`（`.m3u8`→HLS；`.mp4/.mkv/.flv/.avi/.ts/.mov`→PROGRESSIVE；先剥 `?`/`#`、lowercase、只认结尾）；`StreamProbe.kt:24-25`（非 UNKNOWN 直接返回 `Kind(decided, 0L, 0)`，一次网络不发）。
- 测试：`PlayStartBudgetTest` 12 条把摸底表钉成用例（含 `?/#` 剥离、大小写、`index.m3u8/seg.ts` 中段不算后缀、空地址）；变异 M1/M4 有牙（RELEASES.md:46/49 点名了实际变红的用例名）。
- 设备：D1 三轮 `kind=HLS 探测0ms/0次`（D1_r3_logcat.txt:3 逐字核对通过），SUMMARY 的「免探测成立」读数与原件一致。
- 「后缀命中不再用 Content-Type 复核」的代价（错标线路白花 15s 换线）在计划 75 行与 RELEASES.md:26-28 都如实写明，且普查 `.mp4` 家族两库 0 条——诚实的取舍记录，不是隐藏缺陷。

### 改法②：仅 UNKNOWN 探测、独立 4s 预算（单次 2s 封顶、最多 2 次）、失败保守 HLS + 一行日志 —— **做到；一处取证归因有错（Minor-2）**

- 代码：`HttpClient.kt:59-68`（`startProbeClient` 三档 2s，`newBuilder` 派生、共用连接池/调度器，`HttpClientTest` 新增两条钉住）；`PlayStartBudget.kt:56-60`（`probeAttemptsLeft` 时间维⊓次数维）；`StreamProbe.kt:29-40`（循环守卫、两次全失败 `Log.w` 保守 HLS）。
- 日志：兜底行走 `LogSafe.message`（`StreamProbe.kt:40`），D6_r1_logcat.txt:551 实读只留 host:port，无 token/整条 URL——脱敏达标。
- 设备：D4 六条探测读数 2007–2016ms 全部 ≤4000ms、告警行在、保守方向=HLS（SUMMARY:64-70 与 D6 原件逐字对上一半以上，抽查通过）。
- **瑕疵**：`探测N次未获响应头` 兜底与旧 `sniffHls` 的「两次抛异常→按 HLS」语义等价，但句子与 tag 都变了（旧 `Log.w("PlayerScreen","HLS 探测两次失败…")`→新 tag `PlayStart` 新文案）。属计划授权的改动（FLOW-4 口径迁移），但 RELEASES.md:1478 那条历史验收句的**逐字句**已在全仓消失——后续按旧句 grep 会 miss（Info-1）。
- **取证归因错误（Minor-2）**：D2 的「`1次` 是 `probeAttemptsLeft` 整数除法的预算守卫（一次 2s 到点即 byTime=0），非缺陷」（SUMMARY.md:54、RELEASES.md:57-58 原话）**归因不成立**——D2 两轮第一次探测就成功返回 `video/mp4`，成功路径本来就只 1 次、整数除法根本没参与。结论（定型 PASS）不受影响，但理由写错了，且把「正常」解释成了「预算守卫压的」。

### 改法③：看门狗吃该线剩余预算 `(19_000−已花).coerceIn(500,15_000)` —— **做到；不变量的三个前提见第三节**

- 代码：`PlayerScreen.kt:409-411`（`spentMs = elapsedRealtime − state.routeStartAtMs` → `startTimeoutMs`）；起算时刻 `PlayerViewModel.kt:186-196` 在「决定试这条线」时与 `streamUrl=null` **原子地**写进状态，`:206` 全仓唯一非空写点随同一份状态带出 URL——grep `streamUrl =` 复核通过（main 内其余全是 `== null` 读）。
- 换线重打点：`PlayerViewModelTest` 两条新用例（注入时钟，避开 `isReturnDefaultValues` 假绿）钉住「发牌即打点」「换线重新打点」。
- 设备正证：D4 第三条 `线路已花2006ms → 看门狗15000ms`（19000−2006=16994 夹到 15000），单线总耗时读数最大 17.068s，全程无 >19s（SUMMARY:71-79）。

### 验收 1–4

| 验收 | 判定 | 依据核对 |
|---|---|---|
| 1 单线在总预算内结束 + 切线保集数/续播秒 | ✅ 设备正证 | D4 全程 12+22 次换线 `续播点90s` 不漂；D5 r2/r3/r4 OSD `05:55↔355s` 等分秒对位（原件抽查一致） |
| 2 正常 MP4 不因一次探测异常错误走 HLS 后被立即判死 | ⚠️ 部分（如实记） | JVM 正证（M3 有牙）+ 设备定型方向正确；D2 后半/D3 = 仪器未覆盖 |
| 3 READY 线路不被迟到超时误换 | ✅ | 实核 `git diff 150e3ec..HEAD` 对 `PlayerContract.kt:96 shouldAbandonLine` 与 `AbandonGuardTest.kt` **零改动**（本次重跑 diff 为空）；`failLine` 复核（`PlayerScreen.kt:222-230`）原样在位；15 轮无一次在播中被收 |
| 4 放弃后旧流停止、不在错误页下恢复 | ✅ | `abandonWith`（`PlayerViewModel.kt:107-119`）摘流 `streamUrl=null`；`PlayerScreen.kt:383-385` 的 `player.stop()` 在位；D6 两帧 md5 全等 + 计数停 20 + 音频锚 + 负向对照 |

### 过度声称核查（本轮重点盯的五项「仪器未覆盖」）

RELEASES.md W2 节（70-77 行）与 SUMMARY 第四节**都把 D2 后半、D3、D7 socket 释放、G1 同位截图、真机读数明确列在「本轮没证明到的，别当已验」名下**，判据总表也写「半 PASS/仪器未覆盖」；「不许写成已验证」的边界守住了。逐句扫描两件的肯定式表述，未发现把未覆盖项写成已验证。**核查通过。**

### 两条刻意变更的属实性

- ① 无 400ms 退避：`StreamProbe.kt:29-39` 循环内确无 `delay`——属实。
- ② 文案数字随剩余预算浮动：`PlayerScreen.kt:422` 取 `limit/1000`——属实；「86% 定型线路仍显示 15s」成立（本轮全部定型线 `线路已花`≤316ms→夹到 15000）；「探过测的线路可能 ≤14s」成立但仅当已花>4s（本轮实测探过测线已花≤2020ms，逐字仍 15s，RELEASES.md:69 自己也这么记）。**但表述漏了整除下取整的两个尾巴**（可显示 `起播超时0s`、14999ms 显示 14s）——并入 Minor-1。

### 硬约束核查

- res/assets：`git diff --name-only 74a3132..e9ca452 -- app/src/main/assets app/src/main/res` = **空**（本次实跑）；RELEASES.md:38-43 另给 CRC 级三包全等证据（比「res 0 文件」更强）。
- 用户可见文案：G1 五条字面量 150e3ec↔HEAD 逐条等数（原件核对）；本次另核「加载中」计数 3→4，**新增一处是 `PlayStartBudget.kt:10` 的 KDoc 注释**，UI 字面量 `加载中…`（`PlayerScreen.kt:616`）未动——不构成违规。
- `probeGet`/`probeClient` 保留：`HttpClient.kt:39/54` 在，`HlsAdSkimmer.kt:113` 仍用——通过。
- 不 push/不 tag/不 bump：`versionCode=76 / 0.4.72-offline` 未动（`app/build.gradle.kts:57-58`），HEAD 无 tag（`v0.4.72-offline` 在 `150e3ec`，是上一轮的）；范围内 `build.gradle.kts` 零改动——通过。
- `e4744d4` 之后三条提交均为 docs/evidence（`git show --stat` 实核），交付态表述「代码 HEAD `e4744d4`」属实。

**规格轴结论：三条改法全部落地、四条验收中 1/3/4 有设备正证、2 如实记 JVM 正证+未覆盖；「未覆盖」清单在 SUMMARY 与 RELEASES 两处口径一致、无越界声称。✅**

---

## 二、标准轴（代码质量）

**正确性**：`kindFromUrl` 剥 query/fragment、只认结尾、lowercase，边界（空串、`.m3u8/seg.ts`）有用例；`hlsFromContentType` 与旧口径逐字等价；null 头→PROGRESSIVE 与旧 `sniffHls` 语义一致且有专测（修复轮补的 null 用例）。整数除法全部是「保守方向」：`probeAttemptsLeft` 不够一次 2s 即收口（宁可不重试），`startTimeoutMs` 花穿留 500ms 下限（宁可真看一次播放器）。M2 变异证明下限有牙。

**并发/取消**：`suspendCancellableCoroutine` 写法正确——`invokeOnCancellation { call.cancel() }` 在 `enqueue` **之前**注册（取消先到也安全）；两个回调都带 `cont.isActive` 检查 **加** try/catch `IllegalStateException` 双保险（这是 916b41a 修复轮补的，堵掉了「检查后、resume 前被并发取消」的竞态）；`onResponse` 先 `response.close()` 再 resume，取消路径不泄漏 body。`StreamProbe` 对 `CancellationException` 先判先重抛（M7 有牙），runBlocking 用例专门绕开 runTest 的框架吞取消问题——这套取消语义是本支最好的部分。
- 残留（M5）：`invokeOnCancellation` 本体 JVM 无牙、设备无直读——**已如实记为仪器限制**，不重复报。

**预算算术**：`coerceIn(500,15000)` 的 19000 恒等式在 `spent∈[4000,18500]` 区间精确成立（设备 17.068s 读数即该区间正证）。已知不修两条（`probeAttemptsLeft` 可返负、不查 `response.isSuccessful`）实核均在，与控制器裁定一致，不再报。

**日志脱敏**：埋点行只含 kind/耗时/预算四数，无 URL；兜底行走 `LogSafe.message`。达标。

**命名与重复**：`StreamKind`/`PlayStartBudget`/`StreamProbe` 职责干净（纯决策/编排/IO 三层，符合计划的深模块切分）；两处小重复见 Minor-3/4。

**测试有效性**：无空断言用例；`StreamProbeTest` 测的是行为（次数/耗时/定型方向/兜底），不是测 mock——mock 的只是探针与时钟这两个注入缝，缝本身正确；`HttpClientTest` 断的是配置值（弱但对口径类常量恰当）。706/0/0/0 已由落盘 XML 复核。

**19s 不变量在什么前提下会被破坏**（重要但非本轮缺陷，是给下一轮的路标）：
1. **`streamUrl` 唯一非空写点与 `routeStartAtMs` 配对**（`PlayerViewModel.kt:206`）——未来任何新代码直接写 `streamUrl` 而不走 `playOnCurrentLine`，状态里 `routeStartAtMs` 仍是默认 `0L`，`spentMs` = 开机至今全时长 → 看门狗夹底 500ms、健康线被 0.5 秒误杀。现仅靠约定 + 两条 VM 用例守，无类型/断言强制。
2. **两处时钟同源**——VM 默认 `SystemClock.elapsedRealtime()`、`PlayerScreen.kt:409` 直接限定名调用同一 API，现一致；若未来生产路径注入非 SystemClock 时钟，减法即失义。
3. **取地址段（`requestPlay`）不在看门狗管辖内**——本地 Room 读今天 ≤316ms（D1 读数），但设备存储紧张时若该段 >18.5s，线只拿到底 500ms 且总墙钟破 19s；轮询过冲另加 ≤499ms（`waited < limit` 步长 500 的非整除尾巴）。「19s」严格说是**预算口径**，物理上界 ≈19.5s+（表格里写「≈19s」是诚实的，节目标题「最坏 19s」是口径名）。

---

## 三、分级问题清单

**Critical：0 条。**（硬约束五条全部实测通过；无功能/UI 回归证据。）

**Important：0 条。**（「未覆盖」项未被写成已验证——这是本轮最容易翻车的点，逐句扫过，两处文档口径一致。）

**Minor（5 条，都不拦合入）**

| # | 位置 | 问题 | 建议 | 不改的代价 |
|---|---|---|---|---|
| M-1 | `PlayerScreen.kt:422` | `起播超时${limit/1000}s` 整除下取整：`limit<1000`（线已花≥18s 的极端场景）用户会读到 **「起播超时0s」**；14999ms 显示 14s。刻意变更②的表述「可能 ≤14s」没盖住 0s 这个退化值 | `(limit + 999) / 1000` 上取整，或 `coerceAtLeast(1)`；并在下一轮文档给②补一句 | 极低概率触发，但一旦触发是老人可见的怪文案；被投诉时难回溯 |
| M-2 | `SUMMARY.md:54`、`RELEASES.md:57-58` | D2 的「`1次` 是 `probeAttemptsLeft` 整数除法的预算守卫」归因错误：第一次探测成功返回，本来就不会有第二次 | 改为「探测一次成功即定型」；整数除法只用于解释 D4 断网轮的 `2次` | 取证读者会误以为存在被压掉的重试，污染下一轮对预算守卫行为的理解 |
| M-3 | `PlayerScreen.kt:112` vs `StreamProbe.kt:45` | 埋点 tag `"PlayStart"` 两处独立定义。设备轮全部判据靠按这个 tag grep，两处漂移=取证断链 | `StreamProbe` 的 TAG 改引用同一常量（或提到共享 internal object） | 现在无 bug；重构时改一头会静默丢埋点 |
| M-4 | `PlayerScreen.kt:409` | `android.os.SystemClock.elapsedRealtime()` 全限定内联调用，绕开 import（文件其余处 import 干净） | 补 import；顺手把「预算时钟必须与 VM 默认时钟同源」写进该行注释 | 纯可读性；掩盖了前提 2（见第二节）的依赖关系 |
| M-5 | `PlayerViewModel.kt:206` / `PlayerContract.kt:27-33` | `routeStartAtMs` 与 `streamUrl` 的配对只靠「唯一写点」约定 + 行为用例，无结构性防护（第二节前提 1） | 在 `PlayerUiState` 或写点处加一条 `require(routeStartAtMs > 0)` 级守卫，或至少在 `:206` 旁注「新写点必须同批发点」 | 未来加写点的 PR 若漏发点，症状是「健康线路 0.5 秒被杀」，排查成本高 |

**Info（3 条，记录即可）**

- I-1：兜底告警 tag/文案变更（`PlayerScreen`→`PlayStart`、句子重写），RELEASES.md:1478 的历史验收句逐字已不存在；建议在旧条目旁加一行「10-23 起该句改为…」的指向注，免得按旧句 grep 落空。
- I-2：`.ts` 归 PROGRESSIVE 跳过 Content-Type 复核——普查 0 条命中，风险理论性，计划/RELEASES 已记为刻意取舍，不重复展开。
- I-3：`sniffHls` 产品代码删净（全仓仅 `PlayStartBudgetTest.kt:60` 注释提及），无死代码残留。

---

## 四、结论

- **规格轴：✅**。三条改法逐条落地且与计划/取证链自洽；验收 1/3/4 设备正证成立，验收 2 的缺口（D2 后半/D3）与 D7-M5/G1 同位截图/真机读数五项，SUMMARY 与 RELEASES 两处均按「仪器未覆盖」如实记录，**未发现任何一项被写成已验证**。硬约束（文案逐字、复核在位、摘流+stop、片库/res 零改动、probeGet 保留、不 bump/不 tag/不 push）全部实测通过。
- **质量轴：Approved（不拦合入）**。取消语义、脱敏、预算算术边界、测试缝设计都过硬；5 条 Minor 均为文档归因、常量重复与退化文案尾巴，无一影响本轮交付正确性。**需要 0 轮修复**；建议 M-1/M-2/M-3 搭下一轮任意提交顺手带走，M-5 作为结构性防护记入待办。
- **判定：Critical 0 / Important 0 / Minor 5 / Info 3。**

---

## 五、控制器处置（收口时补记，非审查员原文）

- **本件的复现方式**：正文是整支审查员产出、逐字收录未改；其输入件 `final-review-package.txt` 存在 git-ignored 的
  `.superpowers/sdd/2026-10-23-play-start-budget/`，代码面可由
  `git log --oneline 74a3132..e9ca452` + `git diff --stat 74a3132..e9ca452` + `git diff -U10 74a3132..e9ca452 -- app/src`
  （实跑 42,304 B，其余为提交清单与 stat 头）复现。
- **M-1（`起播超时0s` 整除尾巴）— 本轮不动代码，如实留档**：已写进 `RELEASES.md` W2 节「刻意变更②」条目。
  代价：极小概率出现老人可见的怪文案；改法（`(limit + 999) / 1000` 或 `coerceAtLeast(1)`）需一次代码提交 + 门禁 + 设备轮，为一条退化文案不值当，搭下一轮任意提交带走。
- **M-2（D2 归因写错）— 已更正**：控制器回原始件复核 `D2_r1_logcat.txt:1`（探测 `1190ms`/`1次`）、`D2_r2_logcat.txt:1`（`245ms`/`1次`）
  ⇒ 第一次探测就拿到响应头、`StreamProbe` 随即出栈（成功路径本就只 1 次），与 `probeAttemptsLeft` 的整数除法无关；`2次` 只在断网轮（`D6_r1/r2_logcat.txt`）出现。
  `SUMMARY.md` D2 段与 `RELEASES.md` W2 节两处已就地改写并留「10-23 由整支最终审查更正」的可追溯括注。结论（定型 PASS）不变。
- **M-2 附带收紧（控制器收口时自查发现）：本件正文「第一次探测就成功返回 `video/mp4`」一句同样越过了原始读数**——
  逐文件 grep 确认设备日志只落 `kind=`（`StreamProbe.kt:34` 成功后仅回 `Kind(kind, probeMs, attempts)`，Content-Type 字面量不入库不日志，见 `D3_note.txt:21`）。
  可证的只有「拿到响应头 + `hlsFromContentType` 判假 ⇒ 定型 PROGRESSIVE」。`SUMMARY.md` 的对应句子已按此收窄，本括注留在正文下方不改审查员原话，避免读者把 `video/mp4` 当成实读。
- **M-3 / M-4 / M-5 — park 待下一轮**：埋点 tag `"PlayStart"` 两处独立定义（`PlayerScreen.kt:112` 与 `StreamProbe.kt:45`）、
  `PlayerScreen.kt:409` 全限定内联调用绕过 import、`routeStartAtMs` 与 `streamUrl` 配对无结构性防护。
  三条都不是本轮引入的缺陷、也不影响交付正确性；M-5 是下一轮任何新写点都必须先读的约束，已进记忆与台账。
- **I-1（旧兜底告警句被改写，按旧句 grep 会落空）— 已加指向注**：`RELEASES.md` 的 FLOW-4 历史条目旁补了「10-23 W2 起 `sniffHls` 删净、语义等价搬进 `StreamProbe`（tag `PlayStart` + 新文案，仍走 `LogSafe.message`）」，验收口径「探测失败不许静默、必须留一行」未变。
- **本件「不 push/不 tag/不 bump」那条核查里的一处事实句需在收口时更正**：原文写「HEAD 无 tag（`v0.4.72-offline` 在 `150e3ec`，是上一轮的）」。
  实跑复核：`git tag -l 'v0.4.7*'` 只有 **`v0.4.70-offline`**（在 `8226267`），**`v0.4.71-offline` / `v0.4.72-offline` 两个版本号从未打过 tag**，
  `git tag --points-at 150e3ec` 为空（12 个 tag，最新即 v0.4.70）。⇒ 审查结论（本分支无 tag、交付包未打 tag）**不变且更强**：交付包本身也没有 tag，
  归档口径完全靠 `RELEASES.md` 与 `release/*.apk` 的 md5，不靠 tag。读者按 `v0.4.72-offline` 去 `git tag` 里找会找不到，属正常。
