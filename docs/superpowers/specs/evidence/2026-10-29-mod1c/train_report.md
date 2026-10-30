# MOD-1C 训练报告

## 概况

- 底座：`hfl/chinese-electra-small-discriminator`
- 训练 / 验证样本：2145 / 268（test 集未读取，归 Task A5）
- 超参：num_train_epochs=5, learning_rate=3e-5, train_batch=16, eval_batch=32, warmup_ratio=0.1, weight_decay=0.01, max_grad_norm=1.0, max_length=384, seed=20261029
- 设备：CPU（torch 2.2.2+cpu，线程 6）
- 总耗时：2554.5 s（42.6 min）
- 实际完成轮次：5（早停 patience=1，未触发）
- 最佳 epoch：5
- 最佳 checkpoint 路径：`C:/tmp/mod1c/ckpt/checkpoint-675`
- 最佳模型落盘：`C:/tmp/mod1c/ckpt/best`
- 最佳 val loss：0.084616

## 每轮读数

| epoch | train_loss | eval_loss | eval_accuracy | 耗时(s) |
|---|---|---|---|---|
| 1 | 0.5346 | 0.2470 | 0.9478 | 509.7 |
| 2 | 0.1615 | 0.1204 | 0.9701 | 512.1 |
| 3 | 0.1000 | 0.0934 | 0.9739 | 509.5 |
| 4 | 0.0673 | 0.0889 | 0.9739 | 508.7 |
| 5 | 0.0520 | 0.0846 | 0.9813 | 514.0 |

每轮耗时合计 2554.0 s（含该轮验证）；总耗时 2554.5 s 含模型加载与落盘。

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
