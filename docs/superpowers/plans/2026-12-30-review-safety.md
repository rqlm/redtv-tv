# 复核确认及分页 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task.

**Goal:** 防止电脑误清退与电视漏审，落实体验审查 02、03、01。

**Architecture:** 电脑端由服务端把操作绑定到渲染的卡片和待确认判由，前端拦截重复按键和在途提交。电视复查按时间和稳定 ID 记录最后展示的原始行，查询和角标共享同一边界。

**Tech Stack:** Kotlin、Room、SQLite JDBC、JUnit、原生 JS，Gradle 8.7 + JDK 17。

**Spec:** 项目根目录 .scratch/ux-redtv-20261230/review.md 的 02、03、01，用户已确认按报告完善。

## Global Constraints

- 保留现有动效与用户改动，只用虚构写入器和隔离测试，不接设备、不动真实数据或生成件。
- 每次验证从 redtv-tv 执行 gradlew.bat --offline。旧测试目录占用时用 -I ../.scratch/ux-redtv-20261230/isolated-tests.gradle 隔离结果。
- 保留 1 留、5 挂错简介、Esc 取消或跳过、刷新确认提示、三步写入顺序与既有失败提示。只允许显式完成本批推进游标。

### Task 1: 电脑复核清退确认

在 tools/trainer/src/{main,test}/kotlin/com/redtv/tv/trainer 下工作。

- [x] 1. 在 ReviewSessionTest 里用 Harness(three) 依次 actKey("2")、actKey("3")，断言 ledgerWrites、purged.size、tableWrites 均为 0。另测重复选择、取消、重复 Enter 和更改判由。
- [x] 2. 运行 :tools:trainer:test --tests '*ReviewSessionTest'，观察旧版第二个数字触发写入。
- [x] 3. ReviewSession.decide 对 verdict.purge 一律返回 NeedConfirm，confirm 消耗本次选择。ReviewServer.render 输出版本，/act、/pull 对照所见行和选择，拒绝缺少版本、过期及重放。ReviewPage.post 防重复，keydown 忽略 repeat 和输入法事件。
- [x] 4. ReviewServerRenderTest 直接提交模拟表单，验证过期版本无效，刷新仍能确认一次。运行 :tools:trainer:test --tests '*Review*' 并用假 fetch 验在途和长按，核对动效差异。

### Task 2: 电视复查分页

数据层在 core/data/src/{main,test}/java/com/redtv/tv/core/data，界面层在 app/src/{main,test}/java/com/redtv/tv/feature/settings。

- [x] 1. local/BlockedRowsSqlTest 直接执行 VideoDao 两条 SQL，构造 101 和多页同毫秒数据。预期首批后余 1，全部 ID 各出现一次。运行 :core:data:testDebugUnitTest --tests '*BlockedRowsSql*' 确认旧查询漏列。
- [x] 2. ReviewCursorTest 覆盖老记录、安装基线、成对读写和清理。ReviewWindowTest 与 ReviewViewModelTest 验证末行 ID、同毫秒可推进、排序不能改变边界。同步 ReviewSynopsisWiringTest 的谓词约束。
- [x] 3. local/VideoDao.getReviewRows 与 countReviewDoubtRows 都用 create_time > :sinceMs OR (create_time = :sinceMs AND id > :sinceId)，列表按 create_time ASC, id ASC 排序。ReviewWindow 只取展示页末行。ReviewCursor 同次落盘和清除两列。ReviewRepository、LocalRepository、Dtos、ReviewViewModel 透传边界，确认只写已展示批次。
- [x] 4. 运行 :core:data:testDebugUnitTest --tests '*Review*' --tests '*BlockedRowsSql*' :app:testDebugUnitTest --tests '*Review*'，确认多次读回边界与剩余条数一致。结合电脑单测回归并执行 git diff --check。

### Task 3: 电视单片清退（报告 01）

沿用任务 2 的目录。在界面和数据层同时限制写入，保留开机历史清理规则。

- [x] 1. ReviewViewModelTest 调用 vm.purge(suspect) 后断言 coVerify(exactly = 0) { repo.purgeReviewed(any()) }。在内存里按 ReviewRepository 实际调用执行 WatchProgressDao 的删除语句，清退 1 后断言剩余 [2, 3]。运行 :app:testDebugUnitTest --tests '*ReviewViewModelTest' 复现未经确认的写入。
- [x] 2. ReviewViewModel 将首次点击变为只读请求，取消、重载及换卡废弃旧确认。ReviewScreen 用 Dialog 展示本片、年份、仅本机的影响和进度数，取消默认聚焦，长按不提交。VideoDao、VideoDaoRows、Dtos 携带本片进度数，LocalRepository 与 ReviewRepository 只处理已确认的待查影片。WatchProgressDao 单独提供以 video_id 为条件的删除方法，受影响行数不符时事务回滚。
- [x] 3. 运行 Task 2 的联合用例，补充 *DaosMod1Guard*、*BlockedPartition*、*LocalRepositorySplitGuard*，验证确认只写一次、取消零写、SQL 保留无关进度。真机验收独立记录。
