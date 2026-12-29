# 离线仓镜像清单

> 用途：本仓构建走**离线仓 + `--offline`**（`ARCHITECTURE.md` §7 硬约束：新增依赖必须先入离线仓）。
> 本清单记录关键坐标的**版本、作用域/来源、离线缓存路径**，作为 **P3-3 框架升级**与 **P3-4 性能基线**的前置依据：升级某坐标前，必须先确认（或补入）离线缓存里对应版本，否则 `--offline` 构建会当场失败。
> **版本口径**：以各模块 `gradle.lockfile` 的实际解析图为准；缓存里可能同时存在未采用的旧/新版本。

## 1. 离线仓的位置与结构

- **位置**：`~/.gradle/caches/modules-2/`（本机 Gradle 用户缓存，充当离线仓库）
- **构件目录**：`~/.gradle/caches/modules-2/files-2.1/<group>/<module>/<version>/<hash>/<artifact>`
- **元数据目录**：`~/.gradle/caches/modules-2/metadata-2.106`、`metadata-2.107`；BOM 等 metadata-only 坐标只在 `metadata-*/descriptors/` 下，不产生 AAR。
- **规模**：2026-11-16 首次盘点 **505** 个唯一 `group/module/version` 缓存目录；2026-11-21 补入 Media3 1.3.1 后为 **518** 个。该数字是缓存目录数，不是项目依赖数（缓存里有未采用的版本）。
- **构建方式**：仓库声明只在 `settings.gradle.kts`（pluginManagement 与 dependencyResolutionManagement 两处，aliyun 镜像优先，google / mavenCentral 兜底；gradlePluginPortal 仅 pluginManagement），模块构建脚本不写 `repositories`（根 `build.gradle.kts` 有注释说明）；日常构建以 `--offline` 运行，实际只吃本机缓存。

## 2. app 运行时关键坐标

下表混合 app 运行时/编译解析、关键传递依赖与跨模块声明；`作用域 / 来源` 列说明它为什么在该版本。

| 坐标 (group:module) | 解析版本 | 作用域 / 来源 | 缓存路径（相对 `modules-2/`） |
|---|---|---|---|
| androidx.compose:compose-bom | 2024.02.00 | version catalog 声明；BOM metadata-only，`files-2.1` 无 androidx.compose 组 | `metadata-2.107/descriptors/androidx.compose/compose-bom/2024.02.00`（仅 descriptor，不产生构件） |
| androidx.compose.ui:ui | 1.6.1 | BOM 管理，app 全配置 | `files-2.1/androidx.compose.ui/ui-android/1.6.1`（缓存另有未采用的 1.6.2） |
| androidx.compose.foundation:foundation | 1.6.1 | BOM 管理，app 全配置 | `files-2.1/androidx.compose.foundation/foundation-android/1.6.1` |
| androidx.compose.material3:material3 | 1.2.0 | BOM 管理，app 全配置 | `files-2.1/androidx.compose.material3/material3-android/1.2.0` |
| androidx.activity:activity-compose | 1.8.2 | app 直接声明 | `files-2.1/androidx.activity/activity-compose/1.8.2` |
| androidx.lifecycle:lifecycle-viewmodel-compose | 2.7.0 | app 直接声明 | `files-2.1/androidx.lifecycle/lifecycle-viewmodel-compose/2.7.0` |
| androidx.lifecycle:lifecycle-runtime-compose | 2.7.0 | app 直接声明 | `files-2.1/androidx.lifecycle/lifecycle-runtime-compose/2.7.0` |
| androidx.navigation:navigation-compose | 2.7.7 | app 直接声明 | `files-2.1/androidx.navigation/navigation-compose/2.7.7` |
| io.coil-kt:coil-compose | 2.4.0 | app 直接声明（2.5.0 亦缓存，未采用） | `files-2.1/io.coil-kt/coil-compose/2.4.0` |
| androidx.paging:paging-common | 3.2.1 | paging-compose 传递引入 | `files-2.1/androidx.paging/paging-common/3.2.1` |
| androidx.paging:paging-compose | 3.2.1 | app 直接声明 | `files-2.1/androidx.paging/paging-compose/3.2.1` |
| androidx.media3:media3-exoplayer | 1.3.1 | app 直接声明；本次由 1.2.1 升级 | `files-2.1/androidx.media3/media3-exoplayer/1.3.1` |
| androidx.media3:media3-exoplayer-hls | 1.3.1 | app 直接声明；本次由 1.2.1 升级 | `files-2.1/androidx.media3/media3-exoplayer-hls/1.3.1` |
| androidx.media3:media3-ui | 1.3.1 | app 直接声明；本次由 1.2.1 升级 | `files-2.1/androidx.media3/media3-ui/1.3.1` |
| androidx.media:media | 1.7.0 | media3-ui 1.3.1 的运行时传递依赖；由 1.6.0 升级，minCompileSdk 31→34（项目 compileSdk 34，满足） | `files-2.1/androidx.media/media/1.7.0` |
| androidx.room:room-runtime | 2.6.1 | `core/data/build.gradle.kts:65` api 声明，app 传递入锁；缓存仅此版本 | `files-2.1/androidx.room/room-runtime/2.6.1` |
| androidx.room:room-ktx | 2.6.1 | `core/data/build.gradle.kts:66` api 声明，app 传递入锁；缓存仅此版本 | `files-2.1/androidx.room/room-ktx/2.6.1` |
| androidx.room:room-compiler | 2.6.1 | `core/data/build.gradle.kts:67` ksp 声明；缓存仅此版本 | `files-2.1/androidx.room/room-compiler/2.6.1` |
| com.squareup.okhttp3:okhttp | 4.12.0 | core:util api | `files-2.1/com.squareup.okhttp3/okhttp/4.12.0` |
| org.jetbrains.kotlinx:kotlinx-serialization-json | 1.6.2 | core:spider implementation | `files-2.1/org.jetbrains.kotlinx/kotlinx-serialization-json/1.6.2` |
| androidx.work:work-runtime-ktx | 2.9.0 | app 直接声明（2.8.1 亦缓存，未采用） | `files-2.1/androidx.work/work-runtime-ktx/2.9.0` |
| com.github.houbb:opencc4j | 1.8.0 | core:common api | `files-2.1/com.github.houbb/opencc4j/1.8.0` |
| com.microsoft.onnxruntime:onnxruntime-android | 1.20.0 | `core/spider/build.gradle.kts:62` implementation，app 传递入锁 | `files-2.1/com.microsoft.onnxruntime/onnxruntime-android/1.20.0` |
| com.microsoft.onnxruntime:onnxruntime | 1.20.0 | tools:trainer 桌面版（与 android 变体不同坐标） | `files-2.1/com.microsoft.onnxruntime/onnxruntime/1.20.0` |
| com.google.guava:guava | app：31.1-android → 32.1.3-android；core:spider 测试、core:data KSP：31.1-jre | app 的升级来自 media3-common 1.3.1 传递；两处 JVM 声明未跟随，仍解析 31.1-jre | `files-2.1/com.google.guava/guava/32.1.3-android`；`files-2.1/com.google.guava/guava/31.1-jre` 亦缓存 |
| org.jetbrains.kotlinx:kotlinx-coroutines-android | 1.8.1 | `core/util/build.gradle.kts:41` api 声明，app 传递入锁 | `files-2.1/org.jetbrains.kotlinx/kotlinx-coroutines-android/1.8.1` |
| androidx.core:core-ktx | 1.12.0 | `core/data/build.gradle.kts:53` implementation（拆模块后自声明），app 传递入锁 | `files-2.1/androidx.core/core-ktx/1.12.0` |
| androidx.lifecycle:lifecycle-runtime | 2.7.0 | `core/data/build.gradle.kts:59` implementation（离线仓对账钉版），app 传递入锁 | `files-2.1/androidx.lifecycle/lifecycle-runtime/2.7.0` |
| androidx.annotation:annotation-jvm | 1.7.0 | `core/data/build.gradle.kts:61` implementation（离线仓对账钉版），app 传递入锁 | `files-2.1/androidx.annotation/annotation-jvm/1.7.0` |
| androidx.annotation:annotation-experimental | 1.4.0 | `core/data/build.gradle.kts:62` implementation（离线仓对账钉版），app 传递入锁 | `files-2.1/androidx.annotation/annotation-experimental/1.4.0` |
| junit:junit | 4.13.2 | 测试依赖 | `files-2.1/junit/junit/4.13.2` |
| io.mockk:mockk | 1.13.13 | 测试依赖 | `files-2.1/io.mockk/mockk/1.13.13` |
| org.jetbrains.kotlinx:kotlinx-coroutines-test | 1.8.1 | 测试依赖 | `files-2.1/org.jetbrains.kotlinx/kotlinx-coroutines-test/1.8.1` |
| org.xerial:sqlite-jdbc | 3.41.2.2 | 测试依赖 | `files-2.1/org.xerial/sqlite-jdbc/3.41.2.2` |
| androidx.test.ext:junit | 1.1.5 | 测试依赖 | `files-2.1/androidx.test.ext/junit/1.1.5` |
| androidx.test:runner | 1.5.2 | 测试依赖 | `files-2.1/androidx.test/runner/1.5.2` |
| androidx.test:core | 1.5.0 | 测试依赖 | `files-2.1/androidx.test/core/1.5.0` |
| androidx.compose.ui:ui-test-junit4 | 1.6.1（缓存目录读值） | `app/build.gradle.kts:189` androidTestImplementation；androidTest 配置不在锁定范围，此版本未经 lockfile 佐证 | `files-2.1/androidx.compose.ui/ui-test-junit4-android/1.6.1` |
| androidx.compose.ui:ui-test-manifest | 1.6.1 | BOM 管理，debug 测试依赖 | `files-2.1/androidx.compose.ui/ui-test-manifest/1.6.1` |

## 3. 构建工具链（非 app 依赖）

| 坐标 | 版本 | 离线可用 | 说明 |
|---|---|---|---|
| com.android.tools.build:gradle (AGP) | 8.2.2 | ✅（**仅 8.2.2**） | 构建脚本 buildscript classpath |
| org.jetbrains.kotlin:kotlin-gradle-plugin | 1.9.22 | ✅（**插件仅 1.9.22**） | 根 buildscript classpath |
| com.google.devtools.ksp:symbol-processing-gradle-plugin | 1.9.22-1.0.17 | ✅ | Room 的 KSP 处理 |

## 4. 框架升级状态（P3-3）

**结论：Media3 1.3.1 的代码改动、离线构建、单测（含 tools:trainer）、lint 与 R8 检查已完成；设备播放回归未做，当前不可交付。Room/AGP/Kotlin 仍被离线仓阻断。**

- **2026-11-21 Media3 1.2.1 → 1.3.1（部分完成）**：联网构建把 1.3.1 所需构件与模块元数据拉入 `~/.gradle/caches/modules-2/`；`app/gradle.lockfile` 的 debug/release、编译/运行/单测全部配置均已锁定 1.3.1。新增/变化的传递依赖：`androidx.media:media:1.6.0→1.7.0`（minCompileSdk 31→34）、app 的 Guava `31.1-android→32.1.3-android`。
- **已完成证据**：`--offline` 的 `assembleDebug + test + lintRelease` 构建成功；R8 `minifyReleaseWithR8` 成功。详见 §7。
- **未完成（阻塞交付）——设备播放回归**：HLS 多码率起播、广告窗识别与 `seekTo` 跳过、暂停/继续、seek/续播、换集、换线、错误页/`PlaybackException`、D-pad/BACK/焦点、前后台切换、弱网缓冲，均需在**安全设备**上验证；每轮记录「版本×机型×轮次×落地数」、logcat、带时间戳截图。2026-11-28 本轮核查：唯一连接的 `emulator-5554` 为外来 `com.jiandian` 实例，按 AGENTS.md 禁止触碰；本机配置的 `redtv_atv` 是 Android TV API 34 / x86，但启动受阻（本机未安装 Android Emulator Hypervisor Driver）。2026-11-28 后续只读核验发现新出现的 `emulator-5556` 实际也是同一外来镜像：`ro.product.model=2509FPN0BC`、Android 9/API 28、fingerprint `Android/aosp_marlin/marlin:9/...`、`ro.boot.serialno=00689273`，且 `pm path com.jiandian` 返回已安装包。故 `emulator-5556` **同样视为外来/禁区，不得操作**。本轮未对 5554/5556 执行 install、force-stop、logcat 清除、按键、卸载或数据清理；未 wipe AVD、未安装系统级驱动。当前无安全可用设备，播放行为回归仍阻塞，不把构建/单测通过冒充设备验收。
- **未完成（发布门）**：`assembleRelease`、正式签名、`apksigner verify`、35MB 实测与 mapping 归档未执行（本机无正式签名属性，按项目硬约束不产出未签名 release 包）。设备与发布门通过前，本分支不得合入 `master`/交付线。

以下坐标在缓存里**只有当前版本**，尚无升级目标：

| 坐标 | 当前版本 | 缓存内可用版本 | 升级目标 | 状态 |
|---|---|---|---|---|
| androidx.room（数据层） | 2.6.1 | **仅 2.6.1** | 2.7.x | ⛔ 缓存无新版 |
| com.android.tools.build:gradle | 8.2.2 | **仅 8.2.2** | 更新 AGP | ⛔ 缓存无新版 |
| org.jetbrains.kotlin（插件） | 1.9.22 | **仅 1.9.22** | 2.0.x | ⛔ 插件无新版（stdlib 2.0.0 已缓存，但插件未） |

**升级前置**：要升 Room/AGP/Kotlin（Media3 的代码/离线门禁已完成），必须先把对应新版**补入离线缓存**（联网拉取后缓存，或在联网环境构建一次使其落盘），否则 `--offline` 构建会当场失败。按 AGENTS.md 硬约束，此操作须在联网环境完成。

## 5. 已具备的升级余量（候选，不在 P3-3 范围）

| 坐标 | 当前 | 缓存内已有 | 说明 |
|---|---|---|---|
| io.coil-kt:coil-compose | 2.4.0 | **2.5.0** | 图片加载，API 兼容面小；是否升级需用户单独批准，不能随手改 |

## 6. 如何扩展离线仓

1. **联网环境**运行一次构建（不带 `--offline`），让目标版本及其传递依赖落盘到 `~/.gradle/caches/modules-2/`；
2. 核对新坐标出现在 `files-2.1/<group>/<module>/<version>/` 下；BOM 等 metadata-only 坐标还要核对 `metadata-2.*/descriptors/`；
3. 在 `libs.versions.toml` 改版本号，跑 `--offline` 构建验证离线可解析；用 `--write-locks` 重新生成各配置锁文件；
4. 更新本清单的对应行，记录解析版本、作用域与缓存路径。

## 7. 本轮验证证据（2026-11-21）

- **分支/提交**：`chore/p3-3-media3-upgrade`；代码提交 `f050c97`（基于 `master` `70016f4`），本文件的验收口径修订紧随其后。
- **联网补齐依赖 + 写锁**：`gradlew :app:assembleDebug --write-locks` → `BUILD SUCCESSFUL`。
- **离线门禁**：`gradlew :app:assembleDebug test :app:lintRelease --offline --stacktrace` → `BUILD SUCCESSFUL`（2m31s，263 tasks）。
- **单测**：app debug/release 各 505、core:data debug/release 各 256、core:spider debug/release 各 368（合计 2258 次执行，每变体 1129 例）；另跑 `:tools:trainer:test :core:common:test :core:util:test --offline` → BUILD SUCCESSFUL，trainer 349 例 0 失败 0 错误（core:common / core:util 无测试源）。**诚实标注**：该次运行为缓存命中（结果 XML 落盘日期 2026-11-16），非本轮重跑；trainer 不引用任何 media3 坐标，与本次升级正交，不计入回归权重。发布前按 `release-checklist.md` 以 `--rerun-tasks` 全量重跑覆盖。以上全部 0 失败 0 错误。
- **lintRelease**：18 warnings，**0 errors**。
- **R8**：`gradlew :app:minifyReleaseWithR8 --offline` → `BUILD SUCCESSFUL`（1m34s，84 tasks）。
- **未执行**：设备播放回归（无安全设备）；`assembleRelease`/签名/35MB 实测（无正式签名属性）。

## 8. 回滚

- 回滚代码：在 `chore/p3-3-media3-upgrade` 上 `git revert f050c97`，恢复 `media3 = "1.2.1"` 与旧锁文件。
- 离线可回滚：旧版 Media3 1.2.1、`androidx.media:media:1.6.0`、app 的 Guava 31.1-android 仍在缓存中，`--offline` 可直接解析旧图。
- 回滚后重新跑 `assembleDebug + test + lintRelease --offline`，并确认锁文件回到 1.2.1。

## 9. 核对方式

- “离线可用”列由盘点 `~/.gradle/caches/modules-2/files-2.1/` 的实际目录得出；518 是缓存目录数（含未采用版本），不是 lockfile 解析图节点数。
- 与 `gradle/libs.versions.toml` 声明、各模块 `gradle.lockfile` 解析图交叉核对。
- P3-3/P3-4 的推进须先满足 §4 的前置条件；Media3 的设备回归与发布门（§4）未完成前不得视为交付完成。
