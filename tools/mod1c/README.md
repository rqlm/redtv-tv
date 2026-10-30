# MOD-1C 模型管线（ELECTRA-small → ONNX INT8）

本目录是 MOD-1C 的 Python 侧训练管线源码。目标：用两份 xlsx 简介语料训练 ELECTRA-small 二分类模型，
导出 ONNX、动态量化为 INT8（≤ 13 MB），产出随包资产与 Kotlin 侧一致性夹具。

- 设计：`docs/superpowers/specs/2026-10-29-mod1c-onnx-electra-design.md`
- 实施计划：`docs/superpowers/plans/2026-10-29-mod1c-model-pipeline.md`
- 数据源（**只读，任何脚本都不得写回**）：`D:/Users/Desktop/zhengmian.xlsx`、`D:/Users/Desktop/fumian.xlsx`

## 当前状态（以计划 A 的落地进度为准）

`tools/mod1c/` 的 8 个 Python 脚本由 **A2–A8 逐步落地**，不是 A1 的产物。此刻目录里只有
`README.md` 与 `requirements.txt`；下文四步命令**在 A8 全部完成后才能完整跑通**，
中途执行会因脚本不存在而 `FileNotFoundError`，这不是环境问题。落地顺序：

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

> 前提：A2–A8 的脚本均已落地（见「当前状态」）。证据目录统一为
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
