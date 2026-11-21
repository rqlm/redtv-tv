# redtv-tv 项目说明（源码 / 接口 / 功能 / 已知问题）

> 对应版本：**v0.4.79-offline（versionCode 83）**
> 文档更新日期：2026-11-01（首次生成 2026-10-22）
> 适用对象：接手源码的开发者、内容维护者、需要了解采集接口与播放链路的验收人
>
> 本文描述的是 §2 那个**交付包**（tag `v0.4.79-offline`）的源码与行为；§2 表已同步到本版读数，
> 逐条改动与设备轮取证读数以 `RELEASES.md` 的 v0.4.79-offline 段为准。
> **注意**：本文功能明细章节里 §3/§5–§7/§9–§11 仍早于 v0.4.79 的六项交互改动（#2/#3/#5/#6/#7/#8），那几处的行为口径以 RELEASES + 本仓源码为准，正文尚未逐节重写；§4 与 §8 涉及这六项的行为正文已在本批同步。

> ## ⚠️ 本文件 §3–§11 为过期读数（2026-11-06 挂牌）
>
> 本文最后一次整篇校订是 2026-11-01，对应 tag `v0.4.79-offline`（落在 2026-11-01 15:07:48，c255821）。
> 挂牌当时（`0baea8b` 入库之前）实跑 `git rev-list --count v0.4.79-offline..HEAD` = **11**；这个数是活的，本牌自己入库后就已经变大，要现行值请重跑该命令、不要引用下面的历史读数。
> 那 11 个提交里至少这三批改了行为而**未进本文正文**：
>
> - `5a0b17f` 主线程取库封顶 + release 日志剥离（v/d/i 三级）+ mapping 可还原归档 —— 影响“能不能在日志里读到取证行”；
> - `fb49b5f` 首帧门闩对齐实测 9.81s、补拉等待加封顶 —— 影响启动时序口径；
> - `f24d10f` / `b2133ee` 设置页金框与焦点动画、卡片标题底色动态化 —— 影响交互与取色描述。
>
> **现行值请看下列文件，不要引用本文 §3–§11 的读数做决策**：
>
> - `RELEASES.md` 的 2026-11-06 收口段（门禁读数、设备轮取证、APK↔commit 对照表）；
> - `docs/DEPLOY-TV.md`（装机・取证・门禁的可执行流程，含快门禁与全量门禁的分工）；
> - `docs/offline-repo-manifest.md`（依赖坐标现行版本台账；§2 表中 Media3 版本读数以该清单为准，升级合入交付线前本文不改）。
>
> 本牌只标“哪里过期”与“去哪里读现行值”；逐节重写另有记账，见 `audit-report-2026-11-05.md` 的 P1-7（◐ 部分）——该报告目前**只在工作区、未入库**，读不到时以本节上方的指针为准。

本项目是一个**无服务器的 Android TV 单机影视 App**：影视数据通过苹果 CMS（macCMS V10）采集接口
拉取并存入设备本地 Room 数据库，播放走第三方 HLS/MP4 地址，不依赖自建后端。
内容面向红色主题（抗战、革命历史、军旅等）影视，非红色条目在采集与复查环节被过滤或人工清退。

---

## 1. 项目概览

| 项目 | 内容 |
|---|---|
| 应用安装显示名 | **简单点**（`app/src/main/res/values/strings.xml` 的 `app_name`，经 `AndroidManifest.xml` 的 `android:label` 打进 APK；电视桌面与设置里看到的就是这四个字） |
| 应用包名 applicationId | `com.redtv.tv`（`app/build.gradle.kts`） |
| 仓库 / 工程名 | `redtv-tv`（`settings.gradle.kts` 的 `rootProject.name`；归档产物 `release/redtv-tv-v<版本>.apk`） |
| 内容定位（副标题） | 红色主题（抗战 / 革命历史 / 军旅）Android TV 单机影视客户端 |
| 形态 | Android TV / 电视盒子，横屏，遥控器操作 |
| 架构 | 单机离线：Kotlin + Jetpack Compose + Room + Media3 + WorkManager |
| 服务端 | 无。采集、入库、选线、播放全部在设备本地完成 |
| 数据来源 | 19 个内置 CMS 采集接口（可自行添加），第三方视频地址 |
| 预置片库 | `app/src/main/assets/redtv.db`，首次安装时复制到应用数据库目录 |
| 最低系统 | Android 5.0（minSdk 21）；主要验证环境为 Android 9（雷电模拟器） |
| 目标系统 | targetSdk 34 / compileSdk 34 |

**内容底线**：非红色主题一律不收；"在片单里"不构成保留理由；边界条目的最终裁决权在项目所有者。
代码中的分类器、黑名单、同名简介闸门、本地小模型都只是把这条底线工程化，不能替代人工裁决。

**命名口径**：上表四行是本仓唯一权威，`README.md` 的名称表与此逐项一致（同一份值、同一批出处）。
「简单点」＝装机显示名，「redtv-tv」＝工程名，二者并列不是笔误。改名必须四处同步——
`strings.xml` + 本表 + `README.md` + `RELEASES.md`——并重新出包；只改文档或只改安装包都会让口径分裂。

---

## 2. 版本与交付信息

| 项 | 值 |
|---|---|
| versionName | `0.4.79-offline` |
| versionCode | `83` |
| 交付 APK | `release/redtv-tv-v0.4.79-offline.apk` |
| APK 大小 | 31,467,845 字节 |
| APK MD5 | `796b060fae3b9c55b30b3603aec3a31c` |
| 预置片库 | `assets/redtv.db`，MD5 `a889748e64c84d3d59fc287ebdfcd5e0`（与 v0.4.78 交付包逐字节相同 ⇒ 本批一条内容都没动）；1345 行 / 活 872 / 墓碑 473 / 坏墓碑 0。文件字节数本轮未取，见 RELEASES v0.4.79 段 |
| 随包过滤模型 | `assets/filter_model.txt` —— v0.4.79 的逐字节读数本轮未取到，勿沿用旧版值；MOD-1 模型口径见 §11.4 与 RELEASES |
| Git 提交 | 轻量 tag `v0.4.79-offline` = 文档提交 `c255821`（bump 提交 `38d8b9f` 的下一条；tag 打在文档回写条、不在 bump 条）；上一版 v0.4.78-offline / versionCode 82 |
| 远端状态 | 未 push（2026-10-15 裁定不再同步 GitHub）。历史合线：2026-10-24 `master` 曾纯快进到 v0.4.73 落版提交 `1d801ac`，其后 `master` 只动文档与取证。判交付包口径以 tag 为准；核对代码态用 `git diff --name-only v0.4.79-offline..master -- app/src` |

> 判断设备上装的是不是这一版，只看 **APK 的 MD5**（版本号可能因重打包而说谎）。
> 取法：`adb shell pm path com.redtv.tv` → `adb pull <base.apk>` → 本机算 MD5。
> 不要用 `adb exec-out cat` 取包（二进制经 shell 通道会被改写）。

---

## 3. 技术栈与工程结构

### 3.1 技术栈

| 层 | 组件 |
|---|---|
| UI | Jetpack Compose（BOM 2024.02.00）、Material3、Navigation Compose 2.7.7 |
| 状态 | ViewModel + StateFlow，单向数据流 |
| 数据库 | Room 2.6.1（KSP），DB version 2，schema 导出到 `app/schemas/` |
| 播放 | Media3 1.2.1（ExoPlayer / HLS / UI） |
| 异步 | Kotlin Coroutines + WorkManager 2.9.0 |
| 网络 | OkHttp 4.12.0（统一 `HttpClient` 单栈） |
| JSON | kotlinx.serialization-json 1.6.2 |
| 图片 | Coil 2.4.0 |
| 构建 | AGP 8.2.2、Kotlin 1.9.22、Gradle 8.7、JDK 17 |

### 3.2 目录结构

```
redtv-tv/
├── app/
│   ├── src/main/
│   │   ├── AndroidManifest.xml
│   │   ├── java/com/redtv/tv/
│   │   │   ├── MainActivity.kt / RedtvApp.kt / ServiceLocator.kt
│   │   │   ├── core/
│   │   │   │   ├── data/          # 本地仓库、片库备份/恢复、启动迁移、去重
│   │   │   │   ├── data/local/    # Room 实体、DAO、数据库、迁移
│   │   │   │   ├── player/        # 线路测速、HLS 中插广告识别
│   │   │   │   ├── spider/        # CMS 抓取、采集轮、过滤闸门、本地模型
│   │   │   │   └── util/          # HTTP、日志脱敏、错误分类、网络监听
│   │   │   ├── feature/
│   │   │   │   ├── home/          # 首页：轮播、继续观看、全部影视、搜索、回顶
│   │   │   │   ├── detail/        # 详情页：线路、选集、续播、测速
│   │   │   │   ├── player/        # 播放器：看门狗、快进、广告跳过、片尾
│   │   │   │   └── settings/      # 设置六个分组、采集复查页、添加接口
│   │   │   └── ui/                # 导航、通用组件、主题
│   │   ├── assets/                # 预置片库、过滤模型、豆瓣教材、封面
│   │   └── res/                   # 图标、banner、字符串、主题
│   ├── schemas/                   # Room schema（1.json / 2.json）
│   ├── src/test/                  # JVM 单元测试
│   ├── src/androidTest/           # Room 仪器测试（注意：护片库不能跑 connectedAndroidTest）
│   ├── build.gradle.kts
│   └── proguard-rules.pro
├── tools/trainer/                 # 电脑端模型训练器（不参与 APK 打包）
├── gradle/wrapper/                # Gradle 8.7 wrapper（含 SHA-256 校验）
├── docs/
│   ├── PROJECT_GUIDE.md           # 本文
│   ├── route-d-library-backup.md  # 片库备份/恢复路线与验证记录
│   ├── screenshots/               # 7 张界面截图（本地档案，不入库）
│   └── superpowers/               # 规格、计划、审查报告（非证据）
├── RELEASES.md                    # 逐版本发布记录、门禁与验证结论
├── settings.gradle.kts / build.gradle.kts / gradle.properties
└── release/                       # 交付 APK（源码包只收录当前版本）
```

---

## 4. 功能清单

### 4.1 首页

- **顶部轮播**：精选红色影视大卡轮播；已看完条目会被过滤。
- **继续观看**：按最近观看排序（最多保留 20 部）；末集看过 85% 视为看完，不再出现在该栏。
- **全部影视**：整页一个 `LazyColumn`，每行 4 张卡片，支持大量条目滚动与回收。
- **卡片标题条（需求#2，10-31 批次）**：海报卡的标题始终压在一条固定白底上、聚焦与否都在；聚焦态只加
  一圈金色细描边，**不再有白色整卡大描边**（口径见 `VideoCardStyle`）；长标题 marquee 仍只在聚焦时启动。
  *（行为读数：#2 属视觉类，11-01 设备轮 r4 已判 **PASS**，见 RELEASES v0.4.79 段。）*
- **搜索**：调用各源 `ac=videolist&wd=` 搜索，结果同样经过红线过滤与去重。
- **回到顶部**：下翻后出现悬浮按钮，遥控器可聚焦；回顶后焦点落在当前可见卡片。
- **冷启动焦点**：优先落在最近观看条目；Android 9 首次开机等焦点树未就绪的场景，
  由 Activity 级【确定】键续播兜底。

### 4.2 详情页

- 剧名、年份、地区、分类、简介、集数徽章。
- **线路选择**：按"主源优先、权重次之"排序；支持多线路切换。
- **选集**：按集号网格展示；已看过的集显示进度；点"看到此集"那一格会携带已存进度续播。
- **后台测速与排队（需求#3，10-31 批次）**：线路 ≥2 条时进详情页异步测速（单条 3 秒封顶、整轮 15 秒封顶、
  同一部 12 小时内不重测）。测速赢家把**最流畅的一条写高 weight 并覆盖默认选中**——用户 2026-11-01 裁定
  「最流畅覆盖记忆线路」（提交 `7cf3001`），**撤销了原先“上次真播过/用户手选的那条永久优先”**：记忆线路
  现在只决定测速出结果前那一瞬的起点。测速进行中点【播放】不再被丢弃，而是**先排队**（`speedTestGate` 门控，
  出结果或超时的 `finally` 必放行），门开后再按赢家线路起播。
  *（行为读数：11-01 设备轮 r4 判 **#3 PASS（正向）+ 1 处疑点未证**；测速突发对首页滚动的瞬时抢占、排队手感仍待复装机取证。）*
- 顶部有可见返回按钮，遥控器 BACK 行为与此一致。

### 4.3 播放器

- Media3 ExoPlayer，支持 HLS 与 MP4；起播前探测 `Content-Type` 区分类型。
- **起播看门狗**：单条线路 ≤15 秒未进入 READY 判失效并降权换线；整条起播链有约 19 秒总预算
  （`PlayStartBudget`，看门狗随该线已耗时收缩、下限一次 500ms 轮询）。
- **进度上报**：每 15 秒写入本地进度（含线路 key），返回详情页或重新进入可续播。
- **遥控器操作**：
  - 确定：暂停 / 播放
  - 左 / 右：快退 / 快进 15 秒（连按合并为一次跳转，气泡显示"分+秒"）
  - 上 / 下：切换上一集 / 下一集
- **HLS 中插广告跳过**：按播放表结构识别被一对孤立 `DISCONTINUITY` 夹住、时长 8~60 秒的片段；
  距片头/片尾 2% 以内不判，距拼接点不足 60 秒不判。不维护 URL 黑名单，画面内嵌水印无法处理。
- **片尾**：末集播完显示提示，3 秒后退回"进入播放器前的那一屏"；不会把片尾误报成"已暂停"。
- **错误页**：只有确认线路终态失败才展示错误/下架页；正常播放中不会叠加错误提示。
- **全线路判死退回（需求#5，10-31 批次）**：候选线路**全部连不上**（`noPlayableLine`，仅在候选集为空时置位，
  区别于“本集无其它线”“断网”两种不置位的情形）时，展示提示并在 3 秒后**自动退回详情页**（用户 11-01 裁定⑤
  「当所有的线路都无法播放时 退出播放器 回到详情页」）；这 3 秒内按【上/下】或错误页【确定】可截胡换线/重试。
  *（行为读数：11-01 设备轮 r4 判 **#5 PASS**，但错误页那 3 秒的成对截图未拍到，`r5b` 轮作废、修法已在 run3 落实，待下一设备轮补拍。）*

### 4.4 设置页（左列分组 + 右侧内容）

| 分组 | 能力 |
|---|---|
| 影视接口 | 查看 19 个内置接口与自定义接口；添加接口（仅接受 https 且可解析的 CMS 地址） |
| 已看完 | 查看已看完条目，可清除记录；栏内按【左】逐卡声明式落点（需求#7，见下方补充） |
| 采集复查 | 采后红线复查入口，显示待查数量；列表按两族措辞挂角标——新通道「模型判符合/待确认/不符合 · 符合度 N%」、旧 n-gram 通道「疑似非红 N% · 来路里的「片段」」，均带来源与入库时间；支持二次确认后清退 |
| 存储空间 | 清理海报图片缓存；显示片库数据占用（片库数据不可在此清理） |
| 片库备份 | 导出/扫描/恢复片库到 U 盘；恢复在开库前生效，并有门禁与自验 |
| 关于 | 应用名称（读 `R.string.app_name`，即「简单点」）、版本（读包自带 `versionName`，界面不写死）、接口说明；**内容为纯展示，焦点不进内容区**（需求#8） |

- **进入设置页的初始焦点（需求#6，10-31 批次）**：从首页进设置页后，焦点自动落到左列当前分组那一格，
  不必用户先按方向键。抢焦按 `SettingsRailFocus` 退避重试（预算 12 次、每次 `80×(n+1)` 毫秒，累计约 6.2 秒封顶）；
  拿到焦点或预算用尽即永久收手，绝不无限期跟用户抢焦点。
  *（行为读数：11-01 设备轮 r4 判 **#6 PASS（1 正向 + 1 负向对照）**；焦点实际落点只有雷电 uiautomator 量得到。）*
- **已看完栏按【左】（需求#7，10-31 批次 + 11-01 修复）**：栏内往左走由每张卡自己声明 `focusProperties { left = … }`
  ——非最左那张交左邻那张卡，最左（index 0）交左列当前那一格；右栏那颗共用预览处理器只在“焦点根本不在这栏卡上”
  时才接管交回左列（BUG-1 出口），并按 `effectiveFocusedIndex` 做**跨 Tab 陈旧焦点防护**（不在“已看完”Tab 时位次一律按 -1）。
  *（行为读数：11-01 设备轮 r4 判 **#7 FAIL**（按键派发里 `card.requestFocus()` 静默无操作），已由 `6032727` 改为声明式；
  跨 Tab 防护为其后续代码面补充。**修复尚未复装机**，“按左落左邻卡”正向与“切 Tab 后按左回左列”负向均待雷电设备轮取证；
  JVM 侧仅能验 `cardLeft`/`shouldInterceptLeft`/`focusedIndex`/`effectiveFocusedIndex` 四个纯函数。）*

### 4.5 采集与内容过滤

- 19 个内置 CMS 源；WorkManager 调度，正常间隔 ≥6 小时，上一轮部分失败时 30 分钟后补跑。
- 单次系统任务有 600 秒硬限时，采集按"分段 + 游标"续跑，下一段接着上次的位置。
- 分页按"站 × 分类"记录时间水位线，避免源站插入新片导致按页号重采漏采。
- 播放期间采集自动避让（每页 1.5 秒），空闲时每 10 页歇 500 毫秒。
- 入库前的闸门：红色主题分类器、负面片名黑名单、同名不同物简介闸门、预告物料过滤、
  去重（片名+年份指纹）、本地小模型（默认只排序不拦截）。
- 所有写库路径统一经过 `SpiderWriteGate`，避免采集、回填、清退互相覆盖。

### 4.6 片库与备份

- 预置片库：1345 行（872 部在架、473 条墓碑），101,880 条线路；
  墓碑用于防止已清退条目被采集重新带回。
- 片库只在数据库文件不存在时从 assets 复制，**覆盖安装不会重置用户片库**。
- 片库备份：导出到 U 盘 → 扫描 → 恢复；恢复前有写闸、复检、原库改名，失败可回退。
- `docs/route-d-library-backup.md` 记录了双机验证结论与未证明点。

---

## 5. 界面截图

截图采集于 **2026-10-22 16:23~16:27**，运行环境：雷电模拟器 / Android 9 / 1920×1080。
文件位于 `docs/screenshots/`。

**与发布记录的版本对应**：这 7 张随源码交付件 `redtv-tv-v0.4.72-source-and-docs-20261022.zip`
（当日 16:33 打包）一起出，对应 `RELEASES.md` 里的 **v0.4.72-offline / versionCode 76 / 提交 `150e3ec`**
（交付包 `release/redtv-tv-v0.4.72-offline.apk`，MD5 `b533adc5fe4f8e52bc1f092895b5733f`）。
支撑这条对应的是时间链——交付包 14:59 归档 → 截图 16:23~16:27 → 交付件 16:33 打包；
**截图当刻没有留"设备在装包 md5"的当场读数**，而本仓口径是判在装版本只认 APK md5（版本号会说谎），
所以这几张图当作**界面长什么样**的参考可以，当作**某个包的身份证据**不行。
需要把画面钉死到某个包时，按 §10 的设备轮重拍并附 `adb shell pm path` → `adb pull` → 本机 MD5 三件读数。
这 7 张 PNG 与交付件同批，**按用户 2026-10-23 裁定不进 git**（`docs/screenshots/` 已写进 `.gitignore`，
防的就是后续一次批量 `git add` 把它们误收进历史）——注意仓里的设备取证件 `docs/superpowers/specs/evidence/**/*.png`
反而是入库的，两者口径本就不同。
所以新克隆的仓库里下面这些 `![]()` 图片链接是空的，看图以交付件 `redtv-tv-v0.4.72-source-and-docs-20261022.zip`（17,358,872 B）里的 `redtv-tv/docs/screenshots/` 为准（7 张合计 4,417,448 B）。
要改成入库口径需用户重新裁定。

**v0.4.73-offline 是否还需要重拍**：不需要为了「界面变了」而重拍——2026-10-24 实跑
`git diff --name-only 150e3ec..v0.4.73-offline -- app/src/main/res app/src/main/assets` **输出为空（0 个文件）**，
本版没动任何图片、布局或文案资源；上面那条「不能当包的身份证据」的保留意见依然成立，钉包仍要走 `pm path` → `adb pull` → MD5 三件读数。

| 截图 | 内容 |
|---|---|
| `01-home.png` | 首页：轮播、继续观看、全部影视网格 |
| `02-settings.png` | 设置页：左列六个分组，右侧影视接口列表 |
| `03-detail.png` | 详情页：简介、线路、选集、继续播放 |
| `04-player.png` | 播放器正片画面（控件隐藏） |
| `05-player-controls.png` | 播放器控制条：片名、集数、进度、按键提示 |
| `06-review.png` | 设置-采集复查分组：待查数量与红线口径 |
| `07-review-list.png` | 采后复查列表：疑似角标、模型理由、来源、清退入口 |

![首页](screenshots/01-home.png)

![设置页](screenshots/02-settings.png)

![详情页](screenshots/03-detail.png)

![播放器](screenshots/05-player-controls.png)

---

## 6. 数据模型（Room，DB version 2）

Schema 文件：`app/schemas/com.redtv.tv.core.data.local.AppDatabase/2.json`

| 表 | 关键字段 | 说明 |
|---|---|---|
| `tb_video` | `id`, `title`, `year`, `area`, `category`, `cover_url`, `description`, `dedup_key`(unique), `remote_vod_id`, `source_site_id`, `type_name`, `red_theme`, `status`, `deleted` | 影视主表；`deleted=1` 的墓碑必须同时 `status=0` |
| `tb_play_line` | `video_id`, `source_site_id`, `line_name`, `episode_index`, `episode_name`, `play_url`, `weight`, `deleted` | 播放线路；索引 `video_id+episode_index`、`source_site_id+line_name`；无唯一索引 |
| `tb_watch_progress` | `device_id`, `video_id`, `episode_index`, `position_sec`, `duration_sec`, `line_key`, `update_time` | 观看进度；`device_id+video_id` 唯一；`line_key = sourceSiteId#lineName` |
| `tb_source_site` | `name`, `api_url`, `type`, `status`, `role` | 采集源；`role=0` 主源/独立源，`role=1` 备用源 |
| `tb_target_list` | `video_id`, `sort_order`, `status` | 推荐片单 |
| `tb_source_cursor` | `site_id`, `type_id`(联合主键), `category_name`, `newest_ms`, `deep_done`, `update_time` | 采集水位线；`type_id=0` 表示全站最新混排 |

**线路排序**：先按源的 `role`（0 在前），再按线路 `weight` 降序。
备用源的线路只在这部片没有任何主源线路时才顶上。

**权重衰减**：线路播放失败按 `WEIGHT_DECAY = 25` 降权；测速结果按排名加分，探活失败给负分。

---

## 7. 采集接口文档（CMS / 苹果CMS V10，TVBox type 0）

### 7.1 请求约定

所有内置源使用同一套接口参数，默认返回 JSON：

| 用途 | 请求 |
|---|---|
| 分类列表 | `<apiUrl>?ac=list` |
| 分类视频列表 | `<apiUrl>?ac=videolist&t=<typeId>&pg=<page>` |
| 搜索 | `<apiUrl>?ac=videolist&wd=<URLEncoder(关键词, UTF-8)>` |

说明：

- App 不传 `at=json`，依赖源站默认返回 JSON；若源站默认 XML，该源不可用。
- `pg` 从 1 开始；`t` 省略或为 0 时表示不限定分类。
- 接口地址统一走 `HttpClient.cmsGet`，带超时与 UA；日志中的 URL 会做脱敏。
- 解析失败、HTTP 非 2xx、空响应体都会被当成该源该页失败，不会写入半条数据。

### 7.2 内置接口地址（19 站）

| # | 名称 | 接口地址 | 角色 |
|---|---|---|---|
| 1 | 百度资源 | `https://api.apibdzy.com/api.php/provide/vod/` | 备用 |
| 2 | 火狐资源 | `https://hhzyapi.com/api.php/provide/vod/` | 备用 |
| 3 | 至臻非凡 | `https://cj.ffzyapi.com/api.php/provide/vod/` | 备用 |
| 4 | 天堂资源 | `https://caiji.dyttzyapi.com/api.php/provide/vod/` | 备用 |
| 5 | 量子资源 | `https://cj.lziapi.com/api.php/provide/vod/` | 备用 |
| 6 | 暴风资源 | `https://bfzyapi.com/api.php/provide/vod/` | **主源** |
| 7 | 茅台资源 | `https://caiji.maotaizy.cc/api.php/provide/vod/` | 备用 |
| 8 | 索尼资源 | `https://suoniapi.com/api.php/provide/vod/` | 备用 |
| 9 | 最大资源 | `https://api.zuidapi.com/api.php/provide/vod/` | 备用 |
| 10 | 闪电资源 | `https://sdzyapi.com/api.php/provide/vod/` | 备用 |
| 11 | 无尽资源 | `https://api.wujinapi.me/api.php/provide/vod/` | 备用 |
| 12 | 金鹰资源 | `https://jinyingzy.com/api.php/provide/vod/` | 备用 |
| 13 | 光速资源 | `https://api.guangsuapi.com/api.php/provide/vod/` | 备用 |
| 14 | 红牛资源 | `https://hongniuzy2.com/api.php/provide/vod/` | 备用 |
| 15 | 虎牙资源 | `https://www.huyaapi.com/api.php/provide/vod/from/hym3u8` | 备用 |
| 16 | 极速资源 | `https://jszyapi.com/api.php/provide/vod/` | **主源** |
| 17 | 樱花资源 | `https://m3u8.apiyhzy.com/api.php/provide/vod/` | **主源** |
| 18 | 魔都资源 | `https://www.mdzyapi.com/api.php/provide/vod/` | 备用 |
| 19 | 天涯资源 | `https://tyyszy.com/api.php/provide/vod/` | 备用 |

> 主/备只影响**选线排序**，不影响采集：19 站照常全量采集。
> 备用线路只在主源线路缺失时顶上（紧急兜底），不是默认播放来源。
> 源站地址可能变更或失效，可在设置页停用/新增；当前地址以 `DataInitializer.DEFAULT_SOURCES` 为准。

### 7.3 JSON 响应示例

> **以下为结构示意**，按苹果 CMS V10 字段口径构造，用来展示 App 实际读取的键，
> **不是任一源站的实时抓包**。真实响应还可能包含 `vod_en`、`vod_remarks`、`vod_lang` 等 App 不读取的字段。

分类列表 `ac=list`：

```json
{
  "code": 1,
  "msg": "数据列表",
  "class": [
    { "type_id": 1, "type_name": "电影" },
    { "type_id": 2, "type_name": "电视剧" },
    { "type_id": 3, "type_name": "综艺" }
  ]
}
```

视频列表 / 搜索结果：

```json
{
  "code": 1,
  "msg": "数据列表",
  "page": 1,
  "pagecount": 120,
  "limit": "20",
  "total": 2391,
  "list": [
    {
      "vod_id": 12345,
      "vod_name": "战旗如画",
      "type_id": 2,
      "type_name": "抗战剧",
      "vod_year": "2025",
      "vod_area": "中国大陆",
      "vod_pic": "https://img.example.com/cover/12345.jpg",
      "vod_time": "2025-08-01 10:00:00",
      "vod_play_from": "yhm3u8$$$dbm3u8",
      "vod_play_url": "第01集$https://cdn.example.com/1/index.m3u8#第02集$https://cdn.example.com/2/index.m3u8$$$第01集$https://cdn.example.org/1/index.m3u8#第02集$https://cdn.example.org/2/index.m3u8",
      "vod_content": "<p>剧集简介……</p>"
    }
  ]
}
```

空分类或没有结果时，`list` 为空数组；`pagecount` 缺失时 App 视为 `-1`（未知深度），
`pagecount=0` 表示该分类确实为空，两者走不同分支。

### 7.4 字段读取表

| 字段 | 类型 | 是否必读 | 用途 |
|---|---|---|---|
| `list[]` | array | 是 | 条目数组；缺失视为空 |
| `vod_name` | string | 是 | 片名；为空或缺失的条目直接丢弃 |
| `vod_id` | string/number | 否 | 源站 ID，写入 `remote_vod_id` |
| `type_name` | string | 否 | 源站一级分类名，仅落库留痕，不参与红线判定 |
| `vod_year` | string | 否 | 年份；用于展示与去重 |
| `vod_area` | string | 否 | 地区 |
| `vod_pic` | string | 否 | 海报地址；失效时由本地封面兜底 |
| `vod_play_from` | string | 否 | 线路名，按单 `$` 分隔 |
| `vod_play_url` | string | 否 | 播放表，解析见下节 |
| `vod_content` / `vod_blurb` | string | 否 | 简介；优先 `vod_content`，其次 `vod_blurb`，会去 HTML |
| `vod_time` | string | 否 | 源站更新时间，用于采集水位线；解析失败记 0 |
| `pagecount` | number/string | 否 | 总页数；缺失 `-1`，0 表示空分类 |
| `total` | number/string | 否 | 总条数；缺失 `0` |
| `class[]` | array | 否 | 分类表；兼容 `types[]` |

注意：**App 不读 `type_1` 作为分类依据**。早期以为源站有 `type_1`，实测真实键是 `type_name`；
把源站分类标签直接当红线判据会改变内容口径，须经内容负责人裁决，所以当前只留痕、不参与判定。

### 7.5 播放表解析规则

`vod_play_url` 是一个三层分隔的字符串：

1. **先按 `$$$` 分线路块**，与 `vod_play_from` 按单 `$` 切出的线路名一一对应。
2. **块内按 `#` 分集**。
3. **每集按首个 `$` 拆成"集名 + 播放地址"**（只拆第一处，地址里允许再出现 `$`）。

示例：

```
vod_play_from = "yhm3u8$$$dbm3u8"
vod_play_url  = "第01集$https://a/1.m3u8#第02集$https://a/2.m3u8$$$第01集$https://b/1.m3u8"
```

解析为：

| 线路 | 集 | 地址 |
|---|---|---|
| yhm3u8 | 第01集 | `https://a/1.m3u8` |
| yhm3u8 | 第02集 | `https://a/2.m3u8` |
| dbm3u8 | 第01集 | `https://b/1.m3u8` |

常见坑：

- 顺序反了（先按 `#` 再按 `$$$`）会把线路拼错，表现为大量假 404。
- 页面线路 `/play/<token>` 有时补 `index.m3u8` 可播，`/share/<hex>` 通常不可救。
- 首集 404 要用域根状态区分"零星缺片"和"分发域整体拒服"，不能只看单条 URL。

### 7.6 采集流程与水位线

```
WorkManager 定时触发
  → 逐源、逐分类读取接口（分页）
  → CmsFetcher 解析 list[]
  → 红线过滤 / 黑名单 / 简介闸门 / 预告过滤 / 去重
  → SpiderWriteGate 事务写入 tb_video + tb_play_line
  → 更新 tb_source_cursor（按 vod_time 的水位线 + 是否铺到底）
  → 600 秒分段结束，保存游标，下一段续跑
```

- 单轮采集可能跨越多个 600 秒工单，界面上看到"部分完成"是正常现象。
- 采集窗口按接口自报的页数铺到底；源站自报的 `total`/`pagecount` 只能当线索，
  实际深度以逐页翻到的结果为准。
- 采集只新增/补充线路，不删除用户已清退的条目；墓碑与黑名单负责防回采。

### 7.7 内容过滤闸门（按执行顺序）

1. **红色主题分类器**：以剧名、简介、集数、敌人实体词等判抗战/革命/军旅形态。
2. **负面片名黑名单**：命中即拒；裸词连坐需同时核对片单标题，避免误杀（如"血战到底"）。
3. **同名不同物简介闸门**：同名但简介证据不符时拒收，防止翻拍/综艺/短剧混入。
4. **预告物料过滤**：预告片、花絮、片段等非正片形态拒收。
5. **去重**：片名归一化 + 年份指纹；跨源重复合并线路，不重复建片。
6. **本地小模型（MOD-1）**：简介为主的 2/3/4 字 n-gram 统计分类器（题名 n-gram 只做兜底：模型无简介通道，或简介有效字数 < 30 时退回题名），输出"非红置信度"与命中片段；
   出厂 `block_threshold = 1.01`，即**阶段二恒关闭**，当前只用于采集复查页排序与角标，
   不参与入库拦截。评分理由可追溯到具体字片，便于人工复核。
7. **人工复查**：设置 → 采集复查，按疑似度排序，逐条查看证据后清退（二次确认）。

---

## 8. 播放流程

### 8.1 详情页选线

```
进入详情页
  → 读取 tb_play_line（按 source role ASC, weight DESC）
  → 记忆线路（tb_watch_progress.line_key）只决定测速出结果前那一瞬的起点
  → 线路 ≥2 条：后台测速（单条 3s、整轮 15s 封顶、同部 12h 不重测）
      → 赢家写高 weight 并覆盖默认选中（7cf3001：撤销“手选/上次真播永久优先”）
  → 测速未完成时点【播放】：speedTestGate 先排队，出结果/超时的 finally 必放行后按赢家起播
```

### 8.2 起播

```
点击播放
  → 取播放地址
  → 探测 Content-Type（HLS / MP4）
  → ExoPlayer 准备
  → 单条看门狗 ≤15s（整链总预算约 19s）：未 READY 视为线路失效
      → 降权该线路 → 自动切下一条
  → 候选全部连不上（noPlayableLine）：提示后 3 秒自动退回详情页（需求#5）
```

### 8.3 播放中

- 每 15 秒写入一次进度（集号、秒数、总时长、线路 key）。
- 左右键 ±15 秒；连按合并成一次跳转，气泡显示落点（分+秒），恢复播放即收起。
- HLS 播放表会被抽样检查，命中"孤立 DISCONTINUITY 夹住的 8~60 秒片段"时跳过广告段。
- 暂停状态只由用户主动暂停决定；缓冲、片尾不算"已暂停"。

### 8.4 失败与换线

- 起播超时、播放器错误、缓冲窗口累计异常 → 当前线路降权 → 尝试下一条。
- 所有候选线路都连不上（`noPlayableLine`）→ 提示并在 3 秒后自动退回详情页（需求#5）；若只是本集无其它线或断网则不置该位、
  不自动退回，错误页可返回、不覆盖正常播放画面。
- 视频被下架/不存在 → 展示下架页，而不是无限重试。
- *（§8 各流程为代码面口径；起播时序、全线路退回、测速排队手感等行为读数本轮未跑设备轮，
  除上文已标 r4 实跑结果者外，均待雷电 25060RK16C 复装机取证。）*

### 8.5 片尾

- 末集播放结束：写入 `finished` 状态，提示 3 秒，然后退回"进入播放器前的那一屏"。
- 非末集结束：按选集顺序进入下一集。
- 已看完条目从首页轮播与继续观看栏移除。

---

## 9. 构建、签名与安装

### 9.1 环境要求

- **JDK 17**（版本不对会在 `settings.gradle.kts` 的闸门直接失败）。
- Gradle 使用仓库自带 wrapper 8.7（带 SHA-256 校验），不要升级。
- Android SDK：compileSdk 34 / build-tools 按 AGP 8.2.2 要求。

每台机器把自己的 JDK 17 写进**仓库外**的 `~/.gradle/gradle.properties`：

```properties
org.gradle.java.home=C:\\path\\to\\jdk-17
```

### 9.2 常用命令

```bash
# 首次构建需要联网拉依赖；依赖就绪后一律加 --offline
bash ./gradlew --offline :app:assembleDebug
bash ./gradlew --offline :app:testDebugUnitTest
bash ./gradlew --offline :app:lintRelease
bash ./gradlew --offline :app:assembleRelease

# 模型训练（电脑端，不参与 APK）
bash ./gradlew --offline :tools:trainer:train

# MOD-1 人工裁决窗口，连设备、起本机 8777
bash ./gradlew --offline :tools:trainer:review
```

### 9.3 签名

- release 签名配置从**仓库外**的 `~/.gradle/redtv-signing.properties` 读取：
  `storeFile`、`storePassword`、`keyAlias`、`keyPassword`。
- 仓库内**不包含** keystore、口令或签名配置。
- 缺少签名配置时 release 任务会直接失败，不会产出未签名包。
- 更换签名密钥会改变应用身份，需要按 `RELEASES.md` 记录的路线迁移片库与 `device_id`。

### 9.4 安装

```bash
adb install -r release/redtv-tv-v0.4.73-offline.apk
```

- 覆盖安装不会重置片库。
- 卸载或 `pm clear` 会清空本地片库与观看记录；操作有数据的设备前必须先做已验证的备份。
- 电视/盒子需允许"未知来源应用"安装。

---

## 10. 测试与门禁

| 项 | 口径 |
|---|---|
| JVM 单元测试 | v0.4.73 打版时 82 个套件（app 76 + trainer 6）、756 个用例（706 + 50）全绿，实跑读数见 `RELEASES.md` 对应版本段 |
| lintRelease | 只看 **error 是否为 0**；warning 数不做基线、不为清零改代码 |
| 构建 | 必须 `bash ./gradlew --offline ...`，Gradle 8.7 + JDK 17 |
| 设备验证 | 设备行为类改动须报"版本 × 机型 × 轮次 × 落地数"，每轮独立 logcat + 带时间戳截图 |
| 护片库 | **禁止**在有真实数据的设备上跑 `connectedAndroidTest`；SQL 校验用"预置库副本 + node:sqlite 离线验真" |
| 生成件跨件互校 | `bash ./gradlew --offline :tools:trainer:review --args="--hygiene"`（fatal 非零退出） |

> 详细发布记录、每个版本的修复项与验证缺口见 `RELEASES.md`。

---

## 11. 已知问题与限制

### 11.1 验证覆盖

- **真机验证为 0 台**：目前只在雷电模拟器（Android 9）上做过完整设备轮；不同厂商电视的
  WebView、解码器、遥控器键值可能存在差异。
- Android TV 模拟器的部分读数已作废（2026-10-19 起设备裁定只用雷电）。
- 冷启动焦点、播放器时序等行为类修复，单次成功不算通过，需多轮复验。

### 11.2 内容与采集

- **采后复查仍有大量待人工裁决条目**：截图时设备上显示 417 部待查；该数字会随采集变化，
  不是固定缺陷数。边界内容最终由项目所有者裁决。
- 19 站中有 **7 站的搜索通道不可用**（SRC-3 实测）；搜索只覆盖其余源，且结果仍走红线过滤。
- 源站地址、分类结构、播放地址随时可能变化；失效线路会被降权，但无法保证所有条目始终可播。
- 单轮采集受系统 600 秒任务上限约束，首轮全量采集需要多段续跑，耗时较长。
- 采集期间如果正在播放，采集会自动降速避让，进一步拉长采集时间。
- 片库只在**首次安装**时从 assets 复制；升级安装不会更新预置片库（避免覆盖用户数据），
  需要新片库时走"片库备份/恢复"或重新安装。

### 11.3 播放

- HLS 中插广告只能按结构识别，**无法保证 100% 跳过**；贴片广告、画面内嵌水印、
  非标准拼接的广告无法处理。
- 广告识别只针对 HLS；MP4 源不做广告处理。
- 线路可用性依赖第三方 CDN；同一部片的不同线路可能同时失效。
- 部分源站的播放地址带防盗链或地域限制，App 不做破解，只做线路降权与切换。

### 11.4 本地模型（MOD-1）

- 出厂阈值 `block_threshold = 1.01`，**阶段二（入库拦截）恒关闭**；当前只做复查页排序与角标。
- 模型以简介 n-gram 为主、题名 n-gram 只兜底，不理解剧情，不能替代人工裁决；训练语料来自历史人工标注，
  对新型命名（谐音、拼音缩写、外语标题）覆盖有限。
- 模型文件缺失或损坏时自动退化为"永不拦停"，不会误杀，但也不会提供排序信号。

### 11.5 工程与交付

- 交付包提交已打轻量 tag `v0.4.79-offline`（= 文档提交 `c255821`）、**未 push**；GitHub 远端按 2026-10-15 裁定不再同步（本轮未探测远端，不声明其当前状态）。
- 源码包**不包含**：`.git`、构建产物、`.test` 证据、`docs/superpowers/specs/evidence`
  下的二进制证据（约 413MB）、历史版本 APK、签名密钥与 `local.properties`。
- 图片证据与逐轮 logcat 保留在开发机的 `.test` 与证据目录，不在本源码包内。
- `local.properties` 需按本机 SDK 路径自行生成。

### 11.6 合规与版权

- 本项目为公益性质的聚合客户端，**不存储、不转码、不分发视频文件**；所有视频地址来自第三方
  CMS 接口，版权归原权利人所有。
- 接口地址与示例仅用于技术说明；上线或分发前请自行确认当地法律与授权范围。

---

## 12. 相关文档

| 文档 | 内容 |
|---|---|
| `README.md` | 快速上手与构建入口 |
| `RELEASES.md` | 逐版本发布记录、门禁读数、验证结论与已知缺口 |
| `docs/route-d-library-backup.md` | 片库备份/恢复路线、双机验证与未证明点 |
| `docs/superpowers/specs/` | 功能规格（本地模型、首页网格等） |
| `docs/superpowers/plans/` | 实施计划与任务拆分 |
| `docs/superpowers/reviews/` | 双轴代码审查报告 |
| `app/schemas/` | Room 数据库 schema（版本 1 / 2） |

---

*本文档随源码交付件 `redtv-tv-v0.4.72-source-and-docs-20261022.zip`（17,358,872 字节）首次提供，
2026-10-24 起交付口径更新到 **v0.4.73-offline**（本版未重新打源码交付件）。接口地址、版本号、MD5 等事实以
`DataInitializer.kt`、`app/build.gradle.kts`、`release/` 与 `RELEASES.md` 为准。*
