"""以核实的作品和预先冻结的独立集构建候选目录。绝不写回旧语料。"""
import argparse
from collections import defaultdict
from dataclasses import dataclass
import hashlib
import json
from pathlib import Path
import random
import sqlite3
import sys

from common import clean, MOD1_MAX_CHARS
from prep import corpus_cell
from review_audit import BINARY, PARTS, audit, inputs, known, read_history, read_library, sha, work
from web_pool import read_plots, screen

SEED = 20261229
TEST = {"test", "hard-test"}


def index(path, header):
    result = {}
    with path.open(encoding="utf-8-sig") as f:
        if f.readline().rstrip("\n") != header:
            raise ValueError(f"{path.name} 表头无效")
        for n, line in enumerate(f, 2):
            key, *fields = line.rstrip("\n").split("\t")
            if (len(fields) != header.count("\t") or not key.isdecimal()
                    or str(int(key)) != key or key in result):
                raise ValueError(f"{path.name} 第 {n} 行字段或编号无效")
            result[key] = fields
    return result


@dataclass(frozen=True)
class Sample:
    work: tuple[str, str]
    text: str
    label: int
    source: str
    origin: int  # 历史语料 ID、台账行号或外部剧情 page_id


def components(rows):
    """作品或等价简介相同就连边。先求传递闭包再去重，保留桥接关系。"""
    by_work, by_text = defaultdict(list), defaultdict(list)
    for i, row in enumerate(rows):
        by_work[row.work].append(i)
        by_text[row.text].append(i)
    visited = set()
    for i in range(len(rows)):
        if i in visited:
            continue
        group, todo = [], [i]
        while todo:
            j = todo.pop()
            if j in visited:
                continue
            visited.add(j)
            row = rows[j]
            group.append(row)
            todo.extend(by_work.pop(row.work, []))
            todo.extend(by_text.pop(row.text, []))
        yield group


def historical_samples(history, path):
    works = index(path, "id\ttitle\tyear\tsha256")
    rows = []
    for h in history:
        entry = works.pop(str(h.id), None)
        if not entry or entry[2] != sha(h.text) or not work(*entry[:2])[1]:
            raise ValueError(f"works 缺失或与语料不符，ID {h.id}")
        rows.append(Sample(work(*entry[:2]), h.text, h.label, "history", h.id))
    if works:
        raise ValueError("works 多出历史语料没有的编号")
    return rows


def collect(history, reviews, works, cohorts, confirmations):
    rows = historical_samples(history, works)
    blocked, suspect_texts = set(), set()
    selected = set()
    for review in reviews:
        r = review.ruling
        key = work(r.title, r.year)
        cohort = cohorts.get(r.video_id)
        confirm = confirmations.pop(str(r.line), None)
        if confirm and (not review.identity_check or confirm != [review.identity_check]):
            raise ValueError(f"第 {r.line} 行身份未确认或核对指纹已失效")
        if (review.status != "verified" and not confirm) or r.verdict not in BINARY:
            if cohort:
                raise ValueError(f"第 {r.line} 行身份或裁决不满足入选条件")
            blocked.add(key)
            suspect_texts.update(review.texts)
            continue

        text, = review.texts
        source = "review"
        if cohort:
            fingerprint, source = cohort
            if (r.video_id in selected or fingerprint != sha(text)
                    or source not in TEST | {"hard-train"}
                    or (source.startswith("hard-") and r.verdict != "notred")):
                raise ValueError(f"cohorts 第 {r.line} 行对应的身份、文本或困难负例类型无效")
            selected.add(r.video_id)
        rows.append(Sample(key, text, BINARY[r.verdict], source, r.line))
    if selected != cohorts.keys():
        raise ValueError("cohorts 有未匹配的预选项")
    if confirmations:
        raise ValueError("身份确认表包含未知台账行")
    return rows, blocked, suspect_texts


def add_plots(rows, reviews, files, uncertain_pages, uncertain_texts):
    web, links = files
    approved = index(links, "page_id\tline\tsha256")
    by_line = {str(s.origin): s for s in rows if s.source != "history"}
    provenance = {}
    for plot in screen(web, reviews, {s.work for s in rows}, {s.text for s in rows}):
        page = plot["page_id"]
        if page not in approved:
            continue
        if page in uncertain_pages or plot["clean"] in uncertain_texts:
            raise ValueError(f"外部剧情 {page} 命中年份待核表，只供排除，不能导入训练")
        line, fingerprint = approved.pop(page)
        base = by_line.get(line)
        if (not base or base.source in TEST or not fingerprint or plot["line"] != line
                or fingerprint != plot["link_sha256"]):
            raise ValueError(f"外部剧情 {page} 身份、分区或指纹不符")
        rows.append(Sample(base.work, plot["clean"], base.label, "web-train", int(page)))
        provenance[page] = {k: plot[k] for k in ("line", "link_sha256", "revision_id", "source_url",
                                                "attribution", "license", "license_url", "changes")}
    if approved:
        raise ValueError("外部剧情确认表含未知 page_id")
    return provenance


def seen_examples(args, reviews):
    # 即使当前台账已经删行、改名，原先可见的简介仍属开发数据。
    prior = [r for path in args.seen_labels for r in audit(path, args.asset, args.snapshot, [])]
    works = {work(r.ruling.title, r.ruling.year) for r in prior}
    texts = {t for r in prior for t in r.texts}
    seen_ids = {int(r.ruling.video_id) for r in prior if r.ruling.video_id.isdecimal()}
    for path in args.seen_library:
        for (video_id, title, year), raw in read_library(path).items():
            if video_id.isdecimal():
                seen_ids.add(int(video_id))
            if title:
                works.add(work(title, year))
            texts.add(corpus_cell(clean("", raw, MOD1_MAX_CHARS, False)[0]))
    # 同编号换名换简介仍属已见，冻结台账里的前导零不改变编号。
    for review in reviews:
        r = review.ruling
        if r.video_id.isdecimal() and int(r.video_id) in seen_ids:
            works.add(work(r.title, r.year))
    for archive, mapping in args.prior_history:
        for row in historical_samples(read_history(archive), mapping):
            works.add(row.work)
            texts.add(row.text)
    exposed = set(args.seen_web)
    if args.confirmed_plots:
        exposed.add(args.confirmed_plots[0])
    uncertain_pages, uncertain_texts = set(), set()
    for paths, uncertain in ((exposed, False), (set(args.seen_web_uncertain), True)):
        for path in paths:
            for row in read_plots(path, allow_missing_year=uncertain):
                # 年份待核的整张表只用于排除，即使填写了年份也要跨年匹配。
                works.add(work(row["title"], "" if uncertain else row["year"]))
                text = corpus_cell(clean("", row["plot"], MOD1_MAX_CHARS, False)[0])
                texts.add(text)
                if uncertain:
                    uncertain_pages.add(row["page_id"])
                    uncertain_texts.add(text)
    return works, texts, uncertain_pages, uncertain_texts


def partition(rows, blocked, suspect_texts, seen_works, seen_texts):
    """已看过的作品只供开发。冻结测试项必须原样进入，不许临时删难例。"""
    parts = {p: [] for p in PARTS}
    dev = defaultdict(list)
    replaced, quarantined = [], []
    for group in components(rows):
        old = [s for s in group if s.source == "history"]
        reviewed = [s for s in group if s.source != "history"]
        reserved = [s for s in group if s.source in TEST]
        if reserved:
            if old or any(known(s.work, seen_works) or s.text in seen_texts for s in group):
                raise ValueError("独立集含已见作品或等价简介")
            if len(group) != 1:
                raise ValueError("独立集作品或简介重复，需核对冻结清单")
        if len({s.label for s in reviewed}) > 1:
            raise ValueError("同作品或同文的人工裁决冲突，请核对台账")
        if any(known(s.work, blocked) or s.text in suspect_texts for s in group):
            if any(s.source != "review" for s in reviewed):
                raise ValueError("预选项关联身份未核实的裁决")
            quarantined.extend(s.origin for s in old)
            continue

        # 仅同一作品、同一简介的已核实裁决能替代旧标签。不得跨作品传播改标。
        confirmed = {(s.work, s.text): s.label for s in reviewed}
        keep = []
        for s in old:
            if confirmed.get((s.work, s.text), s.label) != s.label:
                replaced.append(s.origin)
            else:
                keep.append(s)
        if len({s.label for s in reviewed + keep}) > 1:
            raise ValueError("历史语料存在无法凭同作品同文裁决消解的标签冲突")
        unique = {s.text: s for s in keep + reviewed}
        forced = [s for s in reviewed if s.source in {"hard-train", "web-train"}]
        if reserved:
            parts["test"].extend(reserved)
        elif forced:
            unique.update((s.text, s) for s in forced)
            parts["train"].extend(unique.values())
        else:
            samples = list(unique.values())
            dev[samples[0].label].append(samples)

    if not any(s.source == "hard-test" for s in parts["test"]):
        raise ValueError("需预先冻结独立疑难非红样本 hard-test")
    rng = random.Random(SEED)
    for label in (0, 1):
        groups = dev[label]
        rng.shuffle(groups)
        n = max(1, round(len(groups) * 0.1))
        for j, group in enumerate(groups):
            parts["val" if j < n else "train"].extend(group)
    for name, samples in parts.items():
        if {s.label for s in samples} != {0, 1}:
            raise ValueError(f"{name} 必须同时含正负样本，请补充独立作品")
    return parts, sorted(replaced), sorted(quarantined)


def build(args):
    if args.out.exists():
        raise ValueError("输出目录已存在，拒绝覆盖")
    history = read_history(args.history)
    reviews = audit(args.labels, args.asset, args.snapshot, history)
    cohorts = index(args.cohorts, "id\tsha256\tcohort")
    confirmed = index(args.confirmed_identities, "line\tsha256") if args.confirmed_identities else {}
    selected = collect(history, reviews, args.works, cohorts, confirmed.copy())
    if args.confirmed_plots and any(p.samefile(args.confirmed_plots[0]) for p in args.seen_web_uncertain):
        raise ValueError("年份待核表只供排除，不能导入训练")
    seen_works, seen_texts, uncertain_pages, uncertain_texts = seen_examples(args, reviews)
    plots = {}
    if args.confirmed_plots:
        plots = add_plots(selected[0], reviews, args.confirmed_plots, uncertain_pages, uncertain_texts)
    parts, replaced, quarantined = partition(*selected, seen_works, seen_texts)
    meta = dict(split_seed=SEED, sources={}, origins={}, replaced=replaced, quarantined=quarantined,
                confirmed_lines=sorted(map(int, confirmed)), web_plots=plots)
    lines = ["id\tlabel\ttext\n"]
    for part, samples in parts.items():
        meta[part] = []
        for s in samples:
            i = len(lines) - 1
            lines.append(f"{i}\t{s.label}\t{s.text}\n")
            meta[part].append(i)
            meta["sources"][i] = s.source
            meta["origins"][i] = s.origin
    corpus = "".join(lines)
    meta["corpus_sha256"] = sha(corpus)
    meta["cohorts_sha256"] = hashlib.sha256(args.cohorts.read_bytes()).hexdigest()
    meta["labels_sha256"] = hashlib.sha256(args.labels.read_bytes()).hexdigest()
    meta["works_sha256"] = hashlib.sha256(args.works.read_bytes()).hexdigest()
    meta["seen_sha256"] = sha(json.dumps([sorted(seen_works), sorted(seen_texts)], ensure_ascii=False))
    args.out.mkdir(parents=True)
    (args.out / "corpus.tsv").write_text(corpus, encoding="utf-8", newline="\n")
    manifest = json.dumps(meta, indent=2)
    (args.out / "split.json").write_text(manifest, encoding="utf-8", newline="\n")
    (args.out / "split.sha256").write_text(sha(manifest), encoding="ascii")
    print(json.dumps({p: len(parts[p]) for p in PARTS} | dict(replaced=replaced, quarantined=quarantined)))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    inputs(parser)
    for name in ("works", "cohorts", "out"):
        parser.add_argument("--" + name, type=Path, required=True)
    parser.add_argument("--seen-labels", type=Path, action="append", required=True, help="冻结台账，可重复")
    parser.add_argument("--confirmed-identities", type=Path, help="用户已逐项核对的台账行号与身份指纹")
    parser.add_argument("--confirmed-plots", type=Path, nargs=2, metavar=("WEB", "LINKS"),
                        help="外部剧情原表与用户核实的作品匹配，仅供训练")
    parser.add_argument("--seen-library", type=Path, action="append", default=[], help="已见旧片库，可重复")
    parser.add_argument("--seen-web", type=Path, action="append", default=[], help="已见外部剧情表，可重复")
    parser.add_argument("--seen-web-uncertain", type=Path, action="append", default=[],
                        help="已见年份待核表，按任意年份同名或同文排除，可重复")
    parser.add_argument("--prior-history", type=Path, nargs=2, action="append", default=[],
                        metavar=("ARCHIVE", "WORKS"), help="其他已见轮次的语料目录与作品索引，可重复")
    try:
        build(parser.parse_args())
    except (ValueError, OSError, sqlite3.Error) as exc:
        print(f"停止生成候选。{exc}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
