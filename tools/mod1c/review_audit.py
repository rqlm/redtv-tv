"""只读核对逐条裁决和 MOD-1C 历史语料。仅输出定位信息，不写回任何输入。"""
import argparse
from collections import Counter, defaultdict
from contextlib import closing
from dataclasses import dataclass
import hashlib
import json
from pathlib import Path
import re
import sqlite3
import sys
import unicodedata

from common import clean, DESC_MIN_CHARS, MOD1_MAX_CHARS
from prep import corpus_cell

BINARY = {"keep": 1, "notred": 0}
VERDICTS = set(BINARY) | {"red-reject", "form-reject", "wrong-work"}
PARTS = ("train", "val", "test")


def sha(text):
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def work(title, year):
    name = "".join(c for c in unicodedata.normalize("NFKC", title).casefold() if c.isalnum())
    if not name:
        raise ValueError("作品题名归一后为空")
    return name, year if re.fullmatch("[0-9]{4}", year) else ""


def known(key, keys):
    return key in keys or (key[0], "") in keys


@dataclass(frozen=True)
class Ruling:
    line: int
    pool: str
    video_id: str
    title: str
    year: str
    match: str
    verdict: str
    labeled_at: str


@dataclass(frozen=True)
class Review:
    ruling: Ruling
    status: str
    texts: tuple[str, ...]
    ids: tuple[int, ...] = ()
    identity_check: str | None = None


@dataclass(frozen=True)
class Historical:
    id: int
    label: int
    text: str
    split: str


def read_labels(path: Path) -> list[Ruling]:
    rows = []
    with path.open(encoding="utf-8-sig") as f:
        for line, raw in enumerate(f, 1):
            if not raw.strip() or raw.startswith(("#", "pool\t")):
                continue
            cols = raw.rstrip("\n").split("\t")
            if len(cols) != 8 or not cols[2].strip():
                raise ValueError(f"labels.tsv 第 {line} 行字段不完整")
            if cols[5] not in VERDICTS:
                raise ValueError(f"labels.tsv 第 {line} 行 verdict 无效")
            rows.append(Ruling(line, *cols[:6], cols[7]))
    if not rows:
        raise ValueError("labels.tsv 为空")
    return rows


def read_history(root: Path) -> list[Historical]:
    split = json.loads((root / "split.json").read_text(encoding="utf-8-sig"))
    parts = {}
    for name in PARTS:
        if not isinstance(split, dict) or not isinstance(split.get(name), list):
            raise ValueError(f"split.json 缺少 {name}")
        for i in split[name]:
            if type(i) is not int or i in parts:
                raise ValueError("split.json 语料 ID 无效或重复")
            parts[i] = name
    rows = []
    with (root / "corpus.tsv").open(encoding="utf-8-sig") as f:
        if f.readline().rstrip("\n") != "id\tlabel\ttext":
            raise ValueError("corpus.tsv 表头错误")
        for line, raw in enumerate(f, 2):
            fields = raw.rstrip("\n").split("\t")
            if len(fields) != 3 or not fields[0].isdecimal() or fields[1] not in ("0", "1"):
                raise ValueError(f"corpus.tsv 第 {line} 行无效")
            i = int(fields[0])
            # 历史语料已截断、清洗过。重复 clean 会再次剥掉末尾年份等有效信息。
            text = corpus_cell(fields[2])
            if not text or i not in parts:
                raise ValueError(f"corpus.tsv 第 {line} 行为空或与 split.json 不能一一对应")
            rows.append(Historical(i, int(fields[1]), text, parts.pop(i)))
    if parts or not rows:
        raise ValueError("split.json 和 corpus.tsv 覆盖范围不一致")
    return rows


def read_library(path: Path):
    # 仅允许静态快照。immutable 禁止 SQLite 为输入创建日志或共享内存文件。
    path = path.resolve(strict=True)
    if any(Path(str(path) + suffix).exists() for suffix in ("-wal", "-journal")):
        raise ValueError("请提供已关闭并合并日志的片库快照")
    with closing(sqlite3.connect(path.as_uri() + "?mode=ro&immutable=1", uri=True)) as db:
        return {(str(i), title, str(year or "")): raw or ""
                for i, title, year, raw in db.execute("SELECT id,title,year,description FROM tb_video")}


def audit(labels: Path, asset: Path, snapshot: Path, history: list[Historical]) -> list[Review]:
    if asset.samefile(snapshot):
        raise ValueError("预置库与设备快照必须是不同文件")
    libraries = [read_library(asset), read_library(snapshot)]
    by_text = defaultdict(list)
    for h in history:
        by_text[h.text].append(h.id)
    rulings = read_labels(labels)
    # 缺年时只能按数字编号和原题名找排除线索，不能据此匹配语料、改标或签发指纹。
    yearless = {(str(int(r.video_id)), r.title): [] for r in rulings
                if r.video_id.isdecimal() and not re.fullmatch("[0-9]{4}", r.year)}
    if yearless:
        for lib in libraries:
            for (video_id, title, _), raw in lib.items():
                if (video_id, title) in yearless:
                    yearless[video_id, title].append(raw)
    reviews = []
    for r in rulings:
        if not r.video_id.isdecimal():
            reviews.append(Review(r, "missing", ()))
            continue
        key = (r.video_id, r.title, r.year)
        missing_year = not re.fullmatch("[0-9]{4}", r.year)
        descriptions = (yearless[str(int(r.video_id)), r.title] if missing_year
                        else [lib.get(key, "") for lib in libraries])
        cleaned = [clean("", raw, MOD1_MAX_CHARS, False) for raw in descriptions if raw.strip()]
        texts = tuple(dict.fromkeys(corpus_cell(t) for t, n in cleaned if n >= DESC_MIN_CHARS))
        if missing_year:
            reviews.append(Review(r, "missing", texts))
            continue
        if not cleaned:
            status = "missing"
        elif not texts:
            status = "short"
        elif r.match != "同" or not r.labeled_at.strip() or descriptions[0] != descriptions[1]:
            status = "unverified"
        else:
            status = "verified"
        ids = tuple(i for text in texts for i in by_text[text])
        # 桌面新增行写「未比」。用户逐条确认只适用于这个标记。
        check = None
        if (status == "unverified" and r.match == "未比"
                and r.verdict in BINARY and r.labeled_at.strip()
                and descriptions[0] == descriptions[1]):
            evidence = [r.line, r.pool, r.video_id, r.title, r.year, r.match, r.verdict,
                        r.labeled_at, descriptions[0]]
            check = sha(json.dumps(evidence, ensure_ascii=False))
        reviews.append(Review(r, status, texts, ids, check))
    return reviews


def report(reviews: list[Review], history: list[Historical]) -> dict:
    by_id = {h.id: h for h in history}
    conflicts = []
    for review in reviews:
        r = review.ruling
        if r.verdict not in BINARY:
            continue
        for i in review.ids:
            h = by_id[i]
            if h.label != BINARY[r.verdict]:
                conflicts.append(dict(line=r.line, pool=r.pool, verdict=r.verdict,
                                      status=review.status, id=h.id, split=h.split))
    return dict(verdicts=Counter(x.ruling.verdict for x in reviews),
                identity_checks={str(x.ruling.line): x.identity_check for x in reviews if x.identity_check},
                text_sha256={str(x.ruling.line): sha(x.texts[0]) for x in reviews
                             if x.ruling.verdict in BINARY and (x.status == "verified" or x.identity_check)},
                matches=[dict(line=x.ruling.line, status=x.status, ids=x.ids) for x in reviews],
                status=Counter(x.status for x in reviews), conflicts=conflicts)


def inputs(parser):
    for name in ("labels", "asset", "snapshot", "history"):
        parser.add_argument("--" + name, type=Path, required=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    inputs(parser)
    args = parser.parse_args()
    try:
        history = read_history(args.history)
        reviews = audit(args.labels, args.asset, args.snapshot, history)
        print(json.dumps(report(reviews, history), ensure_ascii=False, indent=2))
    except (ValueError, OSError, sqlite3.Error) as exc:
        print(f"核对失败，未写入数据。{exc}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
