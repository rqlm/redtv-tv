import argparse
import hashlib
import json
import random
import re
from pathlib import Path

from openpyxl import load_workbook

from common import clean, DESC_MIN_CHARS, MOD1_MAX_CHARS

KEYWORDS = ["纪录片", "电影", "抗美援朝", "解放战争"]
RED_WORDS = ["抗日", "抗战", "日军", "八路军", "新四军", "游击"]
SPOT_SEED = 20261029
SPOT_SIZE = 20
# 首轮切分的测试集已用于 2026-10-30 的一次性评测，标签修订后必须换 seed 取一个没看过的测试集。
SPLIT_SEED = 20261030


def read_column(path: Path) -> list[str]:
    wb = load_workbook(path, read_only=True, data_only=True)
    ws = wb.worksheets[0]
    out = []
    for r in ws.iter_rows(values_only=True):
        v = r[0] if r else None
        if v is None or str(v).strip() == "":
            continue
        out.append(str(v))
    return out


def sha1_12(s: str) -> str:
    return hashlib.sha1(s.encode("utf-8")).hexdigest()[:12]


def corpus_cell(text: str) -> str:
    """去重键与 corpus.tsv 落盘共用同一把尺子：制表/换行/连续空白压成单空格。"""
    return re.sub(r"\s+", " ", text).strip()


def review_list(out: Path) -> None:
    rows = read_column(Path(r"D:/Users/Desktop/zhengmian.xlsx"))
    picked = []
    excluded = []
    for i, raw in enumerate(rows, start=1):
        text, chars = clean("", raw, MOD1_MAX_CHARS, False)
        if chars < DESC_MIN_CHARS:
            continue
        hit = [k for k in KEYWORDS if k in text]
        if not hit:
            continue
        text_cell = text.replace("\t", " ").replace("\n", " ")
        if any(w in text for w in RED_WORDS):
            excluded.append((i, sha1_12(raw), "", "", "", text_cell))
        else:
            picked.append((i, sha1_12(raw), "", "", "/".join(hit), text_cell))

    spot = random.Random(SPOT_SEED).sample(excluded, min(SPOT_SIZE, len(excluded)))
    spot = [(r[0], r[1], "", "", "spot20", r[5]) for r in spot]

    out.parent.mkdir(parents=True, exist_ok=True)
    with out.open("w", encoding="utf-8", newline="\n") as f:
        f.write("row\tsha1\tverdict\treason\tflags\ttext\n")
        for r in picked + spot:
            f.write("\t".join(map(str, r)) + "\n")
    print(f"候选 {len(picked)} 条")
    print(f"抽检 {len(spot)} 条（排除集 {len(excluded)} 行）")


def keep_eligible(rows):
    """生产路由：清洗后有效字符 < 30 的条目永远不进新模型，训练集同口径。"""
    kept, dropped = [], 0
    for raw, label in rows:
        _, chars = clean("", raw, MOD1_MAX_CHARS, False)
        if chars < DESC_MIN_CHARS:
            dropped += 1
            continue
        kept.append((raw, label))
    return kept, dropped


def dedup_rows(rows):
    """清洗后文本全局去重。重复样本跨切分会泄漏进测试集；同文本同时标正/负＝数据事故，直接停。"""
    seen, kept, dropped = {}, [], 0
    for raw, label in rows:
        text, _ = clean("", raw, MOD1_MAX_CHARS, False)
        key = corpus_cell(text)
        if key in seen:
            if seen[key] != label:
                raise SystemExit(f"跨类重复文本（正/负同文），停下报用户：{text[:40]!r}")
            dropped += 1
            continue
        seen[key] = label
        kept.append((raw, label))
    return kept, dropped


def build_corpus_rows(rows):
    texts, labels = [], []
    for i, (raw, label) in enumerate(rows):
        text, _ = clean("", raw, MOD1_MAX_CHARS, False)
        texts.append(corpus_cell(text))
        labels.append(label)
    return texts, labels


def split_ids(labels_by_id, seed: int):
    """按标签分层 8:1:1；用 random.Random(seed) 逐类洗牌，结果可复现。"""
    rng = random.Random(seed)
    out = {"train": [], "val": [], "test": []}
    for label in (0, 1):
        ids = [i for i, lab in labels_by_id.items() if lab == label]
        ids.sort()
        rng.shuffle(ids)
        n = len(ids)
        n_test = max(1, round(n * 0.1))
        n_val = max(1, round(n * 0.1))
        out["test"] += ids[:n_test]
        out["val"] += ids[n_test:n_test + n_val]
        out["train"] += ids[n_test + n_val:]
    for k in out:
        out[k].sort()
    return out


def assemble(out_dir: Path) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    pos = read_column(Path(r"D:/Users/Desktop/zhengmian.xlsx"))
    neg = read_column(Path(r"D:/Users/Desktop/fumian.xlsx"))
    # 负样本表只有 A 列原文，B 列旧判定不读；label_review.tsv 是唯一人手账本，只读。
    verdicts = {}
    review = out_dir / "label_review.tsv"
    if review.is_file():
        with review.open(encoding="utf-8") as f:
            next(f)
            for line in f:
                p = line.rstrip("\n").split("\t")
                if len(p) >= 3:
                    verdicts[int(p[0])] = p[2]
    drop_rows = {r for r, v in verdicts.items() if v == "drop"}
    kept_cautious = sum(1 for r, v in verdicts.items() if v == "cautious" and r not in drop_rows)
    # spot20 行只读 verdict：keep 不动、drop 才剔除，不按 flags 整类跳过。
    pos = [t for i, t in enumerate(pos, start=1) if i not in drop_rows]

    kept_pos, dpos = keep_eligible([(t, 1) for t in pos])
    kept_neg, dneg = keep_eligible([(t, 0) for t in neg])
    kept, ddup = dedup_rows(kept_pos + kept_neg)

    texts, labels = build_corpus_rows(kept)
    ids = list(range(len(texts)))
    split = split_ids(dict(zip(ids, labels)), seed=SPLIT_SEED)

    with (out_dir / "corpus.tsv").open("w", encoding="utf-8", newline="\n") as f:
        f.write("id\tlabel\ttext\n")
        for i, (t, lab) in enumerate(zip(texts, labels)):
            # 文本里的制表/换行会串列，写盘前统一压成单空格（A8 夹具从这里取 raw，两侧同源）
            f.write(f"{i}\t{lab}\t{corpus_cell(t)}\n")

    meta = dict(split, seed=SPLIT_SEED, split_seed=SPLIT_SEED, dropped_short=dpos + dneg,
                dropped_short_pos=dpos, dropped_short_neg=dneg,
                dropped_dup=ddup, dropped_by_review=len(drop_rows), kept_cautious=kept_cautious,
                pos=sum(1 for _, l in kept if l == 1), neg=sum(1 for _, l in kept if l == 0))
    (out_dir / "split.json").write_text(json.dumps(meta, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({k: (len(v) if isinstance(v, list) else v) for k, v in meta.items()}, ensure_ascii=False))


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--review-list", action="store_true")
    ap.add_argument("--assemble", action="store_true")
    ap.add_argument("--out", default=r"C:/tmp/mod1c/label_review.tsv")
    ap.add_argument("--out-dir", default=r"C:/tmp/mod1c")
    a = ap.parse_args()
    if a.review_list:
        review_list(Path(a.out))
    if a.assemble:
        assemble(Path(a.out_dir))
