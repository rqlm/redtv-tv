# SHIP73-D2 · 交付包装机测试轮（雷电，v0.4.73-offline）

轮次编号：`2026-10-24-ship-v0.4.73/device-ld`
一句话结论：**设备在装包逐字节等于交付包本体**（`adb pull` 双对），Paging 3 首页深滚到底再回顶一轮无崩溃无 OOM，8 轮起播全部落在 19s 单线预算内且 HLS 线路零探测，交付包上复现了 10-23 的 D2 定型方向与 D5 换线保位，并补上了 10-23 缺口 #4（交付包时期的播放器真画面帧）。

## 0. 验收口径（版本 × 机型 × 轮次 × 落地数）

| 维度 | 读数 |
|---|---|
| 版本 | `0.4.73-offline` / versionCode 77 / 落版提交 `1d801ac` |
| 机型 | 雷电模拟器 · model `25060RK16C` · sdk 28（Android 9）· `192.168.1.52:5555` |
| 轮次 | 首页结构 1 轮（r0/r1）+ 起播 8 轮（r2 r3 r4 r5 r8 r9 r10 r11，共 10 次起播尝试）+ 冷启动 2 次（r0 首启、r7 二次）+ 收工普查 1 次 |
| 落地数 | 起播尝试 10/10 落在预算内；HLS 免探测 8 次（探测 0ms/0 次）；PROGRESSIVE 定型 2 次（探测 242–243ms/1 次）；换线保位 2/2；逐字提示文案 1 条；首页 375 次【下】到底 + 325 次【上】回顶 2/2；崩溃 0（`data_app_crash`=0、崩溃计数=0） |

## 1. 起手身份与「在装即交付包」硬证据

```
=== 起手身份（2026-10-24 09:47:23）===
device=192.168.1.52:5555   model=25060RK16C   sdk=28
boot_id=65698d23-2bbd-4725-ab0d-87a215d5d82b
    versionCode=77  versionName=0.4.73-offline
    firstInstallTime=2026-10-10 18:31:44
    lastUpdateTime=2026-10-24 08:32:25
```

`identity_end.txt`（10:06:56）复读：boot_id 未变、versionCode 77 / 0.4.73-offline、firstInstallTime 与 lastUpdateTime 与起手一致、崩溃计数 `0`。⇒ 本轮全程未换包、未重装、设备未重启。

`apk_md5_confirm.txt`（唯一判据，按记忆口径只能 `adb pull`）：

```
84c5dad0772336abfc402f579468c8df  /c/tmp/ship73_base.apk        8184971 B
84c5dad0772336abfc402f579468c8df *release/redtv-tv-v0.4.73-offline.apk   8184971 B
```

md5 与体积双对 ⇒ **被测对象就是交付包本体**，不是验证构建、不是变体包。

## 2. Paging 3 首页：深滚到底 + 回顶（r1）

### 2.1 向下（`r1_deepscroll.txt`，chunk 1–15，每 chunk = 25 次【下】）

树规模从头到尾有界，无增长趋势：chunk1 `13025 B / 16 文本` → chunk11–15 稳定在 `12947–13007 B / 15–17 文本`。

```
PLATEAU_CHUNK=15        # chunk15 与 chunk14 标题集全等 ⇒ 已到底
```

标题集的逐段迁移（`浴血忠魂/血战青龙寨` → `长城红/雪狼/黄河英雄` → `军礼/喋血英魂/朱德元帅` → `开国领袖毛泽东/我是传奇/龙城1937`）说明翻页真的在换页，不是原地抖动。**合计 375 次【下】**。

### 2.2 向上回顶（`r1_backtotop.txt`，UPchunk 1–13，每 chunk = 25 次【上】）

```
UPchunk1–12   bytes=10344–10422   uniq_texts=7–9
UPchunk13     bytes=17199         uniq_texts=16   含 继续观看|最新入库
TOP_REACHED_CHUNK=13
```

**合计 325 次【上】**，第 13 chunk 回到顶部（首页结构件从 10.3 KB 跳回 17.2 KB，且出现只有顶部才有的 `继续观看`/`最新入库` 两个栏名）。

回滚段那 12 个 chunk 只有 7–9 个文本、体积掉到 10.3 KB —— 这就是 O2 裁定里已知的空窗行为（滚离远页后 Paging 丢页，回滚先露灰底占位再补内容），**不是本轮新发现的缺陷**，与 10-23 的验收结论一致。

### 2.3 结构与内存

- 顶部结构件 `r1_home_top_dump.xml` 11,771 B（起手 `r0_home_dump.xml` 11,789 B，同量级）。
- `r1_meminfo_after_roundtrip.txt`（往返后，Android 9 列序 $3=Pss … $8=HeapAlloc）：

```
Native Heap   Pss 23298   HeapSize 43008  Alloc 23859  Free 19148
Dalvik Heap   Pss  8105   HeapSize 15349  Alloc  7675  Free  7674
Code           9908    TOTAL 68820 KB PSS    TOTAL SWAP PSS 0
Views 409   Activities 1   OpenSSL Sockets 2
```

Dalvik Heap Size 15,349 / Alloc 7,675 —— 375+325 次按键整轮往返后堆没有撑大（与起手那次采样比是 GC 后的回落值），与 BUG-2-SLOPE「每轮净留 +9.8KB」的口径相符。

## 3. W2 起播总预算：8 轮 10 次起播尝试（逐字读数）

`PlayStart` 全部 10 行原文（按时间序；pid 3167 = 首启会话，pid 11665 = r7 二次冷启动后）：

```
10-24 09:58:05.655  3167 I PlayStart: 起播尝试 kind=HLS 探测0ms/0次 线路已花96ms  看门狗15000ms   r2 铁血军魂
10-24 10:00:39.588  3167 I PlayStart: 起播尝试 kind=HLS 探测0ms/0次 线路已花29ms  看门狗15000ms   r3 小戏骨系列我要当红军
10-24 10:01:31.060  3167 I PlayStart: 起播尝试 kind=HLS 探测0ms/0次 线路已花3ms   看门狗15000ms   r4 战旗如画
10-24 10:02:07.263  3167 I PlayStart: 起播尝试 kind=HLS 探测0ms/0次 线路已花37ms  看门狗15000ms   r5 战旗如画（二次进入）
10-24 10:04:39.554 11665 I PlayStart: 起播尝试 kind=HLS 探测0ms/0次 线路已花45ms  看门狗15000ms   r8 奋勇向前
10-24 10:05:21.773 11665 I PlayStart: 起播尝试 kind=HLS 探测0ms/0次 线路已花30ms  看门狗15000ms   r9 赤途医心（自动选线）
10-24 10:05:57.255 11665 I PlayStart: 起播尝试 kind=PROGRESSIVE 探测243ms/1次 线路已花280ms 看门狗15000ms  r10 赤途医心·手点 jsyun 线
10-24 10:05:57.636 11665 I PlayStart: 起播尝试 kind=HLS 探测0ms/0次 线路已花53ms  看门狗15000ms   r10 换线后那条
10-24 10:06:29.885 11665 I PlayStart: 起播尝试 kind=PROGRESSIVE 探测242ms/1次 线路已花279ms 看门狗15000ms  r11 赤途医心·手点 jsyun 线
10-24 10:06:30.290 11665 I PlayStart: 起播尝试 kind=HLS 探测0ms/0次 线路已花86ms  看门狗15000ms   r11 换线后那条
```

三条判据：

1. **后缀定型生效**：8 次 HLS 全部 `探测0ms/0次` —— 带 `.m3u8` 后缀的线路在交付包上完全不花探测预算，这是 10-23 D2 的方向，本轮在交付包（而非验证包）上复现。
2. **无后缀线路才探测，且探测很便宜**：r10/r11 的 `kind=PROGRESSIVE 探测242–243ms/1次`，与 10-23 存档的 243ms 同量级、远小于 4s 独立预算、远小于 2s 单次封顶。⇒ 探测次数用满 1 次即定型，没有走第二次重试。
3. **单线总预算从未被夹穿**：`startTimeoutMs = (19000 − 已花).coerceIn(500, 15000)`，本轮线路已花 3–280 ms ⇒ 19000−已花 恒 > 15000 ⇒ 看门狗全部读 15000ms。**所以本轮没有出现「看门狗被剩余预算夹到 <15000」的读数**——这一条只在离线单测里被覆盖（见 §5 未覆盖）。

首帧锚点（`r2_audio_anchor.txt`，`dumpsys audio` 的 `player piid state:started`）：

```
10-24 09:58:08:712 piid:55    r2 起播 09:58:05.655 → 音频 started 09:58:08.7  ≈3.1s
10-24 10:00:43:393 piid:63    r3 ≈3.8s
10-24 10:01:35:232 piid:71    r4 ≈4.2s
10-24 10:05:23:375 piid:103   r9 ≈1.6s
10-24 10:05:58:899 piid:111   r10 换线后 ≈1.3s
```

## 4. 换线保位与逐字提示（r10 / r11）

```
10-24 10:05:57.572 W PlayerStall: 触发换线: [播放器报错 ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED] 续播点326s
10-24 10:06:30.193 W PlayerStall: 触发换线: [播放器报错 ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED] 续播点353s
```

分秒对位（OSD 结构件里的 text 节点）：

| 文件 | 片名/集 | OSD 位置 | 与续播点对账 |
|---|---|---|---|
| `r9_osd_dump.xml` | 赤途医心 第10集 · 共15集 | 05:14 / 07:00 | r9 正常播放中 |
| `r10_dump.xml` | 赤途医心 第10集 · 共15集 | **05:28** / 07:00 | 326s = 5:26 ⇒ 换线后保住位置（气泡/进度推进 2s 内，无回退） |
| `r11_prompt_dump.xml` | 赤途医心 第10集 · 共15集 | **05:53** / 07:00 | 353s = 5:53 逐字对上 ⇒ D5「换线保位」在交付包上第二次显形 |

`r11_prompt_dump.xml` 里的提示原文（本轮唯一的用户可见文案证据）：

```
该线路无法播放，已自动切换到线路1
```

⇒ 10-23 缺口 #4（档案里没有交付包时期的播放器 OSD 帧）**已闭合**：`r2_player_osd_095822.png`（1,172,863 B，md5 `e0e4fef74b124a024468a4dc993f3b5f`，目检为真画面）+ 同屏 OSD 期结构件 `r9/r10/r11`。

## 5. 冷启动焦点（r0 首启 / r7 二次冷启动）

```
10-24 09:48:36.617  3167 D HomePerf: loadHome = 29 ms
10-24 09:48:37.188  3167 D HomeFocus: attempt#1 touch=true viewFocused=true winFocused=true shown=true req=IllegalStateException target=resume-1364
    ... attempt#2–#30 全部 touch=true / req=ok / target=resume-1364
10-24 09:48:55.737  3167 D HomeFocus: 冷启动聚焦续播卡 未落地（30 次；重试次数用尽），改走【确定】兜底

10-24 10:03:28.723 11665 D HomePerf: loadHome = 25 ms
10-24 10:03:29.182 11665 D HomeFocus: attempt#1 touch=false viewFocused=true winFocused=true shown=true req=IllegalStateException target=resume-1364
10-24 10:03:29.819 11665 D HomeFocus: 冷启动聚焦续播卡 成功（第 2 次，等窗口焦点 0ms）
```

- 首启 30 次 attempt 的 `touch` **恒为 true** —— 这正是 FOCUS-3 判过的根因形态（开机首启那次 Compose 焦点树整棵不响应）。**FOCUS-4 的兜底按设计显形**：重试用尽后改走【确定】，未崩溃、未卡死。
- 二次冷启动（`am force-stop` + `am start -W`）`touch=false`，第 2 次 attempt 即落地，等窗口焦点 0ms。⇒ 与 10-18 的既有结论一致：只有开机首启那一次是特殊态。
- `loadHome` 25–29 ms 两次都在 10-18 的口径内。
- **本轮实测到一个需要留档的仪器后果**：走【确定】兜底后，首页 CENTER 键被兜底吞掉——表现为首页反复按【确定】每次都进同一张《战旗如画》（05:12→05:23），导航看似失灵。二次冷启动后恢复正常。这不是 v0.4.73 的新行为（兜底本就是 FOCUS-4 的设计），但**设备轮的走位判据必须先把「首启兜底已激活」排除掉**，否则会把兜底吞键误读成焦点缺陷。
- `railDown` 留痕：`railDown#1 目标=grid-1738 item=5 req=IllegalStateException evented=false landed=false` → `railDown 让位 焦点=grid-1364 目标=grid-1738` → `railDown#2 req=ok evented=true landed=false`。有留痕、无崩溃，Q3 的横向栏落点本轮不作为判据（那是 10-18 已结的项）。

## 6. 稳定性普查

`dropbox_census.txt`（10:07:07）：

```
条目总数: 151
    142 system_server_wtf
      7 SYSTEM_BOOT
      1 system_server_watchdog
      1 system_app_anr
data_app_crash 计数: 0
data_app_anr  计数: 0
含 com.redtv.tv 的行: 1 行 —— 2389:  0.2% 11810/com.redtv.tv: 0.1% user + 0.1% kernel / faults: 461 minor
```

⇒ 本应用零崩溃零 ANR；那唯一一行只是 `system_app_anr` 的 CPU 占用列表里提到我们（0.2%），不是我们的 ANR。142 条 `system_server_wtf` 是雷电 Android 9 系统侧的既有噪声，与包无关。

## 7. 未覆盖清单（诚实口径）

本轮**没有**覆盖、不得据本轮声称已验的项：

1. **起播超时判死**（看门狗真的烧到判死）—— 本轮 10 次起播全部在数秒内出画面，从未触发。
2. **全线路判死 → 下架/错误页** —— 未撞上。
3. **302 重定向线路** —— 未撞上。
4. **D7 起播中途取消**（用户按 BACK 打断探测/加载）—— 未做注入。
5. **真 `.mp4` 可播线路** —— 预置库 0 条以 .mp4 结尾（10-23 摸底），本轮 r10/r11 的 PROGRESSIVE 是「无后缀被探测判成假 x-mpegURL」的定型路径，不是真 MP4 播放成功路径。
6. **看门狗被剩余预算夹到 <15000ms** —— 本轮探测最多只花 243ms，数学上不可能出现该读数；只有离线单测覆盖。
7. 10-23 那套按 uid 的 `iptables` 注入（制造网络死线以触发 1/2/4）**本轮未做**：换注入需要装变体包或改设备网络配置，本轮只获准在交付包上做行为验收，没有拿到那个放行。

⇒ 这些项的证据仍只在 `2026-10-23-play-start-budget/SUMMARY.md`（验证构建 + 注入）和离线单测里，交付包侧维持「未覆盖」。

## 8. 仪器口径补充（本轮新增，供后续设备轮直接引用）

1. **判在装只认 md5**：`adb pull` base.apk 后本机 md5 双对，本轮照做；`exec-out cat` 给假值的旧坑不再复述。
2. **播放器页 text 节点只在 OSD 显示期存在** —— 本轮 `r2_player_osd_dump.xml`(4,651 B / 14 节点) 与 `r4_osd_dump.xml`(4,655 B / 14 节点)**非空 text 节点数 = 0**，只是播放器页结构件（`exo_overlay`/`exo_ad_overlay` 在，文字全无）。要取 OSD 文字必须在 OSD 刚显示的窗口内 dump（本轮 r3b/r8/r9/r10/r11 命中）。**别把结构件当 OSD 证据。**
3. **详情页 chip 可用 `input tap` 直接点**：坐标从详情页 dump 的 bounds 读。本轮 `jsyun` chip bounds `[359,812][450,857]`，chip **只选线不起播**（点完还停在详情页），要起播得再点「继续播放」。这是把线路切到「无后缀」那条、从而打出 `kind=PROGRESSIVE` 的唯一可行手法 —— 自动选线（L1/SPEED-1）永远不会选中无后缀线。
4. **首页【确定】兜底会吞 CENTER**（§5），走位前须先确认不是首启兜底态。
5. **继续观看行按最近播放重排**，靠数位置推算焦点会连续走偏；本轮改用「dump 里读到的目标卡 + tap 坐标」定位。
6. **成对截图 md5 相同不一定是采集失灵**：`r1_top_095652.png` 与 `r1_before_play_095740.png` md5 相同（`a94eb9792c1e6d7aa3ead41ae4e503f9`），期间确实无按键、静态首页本就相同 —— 按 10-23 口径 3 记为重复帧，不作负证据。
7. **小体积 PNG = 加载中黑底帧**：`r8_player_100439.png` 只有 54,404 B，目检是「加载中… / 奋勇向前 第1集 · 共30集 / 00:00 / 45:38」的黑底缓冲帧，**不是成片画面**，不得当画面证据引用。真画面帧是 r2 那张（1.17 MB）。
8. **开播放器那次的 meminfo 未落盘**（Dalvik 27,127 / TOTAL 90,364 只在对话里报过）：本文件只把 `r1_meminfo_after_roundtrip.txt` 当原件引用，播放器态那次引用须标「未落盘、不作硬证据」。
9. **pid 会因 force-stop 变更**（3167 → 11665）：跨 r7 的日志对比要按 pid 分段，别当成进程重启异常。

## 9. 与本轮之前记录的差异更正

- 本轮之前的口径写的是「起播 6 轮」；按 `PlayStart` 原文清点应为 **8 轮 / 10 次起播尝试**（r10、r11 各含「定型线失败 + 换线后那条」两次）。
- 10-23 缺口 #4 在本轮闭合，但那 5 条缺口里 #1/#2/#4/#5（超时/全线路判死/取消/真 MP4）在交付包侧仍**未覆盖**（§7）。

## 10. 落盘文件清单

文本/结构件（入库）：`identity_start.txt` `identity_end.txt` `apk_md5_confirm.txt` `dropbox_census.txt`
`r0_home_dump.xml` `r1_home_top_dump.xml` `r1_deepscroll.txt` `r1_backtotop.txt` `r1_logcat_full.txt` `r1_meminfo_after_roundtrip.txt` `r1_before_play_dump.xml`
`r2_logcat_player.txt` `r2_audio_anchor.txt` `r2_player_osd_dump.xml`
`r3_logcat_player.txt` `r3_osd_dump.xml` `r3b_osd_dump.xml`
`r4_logcat_player.txt` `r4_osd_dump.xml`
`r5_logcat_player.txt`
`r7_coldstart2_logcat.txt` `r8_logcat.txt` `r8_osd_dump.xml`
`r9_logcat.txt` `r9_osd_dump.xml` `r10_logcat.txt` `r10_dump.xml` `r11_logcat.txt` `r11_prompt_dump.xml`

截图（按 S6-0 裁定不入 git，留在本目录）：`r1_top_095652.png` `r1_before_play_095740.png` `r2_player_osd_095822.png` `r3_player_osd_100019.png` `r3_player_osd_100039.png` `r3_playing_100104.png` `r4_osd_100145.png` `r4_playing_100152.png` `r7_coldstart2_100337.png` `r8_player_100439.png` `r10_playing_100625.png` `r11_after_switch_100642.png`
