# 电脑复核设备预检 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans. Steps use checkbox syntax for tracking.

**Goal:** 第 07 项要求先排除禁碰目标，明确选中合规设备后所有命令均绑定该目标，失联即停。

**Architecture:** ReviewPreflight 在主机侧解析设备表并核对明确点名，只有选中后才用带序列号的检查。ReviewMain 只传递通过的序列号，LibrarySource 复核禁碰规则，命令失败不回退。

**Tech Stack:** Kotlin/JVM、JUnit、Gradle 8.7、JDK 17。

**Spec:** 根目录 .scratch/ux-redtv-20261230/review.md 第 07 项。

## Global Constraints

只向假执行器传递命令列表，禁止启动真实 review 或任何设备操作。保留多设备须明确点名的约束。

- [x] 在 tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ReviewPreflightTest.kt 模拟禁碰、点名错误、多个合规目标、离线、正常选中。旧版应错误放行禁碰目标或向未选定设备发出检查。
- [x] 在 tools/trainer/src/main/kotlin/com/redtv/tv/trainer 下调整 ReviewPreflight.kt 的设备筛选和定向检查，ReviewMain.kt 在可能中断观看前提示，LibrarySource.kt 约束后续设备选择。失联停止，不能改投或继续使用不完整副本。
- [x] 在 redtv-tv 运行以下测试并确认假执行器记录顺序正确。

    .\gradlew.bat --offline --no-build-cache '-Pkotlin.incremental=false' --console=plain -I ../.scratch/ux-redtv-20261230/isolated-tests.gradle --max-workers=2 :tools:trainer:test --tests '*ReviewPreflight*' --tests '*LibrarySource*'
