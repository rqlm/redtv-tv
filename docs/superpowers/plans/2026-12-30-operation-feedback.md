# 长任务反馈与设置入口 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 长操作显示当前步骤，允许在安全点撤销，失败可核对并重试。设置恢复安全分组，历史来源按登记核查。

**Architecture:** 电视沿用 SettingsViewModel 和 LibraryBackup 的暂存锁。网页裁决仍串行，只把重训交给单个后台任务，用一次性页面编号查询进度。候选构建沿用冻结资料的读取器和人工选样表。

**Tech Stack:** Kotlin、Compose、JUnit、Python 3、Gradle 8.7、JDK 17。

**Spec:** 根目录 .scratch/ux-redtv-20261230/review.md 中已批准的第 21、22 项。

## Global Constraints

保留当前分支及前批未提交改动，仅操作模拟数据。禁止拉库、设备操作、真实训练、代选样和裁决。按顺序串行执行，共用设置页和构建目录，改前副本在根目录 .scratch/ux-redtv-20261230/before-21。

### Task 21 等待、取消与重试

- [x] 对照交接单、确认基线和现有危险操作边界。已复核两次确认、盘上撤销、回测失败回退、单线程请求处理。
- [x] 在 app 端 SettingsViewModelTest 和 trainer 端 RetrainTest、ReviewServerRenderTest 中先复现暂存失败丢失选择、同页重复请求与阶段不可见。用虚拟时间、模拟执行器及临时目录。
- [x] 在 SettingsScreen、SettingsViewModel、core/data 的 LibraryBackup 中保留可重试选择并撤销确认。以一次原子判定区分撤销与登记，写入中禁用冲突操作，暂存后仍可按原日期撤销。
- [x] 在 ReviewServer、ReviewPage、ReviewMain 和 Retrain 中将准备、重训、回测和保存接到实际步骤。只有准备能取消。重训完成前禁止写入与退出，保留搜索和错误现场。
- [x] 复验重复按、切组、失败、回退和取消，核查网页对错误响应的处理。

### Task 22 安全分组与来源核对

- [x] 先在设置单测和 SettingsScreenComposeTest 中覆盖首次进入、安全恢复及诊断展开。设置页只记安全入口，诊断留在左栏控制，关于说明保持只读。
- [x] 在 tools/mod1c 用临时目录测试来源登记、数量、重复、缺件、权限和变更。接通 candidates.py 与 candidate_run.py，保留旧参数，缺少登记不可作为独立验收依据。更新同目录 README。
- [x] 核对改动清单、定向回归、Android 测试源码编译与 lintRelease。记录设备及真实验收边界。

```powershell
$common = @('--offline','--no-build-cache','-Pkotlin.incremental=false','--console=plain','--continue','-I','../.scratch/ux-redtv-20261230/isolated-tests.gradle','--max-workers=2')
.\gradlew.bat @common :tools:trainer:test --tests '*RetrainTest' --tests '*ReviewServerRenderTest' --tests '*ReviewPageTest' --tests '*ReviewMotionTest' --tests '*ReviewSessionTest' --tests '*ReviewBacktestTest' --tests '*ReviewSearchRenderTest' --tests '*RequestGuardTest' --tests '*ReviewQueueTest' :core:data:testDebugUnitTest --tests '*LibraryBackup*' :app:testDebugUnitTest --tests 'com.redtv.tv.feature.settings.*' --tests '*ReleaseLogHygieneGuardTest' :app:compileDebugAndroidTestKotlin :app:lintRelease
Set-Location tools/mod1c
& $py -B -X utf8 -c "import unittest,sys; suite=unittest.defaultTestLoader.discover('.'); flat=lambda test: [test] if isinstance(test,unittest.TestCase) else [t for sub in test for t in flat(sub)]; picked=unittest.TestSuite(t for t in flat(suite) if 'test_offline_tiny_electra' not in t.id()); sys.exit(not unittest.TextTestRunner(verbosity=2).run(picked).wasSuccessful())"
```

## 本批记录

- 备份校验与登记通过 RestoreRequest 互斥。临时失败可重试，重试须重新确认。损坏或不兼容不沿用原选择。已导出与后续扫描失败独立反馈。
- 重训以页面编号启动，准备阶段与第一条训练命令共用撤销边界。同分钟重试不覆盖原备份，回测启动异常也按磁盘变化回退。浏览器断线后只读核对结果。
- 无频率数据，首次进入默认「已看完」。只保存已看完、影视接口和关于。关于左栏按确定切换诊断，离组收起。
- 登记命令及两次核对见 tools/mod1c/README.md。仅核查已登记范围。未登记、许可和作品身份仍需人工核实。
- 应用 152、数据层 40、电脑端 155、Python 51 项定向测试通过。Android 测试源码编译通过，lintRelease 实报 0 errors, 26 warnings。主动排除会实际训练的小模型测试。未跑全量或设备验收。
- 根目录 .scratch/ux-redtv-20261230 下 MockPage.java 调用编译后的 ReviewPage 生成虚构页面，check-21.cjs 用 Edge 拦截全部请求模拟响应，390 和 1200 像素各一轮。无真实复核服务、训练或装机。
