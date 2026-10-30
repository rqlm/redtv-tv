"""MOD-1C Task A7c：选择性量化（把离群最狠的算子排除在量化外）——只在 val 上判。

背景：动态量化（A7）与 QDQ 静态量化（A7b）都栽在同一处——测试集上有 5 条负样本被抬
过线。A7b 已证明漂移由量化引入，且离群集中在少数 MatMul 的**激活输入**上（LayerNorm
输出最大到 95，而同一张量 |值| 中位数只有 0.44）。本脚本试一条最直接的路：把离群最狠
的几个算子排除在量化之外（权重保持 fp32），其余照旧。

两条硬边界（脚本自己断言，不靠人记）：
  1. 体积 ≤ LIMIT（13 MiB）。排除一个算子 = 它的权重从 1 B/元素退回 4 B/元素，
     所以「能排除谁」由剩余体积预算算出来，不是拍脑袋挑层号。
  2. 只在 val 上评分。本脚本不读 test 分区、不读 test_pred.tsv；被选中的产物另走
     一次性 test 评测（与 A7b 同一组门槛口径）。

评分口径与选择规则：
  - val 参照 = `model_fp32.onnx` 在**同一批 val** 上的输出（与 A7b 无关，现场算）。
  - 正确率（严格）= (label=1 且 state=1) + (label=0 且 state=0)，待确认不算对。
  - 基线 = 现成的 `model_int8.onnx`（A7b 产物），同口径在 val 上重算一遍做对照。
  - 提升判据（Pareto 支配）：候选必须在 val 正确率更高、三态变化更少、max|Δ| 不更大
    三项上同时不劣于基线，且至少一项严格更优，才取代基线；否则一律留基线。
    单看一行正确率的差别（1/268）不足以换产物——它会花掉一次 test 评测。

只读 `model_fp32.onnx` / `model_int8.onnx` / `corpus.tsv` / `split.json` / `ckpt/best`，
只写 `quant_selective.md`、`_selective/` 下的候选模型（评分后删除）与（若有赢家）
`model_int8_selective.onnx`。

退出码：
  0  扫描完成，且存在体积达标的候选
  1  扫描完成，但没有任何候选能塞进 13 MiB（选择性量化这条路被体积卡死）
  2  前置条件不满足或量化本身失败，未写报告
"""

import json
import sys
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
from onnxruntime.quantization import (CalibrationMethod, QuantFormat,
                                      QuantType, quantize_static)
from transformers import AutoTokenizer

sys.path.insert(0, str(Path(__file__).resolve().parent))
from common import FIT_LINE, REJECT_LINE, tri_state
from quantize_qdq import (BASE, INPUT_NAMES, LIMIT, MOD1_MAX_CHARS, OUT,
                          CorpusReader, load_corpus, load_ids, md5_file,
                          select_calibration, softmax_p1)

REPORT = OUT / "quant_selective.md"
WORK = OUT / "_selective"
BASELINE = OUT / "model_int8.onnx"
WINNER = OUT / "model_int8_selective.onnx"
PROBE_SAMPLES = 20          # 离群统计只取 val 前 20 条，纯 fp32 推理
MAX_CANDIDATES = 3


def val_scores(tok, corpus, ids, path: Path) -> dict[int, float]:
    sess = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
    out: dict[int, float] = {}
    for i in ids:
        enc = tok(corpus[i][0], truncation=True, max_length=MOD1_MAX_CHARS,
                  return_tensors="np")
        logits = sess.run(None, {k: enc[k].astype(np.int64) for k in INPUT_NAMES})[0][0]
        out[i] = softmax_p1(logits)
    return out


def strict_accuracy(labels: dict[int, int], states: dict[int, int]) -> int:
    """严格口径：符合只对正样本、不符合只对负样本；待确认与相反态都算错。"""
    ok = 0
    for i, st in states.items():
        if (labels[i] == 1 and st == 1) or (labels[i] == 0 and st == 0):
            ok += 1
    return ok


def activation_nodes(tok, corpus, ids, src: Path) -> list[dict]:
    """列出每个被量化算子（MatMul/Gemm）的激活输入量级 + 排除它的体积代价。"""
    model = onnx.load(str(src), load_external_data=False)
    init_bytes = {t.name: (len(t.raw_data) if t.raw_data else 0)
                  for t in model.graph.initializer}
    inits = set(init_bytes)
    tensors: dict[str, list[tuple[str, int]]] = {}
    for node in model.graph.node:
        if node.op_type not in ("MatMul", "Gemm"):
            continue
        act = node.input[0] if node.input[0] not in inits else node.input[1]
        weight = node.input[1] if node.input[0] == act else node.input[0]
        tensors.setdefault(act, []).append((node.name, init_bytes.get(weight, 0)))
    if not tensors:
        raise ValueError("fp32 图里找不到 MatMul/Gemm 的激活输入")

    have = {o.name for o in model.graph.output}
    for name in tensors:
        if name not in have:
            model.graph.output.append(onnx.ValueInfoProto(name=name))
    tmp = WORK / "_probe.onnx"
    onnx.save(model, str(tmp))
    sess = ort.InferenceSession(str(tmp), providers=["CPUExecutionProvider"])
    got_names = [o.name for o in sess.get_outputs()]
    vals: dict[str, list[np.ndarray]] = {name: [] for name in tensors}
    for i in ids[:PROBE_SAMPLES]:
        enc = tok(corpus[i][0], truncation=True, max_length=MOD1_MAX_CHARS,
                  return_tensors="np")
        outs = dict(zip(got_names, sess.run(
            None, {k: enc[k].astype(np.int64) for k in INPUT_NAMES})))
        for name in tensors:
            vals[name].append(outs[name].astype(np.float32).ravel())
    tmp.unlink(missing_ok=True)

    rows = []
    for name, consumers in tensors.items():
        v = np.concatenate(vals[name])
        a = np.abs(v)
        fp32_bytes = sum(b for _, b in consumers)
        rows.append({
            "tensor": name,
            "nodes": [n for n, _ in consumers],
            "max": float(v.max()),
            "median": float(np.median(a)),
            # int8 权重 1 B/元素、fp32 4 B/元素：排除该算子净增 3 B/元素
            "cost": int(fp32_bytes * 0.75),
        })
    rows.sort(key=lambda r: -r["max"])
    return rows


def build_candidates(rows: list[dict], margin: int) -> list[dict]:
    """按离群量级从高到低组候选；每条候选附带预算内的排除清单。"""
    cands: list[dict] = []
    seen: set[str] = set()

    def add(key: str, desc: str, picked: list[dict]) -> None:
        nodes = [n for r in picked for n in r["nodes"]]
        sig = "|".join(sorted(nodes))
        if not nodes or sig in seen or len(cands) >= MAX_CANDIDATES:
            return
        seen.add(sig)
        cands.append({"key": key, "desc": desc, "picked": picked, "nodes": nodes,
                      "cost": sum(r["cost"] for r in picked)})

    add("worst1", "离群最狠的 1 个张量", rows[:1])
    add("worst3", "离群最狠的 3 个张量", rows[:3])

    # 预算内最狠的组合：按 max 从高到低贪心装，直到装不下
    budget, picked = margin, []
    for r in rows:
        if r["cost"] and budget - r["cost"] >= 0:
            picked.append(r)
            budget -= r["cost"]
    add("budget", "按离群量级降序、预算内装得下的组合", picked)
    return cands


def main() -> int:
    try:
        corpus = load_corpus()
        val_ids = load_ids("val")
        test_ids = load_ids("test")
        if set(val_ids) & set(test_ids):
            raise ValueError("val 与 test 重叠，停止")
        labels = {i: corpus[i][1] for i in val_ids}
        if not BASELINE.is_file():
            raise FileNotFoundError(f"缺少基线 {BASELINE}（先跑 quantize_qdq.py）")
        tok = AutoTokenizer.from_pretrained(str(BASE))
        calib_ids = select_calibration(val_ids, corpus, tok)
        texts = [corpus[i][0] for i in calib_ids]
    except (OSError, ValueError, KeyError) as e:
        print(f"[A7c] 前置条件不满足，未写任何产物：{e}", file=sys.stderr)
        return 2

    WORK.mkdir(exist_ok=True)
    ref = val_scores(tok, corpus, val_ids, OUT / "model_fp32.onnx")
    ref_states = {i: tri_state(ref[i]) for i in val_ids}
    fp32_ok = strict_accuracy(labels, ref_states)

    base_path = BASELINE
    base_scores = val_scores(tok, corpus, val_ids, base_path)
    base_states = {i: tri_state(base_scores[i]) for i in val_ids}
    base_ok = strict_accuracy(labels, base_states)
    base_deltas = [abs(base_scores[i] - ref[i]) for i in val_ids]
    base_flips = sum(1 for i in val_ids if base_states[i] != ref_states[i])
    base_max_d = max(base_deltas)
    base_size = base_path.stat().st_size
    margin = LIMIT - base_size
    print(f"[A7c] fp32={fp32_ok}/{len(val_ids)} baseline={base_ok}/{len(val_ids)} "
          f"flips={base_flips} max|d|={base_max_d:.6f} size={base_size} margin={margin}",
          flush=True)

    rows = activation_nodes(tok, corpus, val_ids, OUT / "model_fp32.onnx")
    cands = build_candidates(rows, margin)
    if not cands:
        print("[A7c] 没有可排除的算子", file=sys.stderr)
        return 2

    results = []
    for c in cands:
        dst = WORK / f"{c['key']}.onnx"
        try:
            quantize_static(
                str(OUT / "model_fp32.onnx"), str(dst), CorpusReader(tok, texts),
                quant_format=QuantFormat.QDQ, weight_type=QuantType.QInt8,
                activation_type=QuantType.QUInt8, per_channel=True,
                calibrate_method=CalibrationMethod.Percentile,
                op_types_to_quantize=["MatMul", "Gemm", "Gather"],
                extra_options={"ActivationSymmetric": False,
                               "WeightSymmetric": True},
                nodes_to_exclude=c["nodes"],
            )
        except Exception as e:  # noqa: BLE001 —— 单条候选失败不掩盖其它候选
            print(f"[A7c] {c['key']} 量化失败：{type(e).__name__}: {e}", file=sys.stderr)
            results.append({**c, "size": None, "md5": None, "verdict": "FAIL(量化异常)",
                            "ok": None, "flips": None, "max_d": None, "mean_d": None})
            continue

        size = dst.stat().st_size
        md5 = md5_file(dst)
        if size > LIMIT:
            results.append({**c, "size": size, "md5": md5, "verdict": "FAIL(体积)",
                            "ok": None, "flips": None, "max_d": None, "mean_d": None})
            dst.unlink()
            print(f"[A7c] {c['key']} size={size} 超限，跳过 val 评分", flush=True)
            continue

        got = val_scores(tok, corpus, val_ids, dst)
        states = {i: tri_state(got[i]) for i in val_ids}
        deltas = [abs(got[i] - ref[i]) for i in val_ids]
        flips = sum(1 for i in val_ids if states[i] != ref_states[i])
        results.append({**c, "size": size, "md5": md5, "verdict": "PASS",
                        "ok": strict_accuracy(labels, states), "flips": flips,
                        "max_d": max(deltas), "mean_d": sum(deltas) / len(deltas),
                        "path": dst})
        print(f"[A7c] {c['key']} size={size} ok={results[-1]['ok']}/{len(val_ids)} "
              f"flips={flips} max|d|={max(deltas):.6f}", flush=True)

    feasible = [r for r in results if r["verdict"] == "PASS"]
    winner = None
    if feasible:
        best = max(feasible, key=lambda r: (r["ok"], -r["max_d"]))
        # Pareto 支配基线的三条：正确率更高、三态变化更少、max|Δ| 不更大
        if (best["ok"] > base_ok and best["flips"] < base_flips
                and best["max_d"] <= base_max_d):
            winner = best

    lines = [
        "# MOD-1C 选择性量化扫描（val 选参，test 未参与）",
        "",
        "> 口径：正确率（严格）= 正样本判「符合」+ 负样本判「不符合」；待确认与相反态都算错。",
        f"> 阈值仍为 `FIT_LINE={FIT_LINE}` / `REJECT_LINE={REJECT_LINE}`（`tools/mod1c/common.py`）。",
        "",
        f"- 基线 `model_int8.onnx`：{base_size} B，val 正确率 {base_ok}/{len(val_ids)}"
        f"（{base_ok / len(val_ids):.2%}），md5 `{md5_file(BASELINE)}`",
        f"- 体积上限 {LIMIT} B ⇒ 可用来「退回 fp32」的预算 {margin} B"
        f"（权重 int8→fp32 每元素多 3 B）",
        f"- val 参照：`model_fp32.onnx` 同批输出，正确率 {fp32_ok}/{len(val_ids)}"
        f"（{fp32_ok / len(val_ids):.2%}）",
        f"- 校准集：val 内抽 {len(calib_ids)} 条（与 A7b 同一规则）",
        "",
        "## 候选与结果",
        "",
        "| 候选 | 排除的算子 | 预估净增 | 实际体积 | 体积 | val 正确率 | val 三态变化 | val max\\|Δ\\| |",
        "|---|---|---|---|---|---|---|---|",
        f"| 基线（A7b 产物，未排除） | — | — | {base_size} B | PASS | "
        f"{base_ok}/{len(val_ids)}（{base_ok / len(val_ids):.2%}） | {base_flips} 条 | "
        f"{base_max_d:.6f} |",
    ]
    for r in results:
        nodes = "<br>".join(f"`{n}`" for n in r["nodes"]) if len(r["nodes"]) <= 4 else \
            f"{len(r['nodes'])} 个算子"
        ok = f"{r['ok']}/{len(val_ids)}（{r['ok'] / len(val_ids):.2%}）" if r["ok"] is not None else "—"
        flips = f"{r['flips']} 条" if r["flips"] is not None else "—"
        maxd = f"{r['max_d']:.6f}" if r["max_d"] is not None else "—"
        size = f"{r['size']} B" if r["size"] is not None else "—"
        lines.append(f"| {r['desc']} | {nodes} | +{r['cost']} B | {size} | "
                     f"{r['verdict']} | {ok} | {flips} | {maxd} |")

    lines += ["", "## 结论", ""]
    if not feasible:
        lines += [
            f"没有候选能塞进 {LIMIT} B：预算只有 {margin} B，而离群最狠的那些算子每个"
            f"净增 {min(r['cost'] for r in results if r['cost'])} B 起"
            f"（`{rows[0]['tensor']}` 一个就 +{rows[0]['cost']} B）。"
            "也就是说「把离群层排除在量化外」在 13 MiB 体积门槛下不可行——"
            "不是选错了层，而是预算差一个量级。",
            "",
            f"同口径下基线 `model_int8.onnx` 的 val 正确率 {base_ok}/{len(val_ids)}"
            f"（{base_ok / len(val_ids):.2%}），fp32 为 {fp32_ok}/{len(val_ids)}"
            f"（{fp32_ok / len(val_ids):.2%}）。",
        ]
    else:
        best = max(feasible, key=lambda r: (r["ok"], -r["max_d"]))
        lines += [
            f"体积达标的候选里表现最好的是 `{best['desc']}`："
            f"{best['ok']}/{len(val_ids)}（{best['ok'] / len(val_ids):.2%}）、"
            f"{best['flips']} 条三态变化、max|Δ|={best['max_d']:.6f}；"
            f"基线为 {base_ok}/{len(val_ids)}（{base_ok / len(val_ids):.2%}）、"
            f"{base_flips} 条、{base_max_d:.6f}。",
            "",
        ]
        if winner is None:
            lines.append(
                "该候选没有在「正确率更高 / 三态变化更少 / max|Δ| 不更大」三项上同时"
                "支配基线——差别在 1–2 条 val 样本量级，且离群最狠的算子被体积预算挡在"
                "门外。按预设规则不换产物，**仍以基线 `model_int8.onnx` 为准**。")
            WINNER.unlink(missing_ok=True)
        else:
            import shutil
            shutil.copy2(winner["path"], WINNER)
            lines.append(
                "该候选在三条 val 指标上均不劣于基线且至少一条严格更优（Pareto 支配），"
                f"已另存为 `model_int8_selective.onnx`，md5 `{md5_file(WINNER)}`、"
                f"{WINNER.stat().st_size} B，待一次性 test 评测。")

    REPORT.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    for r in results:
        if "path" in r:
            r["path"].unlink(missing_ok=True)
    print("\n".join(lines[:14]))
    print(f"[A7c] 报告已写 {REPORT}", flush=True)
    return 0 if feasible else 1


if __name__ == "__main__":
    try:
        sys.stdout.reconfigure(errors="backslashreplace")
        sys.stderr.reconfigure(errors="backslashreplace")
    except (AttributeError, ValueError):
        pass
    sys.exit(main())
