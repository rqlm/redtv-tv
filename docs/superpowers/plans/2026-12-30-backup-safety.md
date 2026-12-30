# 电视片库备份与恢复安全 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax for tracking.

**Goal:** 连续导出保住旧件，授权与写入分开，已排队的换库可撤销，失败不再无提示重试。

**Architecture:** 现有 LibraryBackup 保留写闸、SQLite 复检与开库前换库。目录内发布和文件名规则可独立测试。扫描与导出用同一容量口径，导出只接受界面显示的卷。排队的日期和暂存令牌由同一持久化状态提供。

**Tech Stack:** Kotlin、Android API 21+、Compose、JUnit、临时文件、SQLite JDBC、Gradle 8.7、JDK 17。

**Spec:** 根目录 .scratch/ux-redtv-20261230/review.md 第 04、05、06 项及 HANDOFF.md 第 4 节。已批准，按现有分支串行接续。

## Global Constraints

仅操作隔离文件和模拟对象，保留现有未提交改动。禁止实际换库和设备操作。数据层路径为 core/data/src/{main,test}/java/com/redtv/tv/core/data，设置路径为 app/src/{main,test}/java/com/redtv/tv/feature/settings。

从 redtv-tv 用 PowerShell 执行以下回归。单步先运行有关的模块。

    .\gradlew.bat --offline --no-build-cache '-Pkotlin.incremental=false' --console=plain --continue -I ../.scratch/ux-redtv-20261230/isolated-tests.gradle --max-workers=2 :core:data:testDebugUnitTest --tests '*LibraryBackup*' --tests '*DurableCopy*' --tests '*LibrarySwap*' --tests '*RestoreSourceCopy*' :app:testDebugUnitTest --tests 'com.redtv.tv.feature.settings.Settings*'

### 04 导出发布

- [x] 在 LibraryBackupPublishTest.kt 用临时 SQLite 两次写入同秒，断言能检出两份。让第二次改名返回 false 或自验拒绝，断言旧文件字节、integrity_check 和识别均不变。运行旧路径看到覆盖或丢件。
- [x] LibraryBackupGate.kt 同时解析旧分钟名与新秒级序号，LibraryBackup.kt 在 checkpoint 后调用 LibraryBackupPublisher.publish，DurableCopy.copy 后验 .part，只有通过才发布，拒绝件仍隔离。
- [x] 回归数据层，检查冲突、旧件和旁挂文件保护。

### 05 导出授权与位置

- [x] SettingsViewModelTest.kt 单独授权后断言零导出，记录明确的导出位置后连续回调只恢复一次。检查盘满、拔盘和无位置。运行旧版观察授权触发写入。
- [x] LibraryBackup.scan 按空间推荐，export(target) 只核验原目标。SettingsViewModel.kt 只消耗一次授权意图。SettingsScreen.kt 显示路径、状态、重扫和两种授权用途。
- [x] 回归设置和数据层。确认卷变化只刷新提示，不能转写其他卷。

### 06 排队恢复

- [x] 用临时目录和独立偏好模拟换库拒绝，断言再次开机不会覆盖继续观看的现库。SettingsViewModelTest.kt 验证重入日期、取消及失败提示。
- [x] LibraryBackup.kt 持久记录排队目标，启动复检前一次性消费，保留 LibrarySwap.recoverOrphanedBefore 的原库恢复。SettingsViewModel.kt 和 SettingsScreen.kt 展示待恢复日期、覆盖影响及取消，保留两次确认和 30 秒失效。
- [x] 回归两模块，核对 XML 和变更范围。另测导出进行期间能取消待恢复任务，保留独立的导出锁。
