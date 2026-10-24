# FULLQA-P1 播放器跳读 / 换集 / 气泡 交互轮 — 取证与发现

- **版本**：v0.4.73-offline（versionCode 77，tag `v0.4.73-offline` = `1d801ac`，包 md5 `84c5dad0772336abfc402f579468c8df`，8,184,971 B）
- **机型**：雷电模拟器 192.168.1.52:5555，Android 9（PQ3A.190605.09141434，x86_64，aosp_marlin），6 核
- **轮次**：P1（本包第 1 轮跳读专项；起手包身份 `adb pull` 复认通过，见 `q0_identity.txt`；本轮未换包）
- **在播对象**：《女子军魂》第 1 集 · 共 32 集，进程 pid 11665（11:29 ANR 后 force-stop，11:38 起重启为 pid 14574 跑第二轮）
- **结果**：**落地 15 项 / 判据 16 项**（§2 表 9 项全部落地 + §4.1 表 6 项全部落地 + 首集【上】边界 1 项判为缺陷），另 2 项未覆盖（见 §2 末）；**发现缺陷 2 个**：DEF-QA-ANR-1（根因未定，补测两轮未复现）、DEF-QA-PREV-1（第 1 集按【上】静默 no-op，代码确定）
- **本轮副作用**：播放满 30s 会顺带回写设备片库进度（既有口径），属预期，不算脏写

## 1. 仪器口径更正（本轮最重要的一条方法结论）

**快进气泡不可能用 `uiautomator dump` 抓到**：气泡存活 `FLASH_MIN_MS=600`（播放中；缓冲中最多延到 2500ms，见 [PlayerScreen.kt:473-483](file:///absolute/redtv-tv/app/src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt#L473)），而一次 dump 本身要 1s 以上。前一段用 dump 反复扑气泡得到的一律是"无气泡"，那是**仪器盲区不是功能缺失**。

可用打法（本轮三次命中全靠它）：

```
adb -s <S> shell "input keyevent 22; screencap -p /sdcard/x.png"   # 同一条 shell 里串，键落地即截
adb -s <S> pull /sdcard/x.png C:/tmp/x.png
```

两条附带规矩：
- 截图与按键必须**同一往返**，分开两次 `adb` 调用必定错过 600ms 窗口。
- 屏幕上若有 3 秒系统提示（如「该线路无法播放，已自动切换到线路N」）会和气泡**抢同一顶部区域**（p1f 就是被压住的），要等提示自行消失再补拍。

## 2. 落地判据

| # | 判据 | 结果 | 证据 |
|---|---|---|---|
| 1 | 单击【右】= +15s，气泡文案「快进 15 秒」 | **PASS** | `C:/tmp/p1g_bubble_112334.png`（md5 `c991a0355403`）；同帧进度条 05:57 |
| 2 | 连按攒成一次跳转，气泡给的是**累计跨度** | **PASS** | 5 次【右】→ 气泡「快进 1 分 15 秒」`p1h_skip5x15_112400.png`（`7c99e5a8f61f`） |
| 3 | 进度条同步指向**落点**而非当前播放位 | **PASS** | 判据 1、2 同帧读数（条已领先于播放头） |
| 4 | 快进+快退净值归零 → 「已回到原位」，条不动 | **PASS** | `22 21` → `p1i_cancel_112424.png`（`378b74de22d8`），条停在锚点 08:18 |
| 5 | 分+秒口径覆盖 `skipFlashText` 分支 | **PASS（4/4，第 4 支见 §4）** | 命中 `totalSec==0`「已回到原位」、`m>0&&s>0`「1 分 15 秒」、`m==0`「15 秒」；`s==0`「快进 1 分」在恢复后第二轮补齐 |
| 6 | A1 自动换线：线路判死后自动顶上的下一路 + 提示 3 秒 | **PASS（自然发生，非注入）** | logcat 11:22:59 `PlayerStall: 触发换线: [播放器报错 ERROR_CODE_IO_BAD_HTTP_STATUS] 续播点303s` → 11:23:04 二次 `ERROR_CODE_IO_NETWORK_CONNECTION_FAILED` → 切到线路3；时长随线路变 45:30→44:43→45:15 |
| 7 | AD-SKIP 在交付包上仍生效 | **PASS** | 11:23:07 `HlsAdSkimmer: 本集中插广告 2 段: 357-376s, 1695-1713s`；11:23:34 `跳过中插广告 357-376s` |
| 8 | 画面内嵌广告水印（治不了的那一类）复现 | **记录** | 播放帧内可见「澳门新葡京娱乐城 004477.com…」，属源站烧录，AD-SKIP 按口径不管（既有裁定） |
| 9 | 起播看门狗首报留痕 | **PASS** | 11:23:09 `PlayerStall: 首报5秒未在播：本集暂无进度留痕（判据 isPlaying=false…）`；11:23:36 / 11:24:01 两次缓冲结束计数 |

**第一轮未落地 → 恢复后第二轮的收口情况**

- `s==0 → "N 分"` 气泡分支：**已补**（§4 判据 12）。
- 「气泡一恢复播放就收」的干净正向：**已补**（§4 判据 13，b0/b1/b2 三段；第一轮 `p1k` 被 ANR 弹窗污染不作数）。
- 【上】/【下】换集改「第N集 · 共32集」节点：**已补**（§4 判据 10、11）。
- 「已经是最后一集」边界：**仍未覆盖**，本轮 32 集条目走不到末集 ⇒ 转到 #495 FULLQA-F1 用同一部《女子军魂》第 32 集做。
- SKIP-MERGE 的设备侧负向对照：拆逻辑属改代码，超出本轮批准范围 ⇒ 以 JVM 单测 `SkipAccumulatorTest` 为准（既有 706 全绿套件内）。

## 3. DEF-QA-ANR-1：交付包在连按第 4 次【右】时整机渲染停摆 → 本应用 ANR ×2（根因未定）

**现象**：11:24:41 起连按 4 次【右】后，界面永久停在同一帧，先后弹出两次「简单点没有响应」（本应用 label 就是「简单点」，见 `res/values/strings.xml:3`，不是外来 com.jiandian）。App 进程未死、未崩，但不再处理任何输入，`dumpsys gfxinfo com.redtv.tv` 直接 `Failure while dumping the app`。

**时间线（`p1_logcat_anr.txt`，覆盖 11:01:28–11:26:10）**

| 时刻 | 事件 |
|---|---|
| 11:24:01.780 | 本应用最后一次正常埋点：`PlayerStall: 缓冲结束: 第2次` |
| 11:24:40.350 | `AudioFlinger: BUFFER TIMEOUT: remove(0) from active list` |
| 11:24:41.437 | `input keyevent 22 22 22 22` 进入 `input` 进程（pid 14000） |
| 11:24:41.504–.526 | 前 2 次【右】DOWN/UP 正常注入；11:24:41.516 本应用还活着（`View: requestLayout() improperly called … second layout pass`） |
| **11:24:42.124** | `EmuHWC2: sent 168 syncs in 299s`（雷电主机合成器自报：299 秒只同步了 168 帧 ≈ 0.56fps） |
| 11:24:42.835 | `audio_hw_hal: out_standby / raw_close_output_stream success` |
| 11:24:41.516 之后 | **本应用 pid 11665 再无任何业务日志**，只剩 dump 机制自身输出 |
| 11:25:11.526 | 第 3 次【右】DOWN 才注入进去（比命令晚 **30 秒**），UP 拖到 11:25:20.715 |
| 11:25:00.004 | `RenderThread … avc: denied { ioctl } /dev/fastpipe`（permissive=1，仍放行） |
| 11:25:20.543 | `InputDispatcher: Application is not responding … 9013.8ms since event` |
| 11:25:21.024 | 第一次 ANR trace 开始；java backtrace `terminated: due to timeout`，native backtrace `terminated: due to input`，`libbacktrace: Timed out waiting for signal handler` ⇒ **抓 trace 的机制自己也超时**，落盘的 trace 里没有 RenderThread 栈 |
| 11:25:41.791 | `EmuHWC2: sent 624 syncs in 60s`（主机合成器突然恢复 10fps） |
| 11:25:42.332 | `ActivityManager: ANR in com.redtv.tv (…/MainActivity)`，Reason: Input dispatching timed out |
| 11:26:01.219 | `Traces for pid 11665 written to: /data/anr/trace_01` |
| 11:29:18 / 11:29:35 | 第二次 ANR 窗口 + `trace_03`（`com.android.coreservice` 一起被 dump） |

**冻结帧证据**：`30d6a83ba28f` 同一个 md5 出现在 p1j / p1_recover(11:28:44) / f1 / f2 / f3 —— 含一次按键之后仍是同一帧；`e44c53d77c3a` 是 ANR 弹窗压上后的画面（p1k 与 f4 相同）。ANR 弹窗按【下】+【确定】选「等待」后焦点确实回到本应用窗口（`anr_focus_check.png`），界面照旧不动。

**线程读数（trace_01 @11:25:21 与 trace_03 @11:29:18 对照）**

- 主线程 `tid=1 Native state=S`，两次完全同一处：
  `libc pthread_cond_wait` ← `libhwui DrawFrameTask::postAndWait()` ← `DrawFrameTask::drawFrame()` ← `ThreadedRenderer.nSyncAndDrawFrame` ← `ViewRootImpl.performDraw/performTraversals` ← `Choreographer.doFrame` ← `Looper.loop`
  schedstat 8815153134→8844160804、ctx-switch 34396→34403 —— 4 分钟里主线程几乎没被调度，是在**等渲染线程**，不是在跑应用代码。
- `RenderThread tid=24 sysTid=11701 state=D`（内核不可中断睡眠），schedstat 两份 trace **逐字节相同** `3861569927 153673718 24506`，且 `backtrace::Unwind failed … Thread has not responded to signal in time`。
- `MediaCodec_looper tid=46 sysTid=13936` 同样 `state=D` 且 schedstat 两份相同 `1222473372 541291521 29858`，同样取不到栈。
- 堆：`Heap: 14% free, 32MB/38MB` ⇒ 不是内存压力；整份 logcat `FATAL EXCEPTION` 计数 0 ⇒ 不是崩溃；`dumpsys dropbox` 全量 `data_app_crash` = 0。
- 本应用 CPU 仅 0.6%，guest 侧 `top` 显示约 600% 空闲 ⇒ 不是应用侧自旋。

**同期普查（不凭这一次下结论）**

- `/data/anr` 现存窗口内本应用 ANR 只有今天 2 次（11:25、11:29）；`trace_00`（10-23 13:40）与 `trace_02/04` 分别是 `com.android.systemui/…` 与 `com.android.coreservice`，都不是本应用。
- 10-23 13:38–13:40 那三个 ANR 文件里 `com.redtv.tv` **零命中**，它们属于 `com.android.systemui`、`media.codec`、`com.android.phone`；同窗口还有一条 `system_server_watchdog`（Subject: `Blocked in handler on ui thread (android.ui)`）⇒ **10-23 也发生过一次"整机级"停摆**，与今天签名一致。
- 既有各轮对本应用的 ANR 普查均为 0：`2026-10-19-bug2-slope/README.md:44`（`FATAL=0 ANR=0`）、`2026-10-22-catalog-paging-s4/SUMMARY.md:150`（`ANR in com.redtv` 命中 0）、`2026-10-23-play-start-budget/SUMMARY.md:31`（dropbox 145/146 条，`data_app_anr`=0）、`2026-10-24-ship-v0.4.73/device-ld/SUMMARY.md:161`（`data_app_anr` 计数 0）。今天之后 dropbox 总数 156、`data_app_anr` = 2。

**判定**：**这是缺陷，不是判据通过**，但按验收线（焦点/启动/时序类改动必须多轮落地数）**不能断言根因**。可确证的只有：主线程与 `MediaCodec_looper`、`RenderThread` 同时卡在内核态，本应用不执行任何代码；雷电主机合成器在同一秒自报 299s/168 sync、随后 60s/624 sync 的剧烈抖动，且 `/dev/fastpipe` 在 11:25:00–11:25:42 被 surfaceflinger/composer/allocator 三个图形 HAL 反复 denied-ioctl。这两条同时指向"主机图形/媒体管道被卡住"，但**没有复现，就没有根因**（候选：雷电 GL 主机管道 vs 应用侧 draw-sync 等待，二者不能只凭这两份 trace 分辨）。

**留给下一轮的一条命令取证口**（复现时立刻抓，别再等 tombstone）：

```
adb -s <S> shell "input keyevent 22 22 22 22; ps -T -p <pid> | grep -E 'roid|Codec'"
```
（按键与线程状态同一往返取样：若 `RenderThread`/`MediaCodec_looper` 当场变 `D`，就是主机管道；若仍是 `S` 而主线程 `R`，才回到应用代码找。）

## 4. 恢复后补测（P1 第二轮 11:38–11:48，pid 14574，包未换）

**设备恢复过程**（11:36–11:38）：`am force-stop com.redtv.tv` 杀掉 pid 11665 → `am start -n com.redtv.tv/.MainActivity` 起新 pid 14574。

- 旧进程 11665 至今（11:46:53 复查）仍是 `STAT=Z`（zombie，`Threads: 3`）没被 init 回收 —— **属雷电 guest 的环境残留，不是应用缺陷**：全程没有产生任何 `data_app_crash` 记录，`dumpsys dropbox` 计数不变。
- 恢复后首页 dump `p1r2_home.xml`：继续观看栏照旧（女子军魂 看到第1集 / 弹孔 看到第10集 / 赤途医心 看到第1集 …）⇒ **force-stop 未伤片库与历史**。
- 包身份未变：本轮**未重装**，设备上仍是 `84c5dad0`（起手 `q0_identity.txt` 已复认）。
- 注：`p1r_after_restart.xml` 是恢复过程中误拍到 launcher3 的一帧（重启前那次【返回】把应用退到了桌面），留作"起手须当场认身份"的反面证据，不作判据。

### 4.1 补测落地判据

| # | 判据 | 结果 | 证据（`p1_logcat_r2.txt`，覆盖 11:40:40–11:48:12） |
|---|---|---|---|
| 10 | 【下】换集：集数节点改变 + 从头起播 + 气泡「下一集」 | **PASS** | dump `p1u_episode_down.xml` 文本「第2集 · 共32集」「00:00」（进入前是第1集 08:33，见 `p1s_detail.xml`）；气泡 `p1x_down_bubble_114213.png`（`c33624675c7d`） |
| 11 | 【上】换集：同上反向 | **PASS** | dump `p1v_episode_up.xml`「第1集 · 共32集」「00:01」⇒ 换集一律从头播，**不带上集进度**（与既有口径一致：只有详情页选集那一格携带已存进度续播） |
| 12 | `skipFlashText` 第 4 支 `s==0 → "N 分"` | **PASS** | 4 连按【右】→ 气泡「快进 1 分」`p1z_4taps_114355.png`（`a317671012c5`），播放头 02:54、条指向落点 ⇒ **四支文案分支在交付包上全部实机可见** |
| 13 | 气泡一恢复播放就收（干净正向） | **PASS** | 同一往返三连拍：b0（0s）有「快进 1 5 秒」且头在 00:58 → b1（约 1.2s）**气泡已消、OSD 仍在、头走到 00:59** → b2（约 2.6s）无气泡。md5 `4bf80337ef89` / `61f822c78a63` / `aef8202042de` |
| 14 | 换集后每次起播都有预算留痕 | **PASS** | 11:40:40 / 11:41:26 / 11:41:43 / 11:42:13 四条 `PlayStart: 起播尝试 kind=HLS 探测0ms/0次 线路已花7–37ms 看门狗15000ms` ⇒ 走的是"后缀定型免探测"快路径 |
| 15 | AD-SKIP 换集后重扫并真的执行跳过 | **PASS** | 4 次起播各报一遍 2 段（`357-376s, 1695-1713s` 与 `356-376s, 1697-1715s` 随线路交替）；11:46:57 `HlsAdSkimmer: 跳过中插广告 356-376s` 实际执行 |

### 4.2 DEF-QA-PREV-1：第 1 集按【上】提示「上一集」却是静默 no-op（代码确定）

**现象**：在《女子军魂》第 1 集播放中按【上】，屏幕正常弹出「上一集」气泡，但集数节点仍是「第1集 · 共32集」、播放头继续正常往前走（00:23 → 未归零、未换源、无 `PlayStart`）。用户会以为已经换到了"第 0 集"。
证据：`C:/tmp/p1w_up_at_ep1_114208.png`（md5 `ce6c44024e1f`，同帧可见「上一集」+「第1集 · 共32集」+ 00:23）；该时刻前后**没有**第 5 条意义上的 `PlayStart` 埋点（11:42:08 无、11:42:13 那条是随后按【下】才出现）。

**代码出处（未改动，只取证）**：

- [PlayerViewModel.kt:145-150](file:///C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/java/com/redtv/tv/feature/player/PlayerViewModel.kt#L145) —— `onPrevEpisode()` 只在 `idx > 0` 时 `play(...)`，否则什么都不做也不回报；
- [PlayerScreen.kt:553](file:///C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt#L553) —— `Key.DirectionUp` 分支**无条件** `flash("上一集")`；
- 对照 [PlayerScreen.kt:554-557](file:///C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt#L554) —— 【下】一侧 `onNextEpisode()` 返回 `Boolean`，末集给「已经是最后一集」。**上下两端不对称**，是这一条缺陷的全部。

**影响面**：轻微 —— 不误播、不崩、不改片库、不越红线；纯提示与行为不一致。
**处置**：按本轮裁定「中途发现缺陷只取证停下报告，不顺手改代码」⇒ **未动代码**。修法建议（待用户裁定，一句话量级）：`onPrevEpisode()` 改成与 `onNextEpisode()` 对称的 `Boolean` 返回，首集给「已经是第一集」。

### 4.3 DEF-QA-ANR-1 复现尝试：两轮均未复现

| 尝试 | 时刻 | 打法 | 读数 |
|---|---|---|---|
| 1 | 11:43:55 | `input keyevent 22 22 22 22` 与 `ps -T` 同一往返（即 §3 留的那条取证口） | 界面正常跳出「快进 1 分」气泡（`p1z`），无 ANR 弹窗 |
| 2 | 11:47:03 | 同一命令 + 按键后 / +1.5s / +4s 三次采样（`C:/tmp/p1ac_ps_after4tap.txt`） | 5 条线程 `14574`(主) `14606` RenderThread `14770/15070/15071` Codec **全部 `S`**，无一条 `D`；随后 1.5s 间隔两张截帧 md5 不同（`4f03c0347868` vs `215982236aec`）⇒ 渲染在正常出帧 |

按 §3 那条判据：「若 RenderThread/MediaCodec_looper 当场变 `D` 才是主机管道；若仍 `S` 而主线程 `R` 才回到应用代码找」—— 两轮读数都是 `S`，**既没进入 ANR 签名，也没出现应用侧自旋**，即两次都是"正常态"。
本轮 logcat（11:40:40–11:48:12）内 `ANR in` / `FATAL EXCEPTION` / `not responding` 计数均为 **0**。
⇒ DEF-QA-ANR-1 维持 §3 的判定：**缺陷成立（已发生 2 次、有 trace），根因未定，复现不出就不下结论**。

## 5. 本轮证据件

- 本目录（文本/结构件，入库）：`trace_01` `trace_03`（本应用 pid 11665 两份 ANR trace）、`anr_2026-10-24-11-25-21-005` / `anr_2026-10-24-11-29-18-519`（system_server 侧）、`hist_anr_2026-10-23-*` ×3、`hist_trace_02` / `hist_trace_04`、`p1_logcat_anr.txt`（101,710 B，覆盖 11:01:28–11:26:10）、`p1_logcat_r2.txt`（98,546 B，覆盖 11:40:40–11:48:12，第二轮独立一份）、`p1a–p1e` dump 件（早期 dump 尝试，留作"dump 抓不到气泡"的反面证据）、第二轮 dump `p1r_after_restart.xml`（误拍 launcher）`p1r2_home.xml` `p1s_detail.xml` `p1t_playing.xml` `p1u_episode_down.xml` `p1v_episode_up.xml` `p1aa_now.xml`
- 截图（按 S6-0 裁定**不进 git**，留在 `C:/tmp/`，md5 已在表内登记）：第一轮 `p1e_bubble_112050.png` `p1f_bubble_112305.png` `p1g_bubble_112334.png` `p1h_skip5x15_112400.png` `p1i_cancel_112424.png` `p1j_skip4x15_112542.png` `p1k_nobubble_112546.png` `p1_recover_112844.png` `anr_focus_check.png` `f1–f4.png`；第二轮 `p1w_up_at_ep1_114208.png`（DEF-QA-PREV-1）`p1x_down_bubble_114213.png` `p1y_b0/b1/b2_114303.png`（气泡即收三段）`p1z_4taps_114355.png`（「快进 1 分」）`p1ad_a/b.png`（复现尝试 2 的成对截帧）
- 线程采样（未入库，`C:/tmp/`）：`p1ab_ps_before.txt`（11:46:53 基线）`p1ac_ps_after4tap.txt`（11:47:03 按键后 +1.5s +4s 三次）
