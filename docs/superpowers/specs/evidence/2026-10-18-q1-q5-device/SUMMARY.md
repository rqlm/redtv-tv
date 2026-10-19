# Q1–Q5 设备轮取证总表（2026-10-18）

**被试包（版本轴）**：两台机器装的都是同一件 `f9b88a94833dae9a5264bc6024af9ec3`
= 本机 12:40 构建的工作树包：版本号 `0.4.70-offline` / versionCode 74，**含未提交的 Q1–Q5 改动**
（`LocalRepository.kt`、`WatchProgressRules.kt`、`HomeGrid.kt`、`HomeScreen.kt`、`AppNav.kt`、`Components.kt` 六件修改 + `HomeRailFocus.kt`、`PlayerBackPlan.kt` 两件新增）。
**不是交付包**：交付包 `release/redtv-tv-v0.4.70-offline.apk` md5 `6d7339ced3dbd3e99a991b265bca8ee5`（本轮当场 md5 复核一致）。
本轮不打版、不 push、不改 tag。

**机型轴**

| 机型 | 序列号 | 系统 | boot_id | 片库表头基线 |
|---|---|---|---|---|
| 雷电 | emulator-5554（==192.168.1.52:5555） | Android 9 / model 25060RK16C | 03d4bd70-bf7c-493a-9df5-90079952867a | 全部影视 1298部（改动前同机同库 1301部） |
| redtv_atv | emulator-5556 | Android 14 / AOSP TV on x86 | 9feb9f7e-60c5-4f23-adda-f32a7e1546da | 全部影视 1464部 → 轮中 1465部（自动采集 +1） |

**轮次轴**：r1 雷电（仅 Q3）· r2 雷电（Q1/Q2/Q3/Q4/Q5）· r3 redtv_atv（**无 logcat，只算截图旁证**）· r4 redtv_atv（五处齐做）·
r5 redtv_atv（补证轮：Q1/Q3/Q5 + keyevent 20 负向对照）· r6 雷电（DEF-Q2B 定链轮，不产新落地）

## 落地数（版本 × 机型 × 轮次）

计数口径：只把 **HomeFocus 日志行的 landed=true / 明确判据链** 记为落地；截图侧推断与重复采样不并入。

| 需求 | 雷电 r1 | 雷电 r2 | 雷电 r6 | 雷电小计 | redtv_atv r4 | redtv_atv r5 | atv 合计 | r3（旁证，不计） |
|---|---|---|---|---|---|---|---|---|
| Q1 播放器【返回】落详情页 | — | 1 | 0 | **1** | 3 | 1 | **4** | 1 |
| Q2 已看完退出首页两栏 | — | 1 | 0 | **1** | 1 | 0 | **1** | 0（未走到落地） |
| Q3 横向栏按【下】落下一栏 | 2 | 4 | 0 | **6** | 5 | 2 | **7** | — |
| Q4 回顶按钮按【左】 | — | 2 | 0 | **2** | 2 | 0 | **2** | 2 |
| Q5 设置按钮随页滚动 | — | 2 | 0（+1 帧侧旁证） | **2** | 1 | 1 | **2** | 1 |

两台机器都有独立落地 ⇒ 不属"一次成功就算修好"：Q1、Q2、Q3、Q4、Q5 全部双机各自 ≥1 次，其中 Q1（1+4）、Q3（6+7）、Q4（2+2）、Q5（2+2）达 ≥2 次；
**Q2 两台各 1 次**，但两台证到的范围不同：雷电两栏齐证、redtv_atv 只证到「继续观看」栏（见下）。

### Q2 两栏覆盖度的当场复核（本轮补数）

被试剧目：雷电侧 3 部已看完 =《塬上风云》《盾神》《弹孔》；redtv_atv 侧 1 部 =《高山下的花环1984》。
统计法：对每张首页帧 `grep -o 'text="完整题名"'` 逐帧数命中，命中数取和。
（r5 曾先用子串匹配重跑一遍并**改判为精确匹配**——子串会被《九个弹孔》包含"弹孔"这类情况污染；改后数字不变，下表口径为精确匹配。）

| 帧 | 时刻 | 栏目 | 题名命中 |
|---|---|---|---|
| r2/q2_home1.xml | 12:55:50 | 继续观看@y516 | **0** |
| r2/q2_g2.xml | 12:57:32 | 继续观看@y721 | **0** |
| r2/q2_d1.xml | 12:56:10 | 最新入库@y35 + 全部影视 | **0** |
| r2/q2_d2.xml | 12:56:13 | 全部影视 (1298部)@y341 | **0** |
| r2/q2_det.xml | 12:56:31 | 详情页 | **1**（《弹孔》） |

⇒ 雷电侧「继续观看」与「全部影视」**两栏都不再出现**三部已看完条目；而详情页按题名直达仍能打开《弹孔》
⇒ 负向对照有效：Q2 是"退出首页两栏"，不是下架/清库。
redtv_atv 侧只有「继续观看」栏 0 命中（q2q_top / q2w_latest / q2v_backhome），「全部影视」栏因表头被自动采集 +1 污染而未能证死。

## 未证明 / 已降级项（如实登记）

1. **Q2 的「全部影视」栏隐藏：redtv_atv 未证死，雷电已证死**。atv 表头 1464→1465 被轮中自动采集 +1 污染，计数差不能归因给 hideFinished，
   需要一轮"关掉采集 / 播完前后各拍一张同栏帧并数题名命中"才能补死；雷电侧已按题名命中法证到两栏 0 命中（见上节表）。
2. **片尾路径不写 finished**（代码侧观察，未设备取证）：`PlayerScreen.kt:466-472` 的 `seriesEnded` 只提示后 `onBack()`，
   `reportOnExit` 又跳过 `STATE_ENDED`。本轮 Q2 落地靠的是播放期周期 tick（末集 91% ≥ 85% 阈值），不是"播到片尾自动完结"。
   ⇒ 若用户期望"看到片尾即算看完"，这条**尚未实现**，需另开单裁定。
3. ~~轮播/featured 未过 hideFinished（代码侧观察）~~ → **已升为设备已证缺陷 DEF-Q2B**，见「新立缺陷」节。
   本条原先只算"读码发现"，r5 初稿一度用 `r1/q3_u06`（12:46:20）当设备证据，复核发现**时序反了**
   （该帧早于《盾神》被记为已看完的锚点 13:01:18），已作废；R6 用一条前后夹住的定链补死。
4. ~~负向对照无效，须重做~~ → **已重做并结案（r5）**：用真【下】`keyevent 20` 在"restore 空转、landed=false"状态下按键，
   `r5_dn20`（15:45:16）焦点从无处安放变为落到「继续观看 / 突围」卡 ⇒ **遥控器没有失灵**。
   此前用 `keyevent 1`（=KEYCODE_MENU，不是【下】）得出的"按键失灵"疑点属对照本身无效，现已否掉。
   ⇒ DEF-Q2A 的实际危害收缩为：restore 空转 10 拍 ≈5.7 s 内首页无高亮、焦点无处安放，**不含按键失效**。
5. **`FOCUS none` 不是判据**：`landed=true` 的有效帧（r4/q3b_railDown、r1/q3_d01）同样 dump 出 `FOCUS none`。只有 HomeFocus 日志行权威。
6. **r3 整轮不满足验收线**（无 identity.txt、log.txt 起手即 0 B），机器身份只由「全部影视 1464部」计数与 r4 相接推定，只作旁证存档。
7. **《突围》播放死因与测试节奏无关**：`ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED` / `None of the available extractors` /
   `HlsAdSkimmer 播放表 HTTP 404`（vodcnd17.uvjtih.cn）= 源站线路坏死。此前"50 次快进打死播放"的假设已被推翻。
8. **证据件卫生**（口径当场定死，2026-10-18 16:16 复跑核对）：**"缺件"只按帧名对齐数 `.time`/`.xml`/`.png` 三件套是否齐全**，
   只数帧、不数 `log-*.txt`（后者另列于 8b）；`INVALID_*` 前缀的隔离帧一并计入缺件统计但**不作判据**。
   复跑命令（在本目录执行）：
   `for r in r1 r2 r3 r4 r5 r6; do ls $r/*.xml $r/*.png $r/*.time | xargs -n1 basename | sed -E 's/\.(xml|png|time)$//' | sort -u | while read b; do m=""; for e in xml png time; do [ -f "$r/$b.$e" ] || m="$m$e "; done; [ -n "$m" ] && echo "$r/$b 缺 $m"; done; done`
   - **r1 缺件 1 帧**：`d00`（缺 `.time`）。
   - **r2 缺件 3 帧**：`q2_fin5`（缺 png/time）、`q2_s0`（缺 png/time）、`q2_s1`（缺 time）——后两组是只 dump 的对照帧。
   - **r3 缺件 12 帧**：`INVALID_q2c_osd`（缺 time）、`q1b_player`（缺 xml）、`q2_c0`、`q2_c1`、`q2_g1`、`q2_s1`、`q2_s2`、`q2_set2`、
     `q2_top`、`q2_top2`、`q2b_backhome`、`q2c_osd`（缺 xml/png，与 `INVALID_q2c_osd` 同一现场的改名隔离对）。
     r3 本就不满足验收线（见 6），这批缺件只说明它更不能作判据。
   - **r4 缺件 18 帧**：7 个 `probe_*`（b1/b3/b6/b6b/now/play/tw1，只 dump 不截图的手工探针）
     + `q2_burst`（只有 `.time`，抓取失败）+ `q2k_after3down` `q2k_before` `q2m_cold2` `q2q_top` `q2s_s1` `q2s_s2`
     `q30_detail_down` `q31_ep1` `q32_ep5`（只 dump 的普查帧）+ `q2p_header`（缺 png，是「全部影视」表头计数的判据帧，XML 在内）。
     ⇒ **本条初稿写的是"17 帧（均为手工探针帧）"，两处都不实**：数少了 1，且缺件并非全是探针帧。
     已按 `r4/log.txt` 的列名与上面的复跑命令改正；这些帧都不计落地数。
   - **r5 缺件 0 帧**（16 帧三件套齐）。此前记的"缺 1 帧"其实是 `r5_start` **缺 `log-r5_start.txt`**
     （身份快照不起键，故无逐帧日志），属 8b 口径、不属三件套口径。
   - **r6 缺件 2 帧**：`now.png`（诊断"轮播为何不翻"的单张现场图，无配对 XML/time，**不作判据**）；
     `r6_shield-before.xml`（夹持配对的前半件，设计上就没有 png/time）。
     `r6/carousel/c01..c13` 在子目录里，不计入上面的帧名对齐口径；它们是**只 dump 不截图**的轮播普查序列（13 帧 XML+time，无 PNG），
     定链判据用的三件套是 `r6_shield`。
8b. **逐帧 logcat 原件在 r4 / r5 / r6 随包留存**（`log-*.txt` 计数：r4 77 份含 10 份 0 B、r5 15 份含 3 份 0 B、r6 15 份无 0 B；
   0 B 者=该帧窗口内无 HomeFocus/ColdStart 命中，非抓取失败）；r5 的 3 份 0 B 是 `log-r5_b1.txt` `log-r5_b2.txt` `log-r5_home1.txt`，
   另 `r5_start`（身份快照，不起键）**没有** `log-r5_start.txt`（r5 是三件套 16 帧 ↔ 逐帧日志 15 份）；
   r6 三件套 15 帧 ↔ 逐帧日志 15 份，一一对上（`now.png` 与 `r6_shield-before.xml` 本就不是帧三件套，无对应日志）；
   r1/r2/r3 只留存抄录进各自 `log.txt` 的原始行（带日期/毫秒/pid，可核对但非原件），r3 无 logcat（见 6）。
   ⇒ 若日后要复盘 r1/r2 某帧的完整周边日志，无原件可查。
9. **外来实例守护：有效过一次，也被我绕过一次（如实登记）**
   - 有效：`INVALID_com-jiandian`（r3）与 `INVALID_jiandian-escape_d00`（r4）是 step.sh 前台守卫当场拦停的作废帧。
   - **绕过**：r5 为图快直接用 raw `adb shell input keyevent 20` 连按 8 次 + 1 次【返回】，绕开了按键前的前台断言；
     【返回】把我们自己的 MainActivity 退到后台，露出设备上已在运行的外来 `com.jiandian`（pid 11828），当帧 dump 到的是外来界面
     ⇒ `r5/INVALID_r5_deep_jiandian.*` 已改名隔离、不作判据、不计落地。
     核实过：前若干次【下】由我们的应用接收（HomeFocus 有 railDown 行），**没有向外来实例定向发过键**，也没碰 `127.0.0.1:5555`。
     ⇒ 方法更正并已在 r6 全轮执行：**任何**按键（含多连按）一律走 `step.sh`，一键一帧，不允许 raw `input keyevent`。

## 新立缺陷（本轮只取证，未修）

**DEF-Q2A：看完一部剧退出首页后，恢复焦点空转 10 拍、焦点无处安放**
- 日志：`06:55:25.591–06:55:31.307`（本地 14:55:25–31）`restore#1..#10 viewFocused=true winFocused=true touch=false req=IllegalStateException target=null key=resume-1565`
  → `06:55:31.810 restore 结束 landed=false attempts=10 key=resume-1565 req=IllegalStateException`
- 键身份当场锁定：`06:41:43.180 restore landed=true key=resume-1565` 与帧 `q2c_backhome 14:41:43` 同一秒，该帧焦点=「看到第3集 / 高山下的花环1984」
  ⇒ `resume-1565` 就是《高山下的花环1984》的续播卡；14:48 还在（`06:48:06 landed=true`），14:55 已被 Q2 隐藏
- 根因（读码）：`HomeScreen.kt:326-390` restore 循环只有三条逃逸分支（evented 且 key 一致 / evented 但 key 不同 / last==null），
  **没有"lastFocusedKey 指向的卡已消失"分支** ⇒ 每拍 `scrollToItem(null)` 后 `requestFocus` 抛异常，10 拍耗尽后焦点落在空处
- 定性：这是 **Q2 自带回归**，触发条件 = 刚看完一部剧退首页（用户主路径），复现代价低
- **危害已收缩（r5）**：用真【下】keyevent 20 做过负向对照，"未落地"状态下**遥控器仍可用**（见未证明清单第 4 条）
  ⇒ 实际危害只有"空转 10 拍 ≈5.7 s 内首页无高亮、焦点无处安放"
- **第二条触发路径（r5，未定论）**：r4 那次 `key=resume-1565`（卡被 Q2 隐藏，可用"卡片已消失"解释）；
  r5 这次 `key=latest-1692`，且**同一 id 6 分钟后仍可被 railDown 命中**（`07:47:54.544 landed=true`）⇒ 卡并没消失，
  且本轮没有看完任何剧 ⇒ "卡片已消失"解释不了这条。候选解释（未取证，不下结论）：目标卡尚未进入 LazyColumn 组合窗口
  ⇒ `requestFocus` 抛 IllegalStateException；`HomeScreen.kt:326-390` 的三条逃逸分支确实没覆盖这一形态。
  ⇒ 修 DEF-Q2A 时**不能只补"卡已消失"一条分支**，否则 r5 这条路径仍在。
- 处置：本轮按任务约束只取证，不改代码、不打版、不 push

**DEF-Q2B：已看完条目仍作为首页大卡轮播展示**
- 设备定链（雷电 emulator-5554 · boot_id `03d4bd70…` · apk `f9b88a94…`，三处同一台同一包）：
  ① 13:01:18 `r2/q2_fin6.{time,xml,png}` 设置页「已看完 3 部」点名《塬上风云》《盾神》《弹孔》
  ② 15:57:47 `r6/carousel/c07.xml` 轮播普查第 7 次采样命中 `content-desc="盾神"`「2014 · 革命历史 · 33集 按【确定】开始观看」（该序列只 dump 不截图）
  ③ 16:07:33 `r6/r6_shield.{time,xml,png}` **三件套齐**（轮播第 6 位，截图目检与 XML 一致；夹持的两次 dump 字节相同 md5 `dd9066b8…`）
  ⇒ finished 只增不减，相隔 3 h 06 min 仍在轮播 = 轮播没走 hideFinished。
- 根因（读码）：`LocalRepository.kt:82-103` 组装 `HomeScreenDto` 时只有 `latest` / `allVideos` 过了
  `WatchProgressRules.hideFinished(...)`，`featured = featured.map { it.toDto() }` 原样直传
  （`continueWatch` 走 `toContinueWatch()` 的 `filterNot { it.finished }`，`LocalRepository.kt:146-147`，不受影响）。
- **范围限定**（别把结论说大）：13 帧轮播普查覆盖当期 12 张轮播卡，三部已看完条目只有《盾神》命中 1 次，
  《塬上风云》《弹孔》不在当期 `featured` 集合内 ⇒ 影响面 = "进了轮播的那批"，不是"所有已看完条目都会上轮播"。
- 取证仪器坑（一并登记）：轮播被焦点占住时自动轮换会停（`HomeScreen.kt:219-227` 条件含 `!bannerFocused`）。
  r6 前段用 12 次【右】想手动翻到《盾神》，反而把焦点送进轮播、**冻结**了轮换，12 帧全 `hit=0`；
  改成"焦点请出轮播（按一次【下】）+ 只轮询不发键"才抓到。新仪器 `probe-carousel.sh` 用**截图前后两次 dump** 夹住 screencap，
  避免 5 秒翻片造成"XML 有、截图没有"的假配对。
- 处置：同上，只取证不修。

## 顺带发现的内容红线信号（非 Q1–Q5，待用户裁决）

自动采集入库的《穿书末世我靠系统囤货逆袭第四季》（自报 2026 · 抗战 · 1集）在 redtv_atv 的「全部影视」列中可见
（`r4/q2p_header.xml`、`r4/d00.xml` 两处命中）。按红线"非红色主题一律不收"，该条目属混入，等用户裁决是否清退。
