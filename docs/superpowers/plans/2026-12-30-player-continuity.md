# 播放连续性 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans. Steps use checkbox syntax for tracking.

**Goal:** 依次修复跨线换集、续播点、暂停意愿、自动换线耗尽四个问题。

**Architecture:** 用集号和明确的范围名判断相邻集。PlayerViewModel 管理线路轮次和换集结果，PlayerSession 处理当前媒体事件、续播及用户意愿，PlayerScreen 接线，保留详情页首帧回传。

**Tech Stack:** Kotlin、Compose、Media3、JUnit、MockK、Gradle 8.7、JDK 17。

**Spec:** 根目录 .scratch/ux-redtv-20261230/review.md 第 10～13 项及 HANDOFF.md 第 4 节。

## Global Constraints

在现用分支保留 01～09 和动效改动，串行验证。只使用虚构片源与模拟播放器，不动设备、内容或签名。下文业务文件相对 app/src/main/java/com/redtv/tv，测试相对 app/src/test/java/com/redtv/tv/feature/player。保留未提交状态。

- [x] 对照采集端 EpisodeNaming、详情选集、播放器及导航，核实本线索引、错误时原始位置、前台无条件播放、冷却与自动退出四处原因。

### 10 换集
- [x] 用 PlayerViewModelTest 和 EpisodeLabelTest 复现短线 B2 无法转 A3、缺集跳播、同号冲突及互补线路计数。保留真实末集与连续合并集测试。
- [x] 从 feature/detail/DetailContract.kt 提取 core/player/PlayableEpisodes.kt。用 core/common/src/main/kotlin/com/redtv/tv/core/common/EpisodeNaming.kt 识别范围。feature/player/PlayerContract.kt、PlayerViewModel.kt、PlayerScreen.kt、PlayerSession.kt 和 PlayerOsd.kt 区分换集、边界和需要返回选集。测试手动与真实监听回调。
- [x] 验证跨线新集从零开始，未出画不跳集，缺集与冲突不报完结，不补写 100%。

### 11 续播
- [x] 用 PlayerSessionPlaybackTest 和 PlayerViewModelTest 复现 600 秒转备用线、就绪前错误、第三线或离线重试读到 0。
- [x] 在 feature/player/PlayerSession.kt 收口可信秒数，保留未知时长保护，主动回零有效。验证重试与跨集隔离。

### 12 暂停
- [x] 用 PlayerSessionPlaybackTest 复现用户暂停后回前台重播与专用键连按反转。
- [x] 在 feature/player/PlayerSession.kt 与 PlayerScreen.kt 拆分用户意愿和后台暂停，确定键仍切换。验证后台切流、播放恢复与片尾。

### 13 失败
- [x] 在 PlayerViewModelTest 模拟三线各耗 16 秒、立即失败、稳定播放后再次失败、主动重试。更新 PlayerNoLineBackWiringTest 和 app/src/androidTest/java/com/redtv/tv/feature/player/PlayerErrorPanelComposeTest.kt 对旧倒计时的约定。
- [x] 在 feature/player/PlayerViewModel.kt 与 PlayerPolicy.kt 限制每轮同线只试一次。PlayerSession.kt 连续播放 30 秒后开启新轮。PlayerScreen.kt、PlayerErrorPanel.kt 与 app/src/main/res/values/strings.xml 保留原地重试与返回选集，移除失败自动退出。
- [x] 核实失败停止、手动重试与实际取流次数，运行回归及差异检查。

每轮先用下面第一条指令核对失败原因，修复后再跑。收尾用第二条及 git diff --check。设备与真实弱网另验。

```powershell
.\gradlew.bat --offline --no-build-cache '-Pkotlin.incremental=false' --console=plain --continue -I ../.scratch/ux-redtv-20261230/isolated-tests.gradle --max-workers=2 :app:testDebugUnitTest --tests 'com.redtv.tv.feature.player.*'
.\gradlew.bat --offline --no-build-cache '-Pkotlin.incremental=false' --console=plain --continue -I ../.scratch/ux-redtv-20261230/isolated-tests.gradle --max-workers=2 :app:testDebugUnitTest --tests 'com.redtv.tv.feature.player.*' --tests 'com.redtv.tv.feature.detail.*' :app:compileDebugAndroidTestKotlin :core:common:test --tests '*EpisodeNamingTest' :app:lintRelease
```

本批验证结果见项目根目录 HANDOFF.md 第 3 节。
