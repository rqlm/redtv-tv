"""MOD-1C Task A7：INT8 动态量化与三条门槛。

只读 ``C:/tmp/mod1c/model_fp32.onnx``、``corpus.tsv``、``split.json``、``test_pred.tsv``
与 ``ckpt/best``（分词器）；只写 ``model_int8.onnx`` 与 ``quant_report.md``。

fp32 分值口径：本文件**不重新推理 fp32 模型**，``fp32`` 列直接取自 A5 的一次性评测
``test_pred.tsv``（PyTorch 预测）。A6 已实测 torch 与 ONNX fp32 的 max_delta 为 6.79e-08
（≤1e-4），故用该列与 INT8 输出比较成立。

门槛（spec §5.4，取值不在此处可调）：
  1. 体积 ≤ 13 MiB（13 * 1024 * 1024 = 13,631,488 B）；
  2. max|Δ| ≤ 0.02（|INT8 softmax(p=1) - fp32|）；
  3. 三态变化 == 0（``common.tri_state`` 的 0/1/2 翻转条数）。

量化参数必须与 Gather 探针（``GATHER_OK 13043783``）完全一致，否则体积读数不可比：
``QuantType.QInt8`` + ``per_channel=True`` + ``["MatMul", "Gemm", "Gather"]`` +
``extra_options={"MatMulConstBOnly": True}``。

前置条件（任一不满足即 exit 2，不写任何产物）：``test_pred.tsv`` 的 id 集合与
``split.json["test"]`` 完全相等且无重复（**不写死条数**——换 seed 后分母已变）、
每条 id 都在 ``corpus.tsv`` 里、分词器必须返回 ``token_type_ids``（缺失就停手，
不许手造全 0 张量）。

退出码：
  0  三条门槛全绿，报告已写
  1  任一门槛未达标，报告照写（不改门槛、不换测试集、不重跑取好看的那次）
  2  前置条件不满足或量化本身失败，未写任何产物
"""

import hashlib
import json
import sys
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
from onnxruntime.quantization import QuantType, quantize_dynamic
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
REPORT = OUT / "quant_report.md"

LIMIT = 13 * 1024 * 1024          # 13 MiB = 13,631,488 B
DELTA = 0.02
INPUT_NAMES = ("input_ids", "attention_mask", "token_type_ids")
STATE_NAMES = {0: "不符合", 1: "符合", 2: "待确认"}

EXIT_OK, EXIT_GATE_FAIL, EXIT_PRECONDITION = 0, 1, 2


def md5_file(path: Path) -> str:
    h = hashlib.md5()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def load_corpus() -> dict[int, str]:
    """读 corpus.tsv（只读）。text 可能含制表符，只切前三列。"""
    lines = CORPUS.read_text(encoding="utf-8").splitlines()
    header = lines[0].split("\t")
    if header != ["id", "label", "text"]:
        raise ValueError(f"corpus.tsv 表头不符：{header}")
    rows: dict[int, str] = {}
    for line in lines[1:]:
        i, _label, text = line.split("\t", 2)
        key = int(i)
        if key in rows:
            raise ValueError(f"corpus.tsv id 重复：{key}")
        rows[key] = text
    return rows


def load_test_ids() -> list[int]:
    split = json.loads(SPLIT.read_text(encoding="utf-8"))
    test = split.get("test")
    if not isinstance(test, list) or not test:
        raise ValueError("split.json 的 test 缺失或为空")
    ids = [int(i) for i in test]
    if len(set(ids)) != len(ids):
        raise ValueError(f"split.json test 内有重复 id：{len(ids) - len(set(ids))} 个")
    return ids


def load_fp32(test_ids: list[int], corpus: dict[int, str]) -> dict[int, tuple[float, int]]:
    """读 A5 的 test_pred.tsv，并断言它与 split.json 的 test 是同一批 id。

    分母以 split.json 为准，不写死条数：换 seed 重切后数量会变，字面量一钉就错。
    """
    lines = PRED.read_text(encoding="utf-8").splitlines()
    header = lines[0].split("\t")
    if header != ["id", "label", "fit", "state"]:
        raise ValueError(f"test_pred.tsv 表头不符：{header}")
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


def initializer_census(path: Path) -> dict[str, int]:
    """统计 ONNX 初始化器的数据类型分布（含子图），证明权重确实被量化。"""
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


def main() -> int:
    # ---- 前置条件：全部检查完才允许写产物 ----
    try:
        corpus = load_corpus()
        test_ids = load_test_ids()
        fp32 = load_fp32(test_ids, corpus)
        if not SRC.is_file():
            raise FileNotFoundError(f"缺少 {SRC}")
        if not BASE.is_dir():
            raise FileNotFoundError(f"缺少分词器目录 {BASE}")

        tok = AutoTokenizer.from_pretrained(str(BASE))
        probe = tok("红军长征的故事", truncation=True, max_length=MOD1_MAX_CHARS,
                    return_tensors="np")
        missing = [k for k in INPUT_NAMES if k not in probe]
        if missing:
            raise ValueError(f"分词器未返回 {missing}，停手（不许手造 token_type_ids）")
        fp32_md5 = md5_file(SRC)
        fp32_size = SRC.stat().st_size
    except (OSError, ValueError, KeyError) as e:
        print(f"[A7] 前置条件不满足，未写任何产物：{e}", file=sys.stderr)
        return EXIT_PRECONDITION

    print(f"[A7] test={len(test_ids)} fp32={fp32_size} B md5={fp32_md5}", flush=True)
    print(f"[A7] quant=dynamic QInt8 per-channel (MatMul,Gemm,Gather) "
          f"MatMulConstBOnly=True", flush=True)

    # ---- 量化：参数与 Gather 探针逐字一致 ----
    try:
        quantize_dynamic(str(SRC), str(DST), weight_type=QuantType.QInt8, per_channel=True,
                         op_types_to_quantize=["MatMul", "Gemm", "Gather"],
                         extra_options={"MatMulConstBOnly": True})
    except Exception as e:  # noqa: BLE001 —— 量化失败即停手，不留半份产物
        DST.unlink(missing_ok=True)
        print(f"[A7] 量化失败，未写任何产物：{type(e).__name__}: {e}", file=sys.stderr)
        return EXIT_PRECONDITION

    size = DST.stat().st_size
    int8_md5 = md5_file(DST)
    census = initializer_census(DST)
    n_int8 = census.get("INT8", 0)
    n_float = census.get("FLOAT", 0)

    # ---- INT8 推理：输入全部来自分词器，不手造任何张量 ----
    sess = ort.InferenceSession(str(DST), providers=["CPUExecutionProvider"])
    sess_inputs = {i.name for i in sess.get_inputs()}
    absent = [k for k in INPUT_NAMES if k not in sess_inputs]
    if absent:
        DST.unlink(missing_ok=True)
        print(f"[A7] INT8 模型缺少输入 {absent}，停手", file=sys.stderr)
        return EXIT_PRECONDITION

    outs = []
    deltas: list[float] = []
    flips = 0
    for i in sorted(fp32):
        ref, ref_state = fp32[i]
        b = tok(corpus[i], truncation=True, max_length=MOD1_MAX_CHARS, return_tensors="np")
        got_key = [k for k in INPUT_NAMES if k not in b]
        if got_key:
            DST.unlink(missing_ok=True)
            print(f"[A7] id={i} 分词结果缺少 {got_key}，停手", file=sys.stderr)
            return EXIT_PRECONDITION
        logits = sess.run(None, {k: b[k].astype(np.int64) for k in INPUT_NAMES})[0][0]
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
        "# MOD-1C INT8 动态量化报告",
        "",
        "> **fp32 列出处**：下表的 `fp32` 分值来自 A5 的 PyTorch 预测"
        "（`C:/tmp/mod1c/test_pred.tsv` 的 `fit` 列），**不是** ONNX fp32 模型的输出。"
        "A6 已实测 torch 与 ONNX fp32 的 max_delta = 6.79e-08（≤1e-4），"
        "两者等价，故该比较口径成立。本次**没有**重新推理 fp32。",
        "",
        f"- 源：`model_fp32.onnx`（{fp32_size} B），md5 `{fp32_md5}`",
        f"- 产物：`model_int8.onnx`（{size} B，为源体积的 {size / fp32_size:.1%}），"
        f"md5 `{int8_md5}`",
        f"- 量化配置：opset=17  quant=dynamic QInt8 per-channel (MatMul,Gemm,Gather)，"
        f"`extra_options={{\"MatMulConstBOnly\": True}}`（与 Gather 探针一致）",
        f"- 初始化器（全图，含子图）：INT8 {n_int8} 个 / 仍为 FLOAT {n_float} 个"
        f"（合计 {sum(census.values())} 个）——权重已量化，不是摆设",
        f"- 测试集 {len(deltas)} 条（id 集合已断言与 `split.json[\"test\"]` 完全一致）："
        f"max|Δ|={max_d:.6f}，mean|Δ|={mean_d:.6f}",
        f"- 三态变化：{flips} 条"
        f"（三态取值：0={STATE_NAMES[0]}，1={STATE_NAMES[1]}，2={STATE_NAMES[2]}；"
        f"阈值 FIT_LINE={FIT_LINE} / REJECT_LINE={REJECT_LINE}）",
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
    print(f"[A7] size={size} B md5={int8_md5} max|d|={max_d:.6f} mean|d|={mean_d:.6f} "
          f"flips={flips} int8_init={n_int8} float_init={n_float}", flush=True)
    print(f"[A7] exit={EXIT_OK if ok else EXIT_GATE_FAIL}", flush=True)
    return EXIT_OK if ok else EXIT_GATE_FAIL


if __name__ == "__main__":
    # 控制台可能是 GBK：保留其编码，只把无法表示的字符转义，避免打印中文时崩溃。
    try:
        sys.stdout.reconfigure(errors="backslashreplace")
        sys.stderr.reconfigure(errors="backslashreplace")
    except (AttributeError, ValueError):
        pass
    sys.exit(main())
