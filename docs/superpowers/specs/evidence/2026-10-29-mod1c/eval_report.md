# MOD-1C 测试集评测

- 测试集：290 条（正 138 / 负 152）
- 零误杀：126/138 落 ≥0.85 —— FAIL
- 负样本：142/152 落 ≤0.25（93.4%）—— PASS
- 待确认（0.25–0.85）：11 条（3.8%）
- 三态分布：符合 128 / 待确认 11 / 不符合 151
- 门槛来源：`tools/mod1c/common.py`（FIT_LINE=0.85 / REJECT_LINE=0.25）
- checkpoint：`C:/tmp/mod1c/ckpt/best`
- model.safetensors md5：`7b8f1893af069097ca25c62e301fd437`
- 预测明细：`C:/tmp/mod1c/test_pred.tsv`（290 行 + 表头，列 `id\tlabel\tfit\tstate`）

> 测试集仅 1 次；本条结果不与旧模型基线（spec §8.3）直接比较——两者分母与口径都不同。
