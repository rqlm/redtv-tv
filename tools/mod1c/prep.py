import argparse
import hashlib
import random
from pathlib import Path

from openpyxl import load_workbook

from common import clean, DESC_MIN_CHARS, MOD1_MAX_CHARS

KEYWORDS = ["纪录片", "电影", "抗美援朝", "解放战争"]
RED_WORDS = ["抗日", "抗战", "日军", "八路军", "新四军", "游击"]
SPOT_SEED = 20261029
SPOT_SIZE = 20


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


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--review-list", action="store_true")
    ap.add_argument("--out", default=r"C:/tmp/mod1c/label_review.tsv")
    a = ap.parse_args()
    if a.review_list:
        review_list(Path(a.out))
