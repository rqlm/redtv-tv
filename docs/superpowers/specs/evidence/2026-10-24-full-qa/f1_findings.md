# FULLQA-F1 片尾收场 + BACK 返回栈 + finished 即写 — 取证报告

- **版本**：v0.4.73-offline（versionCode 77，tag `v0.4.73-offline` = `1d801ac`，包 md5 `84c5dad0772336abfc402f579468c8df`，8,184,971 B；起手 `adb pull` 复认，本轮未换包）
- **机型**：雷电 `emulator-5554`（== 192.168.1.52:5555），serial `00efe0af`，android_id `600fa0d0e5ff5750`，boot_id `65698d23-2bbd-4725-ab0d-87a215d5d82b`，Android 9，1280×720
- **轮次**：`r1-ld`（本报告全部结论都来自这一轮）
- **在播对象**：《女子军魂》video_id 1533 · 共 32 集 · 12 条线路
- **时间窗**：18:19（BACK 返回栈）／18:21–18:30（片尾 + finished 即写）
- **落地数**：**5/5**（末集上键提示 / 片尾终态 / 3s 自动收场 / finished 即写 / BACK 三连）

## 一、逐项结论（PASS）

| # | 判据 | 结果 | 证据 |
|---|---|---|---|
| ⑤ | 末集按【上】提示「已经是最后一集」 | **PASS** | `f1_last_ep.png`（18:23） |
| ① | 片尾终态显示「本剧已看完」且**不显示**「已暂停」 | **PASS** | `burst_7.png`（18:28:41.425）+ `PlayerScreen.kt` 分支顺序 |
| ② | 片尾约 3s 后自动收场，落到详情页 | **PASS** | `burst_8.png`（18:28:42.053）+ `Release` 日志 18:28:42.220 |
| ③ | 末集播完即刻写 finished，设置页「已看完」同步 | **PASS** | DB 行 `2719/2719`；`f1_finished_before.xml` → `f1_finished_after.xml` |
| ④ | BACK 三连：收 OSD → 详情页 → 首页 | **PASS（3/3）** | `a1_back1_osdhide.png` / `f1_back2_detail.xml` / `f1_back3_home.xml` |

### ⑤ 末集按【上】

`f1_last_ep.png`：右上「第32集·共32集」，居中气泡「已经是最后一集」，进度 01:04/45:21。

说明：这是交付包**既有**行为。本批 `3a77283` 改的是**首集**侧（「已经是第一集」），只过了 JVM 单测、**未进交付包**，不在本轮设备取证范围内。

### ① 片尾终态

`burst_7.png`（18:28:41.425 落盘）：第32集·共32集，居中「本剧已看完」，进度 45:19/45:19（100%），底部操作提示正常；留存帧内**没有**「已暂停」。

分支顺序可核对：[PlayerScreen.kt:603-645](file:///C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt#L603) 依次为 `buffering → seriesEnded → userPaused && !playing`；片尾时第一项为 false、第二项为 true，第三项不可能被渲染。

ENDED 时间锚：`18:28:38.111 D/AudioTrack(19019): stop() called with 2629632 frames delivered`（最后一帧音频消费完）。`burst_1.png`（18:28:38.151）仍是片尾版权画面且 OSD 隐藏，`burst_7.png`（18:28:41.425）已是上述终态 ⇒ 终态出现在这两帧之间。

### ② 片尾自动收场

`burst_8.png`（18:28:42.053）已切到《女子军魂》详情页，「继续播放 第32集」为高亮焦点（画面有上一屏「本剧已看完」的淡出残影），`18:28:42.220 I/ExoPlayerImpl(19019): Release 5adf9d4`。

- ENDED 锚（18:28:38.111）→ 返回帧（18:28:42.053）= **3.942s**，扣掉导航/合成开销与 `FINISH_REDIRECT_MS = 3_000L`（[PlayerScreen.kt:89-90](file:///C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt#L89)）一致。
- 落点由入口决定：本轮从首页「继续观看」卡进入（`fromDetail=false`），`PlayerBackPlan.decide(1533, false) = OpenDetail(1533)`，`onBack()`（[PlayerScreen.kt:501-507](file:///C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt#L501)）因此退到详情页。这与 Q1 裁定一致（从播放器退回首页等于这部凭空消失）。

### ③ finished 即写

- 落库（写后复核仍在）：`tb_watch_progress` 行
  `video_id=1533 / episode_index=32 / position_sec=2719 / duration_sec=2719 / line_key=4#dyttm3u8 / update_time=1792837718396 / device_id=9757d8076aed5e9c`
  `position == duration`（100%），满足 `isFinished` 的「末集 + ≥85%」两条。
- UI：
  - 前：`f1_finished_before.xml`（18:21 落盘，md5 `ddcf6b16497ff89ab8e333857dde059b`）——文本节点只有 `已看完`×2 + `待查 418 部`，**0 处「女子军魂」**。
  - 后：`f1_finished_after.xml`（18:30 落盘，md5 `f050ded89e14bd9aabb04a6ce4eb6e8f`）——rail 出现 `1 部`，列表出现 `女子军魂`。
  - 徽章 0→1 与列表 无→有 同时变。

### ④ BACK 返回栈

1. `a1_back1_osdhide.png`：第 1 次 BACK 后 OSD 与底部操作条全部隐藏，播放画面继续（两段式 BACK 的第一段）。
2. `f1_back2_detail.xml`（与 `a2_back2.xml` 同 md5 `4d3d19583ac9bff6c410e3c0a901304f`）：《女子军魂》详情页，按钮文案 `继续播放 第12集`。
3. `f1_back3_home.xml`（与 `a3_home.xml` 同 md5 `fe1925053eb6d3df06a6692ba6b50536`）：首页，`继续观看` + `女子军魂` + `看到第12集`。

说明：此前一轮出现过「两次 BACK 直接到首页」，原因是 OSD 已自动隐藏，第一次 BACK 直接退栈（不是丢栈）。本轮先按出 OSD 再数 BACK，3 次全部落地。

## 二、取证方法与被注入项（必须披露）

1. **片尾轮的续播点是我写进库的。** 交付包上反复长按快进会触发换线（见 §三），无法自然滚到末集末尾，因此在 `am force-stop com.redtv.tv` 后向 `tb_watch_progress` 注入 `(1533, ep=32, position_sec=2660)`（44:20），再冷启动
   `monkey -p com.redtv.tv -c android.intent.category.LEANBACK_LAUNCHER 1`。
   从 18:27:34.528 `ExoPlayerImpl Init` 到 18:28:38.111 音频停共 63.6s，`2719-2660=59s`，与「自然播放最后 59 秒」对得上。
2. **最后 59 秒是自然播放**：没有用快进/拖动跳进末集，片尾判定与 3s 收场都不是脚本触发。
3. 中途两个坑（已绕开，记录备查）：
   - 种完立刻进播放器 → 播放器启动即回写进度，把 2660 覆盖成 722（12:02）；
   - 首页卡带自己的旧快照 → 仍从 11:44 起播。
   最终解法是「force-stop → 种库 → 冷启动」，让首页卡从库里重新读。
4. BACK 栈轮的起点是第 12 集（详情页显示「继续播放 第12集」）。本轮对 ep12 的续播秒数不做任何断言，只断言返回栈落点。
5. 设备清理：只删我自己的 `/sdcard/burst_*.png`、`/sdcard/f1_*.png`，机器上其余 98 张 PNG 未动。界面截图不进 git（S6-0 裁定），入库的是文本/结构件。

## 三、顺带记录：交付包上的 BUG3 症状（不是新缺陷）

按用户第 1 项要求先复现「长按快进」。交付包 `1d801ac` **不含**修复 `fbcde61`；45 次【右】@0.45s 快进共触发 8 行 `PlayerStall`，其中 5 行是换线：

| 时间 | 触发原因 | 续播点 |
|---|---|---|
| 18:24:04.134 | 连续10s 窗口累计10s 本集缓冲1次 累计卡顿10s | 378s |
| 18:24:19.518 | 起播超时15s | 378s |
| 18:24:25.328 | 播放器报错 `ERROR_CODE_IO_NETWORK_CONNECTION_FAILED` | 378s |
| 18:25:10.548 | 连续10s 窗口累计10s 本集缓冲1次 累计卡顿10s | 662s |
| 18:25:25.921 | 起播超时15s | 662s |

（另 3 行 18:24:09.176 / 18:24:24.601 / 18:25:15.606 是「首报5秒未在播」留痕，合计 8 行。）
这是**修复前**行为，用于印证用户反馈可达；修复在 `fbcde61`（文案分叉 + 终态日志），尚未出包，见任务 #502。

## 四、未覆盖（明确缺口）

1. **`fromDetail=true` 入口的片尾收场**：只走了首页继续观看卡（`fromDetail=false`）。代码上 `decide(true) = Pop`，但本包未在设备上跑过。
2. **片尾 3s 窗口内按键截胡**：代码注释称「按键能截胡」（[PlayerScreen.kt:501](file:///C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt#L501)），本轮没有在 3s 内按键验证。
3. **终态出现的精确帧**：`burst_2–6` 未留存，只能把终态夹在 18:28:38.151–18:28:41.425 之间，不能把 ENDED 状态检测钉到 0.1s；「已暂停」只在留存帧（`burst_1/7/8`）内确认未出现。
4. **已看完状态跨重启持久性**：只验了当轮（写库 → 设置页），重启后徽章是否仍为 1 部未验。
5. **边界值**：只验了末集 100%；非末集 100%、末集 <85% 未验。

## 五、结论

用户第 3 项要求的四项（片尾收场、BACK 返回栈、finished 即写、末集提示）在 **v0.4.73-offline × 雷电 Android 9 × r1-ld** 上全部 PASS（5/5）。本轮没有发现新缺陷；§三 的换线是已知 BUG3，修复已在源码、待出包验证。
