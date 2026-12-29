"""MOD-1C：把 ckpt/best 导成 opset 17、全动态轴的 fp32 ONNX，并做 torch/ORT 对齐。"""

import json
import sys
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
import torch
import transformers
from transformers import AutoModelForSequenceClassification, AutoTokenizer

sys.path.insert(0, str(Path(__file__).resolve().parent))
from common import MOD1_MAX_CHARS

OUT = Path(r"C:/tmp/mod1c")

EXPECTED_OPSET = 17
N_ALIGN = 20
MAX_DELTA_LIMIT = 1e-4
INPUT_NAMES = ("input_ids", "attention_mask", "token_type_ids")


def load_rows() -> dict[int, str]:
    rows = {}
    lines = (OUT / "corpus.tsv").read_text(encoding="utf-8").splitlines()
    for line in lines[1:]:
        # text 里可能含制表符，只切前三列
        i, _label, text = line.split("\t", 2)
        rows[int(i)] = text
    return rows


def softmax_p1(logits: np.ndarray) -> float:
    z = logits.astype(np.float64)
    z = z - z.max()
    e = np.exp(z)
    return float(e[1] / e.sum())


def export(output: Path, rows: dict[int, str], alignment_ids: list[int]) -> int:
    base = str(output / "ckpt" / "best")
    dst = output / "model_fp32.onnx"
    tok = AutoTokenizer.from_pretrained(base)
    model = AutoModelForSequenceClassification.from_pretrained(base).eval()

    dummy = tok("红军长征的故事", return_tensors="pt", max_length=16,
                truncation=True, padding="max_length")
    missing = [k for k in INPUT_NAMES if k not in dummy]
    if missing:
        print(f"tokenizer 未返回 {missing}，停手（不许手造 token_type_ids）")
        return 2

    # ModelOutput 会被 TorchScript 导出成 dict；关掉只影响返回值形态，不动结构和权重
    model.config.return_dict = False

    with torch.no_grad():
        torch.onnx.export(
            model,
            tuple(dummy[k] for k in INPUT_NAMES),
            str(dst),
            input_names=list(INPUT_NAMES),
            output_names=["logits"],
            opset_version=EXPECTED_OPSET,
            dynamic_axes={
                "input_ids": {0: "batch", 1: "seq"},
                "attention_mask": {0: "batch", 1: "seq"},
                "token_type_ids": {0: "batch", 1: "seq"},
                "logits": {0: "batch"},
            },
        )

    opset = onnx.load(str(dst)).opset_import[0].version
    assert opset == EXPECTED_OPSET, f"实测 opset={opset}，期望 {EXPECTED_OPSET}"
    onnx.checker.check_model(str(dst))

    sess = ort.InferenceSession(str(dst), providers=["CPUExecutionProvider"])
    io_lines = [f"inputs={[(i.name, i.shape) for i in sess.get_inputs()]}",
                f"outputs={[(o.name, o.shape) for o in sess.get_outputs()]}"]
    for line in io_lines:
        print(line)

    diffs, ids = [], []
    with torch.no_grad():
        for i in alignment_ids[:N_ALIGN]:
            batch = tok(rows[i], truncation=True, max_length=MOD1_MAX_CHARS, return_tensors="pt")
            ref = torch.softmax(model(**batch)[0], -1)[0, 1].item()
            got = sess.run(None, {k: batch[k].numpy().astype(np.int64) for k in INPUT_NAMES})[0]
            diffs.append(abs(softmax_p1(got[0]) - ref))
            ids.append(i)

    assert len(diffs) == N_ALIGN, f"对齐样本数 {len(diffs)} != {N_ALIGN}"

    max_delta = max(diffs)
    mean_delta = sum(diffs) / len(diffs)

    lines = [
        f"max_delta={max_delta:.9e}",
        f"mean_delta={mean_delta:.9e}",
        f"n_deltas={len(diffs)}",
        f"torch={torch.__version__}",
        f"onnx={onnx.__version__}",
        f"onnxruntime={ort.__version__}",
        f"transformers={transformers.__version__}",
        f"opset={opset}",
    ]
    lines += [f"delta\t{i}\t{d:.9e}" for i, d in zip(ids, diffs)]
    (output / "fp32_alignment.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")

    print(f"torch={torch.__version__} onnx={onnx.__version__} onnxruntime={ort.__version__}")
    print(f"opset={opset} (asserted == {EXPECTED_OPSET})")
    print(f"n_deltas={len(diffs)} max_delta={max_delta:.9e} mean_delta={mean_delta:.9e}")

    if max_delta > MAX_DELTA_LIMIT:
        for i, d in zip(ids, diffs):
            print(f"  delta id={i} {d:.9e}  {rows[i][:40]}")
        worst = int(np.argmax(diffs))
        print(f"最大 id={ids[worst]} text={rows[ids[worst]][:40]}")
        print("max_delta 超过 1e-4，停手报数")
        return 1
    return 0


def main() -> int:
    split = json.loads((OUT / "split.json").read_text(encoding="utf-8"))
    return export(OUT, load_rows(), split["test"])


if __name__ == "__main__":
    try:
        sys.stdout.reconfigure(errors="backslashreplace")
    except Exception:
        pass
    sys.exit(main())
