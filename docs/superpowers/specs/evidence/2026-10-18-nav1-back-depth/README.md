# NAV-1 返回栈深：r1 复现 → r2 复绿 → r3/r4 顺带补证（2026-10-18/19，雷电 emulator-5554 / Android 9）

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

**一句话结论**：详情页→首页由 2 次 BACK 降到 1 次，r2 落 5/5；
播放器本身两段式 BACK（OSD 未收起时第一键只收 OSD）不是栈深问题，已在读数口径里单独隔离。

**修复落点**：`app/src/main/java/com/redtv/tv/feature/player/PlayerBackPlan.kt`（路由串构造 + decide 纯函数）、
`app/src/main/java/com/redtv/tv/ui/AppNav.kt`（两处 navigate 走同一出口）；
JVM 断言在 `PlayerBackPlanTest`（7 条）。本轮未打版、未提交、未 push、未动 tag。

## 同批七项（2026-10-18 用户清单）当前口径

| 项 | 内容 | JVM | 设备侧（只用雷电） |
|---|---|---|---|
| 1 | 详情页→首页只按一次返回（NAV-1） | `PlayerBackPlanTest` 7 条 | r2 落 5/5 ＋ r3 再落 1 次 |
| 2 | 已看完仍可留在继续观看（CW-1） | `ContinueWatchRulesTest` 4 条 ＋ `HomeFinishedFilterTest` 9 条 | r3 落 1/1 ＋ r4 再落 1 次，徽标仍「看到第10集」未改 |
| 3 | DEF-Q2A 焦点恢复补逃逸分支 | `HomeFocusRestoreTest` 7 条 | 未单独取证（属焦点时序类，r3/r4 均未点名验证） |
| 4 | DEF-Q2B 轮播补已看完过滤 | `HomeFinishedFilterTest` 9 条 | r3 落 1/1（轮播成员 10 → 9） |
| 5 | 「全部影视」栏隐藏补证（要 before/after 同栏帧） | `HomeFinishedFilterTest` 9 条 | **r4 落 1/1**：1295部 → 1294部（前后各 3 帧文本节点）＋「已看完」6 部 → 7 部（新增按片名点名）；成对截图只有后态一张，限制见 `r4-ld/log.txt` |
| 6 | 片尾即写 finished（ENDW-1） | `SeriesEndProgressTest` 4 条（MutA/MutB 变红） | r3 落 1/1：首次真跑到 STATE_ENDED 并自动退回详情 |
| 7 | 清退《穿书末世我靠系统囤货逆袭第四季》（PURGE-17） | `VideoNormalizerTest` 49 ＋ `RedLinePurgeMigrationTest` 9 ＋ `RedLineWordCollateralTest` 10，三轮变异各变红；全量 594/0/0；lintRelease 0 error | 不适用（设备行由 `VERSION` 21 开机认领，预置库无此行、asset 未动）——见 `purge17-v21.md` |

项 5 的「关掉自动采集」这一半在本机不可字面执行：release 包不可 debuggable、无 su、设置页没有采集开关。
r3 的替代判据（09:04:54 → 09:06:29 一轮全量采集、扫描1013 **新增0**）写在 `r3-ld/log.txt`；
r4 收口时守卫换成了更强的那条：**09:06:29.604 之后整份 logcat（9007 行，覆盖到 10:11:38）采集类日志 0 行**，
即两次读数之间一次采集都没发生过，计数差只可能来自过滤——同样不是"采集被关掉"，口径按这句话读。
