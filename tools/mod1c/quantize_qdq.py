"""MOD-1C Task A7b：QDQ 静态量化（val 校准）与同一组三条门槛。

背景：动态量化（见 ``quantize.py``）在测试集上 max|Δ|=0.9456、10 条三态翻转，全部是负样本被顶上去；
归因证明漂移由量化引入（同 10 条 torch == ORT fp32 == test_pred），且不是 Gather 单点。
按 spec §5.4 第 1 条改为 QDQ 静态量化：权重 + 激活都量化，激活尺度用 **val 集**做百分位校准。

口径与门槛（与 ``quantize.py`` 同一组，取值不在此处可调）：
  体积 ≤ 13 MiB；max|Δ| ≤ 0.02；三态变化 == 0。
``fp32`` 列取自 A5 的 ``test_pred.tsv``（PyTorch 预测），不重新推理 fp32。

校准集只允许 ``split.json["val"]``：脚本显式断言 val 与 test 无交集，
避免拿测试集当校准数据（那样门槛就不再是独立验收）。

只读 ``model_fp32.onnx`` / ``corpus.tsv`` / ``split.json`` / ``test_pred.tsv`` / ``ckpt/best``，
只写 ``model_int8.onnx`` 与 ``quant_report_qdq.md``。

退出码：
  0  三条门槛全绿
  1  任一门槛未达标（报告照写，不改门槛、不换测试集、不重跑取好看的那次）
  2  前置条件不满足或量化本身失败，未写任何产物
"""

import hashlib
import json
import sys
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
from onnxruntime.quantization import (CalibrationDataReader, CalibrationMethod,
                                      QuantFormat, QuantType, quantize_static)
from transformers import AutoTokenizer

sys.path.insert(0, str(Path(__file__).resolve().parent))
from common import FIT_LINE, MOD1_MAX_CHARS, REJECT_LINE, tri_state

OUT = Path(r"C:/tmp/mod1c")
BASE = OUT / "ckpt" / "best"
CORPUS = OUT / "corpus.tsv"
SPLIT = OUT / "split.json"
PRED = OUT / "test_pred.tsv"
SRC = OUT / "model_fp32.onnx"
DST = OUT / "model_int8.onnx"
REPORT = OUT / "quant_report_qdq.md"

LIMIT = 13 * 1024 * 1024          # 13 MiB
DELTA = 0.02
CALIB_BATCH = 8
# 校准分位不可配：ORT 1.20 的 Percentile 固定为对称 (0.001, 99.999)，日志每次打印
# "Percentile : (0.0010000000000047748,99.999)"；extra_options["CalibPercentile"]
# 不生效（实测 99.9 与 99.0 两次产物 md5 完全相同）。故不把分位写进报告。
CALIB_DESC = "Percentile（ORT 1.20 固定对称 0.001/99.999）"
# ORT 标定器把**所有样本的激活**留在内存里，注意力张量按 seq² 增长：本机 8 GB 内存下
# 32 条 × 384 token 峰值 3.79 GB（通过），64 条在 4.2 GB 处 bad allocation（失败）。
# 故校准集固定在 val 内抽 32 条，正负各 16、按 token 长度分层，选择规则确定且可复算。
CALIB_SAMPLES = 32
INPUT_NAMES = ("input_ids", "attention_mask", "token_type_ids")
STATE_NAMES = {0: "不符合", 1: "符合", 2: "待确认"}

EXIT_OK, EXIT_GATE_FAIL, EXIT_PRECONDITION = 0, 1, 2


def md5_file(path: Path) -> str:
    h = hashlib.md5()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def load_corpus() -> dict[int, tuple[str, int]]:
    """读 corpus.tsv（只读）。text 可能含制表符，只切前三列。"""
    lines = CORPUS.read_text(encoding="utf-8").splitlines()
    if lines[0].split("\t") != ["id", "label", "text"]:
        raise ValueError(f"corpus.tsv 表头不符：{lines[0][:60]!r}")
    rows: dict[int, tuple[str, int]] = {}
    for line in lines[1:]:
        i, label, text = line.split("\t", 2)
        key = int(i)
        if key in rows:
            raise ValueError(f"corpus.tsv id 重复：{key}")
        rows[key] = (text, int(label))
    return rows


def load_ids(name: str) -> list[int]:
    split = json.loads(SPLIT.read_text(encoding="utf-8"))
    ids_raw = split.get(name)
    if not isinstance(ids_raw, list) or not ids_raw:
        raise ValueError(f"split.json 的 {name} 缺失或为空")
    ids = [int(i) for i in ids_raw]
    if len(set(ids)) != len(ids):
        raise ValueError(f"split.json {name} 内有重复 id：{len(ids) - len(set(ids))} 个")
    return ids


def load_fp32(test_ids: list[int], corpus: dict[int, tuple[str, int]]) -> dict[int, tuple[float, int]]:
    lines = PRED.read_text(encoding="utf-8").splitlines()
    if lines[0].split("\t") != ["id", "label", "fit", "state"]:
        raise ValueError(f"test_pred.tsv 表头不符：{lines[0][:60]!r}")
    rows: dict[int, tuple[float, int]] = {}
    for line in lines[1:]:
        parts = line.split("\t")
        if len(parts) != 4:
            raise ValueError(f"test_pred.tsv 列数不是 4：{line[:40]!r}")
        i, _label, fit, st = parts
        key = int(i)
        if key in rows:
            raise ValueError(f"test_pred.tsv id 重复：{key}")
        p = float(fit)
        if not 0.0 <= p <= 1.0:
            raise ValueError(f"test_pred.tsv id={key} 的 fit 越界：{p}")
        state = int(st)
        if state not in STATE_NAMES:
            raise ValueError(f"test_pred.tsv id={key} 的 state 非 0/1/2：{state}")
        if tri_state(p) != state:
            raise ValueError(f"test_pred.tsv id={key} 的 state 与 common.tri_state 不一致")
        if key not in corpus:
            raise ValueError(f"test_pred.tsv id={key} 不在 corpus.tsv 里")
        rows[key] = (p, state)
    got, want = set(rows), set(test_ids)
    if got != want or len(rows) != len(test_ids):
        raise ValueError(
            f"test_pred.tsv 与 split.json 的 test 不是同一批 id："
            f"pred={len(rows)} test={len(test_ids)} 缺 {sorted(want - got)[:5]} "
            f"多 {sorted(got - want)[:5]}")
    return rows


def select_calibration(val_ids: list[int], corpus: dict[int, tuple[str, int]],
                       tok) -> list[int]:
    """在 val 内按「类别 × token 长度」等距抽 CALIB_SAMPLES 条，规则确定可复算。"""
    per_class = CALIB_SAMPLES // 2
    lengths = {i: len(tok(corpus[i][0], truncation=True,
                          max_length=MOD1_MAX_CHARS)["input_ids"]) for i in val_ids}
    picked: list[int] = []
    for label in (0, 1):
        pool = sorted((i for i in val_ids if corpus[i][1] == label),
                      key=lambda i: (lengths[i], i))
        if len(pool) < per_class:
            raise ValueError(f"val 中 label={label} 只有 {len(pool)} 条，不够 {per_class} 条")
        step = (len(pool) - 1) / (per_class - 1)
        picked += [pool[round(k * step)] for k in range(per_class)]
    if len(set(picked)) != CALIB_SAMPLES:
        raise ValueError(f"校准抽样出现重复：{len(set(picked))} != {CALIB_SAMPLES}")
    return picked


class CorpusReader(CalibrationDataReader):
    """按批喂校准文本；输入张量全部来自分词器。"""

    def __init__(self, tok, texts: list[str]):
        self.batches: list[dict[str, np.ndarray]] = []
        for i in range(0, len(texts), CALIB_BATCH):
            # 必须定长：ORT 会把各批张量堆成同一个数组，批间长度不同会崩
            # （实测 2 批时 ValueError: inhomogeneous shape，34 批时 Transpose 报 bad allocation）
            enc = tok(texts[i:i + CALIB_BATCH], truncation=True, max_length=MOD1_MAX_CHARS,
                      padding="max_length", return_tensors="np")
            self.batches.append({k: enc[k].astype(np.int64) for k in INPUT_NAMES})
        self.pos = 0

    def get_next(self):
        if self.pos >= len(self.batches):
            return None
        b = self.batches[self.pos]
        self.pos += 1
        return b

    def rewind(self):
        self.pos = 0


def initializer_census(path: Path) -> dict[str, int]:
    model = onnx.load(str(path), load_external_data=False)
    counts: dict[str, int] = {}

    def walk(graph) -> None:
        for init in graph.initializer:
            name = onnx.TensorProto.DataType.Name(init.data_type)
            counts[name] = counts.get(name, 0) + 1
        for node in graph.node:
            for attr in node.attribute:
                if attr.type == onnx.AttributeProto.GRAPH:
                    walk(attr.g)
                elif attr.type == onnx.AttributeProto.GRAPHS:
                    for sub in attr.graphs:
                        walk(sub)

    walk(model.graph)
    return counts


def softmax_p1(logits: np.ndarray) -> float:
    z = logits.astype(np.float64)
    z = z - z.max()
    e = np.exp(z)
    return float(e[1] / e.sum())


def quantize(src: Path, dst: Path, reader: CorpusReader):
    quantize_static(
        str(src), str(dst), reader,
        quant_format=QuantFormat.QDQ,
        weight_type=QuantType.QInt8,
        activation_type=QuantType.QUInt8,
        per_channel=True,
        calibrate_method=CalibrationMethod.Percentile,
        op_types_to_quantize=["MatMul", "Gemm", "Gather"],
        extra_options={"ActivationSymmetric": False, "WeightSymmetric": True},
    )


def main() -> int:
    try:
        corpus = load_corpus()
        test_ids = load_ids("test")
        val_ids = load_ids("val")
        overlap = set(test_ids) & set(val_ids)
        if overlap:
            raise ValueError(f"val 与 test 重叠 {len(overlap)} 个 id，校准会污染验收，停止")
        missing = [i for i in val_ids if i not in corpus]
        if missing:
            raise ValueError(f"val 有 {len(missing)} 个 id 不在 corpus.tsv：{missing[:5]}")
        fp32 = load_fp32(test_ids, corpus)
        if not SRC.is_file():
            raise FileNotFoundError(f"缺少 {SRC}")
        if not BASE.is_dir():
            raise FileNotFoundError(f"缺少分词器目录 {BASE}")

        tok = AutoTokenizer.from_pretrained(str(BASE))
        probe = tok("红军长征的故事", truncation=True, max_length=MOD1_MAX_CHARS,
                    return_tensors="np")
        absent = [k for k in INPUT_NAMES if k not in probe]
        if absent:
            raise ValueError(f"分词器未返回 {absent}，停手（不许手造 token_type_ids）")
        calib_ids = select_calibration(val_ids, corpus, tok)
        fp32_md5 = md5_file(SRC)
        fp32_size = SRC.stat().st_size
    except (OSError, ValueError, KeyError) as e:
        print(f"[A7b] 前置条件不满足，未写任何产物：{e}", file=sys.stderr)
        return EXIT_PRECONDITION

    print(f"[A7b] calib={len(calib_ids)}/{len(val_ids)}(val) test={len(test_ids)} "
          f"fp32={fp32_size} B md5={fp32_md5}", flush=True)

    reader = CorpusReader(tok, [corpus[i][0] for i in calib_ids])
    try:
        quantize(SRC, DST, reader)
    except Exception as e:  # noqa: BLE001 —— 量化失败即停手，不留半份产物
        DST.unlink(missing_ok=True)
        print(f"[A7b] 量化失败，未写任何产物：{type(e).__name__}: {e}", file=sys.stderr)
        return EXIT_PRECONDITION

    size = DST.stat().st_size
    int8_md5 = md5_file(DST)
    census = initializer_census(DST)
    n_int8 = census.get("INT8", 0)
    n_float = census.get("FLOAT", 0)
    opset = onnx.load(str(DST), load_external_data=False).opset_import[0].version

    sess = ort.InferenceSession(str(DST), providers=["CPUExecutionProvider"])
    sess_inputs = [i.name for i in sess.get_inputs()]
    absent = [k for k in INPUT_NAMES if k not in sess_inputs]
    if absent:
        DST.unlink(missing_ok=True)
        print(f"[A7b] INT8 模型缺少输入 {absent}，停手", file=sys.stderr)
        return EXIT_PRECONDITION

    outs = []
    deltas: list[float] = []
    flips = 0
    for i in sorted(fp32):
        ref, ref_state = fp32[i]
        enc = tok(corpus[i][0], truncation=True, max_length=MOD1_MAX_CHARS, return_tensors="np")
        logits = sess.run(None, {k: enc[k].astype(np.int64) for k in INPUT_NAMES})[0][0]
        p = softmax_p1(logits)
        d = abs(p - ref)
        st = tri_state(p)
        deltas.append(d)
        if st != ref_state:
            flips += 1
        outs.append((i, ref, p, d, ref_state, st))

    max_d = max(deltas)
    mean_d = sum(deltas) / len(deltas)
    size_ok = size <= LIMIT
    delta_ok = max_d <= DELTA
    flip_ok = flips == 0
    ok = size_ok and delta_ok and flip_ok

    def verdict(b: bool) -> str:
        return "PASS" if b else "FAIL"

    lines = [
        "# MOD-1C INT8 QDQ 静态量化报告",
        "",
        "> **fp32 列出处**：下表 `fp32` 分值来自 A5 的 PyTorch 预测（`test_pred.tsv` 的 `fit` 列），"
        "不是 ONNX fp32 的输出；A6 已实测两者 max_delta = 6.79e-08，口径成立。本次未重新推理 fp32。",
        "> **校准集**：`split.json[\"val\"]` 内按「类别 × token 长度」等距抽 "
        f"{len(calib_ids)} 条（脚本断言与 test 零交集），{CALIB_DESC}；"
        "未使用任何测试样本做校准。",
        "",
        f"- 源：`model_fp32.onnx`（{fp32_size} B），md5 `{fp32_md5}`，opset 17",
        f"- 产物：`model_int8.onnx`（{size} B，为源体积的 {size / fp32_size:.1%}），"
        f"md5 `{int8_md5}`，opset {opset}",
        f"- 量化配置：QDQ 静态，权重 QInt8 per-channel + 激活 QUInt8，"
        f"op_types=[MatMul, Gemm, Gather]，校准 {CALIB_DESC}"
        f"（val 抽 {len(calib_ids)}/{len(val_ids)} 条）",
        f"- 初始化器（全图，含子图）：INT8 {n_int8} 个 / 仍为 FLOAT {n_float} 个"
        f"（合计 {sum(census.values())} 个）",
        f"- 测试集 {len(deltas)} 条（id 集合已断言与 `split.json[\"test\"]` 完全一致）："
        f"max|Δ|={max_d:.6f}，mean|Δ|={mean_d:.6f}",
        f"- 三态变化：{flips} 条（阈值 FIT_LINE={FIT_LINE} / REJECT_LINE={REJECT_LINE}）",
        "",
        "## 三条门槛",
        "",
        "| 门槛 | 读数 | 判据 | 结果 |",
        "|---|---|---|---|",
        f"| 体积 | {size} B | ≤ {LIMIT} B（13 MiB） | {verdict(size_ok)} |",
        f"| 分值漂移 | max\\|Δ\\| = {max_d:.6f} | ≤ {DELTA} | {verdict(delta_ok)} |",
        f"| 三态变化 | {flips} 条 | == 0 | {verdict(flip_ok)} |",
        "",
        f"**总判：{verdict(ok)}**",
        "",
        "## 逐条明细",
        "",
        "| id | fp32 | int8 | \\|Δ\\| | 三态(fp32→int8) |",
        "|---|---|---|---|---|",
    ]
    for i, a, b2, d, s1, s2 in outs:
        lines.append(f"| {i} | {a:.6f} | {b2:.6f} | {d:.6f} | {s1}→{s2} |")

    REPORT.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    print("\n".join(lines[:12]))
    print(f"[A7b] size={size} B md5={int8_md5} max|d|={max_d:.6f} mean|d|={mean_d:.6f} "
          f"flips={flips} int8_init={n_int8} float_init={n_float} opset={opset}", flush=True)
    print(f"[A7b] exit={EXIT_OK if ok else EXIT_GATE_FAIL}", flush=True)
    return EXIT_OK if ok else EXIT_GATE_FAIL


if __name__ == "__main__":
    try:
        sys.stdout.reconfigure(errors="backslashreplace")
        sys.stderr.reconfigure(errors="backslashreplace")
    except (AttributeError, ValueError):
        pass
    sys.exit(main())
