# Task 7 报告：流程固化 + 生成件互校 + 边界守卫

- 取证时间：2026-10-27 11:31 +0800
- 基线：`HEAD=4c8025b`（Task 6 提交），工作区含 Task 7 未提交改动
- 机器：SKY-20260617TYO / Windows 10.0.19044 / JDK17 / Gradle 8.7（`--offline`）
- 范围：按 `docs/superpowers/plans/2026-10-26-mod1-review-loop.md` Task 7 执行；**未 push、未打版、未装机**

## 1. 改动面

新增：

| 文件 | 行数 |
|---|---|
| `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ProcessFlow.kt` | 72 |
| `tools/trainer/src/main/kotlin/com/redtv/tv/trainer/GeneratedHygiene.kt` | 231 |
| `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ProcessFlowTest.kt` | 79 |
| `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/GeneratedHygieneTest.kt` | 190 |
| `tools/trainer/src/test/kotlin/com/redtv/tv/trainer/ToolBoundaryTest.kt` | 50 |

修改（`git diff --stat`，合计 `+50 / -0`）：

| 文件 | 改动 |
|---|---|
| `ReviewMain.kt` | `--hygiene` 早退分支（preflight 之前 return）+ 开工前 hygiene/ProcessFlow 硬门 |
| `ReviewPageTest.kt` | +1 条（16 条） |
| `ReviewSessionTest.kt` | +1 条（25 条） |

**仓库外改动**：工作区根 `C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/agents.md` 末尾追加了 MOD-1 流程节（spec §12.1 逐字）。
该文件**不在 git 仓库内**（仓库根是 `redtv-tv/`），所以它不在本任务的提交面，也不能被 `git add`。
清洁检出时 `ProcessFlow.checkReal` 返回 `null`（没校验 ≠ 校验通过），这条语义由 `清洁检出没有 agents 指令文件时报 null 而不是空清单` 钉住。
缺口 **`REVLOOP-GAP-AGENTS`**：流程节只存在于本机工作区根的 `agents.md`，换机/清洁检出后这层校验会静默跳过（有提示行，不拦开工）。

## 2. 验证读数（还原态）

| 套件 | tests | failures | errors | 备注 |
|---|---|---|---|---|
| `ProcessFlowTest`（聚焦） | 5 | 0 | 0 | 本任务新增 |
| `GeneratedHygieneTest`（聚焦） | 16 | 0 | 0 | 本任务新增（计划写 15，实为 16） |
| `ToolBoundaryTest`（聚焦） | 3 | 0 | 0 | 本任务新增 |
| `ReviewPageTest`（聚焦） | 16 | 0 | 0 | 含新增 1 条 |
| `ReviewSessionTest`（聚焦） | 25 | 0 | 0 | 含新增 1 条 |
| `:tools:trainer:test`（全模块） | 265 | 0 | 0 | 23 个 XML，本轮最终态复跑 |
| `:app:testReleaseUnitTest`（全模块） | 858 | 0 | 0 | 96 个 XML（Step 6 读数；本任务未动 app 代码） |

读数只认 XML 的 `tests=` / `skipped=` / `failures=` / `errors=`。每次变异跑前都 `rm -rf tools/trainer/build/test-results` 并加 `--no-build-cache`，
避免 UP-TO-DATE / FROM-CACHE 的假绿与上一轮失败 XML 冒充证据。

## 3. 卫生模式实跑（Step 6 第 4、5 条）

| 场景 | 输出 | 退出码 |
|---|---|---|
| 还原态 | `hygiene: OK`（且输出里 `adb` 命中 0 次） | `rc=0` |
| 人为造脏（报告 §7 的 md5 改一个字符） | `hygiene: FAIL（致命 1 条，提示 0 条）` | `rc=1` |
| 立刻 `cp` 回来后 | `md5sum` 等于 `9c2b178b06425d4f10a924eb8eeae58e`，再跑回 `hygiene: OK` | `rc=0` |

命令：

```bash
bash ./gradlew --offline --no-build-cache -q :tools:trainer:review --args="--hygiene"
```

`adb` 命中 0 次证明 `--hygiene` 在 preflight 之前就 `return` 了，不会碰设备。
造脏与还原都在工作树内的既有文件上做，结束后 `git status --porcelain` 只余本任务自己的改动。

### 3.1 真实 `agents.md` 过校验（不当「写了就算」）

`review` 任务的 `workingDir = rootDir`（仓库根），`ProcessFlow.checkReal` 取它的上一级，即工作区根的 `agents.md`。
用已编译的类直接调该入口（jshell，无新增文件）：

| 传参 | 结果 |
|---|---|
| 工作区根（少一层，模拟清洁检出的相邻目录） | `null` —— 没文件时如实回 null，不冒充「合规」 |
| 仓库根 `…/2026-09-19/ae672c2c/redtv-tv` | `RESULT_COUNT=0` —— 16 条要求句全部按顺序命中，**开工不会被误拦** |

这同时把 G2 的语义在真实目录上验了一遍：`null`（没校验）与 `0`（校验通过）是两种结果，不会混。

## 4. 变异取证（G1–G12，每条改完立即还原并核 md5）

还原基线：

- `ProcessFlow.kt` = `1bc5f3cbc7035c68b039729a6972d287`
- `GeneratedHygiene.kt` = `d18e615eb62784782e36859335402f9e`
- `ReviewSession.kt` = `f292f437bcc451e8ed64cf0cdd947f69`
- `Retrain.kt` = `61af96f633706878a85e9200808d602e`

| # | 变异 | 实测 RED | 点名的用例 |
|---|---|---|---|
| G1 | `ProcessFlow.check` 用全文 `indexOf(s)` | 5 条中 1 条 | `同名短语提前出现不算数必须按顺序往后找` |
| G2 | `checkReal` 文件不存在时回 `emptyList()` | 点名用例红 | `清洁检出没有 agents 指令文件时报 null 而不是空清单` |
| G3 | REQUIRED 删掉「存疑 0、未裁 0、清退欠账 0、最近一次回测绿」那句 | 断言 `expected:<1> but was:<0>` | `少了收工四件那句就点名它` |
| G4 | 教材过期的 finding 也传 `true` | 16 条中 1 条 | `教材落后于裁决只报过期不报手改也不拦开工` |
| G5 | `corpusFresh == null` 时当「相等」放过 | 点名叫 | `教材重算不出来时不许冒充成过期` |
| G6 | 报告 md5 不符只 `println` 不进 `out` | 点名叫 | `报告 md5 与盘上模型不符就是致命` |
| G7 | 模型解析失败后继续跑后面的比较 | 点名叫 | `模型解析不了就停而不是继续吐一串假问题` |
| G8 | `ledgerProblems` 的 `!= LEDGER_COLUMNS` 改成 `<` | 见 §5 第 1 条：原用例无牙；强化用例后点名叫 | `台账多一个制表符按行号点名` |
| G9 | `layerRows` 的 `.count { 第 1 列 == layer }` 改成 `.count()` | 9 条同红 | `自洽的五件一个问题也没有`（在多红之内） |
| G10 | `gateGreen` 那条 finding 的条件体清空 | 16 条中 1 条 | `历史表末行 md5 与盘上模型不符就是手改` |
| G11 | `ReviewSession.panel()` 的 `clear` 去掉 `&& gateGreen` | 25 条中 3 条 | `只有回测不绿时也不能收工`（另两条：`清零要四件同时为真`、`重训前置不收最近一次回测绿`） |
| G12 | `Retrain.GATE_TASKS` 里塞 `assembleRelease` | 3 条中 2 条 | `重训只调训练与出包门不许顺手出包或提交`（另：`trainer 主源码里没有 git 与设备安装的调用形状`） |

12 条全部看到点名用例变红，还原后四个文件 md5 均回到基线；随后 trainer 全模块复跑 **265 / 0 / 0**。

**G13（无牙登记）**：`ReviewMain` 的卫生检查改成只 `println` 不 `require`，没有任何自动化用例能抓到——
`ReviewMain.main` 的依赖不可注入，只能靠 §3 的一次性实跑（脏文件 → `rc=1`；还原 → `rc=0`）留证。
Task 8 的端到端冒烟会再撞一次这条口。**§3 不是常驻套件**，不写成「已通过」。

## 5. 偏差与缺口登记（同步回写计划「落地时对计划的修正」24–33）

1. **G8 原用例无牙**：原夹具把多出的一列插在行中间（`E\t1\t甲\t2020` → `…\tX`），9 列时 `c[5]` 由 `notred` 变成 `未比`，
   被 verdict 分支先抓住，于是 `c.size < LEDGER_COLUMNS` 也能让用例绿（假牙）。改为在行尾追加列
   （`2026-10-26T10:00` → `2026-10-26T10:00\tX`）后 verdict 位置不动，只有列数分支能抓到；`GeneratedHygieneTest` 因此仍是 16 条（用例数不变，选中了会响的测点）。
2. **G9 红面比点名宽**：`.count()` 让 9 条用例同时变红；点名那条在内，变异有效，但报告里写清失败面。
3. **G1 需要两段式断言才有牙**：只断言「缺句被点名」时，全文 `indexOf` 也能满足；实际用例同时钉住
   「同名短语提前出现不算数」（`REQUIRED` 逐条从上一条命中处往后找）。
4. **三源互校需要补 `fromModel != tb`**：只比 `filter_model.txt` 与台账还不够，教材报告的阈值也必须与模型一致，
   否则「模型换了、台账没重派生」会被放过。
5. **历史表 finding 的文案要含 `retrain_history`**：报告与台账可以同名不同物，点名到文件才可操作。
6. **G9 的实现变异用 `.count()`**（而不是「表头也算进去」的字面写法）：效果等价且改动最小。
7. **`ToolBoundaryTest` 取目录不能用 `trainerRepoFile`**：该辅助函数隐含 `isFile` 约束，取不到目录；
   扫描根目录要走 `trainerRepoRoot()`。
8. **测试条数与计划不一致**：`GeneratedHygieneTest` 实为 16 条（计划写 15）；`ReviewPageTest` 16 条、`ReviewSessionTest` 25 条（各 +1，与计划一致）。
9. **`ReviewSessionTest` 的夹具形态**是 `Harness(emptyList(), gateGreen = false)`，
   G11 的点名用例靠这个入口造「其余三件都真、只有回测不绿」的局面。
10. **`agents.md` 在仓库外**：见 §1 的 `REVLOOP-GAP-AGENTS`；提交流程不得把它列入 `git add`。

## 6. 结论

Task 7 落地：生成件互校（模型 / 台账 / 教材 / 历史 / 报告五源 + 逐行点名）、开工前硬门（`--hygiene` 早退 + `require`）、
`agents.md` 流程节的顺序化校验、trainer 主源码的边界守卫（不许 git / 不许装机 / 不许顺手出包）。
聚焦 5 / 16 / 3 / 16 / 25 全绿，trainer 全模块 265 / 0 / 0，app 全模块 858 / 0 / 0；
G1–G12 逐条点名变红并全部还原，G13 与 `REVLOOP-GAP-AGENTS`、`REVLOOP-GAP-TIMEOUT` 登记为缺口。
