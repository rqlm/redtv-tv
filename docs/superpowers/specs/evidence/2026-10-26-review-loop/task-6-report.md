# Task 6 报告：重训 + 回测 + 回退

- 取证时间：2026-10-27 10:57 +0800
- 基线：`HEAD=6b8486d`（Task 5 提交），工作区含 Task 6 未提交改动
- 机器：SKY-20260617TYO / Windows 10.0.19044 / JDK17 / Gradle 8.7（`--offline`）
- 范围：按 `docs/superpowers/plans/2026-10-26-mod1-review-loop.md` Task 6 执行；**未 push、未打版、未装机**

## 1. 改动面

新增：

| 文件 | 行数 |
|---|---|
| `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/Retrain.kt` | 524 |
| `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/RetrainTest.kt` | 602 |

修改（`git diff --stat`）：

| 文件 | 改动 |
|---|---|
| `TrainMain.kt` | `PATH_REPORT` 由 `private` 改 `internal`（与 `Retrain` 共用同一路径真相） |
| `ReviewSession.kt` | `Panel.retrainReady`（四条前置，不含回测绿）+ 批次快照 |
| `ReviewPage.kt` | 面板尾部「重训 + 回测」表单（未 ready 时禁用而非消失） |
| `ReviewServer.kt` | `public` → `internal class`；`/retrain` 服务端二次校验 `retrain == null` / `!retrainReady` |
| `ReviewMain.kt` | 接线历史表读 `gateGreenNow`、独立 `gradle-cache`、`Retrain.Session`、按钮回调 |
| `ReviewSessionTest.kt` | +2 条（24 条） |
| `ReviewPageTest.kt` | +2 条（15 条） |

合计 7 文件 `+120 / -7`。

## 2. 验证读数（还原态）

| 套件 | tests | failures | errors | XML 数 | 备注 |
|---|---|---|---|---|---|
| `RetrainTest`（聚焦） | 34 | 0 | 0 | 1 | 26 条纯读数/格式/对照 + 8 条会话流程 |
| `ReviewSessionTest`（聚焦） | 24 | 0 | 0 | 1 | 含新增 2 条 |
| `ReviewPageTest`（聚焦） | 15 | 0 | 0 | 1 | 含新增 2 条 |
| `:tools:trainer:test`（全模块） | 239 | 0 | 0 | 20 | 228 → 239（+11） |
| `:app:testReleaseUnitTest`（全模块） | 858 | 0 | 0 | 96 | `--rerun-tasks`，96 个 XML 全部 3 分钟内新写 |

命令：

```bash
bash ./gradlew --offline --no-daemon --console=plain --rerun-tasks :tools:trainer:test
bash ./gradlew --offline --no-daemon --console=plain --rerun-tasks :app:testReleaseUnitTest
```

读数只认 XML 的 `tests=` / `failures=` / `errors=`，不认控制台摘要。

## 3. 变异取证（15 条，每条改完立即还原并核 md5）

还原基线：

- `Retrain.kt` = `61af96f633706878a85e9200808d602e`
- `ReviewSession.kt` = `f292f437bcc451e8ed64cf0cdd947f69`

每条执行前 `rm -rf tools/trainer/build/test-results`，并加 `--rerun-tasks`，避免旧失败 XML 冒充证据。

| # | 变异 | 实测 RED | 点名的用例 |
|---|---|---|---|
| M1 | `needsRollback` → `!gatePassed` | 2 | `回退只看磁盘有没有被改写`、`train 一个字节都没写时不回退也不写历史` |
| M2 | 退出码非零直接 `return` | 1 | `退出码非零但磁盘被改写仍然按磁盘回退` |
| M3 | 回退循环跳过 `PATH_REPORT` | 4 | `出包门红则三件工件与训练前逐一相等`、`退出码非零但磁盘被改写仍然按磁盘回退`、`吸收闸红时还原并且未吸收条目进红条`、`读数解析失败按门槛失败处理并回退` |
| M4 | 被回退的那次也追加历史行（插入式） | 2 | `出包门红则三件工件与训练前逐一相等`、`读数解析失败按门槛失败处理并回退` |
| M5 | `gateGreen` 去掉 `row[1] == currentModelMd5` | 1 | `末行 md5 必须等于盘上模型，未吸收必须为 0` |
| M6 | `gateGreen` 去掉 `row[8] == "0"` | 1 | 同上（后半断言） |
| M7 | `holdoutRows` 改全文扫（不框 §4） | 1（补用例后） | `留出集只认 §4，前面的三格阈值表不算` |
| M8 | `layerCount` 取第 4 格 | 7 | `教材三档从报告 §1 取，stdout 只给合计`、`出包门红则三件工件与训练前逐一相等`、`stdout 与报告对不上时点名是哪一项`、`第二次成功只往历史表追加一行`、`备份目录名不带冒号且三件旧工件与两份日志都在`、`吸收闸红时还原并且未吸收条目进红条`、`四道门槛全绿时新工件留下且历史多一行` |
| M9 | `parseTrainStdout` 缺字段回 0 | 2 | `stdout 少 features 就停住并且点名是哪个字段`、`读数解析失败按门槛失败处理并回退` |
| M10 | `appendHistory` 去掉表头校验 | 1 | `表头对不上就拒绝追加` |
| M11 | `command` 去掉 `--no-daemon` | 1 | `命令两平台都带 offline no-daemon plain 与独立缓存目录` |
| M12 | `stampToDir` 不替换冒号 | 9 | 点名两条：`时间戳里的冒号不能带进目录名`、`备份目录名不带冒号且三件旧工件与两份日志都在`；另 7 条会话用例连带红（见 §4） |
| M13 | `compare` 把 `purged` 混进 `leftByModel` | 1 | `因本轮清退出队的不算模型功劳` |
| M14 | `Panel.retrainReady` 末尾 `&& gateGreen` | 1 | `重训前置不收最近一次回测绿` |
| M15 | `retrainReady` 只看 `queueLeft == 0` | 1 | `还有未裁卡片或欠账就不能重训` |

15 条全部变红，还原后两文件 md5 均回到基线；随后 trainer 全模块复跑 **239 / 0 / 0**。

## 4. 偏差与缺口登记

1. **M4 必须用插入式变异**：把 `if (passed)` 的条件反过来会触发块内多处 `!!` 的 NPE，失败信息不是断言失败，属于假血样。实际做法是在回退块后插入一次历史追加，两条 `assertFalse(history.exists())` 如实变红。
2. **M7 起初无牙**：原夹具的 §1 表是 4 列、会被三格过滤掉，去掉 §4 框后 34 条仍全绿。补了一条 `留出集只认 §4，前面的三格阈值表不算`（在 §4 前放一张三格 §2 表），变异下才变红；`RetrainTest` 因此由 33 条变 34 条。
3. **M12 红 9 条比点名范围宽**：Windows 上目录名带冒号时 `mkdirs()` 直接失败，备份目录建不出来，所有走会话流程的用例连带红。变异仍然有效（点名两条在内），但失败面不是单点。
4. **门槛①②③④ 的执行顺序无用例**：`FakeGradle` 下两种顺序都能全绿，顺序只靠 `gate == Gate.NONE` 守卫串联。本轮登记为缺口，不假装已被 M13 覆盖；要补需再加「吸收闸红时出包门不得被调用」的断言。
5. **`ReviewServerTest` 不存在**：计划 Step 5 的聚焦命令含该 filter，Gradle 无匹配仍成功；HTTP 层测试实际在 `RequestGuardTest`。
6. **`ReviewServer` 只能是 `internal`**：构造参数含 `internal Retrain.Result`，`public` 会编译报 `'public' function exposes its 'internal' parameter type`。已 grep 确认仅 trainer 模块三处引用。
7. **超时强杀本轮不做**：登记 `REVLOOP-GAP-TIMEOUT`，随 Task 8 设备全流程冒烟一并取证。

## 5. 一次性实测（Step 7）

### 5.1 锁不互抢

- 外层：`bash ./gradlew --offline --no-daemon --console=plain --rerun-tasks :tools:trainer:test` → **BUILD SUCCESSFUL in 24s**（4 tasks executed）。
- 嵌套：另起 `bash ./gradlew --offline --no-daemon --console=plain --project-cache-dir /tmp/redtv-nested-cache :tools:trainer:compileKotlin` → **BUILD SUCCESSFUL in 13s**（`real 0m13.594s`，`compileKotlin FROM-CACHE`）。
- 两构建重叠约 13 秒；外层日志与嵌套输出均无 `Could not get lock` 字样。
- 结论：`--project-cache-dir` 指到仓库外这条口径有效，嵌套重训不会与主构建抢锁。临时缓存目录已删除。

### 5.2 超时强杀

本轮不做，登记 `REVLOOP-GAP-TIMEOUT`（要点一个真构建等 10 分钟，且只有接设备的全流程才有意义）。

### 5.3 `--no-daemon` 冷启动代价（运维成本）

同一 `help` 任务实测：

| 模式 | 耗时 |
|---|---|
| daemon 热启动 | `real 0m1.263s` |
| `--no-daemon` | `real 0m8.753s` |

即每次重训多付约 **7.5 秒 JVM 冷启动**；换来的是构建进程可被超时真正杀掉，且不与主构建抢锁。实验起出的 daemon 已 `--stop`。

## 6. 结论

Task 6 的功能与判据全部落地：`RetrainTest` 34 条（纯读数 26 + 流程 8）、`ReviewSessionTest` 24 条（+2）、`ReviewPageTest` 15 条（+2）；trainer 全模块 239 / 0 / 0，app release 全模块 858 / 0 / 0；15 条变异逐条点名变红并全部还原。两处流程性结论（锁不互抢、`--no-daemon` 约 +7.5s）已实测；超时强杀与门槛顺序两条缺口已登记，留给 Task 8。
