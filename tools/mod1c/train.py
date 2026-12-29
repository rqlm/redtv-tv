"""MOD-1C Task A4：ELECTRA-small 二分类（红色主题 / 非红色）训练脚本。

数据只读 C:/tmp/mod1c/corpus.tsv 与 C:/tmp/mod1c/split.json；只取 split["train"] 与
split["val"]，test 集归 Task A5 评测，本脚本从不读取。

与简报正文的差异（task-A4-brief.md 正文 + 控制者追加 R-A13）：
1. 传 compute_metrics，报告表里的 eval_accuracy 才有值（R-A13 第 1 条）；
2. 用 DataCollatorWithPadding 的等价逻辑（变长序列，简报的 Trainer 默认 collator 会抛错）；
3. 训练结束后补 tok.save_vocabulary()，保证 ckpt/best/ 有 vocab.txt（R-A13 第 4 条）；
4. 报告里补「每轮耗时」「分词器配置」「ckpt/best 文件清单」。
5. 本机无法 pip install accelerate，`Trainer` 直接 ImportError，因此用等价的手写训练循环：
   同样的 AdamW(betas=0.9/0.999, eps=1e-8, weight_decay=0.01)、linear warmup_ratio=0.1、
   grad clip 1.0、batch 16/32、5 轮、lr 3e-5、seed 20261029、eval 每轮、早停 patience=1
   （按 eval_loss），并保留最近 2 个 epoch checkpoint（save_total_limit=2）。
"""

import json
import math
import sys
import time
from pathlib import Path

import numpy as np
import torch
from torch.utils.data import DataLoader, Dataset
from transformers import (AutoModelForSequenceClassification, AutoTokenizer,
                          get_linear_schedule_with_warmup)
from transformers.optimization import AdamW

sys.path.insert(0, str(Path(__file__).resolve().parent))
from common import MOD1_MAX_CHARS  # noqa: E402

BASE = "hfl/chinese-electra-small-discriminator"
OUT = Path(r"C:/tmp/mod1c")
SEED = 20261029
EPOCHS = 5
LR = 3e-5
TRAIN_BS = 16
EVAL_BS = 32
WARMUP_RATIO = 0.1
WEIGHT_DECAY = 0.01
MAX_GRAD_NORM = 1.0
PATIENCE = 1


class Rows(Dataset):
    def __init__(self, texts, labels, tok):
        self.enc = tok(texts, truncation=True, max_length=MOD1_MAX_CHARS, padding=False)
        self.labels = labels

    def __len__(self):
        return len(self.labels)

    def __getitem__(self, i):
        item = {k: torch.tensor(v[i]) for k, v in self.enc.items()}
        item["labels"] = torch.tensor(self.labels[i])
        return item


def load_split():
    """读语料与切分。只返回 train/val，不碰 test。"""
    rows = {}
    lines = (OUT / "corpus.tsv").read_text(encoding="utf-8").splitlines()
    for line in lines[1:]:
        i, lab, text = line.split("\t")
        rows[int(i)] = (text, int(lab))
    split = json.loads((OUT / "split.json").read_text(encoding="utf-8"))
    return rows, split


def compute_metrics(logits, labels):
    """二分类准确率。"""
    pred = np.asarray(logits).argmax(-1)
    return {"accuracy": float((pred == np.asarray(labels)).mean())}


def collate(batch, pad_id=0):
    """等价 DataCollatorWithPadding：按 batch 内最长补齐，attention_mask 同步。"""
    max_len = max(len(x["input_ids"]) for x in batch)
    input_ids, attn = [], []
    for x in batch:
        ids = x["input_ids"].tolist()
        pad = max_len - len(ids)
        input_ids.append(ids + [pad_id] * pad)
        attn.append([1] * len(ids) + [0] * pad)
    return {
        "input_ids": torch.tensor(input_ids, dtype=torch.long),
        "attention_mask": torch.tensor(attn, dtype=torch.long),
        "labels": torch.stack([x["labels"] for x in batch]),
    }


def save_ckpt(model, tok, path):
    """save_pretrained 等价落盘。

    ELECTRA 的 embeddings_project.weight 在 forward 后可能是非连续视图，
    safetensors 会直接拒绝（ValueError: non contiguous tensor），故经 state_dict
    统一 contiguous 后再写 safetensors；万一仍失败则退回 pytorch_model.bin。
    """
    path.mkdir(parents=True, exist_ok=True)
    model.config.save_pretrained(str(path))
    try:
        from safetensors.torch import save_file
        sd = {k: v.detach().contiguous() for k, v in model.state_dict().items()}
        save_file(sd, str(path / "model.safetensors"), metadata={"format": "pt"})
    except Exception as exc:  # noqa: BLE001 - 兜底：退回 pickle 格式
        print(f"[A4] safetensors 落盘失败({exc})，改用 pytorch_model.bin", flush=True)
        model.save_pretrained(str(path), safe_serialization=False)
    tok.save_pretrained(str(path))
    tok.save_vocabulary(str(path))


def tokenizer_flags(path):
    cfg = json.loads((path / "tokenizer_config.json").read_text(encoding="utf-8"))
    keys = ["do_lower_case", "strip_accents", "tokenize_chinese_chars", "model_max_length"]
    return {k: cfg.get(k, "<缺失>") for k in keys}


def evaluate(model, loader):
    model.eval()
    total_loss, all_logits, all_labels = 0.0, [], []
    with torch.no_grad():
        for batch in loader:
            out = model(**batch)
            total_loss += out.loss.item() * batch["labels"].size(0)
            all_logits.append(out.logits.cpu())
            all_labels.append(batch["labels"].cpu())
    n = sum(b.size(0) for b in all_labels)
    logits = torch.cat(all_logits).numpy()
    labels = torch.cat(all_labels).numpy()
    return total_loss / n, compute_metrics(logits, labels)["accuracy"]


def train(rows, split, output: Path, base=BASE):
    torch.manual_seed(SEED)
    np.random.seed(SEED)
    torch.set_num_threads(min(12, torch.get_num_threads()))

    train_ids, val_ids = split["train"], split["val"]
    print(f"[A4] train={len(train_ids)} val={len(val_ids)} "
          f"max_chars={MOD1_MAX_CHARS} base={base}", flush=True)

    tok = AutoTokenizer.from_pretrained(base)
    model = AutoModelForSequenceClassification.from_pretrained(base, num_labels=2)

    train_ds = Rows([rows[i][0] for i in train_ids], [rows[i][1] for i in train_ids], tok)
    val_ds = Rows([rows[i][0] for i in val_ids], [rows[i][1] for i in val_ids], tok)
    pad_id = tok.pad_token_id or 0
    val_loader = DataLoader(val_ds, batch_size=EVAL_BS, shuffle=False,
                            collate_fn=lambda b: collate(b, pad_id))

    steps_per_epoch = math.ceil(len(train_ds) / TRAIN_BS)
    total_steps = steps_per_epoch * EPOCHS
    warmup_steps = int(WARMUP_RATIO * total_steps)
    opt = AdamW(model.parameters(), lr=LR, betas=(0.9, 0.999), eps=1e-8,
                weight_decay=WEIGHT_DECAY)
    sched = get_linear_schedule_with_warmup(opt, warmup_steps, total_steps)
    print(f"[A4] steps/epoch={steps_per_epoch} total_steps={total_steps} "
          f"warmup_steps={warmup_steps}", flush=True)

    t_start = time.time()
    epoch_rows = []
    best_loss = None
    best_epoch = None
    saved_ckpts = []
    global_step = 0
    stopped_at = None
    epoch_times = []

    for epoch in range(1, EPOCHS + 1):
        t_epoch = time.time()
        model.train()
        gen = torch.Generator().manual_seed(SEED + epoch)
        order = torch.randperm(len(train_ds), generator=gen).tolist()
        loader = DataLoader(torch.utils.data.Subset(train_ds, order),
                            batch_size=TRAIN_BS, shuffle=False,
                            collate_fn=lambda b: collate(b, pad_id))
        loss_sum, n_seen = 0.0, 0
        for batch in loader:
            out = model(**batch)
            loss = out.loss
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), MAX_GRAD_NORM)
            opt.step()
            sched.step()
            opt.zero_grad()
            global_step += 1
            loss_sum += loss.item() * batch["labels"].size(0)
            n_seen += batch["labels"].size(0)
            if global_step % 50 == 0:
                print(f"[A4] epoch={epoch} step={global_step}/{total_steps} "
                      f"loss={loss_sum / n_seen:.4f} "
                      f"lr={sched.get_last_lr()[0]:.2e} "
                      f"elapsed={time.time() - t_epoch:.0f}s", flush=True)
        train_loss = loss_sum / n_seen
        eval_loss, eval_acc = evaluate(model, val_loader)
        secs = round(time.time() - t_epoch, 1)
        epoch_times.append(secs)
        epoch_rows.append({"epoch": epoch, "train_loss": train_loss,
                           "eval_loss": eval_loss, "eval_accuracy": eval_acc,
                           "seconds": secs})
        print(f"[A4] EPOCH {epoch}: train_loss={train_loss:.4f} "
              f"eval_loss={eval_loss:.4f} eval_accuracy={eval_acc:.4f} "
              f"time={secs}s", flush=True)

        ckpt = output / "ckpt" / f"checkpoint-{global_step}"
        save_ckpt(model, tok, ckpt)
        epoch_rows[-1]["ckpt"] = ckpt
        saved_ckpts.append(ckpt)
        if len(saved_ckpts) > 2:  # save_total_limit=2
            old = saved_ckpts.pop(0)
            for f in old.iterdir():
                f.unlink()
            old.rmdir()

        if best_loss is None or eval_loss < best_loss:
            best_loss = eval_loss
            best_epoch = epoch
        elif epoch - best_epoch >= PATIENCE:
            stopped_at = epoch
            print(f"[A4] early stop after epoch {epoch} "
                  f"(best epoch {best_epoch}, patience {PATIENCE})", flush=True)
            break

    total = round(time.time() - t_start, 1)

    # 用最佳轮对应的 checkpoint 覆盖 ckpt/best（等价 load_best_model_at_end）
    best_src = epoch_rows[best_epoch - 1]["ckpt"]
    if not best_src.exists():  # 理论上不会发生：patience=1 时最佳轮必在最近 2 个内
        best_src = saved_ckpts[-1]

    best_dir = output / "ckpt" / "best"
    if best_src != best_dir:
        best_model = AutoModelForSequenceClassification.from_pretrained(str(best_src))
        save_ckpt(best_model, tok, best_dir)
    else:
        save_ckpt(model, tok, best_dir)

    flags = tokenizer_flags(best_dir)
    files = sorted((f.name, f.stat().st_size) for f in best_dir.iterdir() if f.is_file())

    lines = [
        "# MOD-1C 训练报告",
        "",
        "## 概况",
        "",
        f"- 底座：`{base}`",
        f"- 训练 / 验证样本：{len(train_ids)} / {len(val_ids)}（test 集不参与训练与选模）",
        f"- 超参：num_train_epochs=5, learning_rate=3e-5, "
        f"train_batch={TRAIN_BS}, eval_batch={EVAL_BS}, warmup_ratio={WARMUP_RATIO}, "
        f"weight_decay={WEIGHT_DECAY}, max_grad_norm={MAX_GRAD_NORM}, "
        f"max_length={MOD1_MAX_CHARS}, seed={SEED}",
        f"- 设备：CPU（torch {torch.__version__}，线程 {torch.get_num_threads()}）",
        f"- 总耗时：{total} s（{total / 60:.1f} min）",
        f"- 实际完成轮次：{len(epoch_rows)}（早停 patience={PATIENCE}"
        + (f"，第 {stopped_at} 轮触发" if stopped_at else "，未触发") + "）",
        f"- 最佳 epoch：{best_epoch}",
        f"- 最佳 checkpoint 路径：`{(best_src or best_dir).as_posix()}`",
        f"- 最佳模型落盘：`{best_dir.as_posix()}`",
        f"- 最佳 val loss：{best_loss:.6f}",
        "",
        "## 每轮读数",
        "",
        "| epoch | train_loss | eval_loss | eval_accuracy | 耗时(s) |",
        "|---|---|---|---|---|",
    ]
    for r in epoch_rows:
        lines.append(f"| {r['epoch']} | {r['train_loss']:.4f} | {r['eval_loss']:.4f} | "
                     f"{r['eval_accuracy']:.4f} | {r['seconds']} |")
    lines += [
        "",
        f"每轮耗时合计 {sum(epoch_times):.1f} s（含该轮验证）；总耗时 {total} s 含模型加载与落盘。",
        "",
        "## 分词器配置",
        "",
        f"取自 `{best_dir.as_posix()}/tokenizer_config.json`：",
        "",
        "| 键 | 值 |",
        "|---|---|",
    ]
    lines += [f"| `{k}` | `{v}` |" for k, v in flags.items()]

    lines += [
        "",
        "## ckpt/best 文件清单",
        "",
        "| 文件 | 字节 |",
        "|---|---|",
    ]
    lines += [f"| {name} | {size} |" for name, size in files]
    lines += ["", "四件套自检："
              f"config.json={'有' if (best_dir / 'config.json').exists() else '缺'}；"
              f"权重={'有' if any((best_dir / n).exists() for n in ('model.safetensors', 'pytorch_model.bin')) else '缺'}；"
              f"vocab.txt={'有' if (best_dir / 'vocab.txt').exists() else '缺'}；"
              f"tokenizer_config.json={'有' if (best_dir / 'tokenizer_config.json').exists() else '缺'}", ""]

    report = output / "train_report.md"
    report.write_text("\n".join(lines), encoding="utf-8")
    print("\n".join(lines), flush=True)
    print(f"[A4] report -> {report}", flush=True)


def main():
    train(*load_split(), OUT)


if __name__ == "__main__":
    main()
