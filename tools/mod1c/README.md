# MOD-1C 模型管线（ELECTRA-small → ONNX INT8）

本目录是 MOD-1C 的 Python 侧训练管线源码。目标：用两份 xlsx 简介语料训练 ELECTRA-small 二分类模型，
导出 ONNX、动态量化为 INT8（≤ 13 MB），产出随包资产与 Kotlin 侧一致性夹具。

- 设计：`docs/superpowers/specs/2026-10-29-mod1c-onnx-electra-design.md`
- 实施计划：`docs/superpowers/plans/2026-10-29-mod1c-model-pipeline.md`
- 数据源（**只读，任何脚本都不得写回**）：`D:/Users/Desktop/zhengmian.xlsx`、`D:/Users/Desktop/fumian.xlsx`

## 0. 环境（一次性）

```bash
# 用户级 Miniconda，Python 3.11；不改系统 PATH
"$USERPROFILE/miniconda3/Scripts/conda.exe" create -y -n mod1c -c conda-forge --override-channels python=3.11
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" -m pip install -r tools/mod1c/requirements.txt
```

下文命令默认在**仓库根**执行；Python 一律用
`"$USERPROFILE/miniconda3/envs/mod1c/python.exe"`。

## 数据口径（实测）

| 表 | 行数 | 有简介 | 唯一文本 | 冗余行 |
|---|---:|---:|---:|---:|
| `zhengmian`（正） | 1404 | 1404 | 1404 | 0 |
| `fumian`（负） | 1562 | 1562 | 1545 | 17（15 组） |

正负两类之间无重复文本。**训练与切分只认清洗后的唯一文本**；三个数（总数 / 非空 / 唯一）必须分开看，
混成一个会让后续每一处分母错位。

## 四步命令

### 1. prep：复核清单 → 语料装配与分层切分

```bash
# 1a. 生成人工复核清单（脚本只产清单，裁决权在用户）
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" tools/mod1c/prep.py --review-list

# 1b. 用户逐条填 label_review.tsv 的 verdict / reason 后，装配语料并 8:1:1 分层切分
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" tools/mod1c/prep.py --assemble
```

产物：`C:/tmp/mod1c/label_review.tsv`、`C:/tmp/mod1c/corpus.tsv`（`id\tlabel\ttext`）、
`C:/tmp/mod1c/split.json`（`train` / `val` / `test` + 剔除与去重计数）。

### 2. train：训练（早停）与测试集一次性评测

```bash
# 2a. 训练（早停，最佳 checkpoint 落盘）
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" tools/mod1c/train.py

# 2b. 测试集评测——全流程只允许跑这一次（见下节）
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" tools/mod1c/evaluate.py
```

产物：`C:/tmp/mod1c/ckpt/best/`（`config.json`、权重、`vocab.txt`、`tokenizer_config.json`）、
`C:/tmp/mod1c/train_report.md`、`C:/tmp/mod1c/test_pred.tsv`、`C:/tmp/mod1c/eval_report.md`。

### 3. export + quantize：ONNX 导出与 INT8 量化

```bash
# 3a. 导出 fp32 ONNX（opset 17，全动态轴）并做 fp32 对齐
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" tools/mod1c/export_onnx.py

# 3b. INT8 动态量化 + 三条门槛（体积 / |Δ| / 三态变化）
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" tools/mod1c/quantize.py
```

产物：`C:/tmp/mod1c/model_fp32.onnx`、`C:/tmp/mod1c/fp32_alignment.txt`、
`C:/tmp/mod1c/model_int8.onnx`、`C:/tmp/mod1c/quant_report.md`。
量化回归**复用** `test_pred.tsv` 里的 fp32 分值，不重新推理、不重训。

### 4. fixture：随包资产与一致性夹具

```bash
mkdir -p app/src/main/assets/mod1
cp C:/tmp/mod1c/model_int8.onnx app/src/main/assets/mod1/model_int8.onnx
cp C:/tmp/mod1c/ckpt/best/vocab.txt app/src/main/assets/mod1/vocab.txt
mkdir -p docs/superpowers/specs/evidence/2026-10-29-mod1c
cp C:/tmp/mod1c/ckpt/best/tokenizer_config.json docs/superpowers/specs/evidence/2026-10-29-mod1c/tokenizer_config.json

"$USERPROFILE/miniconda3/envs/mod1c/python.exe" tools/mod1c/make_parity_fixture.py
```

产物：`app/src/main/assets/mod1/model_int8.onnx`、`app/src/main/assets/mod1/vocab.txt`、
`app/src/test/resources/mod1/parity.tsv`（表头 + 50 条，列 `raw\tclean\tchars\tinput_ids\tfit`）。

## 产物落点

| 落点 | 内容 | 是否入库 |
|---|---|---|
| `C:/tmp/mod1c/` | 复核清单、语料、切分、checkpoint、报告、中间 ONNX | 否（临时工作目录） |
| `tools/mod1c/` | 管线源码与本文档、`requirements.txt` | 是 |
| `app/src/main/assets/mod1/` | `model_int8.onnx`、`vocab.txt`（随包资产） | 是 |
| `app/src/test/resources/mod1/` | `parity.tsv`（Kotlin 一致性夹具） | 是 |
| `docs/superpowers/specs/evidence/2026-10-29-mod1c/` | `train_report.md`、`eval_report.md`、`quant_report.md`、`artifact_manifest.txt`、`tokenizer_config.json`、`label_review.tsv` | 是 |

### `C:/tmp/mod1c` 可随时删

`C:/tmp/mod1c/` 只放可重算的中间件与产物，**任何时候都可以整个删掉**。删掉后按上面四步重跑即可重建；
唯一不可重建的是 `label_review.tsv` 里人手填写的 `verdict` / `reason`，需要先把它拷到
`docs/superpowers/specs/evidence/2026-10-29-mod1c/` 留档。

## 硬规矩

1. **测试集只跑一次。** `evaluate.py` 在 Task A5 跑且仅跑一次；结果不理想时按 spec §8.2 由用户决定
   重训或改超参，**不许换测试集、不许重跑取好看的那次、不许调阈值**。A7 量化回归只读
   `test_pred.tsv`，不重新推理 fp32。
2. **数据源只读。** 不写回 `D:/Users/Desktop/*.xlsx`。
3. **生成件不许手改。** `corpus.tsv`、`split.json`、`train_report.md`、`eval_report.md`、
   `quant_report.md` 等全部由脚本写出；`label_review.tsv` 是唯一的人手裁决账本（只填两列）。
4. **阈值写死。** `0.85` / `0.25` 是评分侧常量，不参与训练搜索。
