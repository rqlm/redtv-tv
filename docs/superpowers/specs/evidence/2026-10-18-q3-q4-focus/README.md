# Q3 / Q4 首页焦点落点取证（2026-10-18，雷电，探针包）

> **取证路径口径（2026-10-19 校正）**：本文 `../.test/…` 指**工作区根** `ae672c2c/.test/`（本仓库上一级，不入库），`.test/…` 指仓库内 `redtv-tv/.test/`。下面引用的回滚包在前者，`probe_r1`/`probe_r2` 轮次目录在后者。

**仪器**：`emulator-5554` == `192.168.1.52:5555`（同一台雷电，boot_id `03d4bd70-bf7c-493a-9df5-90079952867a`，Android 9，model 25060RK16C）
**被试包**：探针包 md5 `02746f2826edab8d254d50d5c19edb6d` ＝ HEAD `8226267`（v0.4.70-offline / vc74，干净包 md5 `6d7339ced3dbd3e99a991b265bca8ee5`）**只加两条日志**：
`HomeScreen.kt` 的 `focusMod` 里 `Log.d(TAG_FOCUS,"PROBE focus-> $key")`、`BackToTopButton` 上 `.onFocusEvent{…backToTop}`。除日志外零改动。
**装机方式**：`adb install -r`（覆盖安装，数据不动）。装前已核：今天 11:00 的片库备份 `archive/library_backups_20261018/redtv-20261018-1100.db` md5 逐字节等于设备导出件；回滚包留 `../.test/qa-20261016-bug2/apk-d111a1cd-release.apk`。
**读法**：每次按键后 `logcat -d -v threadtime -s HomeFocus:V` 取**最后一条 PROBE**＝焦点真正落在哪张卡（键名前缀 `resume-`/`latest-`/`grid-`/`settings`/`backToTop`），配一张带时间戳截图。PROBE 计数不涨＝这次按键什么都没发生。
**全程只按方向键，不按【确定】/【返回】，不改任何数据。**

## 1. Q3：【下】在两条横向行里走不出去

轮 r1（`.test/qa-q3-q5/probe_r1/`，冷启动后连按 8 次【下】）：

| 步 | 按键 | 落点 | 截图里能看到的事实 |
|---|---|---|---|
| s00 | 冷启动 | `resume-1567`《青春烈火》＝继续观看第 1 张 | 最新入库整条在屏外 |
| d01 | 下 | **`resume-1722`＝继续观看第 5 张** | 金框横着跑到同一行第 5 格，**没出这一行** |
| d02 | 下 | `latest-1769`《春的长征》＝最新入库第 1 张 | 这时页面被 bringIntoView 滚够了，才跨过去 |
| d03 | 下 | **`latest-1727`＝最新入库第 6 张** | 又横着走，全部影视整条在屏外 |
| d04 | 下 | `grid-1154`＝全部影视第 1 行**第 4 列** | 这次跨过去了（落第 4 列是因为焦点那张在行带右端） |
| d05–d08 | 下 | `grid-483`→`grid-1455`→`grid-1768`→`grid-1696` | 网格内部【下】逐行正常，列位保持第 4 列 |
| u01–u05 | 上 | 反向逐行回到 `latest-1727` | 网格内部【上】同样正常 |

**根因（当场量出来的，不是推的）**：两条横向行是 `Row + horizontalScroll` 全量组合，行内卡片同顶边、**高度不等**（题名两行的那张更高、底边更低）。而它们下一节的 item 在 LazyColumn 里**还没被组合**（整条在屏外）。于是【下】的几何搜索在"已组合的节点"里找不到下方目标，退而选中**同一行里底边最低的那张**（d01→第5张、d03→第6张）。一旦 bringIntoView 把下一节滚进视口，下一次【下】才跨得过去（d02、d04）。

⇒ 用户口径「继续观看栏按下没到最新入库、最新入库栏按下没到全部影视」＝**必现**，与机型无关（组合与否由滚动位决定）。网格自身逐行【下】没有这个问题（每行都是独立 item，且下一行总在附近被组合）。

## 2. Q4：焦点进了「回到顶部」就出不来

轮 r2（`.test/qa-q3-q5/probe_r2/`，从 `grid-1154` 起）：

| 步 | 按键 | 落点 |
|---|---|---|
| d4 | 下 | `grid-1154`（第 1 行第 4 列，回顶按钮已在屏） |
| rr1 | 右 | **`backToTop`**（走的是最右列 `right = backToTopFocusRequester` 那条显式边） |
| rr2 | 右 | `settings`（悬浮件之间互相几何可达） |
| rr3–rr5 | 右 | **PROBE 计数不涨＝按了没反应**，焦点钉死在 `settings` |
| ll1 | 左 | `backToTop` |
| ll2 | 左 | **计数不涨——按【左】回不到左边的海报** |
| uu1 | 上 | `settings` |
| ll3 | 左 | `backToTop` |

**根因**：`BackToTopButton` 只被挂了一条**进来的**边（`HomeScreen.kt:555` 最右列 `right = backToTopFocusRequester`），它自己**一条边都没声明**——既没有 `left` 回到网格，也没有 `up`。悬浮在内容之上的按钮几何搜索永远走不到内容（候选被内容矩形包住），所以焦点困在 `backToTop ↔ settings` 两个悬浮件之间循环。
`HomeScreen.kt:137-138` 那句注释「反向各留一条边，别让焦点困在按钮里」**与代码不符**：设置件的 `left/down` 有（还带 BUG-3 闸门），回顶按钮的 `left` 从来没有过。

## 3. 修的方向（下一步按这个做 TDD）

1. **Q3**：两条横向行的【下】不能交给几何搜索——在行容器上 `onPreviewKeyEvent` 拦 `Key.DirectionDown`，改走项目里已经验过的**先滚后聚焦**：`homeListState.scrollToItem(下一节 item 下标)` → 再 `requestFocus()`，且以"目标卡真的报来焦点事件"为唯一成功判据（`focusMod` 的 `lastFocusedKey` 现成可判）。目标未挂载时 `requestFocus()` 会抛 `IllegalStateException`，必须 `runCatching` + 有限重试，绝不裸请求（BUG-3 崩过 2/2）。
2. **Q4**：给 `BackToTopButton` 补一条 `left` 出口，指向**当前仍在组合里**的那张卡（闸门同 BUG-3：对端不在场就不声明这条边）。
3. 两处都要落纯函数（"哪一键→滚到哪个下标""重试到第几次放弃"），JVM 单测先红后绿，再上设备轮。
