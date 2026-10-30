# MOD-1C 训练报告

## 概况

- 底座：`hfl/chinese-electra-small-discriminator`
- 训练 / 验证样本：2324 / 290（test 集未读取，归 Task A5）
- 超参：num_train_epochs=5, learning_rate=3e-5, train_batch=16, eval_batch=32, warmup_ratio=0.1, weight_decay=0.01, max_grad_norm=1.0, max_length=384, seed=20261029
- 设备：CPU（torch 2.2.2+cpu，线程 6）
- 总耗时：1531.1 s（25.5 min）
- 实际完成轮次：3（早停 patience=1，第 3 轮触发）
- 最佳 epoch：2
- 最佳 checkpoint 路径：`C:/tmp/mod1c/ckpt/checkpoint-292`
- 最佳模型落盘：`C:/tmp/mod1c/ckpt/best`
- 最佳 val loss：0.207929

## 每轮读数

| epoch | train_loss | eval_loss | eval_accuracy | 耗时(s) |
|---|---|---|---|---|
| 1 | 0.5451 | 0.3528 | 0.8759 | 469.8 |
| 2 | 0.2421 | 0.2079 | 0.9379 | 491.5 |
| 3 | 0.1782 | 0.2252 | 0.9345 | 569.5 |

每轮耗时合计 1530.8 s（含该轮验证）；总耗时 1531.1 s 含模型加载与落盘。

## 分词器配置

取自 `C:/tmp/mod1c/ckpt/best/tokenizer_config.json`：

| 键 | 值 |
|---|---|
| `do_lower_case` | `True` |
| `strip_accents` | `None` |
| `tokenize_chinese_chars` | `True` |
| `model_max_length` | `1000000000000000019884624838656` |

## ckpt/best 文件清单

| 文件 | 字节 |
|---|---|
| config.json | 822 |
| model.safetensors | 49411472 |
| special_tokens_map.json | 732 |
| tokenizer.json | 439222 |
| tokenizer_config.json | 1276 |
| vocab.txt | 109540 |

四件套自检：config.json=有；权重=有；vocab.txt=有；tokenizer_config.json=有
