# MOD-1C 测试集评测

- 测试集：268 条（正 116 / 负 152）
- 切分 seed：`20261030`（换 seed 后旧测试集作废，本集此前未被评过）
- 零误杀：115/116 落 ≥0.85 —— FAIL
- 负样本：147/152 落 ≤0.25（96.7%）—— PASS
- 待确认（0.25–0.85）：0 条（0.0%）
- 三态分布：符合 120 / 待确认 0 / 不符合 148
- 门槛来源：`tools/mod1c/common.py`（FIT_LINE=0.85 / REJECT_LINE=0.25）
- checkpoint：`C:/tmp/mod1c/ckpt/best`
- model.safetensors md5：`8c0693a866eec0135b03c773ea2d1420`
- 预测明细：`C:/tmp/mod1c/test_pred.tsv`（268 行 + 表头，列 `id\tlabel\tfit\tstate`）

> 测试集仅 1 次；本条结果不与旧模型基线（spec §8.3）直接比较——两者分母与口径都不同。
