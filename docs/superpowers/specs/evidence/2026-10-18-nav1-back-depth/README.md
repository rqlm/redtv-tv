# NAV-1 返回栈深：r1 复现 → r2 复绿 → r3/r4 顺带补证 → r5 项 3 专项轮（2026-10-18/19，雷电 emulator-5554 / Android 9）

用户反馈：「从播放器退回详情页只按了一次返回是没有问题的，但是再从详情页退回主页返回要按二次不合理。」

- `r1-ld/` 缺陷复现轮（在装包 md5 f9b88a94833dae9a5264bc6024af9ec3）。
  读数、根因链（fromDetail=1 被 BoolType 拒收 → NavDeepLink 吞异常丢参数 → defaultValue=false 静默生效
  → 走 OpenDetail 分支多压一格详情）与验收口径更正见 `r1-ld/log.txt`。
- `r2-ld/` 复绿轮（工作树新包 md5 165b41462b4fd5acf098aec77a31ce1d，同一次开机、同一套键序）。
  五条独立片源逐键读数、A/B 对照、两段式 BACK 的口径坑、门禁实跑数见 `r2-ld/log.txt`。
- `r3-ld/` 顺带轮（工作树再构建包 md5 7524ad851e4dfbda1c3678f45facc4f8，开机纪元 boot_id 03d4bd70…，全程未重启）：
  一次《万水千山》播到底，同时取 ④轮播补过滤(DEF-Q2B)、②继续观看保留已看完(CW-1)、⑥片尾写 finished(ENDW-1)
  三项设备侧读数，并顺带 NAV-1 第三次落地。④②⑥ 各 1/1 落地；⑤「全部影视」后态计数未录（09:11:54 起设备被
  我没发出的按键接管，详见 `r3-ld/log.txt` 末节的打断证据与停手理由）。
- `r4-ld/` 补录轮（**同一个包 7524ad85、同一个 boot_id 03d4bd70…、同一个 pid 18019，全程未重启未重装**）：
  设备空出来后只读取数，把 r3 缺的⑤后态一次补齐——「全部影视」1295部→**1294部**（前 3 帧／后 3 帧文本节点 3:3）、
  设置「已看完」6 部→**7 部**，新增那一部按片名点名＝《万水千山》，外部操作污染的那部《民国秘档》逐帧 0 命中。
  归因守卫升级为"09:06:29.604 之后采集类日志 0 行"（比 r3 的"发生了但净新增 0"更强）。
  顺带 CW-1 第三次落地（徽标仍是「看到第10集」，几何上确认归属）。
  ⚠️ 计数那格的**成对截图只有后态一张**（深滚位表头被裁成 7px 细条，前后两张 PNG md5 相同），
     限制与原因写在 `r4-ld/log.txt`【读数一】末节。
- `r5-ld/` 项 3 专项轮（**新包 md5 4d98c92cc5c013083190d1398437c8a5 = v0.4.71-offline / versionCode 75**，
  同一个 boot_id 03d4bd70…、装机后 pid 24671，全程未重启）：三批走位脚本（`walk.sh` 有缺陷、`walk2.sh` R1–R8、
  `walk3.sh` S1–S6）拿 17 次返回首页焦点恢复事件——**16 次第 1 轮落地、1 次第 1 轮 CardGone 逃逸、0 次空转**
  （`attempts>1` 与逐轮自旋行均为 0，即旧缺陷那 ≈6 秒十轮空转再没出现）；banner / resume-* / latest-* / grid-* 四类键
  都覆盖到，最深走到下×120。计数取自去重后的 `homefocus-dedup.txt`（分段 logcat 会重叠虚增）。
  ⚠️ **`NeverComposed` 这一支设备侧仍未覆盖**，原因与一条命令的取证口写在 `r5-ld/log.txt` 第五节，没有写成已验证。
  附带项 7 的设备侧库普查（装机前 11:31 vs 跑完 v21 后 12:02 两份导出）：**1769/1301/468/32 前后完全一致、
  穿书 0 行、囤货 0 行** ⇒ v21 在这台机器上是**一次空操作 ＋ 零副作用**，不是"清退成功"的正向证据；
  那条 `迁移完成(v21)` 日志只当场读过、缓冲区已滚出、无副本，按"不可复核"记账。详见 `r5-ld/log.txt` 第七节。

**一句话结论**：详情页→首页由 2 次 BACK 降到 1 次，r2 落 5/5；
播放器本身两段式 BACK（OSD 未收起时第一键只收 OSD）不是栈深问题，已在读数口径里单独隔离。

**修复落点**：`app/src/main/java/com/redtv/tv/feature/player/PlayerBackPlan.kt`（路由串构造 + decide 纯函数）、
`app/src/main/java/com/redtv/tv/ui/AppNav.kt`（两处 navigate 走同一出口）；
JVM 断言在 `PlayerBackPlanTest`（7 条）。
r1–r4 取证期间未打版未提交；项 3 的 r5 轮跑在工作树构建包上，取证后按用户放行打版 `v0.4.71-offline`（versionCode 75）
并提交（见 `RELEASES.md` 该节）；**未 push、未动 tag**。

## 同批七项（2026-10-18 用户清单）当前口径

| 项 | 内容 | JVM | 设备侧（只用雷电） |
|---|---|---|---|
| 1 | 详情页→首页只按一次返回（NAV-1） | `PlayerBackPlanTest` 7 条 | r2 落 5/5 ＋ r3 再落 1 次 |
| 2 | 已看完仍可留在继续观看（CW-1） | `ContinueWatchRulesTest` 4 条 ＋ `HomeFinishedFilterTest` 9 条 | r3 落 1/1 ＋ r4 再落 1 次，徽标仍「看到第10集」未改 |
| 3 | DEF-Q2A 焦点恢复补逃逸分支 | `HomeFocusRestoreTest` 7 条 | **r5-ld 落 16/17**（v0.4.71-offline × 雷电 Android 9 × r5 一轮 × 第 1 轮落地 16，另 1 次第 1 轮 CardGone 逃逸；`attempts>1` 0 次、逐轮自旋行 0 条）。banner／resume-*／latest-*／grid-* 四类键全覆盖。**`NeverComposed` 设备侧未覆盖**——见 `r5-ld/log.txt` 第五节 |
| 4 | DEF-Q2B 轮播补已看完过滤 | `HomeFinishedFilterTest` 9 条 | r3 落 1/1（轮播成员 10 → 9） |
| 5 | 「全部影视」栏隐藏补证（要 before/after 同栏帧） | `HomeFinishedFilterTest` 9 条 | **r4 落 1/1**：1295部 → 1294部（前后各 3 帧文本节点）＋「已看完」6 部 → 7 部（新增按片名点名）；成对截图只有后态一张，限制见 `r4-ld/log.txt` |
| 6 | 片尾即写 finished（ENDW-1） | `SeriesEndProgressTest` 4 条（MutA/MutB 变红） | r3 落 1/1：首次真跑到 STATE_ENDED 并自动退回详情 |
| 7 | 清退《穿书末世我靠系统囤货逆袭第四季》（PURGE-17） | `VideoNormalizerTest` 49 ＋ `RedLinePurgeMigrationTest` 9 ＋ `RedLineWordCollateralTest` 10，三轮变异各变红；全量 594/0/0；lintRelease 0 error | 不适用（设备行由 `VERSION` 21 开机认领，预置库无此行、asset 未动）——见 `purge17-v21.md`。**r5-ld 补了设备侧普查**：装机前(旧包74) vs 跑完 v21(新包75) 两份导出计数完全一致 1769/1301/468/32，`穿书`／`囤货` 均 0 行 ⇒ v21 在本机是**空操作＋零副作用**（不是正向清退证据）；`迁移完成(v21)` 那行日志当场读到、缓冲区已滚出无副本，不计入落地数——见 `r5-ld/log.txt` 第七节 |

项 5 的「关掉自动采集」这一半在本机不可字面执行：release 包不可 debuggable、无 su、设置页没有采集开关。
r3 的替代判据（09:04:54 → 09:06:29 一轮全量采集、扫描1013 **新增0**）写在 `r3-ld/log.txt`；
r4 收口时守卫换成了更强的那条：**09:06:29.604 之后整份 logcat（9007 行，覆盖到 10:11:38）采集类日志 0 行**，
即两次读数之间一次采集都没发生过，计数差只可能来自过滤——同样不是"采集被关掉"，口径按这句话读。

## 交付态（2026-10-19 打版后补）

r1 读的是**修复前的缺陷包** `f9b88a94`；r2/r3/r4 读的是修复后的**未打版工作树包** `165b4146` / `7524ad85`；
**r5 起就是本版交付包** `4d98c92cc5c013083190d1398437c8a5`（`v0.4.71-offline` / versionCode 75）——
宿主与设备 `base.apk` md5 相同，且 11:20 出包之后源目录零改动（`find app/src tools/*/src -newer release/redtv-tv-v0.4.71-offline.apk -type f` 0 行；
只数源目录是因为 12:15 的门禁重跑会重写 `*/build/`），
所以 r5 的设备读数直接代表交付包行为，r2~r4 那几轮只代表"同一批修复的工作树早期构建"，别当成交付包上的读数引用。
打版门禁实跑数见仓库根 `RELEASES.md` 的 v0.4.71-offline 段。
**判在装版本只认 md5**：`r5-ld/identity-before.txt` 里那台在装的旧工作树包 `7524ad85…` 报的也是 `versionCode=74`
（与 v0.4.70 正式包同号），拿 versionCode 当包号会认错；本版起设备侧才是 `versionCode=75`。
