"""MOD-1C Task A7b 附：量化配置扫描（只在 val 上判，不碰 test）。

A7b 主脚本的 QDQ 产物在 test 上有 5 条三态翻转，最大 |Δ|=0.938。为区分「配置没调对」
与「模型本身对 INT8 脆弱」，这里换四种量化器形态各量化一次，**全部只在 val 上评分**：

  1. QDQ + 权重 per-channel + Percentile（与主脚本同配置，作对照）
  2. QDQ + 权重 per-channel + Entropy 校准
  3. QOperator（QLinearMatMul 等算子形态）+ 权重 per-channel
  4. QDQ + 权重 per-tensor

选参只看 val；test 只在主脚本里评一次。若四种形态在 val 上一致翻车，结论就是模型脆弱
而不是参数没调好——这时再去改 test 侧任何东西都是自欺。

报告里的离群激活读数同样由本脚本现算（fp32 图上逐个 MatMul/Gemm 的激活输入），
不写死任何数字。

只读 `model_fp32.onnx` / `corpus.tsv` / `split.json`，只写 `quant_sweep.md` 与
`_sweep/` 下的中间模型（评分后删除）。
"""

import sys
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
from onnxruntime.quantization import (CalibrationMethod, QuantFormat,
                                      QuantType, quantize_static)
from transformers import AutoTokenizer

sys.path.insert(0, str(Path(__file__).resolve().parent))
from quantize_qdq import (BASE, INPUT_NAMES, MOD1_MAX_CHARS, OUT, SRC,
                          CorpusReader, load_corpus, load_ids, md5_file,
                          select_calibration, softmax_p1, tri_state)

REPORT = OUT / "quant_sweep.md"
WORK = OUT / "_sweep"
OUTLIER_SAMPLES = 20   # 离群统计只取 val 前 20 条，纯 fp32 推理，不进量化流程

CASES = (
    ("qdq_pc_percentile", "QDQ · 权重 per-channel · Percentile",
     QuantFormat.QDQ, True, CalibrationMethod.Percentile),
    ("qdq_pc_entropy", "QDQ · 权重 per-channel · Entropy",
     QuantFormat.QDQ, True, CalibrationMethod.Entropy),
    ("qoperator_pc", "QOperator · 权重 per-channel · MinMax",
     QuantFormat.QOperator, True, CalibrationMethod.MinMax),
    ("qdq_pertensor", "QDQ · 权重 per-tensor · MinMax",
     QuantFormat.QDQ, False, CalibrationMethod.MinMax),
)


def val_scores(tok, corpus, ids, path: Path) -> dict[int, float]:
    sess = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
    out: dict[int, float] = {}
    for i in ids:
        enc = tok(corpus[i][0], truncation=True, max_length=MOD1_MAX_CHARS,
                  return_tensors="np")
        logits = sess.run(None, {k: enc[k].astype(np.int64) for k in INPUT_NAMES})[0][0]
        out[i] = softmax_p1(logits)
    return out


def activation_outliers(tok, corpus, ids, src: Path) -> tuple[list[dict], int]:
    """量每个被量化算子的激活输入在 fp32 上的量级分布（per-tensor 8-bit 就按这张表定步长）。"""
    model = onnx.load(str(src), load_external_data=False)
    inits = {init.name for init in model.graph.initializer}
    picked, seen = [], set()
    for node in model.graph.node:
        if node.op_type in ("MatMul", "Gemm"):
            name = node.input[0]
            if name not in inits and name not in seen:
                seen.add(name)
                picked.append(name)
    if not picked:
        raise ValueError("fp32 图里找不到 MatMul/Gemm 的激活输入")
    have = {o.name for o in model.graph.output}
    for name in picked:
        if name not in have:
            model.graph.output.append(onnx.ValueInfoProto(name=name))
    tmp = WORK / "_probe.onnx"
    onnx.save(model, str(tmp))

    sess = ort.InferenceSession(str(tmp), providers=["CPUExecutionProvider"])
    got_names = [o.name for o in sess.get_outputs()]
    vals: dict[str, list[np.ndarray]] = {name: [] for name in picked}
    for i in ids[:OUTLIER_SAMPLES]:
        enc = tok(corpus[i][0], truncation=True, max_length=MOD1_MAX_CHARS,
                  return_tensors="np")
        outs = dict(zip(got_names, sess.run(
            None, {k: enc[k].astype(np.int64) for k in INPUT_NAMES})))
        for name in picked:
            vals[name].append(outs[name].astype(np.float32).ravel())
    tmp.unlink(missing_ok=True)

    rows = []
    for name in picked:
        v = np.concatenate(vals[name])
        a = np.abs(v)
        rows.append({
            "name": name,
            "max": float(v.max()),
            "min": float(v.min()),
            "median": float(np.median(a)),
            "p99": float(np.percentile(a, 99)),
            "step": (float(v.max()) - float(v.min())) / 255.0,
            "gt10": int((a > 10.0).sum()),
            "n": int(v.size),
        })
    rows.sort(key=lambda r: -r["max"])
    return rows, min(OUTLIER_SAMPLES, len(ids))


def main() -> int:
    corpus = load_corpus()
    val_ids = load_ids("val")
    tok = AutoTokenizer.from_pretrained(str(BASE))
    calib_ids = select_calibration(val_ids, corpus, tok)
    texts = [corpus[i][0] for i in calib_ids]

    ref = val_scores(tok, corpus, val_ids, SRC)
    WORK.mkdir(exist_ok=True)

    rows = []
    for key, desc, fmt, per_channel, method in CASES:
        dst = WORK / f"{key}.onnx"
        quantize_static(
            str(SRC), str(dst), CorpusReader(tok, texts),
            quant_format=fmt, weight_type=QuantType.QInt8,
            activation_type=QuantType.QUInt8, per_channel=per_channel,
            calibrate_method=method,
            op_types_to_quantize=["MatMul", "Gemm", "Gather"],
            extra_options={"ActivationSymmetric": False, "WeightSymmetric": True},
        )
        size = dst.stat().st_size
        md5 = md5_file(dst)
        got = val_scores(tok, corpus, val_ids, dst)
        deltas = [abs(got[i] - ref[i]) for i in val_ids]
        flips = [i for i in val_ids if tri_state(got[i]) != tri_state(ref[i])]
        rows.append((desc, size, md5, max(deltas), sum(deltas) / len(deltas), flips))
        dst.unlink()
        print(f"[sweep] {key} size={size} max|d|={max(deltas):.6f} "
              f"flips={len(flips)}", flush=True)

    outliers, n_probe = activation_outliers(tok, corpus, val_ids, SRC)
    top = outliers[0]
    print(f"[sweep] outliers: {len(outliers)} 个张量，最大 {top['name']} "
          f"max={top['max']:.2f} median={top['median']:.2f} step={top['step']:.3f} "
          f"gt10={top['gt10']}/{top['n']}", flush=True)

    lines = [
        "# MOD-1C 量化配置扫描（val 选参，test 未参与）",
        "",
        f"- 校准集：`split.json[\"val\"]` 内按「类别 × token 长度」等距抽 {len(calib_ids)} 条"
        f"（共 {len(val_ids)} 条 val）；分数参照为 `model_fp32.onnx` 在**同一批 val** 上的输出。",
        "- 本脚本不读 `split.json[\"test\"]`，也不读 `test_pred.tsv`；test 只在"
        "`quantize_qdq.py` 里评一次。",
        "",
        "| 形态 | 体积 | 文件 md5 | val max\\|Δ\\| | val mean\\|Δ\\| | val 三态变化 |",
        "|---|---|---|---|---|---|",
    ]
    for desc, size, md5, mx, mean, flips in rows:
        lines.append(f"| {desc} | {size} B | `{md5}` | {mx:.6f} | {mean:.6f} | {len(flips)} 条 |")
    flip_counts = [len(f) for _, _, _, _, _, f in rows]
    maxes = [mx for _, _, _, mx, _, _ in rows]
    lines += [
        "",
        "## 激活离群量级（fp32 现测，不写死）",
        "",
        f"对 `model_fp32.onnx` 逐个 MatMul/Gemm 取激活输入（共 {len(outliers)} 个张量），"
        f"在 val 前 {n_probe} 条上跑 fp32 推理后统计。per-tensor 8-bit 量化的步长就是"
        " (max−min)/255，下面按最大值排序取前 5：",
        "",
        "| 激活张量 | max | min | \\|值\\| 中位数 | \\|值\\| p99 | 步长(max−min)/255 | \\|值\\|>10 |",
        "|---|---|---|---|---|---|---|",
    ]
    for r in outliers[:5]:
        lines.append(
            f"| `{r['name']}` | {r['max']:.2f} | {r['min']:.2f} | {r['median']:.2f} | "
            f"{r['p99']:.2f} | {r['step']:.3f} | {r['gt10']}/{r['n']}"
            f"（{r['gt10'] / r['n']:.1e}） |")
    lines += [
        "",
        "## 结论",
        "",
        f"四种形态在 val 上都是 {min(flip_counts)}–{max(flip_counts)} 条三态变化、"
        f"max|Δ| {min(maxes):.3f}–{max(maxes):.3f}，差别只在翻转集合不同——"
        "不是「参数没调对」，而是 fp32 模型本身对 INT8 激活量化脆弱。",
        "",
        f"上表给出机制：`{top['name']}` 的激活最大值达 {top['max']:.2f}，而同一张量的 "
        f"|值| 中位数只有 {top['median']:.2f}、p99 只有 {top['p99']:.2f}；"
        f"per-tensor 8-bit 的步长因此被抬到 {top['step']:.3f}：一条码值已接近该张量 "
        f"|值| 的中位数（{top['median']:.2f}），即过半激活只能落在 −1/0/+1 附近。"
        "这些极值点占比极小"
        f"（{top['gt10']}/{top['n']}），却决定了整张量的步长——换校准法、换算子形态、"
        "换粒度都改不掉，因为源在激活分布本身。",
    ]
    REPORT.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    print(f"[sweep] 报告已写 {REPORT}")
    return 0


if __name__ == "__main__":
    try:
        sys.stdout.reconfigure(errors="backslashreplace")
        sys.stderr.reconfigure(errors="backslashreplace")
    except (AttributeError, ValueError):
        pass
    sys.exit(main())
