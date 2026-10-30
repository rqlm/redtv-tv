# MOD-1C 量化配置扫描（val 选参，test 未参与）

- 校准集：`split.json["val"]` 内按「类别 × token 长度」等距抽 32 条（共 268 条 val）；分数参照为 `model_fp32.onnx` 在**同一批 val** 上的输出。
- 本脚本不读 `split.json["test"]`，也不读 `test_pred.tsv`；test 只在`quantize_qdq.py` 里评一次。

| 形态 | 体积 | 文件 md5 | val max\|Δ\| | val mean\|Δ\| | val 三态变化 |
|---|---|---|---|---|---|
| QDQ · 权重 per-channel · Percentile | 13165692 B | `bacacde777fe7f0d422bd7da469750b4` | 0.950049 | 0.021739 | 10 条 |
| QDQ · 权重 per-channel · Entropy | 13165664 B | `c9ba037bd7a70362905b86ea4c939ca2` | 0.964011 | 0.025626 | 10 条 |
| QOperator · 权重 per-channel · MinMax | 13094865 B | `bd4066aed675168124890e3ff1081c1d` | 0.960930 | 0.026222 | 8 条 |
| QDQ · 权重 per-tensor · MinMax | 13021420 B | `1046aa9eddcacffffe40d921448a08d8` | 0.920541 | 0.024947 | 10 条 |

## 激活离群量级（fp32 现测，不写死）

对 `model_fp32.onnx` 逐个 MatMul/Gemm 取激活输入（共 75 个张量），在 val 前 20 条上跑 fp32 推理后统计。per-tensor 8-bit 量化的步长就是 (max−min)/255，下面按最大值排序取前 5：

| 激活张量 | max | min | \|值\| 中位数 | \|值\| p99 | 步长(max−min)/255 | \|值\|>10 |
|---|---|---|---|---|---|---|
| `/electra/encoder/layer.2/attention/output/LayerNorm/LayerNormalization_output_0` | 95.12 | -6.55 | 0.44 | 3.41 | 0.399 | 381/1266944（3.0e-04） |
| `/electra/encoder/layer.3/attention/output/LayerNorm/LayerNormalization_output_0` | 58.73 | -7.60 | 0.46 | 3.52 | 0.260 | 381/1266944（3.0e-04） |
| `/electra/encoder/layer.0/intermediate/intermediate_act_fn/Mul_1_output_0` | 45.27 | -0.17 | 0.05 | 1.26 | 0.178 | 378/5067776（7.5e-05） |
| `/electra/encoder/layer.9/attention/output/LayerNorm/LayerNormalization_output_0` | 35.73 | -4.82 | 0.41 | 2.11 | 0.159 | 40/1266944（3.2e-05） |
| `/electra/encoder/layer.6/attention/output/LayerNorm/LayerNormalization_output_0` | 32.95 | -6.14 | 0.44 | 2.91 | 0.153 | 44/1266944（3.5e-05） |

## 结论

四种形态在 val 上都是 8–10 条三态变化、max|Δ| 0.921–0.964，差别只在翻转集合不同——不是「参数没调对」，而是 fp32 模型本身对 INT8 激活量化脆弱。

上表给出机制：`/electra/encoder/layer.2/attention/output/LayerNorm/LayerNormalization_output_0` 的激活最大值达 95.12，而同一张量的 |值| 中位数只有 0.44、p99 只有 3.41；per-tensor 8-bit 的步长因此被抬到 0.399：一条码值已接近该张量 |值| 的中位数（0.44），即过半激活只能落在 −1/0/+1 附近。这些极值点占比极小（381/1266944），却决定了整张量的步长——换校准法、换算子形态、换粒度都改不掉，因为源在激活分布本身。
