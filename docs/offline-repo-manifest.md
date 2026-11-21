# 离线仓镜像清单

> 用途：本仓构建走**离线仓 + `--offline`**（`ARCHITECTURE.md` §7 硬约束：新增依赖必须先入离线仓）。
> 本清单记录每个依赖坐标的**版本、来源、离线缓存路径**，作为 **P3-3 框架升级**与 **P3-4 性能基线**
> 的前置依据：升级某坐标前，必须先确认（或补入）离线缓存里对应版本，否则 `--offline` 构建会当场失败。

## 1. 离线仓的位置与结构

- **位置**：`~/.gradle/caches/modules-2/`（本机 Gradle 用户缓存，充当离线仓库）
- **构件目录**：`~/.gradle/caches/modules-2/files-2.1/<group>/<module>/<version>/<hash>/<artifact>`
- **元数据目录**：`~/.gradle/caches/modules-2/metadata-2.106`、`metadata-2.107`
- **规模**：首次盘点 **505** 个唯一 `group/module/version` 坐标（含传递依赖）；2026-11-21 补入 Media3 1.3.1 后为 **518**
- **构建方式**：各模块 `build.gradle.kts` 与 `settings.gradle.kts` 的 `repositories` 指向 aliyun 镜像，
  但日常构建以 `--offline` 运行，实际只吃本机缓存

## 2. 直接依赖清单（版本目录声明）

下表为 `gradle/libs.versions.toml` 声明的直接依赖，`缓存路径` 为相对 `~/.gradle/caches/modules-2/` 的目录。

| 坐标 (group:module) | 版本 | 离线可用 | 缓存路径 |
|---|---|---|---|
| androidx.compose:compose-bom | 2024.02.00 | ✅ | androidx.compose/compose-bom/2024.02.00 |
| androidx.compose.ui:ui | (BOM 管) | ✅ 1.6.2 | androidx.compose.ui/ui-android/1.6.2 |
| androidx.compose.foundation:foundation | (BOM 管) | ✅ 1.6.1/1.6.2 | androidx.compose.foundation/foundation-android/1.6.2 |
| androidx.compose.material3:material3 | (BOM 管) | ✅ 1.2.0 | androidx.compose.material3/material3-android/1.2.0 |
| androidx.activity:activity-compose | 1.8.2 | ✅ | androidx.activity/activity-compose/1.8.2 |
| androidx.lifecycle:lifecycle-viewmodel-compose | 2.7.0 | ✅ | androidx.lifecycle/lifecycle-viewmodel-compose/2.7.0 |
| androidx.lifecycle:lifecycle-runtime-compose | 2.7.0 | ✅ | androidx.lifecycle/lifecycle-runtime-compose/2.7.0 |
| androidx.navigation:navigation-compose | 2.7.7 | ✅ | androidx.navigation/navigation-compose/2.7.7 |
| io.coil-kt:coil-compose | 2.4.0 | ✅（2.5.0 亦缓存） | io.coil-kt/coil-compose/2.4.0 |
| androidx.paging:paging-runtime-ktx | 3.2.1 | ✅ | androidx.paging/paging-runtime-ktx/3.2.1 |
| androidx.paging:paging-compose | 3.2.1 | ✅ | androidx.paging/paging-compose/3.2.1 |
| androidx.media3:media3-exoplayer | 1.3.1 | ✅ | androidx.media3/media3-exoplayer/1.3.1 |
| androidx.media3:media3-exoplayer-hls | 1.3.1 | ✅ | androidx.media3/media3-exoplayer-hls/1.3.1 |
| androidx.media3:media3-ui | 1.3.1 | ✅ | androidx.media3/media3-ui/1.3.1 |
| androidx.media:media | 1.7.0 | ✅（media3-ui 1.3.1 传递依赖） | androidx.media/media/1.7.0 |
| androidx.room:room-runtime | 2.6.1 | ✅（**仅 2.6.1**） | androidx.room/room-runtime/2.6.1 |
| androidx.room:room-ktx | 2.6.1 | ✅（**仅 2.6.1**） | androidx.room/room-ktx/2.6.1 |
| androidx.room:room-compiler | 2.6.1 | ✅（**仅 2.6.1**） | androidx.room/room-compiler/2.6.1 |
| com.squareup.okhttp3:okhttp | 4.12.0 | ✅ | com.squareup.okhttp3/okhttp/4.12.0 |
| org.jetbrains.kotlinx:kotlinx-serialization-json | 1.6.2 | ✅ | org.jetbrains.kotlinx/kotlinx-serialization-json/1.6.2 |
| androidx.work:work-runtime-ktx | 2.9.0 | ✅（2.8.1 亦缓存） | androidx.work/work-runtime-ktx/2.9.0 |
| com.github.houbb:opencc4j | 1.8.0 | ✅ | com.github.houbb/opencc4j/1.8.0 |
| com.microsoft.onnxruntime:onnxruntime-android | 1.20.0 | ✅ | com.microsoft.onnxruntime/onnxruntime-android/1.20.0 |
| com.microsoft.onnxruntime:onnxruntime（trainer） | 1.20.0 | ✅ | com.microsoft.onnxruntime/onnxruntime/1.20.0 |
| com.google.guava:guava | 31.1-jre（声明）→ 32.1.3-android（Media3 1.3.1 传递升级） | ✅ | com.google.guava/guava/32.1.3-android |
| org.jetbrains.kotlinx:kotlinx-coroutines-android | 1.8.1 | ✅ | org.jetbrains.kotlinx/kotlinx-coroutines-android/1.8.1 |
| androidx.core:core-ktx | 1.12.0 | ✅ | androidx.core/core-ktx/1.12.0 |
| androidx.lifecycle:lifecycle-runtime | 2.7.0 | ✅ | androidx.lifecycle/lifecycle-runtime/2.7.0 |
| androidx.annotation:annotation-jvm | 1.7.0 | ✅ | androidx.annotation/annotation-jvm/1.7.0 |
| androidx.annotation:annotation-experimental | 1.4.0 | ✅ | androidx.annotation/annotation-experimental/1.4.0 |
| junit:junit | 4.13.2 | ✅ | junit/junit/4.13.2 |
| io.mockk:mockk | 1.13.13 | ✅ | io.mockk/mockk/1.13.13 |
| org.jetbrains.kotlinx:kotlinx-coroutines-test | 1.8.1 | ✅ | org.jetbrains.kotlinx/kotlinx-coroutines-test/1.8.1 |
| org.xerial:sqlite-jdbc | 3.41.2.2 | ✅ | org.xerial/sqlite-jdbc/3.41.2.2 |
| androidx.test.ext:junit | 1.1.5 | ✅ | androidx.test.ext/junit/1.1.5 |
| androidx.test:runner | 1.5.2 | ✅ | androidx.test/runner/1.5.2 |
| androidx.test:core | 1.5.0 | ✅ | androidx.test/core/1.5.0 |
| androidx.compose.ui:ui-test-junit4 | (BOM 管) | ✅ | androidx.compose.ui/ui-test-junit4/... |
| androidx.compose.ui:ui-test-manifest | (BOM 管) | ✅ | androidx.compose.ui/ui-test-manifest/... |
| org.jetbrains.kotlin:kotlin-gradle-plugin | 1.9.22 | ✅（**插件仅 1.9.22**） | org.jetbrains.kotlin/kotlin-gradle-plugin/1.9.22 |

## 3. 构建工具链（非 app 依赖）

| 坐标 | 版本 | 离线可用 | 说明 |
|---|---|---|---|
| com.android.tools.build:gradle (AGP) | 8.2.2 | ✅（**仅 8.2.2**） | 构建脚本 buildscript classpath |
| org.jetbrains.kotlin:kotlin-gradle-plugin | 1.9.22 | ✅（**仅 1.9.22**） | 根 buildscript classpath |
| com.google.devtools.ksp | 1.9.22-1.0.17 | ✅ | Room 的 KSP 处理 |
| com.google.devtools.ksp:symbol-processing-gradle-plugin | 1.9.22-1.0.17 | ✅ | 同上 |

## 4. 框架升级的离线缺口（P3-3）

**结论：P3-3 的 Media3 子项已完成；Room/AGP/Kotlin 仍被离线仓阻断。**

- **2026-11-21 已完成 Media3 1.2.1 → 1.3.1**：联网构建把 1.3.1 全套构件与新增传递依赖 `androidx.media:media:1.7.0` 拉入 `~/.gradle/caches/modules-2/files-2.1/`，`app/gradle.lockfile` 的 debug/release、编译/运行/单测全部配置均已锁定 1.3.1；`--offline` 的 `assembleDebug + test + lintRelease` 已实测通过。
- 以下坐标在缓存里**只有当前版本**，尚无升级目标：

| 坐标 | 当前版本 | 缓存内可用版本 | 升级目标 | 状态 |
|---|---|---|---|---|
| androidx.room（数据层） | 2.6.1 | **仅 2.6.1** | 2.7.x | ⛔ 缓存无新版 |
| com.android.tools.build:gradle | 8.2.2 | **仅 8.2.2** | 更新 AGP | ⛔ 缓存无新版 |
| org.jetbrains.kotlin（插件） | 1.9.22 | **仅 1.9.22** | 2.0.x | ⛔ 插件无新版（stdlib 2.0.0 已缓存，但插件未） |

**升级前置**：要升 Room/AGP/Kotlin（Media3 已完成），必须先把对应新版**补入离线缓存**（联网拉取后缓存，
或在联网环境构建一次使其落盘），否则 `--offline` 构建会当场失败。按 AGENTS.md 硬约束，此操作须在联网环境完成。

## 5. 已具备的升级余量（可低风险试探）

缓存里已存在**更高版本**、但项目未采用的坐标，说明部分升级**已有离线支撑**，可作为低风险升级候选：

| 坐标 | 当前 | 缓存内已有 | 说明 |
|---|---|---|---|
| io.coil-kt:coil-compose | 2.4.0 | **2.5.0** | 图片加载，API 兼容面小 |
| androidx.work:work-runtime-ktx | 2.9.0 | 2.8.1（当前已用 2.9.0，无更高） | — |
| org.jetbrains.kotlin:kotlin-stdlib | 1.9.22 | **2.0.0** | 仅 stdlib 有 2.0.0，插件仍是 1.9.22，单独升 stdlib 无意义 |

> 注：coil 2.5.0 已缓存，是**唯一**有明确更高版本且 API 兼容面小的直接依赖，可作为联网前的一次低风险升级试探；
> 但按"新增依赖必须先入离线仓"约束，升级前需确认 2.5.0 的**完整依赖树**（含其传递依赖）都在缓存内。

## 6. 如何扩展离线仓

1. **联网环境**运行一次构建（不带 `--offline`），让目标版本及其传递依赖落盘到 `~/.gradle/caches/modules-2/`；
2. 核对新坐标确实出现在 `files-2.1/<group>/<module>/<version>/` 下；
3. 在 `libs.versions.toml` 改版本号，跑 `--offline` 构建验证离线可解析；
4. 更新本清单的对应行，记录新版本与缓存路径。

## 7. 核对方式

- 本清单的"离线可用"列由盘点 `~/.gradle/caches/modules-2/files-2.1/` 的实际目录得出（2026-11-16 首次盘点 505 个坐标；2026-11-21 补入 Media3 1.3.1 后为 518 个）。
- 与 `gradle/libs.versions.toml` 声明、各模块 `gradle.lockfile` 解析图交叉核对一致。
- P3-3/P3-4 的推进须先满足本清单 §4 的前置条件（补入离线缓存）。
