# 电脑复核收工判断 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans. Steps use checkbox syntax for tracking.

**Goal:** 仅当前裁决台账和实际保留的旧词表通过四门时允许收工。刷新、重开与当次页面一致。

**Architecture:** 由重训工具在通过四门后把台账、报告与历史表的摘要绑定在报告尾部。面板按当前盘面核对，旧报告缺批次依据时提示待回测。回退沿用原三件备份，历史表仍为 12 列。候选模型验收独立。

**Tech Stack:** Kotlin/JVM、JUnit、Gradle 8.7、JDK 17。

**Spec:** 根目录 .scratch/ux-redtv-20261230/review.md 第 08 项。

## Global Constraints

沿用现工作区，保留原改动。禁止真实训练、开窗、连设备、修改实际生成件或代替人工裁决。仅用临时文件与 FakeGradle。回测绿不作为重训前置。

### 08 贯通回测结果与面板

- [x] 核对交接快照，追踪 ReviewMain、ReviewSession、ReviewServer 和 Retrain 调用链。已有审批覆盖该项，按报告要求在原界面显示本批状态。
- [x] 在 tools/trainer/src/test/kotlin/com/redtv/tv/trainer/RetrainTest.kt 用虚构结果和假写入器复现开窗绿改判后仍可收工、红转绿未刷新、回退后旧绿误用、报告或模型错配。先确认旧代码失败。
- [x] 在 tools/trainer/src/main/kotlin/com/redtv/tv/trainer 下由 Retrain.kt 对通过四门的结果核对盘上模型、报告与训练前后台账，写入可验证的批次依据，失败仍回退。由 ReviewGate.kt 读取，ReviewMain.kt 注入，在每次重训前读当前模型。
- [x] ReviewSession.kt 每次生成 Panel 核对当前状态。ReviewPage.kt 与 ReviewServer.kt 分开说明旧词表、本次失败与候选模型验收。更新 ReviewBacktestTest.kt、ReviewSessionTest.kt、ReviewPageTest.kt、ReviewServerRenderTest.kt 的夹具。
- [x] 下列命令验证临时目录的刷新、重开、回退与历史兼容，复查差异和未提交文件。原有混合改动不合并提交。

```powershell
.\gradlew.bat --offline --no-build-cache '-Pkotlin.incremental=false' --console=plain --continue -I ../.scratch/ux-redtv-20261230/isolated-tests.gradle --max-workers=2 :tools:trainer:test --tests '*Review*' --tests '*Retrain*' --tests '*GeneratedHygiene*'
```
