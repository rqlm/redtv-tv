# MOD-1C 人工裁决与候选语料 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在不重训或改动真实内容的前提下，核对裁决与主模型语料，隔离备选样本，拆分桌面回测口径。
**Architecture:** 只读 Python 核对器比较台账、两个 SQLite 快照与已清洗历史语料。显式候选命令只在新目录构建可追溯的切分。桌面复用当前会话判断结果单独统计，不增加推理或入队条件。
**Tech Stack:** Python 3.11、unittest、SQLite、Kotlin/JVM、Gradle 8.7、JDK 17。
**Spec:** 工作区根目录 HANDOFF.md 2026-12-29 已批准方案第 1、4、5 节，核对依据为 .scratch/mod1-eval-20261229/复算记录.md。

## Global Constraints

只改训练工具和相关文档。保留五类用户裁决、三态、证据缺口与原四门，不动电视功能、UI、片库、台账、资产或已有生成件。不发版、不推送、不接触设备、不运行真实重训。旧集不能充当新独立测试。独立集严格正确率 ≥98%，确认红色误杀 0，疑难非红误放率 ≤5%，同批实际人工复核量下降 ≥50%，模型 ≤13 MiB，端侧单次耗时和峰值内存各增幅 ≤10%。本轮只用合成样本做开发验证，历史数据只读核对。

### Task 1: 只读冲突核对

**Files:** 新建 tools/mod1c/review_audit.py、tools/mod1c/test_review_audit.py。
**Interfaces:** audit 返回每行裁决对应的身份、核对状态、清洗文本与匹配语料 ID，供任务 2 消费。

- [ ] 合成台账、双库和旧语料，测试 `assertEqual([(8, 3, "train")], ...)` 等精确位置，覆盖异年、ID 复用、单库、全文不一致、缺失、短文本和五类裁决。先运行 `python -B -m unittest discover -s tools/mod1c -p test_review_audit.py` 确认失败。
- [ ] 只读打开快照，包含墓碑。用 `corpus_cell(clean("", raw, MOD1_MAX_CHARS, False)[0])` 对齐历史落盘文本。按 ID、题名、年份与双库全文校验，前 24 字「同」不单独采信。输出定位不泄露简介或备注。
- [ ] 同命令转绿后只读核对历史冲突，逐行比较 conflicts.csv 的行号、语料 ID、原分组与主组 11 / 待核 5。

### Task 2: 候选数据和独立评测

**Files:** tools/mod1c/candidates.py、test_candidates.py、train.py、evaluate.py、README.md，必要时使用独立的候选评估模块。
**Interfaces:** 任务 1 的审核记录和历史语料、冻结台账、历史作品索引作为输入。只输出兼容现有 `corpus.tsv`、`split.json` 的新目录及来源元数据。

- [ ] 测试 `assertFalse(train_works & test_works)`、传递分组、同文不同标、不同裁决、已见样本、困难负例与目录防覆盖，先运行 `python -B -m unittest discover -s tools/mod1c -p test_candidates.py` 观察失败。
- [ ] 只接入核实的 keep / notred。其他三类不转负例，身份不明的冲突隔离。历史语料缺作品映射时拒绝伪造独立性。按作品与相同清洗文本的连通分组切分，已见作品或文本不进独立集。保留来源供分组评测，训练只取 train、val。
- [ ] 显式候选目录接训练和评估，测试三态严格正确、误杀、独立疑难负例误放与空分母，旧结果不冒充新成绩。用 `python -B -m unittest discover -s tools/mod1c -p 'test*.py'` 验证，记录命令和真实运行前置条件。
- [ ] 冻结片库中的已见作品、改名同文和其他历史轮次也要排除。用 `test_seen` 用例验证，失败须在写目录前。桌面新行的比对字段固定为「未比」，只接受用户逐条确认身份的指纹，指纹失效、缺库或原文不一致均拒绝，保留台账为唯一裁决来源。
- [ ] 2026-12-29 追加要求「没有训练数据就自己去网上找」。串行收集可溯源、许可清晰的中文影视剧情，在仓库外按作品、清洗文本与历史记录核对，分开已见、待核与缺失，保留原文链接和改编说明。不自动裁决、不用片单直接定标签。

### Task 3: 桌面回测分别报告词表与实际主模型

**Files:** 仅 tools/trainer/src 下的 Kotlin 与对应单测，优先复用 ReviewSession、ReviewMain、Retrain、Mod1Scoring。可新增专用报告类和单测。
**Interfaces:** 复用当前会话打分、来源、证据、裁决和队列。统计接到桌面回测结果页，明确原四门只覆盖旧训练路径。不要新增设备访问、真实重训、应用侧变更或写报告生成件。

- [ ] 合成样本先写测试。用 `bash ./gradlew --offline :tools:trainer:test --tests "*Backtest*"` 或相应类名观察失败。检查长简介主模型与题名回退分开，来源统计、阈值边界、缺模型、证据缺口高分仍入队及只统计不改队列。如 `assertEquals(1, group.pending)`，错判只拿 keep / notred 作红色 / 非红色依据，red-reject、form-reject、wrong-work 不转非红。
- [ ] 在回测结果页分别标明当前随包 ONNX 及其词表身份、旧 filter_model 版本和本轮训练范围。无法加载时明确回退，四门绿不得写成主模型通过。按实际通道与来源列误放、误杀、待确认及复核量。区分模型待确认、按实际队列条件需复核、实际人工处理（如仅有批次去重裁决要明示单位），区分本轮批次与历史，不捏造节省比例。使用已有会话数据，避免对整库重复推理。高分冲突仅在报告中提示优先核查，不扩队或更动入队/排序规则。动态文本转义。原门禁、回退、历史与证据缺口保持。
- [ ] 跑 `bash ./gradlew --offline :tools:trainer:test`，只用 Gradle 8.7/JDK17。测试必须为离线合成，不跑 review、train，不改生成件。自查 diff 后只提交本任务 Kotlin 文件。

### Task 4: 集成验证与交接

- [ ] 对照三份 CSV 与诊断记录，核对工具范围、保护文件、独立测试隔离及版本口径，运行 git diff --check。
- [ ] 跑 Python 全套与六模块离线单测。仅有合规设备和真实训练源并完成 MOD-1 人工闭环后，才可独立量化、校验分词与端侧开销。真实门槛没有证据就保留未验收。
