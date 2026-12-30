# 设置与电视复核 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 读取异常可辨认、可局部重试。完批即续查，拦停可翻页。

**Architecture:** 设置页与复核页各自保存分区读取状态。待查沿用持久化的时间和 ID 游标。拦停使用独立、只在内存中保存的降序分页位置。

**Tech Stack:** Kotlin、Compose、Room、JUnit、MockK、SQLite JDBC。Gradle 8.7、JDK 17。

**Spec:** 项目根目录 `.scratch/ux-redtv-20261230/review.md` 第 17、18 项。

## Global Constraints

只用离线模拟、临时副本。不得连接设备或替用户裁决。两项在当前工作区串行执行，共用 ReviewViewModel 和 ReviewScreen。前批未提交，保留逐文件副本，禁止混交。

---

### Task 17 设置与复核分区读取

应用主目录 `app/src/main/java/com/redtv/tv/feature/settings/`，测试用对应 test 目录。

- [x] 核对交接、已批准的读失败口径、原有确认和计数逻辑，记录基线。
- [x] 在 SettingsViewModelTest.kt 和 ReviewViewModelTest.kt 注入慢读与二次失败。检查 `assertEquals(sites, vm.uiState.value.sources)` 及旧队列不丢失。离线运行下方命令，预期失败。
- [x] 新建 SectionRead.kt，区分首读、刷新、已读、失败、旧值。两个 ViewModel 以 `Result` 单独更新状态，失败时保留数据，拒绝旧队列写操作。两处 Screen 只在成功时显示肯定的空态。重试只读对应区。
- [x] 验证 `vm.retryQueue()` 不重读拦停，待查数和缓存更新不能被较早的读取覆盖。

### Task 18 复核批次与拦停窗口

数据目录 `core/data/src/main/java/com/redtv/tv/core/data/`，测试用对应 test 目录。

- [x] ReviewViewModelTest.kt 用 101 条模拟完批，断言 `assertEquals(listOf(101L), vm.uiState.value.items.map { it.videoId })`。local/BlockedRowsSqlTest.kt 直接执行生产 SQL，验证 51 条同毫秒记录。BlockedPartitionDtoConsistencyTest.kt 核对新证据字段。
- [x] local/VideoDao.kt 与 local/VideoDaoRows.kt 联查来源、分类、简介，按时间及 ID 降序，取多一行。Dtos.kt、ReviewRepository.kt、LocalRepository.kt 传递 `before: ReviewPosition?` 和 `hasMore: Boolean`。核对零线路和缺来源。
- [x] ReviewViewModel.kt 仅在确认写成功后清除旧批并读新批。ReviewScreen.kt 显示剩余数、完成、可用的翻页入口与放行边界。用 androidTest 对应目录 ReviewSectionsComposeTest.kt 编译验证交互。
- [x] 运行定向测试、编译 Android 测试、检查 lintRelease 和本批差异。记录未做的设备验收。

```powershell
.\gradlew.bat --offline --no-build-cache '-Pkotlin.incremental=false' --console=plain --continue -I ../.scratch/ux-redtv-20261230/isolated-tests.gradle --max-workers=2 :app:testDebugUnitTest --tests 'com.redtv.tv.feature.settings.*' --tests '*ReleaseLogHygieneGuardTest' :core:data:testDebugUnitTest --tests '*Blocked*' --tests '*Review*' --tests '*DaosMod1GuardTest' --tests '*LocalRepositorySplitGuardTest' :app:compileDebugAndroidTestKotlin :app:lintRelease
```

## 本批验证

应用 142 项、数据层 58 项定向单测通过。Android 测试源码编译通过，lintRelease 实报 0 errors, 26 warnings。未做设备和浏览器验收，未提交。证据与下一项见项目根目录 HANDOFF.md。
