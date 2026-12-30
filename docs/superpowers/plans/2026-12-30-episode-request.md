# 详情选集和测速 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans. Steps use checkbox syntax for tracking.

**Goal:** 不吞选集，测速等待可改选可取消，首帧前不改观看事实。

**Architecture:** 请求时取集号，测速后从含目标集的线路按排名选取。详情页只展示等待意图，播放器首次出画后向来源详情页回传集号，保留原有的短时观看标记。

**Tech Stack:** Kotlin、Compose、Media3、JUnit、Gradle 8.7、JDK 17。

**Spec:** 根目录 .scratch/ux-redtv-20261230/review.md 第 09 项。

## Global Constraints

保留动效、焦点、测速节流和续播语义。使用虚构线路、模拟播放器和协程虚拟时钟。只跑离线测试和静态检查，不连设备。

- [x] 核对 DetailViewModel 的等待逻辑、选集格子和 PlayerSession 的进度入口，沿用已批准的第 09 项。
- [x] 在 app/src/test/java/com/redtv/tv/feature 下用 detail/DetailViewModelTest.kt 和 player/PlayerSessionPlaybackTest.kt 复现短线胜出、改选、超时和首帧前落进度。
- [x] 在 app/src/main/java/com/redtv/tv/feature 下修改 detail/DetailViewModel.kt、detail/DetailContract.kt、detail/DetailScreen.kt 和 app/src/main/res/values/strings.xml。保留最后一个明确请求，返回取消，请求无可用线路时给出反馈。
- [x] 在同目录 player/PlayerScreen.kt、player/PlayerSession.kt 和上级 ui/AppNav.kt 接入首帧回传，只有播出画面后才记录观看进度。
- [x] 运行下列命令并核查差异。设备端遥控器、切集和真实首帧另验。

```powershell
.\gradlew.bat --offline --no-build-cache '-Pkotlin.incremental=false' --console=plain --continue -I ../.scratch/ux-redtv-20261230/isolated-tests.gradle --max-workers=2 :app:testDebugUnitTest --tests 'com.redtv.tv.feature.detail.*' --tests 'com.redtv.tv.feature.player.*' :app:lintRelease
```
