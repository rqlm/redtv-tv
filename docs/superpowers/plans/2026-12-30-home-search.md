# 首页与搜索 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans. Steps use checkbox syntax for tracking.

**Goal:** 片库补读、翻页和搜索失败后能在原处继续操作。

**Architecture:** 复用首页互斥刷新、分页源、焦点恢复和搜索请求版本。在发起导航前核对当前目标，按已提交词呈现搜索状态。

**Tech Stack:** Kotlin、Compose、Paging、JUnit、MockK、Gradle 8.7、JDK 17。

**Spec:** 根目录 .scratch/ux-redtv-20261230/review.md 第 14～16 项及交接单第 4 节。

## Global Constraints

仅使用虚构记录。保留现有工作区、动效、设备边界与人工裁决。下文路径相对 app/src/main/java/com/redtv/tv 和对应测试目录，数据层相对 core/data/src/main/java/com/redtv/tv/core/data。三个步骤共享首页焦点和字符串，依序验证，保留未提交改动。

- [x] 核对分支、HEAD、状态快照和已批准的审查方案。核查首页二次加载、目录排除已看完、分页缺卡与旧词重试的实际路径。

### 14 首页补读

- [x] 在 feature/home/HomeViewModelTest.kt 延迟第二次查询、模拟异常及首次读取失败后恢复，验证加载中与失败时不遮住已有内容。
- [x] 在 HomeViewModel.kt 串行首读与补读，成功后复用静默刷新。数据层 HomeRepository.kt、Dtos.kt、WatchProgressRules.kt 用最终可见键核对早先读到的卡片与进度，WatchProgressRulesTest.kt 验证已看完仍可续播。同步 HomeUiStructureGuardTest.kt 对第 13 项重试与返回文案的约定。
- [x] 在 HomeFocusRestore.kt、HomeFocusRestorer.kt、HomeScreen.kt 处理当前条目移除。测试中间项、末尾、整栏消失和仍存在的焦点，按下标就近恢复，真实落点以焦点事件为准。

### 15 分页

- [x] 用 CatalogPagingTest.kt 覆盖缺片名、错位、慢页、刷新和两个方向的失败。已加载的正确卡片继续可用。
- [x] 在 CatalogPaging.kt 区分可打开、等待和重试。HomeScreen.kt 保留按下标读取与原分页流，HomeSections.kt 与 ui/components/Components.kt 在同一个格子展示状态并路由按键。CatalogVideoCardComposeTest.kt 覆盖按键与落点，运行留待设备。

### 16 搜索

- [x] 用 feature/search/SearchViewModelTest.kt 与 Android 的 SearchScreenComposeTest.kt 覆盖甲失败、输入乙、重试甲、提交乙、旧请求迟到和空白草稿。
- [x] 在 SearchContract.kt、SearchScreen.kt 与 app/src/main/res/values/strings.xml 让按钮按去空白后的词区分，状态使用已提交词。保留显式提交、原始草稿与焦点路径。

### 验证

- [x] 在 redtv-tv 用下列命令验证，单测先确认失败原因再改实现，最后编译设备测试并检查 lint 报告和限定清单的 git diff --check。

```powershell
.\gradlew.bat --offline --no-build-cache '-Pkotlin.incremental=false' --console=plain --continue -I ../.scratch/ux-redtv-20261230/isolated-tests.gradle --max-workers=2 :app:testDebugUnitTest --tests 'com.redtv.tv.feature.home.*' --tests 'com.redtv.tv.feature.search.*' --tests '*ReleaseLogHygieneGuardTest' --tests '*VideoCardStyleTest' :app:compileDebugAndroidTestKotlin :core:data:testDebugUnitTest --tests '*WatchProgressRulesTest' --tests '*HomeFinishedFilterTest' --tests '*LocalRepositorySplitGuardTest' :app:lintRelease
```

- [ ] 合规设备另验慢启动、焦点与长按、分页恢复、搜索和真实导航，每轮独立日志与时间戳截图。
