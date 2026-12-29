"""MOD-1C Task A8：生成 Kotlin 侧一致性夹具（Python 侧为唯一真值）。

从 ``corpus.tsv`` 固定种子抽 50 条，逐条落四类期望值：
  raw         原文（Tab/换行替换为空格，保证 TSV 单行可逆读）
  clean       ``common.clean("", raw, 384, False)`` 的清洗结果
  chars       清洗后有效字符数（Kotlin ``effectiveChars`` 的对拍对象）
  input_ids   分词器 ``truncation=True, max_length=384`` 的 id 序列（含 [CLS]/[SEP]）
  fit         随包 INT8 模型在该条上的 softmax(logits)[1]，6 位小数

只读 ``corpus.tsv`` / ``ckpt/best`` / ``model_int8.onnx``，只写
``app/src/test/resources/mod1/parity.tsv``。
"""

import random
import sys
from pathlib import Path

import numpy as np
import onnxruntime as ort
from transformers import AutoTokenizer

sys.path.insert(0, str(Path(__file__).resolve().parent))
from common import MOD1_MAX_CHARS, clean

REPO = Path(__file__).resolve().parents[2]
OUT = Path(r"C:/tmp/mod1c")
CORPUS = OUT / "corpus.tsv"
CKPT = OUT / "ckpt" / "best"
MODEL = OUT / "model_int8.onnx"
DEST = REPO / "app" / "src" / "test" / "resources" / "mod1" / "parity.tsv"

SEED = 20261029
N = 50
INPUT_NAMES = ("input_ids", "attention_mask", "token_type_ids")


def write_fixture(rows: list[str], ckpt: Path, model: Path, dest: Path) -> int:
    if len(rows) < N:
        raise ValueError(f"corpus 只有 {len(rows)} 行，不足 {N} 条")
    picked = random.Random(SEED).sample(rows, N)

    tok = AutoTokenizer.from_pretrained(str(ckpt))
    sess = ort.InferenceSession(str(model), providers=["CPUExecutionProvider"])

    dest.parent.mkdir(parents=True, exist_ok=True)
    sanitized = 0
    with dest.open("w", encoding="utf-8", newline="\n") as f:
        f.write("raw\tclean\tchars\tinput_ids\tfit\n")
        for raw in picked:
            shown = raw.replace("\t", " ").replace("\n", " ").replace("\r", " ")
            sanitized += shown != raw
            text, chars = clean("", raw, MOD1_MAX_CHARS, False)
            if "\t" in text or "\n" in text or "\r" in text:
                # clean 只做截断/剥标记，不产换行；真出现说明清洗结果会让 TSV 断列，
                # 此时宁可不写夹具，也不留一份列数不可逆的样本。
                raise ValueError(f"清洗结果含 Tab/换行，无法逐列落盘：{text[:40]!r}")
            ids = tok(text, truncation=True, max_length=MOD1_MAX_CHARS)["input_ids"]
            batch = tok(text, truncation=True, max_length=MOD1_MAX_CHARS,
                        return_tensors="np")
            logits = sess.run(None, {k: batch[k].astype(np.int64)
                                     for k in INPUT_NAMES})[0][0]
            e = np.exp(logits - logits.max())
            fit = float(e[1] / e.sum())
            f.write("\t".join([shown, text.replace("\t", " "), str(chars),
                               ",".join(map(str, ids)), f"{fit:.6f}"]) + "\n")

    print(f"[A8] {N} 条 → {dest}；raw 含 Tab/换行被替换的 {sanitized} 条")
    return 0


def main() -> int:
    rows = [line.split("\t", 2)[2]
            for line in CORPUS.read_text(encoding="utf-8").splitlines()[1:]]
    return write_fixture(rows, CKPT, MODEL, DEST)


if __name__ == "__main__":
    try:
        sys.stdout.reconfigure(errors="backslashreplace")
        sys.stderr.reconfigure(errors="backslashreplace")
    except (AttributeError, ValueError):
        pass
    sys.exit(main())
