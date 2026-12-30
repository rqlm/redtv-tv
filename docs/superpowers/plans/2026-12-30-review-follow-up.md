# 复核暂存与设置反馈 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在原窗口找回暂存卡片，后台结果不改变用户当前分组或滚动位置。

**Architecture:** 在 ReviewSession 中按原行暂存，沿用 /pull 和页面版本校验。设置页持有复核数据变化的监听，结果只更新所属分区。

**Tech Stack:** Kotlin、JUnit、Compose、Gradle 8.7、JDK 17。

**Spec:** 根目录 `.scratch/ux-redtv-20261230/review.md` 第 19、20 项及 HANDOFF.md 第 4 节。

## Global Constraints

依序在当前分支工作，使用改前副本区分既有修改。仅使用虚构条目和独立写入器，无设备、真实片库、训练或真实备份操作。不混交既有改动。

---

### Task 19 找回稍后处理

在 `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/` 修改 ReviewSession.kt、ReviewServer.kt 和 ReviewPage.kt，测试使用对应 test 目录。

- [x] 核对已批范围、交接、工作区和原有队列门禁，确认首跳移到队尾、二跳被排除但仍符合入队条件。基线运行下方 trainer 测试。
- [x] 在 ReviewSessionTest.kt 和 ReviewServerRenderTest.kt 复现 `repeat(2) { session.esc() }` 后 `assertNull(session.current())`、未裁 1、搜索拉回失败和空态没有可用入口。保存失败 XML。
- [x] 以 `queue().any { it.row.key == key }` 对应的实际成员判重。保留跳过时的 VideoRow，拉回从暂存移除并置顶。显示暂存数量和下一条入口，使用转义的 data-key 和原有 /pull，保留确认及门禁。
- [x] 回归重复拉回、同题同年异行、确认与取消、清零和空态。核对差异与设备验证边界。

### Task 20 结果不改变导航

在 `app/src/main/java/com/redtv/tv/feature/settings/` 检查 SettingsScreen.kt、SettingsWidgets.kt、ReviewScreen.kt、两个 ViewModel，使用对应 test 和 androidTest 目录。

- [x] 追踪跨组完成与长列表反馈。用延迟任务测试完成后待查数更新，补充反馈不触发分组切换的设备测试，当前只编译。
- [x] 保持原分组，取消普通通知的自动滚动。离开复核分组后，`refreshReviewPending()` 仍能消费新的数据版本。在原操作附近反馈结果。
- [x] 复验设置定向测试、Android 测试编译、lintRelease 和差异。记录尚待设备确认的焦点与滚动。

```powershell
$common = @('--offline','--no-build-cache','-Pkotlin.incremental=false','--console=plain','--continue','-I','../.scratch/ux-redtv-20261230/isolated-tests.gradle','--max-workers=2')
.\gradlew.bat @common :tools:trainer:test --tests '*ReviewSessionTest' --tests '*ReviewQueueTest' --tests '*ReviewServerRenderTest' --tests '*ReviewSearchRenderTest' --tests '*ReviewPageTest' --tests '*ReviewMotionTest'
.\gradlew.bat @common :app:testDebugUnitTest --tests 'com.redtv.tv.feature.settings.*' --tests '*ReleaseLogHygieneGuardTest' :app:compileDebugAndroidTestKotlin :app:lintRelease
```

## 本批实跑

电脑复核 84 项、应用 146 项定向单测通过。Android 测试源码编译通过，lintRelease 实报 0 errors, 26 warnings。浏览器与设备未实测，焦点、重入和滚动仍需验收。本批未提交，详见根目录 HANDOFF.md。
