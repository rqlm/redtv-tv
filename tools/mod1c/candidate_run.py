"""只在新建的候选目录内训练、量化并做一次离线评估。不会安装或替换资产。"""
import argparse
import json
from pathlib import Path
import sqlite3
import sys

from candidates import TEST
from source_registry import verify_registry
from common import MOD1_MAX_CHARS, tri_state
from review_audit import read_history, sha


def metrics(labels, fits, sources):
    """待确认不计严格正确。疑难组须事前锁定，不能根据候选分数事后挑选。"""
    if not len(labels) == len(fits) == len(sources) or set(labels) != {0, 1}:
        raise ValueError("评测数据不全或缺正负例")
    groups = {}
    for y, p, source in zip(labels, fits, sources):
        if not 0 <= p <= 1 or source not in TEST or (source == "hard-test" and y != 0):
            raise ValueError("分数或独立集来源无效")
        g = groups.setdefault(source, dict(n=0, correct=0, pending=0, false_fit=0, false_reject=0))
        state = tri_state(p)
        g["n"] += 1
        g["correct"] += state == y
        g["pending"] += state == 2
        g["false_fit"] += y == 0 and state == 1
        g["false_reject"] += y == 1 and state == 0
    if "hard-test" not in groups:
        raise ValueError("缺独立疑难非红组")
    total = {key: sum(g[key] for g in groups.values()) for key in groups["hard-test"]}
    accuracy = total["correct"] / total["n"]
    hard = groups["hard-test"]
    rate = hard["false_fit"] / hard["n"]
    return dict(total, by_source=groups, accuracy=accuracy, hard_false_fit_rate=rate,
                passed=accuracy >= 0.98 and total["false_reject"] == 0 and rate <= 0.05)


def load_candidate(root, registry=None):
    manifest = (root / "split.json").read_text(encoding="utf-8")
    if sha(manifest) != (root / "split.sha256").read_text(encoding="ascii"):
        raise ValueError("切分清单已变动")
    split = json.loads(manifest)
    if sha((root / "corpus.tsv").read_text(encoding="utf-8")) != split.get("corpus_sha256"):
        raise ValueError("语料与冻结清单不一致")
    if registry is None or not split.get("registry_sha256"):
        raise ValueError("缺少本轮来源登记，请先核对清单并从登记来源构建候选")
    _, _, digest = verify_registry(registry)
    if split["registry_sha256"] != digest:
        raise ValueError("来源登记表与候选冻结版本不一致")
    rows = read_history(root)  # 校验三分区和语料一一对应
    for row in rows:
        source = split["sources"][str(row.id)]
        if (source not in TEST | {"history", "review", "hard-train", "web-train"} or
                (source in TEST) != (row.split == "test") or
                (source in {"hard-train", "web-train"} and row.split != "train") or
                (source.startswith("hard-") and row.label != 0)):
            raise ValueError("切分与冻结来源不符")
    return {r.id: (r.text, r.label) for r in rows}, split


def compare(output, tok, corpus, split, calibration):
    import numpy as np
    import onnxruntime as ort
    import quantize_qdq as qdq

    ids = split["test"]
    labels = [corpus[i][1] for i in ids]
    sources = [split["sources"][str(i)] for i in ids]
    files = {"fp32": output / "model_fp32.onnx", "int8": output / "model_int8.onnx"}
    scores = {}
    report = dict(calibration=calibration, cohorts_sha256=split["cohorts_sha256"],
                  split_sha256=(output.parent / "split.sha256").read_text(encoding="ascii"),
                  vocab_md5=qdq.md5_file(output / "ckpt/best/vocab.txt"))
    for name, path in files.items():
        session = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
        fits = []
        for i in ids:
            batch = tok(corpus[i][0], truncation=True, max_length=MOD1_MAX_CHARS, return_tensors="np")
            inputs = {k: batch[k].astype(np.int64, copy=False) for k in qdq.INPUT_NAMES}
            logits = session.run(None, inputs)[0][0]
            fits.append(qdq.softmax_p1(logits))
        scores[name] = fits
        report[name] = dict(metrics(labels, fits, sources), md5=qdq.md5_file(path), bytes=path.stat().st_size)
    pairs = list(zip(scores["fp32"], scores["int8"]))
    delta = max(abs(a - b) for a, b in pairs)
    flips = sum(tri_state(a) != tri_state(b) for a, b in pairs)
    passed = (report["fp32"]["passed"] and report["int8"]["passed"]
              and report["int8"]["bytes"] <= qdq.LIMIT and delta <= qdq.DELTA and flips == 0)
    report.update(max_delta=delta, flips=flips, offline_passed=passed)
    with (output / "predictions.tsv").open("x", encoding="utf-8", newline="\n") as f:
        f.write("id\tlabel\tsource\tfp32\tint8\tstate_fp32\tstate_int8\n")
        for i, y, source, (a, b) in zip(ids, labels, sources, pairs):
            f.write(f"{i}\t{y}\t{source}\t{a}\t{b}\t{tri_state(a)}\t{tri_state(b)}\n")
    (output / "candidate_report.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report))
    return 0 if passed else 1


def run(root: Path, base=None, *, registry=None):
    output = root / "run"
    if output.exists():
        raise FileExistsError("候选 run 已存在，拒绝重复训练或评测")
    corpus, split = load_candidate(root, registry)

    import export_onnx
    import make_parity_fixture
    import quantize_qdq as qdq
    import train

    dev_split = {p: split[p] for p in ("train", "val")}
    dev = {i: corpus[i] for ids in dev_split.values() for i in ids}
    val = dev_split["val"]
    if min(sum(dev[i][1] == label for i in val) for label in (0, 1)) < qdq.CALIB_SAMPLES // 2:
        raise ValueError("验证集正负样本不足以独立校准")
    if len(dev) < make_parity_fixture.N:
        raise ValueError("开发集不足以生成一致性夹具")

    output.mkdir()
    train.train(dev, dev_split, output, base or train.BASE)
    texts = {i: row[0] for i, row in dev.items()}
    if export_onnx.export(output, texts, val):
        raise ValueError("验证集 FP32 导出对齐失败，停止量化")
    best = output / "ckpt/best"
    tok = qdq.AutoTokenizer.from_pretrained(str(best))
    calibration = qdq.select_calibration(val, dev, tok)
    reader = qdq.CorpusReader(tok, [texts[i] for i in calibration])
    model = output / "model_int8.onnx"
    qdq.quantize(output / "model_fp32.onnx", model, reader)
    make_parity_fixture.write_fixture(list(texts.values()), best, model, output / "parity.tsv")
    return compare(output, tok, corpus, split, calibration)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path)
    parser.add_argument("--source-registry", type=Path, help="构建时使用的已见来源登记表")
    args = parser.parse_args()
    try:
        return run(args.root, registry=args.source_registry)
    except (OSError, ValueError, KeyError, sqlite3.Error) as exc:
        print(f"候选未验收。{exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
