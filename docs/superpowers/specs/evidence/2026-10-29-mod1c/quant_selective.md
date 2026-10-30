# MOD-1C 选择性量化扫描（val 选参，test 未参与）

> 口径：正确率（严格）= 正样本判「符合」+ 负样本判「不符合」；待确认与相反态都算错。
> 阈值仍为 `FIT_LINE=0.85` / `REJECT_LINE=0.25`（`tools/mod1c/common.py`）。

- 基线 `model_int8.onnx`：13165692 B，val 正确率 256/268（95.52%），md5 `bacacde777fe7f0d422bd7da469750b4`
- 体积上限 13631488 B ⇒ 可用来「退回 fp32」的预算 465796 B（权重 int8→fp32 每元素多 3 B）
- val 参照：`model_fp32.onnx` 同批输出，正确率 260/268（97.01%）
- 校准集：val 内抽 32 条（与 A7b 同一规则）

## 候选与结果

| 候选 | 排除的算子 | 预估净增 | 实际体积 | 体积 | val 正确率 | val 三态变化 | val max\|Δ\| |
|---|---|---|---|---|---|---|---|
| 基线（A7b 产物，未排除） | — | — | 13165692 B | PASS | 256/268（95.52%） | 10 条 | 0.950049 |
| 离群最狠的 1 个张量 | `/electra/encoder/layer.2/intermediate/dense/MatMul` | +786432 B | 13944503 B | FAIL(体积) | — | — | — |
| 离群最狠的 3 个张量 | `/electra/encoder/layer.2/intermediate/dense/MatMul`<br>`/electra/encoder/layer.3/intermediate/dense/MatMul`<br>`/electra/encoder/layer.0/output/dense/MatMul` | +2359296 B | 15506146 B | FAIL(体积) | — | — | — |
| 按离群量级降序、预算内装得下的组合 | `/classifier/dense/Gemm`<br>`/electra/encoder/layer.5/attention/output/dense/MatMul`<br>`/classifier/out_proj/Gemm` | +394752 B | 13549898 B | PASS | 257/268（95.90%） | 9 条 | 0.950232 |

## 结论

体积达标的候选里表现最好的是 `按离群量级降序、预算内装得下的组合`：257/268（95.90%）、9 条三态变化、max|Δ|=0.950232；基线为 256/268（95.52%）、10 条、0.950049。

该候选没有在「正确率更高 / 三态变化更少 / max|Δ| 不更大」三项上同时支配基线——差别在 1–2 条 val 样本量级，且离群最狠的算子被体积预算挡在门外。按预设规则不换产物，**仍以基线 `model_int8.onnx` 为准**。
