"""MOD-1C Task A5：测试集一次性评测（D10 两条门槛）。

只读 C:/tmp/mod1c/corpus.tsv、split.json、ckpt/best；只写 test_pred.tsv 与 eval_report.md。

一次性机制：``C:/tmp/mod1c/test_pred.tsv`` 就是「测试集已评过」的物证——脚本启动时若发现它已存在，
在加载模型之前直接退出（exit 2）；只有显式 ``--force`` 才允许重算。测试集只评一次，
不许调阈值、不许换测试集、不许重跑取好看的那次（spec §8.2）。

门槛取值只认 ``common.FIT_LINE`` / ``common.REJECT_LINE``（``tri_state()` 也从这两个常量派生），
本文件不出现字面量 0.85 / 0.25，避免报告与 ``state`` 列将来互相矛盾。

退出码：
  0  两条门槛全绿，报告已写
  1  门槛未达标，报告照写（结果交用户裁决，不重跑、不调阈值）
  2  前置条件不满足或拒绝重跑（此前未写任何产物）
"""

import argparse
import hashlib
import json
import sys
from pathlib import Path

import torch
from transformers import AutoModelForSequenceClassification, AutoTokenizer

from common import FIT_LINE, MOD1_MAX_CHARS, REJECT_LINE, tri_state

OUT = Path(r"C:/tmp/mod1c")
BASE = OUT / "ckpt" / "best"
CORPUS = OUT / "corpus.tsv"
SPLIT = OUT / "split.json"
PRED = OUT / "test_pred.tsv"
REPORT = OUT / "eval_report.md"

# D10 负样本门槛：≥80% 落 ≤REJECT_LINE。
NEG_MIN_RATIO = 0.80
BATCH_SIZE = 32
WEIGHT_NAMES = ("model.safetensors", "pytorch_model.bin")

EXIT_OK, EXIT_GATE_FAIL, EXIT_PRECONDITION = 0, 1, 2


def md5_file(path: Path) -> str:
    h = hashlib.md5()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def find_weight() -> Path:
    for name in WEIGHT_NAMES:
        p = BASE / name
        if p.is_file():
            return p
    raise FileNotFoundError(f"{BASE} 下找不到 {' / '.join(WEIGHT_NAMES)}")


def load_corpus() -> dict[int, tuple[str, int]]:
    """读 corpus.tsv（只读）。列固定 id/label/text，text 可能含制表符，故 split 限 3 段。"""
    lines = CORPUS.read_text(encoding="utf-8").splitlines()
    header = lines[0].split("\t")
    if header != ["id", "label", "text"]:
        raise ValueError(f"corpus.tsv 表头不符：{header}")
    rows = {}
    for line in lines[1:]:
        i, lab, text = line.split("\t", 2)
        key = int(i)
        if key in rows:
            raise ValueError(f"corpus.tsv id 重复：{key}")
        if lab not in ("0", "1"):
            raise ValueError(f"corpus.tsv id={key} label 非 0/1：{lab!r}")
        rows[key] = (text, int(lab))
    return rows


def check_test_set(split: dict, rows: dict[int, tuple[str, int]]) -> list[int]:
    """分区完整性断言。任何一项不满足就停手（exit 2），不写报告。

    分母以 split.json 为准、不写死条数：2026-10-30 换 seed 重切后分母已变，
    旧的字面量 290 属计数钉。替代断言是三分区互不重叠且**恰好覆盖** corpus 全部 id，
    它同时能抓住截断、漏行、错切三种事故。
    """
    parts: dict[str, list[int]] = {}
    for name in ("train", "val", "test"):
        v = split.get(name)
        if not isinstance(v, list) or not v:
            raise ValueError(f"split.json 的 {name} 缺失或为空")
        ids = [int(i) for i in v]
        if len(set(ids)) != len(ids):
            raise ValueError(f"{name} 内有重复 id：{len(ids) - len(set(ids))} 个")
        parts[name] = ids
    test = parts["test"]
    missing = [i for i in test if i not in rows]
    if missing:
        raise ValueError(f"test 有 {len(missing)} 个 id 不在 corpus.tsv：{missing[:5]}")
    leak = set(test) & (set(parts["train"]) | set(parts["val"]))
    if leak:
        raise ValueError(f"test 与 train/val 重叠 {len(leak)} 个 id（数据泄漏），停止评测")
    covered = parts["train"] + parts["val"] + test
    if len(covered) != len(rows) or set(covered) != set(rows):
        raise ValueError(
            f"三分区未恰好覆盖 corpus：分区合计 {len(covered)} / corpus {len(rows)}，"
            f"差集 {len(set(rows) ^ set(covered))} 个 id")
    return test


def predict(texts: list[str]) -> list[float]:
    """fp32 前向，输出符合度 = softmax(logits)[:, 1]。"""
    tok = AutoTokenizer.from_pretrained(str(BASE))
    model = AutoModelForSequenceClassification.from_pretrained(str(BASE)).eval()
    fits: list[float] = []
    with torch.no_grad():
        for i in range(0, len(texts), BATCH_SIZE):
            batch = tok(texts[i:i + BATCH_SIZE], truncation=True,
                        max_length=MOD1_MAX_CHARS, padding=True,
                        return_tensors="pt")
            logits = model(**batch).logits
            fits += torch.softmax(logits, dim=-1)[:, 1].tolist()
    return fits


def judge(labels: list[int], fits: list[float]) -> dict:
    """D10 判据。门槛只读 common 常量；state 由 tri_state() 派生，二者同源。"""
    if len(labels) != len(fits):
        raise ValueError(f"标签与预测长度不等：{len(labels)} vs {len(fits)}")
    states = [tri_state(p) for p in fits]
    for y, p, s in zip(labels, fits, states):
        expect = 1 if p >= FIT_LINE else (0 if p <= REJECT_LINE else 2)
        if s != expect:
            raise AssertionError(f"tri_state 与 common 阈值不一致：p={p} state={s}")
    pos = [p for y, p in zip(labels, fits) if y == 1]
    neg = [p for y, p in zip(labels, fits) if y == 0]
    pos_pass = sum(1 for p in pos if p >= FIT_LINE)
    neg_pass = sum(1 for p in neg if p <= REJECT_LINE)
    pending = sum(1 for s in states if s == 2)
    neg_ratio = (neg_pass / len(neg)) if neg else 0.0
    return {
        "states": states,
        "pos_n": len(pos),
        "pos_pass": pos_pass,
        "neg_n": len(neg),
        "neg_pass": neg_pass,
        "neg_ratio": neg_ratio,
        "pending": pending,
        "pos_ok": pos_pass == len(pos),
        "neg_ok": neg_ratio >= NEG_MIN_RATIO,
    }


def verdict(ok: bool) -> str:
    return "PASS" if ok else "FAIL"


def main() -> int:
    ap = argparse.ArgumentParser(description="MOD-1C 测试集一次性评测")
    ap.add_argument("--force", action="store_true",
                    help="允许覆盖已存在的 test_pred.tsv（默认拒绝重跑）")
    args = ap.parse_args()

    # 一次性闸门：必须在任何推理之前。
    if PRED.exists() and not args.force:
        print(f"[A5] 拒绝重跑：{PRED} 已存在，测试集只评一次。"
              f"（确需重算请显式 --force）", file=sys.stderr)
        return EXIT_PRECONDITION

    try:
        rows = load_corpus()
        split = json.loads(SPLIT.read_text(encoding="utf-8"))
        test_ids = check_test_set(split, rows)
        split_seed = split.get("split_seed", split.get("seed"))
        weight = find_weight()
        weight_md5 = md5_file(weight)
    except (OSError, ValueError) as e:
        print(f"[A5] 前置条件不满足，未写任何产物：{e}", file=sys.stderr)
        return EXIT_PRECONDITION

    texts = [rows[i][0] for i in test_ids]
    labels = [rows[i][1] for i in test_ids]
    print(f"[A5] test={len(test_ids)} pos={sum(labels)} neg={len(labels) - sum(labels)} "
          f"max_chars={MOD1_MAX_CHARS} fit_line={FIT_LINE} reject_line={REJECT_LINE}",
          flush=True)
    print(f"[A5] ckpt={BASE} weight={weight.name} md5={weight_md5}", flush=True)

    fits = predict(texts)
    r = judge(labels, fits)

    # 先落预测（临时文件 + 原子替换），再写报告；中途失败不会留下半份 test_pred.tsv。
    tmp = PRED.with_suffix(".tsv.tmp")
    with tmp.open("w", encoding="utf-8", newline="\n") as f:
        f.write("id\tlabel\tfit\tstate\n")
        for i, y, p, s in zip(test_ids, labels, fits, r["states"]):
            f.write(f"{i}\t{y}\t{p:.6f}\t{s}\n")
    tmp.replace(PRED)

    ok = r["pos_ok"] and r["neg_ok"]
    lines = [
        "# MOD-1C 测试集评测",
        "",
        f"- 测试集：{len(labels)} 条（正 {r['pos_n']} / 负 {r['neg_n']}）",
        f"- 切分 seed：`{split_seed}`（换 seed 后旧测试集作废，本集此前未被评过）",
        f"- 零误杀：{r['pos_pass']}/{r['pos_n']} 落 ≥{FIT_LINE} —— {verdict(r['pos_ok'])}",
        f"- 负样本：{r['neg_pass']}/{r['neg_n']} 落 ≤{REJECT_LINE}"
        f"（{r['neg_ratio']:.1%}）—— {verdict(r['neg_ok'])}",
        f"- 待确认（{REJECT_LINE}–{FIT_LINE}）：{r['pending']} 条"
        f"（{r['pending'] / len(labels):.1%}）",
        f"- 三态分布：符合 {r['states'].count(1)} / 待确认 {r['states'].count(2)}"
        f" / 不符合 {r['states'].count(0)}",
        f"- 门槛来源：`tools/mod1c/common.py`"
        f"（FIT_LINE={FIT_LINE} / REJECT_LINE={REJECT_LINE}）",
        f"- checkpoint：`{BASE.as_posix()}`",
        f"- {weight.name} md5：`{weight_md5}`",
        f"- 预测明细：`{PRED.as_posix()}`（{len(labels)} 行 + 表头，"
        f"列 `id\\tlabel\\tfit\\tstate`）",
        "",
        "> 测试集仅 1 次；本条结果不与旧模型基线（spec §8.3）直接比较"
        "——两者分母与口径都不同。",
    ]
    REPORT.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print("\n".join(lines))
    print(f"[A5] exit={EXIT_OK if ok else EXIT_GATE_FAIL}", flush=True)
    return EXIT_OK if ok else EXIT_GATE_FAIL


if __name__ == "__main__":
    # 控制台可能是 GBK：保留其编码，只把无法表示的字符转义，避免打印中文时崩溃。
    try:
        sys.stdout.reconfigure(errors="backslashreplace")
        sys.stderr.reconfigure(errors="backslashreplace")
    except (AttributeError, ValueError):
        pass
    sys.exit(main())
