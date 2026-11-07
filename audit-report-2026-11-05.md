# 简单点（com.redtv.tv）系统性审计报告

- **审计日期**：2026-11-05
- **审计对象**：`redtv-tv/`（Gradle 多模块工程，交付口径 v0.4.79-offline / versionCode 83 / HEAD `f24d10f`）
- **取证方式**：全部结论来自本会话实跑的只读取证脚本（落盘于 `.test/audit1105/`）与设备 logcat 存档，无推测值
- **复跑入口**：`.test/audit1105/s1_code.ps1` … `s13_deps.txt`、`f1_loglevel.txt` … `f5_d.txt`；短期修复取证入口 `docs/superpowers/specs/evidence/2026-11-05-shortfix-device/`
- **回写记录**：11-05 初稿（485 行）→ 11-06 09:00 回写（新增 §3.1.5 落地实录、§二 处置台与 P1-10、§四 状态回写、§六 W46 实际分比、§七 四条自更正、§八 进度注解、附录取证脚本表）→ **11-06 14:55 二次回写**（P1-10 与新增 **P1-11** 当场修完并入库、§3.1.5 新增 S-5、门禁台账改三次实跑 **1,053 例**、§四 第 2/4 行、§五 新增 R11/R12、§六 回头补锅 0.7 人日、§七 新增两条自更正、§八、附录）。实施与取证**分三个时段、跨过午夜**进行：11-05 20:30–21:05 主时段（代码 + 10 轮设备 + 首轮门禁），11-06 08:10–08:50 收口段（S-4 与 .gitignore + 两道门禁），11-06 14:10–14:55 补锅段（P1-10/P1-11 两次 TDD 闭环 + 从仓库 blob retrace）→ **11-06 17:40–19:15 增量轮**（P1-1 门闩、P1-5 快门禁正反两向实证、P1-7/P1-9 文档与对照表；两笔提交 `fb49b5f` / `e4fb433`）→ **11-06 20:00–20:56 收口段**（时段以两笔提交 20:54 / 20:56 为时间锚；四项用户裁决执行：备份先行产出可验证当日件并四重对账、GUIDE 挂过期牌、tag 与联网口径定终态；新发现并修完 **P1-12**：`AppDatabase.kt` 的 `identity_hash` KDoc 口径错，已走完整 TDD）→ **11-06 21:00–21:05 四次回写**（P1-7 挂牌自身返工：写死的活数改标历史读数、悬空指针补明、本报告的 21:20 未来时戳按 `git log` 校正；提交 `83a8dbd` / `00b9e3d`，两道门禁 21:02 / 21:04 重跑）
- **五节对应关系**（用户指定结构 ↔ 本文章节）：一→§一、二→§二、三→§三、四→§四、五→§五；另加 §0 边界、§六 甘特、§七 自更正、§八 结论四个补充节

---

## 0. 审计边界声明（先说清楚没能测到什么）

| 边界 | 事实 | 对结论的影响 |
|---|---|---|
| 覆盖率无工具 | 构建文件全文检索 `jacoco\|kover\|detekt\|ktlint\|versions-plugin` → 零命中 | "测试覆盖率"只能给**文件级配对代理指标**，给不出行覆盖率百分比 |
| 无 CI、无第二台机器 | `.github/workflows` 不存在；remote 已配置但按项目裁定不 push | 所有通过率均为本机单次实测，无历史趋势 |
| 设备只有一台 | 全部性能/稳定性读数来自雷电 25060RK16C / Android 9 / sdk 28；短期修复后已补 **10 轮** A/B 取证（r1–r10，`docs/superpowers/specs/evidence/2026-11-05-shortfix-device/`），但仍是**同一台机型** | **机型外推不成立**，跨机型结论一律标"未验证"；10 轮只提高同机型复现置信度，不改变外推边界 |
| 主线程 2 s 护栏无自然触发路径 | 已核 17 个取库调用点全在 IO（`.test/audit1105/f2_callers.txt`），设备侧不会自己走到 `W/AppDatabase` | 设备取证只能证明**没有回归**（10 轮 `W/AppDatabase` = 0 条），最坏阻塞上界由 `LibraryReadinessTest` 断言保证；**未做**故意破坏调用点来触发护栏（会把设备片库置于门闩区间中间态） |
| GPU 显存不可量 | `memtrack: Couldn't load memtrack module`（`evidence/2026-10-26-anr1/summary.md` §4） | `GL_OUT_OF_MEMORY` 因果链只证明到"卡点在 GL 路径" |
| 未做云端 SAST/SCA | 全仓扫描会上传代码并消耗额度，未获明确授权 | 第三方 SDK 的 **CVE 面未过 DB**，只过了坐标与许可面 |
| 本报告含对自身前文的更正 | 见 §7「审计自更正」 | 早期口头结论中"LogSafe 封装""1 条 keep"等表述以本报告为准 |

---

## 一、项目现状全面检测

### 1.1 代码质量

**体量与分层**（`app/src/main/java`，104 文件 / 14,611 行）

| 层 | 文件 | 行 | 明细 |
|---|---|---|---|
| `core/` | 68 | 8,506 | data 29/4,166 · spider 30/3,663 · util 7/352 · player 2/325 · **network 0/0（空包目录）** |
| `feature/` | 29 | 5,334 | settings 7/1,780 · home 9/1,665 · player 8/1,338 · detail 5/551 |
| `ui/` | 3 | 495 | — |
| 测试 | 123 | 15,679 | 测试代码量 = 主代码量的 **1.07×** |

**注释覆盖率**：KDoc 1,722 行 + 行注释 524 行 = 2,246 / 14,611 ≈ **15.4%**（KDoc 单独 11.8%）；>300 行文件 12 个。注释写的是"为什么"而非复读代码，例证：
- `ui/AppNav.kt:49`「详情页推进来的播放器，返回就该退回详情页——`fromDetail` 是这个事实的唯一留痕」
- `core/data/local/AppDatabase.kt:68-69`「刻意不开 `fallbackToDestructiveMigration`：设备端那一份片库是唯一副本」
- `core/data/LibraryReadiness.kt:7`「换库与体检必须早于 Room 的第一次开库，**但不必占着主线程等**」（本条意图缺机器强制，见 P1-2）

**重复代码率**（跨文件逐字重复的非平凡语句行，已剔除注释/import/注解/短行）

```
总非平凡行(文件内去重)      = 5,319
在 ≥2 个文件中重复的行数     =   190   → 字面重复率 3.57%
```

其中约 5% 是 `package` 声明噪声。真实可抽取重复只有三族：

| 重复族 | 处数 | 证据（file:line） |
|---|---|---|
| **迁移幂等标记样板**（`getSharedPreferences` + `KEY_DONE` 判定 + `putInt` + `resetMarker` 删除） | 6 份逐字重复 | `core/data/SiteRoleMigration.kt:64-77`、`LibraryDedupMigration.kt:211-229`、`RedLinePurgeMigration.kt:427-462`、`ReviewPurgeMigration.kt:55-93`、`CategoryFixMigration.kt:93-106`、`CoverFixMigration.kt:77-90` |
| Compose 焦点态手写 `var focused by remember { mutableStateOf(false) }` | 5 | HomeScreen / DetailScreen / PlayerScreen / SettingsScreen / Components |
| `} catch (e: CancellationException) {` 手工透传 | 7 | core/data、core/spider、feature 各处 |

**内存泄漏与空指针扫描**（结论比预期干净得多）

| 风险模式 | 命中 | 判定 |
|---|---|---|
| `Handler(` / `postDelayed` | **0** | 无主线程消息泄漏面 |
| `registerReceiver` | **0** | 无注销泄漏面 |
| `Thread(` / `Executors` / `GlobalScope` | **0** | 无线程池泄漏面 |
| `runBlocking` | **0** | ✅ |
| `printStackTrace` | **0** | ✅ |
| `!!` 强制非空 | 5 | 全部有前置守卫：`feature/detail/DetailScreen.kt:123`（`:122` 分支已判空，Compose 快照不可 smart-cast）、`ui/AppNav.kt:43/69`（`:41/61-67` 路由已声明 arguments）、`LibraryDedupMigration.kt:334`、`CollectorService.kt:586` → **风格问题，非崩溃面** |
| `as` 强转 | 真实 2（其余 16 命中全是 SQL `AS` 别名误报） | `RedtvApp.kt:53`（getSystemService，标准写法）；`core/spider/Mod1Model.kt:48` `out.get(0).value as Array<FloatArray>` —— **已被 `:53 catch (t: Throwable) { broken = true; …; null }` 兜底**，失败退旧 n-gram，不崩 |
| `.first()` / `.single()` | 7 | **全部有守卫**：`LocalRepository.kt:153`（源自 `groupBy`，组内必非空）、`LocalRepository.kt:354→356`（先 `if (candidates.isEmpty()) throw`）、`HomeRailFocus.kt:36→39`、`DetailViewModel.kt:160→164`、`HomeViewModel.kt:140/149`（后者包 `withTimeoutOrNull`） |
| 手工协程 scope | 1 | `feature/player/PlayerViewModel.kt:54 reportScope`，且 `onCleared` 在 main 目录**零命中** → scope 永不 cancel；但两个 launch 点（`:203` 进度上报、`:256` 线路判死）均为本地 Room 写、自然结束 → **风险有界，判 P2** |
| 直调 `Log.*` | **196 处 / 31 文件**（v=0 / d=33 / i=68 / w=51 / e=44） | 见 §1.5 |

**`AppDatabase.getDatabase` 全部调用点的线程归属**（`.test/audit1105/f2_callers.txt`）

```
core/data/CategoryFixMigration.kt:97      withContext(Dispatchers.IO) { applyFixes(...) }
core/data/CoverFixMigration.kt:81         withContext(Dispatchers.IO) { applyCovers(...) }
core/data/LibraryDedupMigration.kt:215    withContext(Dispatchers.IO) { merge(...) }
core/data/ReviewPurgeMigration.kt:74      withContext(Dispatchers.IO) { apply(...) }
core/data/SiteRoleMigration.kt:68         withContext(Dispatchers.IO) { applyRoles(...) }
core/data/RedLinePurgeMigration.kt:432    val db = ...（runIfNeeded 内，由 ServiceLocator 阶段在 IO 上驱动）
core/data/DataInitializer.kt:100          同上
core/data/LibraryBackup.kt:93/336         同上
core/data/LocalRepository.kt:50           private val db by lazy = ...（首次访问在 ioResult 的 IO 上）
core/spider/CollectorService.kt:25        databaseProvider: () -> AppDatabase
core/spider/Mod1BackfillService.kt:34 / TargetBackfillService.kt:27
```
⇒ **未证明存在主线程调用点**。因此 P1-2 的准确定性是**潜伏风险（latent）**：防线只靠"调用方都在 IO 上"的口头约定，一旦新代码或回归出现主线程取库，代价是 30 s 同步阻塞。

**God-file**：`HomeScreen.kt` 1,051 · `PlayerScreen.kt` 782 · `CollectorService.kt` 686 · `SettingsScreen.kt` 682 · `LibraryBackup.kt` 598 · `Daos.kt` 583 · `LocalRepository.kt` 482。

**真 TODO/FIXME = 0**（`todo_marker` 报 11 处全为大小写不敏感命中的 `toDoubleOrNull`，人工核对排除）。

---

### 1.2 构建体系

| 项 | 实测 | 判定 |
|---|---|---|
| Gradle / JDK | wrapper 钉 `8.7`；`settings.gradle.kts:29-34` 检 `buildJvmMajor != 17` 抛 `GradleException` | ✅ 硬锁有效，升级提示不可穿透 |
| AGP / Kotlin / Compose ext | 8.2.2 / 1.9.22（buildscript classpath 绕 plugin marker）/ 1.5.8（`app/build.gradle.kts:104`） | ✅ 三角兼容，实测可离线出包 |
| SDK 与版本 | `compileSdk=34`(:51) `minSdk=21`(:55) `targetSdk=34`(:56) `versionCode=83`(:57) `versionName="0.4.79-offline"`(:58) | vc83 与 v0.4.79 是两套编号基（PROJECT_GUIDE 已声明），非缺陷但易误读 |
| 离线构建 | `--offline` + `FAIL_ON_PROJECT_REPOS` + 阿里云三源；缓存 7.23 GB（caches 6,159.7 + wrapper 714.3 + daemon 354.6 MB） | ✅ 成功；**缓存即单点**（见 R7） |
| **依赖治理** | `gradle/libs.versions.toml` **不存在**；`app/build.gradle.kts:113-161` 共 **28 条坐标、25 处版本字面量散写**，仅 compose ui/foundation/material3 走 BOM 2024.02.00 | 🟠 P1-6 |
| **依赖完整性校验** | `verification-metadata.xml` **不存在** | 🟠 P1-6 |
| 依赖冲突 | 未见显式冲突：Room 用 `val roomVersion=2.6.1` 统一三件、media3 三件同 1.2.1、paging 两件同 3.2.1；`:107-108` 排除 AL2.0/LGPL2.1 与 opencc4j `nlp/word_freq_dict.txt` | ✅ |
| 签名安全 | `:85 signingConfig = if (signingProps.isNotEmpty()) getByName("release") else null` —— 缺钥匙**不回落 debug**；`git ls-files` 命中 `*.jks/*.keystore/*.p12/*.pem` = **0**；keystore 在仓库外 | ✅ 良好 |
| 产物体积 | 账本交付件（tag v0.4.79）**31,395,179 B**；HEAD 重打 **31,265,933 B**（−129,246，其中 `classes.dex −128,773`、`baseline.prof −468`、`baseline.profm −21`，`lib/ assets/ res/` 逐条字节完全一致）；红线 36,700,160 B | ✅ 余量 **5.43 MB / 14.8%** |
| 代码压缩 | `:81 isMinifyEnabled=true`（注释：未混淆时 dex 24 MiB、整包 43 MiB）、`:82 shrinkResources=true` | ✅ 已省约 11 MB |
| **门禁强制性** | `.git/hooks/post-commit`、`post-checkout` **内容只有 `#!/bin/sh` 一行空壳** | 🔴 P1-5 |

---

### 1.3 测试覆盖

| 指标 | 现盘实测 | 账本（`RELEASES.md:10`） | 漂移 |
|---|---|---|---|
| 测试文件 | **123** | 122 | **+1** |
| `@Test` 标注 | **1,034** | 1,020 | **+14** |
| 反引号测试函数 | 2,031 | — | — |
| `assert` 调用 | 2,556 | — | — |
| mock/mockk 引用 | 145 | — | — |
| Robolectric 文件 | 7 | — | — |
| lint-release | **Fatal 0 / Error 0 / Warning 16** | 0 error | ✅ 门禁达标 |

**盲区**：34 个主代码文件无同名测试，合计 **6,753 行 = 主代码 46.2%**；其中三大屏 2,515 行（17.2%）：`HomeScreen.kt` 1,051、`PlayerScreen.kt` 782、`SettingsScreen.kt` 682。

**已有的好实践**：11 个守卫测试（`SynopsisGateTest`、`LibraryBackupGateTest`、`LibraryReadinessTest`、`CollectorFilterGateTest`、`MovieFormGateTest`、`PlaybackGateTest`、`SpiderWriteGateTest`、`DetailPlayGateWiringTest` 等）；`LibraryReadinessTest.kt` 已覆盖门闩 5 个行为（未 begin 放行 / begin 后等 / 超时返回 false / finish 幂等 / finish 后 begin 不重关）。
**注意**：守卫测试用源码文本断言（`ReviewPurgeMigrationTest.kt:160` 的 `indexOf`），**固定字符窗口在源码增删后会脆断**，新增守卫须用符号正则而非行号/窗口。

**CI/CD**：无 `.github/workflows`，不 push ⇒ 门禁有效性 = 每次真跑（`--rerun-tasks` 防 FROM-CACHE 假绿）× 无机器强制 = **单点**。

---

### 1.4 文档完备性

| 文档 | 状态 | 同步度 |
|---|---|---|
| `README.md` | ✅ | 🟠 指「`AndroidManifest.xml:25` 的 `android:label`」——实际 label 在 `:24`，`:25` 是 `usesCleartextTraffic="false"` → **行号漂移** |
| `docs/PROJECT_GUIDE.md` | ✅（v0.4.79-offline vc83，2026-11-01） | 🟠 文档自declare「§3/§5–§8/§9–§11 未随六项交互改动重写」 |
| `RELEASES.md`（兼变更日志） | ✅ | 🟠 用例数 1,020/120 XML vs 现盘 1,034/123 → **+14 未回写** |
| 设计与取证台账 `docs/superpowers/{plans,specs}` | ✅ **68 个 md**，逐任务 brief + progress + evidence | ✅ 最强项；SPEC 级量化（35 MB 红线、`FIT_LINE=0.85`、ABI 口径）均有决策出处 |
| API 文档 | ❌ 无 | **判 N/A**：无对外 HTTP API，内部以 `*Contract.kt` 为契约 |
| **部署手册** | ❌ 无（`DEPLOY.md` 只在退役后端 `archive/redtv-server/`） | 🔴 装机/回滚/备份恢复只散落于 `.test/qa-*` 与 `evidence/`，**不可交给第二人复跑** |
| 独立 CHANGELOG | ❌ 无 | RELEASES.md 兼任，可接受 |
| 版本 tag | v0.4.20/21/22/23/67/70/73/75/76/77/78/79（12 个），**无 v0.4.74**；`release/` 有 **30 个 APK**；总提交 356 | 🟠 **30 产物 ↔ 12 tag 对不上** |

---

### 1.5 安全合规

**✅ 正面（取证充分）**

| 检查项 | 证据 | 结论 |
|---|---|---|
| 硬编码密钥/口令/token | `token_like` 38 处逐条核对，全是 `BertTokenizer` 变量名（`subToken`/`tokenType`） | **无硬编码密钥** |
| 私钥入库 | `git ls-files` 无 `*.jks/*.keystore/*.p12/*.pem`；`.gitignore` 24 行含 `release/`、`.test/` | ✅ |
| 备份泄露 | `AndroidManifest.xml:21 allowBackup="false"` | ✅ |
| 明文传输 | `:25 usesCleartextTraffic="false"`；全仓唯一 `http://` 字面量是 `core/player/HlsAdSkimmer.kt:65` 的**前缀判断**，非端点；29 站源 URL 全 https | ✅ |
| 权限最小化 | 仅 INTERNET(:5)、ACCESS_NETWORK_STATE(:6)、REQUEST_IGNORE_BATTERY_OPTIMIZATIONS(:7) + 存储双 `maxSdkVersion="28"`(:9-14) | ✅ |
| 组件导出 | 只 MainActivity `exported=true`(:31) 挂 LEANBACK_LAUNCHER(:33-37)；`:41-49` InitializationProvider `exported=false` 并移除 WorkManagerInitializer | ✅ |

**⚠️ 三项真实缺口**

1. **release 日志未剥离**。`app/proguard-rules.pro` 全文 27 行已逐行核对：4 条 keep（`CollectWorker`/`BackfillWorker`/`com.github.houbb`/`ai.onnxruntime`）+ 8 条 `-dontwarn` + 1 条 keepclassmembers，**没有任何 `-assumenosideeffects`**。
   196 处 `Log.*` 随包出厂，级别分布 **v=0 / d=33 / i=68 / w=51 / e=44**。按调用点分类：
   - **敏感内容打印（13 处，全在 `Log.d`）**：`LibraryDedupMigration.kt:314`（《片名》并入《片名》）、`CollectorService.kt:419/428/591/617/651`、`TargetBackfillService.kt:159/193/202/241`、`DetailViewModel.kt:132`、`core/data/LibraryBackup.kt:349`（库路径，`Log.w`）
   - **设备轮验收锚点（不可剥，否则「版本×机型×轮次×落地数」失去读数）**：`MainActivity.kt:38`（`HomeFocus` 冷启兜底）、`HomeScreen.kt` 的 `TAG_FOCUS` 14 处（`restore#N 让位/键已清空/目标卡不在页上/连续 N 轮组合不出来`、`railDown 未落地`、`backToTop→grid row=N 直达`）、`HomeViewModel.kt:220`（`HomePerf loadHome`，`Log.d`）、`ServiceLocator.kt:148`（阶段完成耗时，`Log.i`）、`LibraryIntegrity.kt:181`（体检结果，`Log.i`）、`PlayerScreen.kt` 的 `STALL_TAG`（:373/:394 缓冲持续与累计，`Log.i`）与 `PLAY_START_TAG`（:117 声明，注释「设备轮按这个 tag 直读探测耗时与是否被取消」）
   - ⇒ **按级别整类剥离与按调用点保护天然冲突**：`Log.d` 与 `Log.i` 两个桶里**同时**装着敏感内容与验收锚点。解法只能是给锚点换一条不被规则命中的通道（`Log.println`），见 §3.1 S-2。
2. **R8 mapping 不归档**：`mapping.txt` **22,862,374 B** 只活在 `app/build/outputs/mapping/release/`（一次 clean 即消失），`release/` 30 个 APK 无一附带。叠加"无崩溃上报 SDK"（架构上无服务器，合理）⇒ **线上堆栈永久不可还原**。
3. **15,364,096 B 的 `assets/redtv.db` 二进制入库**：内含 872 条活目的内容裁决结果，不可 diff、不可 review、随 clone 分发内容清单。

**依赖许可面**：已排除 AL2.0/LGPL2.1（`:107-108`），但无 `dependencyLicenseReport`、无校验和锁定，许可完全靠人工维护。

---

### 1.6 性能瓶颈（全部设备实测）

**冷启动链路**（`ServiceLocator` 七阶段自带耗时打点 `:146/:148`）

| 日期/场景 | 数据初始化 | 片库合并 | 其他阶段 | `HomePerf loadHome` |
|---|---|---|---|---|
| **11-02 08:49 新装首启** | **9,810 ms** | 15 ms | 采集调度迁移 67 / 站点角色 7 / 红线清退 2 / 复查清退 8 / 分类校正 35 / 封面替换 1 ms | **16 ms** |
| 10-26 13:56 冷启 | 8,387 ms | — | — | — |
| 10-26 11:15 冷启 | 7,586 ms | — | — | — |
| 10-26 11:23 二次起 | **476 ms** | — | — | — |
| 10-28 10:22 二次起 | 595 / 597 ms | — | 复查清退 796 ms | — |
| 10-19 08:39 二次起 | 721 ms | 134 ms | 分类校正 312 / 封面替换 479 | — |
| 10-14 10:27 大批量合并 | — | **13,140 ms** | 红线清退 194 ms | — |
| 10-21 12:56 恢复后 | — | **5,328 ms** | — | — |

⇒ **实测首启「点图标 → 首页有内容」≈ 9.90 s**（08:49:43.656 → 08:49:53.553），**99% 卡在「数据初始化」9,810 ms**（Room 开库 + 15.36 MB asset 拷贝 + `LibraryIntegrity` 体检）；二次冷启同阶段 476–721 ms ⇒ 优化靶心就是那一次 asset 拷贝。

**门闩与实测错配（本报告最重要的一条硬证据）**

```
feature/home/HomeViewModel.kt:239  private const val LIBRARY_GATE_MS = 8_000L
实测「数据初始化」                 = 9,810 ms   （11-02 新装首启）
core/data/local/AppDatabase.kt:55   await(LibraryReadiness.DEFAULT_TIMEOUT_MS)
core/data/LibraryReadiness.kt:48    DEFAULT_TIMEOUT_MS = 30_000L
```
⇒ 新装首启 **100% 越过 8 s 门闩**：首页先超时放行（`HomeViewModel.kt:136-142` 降级分支），再在 `:140` 用**无超时的 `libraryReady.first { it }`** 挂起等补拉。若迁移链永不 `finish()`，第二次 `loadHome()` 永不执行 —— 用户停在含未清退条目的首页，点进去正好撞 `:135` 注释描述的那个「视频不存在」。
主线程侧：`AppDatabase.kt:52-57` 一旦主线程取库，最长**同步阻塞 30 s**（Android input ANR 阈值 5 s 的 6 倍）。

**UI 渲染**（11-02 同一次冷启当场 logcat，`.test/qa-20261102-verify/r5-home.logcat.log`）

```
08:49:54.372  Choreographer: Skipped 47 frames!  The application may be doing too much work on its main thread.
08:49:54.414  OpenGLRenderer: Davey! duration=857ms
08:49:54.456  OpenGLRenderer: Davey! duration=811ms
```
⇒ 首帧段 **≈783 ms 主线程占用** + **2 个 >800 ms 超长帧**。

**内存**：交付口径 TOTAL PSS **36.5 MB**；`core/spider/Mod1Model.kt:34-36` 把 13,275,232 B ONNX 以 `ByteArray` 整体读入 Dalvik 堆 ⇒ 采集期瞬时 **+13 MB**；`HomeScreen.kt:588` 注释留有改造前对照值「876 部全组合 = **55.5 MB** 底座」（现已用 LazyColumn 解耦）。

**网络**：`core/util/HttpClient.kt` 五档超时分层 —— 采集 10/30/60 s（`:29-34`，注释「60 秒只切病理响应」）、`:41-43` 8/8/12、`:64-66` 2/2/2、`:119-121` 3/3/4、`:140-142` 4/4/4；测速 `core/player/LineSpeedTester.kt:78` 明确并行（「串行会让总耗时线性叠加到十几秒」）。播放劣化实测样本：`evidence/2026-10-26-anr1/summary.md:41` 连续 5 次缓冲、窗口累计 25 s 后触发换线。

**稳定性事故**（`docs/superpowers/specs/evidence/2026-10-26-anr1/summary.md`）
- v0.4.73 两次 `data_app_anr`（10-24 11:25:21 / 11:29:18，同 pid 11665，`Application is not responding … 9013.8ms`）
- v0.4.76 一次 `SIGABRT` + `GL_OUT_OF_MEMORY (0x505)`（栈：`SkiaOpenGLPipeline::allocateHardwareBitmap`）
- 归因：主线程全程只在 `DrawFrameTask::postAndWait()` 等 RenderThread；RenderThread `state=D`、`nice=-10`，两次 dump 的 `schedstat` 三值**完全相同** ⇒ 3 分 57 秒内未被调度一次，连 SIGQUIT 都进不去。**应用层无死锁、无锁竞争、无忙等。**
- §3 留下应用侧加重项**假设**：首页轮播非懒 `Row + horizontalScroll`，每页 2 张 `fillMaxSize` AsyncImage ⇒ 最多 **24 张全屏纹理**同时在场。
- ⚠️ **此处存在设计张力，不能当"待修 bug"**：`HomeScreen.kt:208-210` 记录了它为什么非懒——「foundation 1.6.1 下 LazyColumn 的分页 item 被回收后，DPAD 焦点搜索遍历未组合节点，雷电(Android 9)「下8上8」连翻 **4/4 崩**（DIAG-A/AB）；换成非懒 Row 后 **4/4 活**（DIAG-C）」，`:1050` 同理。**改回懒加载是拿一个崩溃换一个 OOM 假设。**
- §6 结论：「**不判定为应用代码缺陷**；在雷电上属环境/驱动侧故障。若在真机上复现，再按应用侧排查」；§7 诚实记录「v0.4.76 的 2 轮复现均未命中，**不能声称已修复**，只能声称本机 2 轮内未复现」。

---

## 二、问题分类与优先级

> **成本口径**：1 人日 = 1 个有效工作日（8h）。设备类改动受「版本×机型×轮次×落地数」验收线约束，每轮需独立 logcat + 带时间戳截图，串行不可压缩，已计入成本。

### P0 —— 阻塞上线（1 项，条件触发）

| # | 问题 | 位置 | 复现步骤 | 影响与严重性 | 成本 |
|---|---|---|---|---|---|
| **P0-1** | **稳定性黑洞：事故未归因 + 堆栈不可还原叠加**。ANR/native crash 判给雷电 GL 驱动，但 v0.4.76 仅 2 轮未复现（≠修复证据）；同时 30 个交付 APK 无一附带 `mapping.txt`，真机一旦出事**连混淆堆栈都读不出来** | `docs/superpowers/specs/evidence/2026-10-26-anr1/summary.md:9-11,50,56`<br>`app/proguard-rules.pro`（无归档约定）<br>`release/`（30 APK，mapping=0） | ① 装 release 包；② 播放器内 `input keyevent 22 22 22 22` 四连快进；③ `dumpsys dropbox --print` 查 `data_app_anr`；④ 尝试还原任一历史崩溃堆栈 → 无 mapping | **只对"扩机型/对外分发"成立**，当前雷电单机口径不阻塞。若面向真机分发：**必须阻塞**——无法定位即无法修复，且设备片库是唯一副本，出事可能连人带数据一起回不来 | **3 人日** |

### P1 —— 影响体验 / 可维护性（11 项，P1-10 / P1-11 为本轮提交后新发现、当轮已修；另有 11-06 收口段新发现的 **P1-12**，已单列入 §二 处置台与 §3.1.7 S-8′，不在此表重编一次以免改动 11-05 快照行号）

| # | 问题 | 位置（file:line） | 复现步骤 | 影响与严重性 | 成本 |
|---|---|---|---|---|---|
| **P1-1** | **首启门闩 8 s < 实测数据初始化 9,810 ms**：新装首启 100% 走超时降级，降级后 `:140` 用**无超时** `first{it}` 挂起等第二次 `loadHome`；若 `finish()` 永不到达，首页停在"含未清退条目"状态，点进即"视频不存在" | `feature/home/HomeViewModel.kt:239`、`:136-142`、`:149`<br>`core/data/LibraryReadiness.kt:48`<br>实测 `.test/qa-20261102-verify/r5-home.logcat.log:469,481` | 有备份前提下 `pm clear` 后冷启，读 `ServiceLocator: 数据初始化 完成，耗时 9810ms` | 新装用户第一屏质量；低端真机（4 核 A53 + eMMC）asset 拷贝只会更久，逼近 30 s 上限的概率上升 | **2 人日** |
| **P1-2** | **主线程取库最长同步阻塞 30 s**（`await` 在主线程分支只记 warning，不改变行为）；已核全部调用点均在 IO，故为**潜伏风险**而非现存崩溃 | `core/data/local/AppDatabase.kt:51-57`<br>`core/data/LibraryReadiness.kt:21,41,48`<br>调用点清单 `.test/audit1105/f2_callers.txt` | 需新增主线程调用点才会触发；当前无 | ANR 面 = 5 s 阈值的 6 倍；防线仅口头约定，**无机器强制** | **0.5 人日** |
| **P1-3** | **release 无日志剥离**：196 处 `Log.*` 随包出厂，13 处直打印片名/库路径 | `app/proguard-rules.pro`（无 `-assumenosideeffects`）<br>敏感点：`LibraryDedupMigration.kt:314`、`CollectorService.kt:419/428/591/617/651`、`TargetBackfillService.kt:159/193/202/241`、`DetailViewModel.kt:132`、`LibraryBackup.kt:349` | `adb logcat` 观察 release 包 | 内容裁决结果、片单、绝对路径经任何日志采集外流；与本项目的内容敏感性直接冲突 | **2 人日**（含锚点迁通道） |
| **P1-4** | **测试盲区 46.2%**（34 文件 / 6,753 行），三大屏 2,515 行零同名测试；且无覆盖率工具，无法量化趋势 | `HomeScreen.kt`(1,051)、`PlayerScreen.kt`(782)、`SettingsScreen.kt`(682)<br>构建文件无 `jacoco\|kover` | `testDebugUnitTest` 全绿但三大屏无断言 | 交互/焦点/时序回归全靠设备人肉轮，成本高、易漏 | **5 人日** |
| **P1-5** | **门禁无机器强制**：两个 git hook 是 `#!/bin/sh` 空壳；无 CI | `.git/hooks/post-commit`、`post-checkout`<br>`.github/workflows`（不存在） | `cat .git/hooks/post-commit` | 三道门禁能否执行完全取决于会话纪律；账本数字已漂 +14 | **2 人日** |
| **P1-6** | **无版本目录 + 无依赖校验**：28 条坐标、25 处版本字面量散写；无 `verification-metadata.xml` | `app/build.gradle.kts:113-161`<br>`gradle/libs.versions.toml`（False） | 升级任一依赖需在 25 处字面量里人肉找齐 | 供应链无校验和；离线缓存被替换不会告警 | **1 人日** |
| **P1-7** | **文档四处漂移** | `README.md`（manifest 行号 25→24）<br>`RELEASES.md:10`（1,020/120 vs 1,034/123）<br>`docs/PROJECT_GUIDE.md`（§3/§5–§8/§9–§11 自declare 未重写）<br>无 TV 端部署手册 | 逐条比对 | 交接/复跑不可行；账本失真污染体积与用例趋势判断 | **2 人日** |
| **P1-8** | **Mod1 模型 13 MB 整体入 Dalvik 堆**，与 minSdk21 低内存真机冲突（`heapgrowthlimit` 常 48–96 MB）；失败路径虽有兜底，但是**静默降级** | `core/spider/Mod1Model.kt:34-36`、`:48`、`:53-56` | 低内存机型启动采集，观测 PSS 增长与 `broken` 标志 | OOM 后退旧 n-gram，题名兜底准确率显著低于 ONNX，且无人被告知 | **3 人日** |
| **P1-9** | **版本 tag 与产物对不上**：12 tag（缺 v0.4.74）↔ 30 APK ↔ 356 提交【**11-06 收口段实跑更正：仓内实为 18 个 tag**；「12」与「仅 8 份有 tag」都是旧口径，详见 §七】 | `git tag`<br>`release/`（tracked=0） | `git tag --list` vs `ls release/*.apk` | 无法从任一 APK 反查提交；回滚只能凭体积猜 | **0.5 人日** |
| **P1-10** | **【本轮提交后新发现，已修 `b85a068`】mapping 归档名只含 versionName，重建后会顶掉旧档**：`archiveMapping` 重命名为 `mapping-$appVersionName.txt(.gz)`，而 versionName 在同一个发布周期里不变。本轮实测直接撞车：交付包 `release/redtv-tv-v0.4.79-offline.apk` 是 11-01 15:06 构建（31,467,845 B），而 11-05 20:57 验证包（修复后，31,330,190 B）产出的同名 mapping 已把归档位占住——**拿这份 mapping 去 retrace 线上 v0.4.79 的真实崩溃，行号会错**（类名/方法名大致仍对，行号与内联布局依赖具体字节码）。当时 `release/mapping/` 只存工作区一份未入库的档，危害尚未对外发生（入库后就会把误导性地图永久写进 git 历史） | `app/build.gradle.kts:201-234`（`rename("mapping.txt", "mapping-$appVersionName.txt")`）<br>实测：`release/redtv-tv-v0.4.79-offline.apk` 11-01 15:06 vs `release/mapping/mapping-0.4.79-offline.txt` 11-05 20:57 | 打包机 clean 重建 / 热补重复打版 / 取证包三个场景全部会触发 | **行号错位比没有 mapping 更坏**（后者至少不会误导）。修法：归档名加 versionCode + 短 commit hash（或构建时间戳），先 TDD 钉住再改 | **0.5 人日**（已付） |
| **P1-11** | **【P1-10 修完入库后新发现，已修 `c9b0d29`】gzip 地图入库即被行尾规范化损坏**：`.gitattributes:5` 的兜底规则是 `* text eol=lf`，二进制段（`:9-18`）逐个后缀声明，**漏了 `*.gz`**；本机 `core.autocrlf=true`。于是 11-06 那笔归档提交（`820a0af`）里的地图 blob 被当文本做 CRLF→LF 转换。讽刺点：同一个文件 `:7-8` 行的注释写的就是「二进制必须显式标出来：被当成文本做行尾转换就是直接损坏文件」 | `redtv-tv/.gitattributes:5,7-8,9-18`（无 `*.gz`）<br>实测：`git cat-file -s HEAD:release/mapping/mapping-0.4.79-offline-83-5a0b17f.txt.gz` = **3,042,504** vs 工作区 **3,042,547**（少 43 B）<br>旧 blob `d636806` 解压报 `GZip 尾注中的 CRC 与解压数据算出的 CRC 不匹配` | `git add` 当时的 `CRLF will be replaced by LF` 警告即前兆；任何一次从库里取 `.gz` 都复现 | 「地图存在但解不开」比不存在更坏——线上事故时会给人**有地图的错觉**。修法：补 `*.gz binary`（含 `*.zst`/`*.tzst` 同族）+ `git rm --cached` 重录干净 blob + 守卫测试钉住声明存在 | **0.2 人日**（已付） |

### P2 —— 优化建议（8 项）

| # | 问题 | 位置 | 影响 | 成本 |
|---|---|---|---|---|
| P2-1 | God-file，单文件 >1,000 行 | `HomeScreen.kt`（1,051） | 认知负载、diff 冲突 | 3 人日 |
| P2-2 | 迁移 prefs 样板 6 份逐字重复（约 12 行 × 6 = 72 行可抽）；且 12 个 prefs 文件名各自为政【**11-07 实读更正：同型样板实为 5 份，第 6 条记号形状不同不可套；prefs 桶实跑 13 个。详见 §七与 §二末 P2 台账**】 | `SiteRoleMigration.kt:64-77` 等 6 处 | 新增迁移必抄一份，标记语义易漂 | 1 人日 |
| P2-3 | `core/network` 目录存在但**零文件**【**11-07 更正：该路径 `git ls-files` = 0 行，仓库面不存在这个目录，属本机空壳而非仓库缺陷，已核销**】 | `app/src/main/java/com/redtv/tv/core/network/` | 死骨架误导分层 | 0.2 人日 |
| P2-4 | `PlayerViewModel` 手工 `reportScope` 无 `onCleared()` | `feature/player/PlayerViewModel.kt:54`（`:203/:256`） | 理论泄漏面（实为有界） | 0.3 人日 |
| P2-5 | `!!` 5 处风格（分支已守卫） | `DetailScreen.kt:123`、`AppNav.kt:43/69` 等 | 可读性 | 0.5 人日 |
| P2-6 | 15.36 MB 预置库二进制入库 | `app/src/main/assets/redtv.db` | 不可 diff / 不可 review | 1 人日 |
| P2-7 | 约 **302 项未跟踪取证 PNG** + `build_gate_1102.log` + `__pycache__` 堆积 | `.test/**`、`docs/**/evidence/**` | 仓库卫生（`.gitignore` 规则本身正确） | 0.5 人日 |
| P2-8 | Compose 焦点态手写 5 份、`CancellationException` 透传 7 份【**11-07 更正口径：按文件数才成立；实跑焦点态 14 处 / 5 文件，`CancellationException` 13 处 / 7 文件**】 | `var focused by remember…` | 一致性 | 1 人日 |

**合计**：P0 3 + P1 18.5 + P1-10 0.5 + P1-11 0.2 = **22.2 人日**（必做面）；P2 8.5 人日（可选）。其中 0.7 人日（P1-10 + P1-11）已于本轮当场付清，账面欠账回到 21.5 人日。

**本轮处置台（2026-11-05 回写，详数据见 §3.1.5）—— 保留为 11-05 快照，现行状态以下方 11-06 台账为准**

| 编号 | 状态 | 实际动了什么 / 还差什么 |
|---|---|---|
| P1-2 | ✅ **已修** | `LibraryReadiness.kt:57/:64` 新增分档预算 + `AppDatabase.kt:51-60` 按线程取预算；主线程最坏阻塞 30,000 → 2,000 ms。配套的「取库调用点必须包在 IO」守卫测试**未做**（原计划归 `:tools:guard`），所以“无机器强制”仅从“30 s 无护栏”改进为“2 s 封顶”。**【11-07 八次回写：守卫测试已于 `a89bb8c` 落地，“无机器强制”那道缺口已闭合，详见 §二末「P1-2 补完段」** |
| P1-3 | ✅ **已修** | `proguard-rules.pro:46-50` `-assumenosideeffects` 剔 v/d/i + 验收锚点迁 `PerfLog`（新文件 `core/util/PerfLog.kt` + 22 处调用点）；dex 层 v/d/i 170 → 2。敏感面仍留 2 处 `Log.i`（已核对不含片名） |
| P1-9 | ◐ **部分** | mapping 已按版本号归档并 gz（`build.gradle.kts:201-234`）；**仍缺 v0.4.74 tag**、APK↔commit 对照仍为 0/30 |
| P1-1 | ✗ **未修** | 本轮只改“主线程来取库时最多卡多久”，**没动 `HomeViewModel.kt:239` 的 8 s 门闩与实测 9,810 ms 的错配**，也没动 `:136-142` 的无超时 `first{it}` 挂起；属 W47 首启链路改造范围 |
| P0-1 | ◐ **前半已修** | “堆栈不可还原”已解决（S-3 + S-4）；“事故未归因”仍在 —— native/GL 面仍只到雷电，真机未验证 |
| P1-4 至 P1-8 | ✗ **未开工** | 本轮未碰测试盲区 / 钩子 / 版本目录 / 文档漂移 / Mod1 内存路径；这些都不属于“短期修复”三件 |
| P1-10 | ✅ **已修 `b85a068`** | 归档名补 versionCode + HEAD 短 hash（`mapping-0.4.79-offline-83-5a0b17f.txt.gz`），git 取不到退 `nogit`；TDD 红灯 11 tests / 1 failed 先行。**入库动作因下方 P1-11 推迟了 1 小时**，最终于 `820a0af` + `c9b0d29` 完成 |
| P1-11 | ✅ **已修 `c9b0d29`** | `.gitattributes` 二进制段补 `*.gz` / `*.zst` / `*.tzst`，`git rm --cached` 后重录干净 blob；守卫测试 `gzip 归档件必须在 gitattributes 里声明为二进制` 先行红灯（12 tests / 1 failed，`ReleaseLogHygieneGuardTest.kt:230`）。修完从**仓库 blob** 直接 retrace 成功（`.test/retrace-from-repo-1106.txt`：`RedtvApp.onCreate(RedtvApp.kt:28)` / `cancelLegacyDailyCollect(RedtvApp.kt:48)`） |
| P2-1 至 P2-8 | ✗ **未开工** | 全部保留；其中 P2-7（仓库卫生）本轮新增一个待决项：`dexdump-new.txt` 102 MB 取证中间产物仍在证据目录里 |

**处置台（2026-11-06 19:15 增量回写；20:40–20:56 收口段再回写，21:00–21:05 四次回写只补 P1-7 一行。用户指令：按本清单逐项修复并回写状态）**

状态口径：✅ 已修 = 代码已落地 + 两道门禁 + 该走的取证线走完；◐ 部分 = 主体已落地但列明的欠账仍在；✗ 未修 = 本轮未动。

| 编号 | 状态 | 本轮实际动了什么 / 还差什么 |
|---|---|---|
| **P1-1** | ✅ **已修 `fb49b5f`** | 门闩 8,000 → **15,000 ms**（对实测 9,810 ms 留 1.53× 余量）、补拉的无超时 `first{it}` 包 `withTimeoutOrNull(30_000)`；两值进 `LibraryReadiness` 单一事实源，`HomeViewModel` 自带常量已删。TDD 红灯先行（4 条新用例，红灯形态是 4 处 Unresolved reference）；装机 3 轮 Displayed **876/451/387 ms**、超时放行告警 **0 行**、封顶告警 **0 行**、ANR/崩溃 **0**。<br>**还差**：「新装首启 9,810 ms 那一档」未实测——需 `pm clear` 或卸载重装，而设备是有数据的非 debuggable release 且**没有可验证备份**，按红线不碰（等用户先做一次可验证导出备份再授权） |
| **P1-5** | ◐ **部分（快门禁已机器强制）** | 新增 `tools/git-hooks/pre-commit`（25 行正本）并安装：空壳 **10 B → 1,294 B**。`e4fb433` 实提交钩子**确实触发**（14.8 s 过）；反向实证：临时把 `FIRST_LAUNCH_GATE_MS <= 20_000L` 改成 `<= 1_000L` 后尝试提交 → 钩子内 `49 tests completed, 1 failed` → **exit=1、提交被拒、HEAD 未动**。守卫测试 +2 条钉死「正本点名守卫」与「安装态不许空壳」。<br>**还差**：全量两道门禁仍是人工（实测 1m49s + 1m17s，不可能每提交都跑）；**仍无 CI**（离线环境、无远端），报告开头「三个桩子」里的门禁桩只拆了一半 |
| **P1-7** | ◐ **部分（收口段补：GUIDE 已挂过期牌）** | README 装包示例 v0.4.73 → v0.4.79 + 补快门禁段与目录清单；RELEASES.md 按追加式账本纪律新增「账本更正与增量登记（2026-11-06）」段（**不回改任何历史段**）；新建 `docs/DEPLOY-TV.md`（102 行，装机→备份→回滚→`identity_hash` 处置→验收模板）。<br>**报告条目自身有一处写反**：「README manifest 行号 25→24」经复核不成立——`android:label` 实在 `AndroidManifest.xml:25`，README:10 引用的也是 25（详见 §七）。<br>**收口段补（用户裁决：只加过期警告 + 指针，不改内容）**：`docs/PROJECT_GUIDE.md` 顶部已挂「⚠️ §3–§11 为过期读数（2026-11-06 挂牌）」，带三个实测锚点：最后一次整篇校订 2026-11-01 = tag `v0.4.79-offline`（实跑 `git rev-parse` = `c255821`）、`git rev-list --count v0.4.79-offline..HEAD` = **11**、其中三批行为改动（`5a0b17f`/`fb49b5f`/`f24d10f`+`b2133ee`）未进正文；现行值改读 `RELEASES.md` 11-06 收口段与 `docs/DEPLOY-TV.md`。<br>**21:05 再补一笔（`83a8dbd`，本项自身返工）**：牌里当时写死的 `rev-list --count = 11` 在挂牌那笔入库后漂到了 **13**——**挂牌动作自己制造了它要批评的那种漂移**；已改标为「挂牌当时的历史读数，要现行值请重跑该命令」，并给指向本报告的指针补明「该报告只在工作区、未入库」。登记提交 `00b9e3d`。<br>**仍差**：§3–§11 **正文未逐节重写**（用户明令不改），所以维持 ◐ |
| **P1-9** | ◐ **已定终态（收口段：用户裁决不打 tag）** | 30 份 APK ↔ bump 提交 ↔ tag 对照表已落 RELEASES.md 附表，四处不可归因已量化（30 份**仅 8 份有 tag**；v0.4.74 无件无 tag；v0.4.62 的 bump 未命中；归档件 31,467,845 B vs 重建件差约 **137 KB** 本轮未逐字节归因）。<br>**收口段裁决**：用户定「**不打 tag，对照表就是归因依据**」——该欠账不再挂账，永久按对照表口径归因。**实测修正一处叙述**：仓内现有 **18 个 tag**（`git tag --list`），含 `v0.4.79-offline`，本轮之前说「仅 8 份有 tag」指的是 30 份 APK 能对上 tag 的个数，两者口径不同、不矛盾；「不 push、不打 tag」指的是**本轮新提交不补 tag** |
| **P0-1** | ◐ **前半再加一笔实证** | 堆栈可还原面：本轮装机取证用的是未提交状态出的包（地图名错标 `c9b0d29`），提交后重建的 APK **MD5 与装机那份逐字节相同**（31,330,416 B / `CF9B76C261C06C3BB9BB89B22EA65BF3`）⇒ 三轮取证证据可合法转移到 `mapping-0.4.79-offline-83-fb49b5f.txt.gz` 名下；错标 gz 已删。<br>**还差**（与前半同口径未变）：「事故未归因」的真正缺口是**真机 0 台**，native/GL 面仍只有雷电证据 |
| P1-2 / P1-3 / P1-10 / P1-11 | ✅ 维持 11-05/11-06 判定 | 本轮未重开。P1-2 的「取库调用点必须包在 IO」守卫测试已于 `a89bb8c` 补齐（见 §二末 P1-2 补完段）；P1-3 敏感面仍留 2 处 `Log.i`（已核对不含片名） |
| **P1-4** | ✗ **用户裁决不做** | 测试盲区 46.2% 未动。本轮想补 Robolectric 覆盖三大屏，但**离线环境取不到依赖**（`--offline` 缓存无该坐标）。<br>**收口段裁决**：用户定「**全不动，保持 `--offline` 现状**」——本轮与近期都不引入需联网的依赖；46.2% 这个盲区数值维持不变，不再挂为待办 | 
| **P1-6** | ✗ **用户裁决不做** | 版本目录（`libs.versions.toml`）与 `verification-metadata.xml` 一件都没做：后者要靠 `--write-verification-metadata` 现算，**必然联网**。<br>**收口段裁决**：同上「保持 `--offline` 现状」——25 处版本字面量散写维持原样，不作为本轮欠账计 | 
| **P1-8** | ✗ **未开工** | Mod1 13 MB 入堆未动。这项的验收线是低内存机型的 **PSS 增长 + `broken` 标志**，雷电 x86_64 的 `heapgrowthlimit` 与目标低端机不是一回事，在现有设备上跑出来的数**不能代表结论**，所以不做假取证 |
| P2-1 至 P2-8 | ✗ **未开工** | 按指令排在 P0/P1 之后，本轮未动；P2-7 的未跟踪取证件反而因本轮新增一轮取证再涨（`2026-11-06-p1-1-first-frame-gate/` 3 轮 × 4 件） |
| **P1-12**（本段新发现，当轮已修） | ✅ **已修 `0baea8b`** | **`AppDatabase.kt` 的 KDoc 把 `identity_hash` 的口径写错了**：原文「该文件的 room_master_table.identity_hash 必须与编译出的 schema 一致」。按原话钉成断言跑 → **TDD 红灯**：`expected:<4caf5941…> but was:<e148e706…>`。三方对账定真相：当日设备备份件 = `4caf5941…`/`user_version` 3 = `schemas/3.json`；asset = `e148e706…`/`user_version` **1** = `schemas/1.json`——**asset 本就该停在旧版本指纹上**，开库后由 `AppMigrations` 链升级、Room 在迁移收尾重写指纹。照旧说法去手改 asset 指纹，会得到一份「标 v3、表结构还是 v1」的坏库。KDoc 已改成正确的不变量，并新增 `PresetLibraryLineageTest` 3 例钉住「指纹与该版本 schema JSON 自洽」+「迁移链逐格覆盖到当前版本」（含防死循环护栏）。<br>**性质**：不是代码缺陷，是**文档缺陷会把下一任引向破坏性修改**，故记 P1 |

**账面重算（收口段再算）**：11-05 记「欠账 21.5 人日」。19:15 那轮付掉 P1-1（2）+ P1-5 快门禁半件（1）+ P1-7 三处中的两处（1.3）+ P1-9 对照表（0.4）≈ **4.7 人日**；收口段再付 P1-12（0.3，一次完整 TDD 闭环 + KDoc 修正）+ 备份先行的取证与对账（0.5）≈ **0.8 人日**，累计付掉 **5.5**，余 **16.0 人日**。（末尾追加：`83a8dbd` 是 P1-7 挂牌自身的返工，**不另计新成本**，16.0 不变。）
剩余欠账的构成在收口段后更清楚了：**5.0 人日已由用户裁决关闭、不再计入待办**（P1-4 1.5 + P1-6 1.5：保持 `--offline`；GUIDE 逐节重写 2：只挂牌不改正文）；另有 P1-9 补 tag 与 P1-1「新装首启那一档」两项取证**因裁决而永久不再采**。
因此真真正正卡在本机能力边界外的只剩两项，且同源（**低端真机 0 台**）：P1-8 的 2.2 人日（验收线是低内存机型 PSS，在雷电上跑不得结论）与 P0-1 后半（native/GL 面）；外加 **无 CI**（P1-5 后半，离线环境、无远端）。

**处置台（2026-11-07 P2 轮：执行指令里「视情况处理 P2-1 至 P2-8」；提交 `0d67d4b`，8 files / +330 −30）**

口径先交代：P2 属「视情况」，所以本轮只挑**有静默事故面、且纯 JVM 就能证**的两项动手，其余六项逐条写不做的理由，不为凑数改 UI 文件。动手前先做了一轮实读，结果**推翻了三条 P2 条目自身的描述**（详见 §七）——这一步的收益比改动本身大。

| 编号 | 状态 | 本轮实际动了什么 / 还差什么 |
|---|---|---|
| **P2-2** | ✅ **已修 `0d67d4b`** | **先更正形态**：不是「6 份逐字重复」，是 **5 条整型版本迁移**（`SiteRole` / `LibraryDedup` / `RedLinePurge` / `CategoryFix` / `CoverFix`）各抄一份同型样板，第 6 条 `ReviewPurgeMigration` 的记号是清单内容 sha256（`applied_sha256`）、形状不同，**硬套会把「清单变了要重跑」压成「版本号没变就不跑」**，故明确不套。抽出 `core/data/VersionMarker.kt`（39 行），5 处调用点各 +5/−6；语义逐字保留（`isDone` = `getInt(key,0) >= version`、`markDone` = `putInt(key,version).apply()`、`reset` = `remove(key).apply()`）。<br>TDD 红灯先行：16:39 `.test/red_marker.log`（`Unresolved reference: VersionMarker`，BUILD FAILED 16s）→ 16:43 绿灯。`VersionMarkerTest` 6 例 = 4 例真行为（记号缺失 / **6-7-8 三档 `>=` 边界** / 写的是本 marker 的 prefs 名 + `MODE_PRIVATE` + 版本号 / `reset` 抹的是同一个 key）+ 2 例守卫（五条迁移不得再各自展开样板；六条迁移的 `prefs/key` 组合必须互不相同）。prefs 假件用仓内既有 `mockk`，**未引任何新坐标**（受「保持 `--offline`」裁决约束）。<br>**本轮新挖的一条危害**（原报告没写）：`prefs/key` 撞车时，后写记号那条会把前一条顶成「已跑过」而它其实没跑 —— 静默少跑一遍迁移，与样板抄错同族，已用源文件实读的方式钉成断言，不凭记忆填表。<br>**还差**：「prefs 文件名各自为政」这半件未动 —— 实跑 distinct 桶 **13 个**（11-05 记 12，见 §七），且 `redtv` 这一个桶被 `LocalRepository` / `LibraryBackup` / `DeviceId` 三个文件共用；统一命名要动迁移外部读者，收益不抵风险 |
| **P2-4** | ✅ **判定不补，改机器核查 `0d67d4b`** | 原条目写「手工 `reportScope` 无 `onCleared()`，理论泄漏面（实为有界）」。实读 `PlayerViewModel.kt:52-53` 的注释定案：这个 scope 独立于 `viewModelScope` 的**存在理由**就是让退出/切后台时的最后一报不随 ViewModel 取消 —— 补 `onCleared { reportScope.cancel() }` 是砍产品行为，**是回归不是修复**，故判定不补。<br>改为把「实为有界」从口头判断换成机器核查：新增 `PlayerReportScopeGuardTest` 3 例（绿灯 `tests="3" failures="0"`）—— ① 上报必须留在独立 scope（正则钉 `CoroutineScope(SupervisorJob() + Dispatchers.IO)`，并反向拦「有人把上报挪回 `viewModelScope`」）；② 每个 `reportScope.launch` 体只许短命单条 repository 调用（出现 `while`/`for (`/`do {`/`delay(`/`repeat(`/`collect`/`flow {`/`Timer`/`ticker` 即拦下，调用点数必须恰好 2）；③ **自带一例反向实证**：喂一段长驻体探针，抽取器要能认出来 —— 证明这条守卫不是永真。取体用花括号配对，不用固定字符窗口（窗口在源码增删行后会脆断）。<br>**装机面零变化，因此不做设备轮**（无行为可证），这条边界写在这里而不是省略 |
| P2-3 | ✅ **核销（原条目前提不成立）** | 原写「`core/network` 目录存在但零文件，死骨架误导分层」，成本 0.2 人日。实跑：`git ls-files app/src/main/java/com/redtv/tv/core/network/` = **0 行**，工作区 `Test-Path` = True 而递归文件数 = **0** —— git 根本不跟踪空目录，**这个「目录」在仓库面不存在**，下一任 clone 下来看不见它。「死骨架误导分层」只对**本机工作区**成立，不是仓库缺陷，故不作为待修项计。<br>实际磁盘那个空壳目录的删除属文件系统动作，按纪律我不代用户删文件，与 P2-7 同源交用户。**【11-07 六次回写：用户裁决后本机空壳目录已删】** |
| P2-1 | ✗ **不做** | `HomeScreen.kt` 实跑现值 **1,052 行**（11-05 记 1,051）。拆分是纯 UI 结构改动，受「UI 不变」硬约束，而它的回归网恰好是两条都不在的东西：三大屏零同名测试（P1-4 已裁决不做，离线取不到 Robolectric）+ 焦点态只能在设备上看（14 处 / 5 文件）。**花 3 人日买不到一条能跑的断言**，不做 |
| P2-5 | ✗ **不做** | `!!` 实跑 **5 处 / 5 文件**，与 11-05 口径一致：`AppNav.kt:43`、`AppNav.kt:69`、`DetailScreen.kt:123`、`LibraryDedupMigration.kt:333`、`CollectorService.kt:586`。本报告的 §八 开头已认定「`!!` 全部有守卫」，即**无静默事故面**；改成 `?.let`/`requireNotNull` 只是移动风险形态，而其中 2 处在导航参数路径上（deep-link 入口），改动面 > 收益。留作风格项 |
| P2-6 | ✗ **不做（越不过的红线）** | `app/src/main/assets/redtv.db` = 15.36 MB（十进制）/ 14.65 MiB，实跑确认。它是「新装首启不联网就有片库」的产品前提；挪出 APK 与 §五 R3 的明文处置同族（不许把资产挪出包），Git LFS 需远端（离线 + 不 push 已关闭该路径）。**本机无可行路径**，不是排期问题 |
| P2-7 | ✅ **已处置（`af9a284` + P2-7 收口笔）** | 未跟踪项实跑 **306**（11-05 记约 302；本轮自身新增的取证日志与提交信息正本又推高）。`.gitignore` 规则本身正确（报告已认）。删除 = 销毁取证件，按纪律我不删用户文件；102 MB 的 `dexdump-new.txt` 中间产物仍在证据目录，**待用户点头再清**。**【11-07 六次回写：用户裁决后 98.19 MB `dexdump-new.txt` 已删（未跟踪且可重建），同目录取证脚本与 retrace 小件保留；更宽的未跟踪件收编仍未做】**。**【11-07 收口笔：已定位根因并补齐——.gitignore 那条「设备取证现场产物」只挂了 `.test/`，没跟到 docs/superpowers 的新落点；现补 `evidence/**` 的 png/db/txt/log 忽略，取证件不删、改做文件级异地副本（`E:\redtv-backup\20261107-evidence`，1627 件/647.7MB，件数一致+最大 3 件 md5 逐字节校验），10 件人写正本入库；未跟踪-未忽略数 414→61→0】** |
| P2-8 | ✗ **不做** | **先更正计数口径**：`var … by remember { mutableStateOf(false) }` 实跑 **19 处 / 6 文件**，其中**焦点态 14 处 / 5 文件**（另 5 处不是焦点态：`PlayerScreen` 的 userPaused / seriesEnded / buffering / everReady 与 `HomeScreen` 的 bannerMounted）；`catch (e: CancellationException)` **13 处 / 7 文件**。原条目的「5 份 / 7 份」要按**文件数**才对得上，见 §七。<br>不做理由：焦点态抽取要动 5 个 UI 文件的 14 个组合点，同上 P2-1 —— 无断言网 + 「UI 不变」硬约束，1 人日买不可证的重构，负收益 |

**账面重算（P2 轮追加）**：上段余 **16.0 人日**（P1 欠账口径）不变；P2 轮另记一笔，属可选项、不并入 P1 欠账 —— 付 **1.3 人日**（P2-2 原定 1.0 + P2-4 原定 0.3），换来 −30 行重复样板 + 9 例新用例；其余六项按上表理由关闭，不再挂账（P2-1 3.0 / P2-5 0.5 / P2-6 1.0 / P2-7 0.5 / P2-8 1.0 保留为「已定不做」的历史报价，P2-3 0.2 因前提不成立核销）。

**处置台（2026-11-07 P1-2 补完笔：执行指令「二次评估 P1 非裁决残留」；提交 `a89bb8c`，3 files / +127）**

口径：P1 逐条二次核查后，**非用户裁决、且①离线可跑②功能/UI 不变③当前构建机可验三条同时满足**的只剩一处——P1-2 反复标注的「取库调用点必须包在 IO」守卫测试「无机器强制」（报告原话）。本轮把它从口头约定做成机器强制。其余 P1「◐/✗」残留要么用户裁决关闭（P1-1/4/6/7/9）、要么卡能力边界外（P1-8/P0-1 低端真机 0 台、P1-5 无 CI）、要么安全实现会破坏「功能/UI 不变」（P1-3 日志迁移、全部 P2 UI 抽取项）。

| 编号 | 状态 | 本轮实际动了什么 / 还差什么 |
|---|---|---|
| **P1-2** | ✅ **守卫补完 `a89bb8c`** | 主体修复（11-05）已把主线程 await 封顶 2 s，但「调用点必须在 IO」仍只有口头约定、`原计划归 :tools:guard` 从未落地（实跑仓内无该模块，`settings.gradle.kts` 只有 `:app` 与 `:tools:trainer`）。沿用既有守卫惯例（住 `:app` 测试源、跑快门禁、符号正则遍历整文件、不用行号/固定窗口——同 `ReleaseLogHygieneGuardTest` 脆断教训），新增 `DatabaseCallSiteGuardTest` 三条断言：① 全仓 `AppDatabase.getDatabase(` 冻结在已审 **12 文件 / 13 处**清单，新增未审文件或给已审文件多加一处当场红；② UI/主线程入口层（`feature/` 目录、`MainActivity.kt`、`AppNav.kt`）零取库；③ 反向实证：抽取器对「Composable 里取库」必命中、对 `getDatabasePath` 与文档 `[AppDatabase.getDatabase]` 不误吞。<br>pre-commit 快门禁加点名本守卫，`ReleaseLogHygieneGuardTest` 增「钩子必须点名取库守卫」断言，防这道守卫被悄悄从提交门禁摘掉（同 P1-5 反空壳）。<br>**反向实证实跑**：临时注入一个未审取库站点 → 守卫当场红（`3 tests completed, 1 failed`，`AssertionError` 命中清单断言）→ 删除还原 → 复绿。全量 `:app:testDebugUnitTest --rerun-tasks` 绿 + `:app:lintRelease` 0 error。<br>**诚实边界（不假装覆盖）**：不做需调用图的 lazy/provider 线程归因，也不做脆断的花括号 IO 证明；13 处 IO 归类人工核对写死在清单注释，其中 3 处 lazy/provider（`LocalRepository` / `CollectorService` / `TargetBackfillService`）线程取决于首次触碰它的调用方，仍靠调用方审计 + 2 s 封顶兜底。纯测试/钩子改动、不动运行时行为，故不做设备轮 |

账面：不并入 P1 欠账重算——P1-2 原 0.5 人日主体已于 11-05 付清，本笔是补回报告点名的守卫缺口（属测试与门禁卫生）。

---

## 三、改进方案与实施建议

### 3.1 短期修复（本周落地，不动架构、不改 UI、不减功能）

**S-1 门闩与实测对齐 + 主线程预算封顶（P1-1 / P1-2）**

```kotlin
// core/data/LibraryReadiness.kt — 等待预算按调用线程分档，常量必须有实测锚点
/** 主线程取库的等待预算。实测二次冷启「数据初始化」476–721 ms，2s 覆盖正常竞态；
 *  必须远小于 Android 5s input ANR 阈值。主线程来取库本身就是回归，快速放行并留错误日志。 */
const val MAIN_THREAD_AWAIT_MS = 2_000L
fun awaitBudgetMs(onMainThread: Boolean): Long =
    if (onMainThread) MAIN_THREAD_AWAIT_MS else DEFAULT_TIMEOUT_MS

// core/data/local/AppDatabase.kt:51-57 — 唯一改动是"等多少"，放行语义保持不变
val onMain = Looper.myLooper() == Looper.getMainLooper()
val budget = LibraryReadiness.awaitBudgetMs(onMain)
if (onMain) Log.w(TAG, "主线程上等待片库就绪：这里本不该在主线程取库")
if (!LibraryReadiness.shared.await(budget)) {
    Log.e(TAG, "片库自检 ${budget / 1000}s 未完成，放行开库")
}
```
配套：给 `:tools:guard` 增一条**主线程取库守卫测试**（断言 `getDatabase(` 的全部调用点都包在 `Dispatchers.IO`/`ioResult` 内），用符号正则不用行号窗口。
效果：**主线程最坏阻塞 30 s → 2 s**（Android input ANR 阈值 5 s 的 40%）。

**S-2 日志剥离 + 验收锚点换通道（P1-3）**

> 关键约束：`Log.d` 与 `Log.i` 两个桶里**同时**装着 13 处敏感片名打印和 20 处设备轮验收读数。按级别整类剥离会废掉「版本×机型×轮次×落地数」验收线的 logcat 依据。解法是给锚点换一条不被规则命中的通道。

```proguard
# app/proguard-rules.pro 追加
# release 不该带着一路"《片名》并入《片名》""已有采集任务进行中"出厂。
# 但设备轮的验收读数不能一起被摘掉 —— 见 core/util/PerfLog：它走 Log.println，不在下面三条规则内。
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
```
```kotlin
// core/util/PerfLog.kt（新增）
object PerfLog {
    fun d(tag: String, msg: String) { Log.println(Log.DEBUG, tag, msg) }
    fun i(tag: String, msg: String) { Log.println(Log.INFO, tag, msg) }
}
```
锚点迁移清单（logcat 里 tag/级别/文案格式**逐字不变**，只是 R8 摘不到）：
`MainActivity.kt:38`(HomeFocus) · `HomeScreen.kt` `TAG_FOCUS` 14 处(焦点落地/让位/railDown/backToTop) · `HomeViewModel.kt:220`(HomePerf) · `ServiceLocator.kt:148`(阶段耗时) · `LibraryIntegrity.kt:181`(体检结果) · `PlayerScreen.kt:373/394`(PlayerStall 量化)。
`Log.w`(51) / `Log.e`(44) 全部保留 —— 异常路径与 `AppDatabase.kt:53/56` 的本轮修复取证都靠它。
效果：release 内 `Log.v/d/i` 调用点 **101 → 0**（其中 ~20 处转 PerfLog 存活），敏感片名打印 **13 → 0**，体积按实测报数。

**S-3 mapping 成对归档（P0-1 的一半）**

```kotlin
// app/build.gradle.kts 追加：assembleRelease 之后自动把 mapping 与包同名成对落到 release/mapping/
tasks.register<GzipMapping>("archiveMapping") {
    from(layout.buildDirectory.file("outputs/mapping/release/mapping.txt"))
    into(rootProject.layout.projectDirectory.dir("release/mapping"))
    rename { "mapping-${android.defaultConfig.versionName.get()}.txt.gz" }
}
tasks.named("assembleRelease") { finalizedBy("archiveMapping") }
```
**明确否决"打进 APK assets"这一选项**：把反混淆地图随包分发 = 任何人解包即可还原全部源码，R8 混淆的意义归零，且本项目内容裁决敏感，等于自拆防线；另外 22.86 MB（gzip 后仍约 2 MB）会直接吃掉体积红线的 37%。
替代路径（同样满足"堆栈可还原"）：本地 `release/mapping/` 与 APK 成对留存，**不入 git**（`.gitignore` 已含 `release/`）。若需异地备份由用户自行处置。

**S-4 依赖治理（P1-6）**

```bash
./gradlew --offline versionCatalogFormat                       # 25 处字面量 → gradle/libs.versions.toml
./gradlew --write-verification-metadata sha256,md5 :app:assembleRelease :app:testDebugUnitTest :tools:trainer:test
```

**S-5 门禁落成钩子（P1-5）**

```sh
#!/bin/sh
# .git/hooks/pre-commit —— 只挂"快"的那道；全量门禁留在发版前
cd "$(git rev-parse --show-toplevel)"
./gradlew --offline :app:lintRelease -q || exit 1
```

**S-6 文档回写（P1-7 / P1-9）**：README 行号 25→24；RELEASES 用例数回写 1,034/123 并注明"由脚本产、不手填"；PROJECT_GUIDE 按自己声明的清单重写；新增 `docs/DEPLOY-TV.md`（装机→备份→回滚→`identity_hash` 不匹配处置→验收模板，素材已在 `.test/qa-*` 与 `evidence/` 里，属**汇编**非新写）；APK↔commit 对照表（含 v0.4.74 缺号说明）落 `RELEASES.md` 附表。

### 3.1.5 落地实录（2026-11-05 20:30 起、至 2026-11-06 14:55 收口，分三个时段跨过午夜；本轮已全部重跑两道门禁与设备取证）

> 口径：**设备 = 雷电 9（index 0）/ Android 9 / sdk 28 / 25060RK16C / `emulator-5554`**；
> 包 = v0.4.79-offline（versionCode 83）；轮次 r1–r10；取证目录
> `docs/superpowers/specs/evidence/2026-11-05-shortfix-device/`（每轮独立 logcat + 带时间戳截图）。

**S-1 主线程预算封顶（P1-2）— 已落地**

| 项 | 落地位置 | 量化结果 |
|---|---|---|
| 预算常量 | `core/data/LibraryReadiness.kt:57`（`MAIN_THREAD_AWAIT_MS = 2_000L`）、`:64`（`awaitBudgetMs(onMainThread)`） | 主线程最坏阻塞 **30,000 ms → 2,000 ms（−93.3%）**，为 Android 5 s input ANR 阈值的 **40%** |
| 取库入口 | `core/data/local/AppDatabase.kt:51-60` | 按线程取预算；放行语义与 30 s 分支逐字一致（换库/体检区间会改名在用库文件，**不许**改成"超时不开库"） |
| 单测 | `LibraryReadinessTest`（9 例，本轮 +4） | 断言主线程预算 < 5,000、后台预算 == `DEFAULT_TIMEOUT_MS`、主线程严格小于后台、门闩未开时按预算及时返回 |
| 设备 | r1–r10 共 10 轮冷启 | `Displayed` 稳态 **338–579 ms**（修复前稳态 338–526 ms，无回归）；ANR 记录 **0 条**；`W/AppDatabase`（主线程取库告警）**0 条** |

诚实边界：本机启动链上没有任何主线程取库调用点（与 P1-2 定性一致——潜伏风险而非现存缺陷），
所以 2 s 封顶在设备上**无法被自然触发**；设备证据只能证明"无 ANR + 冷启动未劣化"，
最坏阻塞上界由单测断言保证。触发该路径需要走待恢复换库，属破坏性操作，本轮不做。

**S-2 日志剥离 + 锚点换通道（P1-3）— 已落地**

| 项 | 落地位置 | 量化结果 |
|---|---|---|
| 剥离规则 | `app/proguard-rules.pro:46-50`（`-assumenosideeffects` 覆盖 v/d/i） | dex 层 **v/d/i 调用点 170 → 2（−98.8%）**：交付包 v=3/d=81/i=86，修复包 v=0/d=0/i=2 |
| 锚点通道 | 新增 `core/util/PerfLog.kt`（34 行，走 `Log.println`）；22 处验收锚点迁移：`HomeScreen` 14 / `MainActivity` 1 / `HomeViewModel` 1 / `ServiceLocator` 1 / `LibraryIntegrity` 1 / `PlayerScreen` 4 | dex 层 `Log.println` **1 → 23**，`Log.w/e` **不动**（异常留痕面保留） |
| 体积 | 同树 A/B 控制变量（仅注释掉规则重建） | **−12,446 B APK / −26,220 B dex** |
| 设备 A/B | r6（交付包）vs r9（修复包），同一脚本同样操作序列 | 业务 tag 的 V/D/I 行数 **22 → 18**；消失的恰是 4 条原始 `Log.*`（`DataInitializer` 3 + `RedtvApp` 1），**14 条 PerfLog 锚点逐条存活**（`HomeFocus` 8 / `ServiceLocator` 阶段耗时 8 / `HomePerf` 1 / 体检 1，落地数 `landed=true` 全在） |
| 幸存者核对 | dex 内仅存的 2 处 `Log.i` | 实参求值有副作用（R8 不敢摘），两处均无片名，不构成内容外泄 |

**S-3 mapping 归档（P0-1 后半 / 原 3.1 S-4）— 已落地**

| 项 | 落地位置 | 量化结果 |
|---|---|---|
| 归档任务 | `app/build.gradle.kts:201-234`（`archiveMapping`，`assembleRelease` 用 `tasks.matching + finalizedBy` 接线） | 实测触发：`> Task :app:archiveMapping` |
| 成对产物 | `release/mapping/mapping-<versionName>-<versionCode>-<短 hash>.txt` + `.gz`（`app/build.gradle.kts:200-234`） | 原件 **37,170,913 B** → gzip **3,042,547 B（12.5×）**。命名原本只含 versionName（缺陷 P1-10）已修；**gz 已按用户裁决入库**（+3.0 MiB/版，`820a0af` 首次入库被行尾转换损坏 → P1-11 → `c9b0d29` 重录干净 blob） |
| 版本可追溯 | `.gitignore:20-26` 改 `release/*` + `!release/mapping/` + `release/mapping/*.txt` | `git check-ignore` 实测：APK 仍排除、原件仍排除、**只有 gz 可入库**（用户裁决：+3.0 MiB/版） |
| 可用性实证 | `retrace-demo.ps1` + SDK `retrace.bat` | 设备抓到的混淆栈 `f6.d` / `z5.f0` / `com.redtv.tv.RedtvApp.onCreate(SourceFile:220)` 还原为 `androidx.work.impl.constraints.trackers.BroadcastReceiverConstraintTracker` / `WorkManagerImpl.initialize(...:206)` / `RedtvApp.onCreate(RedtvApp.kt:28)`；与 `RedtvApp.kt:28/48` **逐行对账成立** |
| 反模式守杠 | 未把 mapping 放进 `assets`（地图随包分发 = 混淆归零），守卫测试钉住 | `ReleaseLogHygieneGuardTest` |

**S-4（本轮取证中新发现，报告初稿未含）mapping 有但行号全为 0 — 已修**

| 项 | 内容 |
|---|---|
| 发现过程 | 首次 retrace 只能还原类名/方法名，行号清一色 `:0` |
| 根因 | AGP 默认用的是 `proguard-android-optimize.txt`，实测其 8.2.2 版第 24-30 行的 `-keepattributes` 清单**不含** `SourceFile` 与 `LineNumberTable` |
| 量化证据 | v0.4.79 旧 mapping：原始行号 >0 条目仅 **73 条** vs 零行号 **147,766 条** |
| 修复 | `app/proguard-rules.pro:34-35` 两行：`-keepattributes SourceFile,LineNumberTable` + `-renamesourcefileattribute SourceFile` |
| 效果 | 原始行号 >0 条目 **73 → 233,950**；零行号条目 **147,766 → 26,466**；retrace 输出从 `RedtvApp.kt:0` 变 `RedtvApp.kt:28` |
| 代价 | APK **+4,010 B**（31,326,180 → 31,330,190，+0.013%）；mapping 原件 +14.4 MiB（不入库）/ gz +1.22 MiB/版 |
| 体积红线 | 距 36,700,160 B 红线余量 **5,369,970 B** |

**S-5 归档链路的两处回头补锅（P1-10 / P1-11）— 已修**

这两个缺陷都不是审计初始清单里的，而是**本报告的 S-3 方案在执行与入库后的验证里拆出来的**——
所以它们同时是发现，也是对本报告自身方案的自更正（详见 §七）。

| 项 | 内容 |
|---|---|
| P1-10 命名顶档 | 旧档名只拿 versionName，一个发布周期内不变；11-01 交付包与 11-05 验证包因此共用归档位。现名 `mapping-0.4.79-offline-83-5a0b17f.txt.gz`（versionCode + HEAD 短 hash，git 不可用退 `nogit`）。TDD 红灯 11 tests / 1 failed → 实现 → 提交 `b85a068`（3 files / +53 −4） |
| P1-11 二进制漏标 | `git add` 时已报 `CRLF will be replaced by LF`，当时当噪音。事后用 `git cat-file -s` 对账：库里 **3,042,504 B** vs 工作区 **3,042,547 B**（差 43 B），旧 blob `d636806` 解压报 CRC 不匹配。现 `.gitattributes:19-23` 补 `*.gz` / `*.tzst` / `*.zst` binary，`git rm --cached` 重录为干净 blob `e71c6cc`。TDD 红灯 12 tests / 1 failed（`ReleaseLogHygieneGuardTest.kt:230`）→ 提交 `c9b0d29`（4 files / +30） |
| 闭环实证 | `.test/retrace_from_repo_1106.ps1`：**不进工作区**，直接从 `git rev-parse HEAD:<gz>` 取 blob → gunzip 得 37,170,913 B → SDK `retrace.bat` 吃 r10 的混淆帧 → 输出 `RedtvApp.onCreate(RedtvApp.kt:28)` / `cancelLegacyDailyCollect(RedtvApp.kt:48)`（exit=0，全文 `.test/retrace-from-repo-1106.txt`）。这一步才是“地图在版本库里真能用”的直接证据 |
| 附带 | `.gitignore` 补 `hs_err_pid*.log` / `replay_pid*.log`：门禁首次全量跑撞上测试执行器 native malloc 失败（`CatalogKeysSqlTest` 被带崩，269 tests / 1 failed），崩溃转储直接落在模块根——重跑即绿，确认是环境抖动不是代码回归（已录入 §五） |

**本轮门禁与测试台账**

| 门禁 | 结果 |
|---|---|
| `:app:testDebugUnitTest --rerun-tasks` | **三次全量跑**：08:42 → 123 类 / **1,051** 例 / 0 fail（短期三件落地后）；14:39 → **环境抖动作废**（native malloc 失败，269 tests / 1 failed，仅跑过部分）；14:45 → BUILD SUCCESSFUL in 1m53s，**123 类 / 1,053 例 / 0 fail / 0 error / 0 skip**（审计基线 1,034 → +19）。计数方式：`Get-ChildItem app/build/test-results/testDebugUnitTest -Filter TEST-*.xml` 逐个取 `testsuite.tests` 求和（`.test/count_tests.ps1`） |
| `:app:lintRelease --rerun-tasks` | **2026-11-06 14:46 重跑**（最后一次代码改动之后）：BUILD SUCCESSFUL in 1m15s，25/25 tasks executed；`lint-results-release.xml` 计 **total=16 / errors=0 / warnings=16**（ModifierParameter 4、BatteryLife 2、ChromeOsAbiSupport 2、ApplySharedPref 2、StaticFieldLeak 2、ObsoleteLintCustomCheck/DataExtractionRules/UnusedAttribute/GradleDependency 各 1）——无本轮新增类别（`.test/count_lint.ps1`）；上一次 08:44 结果同口径 |
| 设备轮 | v0.4.79 × 25060RK16C(Android 9) × **10 轮**（r1 before / r2-r3 after / r4-r6 before / r7-r9 after / r10 linenums）；ANR **0**；每轮 logcat + 带时间戳截图已落盘。P1-10/P1-11 两笔**不开新轮**，因为零 app 源码改动且两条硬证据在手：磁盘 APK 仍 **31,330,190 B / mtime 11-05 20:57:05** 未变；设备在线实测（11-06 14:58）`emulator-5554` 仍装着 `versionCode=83 / versionName=0.4.79-offline / lastUpdateTime=2026-11-05 20:57:35`——**当前在用构建 = 本次入库地图对应的构建**，同源同批 |
| git | **已提交四笔**（作者均为 `redtv-dev <dev@redtv.local>`，**未打 tag、未 push**；时间为 `git log %ad` 实测）：<br>· `5a0b17f`（11-06 08:48，15 files / +474 −29）——短期三件修复本体；<br>· `b85a068`（11-06 14:36，3 files / +53 −4）——P1-10 归档命名；<br>· `820a0af`（11-06 14:36）——gz 首次入库（**该 blob 已损坏，被下一笔顶替**）；<br>· `c9b0d29`（11-06 14:47，4 files / +30）——P1-11 二进制属性 + 重录干净 gz。<br>按用户裁决的范围：只提交代码改动 + 一个 gz 归档件；**本报告与 `docs/…/evidence/` 取证目录仍未入库** |

---

### 3.1.6 增量落地实录（2026-11-06 17:40–19:15，P1-1 / P1-5 / P1-7 / P1-9）

> 设备口径与 §3.1.5 一致：雷电 9（index 0）/ `emulator-5554` / 25060RK16C / Android 9（sdk 28）；
> 本轮起手用 `ldconsole.exe launch --index 0` 拉起（模拟器并非常开），轮询 `sys.boot_completed` 第 8 次为 1。
> 取证目录 `docs/superpowers/specs/evidence/2026-11-06-p1-1-first-frame-gate/`（`identity.txt` + r1..r3 各 logcat / am / summary / 带时间戳截图）。

**S-1′ 门闩与实测对齐（P1-1）— 已修 `fb49b5f`（4 files / +140 −9）**

| 环节 | 内容与读数 |
|---|---|
| 根因量化 | 旧门闩 8,000 ms < 新装首启「数据初始化」**9,810 ms** ⇒ 新装用户第一屏**100% 走超时降级**，且降级后用无超时 `first{it}` 等第二次 `loadHome`，`finish()` 永不到达就留一个永久挂起协程 |
| TDD 红灯 | `LibraryReadinessTest` 4 条新用例（门闩 > 实测且 ≥1.5 倍余量 / 门闩 ≤20 s / 补拉封顶 >0 且 ≤`DEFAULT_TIMEOUT_MS` / 「门闩只有一个来源」的跨文件源码正则守卫），红灯形态 = 编译期 4 处 `Unresolved reference` |
| 实现 | `core/data/LibraryReadiness.kt` 新增 `FIRST_LAUNCH_GATE_MS = 15_000L`（KDoc 记 8s < 9,810ms 的实测对账）与 `POST_GATE_AWAIT_MS = 30_000L`；`HomeViewModel` 删本地 8s 常量、门闩改引共享源、补拉包 `withTimeoutOrNull`，两条取证线走 **`Log.w`** |
| 被语义变更打破的既有测试 | `迁移迟迟不就绪时超时放行 就绪后再补拉一次` 报 `expected:<[2]> but was:<[1]>`。根因**不是回归**：旧用例把「无超时」钉死，而 `advanceUntilIdle()` 会把新加的 30 s 封顶一起烧掉。处置 = 改 `advanceTimeBy(FIRST_LAUNCH_GATE_MS)+runCurrent()`，并**另加一条**专门验封顶收手的用例（`coVerify(exactly = 2) { repo.getHomeScreen() }`），不是放宽断言蒙过去 |
| 取证线级别为什么是 `Log.w` | 直觉上「超时放行」该记 `Log.i`，但 `proguard-rules.pro:46-50` 的 `-assumenosideeffects` 剥的是 **v/d/i** 三级 —— 记 `i` 等于 release 包里根本读不到（详见 §七） |
| 出包与装机 | `--offline :app:assembleRelease` 1m35s；APK **31,330,416 B** / MD5 `CF9B76C261C06C3BB9BB89B22EA65BF3`；`install -r` Success，`lastUpdateTime` 由 11-05 20:57:35 → **11-06 18:53:38**（晚于构建时间 ⇒ 测的是新包，不看文件名） |
| 三轮落地数 | v0.4.79 × 25060RK16C × **r1–r3**：`Displayed` **+876 / +451 / +387 ms**（报告 §1.6 稳态基线 338–579 ms 同档；876 是装机后首启含 dex 优化）；`首帧门禁超时放行` **0 行 ×3**；`迁移链在补拉封顶内仍未收尾` **0 行 ×3**；ANR **0** / 崩溃 **0**；阶段耗时「数据初始化 **561 ms**」（升级装机档 476–721 ms 区间内）⇒ **无回归** |
| 脚本踩坑（留证） | `.test/round_p11_1106.ps1` 三处修：① `.ps1` 被执行策略拦 → `powershell -NoProfile -ExecutionPolicy Bypass -File`；② PS 5.1 按 ANSI 解析脚本内中文，正则失真 → 全改 ASCII 锚点（`15000ms` / `30000ms` / `W HomeViewModel`）；③ logcat filter `-s ActivityManager: I` 报 Invalid filter → `ActivityManager:*` |
| 未实测项（坦白） | 「新装首启」那一档需要 `pm clear` 或卸载重装。设备上是唯一副本的片库、release 包非 debuggable（`run-as` 不可用）、且**没有可验证备份** → 按红线停手，等用户先做一次可验证导出备份 |

**S-5′ 门禁落成钩子（P1-5）— 已修 `e4fb433`**

| 环节 | 内容与读数 |
|---|---|
| 装钩前 | `.git/hooks/post-commit` / `post-checkout` 各 **10 字节**（`#!/bin/sh` 空壳，坐实本报告 §1.2 的判断） |
| 正本 | `tools/git-hooks/pre-commit` 25 行：`set -e` + `cd toplevel` + 只跑三条守卫类（`ReleaseLogHygieneGuardTest` / `LibraryReadinessTest` / `HomeViewModelTest`），`--offline -q`；注释写明快/全量分工、装法、以及**校验办法** |
| 守卫 | `ReleaseLogHygieneGuardTest` +2 条：正本必须点名三条守卫且不含 `--no-verify` / `\|\| true` / 提前 `exit 0`；安装态正文 >200 B 且含 `testDebugUnitTest`（非 git 检出用 `Assume` 跳过） |
| 红灯 | 第一次跑出 **14 例全败**（`IllegalStateException` 找不到脚本）——根因是**测试工作目录 = 模块目录 `app/`**，候选路径写成 `../../tools/…` 差一级；改成 `../tools/…` 后红灯精确为 `14 tests completed, 1 failed`（就是空壳那条） |
| 正向实证 | 装钩 1,294 B；`e4fb433` 实提交触发钩子并打印「快门禁（守卫测试，不含全量）… 快门禁通过」，整笔提交 **14.8 s** |
| 反向实证 | 临时把某条门闩断言翻红 → 提交时钩子报 `49 tests completed, 1 failed` / `BUILD FAILED in 20s` / **exit=1**，`git log -1` 仍是 `e4fb433`（提交被拒）；随后 `git checkout --` 复原并复跑守卫 EXIT=0 |
| 与 §3.1 S-5 提案的偏差 | 提案让钩子跑 `lintRelease`，实测单跑 **1m17s**、全量测试 **1m49s**——每提交都跑不可接受。落地改成只跑三条守卫类（快路径 ~20 s），**lint 与全量门禁仍留在发版前人工**，这条边界已写进 `docs/DEPLOY-TV.md` §6，不留口头 |

**S-6′ 文档回写与产物对照（P1-7 / P1-9）— `e4fb433`**

- `docs/DEPLOY-TV.md`（102 行，汇编件）：§2 的五个首启读数锚点把 P1-1 新增的两条 `W/HomeViewModel` 写成**验收口径（期望 0 行，出现即 P1-1 回归信号）**；§3 用代码出处讲清 `LibraryBackupGate` 五道闸与 `SCHEMA_MISMATCH` 处置；§4 的回滚含「从仓库 blob retrace」。
- APK↔commit 对照表：`.test/apk_commit_table.ps1` 首版 **30 行全 MISS**，根因是 PowerShell 传给原生命令时吞掉内嵌双引号（`git log -S 'versionName = "0.4.x"'` 失配）；改裸版本号做 needle 后只剩 **1 处真 MISS**（v0.4.62）。
- 门禁台账增量：19:10 `:app:testDebugUnitTest --rerun-tasks` BUILD SUCCESSFUL **1m49s** → 123 类 / **1,060** 例 / 0 fail（1,058 → +2 正是钩子守卫两条）；19:11 `:app:lintRelease --rerun-tasks` **1m17s** → **0 Error / 16 Warning**，类别条数与 §3.1.5 基线逐项一致（无新增）。

### 3.1.7 收口段实录（2026-11-06 20:00–20:56：备份先行 + 四项裁决落地 + P1-12 的 TDD 闭环）

本段起因：19:15 那轮收尾时把五个阻塞项交给用户裁决，用户给出四条硬口径——**只做备份+验证、不清库**；**全不动、保持 `--offline`**；**不打 tag、对照表就是归因依据**；**PROJECT_GUIDE 只加过期警告+指针、不改内容**。

本段两笔提交均已追加登记进 `RELEASES.md`「账本更正与增量登记」段（`885b2a7` 一并补登了上一轮漏记的 `e4fb433`）——PROJECT_GUIDE 顶部那块的「现行值看 RELEASES」指针因此不是空指。

收口段门禁台账（均 `--offline --rerun-tasks`，日志 `.test/gate-test-1106g.log` / `.test/gate-lint-1106g.log`）：20:52 `:app:testDebugUnitTest` BUILD SUCCESSFUL **1m28s** → 124 类 / **1,063** 例 / 0 fail / 0 error / 0 skipped（1,060 → +3 正是 P1-12 三条）；20:53 `:app:lintRelease` BUILD SUCCESSFUL **50s** → **0 Error / 16 Warning**，类别条数与 §3.1.5 基线逐项一致（无新增）。

**S-7′ 备份先行（checklist 第 1 项首次有验收件）**

| 环节 | 实测 |
|---|---|
| 前置身份 | 仍装 versionCode=83 / `0.4.79-offline` / lastUpdateTime 2026-11-06 18:53:38；READ/WRITE_EXTERNAL_STORAGE 均 `granted=true`；/sdcard/redtv 已有 26 份历史备份（最新 2026-10-31 09:07） |
| 导航（rail 不认 tap） | tap 设置(1808,79) 进页 → tap rail **无效**（rail 是焦点驱动，初始焦点在 pane）→ 按 **LEFT**（截图确认焦点环回到 rail「影视接口」）→ DOWN×4 到「片库备份」→ RIGHT 进右栏→ **UP 一次**到「现在导出」；每步都靠截图核金色焦点环 |
| 避开陷阱 | RIGHT 进 pane 时焦点落在**备份列表首行**，此处按确定会选中待恢复备份，必须避开（已写进脚本注释：不再挪焦点） |
| 触发与落件 | `.test/backup_export_1106.ps1`（53 行）：identity / dir_before / `logcat -c` / keyevent 66 / 轮询落件 / `Start-Process` 重定向 logcat 保原始字节 / dir_after / 截图 → **waited_rounds=1 new_file=redtv-20261106-2035.db** |
| 字节一致性 | 81,235,968 B + -shm 32,768 + **-wal 0 B**（导出前 `wal_checkpoint(TRUNCATE)` 的结果，与 `archive/watermark-20261011/step2-backup.md` 已知口径一致）；**设备 `md5sum` 与本地 `Get-FileHash MD5` 逐字节相同** = `1aae1b21976c642d51b1156c70d98c6e` |
| 库健康 | `platform-tools\sqlite3.exe`：**`PRAGMA integrity_check` = ok**、**`user_version` = 3**、**`identity_hash` = `4caf5941ccb79f4107befcaca44030a3`**（= `schemas/3.json`）、表清单含 `tb_source_cursor` |
| 内容对账 | `video_live(deleted=0)` **1256** / 其中 `status=1` **1232** + `status=0` 下架 **24** / 墓碑 **512** / 进度 **25** / 线路 **564,780** / 源站 **19** / 待查表 **0** / 水位线 **57** |
| UI 交叉验收 | 设备重 dump：新行显示「本机存储 · 2026-11-06 20:35」+「**1232 部 · 25 条进度**」—— 与 `LibraryBackupGate.LIVE_COUNT_SQL`（`status = 1 AND deleted = 0`）**逐字一致**；差点把“1232 vs 1256”当成 bug 报，实为口径差异（注释早已写明「清退过的墓碑和下架的都不算」） |
| 仍未做 | 备份只落在本机 `.test/backup-1106/`，**异地一份仍待用户**；因用户裁决不清库，P1-1「新装首启 9,810 ms」那一档依旧只有推算值 |

**S-8′ P1-12 的完整 TDD 闭环（本轮唯一仍走红灯→实现→绿灯的一项）**

1. **诱因**：备份对账时必须确认 asset 库指纹与设备库指纹的关系，`AppDatabase.kt:36` 的注释说两者「必须一致」，而实测一个是 `e148e706…`、一个是 `4caf5941…`。
2. **红灯（先把注释原话钉成断言，而不是先改注释）**：新建 `PresetLibraryLineageTest`，断言 `assetHash == schemas/<latest>.json 的 identityHash` → 20:44 实跑 `1 test completed, 1 failed`，`ComparisonFailure: expected:<4caf5941ccb79f4107befcaca44030a3> but was:<e148e706026c4735652fcd3f6b6aa356>`（日志 `.test/red_lineage.log`，用例级 XML 已归档）。
3. **判定而非猜测**：拉三方对账——设备运行库/当日备份 = v3 指纹；asset = `user_version` **1** + `1.json` 指纹；`AppMigrations` 有 `Migration(1,2)`、`Migration(2,3)` 两步，而 `AppDatabase` **刻意不开** `fallbackToDestructiveMigration`。结论：asset 停在旧指纹是**正确形态**，Room 迁移收尾会重写指纹；注释错在把「与该版本 schema 自洽」说成「与编译 schema 一致」。
4. **实现**：改 `AppDatabase.kt` KDoc（+6/−2）为正确不变量，并补上 11-06 实测行数对账（总 1345 / 活 872 / 墓碑 473，与旧注释逐字吻合，这一段没漂移）；测试改钉真不变量 3 例。
5. **绿灯**：20:45 `--tests "*PresetLibraryLineageTest"` BUILD SUCCESSFUL 42s，用例级读数 `tests="3" skipped="0" failures="0" errors="0" time="0.164"`。
6. **工具选型说明**：没上 Robolectric（用户裁决保持 `--offline`），而是沿用已有先例 `Migration2To3SqlTest` 的纯 JVM + sqlite-jdbc 读真 asset；schema JSON 不引 JSON 库，正则取单值。
7. **自加防护**：迁移链逐格走的 while 循环加了步长上限断言——写坏一条 `Migration(start >= end)` 就会把门禁跑成死循环而不是红灯。

**S-9′ 失败与纠正（本段踩的坑，只记真的）**

- **PowerShell 5.1 吞内联 SQL 里的 `||`**：把拼接型 SQL 内联进双引号参数直接报「标记"||"不是此版本中的有效语句分隔符」+「字符串缺少终止符」；改为 SQL 落文件后 `'.read path/to/counts.sql'` 单引号传入，一次过。
- **列名猜错**：先按 `state` 查报 `no such column`；`tb_video` 实有 16 列，过滤位是 `status` / `deleted` / `mod1_state`。
- **表名猜错**：写了 `tb_progress`/`tb_line`/`tb_source`/`tb_review_pending`；`.tables` 实读为 `tb_watch_progress` / `tb_play_line` / `tb_source_site` / `tb_target_list`。
- **把口径差异当成 bug**：见上表 UI 交叉验收一行——如果没有先去读 `LIVE_COUNT_SQL`，就会写进一条假 P1。
- **报告自身写错两处**：初稿把 asset 与备份件指纹不一致当成待修缺陷列入欠账；又误称仓内「没有 tag」。实跑 `git tag --list` 得 **18 个**（含 `v0.4.79-offline` → `c255821`），已在 §七 自更正。

---

### 3.2 中期重构（第 3–6 周）

| 目标 | 做法 | 硬约束边界 |
|---|---|---|
| **首启 9.90 s → ≤ 5.0 s（P50）** | ① 首屏先渲染分类导航骨架 + 续播栏（不依赖全量片库）；② asset 拷贝分段可中断；③ `LibraryIntegrity` 体检结果按库指纹缓存到 prefs（同指纹免重测，把 9.81 s 摊成一次性） | UI 不变：骨架须与现有首页同尺寸同焦点序，`AppNav.kt` 路由不动 |
| **迁移链统一** | 抽 `MigrationMarker`（PREFS/KEY_DONE/VERSION + runIfNeeded/resetMarker 模板），6 份各减 ~12 行；prefs 文件名收敛命名规范 | 行为不变：**已装机上的 prefs 文件名不能改**（改了会重跑迁移），只能新增抽象复用旧 key |
| **`HomeScreen.kt` 1,051 行拆分** | 按注释既有边界切 `CarouselRow`(:902-960) / `GridRows`(:1050-1053) / 焦点层，DIAG 决策注释**随代码搬走** | 轮播**必须保持非懒 `Row+horizontalScroll`**（`:210` DIAG-C：改懒则 4/4 崩），不能为减纹理翻改，除非先有真机验证 |
| **三大屏补测** | 每屏 ≥1 个 Robolectric 冒烟（焦点移动序 + 关键态断言），合计 ≥18 例；把「下8上8」DPAD 序列固化成可复跑测试 | 只增测试，不动实现 |
| **Mod1 内存路径** | 13 MB ByteArray 整包入堆改为直接从文件建 session，消除一次全量堆拷贝 | **不改分发位置**（模型挪出 APK 触 `AGENTS.md` 红线）；若体积反增须回用户裁决 |

### 3.3 长期技术债路线图（里程碑与验收标准）

| 里程碑 | 时间 | 验收标准（可复核） |
|---|---|---|
| **M1 可观测性建成** | W46 末 | release 内 `Log.v/d/i` 调用点 = 0；`release/mapping/` 与 APK **1:1**；门闩常量有实测注释锚点 |
| **M2 门禁可信任** | W48 末 | `pre-commit` 非空且实跑拦截 ≥1 次；`verification-metadata.xml` 覆盖全部解析坐标；版本字面量 **25 → 0** |
| **M3 首启达标** | W47（S 段）/ W50（重构段） | 新装首启「图标→首页有内容」P50 **≤ 5.0 s**、P95 ≤ 7.0 s（现 9.90 s）；二次冷启 ≤ 1.5 s；`Choreographer: Skipped` **47 → ≤ 8 帧**；`Davey > 800 ms` **2 → 0**；≥3 轮独立 logcat + 时间戳截图 |
| **M4 盲区收敛** | W51 末 | 无同名测试行 **6,753 → ≤ 2,900（20%）**；三大屏各有 Robolectric 冒烟；接入 Kover 后行覆盖率首次有数（目标 ≥55%） |
| **M5 文档自证** | W51 末 | 4 处漂移清零；`DEPLOY-TV.md` 由**未参与本会话的**执行体照做成功一次装机+回滚 |
| **M6 债清零** | W53 末 | >1,000 行文件 1 → 0；跨文件重复行率 3.57% → ≤1.5%；`core/network` 空包删除；APK↔commit 对照 30/30 |

---

## 四、上线前 checklist（14 项）

> 负责人按角色写（本项目实际是 1 人 + Agent 协作，无花名册）：**用户** = 内容与发布裁决权（AGENTS.md 明文）；**Agent** = 实现与取证；**设备轮** = 雷电 `emulator-5554` 验收执行体。

| # | 任务 | 负责人 | 截止 | 验收方式（硬性证据） |
|---|---|---|---|---|
| 1 | **装机前库备份双份**（`redtv_bk_YYYYMMDD.db` + 异地一份），确认备份可被 Room 打开 | Agent | **W46 周三** | 备份件 md5 + `PRAGMA integrity_check` = `ok`；**无验证备份即禁止任何装机动作**（AGENTS.md 设备红线） |
| 2 | **三道门禁全绿**：`:app:testDebugUnitTest --rerun-tasks` + `:app:lintRelease`(error=0) + `:tools:trainer:test` | Agent | W46 周五 | `full-gate.log` 全文，含 `BUILD SUCCESSFUL` 与用例计数 |
| 3 | **release 日志剥离生效核验**（S-2） | Agent | W46 周五 | 反编译 release dex，`android/util/Log->v/d/i` invoke 计数 = **0**（基线 101）；`PerfLog` 锚点在 logcat 仍逐字可读 |
| 4 | **mapping 与 APK 1:1 归档**（S-3） | Agent | W46 周五 | `release/mapping/mapping-<versionName>.txt.gz` 存在，且能成功 retrace 一条人造混淆栈 |
| 5 | **ANR 修复设备实证**：主线程预算 2 s 生效 + 七阶段读数不变 | 设备轮 | W47 周三 | `AppDatabase` 的 `Log.w/Log.e` 时间戳行 + 阶段耗时 logcat + 带时间戳截图，≥3 轮 |
| 6 | **首启性能压测达标**：≥3 轮新装冷启 + ≥3 轮二次冷启，取 P50/P95 | 设备轮 | W47 周五 | 每轮 logcat 含 `数据初始化 完成，耗时 Xms` + `HomePerf loadHome`；**P50 ≤ 5.0 s，P95 ≤ 7.0 s** |
| 7 | **DPAD 焦点回归 ≥3 轮**（含「下8上8」连翻、轮播、返回栈） | 设备轮 | W48 周三 | serial+boot_id+model+sdk 锚定；落地数 ≥ 上轮；截图金色焦点环；前后 uiautomator dump 逐字节比对记录 |
| 8 | **依赖治理落地**（S-4） | Agent | W48 周五 | `libs.versions.toml` 存在；带校验和模式下 `--offline :app:assembleRelease` 成功；版本字面量 25 → 0 |
| 9 | **门禁钩子非空并拦截成功 ≥1 次**（S-5） | Agent | W48 周五 | `cat .git/hooks/pre-commit` 全文；一次故意 lint-error 提交被拦截的记录 |
| 10 | **体积红线守线**：交付包 ≤ 36,700,160 B 且余量 ≥ 4 MB | Agent 报数 / **用户裁决** | W50 周五 | zip 逐条压缩字节清单（本报告用的 `zipdiff` 方法）；**越线立即停手报数，不砍 ABI、不改压缩开关、不挪模型** |
| 11 | **MOD-1 内容闭环清零**（仅含内容改动的包）：四门槛全绿 + 存疑 0 / 未裁 0 / 清退欠账 0 | **用户**逐条裁决 + Agent 跑工具 | W51 周五 | `:tools:trainer:review` 收工面板截图四指标同时为 0 + `backtest.md` 最近一次绿 |
| 12 | **全量回归 + 文档回写**（README/RELEASES/PROJECT_GUIDE/新 DEPLOY-TV.md） | Agent 写 / 用户读 | W51 周五 | 4 处漂移逐条划掉；`DEPLOY-TV.md` 由新会话照做成功 |
| 13 | **灰度与回滚预案演练**：旧包 md5 在案、回滚一条命令可执行、设备库可从备份恢复 | Agent + 用户 | **W52 周三（冻结）** | 一次真回滚（旧包重装 → 数据还在 → 首屏正常）的完整 logcat + 截图 |
| 14 | **发布裁决**：HEAD ≠ 交付包口径，确认交付件字节/md5 与 `RELEASES.md` 一致 | **用户** | W52 周五 | 交付包 md5 入账本；未经明确要求不 `push`、不打 tag |

**状态回写（2026-11-06 08:50 初写，14:55 补 P1-10 / P1-11 两行）**

| # | 项 | 状态 | 实测证据（对应 §3.1.5） |
|---|---|---|---|
| 2 | 三道门禁 | ✅ **三项全绿**（11-07 九次回写：第三道 `:tools:trainer:test` 本轮补跑，不再是「本轮未跑」）。本轮现跑读数：`testDebugUnitTest` 全量 **127 类 1,075 例 / 0 fail / 0 error**（含 P1-2 新增 `DatabaseCallSiteGuardTest` 3 例；计数取全量重跑后的逐 XML 聚合，**非** `--tests` 过滤跑残留——正是本行旧值踩过的坑）；`lintRelease` **0 Error / 16 Warning**（`--rerun-tasks` 现跑）；`tools:trainer:test` **349 例 / 0 fail / 0 error / 0 skip**（逐 XML 求和 = trainer 源码 `@Test` 349）。旧值留档：11-06 为 123 类 1,053 | `.test/gate-test-1107e.log` / `.test/gate-lint-1107d.log`（trainer 本轮 `BUILD SUCCESSFUL in 1m 16s`，未 tee 独立日志）；旧：gate-test-1106d.log / gate-lint-1106c.log |
| 3 | release 日志剥离核验 | ✅ **超额完成**：dex 层 `Log.v/d/i` invoke **170 → 2**（验收线写的是基线 101，那是源码级 `Log.*` 计数；dex 实测 v3+d81+i86=170）；剩余 2 处已逐条核对为不含片名/路径的常量消息 | `dexstat-new.txt` / `dexstat-old.txt` / `dex_logstat.ps1` |
| 4 | mapping 1:1 归档 + 可 retrace | ✅ **三轮才收口**：① 已归档并 gz；② 发现光归档不够，AGP 默认 optimize 规则不保留行号表（§七）；③ 发现同版号顶档（P1-10）与 gz 入库即损坏（P1-11）。现从**仓库 blob** retrace 成立，不再只依赖本机磁盘 | `retrace-report-r10.txt` + `.test/retrace-from-repo-1106.txt` |
| 5 | ANR 修复设备实证 | ✅ **10 轮**（≥3 轮门槛已满足）：稳态 Displayed before 338–526 ms vs after 350–579 ms（无回归）；ANR 0 条；`W/AppDatabase` 0 条 | r1–r10 目录各自 `am_*.txt` + `logcat_*.txt` + `screen_*.png` |
| 1、6–14 | 备份双份 / 首启压测 / DPAD 焦点 / 依赖治理 / 钩子 / 体积 / MOD-1 / 文档 / 回滚 / 发布裁决 | ⏳ **未开工**，属 W47 以后的中期项。关于第 1 项要说清：本轮 10 次设备取证只做**保留数据的覆盖安装**，**未卸载、未 `pm clear`**（每轮 logcat 仍能看到完整首页与片库读数，可证数据未丢），AGENTS.md 「无验证备份绝不卸载/清数据」红线未被触碰；但要求的验收件（双份 `.db` + md5 + `PRAGMA integrity_check`）**仍未产出** —— 工作区最新的库备份停在 2026-10-12【此行为 19:15 快照，**20:40–20:56 收口段已产出当日可验证备份一份**，见下表第 1 行与 §3.1.7 S-7′；「双份」的异地那份仍未做，归用户】 | — |

**状态回写（2026-11-06 19:15 增量轮覆盖第 6 / 9 / 12 三项；20:40–20:56 收口段再覆盖第 1 项，见下表末行）**

| # | 项 | 状态 | 实测证据（对应 §3.1.6 / §3.1.7） |
|---|---|---|---|
| 9 | 门禁钩子非空并拦截成功 ≥1 次 | ✅ **超额**：验收线要的是「一次故意 lint-error 提交被拦」，实际用**翻红守卫断言**做了反向实证 —— `49 tests completed, 1 failed` → `BUILD FAILED in 20s` → **exit=1、提交被拒、HEAD 未动**；另有正向一笔（`e4fb433`，14.8 s 通过）。钩子正文 1,294 B 已入库（`tools/git-hooks/pre-commit` 正本 + 两条守卫钉住安装态）。**与 §二台账不矛盾**：本项只考“钩子非空且能拦”，已超额；P1-5 本身记 ◐ 是因为“无 CI + 全量两道仍人工”这两个更宽的口径未动 | `.test/hook_fire_evidence.txt`（钩子 stderr 实录）；§3.1.6 S-5′ 表 |
| 6 | 首启性能压测（≥3 轮新装 + ≥3 轮二次） | ◐ **只完成二次档**：v0.4.79 × 25060RK16C × 3 轮，`Displayed` 876/451/387 ms、“数据初始化 561 ms”、超时放行 0 行。**新装那 3 轮仍缺**（需 `pm clear`；19:15 时是被第 1 项堵着，**20:40 后改口径：备份已可验证，但用户裁决「不清库」，所以这 3 轮是主动不做**），所以 P50/P95 现在**只能给升级装机口径**，不能拿去充数 | `evidence/2026-11-06-p1-1-first-frame-gate/r1..r3` |
| 12 | 全量回归 + 文档回写 | ◐ **四项文档动了三项**：README（升版 + 快门禁段）、RELEASES（追加账本更正段 + 30 行对照表）、`docs/DEPLOY-TV.md`（新建）。**PROJECT_GUIDE §3–§11 未重写**（理由见 §二台账 P1-7 行：本轮未重新取证，凭旧值改写是造新漂移）；“新会话照做成功”这一半验收也未跑 —— DEPLOY-TV 刚写完，还没有独立会话按它执行过 | `e4fb433`（5 files / +274 −2） |
| 1 | 装机前库备份双份 | ◐ **收口段已破硬前置（从「一份都没有」到「一份可验证」）**：按用户裁决「只做备份+验证、不清库」，走 app 内「现在导出」产出现场当日件 `redtv-20261106-2035.db`，并完成四重验证：① **设备 `md5sum` ≡ 本地 `Get-FileHash MD5`**（`1aae1b21…`，逐字节相同）；② `PRAGMA integrity_check` = **ok**；③ `user_version` = 3 + `identity_hash` = **`4caf5941ccb79f4107befcaca44030a3`**，与 `schemas/3.json` 一致（恢复闸要过的就是这个值）；④ 内容计数与 UI 读数交叉对账一致（1232 部 / 25 条进度）。<br>**验收线要求的是「双份」，现在只有本机一份 —— 异地那份仍待用户**；也因不清库，第 6 项的「新装 3 轮」依旧未采（此时是**用户裁决不做**，不再算被备份堵着） | `.test/backup-1106/`（备份件 + identity/dir_before/dir_after/logcat_export/screen_after）；`.test/backup-1106/counts.sql`、`counts_backup.txt`；§3.1.7 S-7′ 表 |

---

## 五、风险提示与备选预案

| # | 风险 | 触发条件 | 可能性×影响 | 备选预案 |
|---|---|---|---|---|
| **R1** | 雷电 GL 驱动侧 ANR / `GL_OUT_OF_MEMORY` **在真机上未归因**，扩机型可能大面积复现且读不出堆栈 | 新增机型 / 首页 24 张全屏纹理假设成立 | 中 × **极高** | ① mapping 先归档保证可读；② 轮播**分帧加载**（只组合可见 1 页 + 1 帧后预热），**不改回 Lazy**（DIAG-C 4/4 崩）；③ 真机首批只灰度 1 台，静置 45 s + 四连快进各 3 轮，`dumpsys dropbox` 计数为 0 才放量 |
| **R2** | **29 个第三方 CMS 源站（macCMS V10）不可控**：域名漂移、证书变更、线路整体判死 | 源站批量下线 / CDN 变更 | **高** × 中（成片库黑） | 既有兜底：`CollectorService.kt:135` 分段预算止损、`LineSpeedTester.kt:78` 并行测速、`PlaybackGate` 观看期让路、`DetailScreen.kt:115 videoGone` + `AppNav.kt:55` 退回首页。**补**：把"活源站数"做成设置页可见指标，低于阈值首页主动挂公告条而非静默少片 |
| **R3** | **35 MB 体积红线被内容批次击穿**（资产底盘：mod1 13 MB + 预置库 15.36 MB + 封面 0.53 MB 已在账） | 重训模型 / 片库行数翻倍 / 新 native 库 | 中 × **高**（合规裁决重启） | 明文处置已记录（`progress.md:298`）：**不许砍 `armeabi-v7a`、不许改压缩开关、不许把模型挪出 APK**；越线即停手报数带回用户。每次含资产改动的构建跑 zip 逐条比对，增量 >300 KB 必须写明来源 |
| **R4** | **`room_master_table.identity_hash` 与随包库不匹配 → 装机即崩，且不可回滚**（设备库唯一副本） | 加列/改表后忘记重生成 asset 库（历史已发生：`progress.md:306` 记 B7 加 `mod1_state` 未重生成，mtime 仍 10-28 08:07） | 中 × **极高** | ① 把"schema 变更 ⇒ 重生成 asset 库并核 hash"做成 pre-commit 守卫（比对 `AppDatabase.kt:20` 与 `assets/redtv.db` mtime）；② **绝不**开 `fallbackToDestructiveMigration`；③ 每次装机前必做 checklist 第 1 项 |
| **R5** | **签名证书单点**：`~/tools/redtv-release.keystore` 只有一份、归用户、Agent 不读不备份 | 文件丢失/损坏/换机 | 低 × **致命**（同签名升级永久断链，只能全新安装丢数据） | 用户侧：证书 + 口令 + 口令载体三份异地；工程侧：每次 release 把证书指纹记进 `RELEASES.md`，装前比对，指纹不符的包拒绝装机 |
| **R6** | minSdk21 + onnxruntime 1.20.0 + 13 MB 堆拷贝在低内存真机 OOM，且 `Mod1Model.kt:53` **静默退化**到旧 n-gram | `heapgrowthlimit < 96 MB` 机型 | 中 × 中（内容过滤质量下降而无人知） | ① 中期改文件直读 session；② 短期把 `broken=true` 与退化事件做到**设置页可见**（现在只 log）；③ 首批灰度排除 <96 MB growthlimit 机型 |
| **R7** | 无 CI + 不 push + 单人单机：7.23 GB 离线缓存与未提交改动一次磁盘故障即全丢 | 构建机故障 | 中 × 高 | ① 源码改动每日成 commit（用 `git -c user.name=redtv-dev`，仍不 push）；② 302 项未跟踪取证件收编或明确"可丢弃"；③ 缓存重建路径写进 `DEPLOY-TV.md`（须有离线 maven 镜像 tar 才能异地复现） |
| **R8** | 无崩溃上报（架构决定，无服务器），线上问题只能靠用户口述 | 任一线上异常 | 高 × 中 | 轻量替代：本地 crash sink 写 `filesDir/crash/latest.txt` + 设置页"最近异常"入口，**不联网、零隐私面**，约 1 人日；mapping 到位后这份本地栈即可还原 |
| **R9** | MOD-1 闭环欠账卡交付（含内容改动的包必须清零后才打，裁决权在用户） | 存疑/未裁/清退欠账任一 >0 | 中 × 中（工期不可控） | W51 内容闭环与 W52 冻结**串行**并预留 1 周缓冲；W51 末未清零则**顺延发布而非跳过闭环** |
| **R10** | **W52–W53 横跨圣诞/元旦**，设备轮与验收人可能不可用 | 假日 | 高 × 中 | 冻结提前到 **12/23**；灰度 12/23–12/29 静默观察；全量放 **01/05 之后**，不在假日窗口发新版 |
| **R11** | **仓库里的二进制归档件无人验完整性**：`.gitattributes` 逐个后缀声明 binary，清单是手写的——漏一个就静悄悄损坏（本轮 `*.gz` 实测被 autocrlf 吃掉 43 B）。同一坑对 `*.zst` / 任何新容器仍然开放 | 任何新一类二进制产物入库（地图/模型/备份） | 中 × **高**（给人“有地图”的错觉，比没有更误事） | ① 已补 `*.gz/*.zst/*.tzst` + 守卫测试 `gzip 归档件必须在 gitattributes 里声明为二进制`；② 入库后必做两条对账：`git cat-file -s HEAD:<路径>` == 工作区字节数，以及一次真解压/retrace；③ 长期把这两条包进 pre-commit（§3.1 钩子项） |
| **R12** | **门禁全量跑偶发环境抖动**：测试执行器 native malloc 失败，把一个正常绿的 SQL 测试带崩（本轮 14:39 实跑：269 tests / 1 failed，`CatalogKeysSqlTest.kt:62` SQLiteException），重跑即绿。**【11-07 第二次复发，且形态更阴】**：文档轮提交前复跑，17:04 那一跟 `BUILD FAILED`（`Native memory allocation (malloc) failed to allocate 1081696 bytes / Chunk::new` + `java.io.IOException: Connection reset by peer`），**而计数脚本对同一现场报出完整的「126 classes / 1,072 tests / 0 failures」** —— 因为红跟里测试 JVM 中途死亡时，结果目录里留下的可能是上一跟的完整 XML。只读计数不读 BUILD 结果，就会把作废跟当有效跟登记（17:06 重跑才是真跟：BUILD SUCCESSFUL 1m43s 且 126 份 XML mtime 全部同一时刻） | 并发构建 + 内存吃紧（本机无独立 Node、IDE Electron 占内存） | **仓内日志可数的两次**（`gate-test-1106c.log` 11-06 14:39、`gate-test-1107c.log` 11-07 17:04；本跟全量跟共十几跟，只有这两跟命中）× 中（把环境问题误读成代码回归，或反过来拿“重跑绿了”掩盖真回归，或拿上一跟的残留 XML 当作本跟计数） | ① 红灯先看日志/`hs_err_pid*.log` 里有没有 `Native memory allocation (malloc) failed`，有则本轮作废重跑；② 重跑必须**全量 `--rerun-tasks`**，不用 `--tests` 过滤（过滤会清空 test-results 目录，留下不可复核的计数）；③ 报告中必须同时留下作废跟与有效跟的日志名，不允许只报绿的那次；④ **【本跟新增的硬规则】报数前必须同时满足三件：日志尾行是 `BUILD SUCCESSFUL`、计数脚本的三个数、以及 XML 目录 mtime 全部落在本跟时间窗内（最早 mtime 必须晚于本跟起手时刻）—— 任一不符即该跟作废** |
| **R13** | **pre-commit 快门禁自己会顶掉全量计数现场**（11-07 P2 轮实撞）：钩子内部跑的是**三条守卫类的过滤测试**，Gradle 会把 `app/build/test-results/testDebugUnitTest/` 重写成只剩那几份 XML。本轮后果：16:47 全量跑出的 126 类 / 1,072 例是当时逐 XML 求和得到的，**16:52 提交（钩子触发）后目录只剩 3 份 XML**，那个数字当场不可复算 —— 任何人事后拿 XML 目录复核会读到 354 例这种碎片数，并误判「账本在说谎」 | 每一次走过 pre-commit 的提交之后；或任何人想在提交后复算门禁读数 | **高**（每次提交必发）× 中（不坏代码，只坏**证据的可复算性**） | ① **顺序定死**：门禁计数求和必须在提交**之前**做完并把三个数写进提交信息正本（本轮就是这么做的，`0d67d4b` 的信息自带 126/1,072）；② 提交后若需对外报数，**重跑一次全量 `--rerun-tasks` 并当场求和**（本轮 16:58 重跑实得同一组数：126 / 1,072 / 0 fail，日志 `.test/gate-test-1107b.log`）；③ 长期修法：钩子里给过滤跑加 `-Dorg.gradle.caching=false` 不够，**必须把钩子的结果目录改到 `build/test-results-hook/`**（改 `test` task 的 `reportsDir`/`binaryResultsDirectory`），与人工全量跑分目录；已当成本条登记，未在本轮实现 |

---

## 六、上线时间表（甘特，精确到周）

自然周：W45=11/02–11/08（本周）· W46=11/09–15 · W47=11/16–22 · W48=11/23–29 · W49=11/30–12/06 · W50=12/07–13 · W51=12/14–20 · W52=12/21–27 · W53=12/28–01/03

| # | 工作项 | 人日 | W46 | W47 | W48 | W49 | W50 | W51 | W52 | W53 |
|---|---|---|---|---|---|---|---|---|---|---|
| 1 | 备份双份 + 门禁基线复核（P0 前置） | 1 | **██** | | | | | | | |
| 2 | S-2 日志剥离 + 锚点换通道 + S-3 mapping 归档 | 2.5 | **██** | | | | | | | |
| 3 | S-1 门闩对齐 / 主线程预算封顶 + 守卫测试 | 2.5 | **██** | █▌ | | | | | | |
| 4 | 首启链路改造（asset 分段 + 骨架 + 体检缓存） | 5 | | **██** | █▌ | | | | | |
| 5 | S-4 catalog + verification-metadata | 1 | | | **██** | | | | | |
| 6 | S-5 门禁钩子 | 2 | | | **██** | | | | | |
| 7 | P1-4 三大屏 Robolectric 冒烟 ≥18 例 | 5 | | | | **██** | █▌ | | | |
| 8 | P1-8 Mod1 内存路径 | 3 | | | | **██** | | | | |
| 9 | P2-1/P2-2 `HomeScreen` 拆分 + prefs 抽象 | 4 | | | | | **██** | | | |
| 10 | S-6 文档回写 + `DEPLOY-TV.md` | 2.5 | | | | | ▌ | **██** | | |
| 11 | MOD-1 内容闭环（裁决留用户，R9） | — | | | | | █▌ | **██** | | |
| 12 | 全量回归 + 性能压测 + DPAD 焦点 ≥3 轮 | 4 | | ▌ | | | | | **██** | |
| 13 | 回滚演练 + **冻结（12/23）** | 1 | | | | | | | **██** | |
| 14 | 灰度静默观察（假日窗，不发不撤） | — | | | | | | | | **░░** |
| 15 | **全量发布** | — | | | | | | | | **★01/05** |

```
W46    W47    W48    W49    W50    W51    W52    W53
 |------|------|------|------|------|------|------|------|
 ████████████  快改：日志剥离 / mapping / 门闩            → M1 可观测性 (W46末)
       ████████████████  首启链路 9.9s → ≤5.0s           → M3 (W47 & W50)
                 ██████  依赖治理 + 门禁钩子              → M2 门禁可信 (W48末)
                       █████████  盲区补测 + Mod1 内存
                            ██████  HomeScreen 拆分 + prefs 抽象
                                  ██████  文档回写 / DEPLOY-TV   → M5 (W51末)
                                  ████████  MOD-1 内容闭环（用户裁决）
                                          ████████  全量回归+压测+焦点
                                                  ████  冻结 12/23 · 灰度观察
                                                          ★ 01/05 全量  → M6 债清零
```

**发布线定档：12/23 冻结 → 12/23–12/29 灰度静默 → 01/05 全量。**

**W46 进度的实际分比（2026-11-05 回写，11-06 14:55 补回头补锅一项）**：甘特表第 2、3 行（共 5 人日）已在本周前半段提前吃完 —— S-2 日志剥离、S-3 mapping 归档、S-1 主线程预算封顶均已落地并过门禁，额外还包进一项 S-4（`-keepattributes` 行号表）。**但同一批里多花了 0.7 人日拆自己埋的雷**（P1-10 命名顶档 + P1-11 gz 行尾损坏，均已修），这份额外成本不进入后续周目（守卫测试已钉住，不会三次重踏）。第 1 行（备份双份 + 门禁基线）**未完成**，仍是 W46 周三的硬性前置。因此 W46 剩余工作日可直接给第 4 行首启链路改造，不需顺延。
关键路径不是代码量（P0+P1 共 21 人日，W46–W51 装得下），而是 **①设备验收轮必须串行、每轮独立 logcat + 时间戳截图；②MOD-1 内容裁决权在用户，不可并行压缩**。这两条决定了"提前一周"不成立。

---

## 七、审计自更正（诚实记录）

| 早期表述 | 更正后 | 依据 |
|---|---|---|
| 「`LogSafe` 是日志封装，覆盖 23 处/7 文件」 | **`LogSafe` 是脱敏工具（`url`/`text`/`message` 三个纯函数），不发射日志**；23 处是"脱敏后仍走 `Log.*` 发射" | `core/util/LogSafe.kt` 全文 36 行 |
| 「proguard 有 1 条 keep + 7 条 dontwarn」 | 实为 **4 条 keep/keepclassmembers + 8 条 `-dontwarn`**；核心结论（无 `-assumenosideeffects`）不变 | `app/proguard-rules.pro` 全 27 行 |
| 「P1-2 主线程 30 s 阻塞是现存缺陷」 | 已核全部 17 个取库调用点均在 IO ⇒ **重定性为潜伏风险（无机器强制的约定）**，成本仍 0.5 人日 | `.test/audit1105/f2_callers.txt` |
| 「剥离面按 196→0 执行」 | **不可按级别整类剥到 0**：`Log.d`/`Log.i` 同时装着 13 处敏感打印与 20 处设备轮验收锚点，会打掉「版本×机型×轮次×落地数」验收线的读数依据 ⇒ 改为 `v/d/i` 剥离 + 锚点走 `PerfLog` | `.test/audit1105/f1_loglevel.txt`、`f4_anchors.txt`、`f5_d.txt` |
| 早前会话曾把聚合用例数报为 324 | 权威值：**审计时盘 @Test=1,034 / 账本 RELEASES.md=1,020 / XML 120 件**（324 源于自写 XML 解析脚本对嵌套 `<testsuite>` 失效） | `s4_out.txt`；本轮修复后重跑实得 **1,051 例 / 123 类**（11-06 08:42），补完 P1-10/P1-11 后为 **1,053 例**（14:45）。同时更正一个取证口径问题：上一时段报的 1,050 来自被 `--tests` 过滤跑覆盖前的残留计数，且 `test-results/` 最终只剩 1 个 XML —— 因此本轮不拿旧日志做数，而是全量 `--rerun-tasks` 重跑后逐 XML 求和 |
| 【本轮新增】「把 mapping.txt 归档下来，线上堆栈就能还原」（S-3 初稿口径） | **不成立**。归档只解决"有没有地图"，行号得靠 `-keepattributes` 保留 `SourceFile,LineNumberTable`。实测 AGP 8.2.2 默认引用的 `proguard-android-optimize.txt` 第 24-30 行清单里**没这两项**，retrace 能还原类名/方法名但行号清一色 `:0`；已补两行规则（代价 APK +4,010 B），有真行号条目 **73 → 233,950** | `app/build/intermediates/default_proguard_files/global/proguard-android-optimize.txt-8.2.2:24-30`；`app/proguard-rules.pro:34-35`；`retrace-report.txt` vs `retrace-report-r10.txt` |
| 【本轮新增】「把归档件放到 `release/mapping/` 就进了版本管理」（S-3 初稿口径） | **不成立**。`release/` 被旧 `.gitignore:20` **整目录排除**，且 git 不进被排除的父目录，内部任何 `!` 例外全部失效 —— 归档件事实上永远不行。已改为 `release/*` + `!release/mapping/` + `release/mapping/*.txt`，按用户裁决**只入库 gzip 件**（+3.0 MiB/版）；三条规则均用 `git check-ignore -v` 实跑验证（APK 仍排除 / 原件仍排除 / gz 可入库） | `.gitignore:19-26`；`ReleaseLogHygieneGuardTest.gzip 归档件必须被版本管理跟踪` |
| 【本轮新增】「验收基线 101 处可剥到 0」 | 实测口径应为 **dex 层 invoke 计数**：交付包 v3+d81+i86 = **170**（源码级 196 处 `Log.*` / 101 处 v·d·i 是另一个口径，两者不可直接相减）；修复后 v/d/i 降到 **2**（−98.8%）而非绝对 0 —— 那 2 处 `Log.i` 已逐条核对为不含片名/路径的常量消息 | `dexstat-old.txt` / `dexstat-new.txt` / `dex_logstat.ps1` |
| 【本轮新增】「归档件只要 git 里有，堆栈就能还原」（S-3 二稿口径） | **不成立**。git 里有的是被行尾转换处理过的 gzip 流：blob **3,042,504 B** vs 工作区 **3,042,547 B**（差 43 B），解压报 `GZip 尾注中的 CRC 与解压数据算出的 CRC 不匹配`。根因 `.gitattributes:5` 兜底 `* text eol=lf` + 本机 `core.autocrlf=true`，而二进制清单（`:9-18`）漏 `*.gz`——**同一个文件 `:7-8` 的注释就写着“二进制必须显式标出来，被当成文本做行尾转换就是直接损坏文件”**，注释拦不住漏标。教训：入库验证不能只看 `git ls-files` 有件，必须做字节对账 + 一次真解压 | `.gitattributes:5,7-8,9-18`；`.test/verify_gz_1106.ps1` 两次实跑输出；§二 P1-11 |
| 【本轮新增】「门禁第一次全量跑红了一个 SQL 测试，怀疑代码回归」 | **不是回归**。第一次（14:39）实为测试执行器 native 死亡：`Native memory allocation (malloc) failed to allocate 1239216 bytes`（`app/hs_err_pid8884.log`），269 tests 就断在那里；同代码重跑（14:45）1,053 例全绿。已录入 §五 R12，并把“作废跟日志一起留”写进取证习惯 | `.test/gate-test-1106c.log`（作废）vs `.test/gate-test-1106d.log`（有效）|
| 【11-06 收口段】`AppDatabase.kt:36` 的 KDoc「该文件的 room_master_table.identity_hash 必须与编译出的 schema 一致」 | **错，且危险**。实测：设备库/当日备份 = `4caf5941…`（= `schemas/3.json`，`user_version` 3），asset = `e148e706…`（= `schemas/1.json`，`user_version` **1**）—— 两者**本来就不该相等**。asset 停在旧版本指纹 + 开库时走 `AppMigrations` 链升级、Room 在迁移收尾重写指纹，才是正确形态。下一任如果照这句话去手改 asset 指纹，会得到一份「标 v3、表结构还是 v1」的坏库，而且新装首启就炸。已改 KDoc 并加 `PresetLibraryLineageTest` 3 例钉住真不变量（详见 §3.1.7 S-8′）。教训：**文档里写「必须一致」时必须同时写明“与哪个版本号一致”**，只说“与 schema 一致”在多版本 schema 下是有歧义的 | `PresetLibraryLineageTest` 红灯输出（`.test/red_lineage.log`）；`schemas/{1,2,3}.json` 实读；`platform-tools\sqlite3.exe` 对 asset 与备份件各跑一次 |
| 【11-06 收口段】本轮早期叙述里出现过「仓内没有 tag」「P1-9 补 tag 与不打 tag 冲突」 | **口径不准**。实跑 `git tag --list` = **18 个**，含 `v0.4.79-offline`（轻量 tag，直指 `c255821`）；P1-9 表里那个「仅 8 份有 tag」说的是 30 份 APK 能对上 tag 的个数，不是仓内 tag 总数。用户的「不打 tag」约束指的是**本轮新提交不补 tag**，两者不矛盾 | `git tag --list`；`git rev-parse --short v0.4.79-offline` = `c255821`；`git rev-list --count v0.4.79-offline..HEAD` = 11（该数为收口当时读数，现已 13，详见本表下方「P1-7 挂牌件自带活数」那一行）|
| 【11-06 收口段】差点把“备份件 1256 活条目 vs UI 1232 部”当成一条真 bug | **不成立，是口径差异**。`LibraryBackupGate.LIVE_COUNT_SQL` = `status = 1 AND deleted = 0`，我初查只用 `deleted = 0`；差的 24 行是 `status = 0` 的下架条目，实跑分布 `status|count` = `0|24` 与 `1|1232`。代码注释早已写明「清退过的墓碑和下架的都不算」。教训：**报数据不一致之前先读那条 SQL 的原文**，不要拿自己重构的查询当基准 | `app/src/main/java/com/redtv/tv/core/data/LibraryBackupGate.kt:106-109`；§3.1.7 S-7′ 表「内容对账 / UI 交叉验收」两行 |
| 【11-06 增量时段】§二 P1-7 把「README 的 manifest 行号漂移（25→24）」列为四处漂移之一 | **这条本身写反了，无可修**。实读 `AndroidManifest.xml` 第 25 行就是 `android:label="@string/app_name"`（24 行是 `android:banner`），README:10 引用的正是 25 —— 两者本就一致。P1-7 里 README 的真漂移是另一处：装包示例钉在已过期两个版本的 `v0.4.73-offline.apk`。教训：漂移条目必须带「实读的当前值」，只写「疑似差一级」会让人按错的基线去“修”一个本来对的地方 | `app/src/main/AndroidManifest.xml:24-26`；`README.md:10` |
| 【11-06 增量时段】§3.1 S-2 读下来像「验收锚点都在 release 里看得到，包括 `Log.i`」，P1-1 首启取证线因此按 `Log.i` 写了一版 | **不成立**。`-assumenosideeffects` 剥的是 **v/d/i 三级**，`Log.i` 在 release 包里不存在；能出厂的只有 `w`/`e` 与不走 `android.util.Log` 的 `PerfLog`（`Log.println`）。取证线已改 `Log.w`，`DEPLOY-TV.md` §2 的锚点表同步按 W 级写 | `app/proguard-rules.pro:46-50`；`fb49b5f` 的 `HomeViewModel.kt` |
| 【11-06 增量时段】§3.1 S-5 提案「钩子里跑 `lintRelease`」 | **量级不对**。`lintRelease --rerun-tasks` 实跑 1m17s、全量测试 1m49s，挂进每次提交会把开发节奏打死。落地只跑三条守卫类（~20 s），全量两道人工线明文保留在 `DEPLOY-TV.md` §6 | 本轮实测耗时（§3.1.6）；`tools/git-hooks/pre-commit` 注释 |
| 【11-06 收口段】P1-7 挂的「⚠️ 过期读数」牌里写死 `git rev-list --count v0.4.79-offline..HEAD = 11` | **挂牌件自己成了新的漂移源**。11 是 `0baea8b` 入库**之前**的数，该笔与后续 `83a8dbd`、`00b9e3d` 入库后实跑已是 **13**。这类「现跑的活数」写进静态文档只能标成历史读数 + 给命令，不能写成现行值；同批还发现入库文档指向了**未入库**的本报告，属悬空引用。两处已于 `83a8dbd` 一并改标 | 21:0x 实跑 `git rev-list --count v0.4.79-offline..HEAD` = 13；`docs/PROJECT_GUIDE.md:14,26` 现文本 |
| 【11-06 收口段】本报告把自己那一段回写的时戳写成「21:20」（开头回写记录、§二/§四 表头、§3.1.7 标题共六处） | **未来时戳**。实跑 `Get-Date` 与 `git log --date=format` 对照：收口段两笔提交是 **20:54 / 20:56**，写那段时时钟还在 20:5x——把一个没发生的时刻当成已发生登记进账本，性质与「拿推算值当实测值」相同，只是发生在时间维度上。六处已按提交时间锚改为 20:40–20:56；教训：**时段头里的时间也必须是指针（提交号 / 日志 mtime），不能是印象** | `git log -5 --date=format:'%H:%M'`（`0baea8b` 20:54 / `885b2a7` 20:56）；本报告 L7、§二、§3.1.7、§四、§八 |
| 【11-07 P2 轮】§二 P2-2「迁移 prefs 样板 **6 份**逐字重复（约 12 行 × 6 = 72 行可抽）」 | **形态错**。实读：只有 **5 条**是同型整型版本样板（`getInt(KEY_DONE,0) >= VERSION` / `putInt(…, VERSION).apply()` / `remove(…)`)；第 6 条 `ReviewPurgeMigration` 的记号是清单内容 sha256（`applied_sha256`），语义不同、**不可归同一族**——把它算进「可抽 72 行」会诱导下一任去套一个会把「清单变了要重跑」压成「版本号没变就不跑」的抽象。抽取范围已按 5 条落地，并在 `VersionMarker` 的 KDoc 里写明第六条不套的理由 | `ReviewPurgeMigration.kt:56,92`；`CatalogMigrations.ALL` 六条逐文件实读；`0d67d4b` |
| 【11-07 P2 轮】§二 P2-3「`core/network` 目录存在但零文件 —— 死骨架误导分层」（0.2 人日） | **前提不成立**。`git ls-files` 该路径 = **0 行**，git 不跟踪空目录 ⇒ 仓库面根本没有这个节点，clone 下来看不见；「误导分层」只对本机工作区的一个空壳目录成立。**这不是仓库缺陷，不该出现在问题清单里**，已核销。教训：分层类断言必须先问「这个在 git 面存在吗」，不能只看本机磁盘树 | `git ls-files app/src/main/java/com/redtv/tv/core/network/`（空）；`Test-Path` True 且递归文件数 0 |
| 【11-07 P2 轮】§二 P2-8「Compose 焦点态手写 **5 份**、`CancellationException` 透传 **7 份**」 | **口径歧义（本行是澄清不是推翻）**。实跑：焦点态 **14 处 / 5 文件**（同一 remember+mutableStateOf(false) 模式全量 19 处 / 6 文件，其中 5 处是播放状态位不是焦点态）；`catch (e: CancellationException)` **13 处 / 7 文件**。所「5 份 / 7 份」只有按**文件数**才对得上，而同一张表里 P2-2 的「6 份」按的是代码处数 —— 同一份报告内「份」有两种含义，读到的人无法自行区分。教训：计数类条目必须写明单位（**处** 还是 **文件**） | `Grep 'var \w+ by remember \{ mutableStateOf\(false\) \}'` = 19 matches / 6 files；`Grep 'catch \(\w+: CancellationException\)'` = 13 matches / 7 files |
| 【11-07 P2 轮】§二 P2-2「12 个 prefs 文件名各自为政」 | **实跑 13 个 distinct 桶**（`library_dedup` `collect` `library_category` `redtv` `mod1` `backfill_state` `review_purge` `library_purge` `library_cover` `site_role` `battery` `cert_census` `library_recovery`）。另查出比「数量多」更实质的一点：`redtv` 这**一个**桶被 `LocalRepository` / `LibraryBackup` / `DeviceId` 三个文件共用 —— 文件名不集中不是美学问题，共用桶 + key 散写才会撞 | 15 个 `getSharedPreferences` 调用点及其常量定义逐个解析 |
| 【11-07 P2 轮】§二 P1-2「ANR 面 = 5 s 阈值的 6 倍；防线仅口头约定，**无机器强制**」（该判定是 P1-2 保持 ✅ 的理由），以及本表上方「已核全部 **17 个**取库调用点均在 IO」 | **两笔都要改**。① 「17 个调用点」本身含了 **4 行注释/KDoc**（`ServiceLocator.kt:88`、`CollectorService.kt:24`、`LibraryIntegrity.kt:33`、`LibraryReadiness.kt:10`）—— 真调用点是 **13 个**，拿 grep 命中数当调用点数会把「已全部核实」的覆盖面吹大三成。13 个里：5 个直接写在 `withContext(Dispatchers.IO)` 行内、**5 个裸调**（线程由所在函数决定，如 `LibraryBackup.kt:93/336`、`DataInitializer.kt:100`）、**3 个是 `by lazy` / provider lambda**（`LocalRepository.kt:50`、`TargetBackfillService.kt:27`、`CollectorService.kt:25`）—— 后两类靠文本正则**无法判定线程归属**。② 「无机器强制」**被高估**：实读 `LibraryReadinessTest.kt:70-98`，绝对 ANR 界限已被 **4 条用例**钉住（`MAIN_THREAD_AWAIT_MS < 5_000L`、主线程预算严格小于后台预算、实际阻塞 `spent < 5_000L`、后台沿用完整超时）。真正缺的只是「调用点必须包在 IO」这一条**归属**断言，而它**判定不做**：对其余 8 个点（5 裸调 + 3 lazy）要么误报要么漏报，**拿一个给假保障的守卫换「有机器强制」的安心感，比没有更坏**。P1-2 的 ✅ 仍成立（封顶已仍 2 s），描述改为「绝对界限已钉、界限内的归属不可静态证」 | `Grep 'AppDatabase\.getDatabase'` = 17 matches，逐条实读分类为 4 注释 + 13 代码（IO 行内 5 / 裸调 5 / lazy・provider 3）；`LibraryReadinessTest.kt:70-98` 全文 |

---

## 八、一句话结论

**工程纪律高于多数一线 TV 端代码**（真 TODO=0、无 Handler/receiver/Thread/GlobalScope/runBlocking、`!!`/`.first()`/`as` 全部有守卫、2,246 行"为什么"注释、35 MB 红线有明文越线处置、1,034 个用例、测试代码量超过主代码量），**但整套质量体系建在三个没有机器强制的桩子上**：门禁靠人跑（hook 是 `#!/bin/sh` 空壳、无 CI）、出事读不出来（101 处 v/d/i 出厂且 mapping 不归档）、性能常量与实测脱节（门闩 8 s vs 实测 9,810 ms）。

**性价比最高的投入是 5 人日的那三件便宜事**：mapping 归档（0.5）→ 日志剥离+锚点换通道（2.5）→ 门闩对齐（2）—— 花 5 人日把"出事能不能查、首屏会不会卡"从**不能**变成**能**。

> **进度的实际状态（2026-11-06 08:50 初写，14:55 回写）**：上述三件已于本周内全部落地，并额外补了一项比它们更关键的发现（S-4：`-keepattributes` 行号表，否则归档的 mapping 只能还原到方法名）。代码已过两道门禁（最新一次 **1,053 例 0 fail** / lintRelease **0 Error / 16 Warning**，11-06 14:45/14:46）并完成 10 轮设备取证，量化结果见 §3.1.5；四笔提交 `5a0b17f` / `b85a068` / `820a0af` / `c9b0d29`（未 push、未 tag）。
> 但本轮又拆出两项“修复自身携带”的缺陷（P1-10 同版号顶档、P1-11 gz 入库即损坏），合计 0.7 人日的回头补锅——**这本身就是一个信号：归档类改动的光环在“没人验过它能用”，本轮才第一次从仓库 blob 而不是本机磁盘验通**。本节开头的三个桩子里只拆了“出事读不出来”这一个，**门禁靠人跑（无 CI、hook 空壳）与性能常量脱节（首启 9.90 s 链路未改）仍完整成立**，本节的批评未被本轮修复抵销。
>
> **2026-11-06 19:15 二次回写（用户指令驱动的增量轮）**：三个桩子里——
> ① 「性能常量脱节（门闩 8 s vs 实测 9.81 s）」**已拆**（`fb49b5f`，15,000/30,000 双常量入单一事实源，装机 3 轮超时放行 0 行）；
> ② 「门禁靠人跑」**拆了一半**：`pre-commit` 从 10 B 空壳变成 1,294 B 正本，且**正向（14.8 s 提交通过）与反向（翻红后 exit=1 拒提交）两个方向都实测过**；但全量两道门禁仍人工、仍无 CI，`P1-5` 只记部分；
> ③ 「出事读不出来」在 11-05/11-06 上午已拆，本轮再补一笔「地图名与构建对齐」的证据转移（APK MD5 逐字节相同）。
> **本节开头那句「三个桩子」现在只剩一个半**，但剩的那个最硬：**真机 0 台**（P0-1 后半、P1-8 的低内存 PSS、新装首启那一档取证三件事全卡在这上面），以及**联网不可得**（P1-4 的 Robolectric、P1-6 的依赖校验和）。这两条不是排期问题，是能力边界，已作为待决项交给用户，不在本轮内假完。
>
> **2026-11-06 20:56 三次回写（收口段：四项用户裁决已执行，提交 `0baea8b`：3 files / +129 −2；RELEASES 追加登记提交 `885b2a7`；两笔均由 pre-commit 快门禁实跑触发并通过）**：上段的两个「能力边界」现在要重新口径——
> ① **联网不可得**已被用户裁决为**不是待办**（「全不动，保持 `--offline` 现状」）：P1-4/P1-6 记 ✗ 并写明「用户裁决不做」，不再挂在欠账里；P1-12 因此走的是纯 JVM + sqlite-jdbc 路径，不依赖任何新坐标。
> ② **备份这个硬前置已破**：现产出一份可验证的当日备份（md5 逐字节相同 + `integrity_check` ok + `identity_hash` 对得上 `schemas/3.json`），上段说的「新装首启那一档卡在这上面」因此**换成另一条理由**：用户裁决「不清库」，所以那一档是**主动不采**。
> ③ 拆了第四个桩子（上个时段没人列出）：**`AppDatabase.kt` 的 identity_hash 口径本身是错的**（P1-12），修前它会把下一任引向手改预置库指纹的破坏性操作；已走完整 TDD（红灯取证 → 判定 → 改 KDoc → 3 例绿灯）。
> ④ tag 口径说清：仓内现有 **18 个 tag**（不是本轮之前叙述过的「没有 tag」），用户裁决是**本轮新提交不补 tag**，归因一律走对照表。
> **本节开头的批评仍然成立且未被抵销的部分**：真机仍 0 台（P0-1 后半、P1-8），全量两道门禁仍人工、仍无 CI（P1-5 后半），PROJECT_GUIDE §3–§11 正文仍未重写（已挂牌只标出哪里过期）。本轮新增用例 **1,060 → 1,063**（+3 = P1-12 三条），门禁读数见 §3.1.7。
>
> **2026-11-06 21:05 四次回写（上一轮自己的产出做的二次审计，提交 `83a8dbd` / 登记 `00b9e3d`）**：收口完成后重跑一次只读校对，拆出三件上一轮留下的错：
> ① **挂牌件自带会漂的活数**——牌里写死的 `rev-list --count = 11` 在该笔入库后已是 **13**，改为「历史读数 + 现跑命令」；② **入库文档指向未入库件**——GUIDE 的指针指向本报告的 P1-7，而本报告至今是未跟踪文件（`?? audit-report-2026-11-05.md`），已补明“只在工作区”并保留“是否入库”给用户定；③ **本报告的 21:20 是未来时戳**，六处已按 `git log` 校正（详见 §七）。
> 本轮无代码变更，但两道门禁仍重跑全量以自证未带新面：**21:02** `:app:testDebugUnitTest --rerun-tasks` BUILD SUCCESSFUL 1m34s → 124 类 / **1,063** 例 / 0 fail；**21:04** `:app:lintRelease --rerun-tasks` 1m02s → **0 Error / 16 Warning**，类别条数与基线逐项一致（日志 `.test/gate-test-1106h.log` / `.test/gate-lint-1106h.log`）。
> 账面不因此变动（挂牌返工不另计新成本，余 **16.0 人日**）；待用户点头的两件事也未变：**本报告是否入库**、**异地备份那一份**。
>
> **2026-11-07 16:51 五次回写（P2 轮，指令中「视情况处理 P2-1 至 P2-8」；代码提交 `0d67d4b`：8 files / +330 −30）**：本轮最大的产出不是那 39 行 `VersionMarker`，而是**实读把 P2 清单本身推翻了三项**（P2-2 「6 份」实为 5 同型 + 1 异型、P2-3 在 git 面不存在、P2-8 的「份」单位歧义），顺带把 P1-2 那一行的「17 个调用点」查清是含了 4 行注释、真点 13 个（详见 §七）。这直接改变了做不做：按原条目去「抽 6 份」或「删死骨架」或「抽 5 份焦点态」，前两者是无收益或负收益，第三者会不可证地改 UI。
> 真正动手的两件都走完整 TDD：P2-2 红灯 16:39（`Unresolved reference: VersionMarker`）→ 绿灯 16:43；P2-4 **判定不补 `onCleared`**（那会砍掉「退出时最后一报不丢」的产品行为，是回归），改为用 `PlayerReportScopeGuardTest` 把「实为有界」换成机器核查，并自带一例反向实证证明守卫不永真。中途一个绿灯失败查清是**我的断言写反**（`isDone==true` 的语义是「跳过重跑」却用了 `assertFalse`），**改测试不改产品代码** —— 产品语义与原实现逐字一致。
> 全量两道门禁（`--offline --rerun-tasks`）：**16:47** `:app:testDebugUnitTest` BUILD SUCCESSFUL 2m02s → **126 类 / 1,072 例 / 0 fail / 0 error / 0 skipped**（124/1,063 → **+2 类 +9 例**正是本次两个测试文件）；**16:48** `:app:lintRelease` BUILD SUCCESSFUL 1m21s → **0 Error / 16 Warning**，类别条数与基线逐项一致。**但这组数在提交后一度不可复算**：16:52 提交时 pre-commit 钩子跑的是过滤测试，把 `test-results/` 顶成了只剩 3 份 XML —— 这是一个**每次提交必发**的计数污染机制，已单独立为 §五 **R13**（含长期修法：钩子结果目录应与人工全量跑分目录）。本轮处理：求和先于提交完成并已写进提交信息正本，随后 **16:58 重跑全量实得同一组数 126 / 1,072 / 0 fail**、**16:59 重跑 lint 得 0 Error / 16 Warning 且类别逐项相同**（日志 `.test/gate-test-1107b.log` / `.test/gate-lint-1107b.log`），所以账面不是“信一个没了现场的数”。本轮**装机面零变化、无行为可证，故不做设备轮**（不是省步，是那一轮不会产出任何新信息）；未 push、未打 tag。
> 账面上 P1 欠账 **16.0 人日不变**，P2 另记 **1.3 人日**（可选项、不并入欠账）；本节开头「三个桩子」的判定本轮未变动 —— **P2 碰不到桩子，它只是把样板从静默事故面上拿掉了**。待用户点头的仍是那两件：**本报告是否入库**、**异地备份那一份**（外加 P2-3/P2-7 两项本机残留：`core/network` 空壳目录、102 MB `dexdump-new.txt`，我不代删）。
>
> **登记口径补一笔（同日 17:0x，纯文档轮；登记提交 `f86a775` 17:09）**：上述 P2 台账与 §七 回写完成后、提交文档登记前，又按 R13 的新顺序跑了一次全量两道。**其中 17:04 测试跟因 R12 环境抖动作废**（`BUILD FAILED`，malloc 失败 + `Connection reset by peer`），但**计数脚本对同一现场报出了完整的 126/1,072/0 fail** —— 这个形态比单纯红跟危险得多（不校 BUILD 就会把作废跟写进账），已归入 §五 R12 并加了第④条硬规则。**有效跟：17:06 测试** BUILD SUCCESSFUL 1m43s → 126 类 / 1,072 例 / 0 fail（126 份 XML mtime 全落 17:06:23，均为本跟产出）；**17:07 lint** BUILD SUCCESSFUL 1m04s → 0 Error / 16 Warning，类别条数逐项相同（日志 `.test/gate-test-1107c.log` 作废 / `-1107d.log` 有效 / `.test/gate-lint-1107c.log`）。本跟代码与 `0d67d4b` 完全一致，变的只有报告与 `RELEASES.md`。
> 顺带一个「上一时段的牌确实生效了」的实证：`docs/PROJECT_GUIDE.md` 里那颗过期牌当初写死 `rev-list --count = 11`（改标为历史读数前的值），本笔后实跑已是 **17**；因为 `83a8dbd` 把它改成了「历史读数 + 现跑命令」，这次它没有说谎，只是成了一个旧值 —— 要现行值仍得重跑那条命令，这正是挂牌时想要的行为。
>
> **2026-11-07 六次回写（用户裁决关闭 §八 全部遗留项）**：上一段挂着的「待用户点头那两件 + 两项本机残留」，用户本轮一次性点头，四件全做：
> ① **报告入库** —— `audit-report-2026-11-05.md` 自 11-05 起一直是未跟踪件（`??`），现按裁决首次纳入版本控制，提交 **`433161c`**（1 file / +797，纯文档，pre-commit 快门禁实跑通过）。
> ② **异地备份做起来** —— 范围经询问定为「**核心不可再生件**」、落点 **E:（与系统盘 C 独立卷）**。做法：`git bundle create --all`，一个 bundle 即带走全部已跟踪件（源码 / 文档 / 本报告 / `RELEASES.md` / `PROJECT_GUIDE.md` / `labels.tsv` 人工裁决账本 / asset 片库 `redtv.db`）的**完整历史**；实测 `bundle verify` = 「records a complete history / is okay」。校验取端到端两条：**源与 E: 副本 md5 逐字节一致**、**对 E: 副本再独立 verify 通过**。产物落 `E:\redtv-backup\20261107-core\`（bundle + `RESTORE.md`，含离线还原步骤，仅需 git、无需网络）。**有意排除**：release keystore/口令（归用户，本备份不采集不读取）、7.23 GB 离线 gradle/maven 缓存（异地全新构建复现所需，本次「核心件」范围未纳入，如需可另做）。
> ③ **`core/network` 空壳目录** —— 已删（git 本不跟踪，只对本机工作区成立，即 P2-3 那条残留）。
> ④ **98.19 MB `dexdump-new.txt`** —— 已删（未跟踪 + 已被 `.gitignore` 排除、可从 APK 重建；同目录的取证脚本与 retrace 小件一律保留）。P2-7 更宽的「306 项未跟踪件收编」仍未做，本次只清用户点名的这一个中间产物。
> 账面：P1 欠账 **16.0 人日不变**、P2 **1.3 人日不变**；§八 开头「三个桩子」判定不变。**自本笔起，本节不再挂任何「待用户点头」项。** 未 push、未打 tag。
>
> **2026-11-07 七次回写（P2-7 未跟踪件收编，用户选「顺序执行」）**：上一段「更宽的 306 项未跟踪件收编」本轮做结。根因不是「件多」而是 **`.gitignore` 落点漂移**：L15-16 注释本意就是「设备取证现场产物只作本地档案、别被 `git add -A` 收进仓」，但那条只挂了 `.test/`；几个月间设备轮改往 `docs/superpowers/specs/evidence/**` 写，规则未跟随 → 409 件/547 MB 二进制以 `??` 泄漏（png 466MB + snap.db 78MB）。这些件被多份已入库文档引用且不可再生，所以正确动作是「停污染 + 保护副本」而非删。分三步：
> ① **文件级异地备份**（补 bundle 盖不到的未跟踪件）：evidence 整树 → `E:\redtv-backup\20261107-evidence`，1627 件/647.7MB，件数一致 + snap.db/最大 png/最大 log 三件 md5 逐字节一致。
> ② **仓库卫生提交 `af9a284`**：补忽略 `evidence/**` 的 png/db + `__pycache__/`/`*.pyc`/`build_gate_*.log`，并入库 10 件人写正本（cert-probe 计划+设计 2 md、nc-nevercomposed/README.md、anr1/summary.md、shortfix-device 轮 6 个取证脚本 ps1）；未跟踪-未忽略 414→61。
> ③ **本收口笔（用户裁决③④）**：evidence 的 52 txt + 8 log 现场转储→**忽略**（留盘、已入文件备份）；`mapping-0.4.79-offline-83-fb49b5f.txt.gz`→**入库**（与已入库的 `-5a0b17f.gz` 并存，两份字节不同 3,042,677 vs 3,042,547，*.gz 已由 `.gitattributes` 声明 binary）。未跟踪-未忽略 **61→0**。事后异地 bundle 刷新至本笔 HEAD（异地件==本机 HEAD）。
> 账面：P2-7 从「未清理」推进至「已处置」；P1 欠账 16.0 / P2 1.3 仍不变（收口属仓库卫生，不计入修复人日）。未 push、未打 tag。
>
> **2026-11-07 八次回写（P1-2 补完：取库调用点守卫落地，用户选「A｜建 `:tools:guard` 式跨作用域可达性分析」）**：按指令对 P1 二次核查，唯一非用户裁决且同时满足「离线 + 功能/UI 不变 + 当前构建机可验」的残留，就是 P1-2 那道反复标注「无机器强制 / 原计划归 `:tools:guard` 而从未落地」的取库守卫。用户选了「建真正分析」而非「改生产加线程」这条路。落点未新起 `:tools:guard` 模块（实跑仓内无该模块，且既有守卫一律住 `:app` 测试源、跑快门禁），改沿该惯例——零新增构建面、自动进现有门禁。新增 `DatabaseCallSiteGuardTest`（① 12 文件 / 13 处调用点白名单冻结 ② UI/主线程入口层零取库 ③ 抽取器反向实证）；pre-commit 点名它、`ReleaseLogHygieneGuardTest` 加「钩子必点名取库守卫」断言防被摘。诚实边界：不做调用图 lazy/provider 归因、不做花括号 IO 证明，13 处 IO 归类人工核对写死，3 处 lazy/provider 仍靠调用方审计 + 2 s 封顶兜底。反向实证实跑：注入未审站点→红→删→复绿；全量两道门禁绿。提交 `a89bb8c`（3 files / +127）。未 push、未打 tag；现行 `git rev-list --count v0.4.79-offline..HEAD` 请重跑取数，本段不钉活数（免重蹈 L292 挂牌自漂）。

> **2026-11-07 九次回写（§四「可本机推进项」二次核查——第三道门禁补跑）**：用户「P3 执行」经确认，报告无 P3 级（P0/P1/P2 已闭环），落点定为「§四 checklist 可本机推进项」。逐项判定后，唯一未开工且可离线本机闭合的是第 2 项的第三道门禁 `:tools:trainer:test`（此前一直「本轮未跑」）；补跑 `--rerun-tasks` 得 **349 例 / 0 失败 / 0 错误 / 0 skip**（trainer 源码未改动，本项只补「跑」这一动作、零生产改动）。同轮复核前两道并更新 §四 第 2 行为「三项全绿」（app 127 类 1,075/0、lint 0 Error 16 Warning）。**其余 §四 项经判定均非本机可推**：第 9 项（钩子拦截）早在 11-06 增量轮用翻红守卫反向实证超额闭环、非本轮新增；第 6/7/13 项须设备轮；第 1 项异地备份归用户（bundle 已含历史库）；第 8 项（依赖治理）用户已裁决「全不动、保持 --offline」；第 10 项（体积红线）属发布报数、须 `assembleRelease` 出包后 zipdiff，涉签名件与发布裁决，不在本机盲跑；第 11 项（MOD-1）仅对内容改动包生效、本轮无内容改动 N/A；第 12 项剩余（PROJECT_GUIDE §3–§11 重写、DEPLOY-TV 由未参与会话的执行体照做）分属用户明令不改与须独立会话验收。故本轮除第 2 项外无新增可安全执行项。纯文档回写、无代码改动；不 push、不打 tag。

---

### 附：本报告的取证脚本与产物

| 脚本 | 产物 | 覆盖维度 |
|---|---|---|
| `.test/audit1105/s1_code.ps1` | 体量/分层/TOP20/KDoc | 代码质量 |
| `.test/audit1105/s2_risk.ps1` | `s2_out.txt`(287 行) | 风险模式 + file:line + 域名去重 |
| `.test/audit1105/s3_build_sec.ps1` | `s3_out.txt`(445 行) | Manifest 逐行 / git 跟踪面 / signing / proguard |
| `.test/audit1105/s4_test_doc_perf.ps1` | `s4_out.txt`(190 行) | 测试清点 / 盲区 / lint / CI / 文档版本头 |
| `.test/audit1105/s5..s13` | `s5_out.txt` … `s13_deps.txt` | 强转定位 / 启动读数 / 重复率 / 依赖清单 |
| `.test/audit1105/f1..f5` | `f1_loglevel.txt` … `f5_d.txt` | 修复前置取证（级别分布 / 调用点线程 / 锚点清单） |
| `.test/zipdiff1103.cjs.ps1` | 逐条压缩字节比对 | 体积归因（459 条目，`classes.dex −128,773`）|
| `.test/count_tests.ps1` / `.test/count_lint.ps1` | 门禁计数（逐 XML 求和 / 按 severity 分类）| 避免拿 `--tests` 过滤跑后的残留计数做数（本轮真实踩到：1,050 是错的，重跑实得 1,051；补完两项后 1,053）|
| `.test/verify_gz_1106.ps1` | blob 字节数 + gunzip 结果 | 入库件完整性对账（`git cat-file` 走 `Start-Process -RedirectStandardOutput` 取原始字节，不经 PowerShell 重编码）；本轮靠它发现 P1-11 |
| `.test/retrace_from_repo_1106.ps1` → `retrace-from-repo-1106.txt` | 从 **git HEAD blob** 直接 retrace | “地图在库里真能用”的闭环实证（不读工作区文件）|
| `.test/red-1106-attr.log` / `red-1106.log` | 两次 TDD 红灯实录 | P1-11（12 tests/1 failed）与 P1-10（11 tests/1 failed）的“先红后绿”证据 |
| `.test/gate-test-1106c.log`（作废）/ `-1106d.log` / `gate-lint-1106c.log` | 门禁日志 | 含一次环境抖动作废跟，与有效跟同时留证（§五 R12）|
| `docs/.../2026-11-05-shortfix-device/run_round.ps1` | 每轮 `logcat_*.txt` + `am_*.txt` + `screen_*.png` + `summary_*.txt` | 设备取证主脚本（冷启+DPAD 序列+原始字节落盘；纯 ASCII，中文模式用 `[char]0x300A` 构造）|
| `docs/.../2026-11-05-shortfix-device/ab.ps1` → `ab-result.txt` | 10 轮 A/B 汇总表 | Displayed / ANR / `W/AppDatabase` / 业务 V·D·I 计数对照 |
| `docs/.../2026-11-05-shortfix-device/retrace-demo.ps1` → `retrace-report{,-r10}.txt` | 混淆栈还原结果 | mapping 可用性实证（含 ART 帧归一化为 ReTrace 可认格式）|
| `docs/.../2026-11-05-shortfix-device/dex_logstat.ps1` → `dexstat-{old,new}.txt` | dex 层 `Log.*` invoke 计数 | 剥离效果量化（模式须为 `android/util/Log;\.(v|d|i|w|e|println):\(`）|
| 同上目录 `r1-before` … `r10-linenums` | 10 个子目录（logcat + am + 带时间戳截图 + summary） | 「版本×机型×轮次×落地数」验收线留证；`dexdump-new.txt` 102 MB 为中间产物，可弃 |
| `docs/.../2026-11-06-p1-1-first-frame-gate/` + `.test/round_p11_1106.ps1` | `identity.txt` + r1..r3 各 `logcat/am/summary/screen` | P1-1 三轮取证（纯 ASCII 锚点版取证脚本）；门闩 15,000 / 封顶 30,000 两条 W 线的 0 行证据 |
| `.test/apk_commit_table.ps1` → `.test/apk_commit_table.md` | 30 行 APK ↔ bump ↔ tag 原始表 | P1-9 对照表生成器（踩到 PS 吞内嵌双引号导致 needle 失配，已改裸版本号） |
| `.test/count_tests.ps1` / `.test/count_lint.ps1`（11-06 19:10 / 19:11 两次实跑） | 1,060 例 / 0 Error · 16 Warning | 增量轮两道门禁读数（逐 XML 求和，不拿过滤跑残留计数做数） |
| `.test/hook_fire_evidence.txt` | pre-commit 在真实提交时的 stderr 实录 | P1-5「钩子会触发」与「钩子能拦下」两个方向的原始输出（含 `49 tests completed, 1 failed`）|
| `.test/commit-msg-1106e.txt` / `-1106f.txt` | `fb49b5f` / `e4fb433` 提交信息正本 | UTF-8 落件后 `git commit -F`（内联中文在 PS 码页下会失真）；两份信息自带全部量化读数与坦白段 |
| `.test/backup_export_1106.ps1` → `.test/backup-1106/` | `redtv_bk_20261106-2035.db`（81,235,968 B）+ identity / dir_before / dir_after / logcat_export / screen_after | 备份先行主取证（app 内「现在导出」触发 → 轮询落件 → `Start-Process` 重定向 logcat 保原始字节）；脚本不再挪焦点，因 RIGHT 进 pane 会落在备份列表首行 |
| `.test/backup-1106/counts.sql` → `counts_backup.txt` / `tables.txt` / `schema_video.txt` | 备份件九张表计数 + `identity_hash` + `user_version` | 内容对账；**SQL 落文件后单引号传 `.read`**，因为 PS 5.1 会拒内联的 `||`（§3.1.7 S-9′） |
| `.test/dump_nodes.ps1` → `ui_*.nodes.txt` | 把 uiautomator XML 摊平成「序号/clk/bounds/T=/D=」 | TV 焦点态不进语义树，只能截图读金色焦点环；本脚本用于核对 rail 项不认 tap、确认当前屏可点元素坐标 |
| `.test/red_lineage.log` / `.test/green_lineage.log` | P1-12 的红灯与绿灯实录 | 一次完整 TDD 闭环的两端证据（红：`ComparisonFailure expected:<4caf5941…> but was:<e148e706…>`；绿：`tests="3" failures="0"`） |
| `app/src/test/java/com/redtv/tv/core/data/local/PresetLibraryLineageTest.kt` | 3 例守卫 | asset 指纹与该版本 schema JSON 自洽 + 迁移链逐格覆盖到当前版本（含防死循环护栏）；纯 JVM + sqlite-jdbc，不依赖联网新坐标 |
| `.test/gate-test-1106h.log` / `.test/gate-lint-1106h.log`（21:02 / 21:04 两次实跑） | 1,063 例 / 0 Error · 16 Warning | 四次回写（纯文档轮）仍重跑全量两道，不沿用旧读数；两份日志在仓内 `.test/`，非工作区根 |
| `.test/commit-msg-1106j.txt` / `-1106k.txt` | `83a8dbd` / `00b9e3d` 提交信息正本 | 同一口径：中文提交信息一律 UTF-8 落件后 `git commit -F`，不在命令行内联（PS 码页会失真）|
| `.test/red_marker.log`（16:39）/ `green_marker.log`（16:40）/ `green_marker2.log`（16:43） | P2-2 的红灯与两次绿灯实录 | 一次完整 TDD 闭环两端（红：`Unresolved reference: VersionMarker` + BUILD FAILED 16s；绿：`tests="6" failures="0"`）；中间那跟是**断言写反**被识别前的原始输出，三跟都留，不只报绿的那次 |
| `.test/gate-test-1107a.log` / `.test/gate-lint-1107a.log`（16:47 / 16:48 实跑） | 1,072 例 / 0 Error · 16 Warning | P2 轮全量两道门禁（逐 XML 求和，不拿过滤跑残留计数做数）；两份日志在仓内 `.test/`，非工作区根 |
| `.test/gate-test-1107b.log` / `.test/gate-lint-1107b.log`（16:58 / 16:59 实跑） | 同上两组读数逐项相同 | **提交后复算线**：因 pre-commit 的过滤跑已顶掉结果目录（§五 R13），提交后报数必须重跑全量；这两份是 `0d67d4b` 之后唯一可被外人复算的计数现场 |
| `.test/gate-test-1107c.log`（**作废**）/ `-1107d.log`（有效）/ `.test/gate-lint-1107c.log`（17:04 / 17:06 / 17:07） | 作废跟 = BUILD FAILED（malloc 抖动）但 XML 求和仍报 126/1,072/0；有效跟 = BUILD SUCCESSFUL + 同一组数 + 126 份 XML mtime 全落本跟时间窗 | §五 R12 的第二次复发实证（作废跟与有效跟同时留，不只报绿那次）；本跟也是「计数脚本不校 BUILD 结果就会误登」这个新坑的第一手证据 |
| `app/src/test/java/com/redtv/tv/core/data/VersionMarkerTest.kt` | 6 例 | 4 例真行为（prefs 假件用仓内既有 `mockk`，无新坐标）+ 2 例守卫（样板不得回潮；六条迁移 `prefs/key` 组合互异，key 从源文件正则实读） |
| `app/src/test/java/com/redtv/tv/feature/player/PlayerReportScopeGuardTest.kt` | 3 例 | P2-4 的「实为有界」机器核查（花括号配对取体，不用固定字符窗口）；含一例**反向实证**证明抽取器不是永真 |
| `.test/commit-msg-1107a.txt` | `0d67d4b` 提交信息正本 | 自带全部量化读数与坦白段（包括「判定不补 onCleared」的理由与「不做设备轮」的边界）；时戳均取日志落件时间，不凭印象写 |
