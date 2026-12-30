"""登记已见来源并逐份检查。只读冻结输入，不选样、不裁决、不启动训练。"""
import argparse
from collections import Counter
import hashlib
import json
import os
from pathlib import Path
import sqlite3
import sys

from review_audit import read_history, read_labels, read_library, sha, work
from web_pool import read_plots

KINDS = ("seen-labels", "seen-library", "seen-web", "seen-web-uncertain", "prior-history")


def source_arguments(parser):
    for kind in KINDS[:-1]:
        parser.add_argument("--" + kind, type=Path, action="append", default=[], help="可重复，逐份登记")
    parser.add_argument("--prior-history", type=Path, nargs=2, action="append", default=[],
                        metavar=("ARCHIVE", "WORKS"), help="其他训练轮次与对应的作品索引，可重复")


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


def mapped_history(history, path):
    works = index(path, "id\ttitle\tyear\tsha256")
    rows = []
    for h in history:
        entry = works.pop(str(h.id), None)
        if not entry or entry[2] != sha(h.text) or not work(*entry[:2])[1]:
            raise ValueError(f"works 缺失或与语料不符，ID {h.id}")
        rows.append((h, work(*entry[:2])))
    if works:
        raise ValueError("works 多出历史语料没有的编号")
    return rows


def fingerprint(path):
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def inspect_source(kind, path, mapping):
    if kind == "prior-history":
        count = len(mapped_history(read_history(path), mapping))
        files = [path / "corpus.tsv", path / "split.json", mapping]
    else:
        files = [path]
        if kind == "seen-labels":
            count = len(read_labels(path))
        elif kind == "seen-library":
            count = len(read_library(path))
        else:
            count = sum(1 for _ in read_plots(path, allow_missing_year=kind == "seen-web-uncertain"))
    if not count:
        raise ValueError("来源为空")
    return count, [fingerprint(item) for item in files]


def relative(path, base):
    try:
        return os.path.relpath(path.resolve(), base.resolve())
    except ValueError:  # Windows 跨盘
        return str(path.resolve())


def registrations(args, base):
    for kind in KINDS:
        for item in getattr(args, kind.replace("-", "_")):
            if kind == "prior-history":
                yield dict(kind=kind, path=relative(item[0], base), works=relative(item[1], base))
            else:
                yield dict(kind=kind, path=relative(item, base))


def inspect_all(items, base, *, registering=False):
    if not isinstance(items, list):
        raise ValueError("登记来源格式无效")
    groups = {kind.replace("-", "_"): [] for kind in KINDS}
    checked, errors, seen = [], [], {}
    for n, item in enumerate(items, 1):
        try:
            if not isinstance(item, dict) or item.get("kind") not in KINDS:
                raise ValueError("来源类型无效")
            kind = item["kind"]
            fields = {"path", "works"} if kind == "prior-history" else {"path"}
            expected = fields | {"kind"} if registering else fields | {"kind", "rows", "sha256"}
            if set(item) != expected or any(not isinstance(item[k], str) or not item[k].strip() for k in fields):
                raise ValueError("登记字段不完整")
            path = base / item["path"]
            mapping = base / item["works"] if "works" in fields else None
            count, hashes = inspect_source(kind, path, mapping)
            if hashes[0] in seen:
                raise ValueError(f"来源与第 {seen[hashes[0]]} 份重复")
            seen[hashes[0]] = n
            if not registering and (type(item["rows"]) is not int or item["rows"] != count or item["sha256"] != hashes):
                raise ValueError(f"数量或内容变动，登记 {item['rows']} 行，实读 {count} 行")
            checked.append(dict(item, rows=count, sha256=hashes))
            groups[kind.replace("-", "_")].append((path, mapping) if mapping else path)
        except (OSError, ValueError, sqlite3.Error) as exc:
            name = item.get("path", "") if isinstance(item, dict) else ""
            errors.append(f"第 {n} 份 {name} 未通过。{exc}")
    if errors:
        raise ValueError("\n".join(errors))
    if not groups["seen_labels"]:
        raise ValueError("至少登记一份选样前冻结台账")
    counts = Counter(item["kind"] for item in checked)
    return groups, {"counts": {kind: counts[kind] for kind in KINDS}, "sources": checked}


def verify_registry(path):
    raw = path.read_bytes()
    registry = json.loads(raw.decode("utf-8-sig"))
    if not isinstance(registry, dict) or set(registry) != {"counts", "sources"}:
        raise ValueError("来源登记表格式无效")
    groups, report = inspect_all(registry["sources"], path.parent)
    if registry["counts"] != report["counts"]:
        raise ValueError("登记份数不符，请核对缺件或重复来源")
    return groups, report, hashlib.sha256(raw).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    register = commands.add_parser("register", help="登记冻结来源，拒绝覆盖")
    source_arguments(register)
    for cmd in (register, commands.add_parser("check", help="只读核对登记清单")):
        cmd.add_argument("registry", type=Path)
    args = parser.parse_args()
    try:
        if args.command == "register":
            items = list(registrations(args, args.registry.parent))
            _, report = inspect_all(items, args.registry.parent, registering=True)
            with args.registry.open("x", encoding="utf-8", newline="\n") as out:
                json.dump(report, out, ensure_ascii=False, indent=2)
        else:
            _, report, _ = verify_registry(args.registry)
        print(json.dumps(dict(report, scope="仅核对已登记来源。请核实未登记来源、使用权限和作品身份。"),
                         ensure_ascii=False, indent=2))
    except (OSError, ValueError, sqlite3.Error) as exc:
        print(f"来源未核齐。{exc}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
