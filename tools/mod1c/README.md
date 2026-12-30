# MOD-1C 模型管线（ELECTRA-small → ONNX INT8）

## 当前工作流（2026-12-29）

候选流程使用单个 ELECTRA-small 和 QDQ 静态 INT8 量化。只在新目录写入，任何步骤都不装机、不替换随包资产。旧 xlsx 缺失时可直接读取已冻结的历史语料。缺少作品映射时只能核对和准备样本，不能据此宣称测试集独立。

### 只读核对与离线测试

从仓库根目录使用 Git Bash。以下示例的数据库是旧快照，限诊断。SQLite 文件应已正常关闭，不能带未合并日志。保留所有旧文件。

```bash
py="$USERPROFILE/miniconda3/envs/mod1c/python.exe"
hist=C:/tmp/mod1c
labels=docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv
asset=app/src/main/assets/redtv.db
snap="$hist/q6/post-upgrade-20261031-0849.db"
web=../.scratch/mod1-web-20261229/candidates.tsv
uncertain=../.scratch/mod1-web-20261229/year_uncertain.tsv
"$py" -B -X utf8 tools/mod1c/review_audit.py --labels "$labels" --asset "$asset" --snapshot "$snap" --history "$hist"
"$py" -B -X utf8 tools/mod1c/web_pool.py --web "$web" --labels "$labels" --asset "$asset" --snapshot "$snap" --history "$hist" --archive "$hist/archive-round1" --out ../.scratch/new-screening
HF_HUB_OFFLINE=1 "$py" -B -X utf8 -m unittest discover -s tools/mod1c -p 'test*.py'
```

测试会在临时目录训练随机微型模型，验证导出、校准和不通过门槛时的退出码。不会读取真实训练源。词表按换行读取，不能用 `splitlines()` 拆开其中的 Unicode 分隔符。

核对含墓碑。按 ID、题名、年份匹配两库，要求原文完全一致、有裁决时间、有效字符至少 30。清洗采用 `common.clean` 截取 384 个 UTF-16 单元后再用 `prep.corpus_cell` 归一空白。已落盘语料只归一空白。输出按台账原始行号列 `matches`、`conflicts`、`text_sha256` 和可供人工核实的 `identity_checks`，不输出简介或备注。

满足上述条件的二分类裁决中，「同」按双库规则核实，仅「未比」可由用户逐条确认身份。「不同」「总表无」、未知或空白标记继续隔离，不提供身份指纹、选样文本指纹或网页关联凭据，旧版确认指纹也会被拒绝。

外部原表为 UTF-8 TSV，必需列为 `title year plot page_id revision_id source_url attribution license license_url changes`，列间用制表符。保留来源原表、许可、署名和改编记录。处理后的 `screened.tsv` 中 `clean` 是截断和清洗后的文本。分桶不产生标签。

| 分桶 | 含义 |
|---|---|
| linked | 题名与年份可与一条台账记录核对。须人工确认是否同一作品 |
| pending | 未在提供的索引里命中。可能有别名、年份差异或旧语料缺少题名 |
| seen | 已见作品或简介，或当前裁决不适用 |
| ambiguous / short | 同名同年、同文、多条台账或有效文字不足，隔离核查 |

### 冻结输入与一次性评估

真实训练按 MOD-1 先确认唯一合规设备、限定目标，用 `bash ./gradlew --offline :tools:trainer:review` 拉库、逐条人工裁决、双路清退、重训和回测。四门全绿且存疑、未裁和欠账全清，才可继续。桌面按钮仅重训旧词表。主模型的独立评测须另行完成。网页分类、片单与模型分数不能确定是否保留。

所有索引均为 UTF-8 TSV，表头按下列顺序，列间用制表符。SHA-256 用 UTF-8 文本计算，写 64 位小写十六进制。预先冻结和归档每一份输入，不能按评测结果筛选。

| 输入 | 字段和约束 |
|---|---|
| works.tsv | `id title year sha256` 覆盖该轮全部旧语料 ID，逐条核实作品和四位年份，指纹取归一空白后的旧文本 |
| 已见来源登记表 | 选样前冻结的台账至少一份，另登记全部已见片库、其他训练轮次、年份明确和年份待核的外部语料。每份材料各用一次对应的参数，由下方登记命令生成清单 |
| seen-web-uncertain | 年份存疑的外部原表，可重复传入。保留 year 列，允许年份留空，仍须填写来源、许可和剧情等必需字段 |
| cohorts.tsv | `id sha256 cohort`，ID 为片库编号，取核对输出对应行的 `text_sha256`。普通独立集用 test，疑难非红独立集用 hard-test，困难训练负例用 hard-train |
| 可选 checked.tsv | `line sha256` 仅填用户逐条确认过作品身份的台账行与 `identity_checks` 指纹。桌面新增记录写「未比」，不确认就隔离。改判、换行、正文变动后重核 |
| 可选 links.tsv | `page_id line sha256` 仅填用户核实的外部剧情与已核实台账作品的对应关系，取 linked 行的 `link_sha256`。不含裁决列，不能用于测试。未确认时省略整组 `--confirmed-plots` |

冻结台账和旧片库中的数字编号按数值比对。即使编号带前导零，或作品改名并更换简介，同编号仍只能用于开发。不同编号的同名异年翻拍可独立核对。

当前或冻结台账缺少有效年份时，按数字编号和原题名从两库查找简介。可定位的清洗文本只供排除，即使独立集里改了片名也会拦截。此类记录保持 `missing`，不签发身份、选样或网页关联指纹，不用于改标。

`--seen-web-uncertain` 整表只供排除。即使某行填了年份，也按归一题名跨年排除独立集，改名但清洗同文同样排除。若 `--confirmed-plots` 选中的网页与待核表同 page_id 或清洗同文，写目录前即停止，复制文件或摘行也不能导入。未选中的重合网页不影响其他合格训练项。

仅 `keep` 和 `notred` 参与二分类。另三类和身份存疑条目不转负例。先合并同作品或同文的传递关联，再整组分区。同作品同文的已核裁决可替代候选中的历史标签，其他未消解冲突会报错。保留原语料不变。验证集每类至少 16 条，校准只从验证集抽 32 条。测试集必须有正例和预先冻结的疑难非红，任何关联已见材料的测试项都会中止生成。

### 先登记，再核对

在选样前一次性登记历史资料，之后保留同一份登记表。下面用 $frozen 表示冻结目录，$hist 表示本轮旧语料目录。登记表随材料一起归档，每个可重复参数对应一份来源，缺少的类型记为 0。命令拒绝覆盖已有登记表。

~~~bash
"$py" -B -X utf8 tools/mod1c/source_registry.py register "$frozen/sources.json" \
  --seen-labels "$frozen/before.tsv" --seen-library "$snap" \
  --seen-web "$web" --seen-web-uncertain "$uncertain" \
  --prior-history "$hist/archive-round1" "$frozen/round1-works.tsv"

"$py" -B -X utf8 tools/mod1c/source_registry.py check "$frozen/sources.json"
~~~

核对清单列出每类份数以及每份来源的路径、行数和文件指纹。历史轮次同时核对语料、切分和作品索引。相同内容换名仍按重复处理。缺件、数量变化、源文件变动、剧情来源或许可字段不完整均返回 2。检查不会生成候选、选样、分配裁决或训练模型。

**登记范围需要人工核实。** 工具无从发现登记前就漏报的资料，也不能判断许可是否适用或两个条目是否同一作品。来源或权限不确定时先核实，年份存疑的网页只作排除。清单通过只代表已登记材料的检查结果。不要为消除报错而重建一份较小的清单。

### 从同一份登记表构建候选

仅在前置条件全部满足后执行。$candidate 为全新输出目录。没有额外身份或网页确认时省略对应参数。人工确认的网页须使用已登记的年份明确原表。

~~~bash
"$py" -B -X utf8 tools/mod1c/candidates.py --history "$hist" --works "$frozen/works.tsv" \
  --asset "$frozen/asset.db" --snapshot "$frozen/device.db" --labels "$frozen/labels.tsv" \
  --source-registry "$frozen/sources.json" \
  --cohorts "$frozen/cohorts.tsv" --confirmed-identities "$frozen/checked.tsv" \
  --confirmed-plots "$web" "$frozen/links.tsv" --out "$candidate" &&
HF_HUB_OFFLINE=1 "$py" -B -X utf8 tools/mod1c/candidate_run.py "$candidate" \
  --source-registry "$frozen/sources.json"
~~~

构建时核对清单并将登记表指纹写入切分清单。评测前先复核原件和登记表，缺件或变动会在创建 run 目录前停止。旧式逐份参数仍可单独构建核对材料，不能与登记表混用。没有登记依据的候选不具备独立评测资格。

构建生成 `corpus.tsv`、`split.json` 和校验文件。来源和原编号见 `sources`、`origins` 和 `web_plots`。训练仅使用 train、val。导出对齐用验证集，分词夹具从开发集抽取。独立集只供最后一次 FP32 与 INT8 对照。已有 `run/` 会拒绝重跑，切勿换目录重跑同一独立集选优。

`run/candidate_report.json`、`predictions.tsv`、`parity.tsv` 仅供候选验收。两模型各要求严格正确率 ≥98%、确认红色误杀 0、疑难非红误放率 ≤5%。待确认计入总分母。另查 INT8 ≤13 MiB、最大分数差 ≤0.02、三态翻转 0。退出码 0 表示这些离线检查通过，1 为未达标，2 为输入或前置条件错误。还需独立核对 Kotlin 分词、同批实际人工复核量下降 ≥50%、真实设备单次耗时和峰值内存增幅均 ≤10%，未通过不得替换随包资产。

## 2026-10 历史流程（仅作复现依据）

下文保存早期 xlsx、动态量化尝试及手工归档的记录。命令含固定输出路径，可能覆盖历史证据或资产，当前候选流程禁止运行。

- 设计：`docs/superpowers/specs/2026-10-29-mod1c-onnx-electra-design.md`
- 实施计划：`docs/superpowers/plans/2026-10-29-mod1c-model-pipeline.md`
- 数据源（**只读，任何脚本都不得写回**）：`D:/Users/Desktop/zhengmian.xlsx`、`D:/Users/Desktop/fumian.xlsx`

### 历史计划 A 的脚本

| 任务 | 新增文件 | 对应下文步骤 |
|---|---|---|
| A2 | `common.py`、`prep.py`（`--review-list`）、`test_common.py` | 第 1 步 1a |
| A3 | `prep.py`（`--assemble`） | 第 1 步 1b |
| A4 | `train.py` | 第 2 步 2a |
| A5 | `evaluate.py` | 第 2 步 2b |
| A6 | `export_onnx.py` | 第 3 步 3a |
| A7 | `quantize.py` | 第 3 步 3b |
| A8 | `make_parity_fixture.py`，随包资产、夹具与 `artifact_manifest.txt` | 第 4 步 |

## 0. 环境（一次性）

### 0a. 安装 Miniconda（用户级，**不改系统 PATH**）

安装器用 `/InstallationType=JustMe /RegisterPython=0`：只装到当前用户目录、不注册为系统 Python、
**不写系统 PATH**。下文一律用绝对路径调用 conda / python，不依赖 `conda activate`。

```bash
curl -L -o "$HOME/Downloads/Miniconda3-latest-Windows-x86_64.exe" \
  https://repo.anaconda.com/miniconda/Miniconda3-latest-Windows-x86_64.exe
"$HOME/Downloads/Miniconda3-latest-Windows-x86_64.exe" /InstallationType=JustMe /RegisterPython=0 /S /D=%USERPROFILE%\miniconda3
"$USERPROFILE/miniconda3/Scripts/conda.exe" --version
```

期望：打印 `conda 24.x` 或更高。若下载被网络挡住，只给这一条 `curl` 临时加本机代理
`-x http://127.0.0.1:7897`，不得改全局网络配置。`/D=` 必须是最后一个参数且不加引号。

- `curl` 报 `curl: (35) CRYPT_E_REVOCATION_OFFLINE` 时，给这一条加 `--ssl-no-revoke` 重试。
- Git Bash **不会**展开参数里的 `%USERPROFILE%`：`/D=` 那一步改用 PowerShell 执行
  `Start-Process -Wait -FilePath "$HOME\Downloads\Miniconda3-latest-Windows-x86_64.exe" -ArgumentList '/InstallationType=JustMe /RegisterPython=0 /S /D=C:\Users\<用户名>\miniconda3'`。
  `/D=` 仍是最后一个参数、不加引号。

### 0b. 建环境、装依赖并核对六个版本

```bash
"$USERPROFILE/miniconda3/Scripts/conda.exe" create -y -n mod1c python=3.11 -c conda-forge --override-channels
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" -m pip install -r tools/mod1c/requirements.txt
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" -c "import torch,transformers,onnx,onnxruntime,openpyxl,numpy;print('torch',torch.__version__);print('transformers',transformers.__version__);print('onnx',onnx.__version__);print('onnxruntime',onnxruntime.__version__);print('openpyxl',openpyxl.__version__);print('numpy',numpy.__version__)"
```

本机 conda 26.x 裸 `create` 会因 pkgs/main 等频道 ToS 未接受报 `CondaToSNonInteractiveError`，故用 conda-forge 单通道覆盖。

期望逐行与 `requirements.txt` 一致：`torch 2.2.2+cpu`、`transformers 4.44.2`、`onnx 1.16.2`、
`onnxruntime 1.20.0`、`openpyxl 3.1.5`、`numpy 1.26.4`（`+cpu` 是本机 CPU 轮子的本地版本后缀）。
判据：其余五项逐字相等、`torch` 前缀为 `2.2.2` 即通过；任一不符先停下报数，不要带着偏差继续。

下文命令默认在**仓库根**执行；Python 一律用
`"$USERPROFILE/miniconda3/envs/mod1c/python.exe"`。

## 数据口径（实测）与复核

| 表 | 行数 total | 有简介 non_empty_desc | 唯一文本 unique | 冗余行 dup_extra |
|---|---:|---:|---:|---:|
| `zhengmian`（正） | 1404 | 1404 | 1404 | 0 |
| `fumian`（负） | 1562 | 1562 | 1545 | 17（15 组） |

正负两类之间无重复文本。**训练与切分只认清洗后的唯一文本**；三个数（总数 / 非空 / 唯一）必须分开看，
混成一个会让后续每一处分母错位。

复核命令（只读；`total` 先按原始行数统计，**不要**先过滤空简介再拿过滤后的长度当 total，
否则 `total` 与 `non_empty_desc` 永远相等）：

```bash
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" - <<'PY'
from openpyxl import load_workbook

for name in ["zhengmian", "fumian"]:
    ws = load_workbook(rf"D:/Users/Desktop/{name}.xlsx", read_only=True, data_only=True).worksheets[0]
    rows = list(ws.iter_rows(values_only=True))
    total = len(rows)                                              # 全部数据行，先不过滤
    texts = [str(r[0]).strip() for r in rows
             if r and r[0] is not None and str(r[0]).strip()]      # 再单独统计非空
    print(name, "total=", total, "non_empty_desc=", len(texts),
          "unique=", len(set(texts)), "dup_extra=", len(texts) - len(set(texts)))
PY
```

实测基线（2026-10-29，两份表均无表头行）：

```
zhengmian total= 1404 non_empty_desc= 1404 unique= 1404 dup_extra= 0
fumian total= 1562 non_empty_desc= 1562 unique= 1545 dup_extra= 17
```

读数不符就**停下来报数**，不要自行改分母；`total` 差 1 时先看是否把表头行算了进去。

## 四步命令

> 历史记录。证据目录统一为
> `docs/superpowers/specs/evidence/2026-10-29-mod1c/`。

### 1. prep：复核清单 → 语料装配与分层切分

```bash
# 1a. 生成人工复核清单（A2；脚本只产清单，裁决权在用户）
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" tools/mod1c/prep.py --review-list

# 1b. 用户逐条填 label_review.tsv 的 verdict / reason 后（A2 Step 5），装配语料并 8:1:1 分层切分（A3）
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" tools/mod1c/prep.py --assemble

# 1c. 归档人工裁决账本（A2 Step 6）；verdict / reason 不可重建，必须入库
mkdir -p docs/superpowers/specs/evidence/2026-10-29-mod1c
cp C:/tmp/mod1c/label_review.tsv docs/superpowers/specs/evidence/2026-10-29-mod1c/label_review.tsv
```

产物：`C:/tmp/mod1c/label_review.tsv`、`C:/tmp/mod1c/corpus.tsv`（`id\tlabel\ttext`）、
`C:/tmp/mod1c/split.json`（`train` / `val` / `test` + 剔除与去重计数）；
证据目录新增 `label_review.tsv`。

### 2. train：训练（早停）与测试集一次性评测

```bash
# 2a. 训练（A4；早停，最佳 checkpoint 落盘）
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" tools/mod1c/train.py
# 训练报告拷入证据目录（A4 Step 5）
cp C:/tmp/mod1c/train_report.md docs/superpowers/specs/evidence/2026-10-29-mod1c/train_report.md

# 2b. 测试集评测（A5）——全流程只允许跑这一次（见「硬规矩」）
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" tools/mod1c/evaluate.py
# 评测报告拷入证据目录（A5 Step 3）
cp C:/tmp/mod1c/eval_report.md docs/superpowers/specs/evidence/2026-10-29-mod1c/eval_report.md
```

产物：`C:/tmp/mod1c/ckpt/best/`（`config.json`、权重、`vocab.txt`、`tokenizer_config.json`）、
`C:/tmp/mod1c/train_report.md`、`C:/tmp/mod1c/test_pred.tsv`、`C:/tmp/mod1c/eval_report.md`；
证据目录新增 `train_report.md`、`eval_report.md`。

### 3. export + quantize：ONNX 导出与 INT8 量化

```bash
# 3a. 导出 fp32 ONNX（A6；opset 17，全动态轴）并做 fp32 对齐
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" tools/mod1c/export_onnx.py

# 3b. INT8 动态量化 + 三条门槛（A7）
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" tools/mod1c/quantize.py
# 量化报告拷入证据目录（A7 Step 4）
cp C:/tmp/mod1c/quant_report.md docs/superpowers/specs/evidence/2026-10-29-mod1c/quant_report.md
```

产物：`C:/tmp/mod1c/model_fp32.onnx`、`C:/tmp/mod1c/fp32_alignment.txt`、
`C:/tmp/mod1c/model_int8.onnx`、`C:/tmp/mod1c/quant_report.md`；证据目录新增 `quant_report.md`。
量化回归**复用** `test_pred.tsv` 里的 fp32 分值，不重新推理、不重训。

### 4. fixture：随包资产、一致性夹具与产物清单

```bash
# 4a. 随包资产与分词器配置（A8 Step 1）
mkdir -p app/src/main/assets/mod1
cp C:/tmp/mod1c/model_int8.onnx app/src/main/assets/mod1/model_int8.onnx
cp C:/tmp/mod1c/ckpt/best/vocab.txt app/src/main/assets/mod1/vocab.txt
mkdir -p docs/superpowers/specs/evidence/2026-10-29-mod1c
cp C:/tmp/mod1c/ckpt/best/tokenizer_config.json docs/superpowers/specs/evidence/2026-10-29-mod1c/tokenizer_config.json

# 4b. 生成 50 条一致性夹具（A8 Step 1）
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" tools/mod1c/make_parity_fixture.py
```

产物：`app/src/main/assets/mod1/model_int8.onnx`、`app/src/main/assets/mod1/vocab.txt`、
`app/src/test/resources/mod1/parity.tsv`（表头 + 50 条，列 `raw\tclean\tchars\tinput_ids\tfit`）、
证据目录的 `tokenizer_config.json`。

#### 4c. 写 `artifact_manifest.txt`（A8 Step 3）

该文件**没有脚本生成**；由 A8 在上面命令全部跑完后，按实测值手工写入
`docs/superpowers/specs/evidence/2026-10-29-mod1c/artifact_manifest.txt`，数字一律实测、不许估。
它必须包含以下字段：

```
model_int8.onnx  <bytes>  <md5>
vocab.txt        <bytes>  <md5>  lines=<N>
parity.tsv       <lines>  <md5>
tokenizer        do_lower_case=<值> strip_accents=<值> tokenize_chinese_chars=<值>
base=hfl/chinese-electra-small-discriminator
opset=17  quant=dynamic QInt8 per-channel (MatMul,Gemm,Gather)
eval=<pos_pass>/<pos>  neg=<neg_pass>/<neg>  test=<N>
```

取数命令（A8 Step 1–2）：

```bash
md5sum app/src/main/assets/mod1/model_int8.onnx app/src/main/assets/mod1/vocab.txt app/src/test/resources/mod1/parity.tsv
wc -l app/src/main/assets/mod1/vocab.txt app/src/test/resources/mod1/parity.tsv
grep -E '"(do_lower_case|strip_accents|tokenize_chinese_chars)"' docs/superpowers/specs/evidence/2026-10-29-mod1c/tokenizer_config.json
```

`bytes` 用 `ls -l` / `stat` 读取；`eval=` / `neg=` / `test=` 取自 `eval_report.md`（A5），
`opset` / `quant` 取自 `quant_report.md`（A7）。

## 产物落点

| 落点 | 内容 | 是否入库 |
|---|---|---|
| `C:/tmp/mod1c/` | 复核清单、语料、切分、checkpoint、报告、中间 ONNX | 否（临时工作目录） |
| `tools/mod1c/` | 管线源码与本文档、`requirements.txt` | 是 |
| `app/src/main/assets/mod1/` | `model_int8.onnx`、`vocab.txt`（随包资产） | 是 |
| `app/src/test/resources/mod1/` | `parity.tsv`（Kotlin 一致性夹具） | 是 |
| `docs/superpowers/specs/evidence/2026-10-29-mod1c/` | 证据文件（明细见下表） | 是 |

证据目录内的每个文件都有对应的拷入/写入步骤，不能只写在表里：

| 证据文件 | 由哪一步落入 | 备注 |
|---|---|---|
| `label_review.tsv` | A2 Step 6（第 1 步 1c 的 `cp`） | 人工裁决账本，**不可重建** |
| `train_report.md` | A4 Step 5（第 2 步 2a 的 `cp`） | 训练实测输出 |
| `eval_report.md` | A5 Step 3（第 2 步 2b 的 `cp`） | 测试集唯一一次评测 |
| `quant_report.md` | A7 Step 4（第 3 步 3b 的 `cp`） | 量化三条门槛实测 |
| `tokenizer_config.json` | A8 Step 1（第 4 步 4a 的 `cp`） | 原样拷贝，供计划 B 核对分词器开关 |
| `artifact_manifest.txt` | A8 Step 3（第 4 步 4c 手工填写） | 无脚本生成，按实测值写 |

### `C:/tmp/mod1c` 的删除前提

`C:/tmp/mod1c/` 是临时工作目录：除了 `label_review.tsv` 的人工填写列、`test_pred.tsv` 与 `eval_report.md`，其余产物都可重算。
整个删掉后按上面第 1、2a、3a 步重跑可重建 `corpus.tsv`、`split.json`、checkpoint、`train_report.md`
与 `fp32_alignment.txt`（`label_review.tsv` 的**清单行**会由 `--review-list` 重新生成；**不要跑 2b**）。
3b 的 `quant_report.md` 需要 `test_pred.tsv` 存在才能重算（从不重跑 fp32 推理），故也没法从零重建；
`eval_report.md` 与 `test_pred.tsv` 一旦丢失不能重建。

但 `label_review.tsv` 的 `verdict` / `reason` 是**人工逐条裁决**，脚本无法重建；重跑只会得到空白列。
因此该文件**必须**在 A2 Step 6 归档到
`docs/superpowers/specs/evidence/2026-10-29-mod1c/label_review.tsv`（即第 1 步 1c 的 `cp`），
删 `C:/tmp/mod1c` 前先确认这份留档存在。

`test_pred.tsv` 同上：它是测试集唯一一次推理的输出，丢了**无法重跑恢复**（重跑违反硬规矩 1），
删 `C:/tmp/mod1c` 前必须先备份。

## 硬规矩

1. **测试集只跑一次。** `evaluate.py` 在 Task A5 跑且仅跑一次；结果不理想时按 spec §8.2 由用户决定
   重训或改超参，**不许换测试集、不许重跑取好看的那次、不许调阈值**。A7 量化回归只读
   `test_pred.tsv`，不重新推理 fp32。
2. **数据源只读。** 不写回 `D:/Users/Desktop/*.xlsx`。
3. **生成件不许手改。** `corpus.tsv`、`split.json`、`train_report.md`、`eval_report.md`、
   `quant_report.md` 等全部由脚本写出；`label_review.tsv` 是唯一的人手裁决账本（只填两列），
   `artifact_manifest.txt` 是唯一按实测值手工填写的证据文件。
4. **阈值写死。** `0.85` / `0.25` 是评分侧常量，不参与训练搜索。
