"""离线整理外部剧情，保留来源和许可。分桶只表示匹配关系，不代表任何内容裁决。"""
import argparse
from collections import Counter, defaultdict
import csv
import json
from pathlib import Path
import sqlite3
import sys

from common import clean, DESC_MIN_CHARS, MOD1_MAX_CHARS
from prep import corpus_cell
from review_audit import BINARY, audit, inputs, known, read_history, read_library, sha, work

REQUIRED = "title year plot page_id revision_id source_url attribution license license_url changes".split()
OPTIONAL = "kind source_title revision_utc fetched_utc section category_hint year_evidence".split()


def read_plots(path, *, allow_missing_year=False):
    pages = set()
    with path.open(encoding="utf-8-sig", newline="") as f:
        for n, row in enumerate(csv.DictReader(f, delimiter="\t"), 2):
            if None in row or not all((row.get(k) or "").strip() for k in REQUIRED if k != "year"):
                raise ValueError(f"外部剧情第 {n} 行缺少来源、许可或内容")
            page, year = row["page_id"], row.get("year")
            if (not page.isdecimal() or str(int(page)) != page or page in pages
                    or year is None or (not work(row["title"], year)[1]
                                        and not (allow_missing_year and not year.strip()))):
                raise ValueError(f"外部剧情第 {n} 行编号重复或身份字段无效")
            pages.add(page)
            yield {k: row.get(k, "") for k in REQUIRED + OPTIONAL}
    if not pages:
        raise ValueError("外部剧情表为空")


def screen(path, reviews, seen_works, seen_texts):
    by_work = defaultdict(list)
    for review in reviews:
        r = review.ruling
        by_work[work(r.title, r.year)].append(review)
    seen_works = seen_works.union(by_work)
    seen_texts = seen_texts.union(t for review in reviews for t in review.texts)
    plots = []
    for row in read_plots(path):
        text, count = clean("", row["plot"], MOD1_MAX_CHARS, False)
        plots.append((work(row["title"], row["year"]), corpus_cell(text), count, row))
    works = Counter(key for key, _, _, _ in plots)
    texts = Counter(t for _, t, _, _ in plots)
    for key, text, count, row in plots:
        line = fingerprint = ""
        matches = by_work.get(key, [])
        if count < DESC_MIN_CHARS:
            bucket = "short"
        elif works[key] > 1 or texts[text] > 1 or len(matches) > 1:
            bucket = "ambiguous"
        elif text in seen_texts:
            bucket = "seen"
        elif matches and (matches[0].status == "verified" or matches[0].identity_check) and (
                matches[0].ruling.verdict in BINARY):
            # 仅生成给人核对的指纹。真正入选还要查本次候选的已核身份和冻结分区。
            review = matches[0]
            r = review.ruling
            line = str(r.line)
            fingerprint = sha(json.dumps([row, line, r.video_id, r.title, r.year, r.labeled_at,
                                          r.verdict, review.texts], ensure_ascii=False, sort_keys=True))
            bucket = "linked"
        elif known(key, seen_works):
            bucket = "seen"
        else:
            bucket = "pending"
        yield dict(bucket=bucket, line=line, link_sha256=fingerprint, clean=text, **row)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    inputs(parser)
    parser.add_argument("--web", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--archive", type=Path, action="append", default=[])
    args = parser.parse_args()
    try:
        history = read_history(args.history)
        reviews = audit(args.labels, args.asset, args.snapshot, history)
        texts = {h.text for h in history}
        for archive in args.archive:
            texts.update(h.text for h in read_history(archive))
        works = set()
        for path in (args.asset, args.snapshot):
            for (_, title, year), raw in read_library(path).items():
                if title:
                    works.add(work(title, year))
                texts.add(corpus_cell(clean("", raw, MOD1_MAX_CHARS, False)[0]))
        rows = list(screen(args.web, reviews, works, texts))
        args.out.mkdir(parents=True)
        with (args.out / "screened.tsv").open("x", encoding="utf-8-sig", newline="") as f:
            writer = csv.DictWriter(f, fieldnames=list(rows[0]), delimiter="\t")
            writer.writeheader()
            writer.writerows(rows)
        print(json.dumps(Counter(row["bucket"] for row in rows)))
    except (ValueError, OSError, sqlite3.Error, csv.Error) as exc:
        print(f"外部剧情整理失败。{exc}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
