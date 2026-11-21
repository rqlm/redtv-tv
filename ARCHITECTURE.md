# ARCHITECTURE — 模块边界、依赖规则与装配顺序

> 适用版本：`0.4.79-offline`（versionCode 83）之后的 master。
> 本文只写**代码里能验证的约束**；功能细节见 `docs/PROJECT_GUIDE.md`，发布流程见 `docs/release-checklist.md`。

## 1. 运行形态

单机、无后端。采集（CMS HTTP）→ 本地 Room → Compose UI → Media3 播放，全部在设备内完成。
一个 `MainActivity`，横屏遥控器操作，minSdk 21 / targetSdk 34。

## 2. 模块与职责

| 模块 | 职责 | 关键入口 |
|---|---|---|
| `:app` | UI（Compose）、导航、ViewModel、手工 DI | `RedtvApp`、`MainActivity`、`ServiceLocator`、`feature/*` |
| `:core:spider` | 采集/解析/回填/Worker、源站规则、过滤模型 | `SpiderCollector`、`CmsFetcher`、`SiteRuleRegistry`、`CollectScheduler` |
| `:core:data` | Room 实体/DAO/迁移、本地仓库、备份恢复、内置源名册 | `AppDatabase`、`LocalRepository`、`CatalogMigrations`、`LibraryBackup`、`BuiltinSources` |
| `:core:util` | 网络/日志基础层 | `HttpClient`、`NetworkMonitor`、`RedLogger`、`LogSafe`、`PerfLog` |
| `:core:common` | 纯 JVM 公共层，零 Android 依赖 | 判据/归一/过滤模型/写闸 |
| `:tools:trainer` | 电脑端模型训练与评测，**不参与 APK** | 训练脚本 |

## 3. 依赖规则

```
        app
         │
         ▼
    core:spider ──api──▶ core:data ──api──▶ core:common
         │                   │
         └──────┬────────────┘
                ▼
            core:util
```

Gradle 事实（`build.gradle.kts`）：

| 声明方 | 依赖 |
|---|---|
| `app` | `core:common`、`core:util`、`core:data`、`core:spider`（均 `implementation`） |
| `core:spider` | `api(core:data)`、`api(core:common)`、`implementation(core:util)` |
| `core:data` | `api(core:common)`、`implementation(core:util)` |
| `core:common` | 无内部模块依赖 |
| `tools:trainer` | 不依赖 app / 不被打包 |

**硬规则**

1. `core:data` 主源码**不得**出现 `com.redtv.tv.core.spider`。由 `SpiderDependencyGuardTest` 守卫，违反即测试红。
2. `core:common` 不得引入 Android API（`android.*`）。
3. 新增跨层调用先问方向：数据层要采集层的能力，只能走 `SpiderPorts` 端口，不能反向 import。
4. `app/src/main/java/com/redtv/tv/feature` 主源码**不得**出现 `com.redtv.tv.core.spider`。由 `FeatureDiGuardTest` 守卫；
   feature 要通知采集侧，走 `core:data` 的 `PlaybackPort` / `CollectSchedulePort`，实现与装配只在 `core:spider` 与 `ServiceLocator`。

## 4. 端口反转（SpiderPorts）

`core:data` 需要"同名异物闸门、豆瓣片单、随包模型、采集总账"等采集侧能力，但依赖方向必须是
`spider → data`。做法：在 `core:data/SpiderPorts.kt` 定义接口，spider 侧 object 实现，装配点注入。

| 端口 | 数据层要问的问题 |
|---|---|
| `SynopsisPort` | 简介总表里有没有、原文是什么、空不空、怎么归一 |
| `DoubanListPort` | 豆瓣双片单里有没有 |
| `FilterModelPort` | n-gram 旧模型、MOD-1 新通道 |
| `CollectReport` | 一轮采集的入库计数（逐源明细留在 spider） |

端口实现只在 `ServiceLocator.init` 装配；新增端口时必须同步补守卫测试的允许清单，否则 `SpiderDependencyGuardTest` 会拦。

### 4.1 播放侧端口（PlaybackPorts）

反方向的同一手法：feature 层过去直接 import `core.spider.PlaybackGate` / `CollectScheduler`，
采集改规格会牵动播放页。现在接口在 `core:data/PlaybackPorts.kt`，spider 侧 object 实现，
经 `ServiceLocator` → `AppContainer` 注入 `PlayerViewModel`。

| 端口 | feature 要通知采集侧的事 |
|---|---|
| `PlaybackPort` | 进/出播放页、缓冲状态、用户按键（采集让路闸门） |
| `CollectSchedulePort` | 连续播稳后顺手排一轮采集 |

播放页的 `PlayerScreen.kt` / `PlayerSession.kt` 只调用 `PlayerViewModel` 的转接方法，
不再出现 `com.redtv.tv.core.spider`（`FeatureDiGuardTest` 守卫）。

## 5. 启动装配顺序

`RedtvApp.onCreate` → `ServiceLocator.init` 装好依赖 → 后台 `runAllStages()`：

```
1. 采集调度迁移      CollectScheduler.migrateBackoffIfNeeded
2. 数据初始化        DataInitializer.initialize（首启补种内置源并触发采集）
3. CatalogMigrations.ALL（顺序即执行顺序）
   3.1 站点角色  3.2 片库合并  3.3 红线清退
   3.4 复查清退  3.5 分类校正  3.6 封面替换
→ _libraryReady = true
```

约束：

- 各阶段独立兜底，前一阶段失败不阻断后续；失败阶段不写 marker，下次开机自动重试。
- 迁移清单只有 `CatalogMigrations.ALL` 一份，**执行与抹 marker 都遍历它**，新增第 N 条只改这里。
- `stagesRunning` 防止首页 5 秒轮询把整条链排成多份并发。

## 6. 数据边界

- 唯一数据库：`AppDatabase`（Room，版本 4，迁移链 V1→V2→V3→V4，未开破坏性回退）。
- 预置片库：`app/src/main/assets/redtv.db`，仅首次安装复制，升级不覆盖用户数据。
- 备份导出：`LibraryBackup.export()`，`.part → rename` 原子写，导出自验（SQLite 头、`integrity_check`、`identity_hash`），
  写盘前做空间预检（`LibraryBackupGate.spaceSufficient`，不足返回 `NO_SPACE`）。
- 备份为明文（方案 A，用户已裁定），设置页明示风险；`allowBackup=false`、`usesCleartextTraffic=false`。

## 7. 构建约束

- 钉 JDK 17 + Gradle 8.7；`settings.gradle.kts` 在构建期校验 JVM 主版本，非 17 直接失败。
- 离线仓 + `--offline`；新增依赖必须先入离线仓（坐标级台账见 `docs/offline-repo-manifest.md`）。
- release 签名从仓库外 `~/.gradle/redtv-signing.properties` 读取；缺失时 `assembleRelease`/`bundleRelease`
  在任务图就绪时主动失败（不回落到 debug 证书）。
- 交付 ABI：`arm64-v8a`、`armeabi-v7a`；`-Pmod1.abix86=true` 才加 `x86_64`（仅模拟器验证包）。

## 8. 变更入口速查

| 要做什么 | 只改这里 |
|---|---|
| 加采集源 | `core/data/.../BuiltinSources.kt` 一行；特殊 HTTP 行为再加 `SiteRuleRegistry.register` |
| 加开机迁移 | `core/data/.../CatalogMigrations.ALL` 追加 `Entry(label, run, reset)` |
| 数据层要采集侧新能力 | `core/data/.../SpiderPorts.kt` 加接口 + `ServiceLocator` 注入 + 守卫测试允许清单 |
| 播放侧要通知采集侧 | `core/data/.../PlaybackPorts.kt` 加接口 + spider 实现 + `ServiceLocator`/`AppContainer` 注入 |
| 发新版本 | `app/build.gradle.kts` 的 `versionCode`/`versionName` + tag；见 `docs/release-checklist.md` |
| CI / 签名 | `.github/workflows/`、`docs/ci-signing.md` |

## 9. 文档索引

- [docs/PROJECT_GUIDE.md](docs/PROJECT_GUIDE.md)：功能、接口、播放链路
- [docs/DEPLOY-TV.md](docs/DEPLOY-TV.md)：装机、取证、回滚
- [docs/release-checklist.md](docs/release-checklist.md)：发布门禁与产物验收
- [docs/new-source-checklist.md](docs/new-source-checklist.md)：新增采集源
- [docs/ci-signing.md](docs/ci-signing.md)：CI 与签名 Secrets
