# S4 雷电设备轮取证汇总（首页目录 Paging 3 改造）

判据出处：`docs/superpowers/specs/2026-10-22-home-catalog-paging-design.md` §8.4。
本轮**不打版**（S6 等用户当场放行）。

## 对照基准（设备库快照，2026-10-22 22:40 那次 force-stop 后拉回）

| 项 | 读数 | 口径 |
|---|---|---|
| `countActive`（status=1 AND deleted=0） | **1295** | `db-snap/snap.db` 直查 sqlite3 3.50.6 |
| 已看完（85% 判据） | **0** | 快照里 `tb_watch_progress` 无末集 ≥85% 的行 |
| 表头期望值 | **1295 − 0 = 1295** | 首页「全部影视 (N部)」应等于此数 |
| 网格行数 / 末行卡数 | **324 行 / 末行 3 张** | 1295 = 4×323 + 3 |
| 同 `create_time` 重复组 | **0 组** | `GROUP BY create_time HAVING COUNT(*)>1` 回 0 |

> R8（`ORDER BY ... , v.id DESC` 兜底键）在这台设备的 1295 条数据上**不会改变顺序**——没有任何同
> `create_time` 组，所以设备轮无法为「跨页重复/遗漏」提供正向证据；该风险的证据只在
> `CatalogKeysSqlTest` 的 `BULK_PROBES` 用例与 §8.3 离线对照里。

**这台设备 1295 < 旧口径的 1500 封顶 ⇒ 静默截断缺陷在设备轮不显形**（新旧两版应显示同一个 1295）。
「>1500 被截断」的证据只能来自 JVM 侧的 `CatalogKeysSqlTest`，不靠写设备库凑数（红线）。

---

## Round A —— P10 负向对照（旧包）

| 维度 | 值 |
|---|---|
| 包 | v0.4.72-offline / vc76 / md5 `b533adc5fe4f8e52bc1f092895b5733f`（装后由 `pm path`→`md5sum base.apk` 复认） |
| 机型 | 雷电 LDPlayer9，`ro.serialno=00efe0af`，Android 9 / API 28 |
| 纪元 | `boot_id 8c13ae5a-6caf-4583-bd13-fc1f8c2776e9`（一轮一包一 boot_id） |
| 进程 | pid **2825** 全程未换 |
| 落地数 | **P1 2/2、P2 1/1、P3 2/2**（详见下） |

### P1 冷启动首页（2/2）

1. **焦点落继续观看第一格** ✓ —— `r10-ld-old/p1_home_224730.xml` 整份 dump 恰好 1 个 `focused="true"` 节点，
   `bounds="[33,568][366,1080]"`；成对截图 `p1_home_224730.png`（1,532,996 B，md5 `f1a432af…`）。
2. **表头条数 == 库内活条数** ✓ —— `r10-ld-old/p1_header_up1.xml` 里
   `text="全部影视 (1295部)"`，与快照 `countActive=1295`、已看完 0 条推出的期望值一致；
   成对截图 `p1_header_up1_230056.png`（2,284,198 B，md5 `2fb364e3…`，与 P1-1 的 png **不同**）。

**仪器注记（本轮新踩出来的，写下来给下一轮）**：表头 `gridTitle` 是 LazyColumn 里独立的一格，
焦点一进网格，滚动器就把「网格首行」顶到视口上沿（`bounds="[29,0][493,735]"`），表头随即被推出视口、
整帧消失——**连续 12 次【下】的 dump 里一次都没有**。命中它的那一下是：进网格后**再按一次【上】**
（焦点退回上一栏的卡、页保持已滚到的位），此时表头重新入树；本轮 `UP#1` 命中，
focused 落在 `[33,0][366,542]`。所以 P1 的第 2 条判据，走位要写成「下到底栏 → 进网格 → 退一格」。

### P2 连按【下】穿首屏（1/1，取 ≥60 的判据本轮跑到 330）

- 走位：页顶（40×【上】）→ 4×【下】进网格 → **330×【下】**，每 15 次采一帧，共 22 帧
  （`scroll/a_frame_15.xml … a_frame_330.xml`），起手帧 `scroll/a_start_*.png/.xml`。
- 读数：**22 帧的行签名（text 节点计数+内容排序后的 md5）两两互不相同** ⇒ 列表一直在滚，按键没空转；
  **每帧 text 节点 15~17 个** ⇒ 视野里的卡片始终有内容（旧包无占位概念，这条是给新包做对照的基准线）。
- 无重复卡/漏卡：抽查相邻帧题名连续（见 P3 的首尾对照）。

### P3 滚到最后一条（2/2）

- 到底判据：连续两帧 xml **逐字节相同**、png md5 相同（`scroll/a_bottom_082707/082712`，均 `714c838d…`）
  = 列表已无可滚位 = 页底（这是"到顶/到底"的正常表现，不是"按键没落地"，因为 330 次前签名一直在变）。
- 末帧内容 = 7 张卡 = 倒数第二行 4 张 + **末行 3 张**：`开国领袖毛泽东 / 绝地刀锋 / 龙城1937 / 狙击部队`
  ＋ `虎口拔牙 / 我是传奇 / 虎刺红`。
- 与快照对照 ✓：`snap.db` 按**旧口径**排序（`ORDER BY v.category ASC, v.create_time DESC`）的
  第 1289–1295 位逐字相同（`走出硝烟的女人` 在第 1288 位、已滚出视口）。**末行卡面完整、表头数字与实际条数一致。**

### 崩溃与堆

- crash 缓冲 `FATAL EXCEPTION` 计数 = **0**（`logcat -d -b crash`；只认 crash 缓冲，不认全量 grep）。
- 段内日志 `scroll/logcat_segA.txt` = 14 行（按 pid 2825 过滤）。
- Dalvik 堆（页底位置，3 次采样，Android 9 列序 `$3=Pss $7=Heap Size $8=Heap Alloc`，列号已按当帧原始行核对）：
  `Pss 8421/8417/8421 kB`、`Heap Size 18114/18113/18112 kB`、`Heap Alloc 9057/9057/9056 kB`
  → 见 `scroll/meminfo_roundA_bottom.txt`。**给 Round B 同位置对照用。**

### 环境注脚

- 夜间（08:21 复认）`mInTouchMode` 变成 `true`（雷电窗口被动过），此态下 Compose 非点击节点焦点整棵不响应；
  注一下【左】【右】即恢复 `false` 后才开始 P2/P3 走位，本轮所有焦点断言都在 `touch=false` 下取。
- 同纪元、同 pid，历轮结论可继续引用；`boot_id` 未变。

## Round B —— 新包（r11-ld-new/）

| 维度 | 值 |
|---|---|
| 包 | md5 `fcf51f66050c3f122526149956e8716f`，8,181,101 B（本机出包件与设备 `/data/app/com.redtv.tv-lBURWKDpVmmRoNvCy0Jg6g==/base.apk` **逐字节相同**，先 `pm path` 再 `md5sum`） |
| versionName | 仍是 `0.4.72-offline`（本轮没 bump）⇒ **判在装版本只认 md5**，版号在这里会说谎 |
| 机型 | 雷电 LDPlayer9（`ro.product.model=25060RK16C`，API 28）。本轮 USB 口 `00efe0af` 已失联，改用 WLAN 口 **`192.168.1.52:5555`**；另两台 `emulator-5554` / `127.0.0.1:5555` 都是外来 `AOSP TV on x86`（API 36），全程未触碰 |
| 纪元 | `boot_id b0fbba3c-091d-40de-adab-e7ebf5af5e6a`（与 Round A 的 `8c13ae5a-…` 不同 = 换了包换了纪元，一轮一包一 boot_id 成立） |
| 进程 | 首启 pid **2602**，二次冷启动后 pid **2781**，P1–P7 全程未换 |
| 落地数 | **P1 2/2、P2 21/21 有效帧、P3 2/2、P4 1/1、P5 2/2、P6 1/1、P7 1/1、P8 本机未覆盖** |

### P1 冷启动首页（2/2）

1. 焦点落继续观看第一格 ✓ `p1_home_083550.xml` 焦点节点 `bounds="[33,568][366,1080]"`，与 Round A 同值；png 1,412,550 B。
2. 表头 `text="全部影视 (1295部)"` ✓ `p1_header_083655.xml`（13,349 B —— 与 Round A 的 `p1_header_up1.xml` **字节数也相同**）；走位沿用 Round A 的注记：进网格后再按一次【上】把表头请回视口。
3. 冷启动焦点抢焦：首启（pid 2602）未落地、二次启动（pid 2781）`成功（第 2 次，等窗口焦点 0ms）`——这是 FOCUS-4 既有兜底路径上的老现象（开机首启 `touch=true`），**不是本轮改造引入**。

### P2 连按【下】穿网格（有效帧 21/21 全档对上 Round A）

- 走位与 Round A 完全同一套按键：页顶 → 4×【下】进网格 → **330×【下】**，每 15 次采一帧（`scroll/b_frame_15..330.xml`，共 22 帧）。
- **21 帧的行签名与 Round A 同档逐字相同**（`2496c4dc / f51583ec / 102171ff / … / 9d7dae9c`），texts 均为 17、末帧 15（末行 3 张）⇒ 分页窗口在滚动过程中渲染出的卡片序列与旧包全量载入**没有可观测差异**（无重复卡、无漏卡、无空窗被看见）。
- **剔除的失败帧 1 张**：`scroll/b_frame_135.xml`（57 B，内容是 `ERROR: null root node returned by UiTestAutomationBridge.` = uiautomator 偶发彻底失败，`d41d8cd9` 是空输入的 md5）。按「短帧剔掉再判读」的既有口径**不计入落地数**；滚动连续性用相邻帧佐证——`b_frame_120`(2a94fd26) 与 `b_frame_150`(77a218e8) 分档签名互不相同且都与 Round A 对上，中间没有停顿。Round A 同档（n=135）是有效帧 `1c816226`，所以跨包对照的口径是 **21/22 档**。

### P3 滚到最后一条（2/2，且与旧包页底像素级相同）

- 到底判据：`scroll/b_bottom_094020/094027` 两份 xml 逐字节相同、png md5 相同（`714c838d…`）= 无可滚位。**这个 png md5 与 Round A 页底的 png md5 完全相同** ⇒ 新旧两包在页底是**像素级一致**的。
- 结构性对照：把两份页底 dump 按节点摊平（各 52 行），**差异只有第 1 行 XML 声明和末行的采集噪声**，节点行 2–51 一字不差。
- 末帧 7 张 = 倒数第二行 4 张 + 末行 3 张，与 `snap.db` 旧口径排序第 **1289–1295** 位逐字相同（`开国领袖毛泽东/绝地刀锋/龙城1937/狙击部队` + `虎口拔牙/我是传奇/虎刺红`；表头 1295 = 4×323+3 ⇒ 末行 3 张、不截断）。

### P4 网格深处进详情 → 返回首页（1/1，验 R5）

- 走位：焦点在末行最右一张《虎刺红》（= 目录第 **1295** 条，最深下标）→【确定】进详情（`p4_detail_094238.xml` 标题「虎刺红」、`开始播放`/选集齐全）→【返回】。
- 断言 ✓：返回后整屏仍是同一批卡（15 个 texts 逐字相同），焦点回到 **grid-40**（《虎刺红》的目录 id=40），日志直接读到
  `HomeFocus: restore 结束 landed=true attempts=1 key=grid-40 req=ok`——**一次就落地**，且页没被打回顶部。
- 视口做了 133px 的补正：进详情前那张卡的下沿被视口裁掉（title 落在 `[1133,1062][1253,1080]`），返回后整卡完整可见（`[1133,929][1253,977]`），其余列 x 不变 ⇒ 这是「先滚后聚焦」把目标卡**请进可视区**的正常表现，不是回顶。
- 顺带证明：往返一趟之后下标 1295 仍在分页窗口里、卡面取得到（没有变成灰底占位）。

### P5 回顶按钮（2/2，验第 7 处依赖）

- 【右】可达 ✓ 焦点落在 `[1635,920][1871,1013]`、子节点 `text="回到顶部"`（`p5_right_094340.xml`）。
- 【左】回到进按钮那一行最右一张 ✓ 焦点回到 `[961,254][1425,989]` = 《虎刺红》那张卡（`p5_left_094345.xml`），与按【右】之前逐字同位。

### P6 横向栏按【下】落进网格首行首张（1/1，验 `HomeRailFocus`）

从绝对页顶（焦点在顶栏【设置】`[1734,0][1882,87]`）连按 4 次【下】，逐步记录落点（`p6walk_1..4_*.xml`）：

| 第几下 | 落点 | 内容 | 判定 |
|---|---|---|---|
| #1 | `[42,122][1878,612]` | 轮播大卡 | 顶栏→轮播 |
| #2 | `[719,568][1052,1080]` | 继续观看《铁血风尘》 | 轮播→继续观看（走几何搜索，非本次改造范围） |
| #3 | `[33,568][366,1080]` | 最新入库首张《走过万水千山》(id **1774**) | 日志 `railDown#1 目标=latest-1774 item=3 … landed=true` |
| **#4** | **`[29,0][493,714]`** | **网格首行首张《弹孔》** | 日志 `railDown 目标=grid-1738 item=5 … landed=true` |

- 《弹孔》= `snap.db` 旧口径排序的**第 1 条**（id 1738，军旅），首行其余三张 `女子军魂/女子特战队/蓝盔特战队` = 第 2–4 条 ⇒ 落点确实是「网格首行首张」。
- **两处要写清**：① 设计文档 §8.4 的 P6 原文是「轮播/最新入库按【下】」，但 `HomeRailFocus.landing` 只接管 `resume-`/`latest-` 两个前缀，轮播不在接管名单里（#2 那一跳是几何搜索的既有行为），**文档这一格措辞偏宽**；② 首跳每次都先出一条 `req=IllegalStateException evented=false landed=false`、第二跳 `req=ok … landed=true`——**Round A 旧包同一位置（08:23:29）有一模一样的两行**，所以这是既有的重试路径，不是分页引入的。

### P7 退后台再回前台（1/1，验 R4）

- 走位：页底焦点《虎刺红》→【HOME】（`mCurrentFocus` 确认到了 `com.android.launcher3`）→ `am start` 回前台。
- 断言 ✓：pid 不变（2781），回前台帧 `p7_foreground_094422.png` 的 md5 与退后台前那一帧 **`f8520f9c…` 完全相同**、15 个 texts 逐字相同、焦点仍是 `[961,254][1425,989]` ⇒ quietRefresh 没有把滚动位与焦点打回顶部。
- 口径注记：成对截图 md5 相同在这里是**期望结果**（判据是「不该变」），与「按键没落地」那条反着读。

### P8 / P9 / P10 覆盖口径

- **P8 本机未覆盖**：快照里 `finished` 判定为 0 条（基准表第 2 行），造不出「已看完的剧不上网格但仍留在继续观看栏」的现场；要造得完整播完一集，会顺带改片库（红线：不为凑证据写设备库）。既有取证引用 2026-10-18 r5-ld 轮（`project-home-nav-rulings-20261018`：HIST-4/片尾写 finished 已在设备上验过）。
- **P9 = P1–P3 同源**：本轮装的就是 `assembleRelease` 出的正式包（R8 已开），不另开一轮。
- **P10 = Round A**，只跑了 P1–P3 三格。**P4–P7 没有旧包读数** ⇒ 这四格只能说「新包上判据成立」，不能说「与旧包逐字相同」（P4/P5/P6 有日志与几何锚点可核，P7 只有新包一侧）。下一轮若要把 P10 补全，得再开一个纪元装旧包重跑 P4–P7。

### 崩溃、堆与 R2

- crash 缓冲 `FATAL EXCEPTION` = **0**（P1–P7 全程复数时点复核）；主缓冲 `PagingSource|SQLiteException|ANR in com.redtv` 命中 = **0**。
- Dalvik 堆，页底同位置三采样（列序每次按原始行核对：`$3=Pss $7=Heap Size $8=Heap Alloc`）：

  | | Pss | Heap Size | Heap Alloc | TOTAL Pss |
  |---|---|---|---|---|
  | Round A（旧包，全量载入） | 8421/8417/8421 kB | 18114/18113/18112 kB | **9057/9057/9056 kB** | 未采 |
  | Round B（新包，分页窗口） | 7057/7057/7061 kB | 14658/14658/14658 kB | **7329/7329/7329 kB** | 64473/64477/64481 kB |

  ⇒ 页底堆占用 **Heap Alloc −19.1%（9057→7329 kB）、Heap Size −19.1%（18114→14658 kB）**，方向与本轮目标一致。
  Round A 侧没采 TOTAL Pss，所以总量只能给新包单侧读数，不做跨包总量对比。
- **R2（加载次数有界）没有设备直读**：分页路径不打日志（`CatalogPaging.kt` 内无 `Log.`，实测设备日志里也没有任何 Paging 字样——只有焦点侧的 `HomeFocus`）。只能这样承接：① 正证在 JVM 单测（`CatalogIdPagingSourceTest` 的加载次数有界用例 + 六条变异取证）；② 设备侧做**间接**读数——静置页底 60s 无按键，`dumpsys cpuinfo` 采样 4 次 = **1.6% / 1.6% / 1.6% / 0.3%**（见 `idle_cpu_roundB.txt`），无持续重载的迹象；三条 `faults` 计数在不同窗口行之间跳变，不足以做精确断言。**这条不算把 R2 证明到了设备上，别在文档里写成"设备已验证"**。
- 一条未归因的观察：`09:44:45 System.err: java.io.InterruptedIOException: interrupted`，时刻正对着【回到顶部】按下那一帧（随后 `回顶聚焦 idx=0/9 scroll=0 req=ok`）。猜测是快速跳回顶部时取消在途图片请求，**未经证实**，且 Round A 的采集窗没覆盖回顶动作、无法对照。crash=0、UI 无异常。

### 归档注记（提交范围）

- **`db-snap/snap.db`（80,080,896 B，md5 `eb99d7f43d5d079730b6eaca48c9a2ed`）不进 git**：它是整份设备库的副本，历史上没有任何 evidence 目录收纳过 `.db`
  （`git ls-files docs/superpowers/specs/evidence | grep '\.db$'` 回 0；仓内最大的跟踪件是 `app/src/main/assets/redtv.db` 15 MB，那是出货件不是取证件）。
  80 MB blob 一旦进历史就删不干净，所以只把**这份汇总 + 全部截图/dump/日志件**提交，快照留在本机原位。
  需要复算基准数时按 Round A 的手法重拉一次：`adb -s <雷电> exec-out "cat /data/data/com.redtv.tv/databases/redtv.db" > snap.db`（**必须 `exec-out`，shell 通道会把二进制转成 CRLF，sqlite3 报 malformed**），
  再用 `platform-tools/sqlite3.exe -readonly` 跑 `db-snap/counts.sql`。
- 快照旁挂的 `snap.db-shm` / `snap.db-wal`（我直查时 SQLite 留下的侧件，wal 为 0 B）已清掉，清理后 `snap.db` md5 复验不变。

### 收工核对

- 门禁读数（2026-10-23 10:01 复跑，当场取证）：`:app:testDebugUnitTest` **680 tests / 0 failures / 0 errors / 0 skipped**（74 个套件；结果件时间戳 10-22 22:16，晚于最后一个源文件改动 22:15，且 Gradle 复跑判 `UP-TO-DATE` ⇒ 这份读数对应当前工作树）；`:app:lintRelease` **0 error**（warning 本次读数 13，按 R-3 裁定不做基线）；`:app:assembleDebug` BUILD SUCCESSFUL。
- 交付包件：`app/build/outputs/apk/release/app-release.apk` 22:26 出，8,181,101 B / md5 `fcf51f66050c3f122526149956e8716f`，与设备 `base.apk` 逐字节相同（本轮唯一被设备认过的包）。
- 无后台 `logcat` 重定向残留：`Win32_Process` 里只剩 adb fork-server（pid 1584），分段读数全部用 `logcat -c` 起手 + `logcat -d --pid=` 取。
- 全程未 `push`、未打 tag、未改 git config、未 bump 版本号；设备仍停在 Round B 的新包上。
