# MOD-1C 模型管线 Implementation Plan（计划 A / 共两份）

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 用两份 xlsx 训练 ELECTRA-small 二分类模型，导出 ONNX、量化到 INT8（≤13 MB），产出一套经门禁验证的资产（`model_int8.onnx` / `vocab.txt` / 夹具 / 量化报告），供计划 B 接入 app。

**Architecture:** Python 侧独立管线，源码入库到 `tools/mod1c/`，中间件与产物落在 `C:/tmp/mod1c/`；只把「要随包走的三件」拷进仓库。清洗规则与 app 的 `FilterFeatures` 同顺序（但不剥片名、截 384），一致性由 Python 生成的 `parity.tsv` 反向钉住 Kotlin 实现。测试集只在最终报数时跑一次。

**Tech Stack:** Miniconda（用户级，Python 3.11）、PyTorch（CPU）、Hugging Face Transformers、ONNX、onnxruntime、openpyxl。

**Spec:** `docs/superpowers/specs/2026-10-29-mod1c-onnx-electra-design.md`

## Global Constraints

- 红线：非红色主题一律不收；「在片单」≠保留理由；内容裁决权在用户，脚本只产清单不替人判。
- 阈值 `0.85 / 0.25` 写死在评分侧的常量里，**不参与训练搜索**；达不到 D10 只能重训或改超参，不许动阈值、不许改分母。
- 测试集只在计划 A 的 A5 跑一次；A7 的量化回归复用 A5 落盘的测试集预测，不重训、不重切分。
- 生成件不许手改：`mod1_corpus.tsv`、`label_review.tsv`、`parity.tsv`、`quant_report.md`、`train_report.md` 全部由脚本写出；人手只填 `label_review.tsv` 的 `verdict` / `reason` 两列。
- 数据源只读：`D:/Users/Desktop/zhengmian.xlsx`、`D:/Users/Desktop/fumian.xlsx`；任何脚本不得写回桌面文件。
- 网络与依赖：装依赖时联网，装完必须能离线跑（本机 `./gradlew` 一律 `--offline`）；不许改系统 PATH。
- **脚本落点需先获批**（本条与既有记忆约束冲突）：训练管线必须有多份 Python 源码，计划把它们作为**版本化源码**放 `tools/mod1c/`，而不是 `C:/tmp` 的临时件。执行前 A1 Step 1 必须先向用户报备并取得放行；未放行则整份计划停在此处。
- git：未经明确要求不 `push`、不打 tag、不改 git config；提交用 `git -c user.name=redtv-dev -c user.email=dev@redtv.local`，只按名 add。
- 汇报一律中文；串行执行，不并发跑训练与 Gradle。

---

## 文件结构

| 路径 | 责任 |
|---|---|
| `tools/mod1c/README.md` | 复现步骤与产物清单（人不看代码也能重跑） |
| `tools/mod1c/requirements.txt` | 钉死版本 |
| `tools/mod1c/common.py` | 清洗（与 app 同序）、UTF-16 截断、有效字符数、三态判定 |
| `tools/mod1c/prep.py` | 读 xlsx → 清洗 → 复核清单 → 分层切分 → `corpus.tsv` |
| `tools/mod1c/train.py` | 训练 + 早停，产出 checkpoint 与 `train_report.md` |
| `tools/mod1c/evaluate.py` | 测试集一次性评测（D10 两条门槛） |
| `tools/mod1c/export_onnx.py` | opset 17 + 动态轴导出，fp32 对齐 |
| `tools/mod1c/quantize.py` | INT8 动态量化 + 三条量化门槛 + `quant_report.md` |
| `tools/mod1c/make_parity_fixture.py` | 50 条清洗文本 + input_ids + 期望分 → `parity.tsv` |
| `app/src/main/assets/mod1/model_int8.onnx` | 随包模型（A7 产出，A8 拷入） |
| `app/src/main/assets/mod1/vocab.txt` | 随包词表 |
| `app/src/test/resources/mod1/parity.tsv` | 计划 B 的 Kotlin 一致性夹具 |
| `docs/superpowers/specs/evidence/2026-10-29-mod1c/` | `train_report.md`、`quant_report.md`、`artifact_manifest.txt` |

---

### Task A1: 环境、目录与数据闸

**Files:**
- Create: `tools/mod1c/README.md`
- Create: `tools/mod1c/requirements.txt`
- Create: `C:/tmp/mod1c/`（工作目录，不进仓库）

**Interfaces:**
- Produces: 可执行的 `python`（conda 环境 `mod1c`）与 `C:/tmp/mod1c/` 工作目录；后续任务全部依赖这两个前提。

- [ ] **Step 1: 向用户报备脚本落点并取得放行**

把这句话原样发给用户并等回复：

> 训练需要 8 个 Python 源码文件。既有约定是「不新建脚本文件」，我打算把它们作为版本化源码放 `tools/mod1c/`（可复现、可审查），而不是放 `C:/tmp` 的临时件。中间产物仍落 `C:/tmp/mod1c/`。同意吗？

用户未明确同意前，不执行本计划的任何后续步骤。

- [ ] **Step 2: 安装 Miniconda（用户级，不改 PATH）**

```bash
curl -L -o "$HOME/Downloads/Miniconda3-latest-Windows-x86_64.exe" \
  https://repo.anaconda.com/miniconda/Miniconda3-latest-Windows-x86_64.exe
"$HOME/Downloads/Miniconda3-latest-Windows-x86_64.exe" /InstallationType=JustMe /RegisterPython=0 /S /D=%USERPROFILE%\miniconda3
"$USERPROFILE/miniconda3/Scripts/conda.exe" --version
```

预期：打印 `conda 24.x` 或更高。若下载被网络挡住，先走本机代理 `http://127.0.0.1:7897`（只作用于这一条命令），不得改全局网络配置。

- [ ] **Step 3: 建环境并钉死版本**

`tools/mod1c/requirements.txt`：

```
torch==2.2.2
transformers==4.44.2
onnx==1.16.2
onnxruntime==1.20.0
openpyxl==3.1.5
numpy==1.26.4
```

```bash
"$USERPROFILE/miniconda3/Scripts/conda.exe" create -y -n mod1c python=3.11 -c conda-forge --override-channels
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" -m pip install -r tools/mod1c/requirements.txt
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" -c "import torch,transformers,onnx,onnxruntime,openpyxl;print(torch.__version__,transformers.__version__,onnx.__version__,onnxruntime.__version__)"
```

预期：四个版本号与 `requirements.txt` 一致。本机 conda 26.x 裸 `create` 会因 pkgs/main 等频道 ToS 未接受报 `CondaToSNonInteractiveError`，故用 conda-forge 单通道覆盖。

- [ ] **Step 4: 建工作目录并核对数据行数**

总数、非空简介数、唯一简介数是三个数，必须分开印：负样本表当前 1562 行全部有简介，但其中 17 行是别行的重复（15 组），唯一文本只有 1545 条——与 spec §4.1 的 1545 数值一致、成因不同（spec 记的是「17 行为空」）。训练只认唯一文本，把三个数混成一个会让后面每一处分母都错位。

```bash
mkdir -p /c/tmp/mod1c
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" - <<'PY'
from openpyxl import load_workbook
for name in ["zhengmian", "fumian"]:
    wb = load_workbook(rf"D:/Users/Desktop/{name}.xlsx", read_only=True, data_only=True)
    ws = wb.worksheets[0]
    texts = [str(r[0]) for r in ws.iter_rows(values_only=True)
             if r and r[0] not in (None, "") and str(r[0]).strip()]
    print(name, "total=", len(texts), "non_empty_desc=", len(texts),
          "unique=", len(set(texts)), "dup_extra=", len(texts) - len(set(texts)))
PY
```

预期：`zhengmian total= 1404 non_empty_desc= 1404 unique= 1404 dup_extra= 0`、`fumian total= 1562 non_empty_desc= 1562 unique= 1545 dup_extra= 17`（若与预期不符，**停下来报数**，不要自行改分母；`total` 差 1 时先看是不是表头行被算进去了）。

- [ ] **Step 5: 写 README 并提交**

`tools/mod1c/README.md` 必须写清：四步命令（prep/train/export+quantize/fixture）、每个产物的落点、`C:/tmp/mod1c` 的删除前提（`label_review.tsv` 人工列与 `test_pred.tsv` 不可重建）、**测试集只跑一次**。

```bash
git add tools/mod1c/README.md tools/mod1c/requirements.txt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): 训练管线骨架与依赖钉版"
```

---

### Task A2: 标签复核清单（52 + 20）交用户裁决

**Files:**
- Create: `tools/mod1c/prep.py`（本任务只实现 `--review-list` 子命令）
- Create: `C:/tmp/mod1c/label_review.tsv`（脚本生成，人手只填两列）

**Interfaces:**
- Consumes: A1 的环境与工作目录。
- Produces: `C:/tmp/mod1c/label_review.tsv`，列固定为 `row`、`sha1`、`verdict`、`reason`、`flags`、`text`；A3 的 `prep.py` 读它的 `verdict` 列剔除正样本。

- [ ] **Step 1: 先写失败测试**

`tools/mod1c/test_common.py`（纯 pytest 风格，但用 `unittest` 免装 pytest）：

```python
import unittest
from common import take_utf16, effective_chars, clean

class CleanTest(unittest.TestCase):
    def test_utf16_truncation_never_splits_surrogate(self):
        s = "a" * 383 + "😀"
        out = take_utf16(s, 384)          # 😀 占 2 个 UTF-16 单元
        self.assertEqual(383, len(out))   # 半个代理对被丢弃，不产生乱码

    def test_effective_chars_ignores_punctuation(self):
        self.assertEqual(4, effective_chars("红军，长征！"))

    def test_trailing_year_removed(self):
        text, _ = clean("", "本剧讲述了红军长征的故事 (2021)", 384, False)
        self.assertFalse(text.rstrip().endswith("2021"))

if __name__ == "__main__":
    unittest.main()
```

```bash
cd tools/mod1c && "$USERPROFILE/miniconda3/envs/mod1c/python.exe" -m unittest test_common.py -v
```

预期：`ModuleNotFoundError: No module named 'common'`。

- [ ] **Step 2: 实现 `common.py`**

```python
import re

HTML_TAG = re.compile(r"<[^>]*>")
NUMERIC_ENTITY = re.compile(r"&#(\d+);", re.ASCII)
RESIDUAL_ENTITY = re.compile(r"&[#A-Za-z][A-Za-z0-9]*;", re.ASCII)
TRAILING_YEAR = re.compile(r"\s*[(（]?\d{4}[)）]?$", re.ASCII)
NAMED_ENTITIES = [("&quot;", '"'), ("&amp;", "&"), ("&lt;", "<"),
                  ("&gt;", ">"), ("&apos;", "'"), ("&nbsp;", " ")]
EFFECTIVE = re.compile(r"[\u4e00-\u9fff0-9a-zA-Z]+")

FIT_LINE = 0.85
REJECT_LINE = 0.25
DESC_MIN_CHARS = 30
MOD1_MAX_CHARS = 384


def take_utf16(s: str, n: int) -> str:
    """Kotlin 的 String.take(n) 数的是 UTF-16 code unit，不是码点。"""
    raw = s.encode("utf-16-le", "surrogatepass")[: n * 2]
    return raw.decode("utf-16-le", "ignore")


def _entity(m):
    cp = int(m.group(1))
    if 1 <= cp <= 0xFFFF and not 0xD800 <= cp <= 0xDFFF:
        return chr(cp)
    return " "


def effective_chars(text: str) -> int:
    return sum(len(m.group(0)) for m in EFFECTIVE.finditer(text))


def clean(title: str, raw: str, max_chars: int, strip_title: bool) -> tuple[str, int]:
    text = take_utf16(raw or "", max_chars)
    text = HTML_TAG.sub("", text)
    text = NUMERIC_ENTITY.sub(_entity, text)
    for k, v in NAMED_ENTITIES:
        text = text.replace(k, v)
    text = RESIDUAL_ENTITY.sub(" ", text)
    text = HTML_TAG.sub("", text)
    if strip_title:
        raise NotImplementedError("剥片名只在 Kotlin 侧保留；训练数据没有题名")
    text = TRAILING_YEAR.sub("", text.rstrip())
    return text, effective_chars(text)


def tri_state(fit: float) -> int:
    if fit >= FIT_LINE:
        return 1
    if fit <= REJECT_LINE:
        return 0
    return 2
```

- [ ] **Step 3: 跑到绿**

```bash
cd tools/mod1c && "$USERPROFILE/miniconda3/envs/mod1c/python.exe" -m unittest test_common.py -v
```

预期：`Ran 3 tests ... OK`。

- [ ] **Step 4: 加 `--review-list` 子命令**

`prep.py`：

```python
import argparse, hashlib
from pathlib import Path
from openpyxl import load_workbook
from common import clean, DESC_MIN_CHARS, MOD1_MAX_CHARS

KEYWORDS = ["纪录片", "电影", "抗美援朝", "解放战争"]
RED_WORDS = ["抗日", "抗战", "日军", "八路军", "新四军", "游击"]


def read_column(path: Path) -> list[str]:
    wb = load_workbook(path, read_only=True, data_only=True)
    ws = wb.worksheets[0]
    out = []
    for r in ws.iter_rows(values_only=True):
        v = r[0] if r else None
        if v is None or str(v).strip() == "":
            continue
        out.append(str(v))
    return out


def sha1_12(s: str) -> str:
    return hashlib.sha1(s.encode("utf-8")).hexdigest()[:12]


def review_list(out: Path) -> None:
    rows = read_column(Path(r"D:/Users/Desktop/zhengmian.xlsx"))
    picked = []
    for i, raw in enumerate(rows, start=1):
        text, chars = clean("", raw, MOD1_MAX_CHARS, False)
        if chars < DESC_MIN_CHARS:
            continue
        hit = [k for k in KEYWORDS if k in text]
        if not hit:
            continue
        if any(w in text for w in RED_WORDS):
            continue
        picked.append((i, sha1_12(raw), "", "/".join(hit), text.replace("\t", " ").replace("\n", " ")))

    out.parent.mkdir(parents=True, exist_ok=True)
    with out.open("w", encoding="utf-8", newline="\n") as f:
        f.write("row\tsha1\tverdict\treason\tflags\ttext\n")
        for r in picked:
            f.write("\t".join(map(str, r)) + "\n")
    print(f"候选 {len(picked)} 条 → {out}")


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--review-list", action="store_true")
    ap.add_argument("--out", default=r"C:/tmp/mod1c/label_review.tsv")
    a = ap.parse_args()
    if a.review_list:
        review_list(Path(a.out))
```

```bash
cd tools/mod1c && "$USERPROFILE/miniconda3/envs/mod1c/python.exe" prep.py --review-list
```

预期：打印 `候选 N 条`。spec §4.2 的口径是 52 条；**如果 N ≠ 52，把实际数写进报告并说明差异，不得为了凑 52 调整关键词**。

- [ ] **Step 5: 逐条给建议，交用户裁决（硬停点）**

- 通读 `label_review.tsv` 全部行；
- 在**对话里**给出一张「行号 / 一句话理由 / 建议（符合·过滤·谨慎）」的表；
- 明确说：「这是内容裁决，按规矩由你定；我只给建议。」
- 用户逐条或整批答复后，把结论写回 `verdict`（`keep` / `drop` / `cautious`）与 `reason`。
- **另一件**：从命中关键词但含抗日/抗战字样的 61 行里随机抽 20 行（固定种子 20261029），同样列表交用户确认；抽检结果追加进同一个 tsv，`flags` 列写 `spot20`。

在自己判断完并取得用户答复前，不进入 A3。

- [ ] **Step 6: 落盘复核记录并提交**

```bash
cp /c/tmp/mod1c/label_review.tsv docs/superpowers/specs/evidence/2026-10-29-mod1c/label_review.tsv
git add tools/mod1c/prep.py tools/mod1c/common.py tools/mod1c/test_common.py docs/superpowers/specs/evidence/2026-10-29-mod1c/label_review.tsv
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): 清洗函数与 52+20 复核清单"
```

---

### Task A3: 语料装配与分层切分

**Files:**
- Modify: `tools/mod1c/prep.py`
- Create: `C:/tmp/mod1c/corpus.tsv`、`C:/tmp/mod1c/split.json`

**Interfaces:**
- Consumes: `common.clean`、`label_review.tsv`。
- Produces: `corpus.tsv` 列 `id\tlabel\ttext`（label 1=符合/0=不符合）；`split.json` 形如 `{"train":[id...],"val":[...],"test":[...],"seed":20261029,"dropped_short":N,"dropped_dup":N,"pos":N,"neg":N}`。A4/A5/A7 全部只读这两个文件。
- 数据事实（2026-10-29 实测）：负样本表 1562 行全非空，但同名文本有 17 行冗余（唯一 1545）；正样本 1404 行无重复、无跨类重叠。**全局去重按清洗后文本做**，重复样本跨切分会泄漏进测试集、把指标抬高。

- [ ] **Step 1: 写失败测试（分母与剔除口径）**

`test_common.py` 顶部补 `import unittest`、`from common import take_utf16, effective_chars, clean`、`from prep import keep_eligible, dedup_rows, build_corpus_rows, split_ids`。

```python
class SplitTest(unittest.TestCase):
    def test_short_synopsis_is_dropped_and_counted(self):
        rows = [("短", 1), ("红军长征" * 20, 1), ("总裁爱上我" * 20, 0)]
        kept, dropped = keep_eligible(rows)
        self.assertEqual(2, len(kept))
        self.assertEqual(1, dropped)

    def test_duplicate_text_is_dropped_once_and_cross_class_is_fatal(self):
        rows = [("红军长征" * 20, 0), ("红军长征" * 20, 0), ("总裁爱上我" * 20, 0)]
        kept, ddup = dedup_rows(rows)
        self.assertEqual(2, len(kept))
        self.assertEqual(1, ddup)
        # 同一段文本同时标成正/负是数据事故，必须直接炸掉而不是悄悄丢一条
        with self.assertRaises(SystemExit):
            dedup_rows([("红军长征" * 20, 1), ("红军长征" * 20, 0)])

    def test_split_is_stratified_and_disjoint(self):
        rows = [(f"红军长征{i}" * 20, 1) for i in range(100)] + [(f"总裁爱上我{i}" * 20, 0) for i in range(100)]
        texts, labels = build_corpus_rows(rows)
        ids = list(range(len(texts)))
        s = split_ids(dict(zip(ids, labels)), seed=20261029)
        self.assertFalse(set(s["train"]) & set(s["test"]))
        self.assertFalse(set(s["train"]) & set(s["val"]))
        self.assertFalse(set(s["val"]) & set(s["test"]))
        self.assertEqual(200, len(s["train"]) + len(s["val"]) + len(s["test"]))
        # 分层：每个集合里两类都在
        for part in ("train", "val", "test"):
            lab = {labels[i] for i in s[part]}
            self.assertEqual({0, 1}, lab)
```

- [ ] **Step 2: 跑到红**

```bash
cd tools/mod1c && "$USERPROFILE/miniconda3/envs/mod1c/python.exe" -m unittest test_common.py -v
```

预期：`ImportError: cannot import name 'keep_eligible'`。

- [ ] **Step 3: 实现装配与切分**

在 `prep.py` 增加：

```python
import json, random

def keep_eligible(rows):
    """生产路由：清洗后有效字符 < 30 的条目永远不进新模型，训练集同口径。"""
    kept, dropped = [], 0
    for raw, label in rows:
        _, chars = clean("", raw, MOD1_MAX_CHARS, False)
        if chars < DESC_MIN_CHARS:
            dropped += 1
            continue
        kept.append((raw, label))
    return kept, dropped


def dedup_rows(rows):
    """清洗后文本全局去重。重复样本跨切分会泄漏进测试集；同文本同时标正/负＝数据事故，直接停。"""
    seen, kept, dropped = {}, [], 0
    for raw, label in rows:
        text, _ = clean("", raw, MOD1_MAX_CHARS, False)
        if text in seen:
            if seen[text] != label:
                raise SystemExit(f"跨类重复文本（正/负同文），停下报用户：{text[:40]!r}")
            dropped += 1
            continue
        seen[text] = label
        kept.append((raw, label))
    return kept, dropped


def build_corpus_rows(rows):
    texts, labels = [], []
    for i, (raw, label) in enumerate(rows):
        text, _ = clean("", raw, MOD1_MAX_CHARS, False)
        texts.append(text)
        labels.append(label)
    return texts, labels


def split_ids(labels_by_id, seed: int):
    """按标签分层 8:1:1；用 random.Random(seed) 逐类洗牌，结果可复现。"""
    rng = random.Random(seed)
    out = {"train": [], "val": [], "test": []}
    for label in (0, 1):
        ids = [i for i, lab in labels_by_id.items() if lab == label]
        ids.sort()
        rng.shuffle(ids)
        n = len(ids)
        n_test = max(1, round(n * 0.1))
        n_val = max(1, round(n * 0.1))
        out["test"] += ids[:n_test]
        out["val"] += ids[n_test:n_test + n_val]
        out["train"] += ids[n_test + n_val:]
    for k in out:
        out[k].sort()
    return out


def assemble(out_dir: Path) -> None:
    pos = read_column(Path(r"D:/Users/Desktop/zhengmian.xlsx"))
    neg = read_column(Path(r"D:/Users/Desktop/fumian.xlsx"))
    # 负样本表只有 A 列原文，B 列旧判定不读
    drop_rows = set()
    review = out_dir / "label_review.tsv"
    if review.is_file():
        with review.open(encoding="utf-8") as f:
            next(f)
            for line in f:
                p = line.rstrip("\n").split("\t")
                if len(p) >= 3 and p[2] == "drop":
                    drop_rows.add(int(p[0]))
    pos = [t for i, t in enumerate(pos, start=1) if i not in drop_rows]

    kept_pos, dpos = keep_eligible([(t, 1) for t in pos])
    kept_neg, dneg = keep_eligible([(t, 0) for t in neg])
    kept, ddup = dedup_rows(kept_pos + kept_neg)

    texts, labels = build_corpus_rows(kept)
    ids = list(range(len(texts)))
    split = split_ids(dict(zip(ids, labels)), seed=20261029)

    with (out_dir / "corpus.tsv").open("w", encoding="utf-8", newline="\n") as f:
        f.write("id\tlabel\ttext\n")
        for i, (t, lab) in enumerate(zip(texts, labels)):
            # 文本里的制表/换行会串列，写盘前统一压成单空格（A8 夹具从这里取 raw，两侧同源）
            f.write(f"{i}\t{lab}\t{re.sub(r'\\s+', ' ', t).strip()}\n")

    meta = dict(split, seed=20261029, dropped_short_pos=dpos, dropped_short_neg=dneg,
                dropped_dup=ddup, dropped_by_review=len(drop_rows),
                pos=sum(1 for _, l in kept if l == 1), neg=sum(1 for _, l in kept if l == 0))
    (out_dir / "split.json").write_text(json.dumps(meta, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({k: (len(v) if isinstance(v, list) else v) for k, v in meta.items()}, ensure_ascii=False))
```

`__main__` 增加分支 `--assemble`。

- [ ] **Step 4: 跑绿并记录真实分母**

```bash
cd tools/mod1c && "$USERPROFILE/miniconda3/envs/mod1c/python.exe" -m unittest test_common.py -v
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" prep.py --assemble
```

预期：打印 `train/val/test` 三个数、`dropped_short_pos/neg`、`dropped_dup`、`pos/neg`。
spec §4.3 写的是 2359/295/295（对应 2949 条、零剔除）——2949 = 1404 + 1545（去重后）正好对得上；**实际数必须以本步输出为准**，并把与 2949 的差额（=短简介剔除）与 `dropped_dup`（应为 17）在报告里逐项列出。

- [ ] **Step 5: 检查语料卫生**

```bash
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" - <<'PY'
import json, collections
rows = [l.rstrip("\n").split("\t") for l in open(r"C:/tmp/mod1c/corpus.tsv", encoding="utf-8")][1:]
texts = [r[2] for r in rows]
print("total", len(rows), "dup_text", len(texts) - len(set(texts)))
print("label", collections.Counter(r[1] for r in rows))
print("max_len", max(len(t) for t in texts))
PY
```

预期：`dup_text` 为 0；`max_len` ≤ 384；两类都有。

- [ ] **Step 6: 提交**

```bash
git add tools/mod1c/prep.py tools/mod1c/test_common.py
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): 语料装配、短简介剔除与分层切分"
```

---

### Task A4: 训练（早停）与训练报告

**Files:**
- Create: `tools/mod1c/train.py`
- Create: `C:/tmp/mod1c/ckpt/`、`C:/tmp/mod1c/train_report.md`

**Interfaces:**
- Consumes: `corpus.tsv`、`split.json`。
- Produces: `C:/tmp/mod1c/ckpt/` 下的最终 checkpoint（`save_pretrained` 格式）；训练报告含每轮 val loss / 准确率、最佳 epoch、总耗时。

- [ ] **Step 1: 实现训练脚本**

```python
import json, time
from pathlib import Path
import numpy as np
import torch
from transformers import (AutoModelForSequenceClassification, AutoTokenizer,
                          EarlyStoppingCallback, Trainer, TrainingArguments)
from common import MOD1_MAX_CHARS

BASE = "hfl/chinese-electra-small-discriminator"
OUT = Path(r"C:/tmp/mod1c")


class Rows(torch.utils.data.Dataset):
    def __init__(self, texts, labels, tok):
        self.enc = tok(texts, truncation=True, max_length=MOD1_MAX_CHARS, padding=False)
        self.labels = labels

    def __len__(self):
        return len(self.labels)

    def __getitem__(self, i):
        item = {k: torch.tensor(v[i]) for k, v in self.enc.items()}
        item["labels"] = torch.tensor(self.labels[i])
        return item


def load_split():
    rows = {}
    for line in open(OUT / "corpus.tsv", encoding="utf-8").read().splitlines()[1:]:
        i, lab, text = line.split("\t")
        rows[int(i)] = (text, int(lab))
    split = json.loads((OUT / "split.json").read_text(encoding="utf-8"))
    return rows, split


def main():
    rows, split = load_split()
    tok = AutoTokenizer.from_pretrained(BASE)
    model = AutoModelForSequenceClassification.from_pretrained(BASE, num_labels=2)

    def ds(part):
        ids = split[part]
        return Rows([rows[i][0] for i in ids], [rows[i][1] for i in ids], tok)

    args = TrainingArguments(
        output_dir=str(OUT / "ckpt"),
        per_device_train_batch_size=16,
        per_device_eval_batch_size=32,
        learning_rate=3e-5,
        warmup_ratio=0.1,
        weight_decay=0.01,
        num_train_epochs=5,
        evaluation_strategy="epoch",
        save_strategy="epoch",
        save_total_limit=2,
        load_best_model_at_end=True,
        metric_for_best_model="eval_loss",
        greater_is_better=False,
        logging_steps=50,
        seed=20261029,
        report_to=[],
        use_cpu=True,
    )
    trainer = Trainer(
        model=model, args=args, train_dataset=ds("train"), eval_dataset=ds("val"),
        callbacks=[EarlyStoppingCallback(early_stopping_patience=1)],
    )
    t0 = time.time()
    trainer.train()
    trainer.save_model(str(OUT / "ckpt" / "best"))
    tok.save_pretrained(str(OUT / "ckpt" / "best"))

    hist = trainer.state.log_history
    lines = ["# MOD-1C 训练报告", "", f"- 底座：{BASE}", f"- 耗时：{int(time.time()-t0)} s",
             f"- 最佳 checkpoint：{trainer.state.best_model_checkpoint}", "",
             "| step | epoch | loss | eval_loss | eval_accuracy |", "|---|---|---|---|---|"]
    for h in hist:
        if "loss" in h or "eval_loss" in h:
            lines.append(f"| {h.get('step','')} | {h.get('epoch','')} | {h.get('loss','')} | "
                         f"{h.get('eval_loss','')} | {h.get('eval_accuracy','')} |")
    (OUT / "train_report.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print("\n".join(lines[-6:]))


if __name__ == "__main__":
    main()
```

- [ ] **Step 2: 先跑 1 步冒烟（确认能跑通，不产最终结果）**

```bash
cd tools/mod1c && "$USERPROFILE/miniconda3/envs/mod1c/python.exe" - <<'PY'
import train, json
from pathlib import Path
rows, split = train.load_split()
print("train", len(split["train"]), "val", len(split["val"]))
PY
```

预期：打印两个数，且与 A3 的 `split.json` 一致。

- [ ] **Step 3: 正式训练**

```bash
cd tools/mod1c && "$USERPROFILE/miniconda3/envs/mod1c/python.exe" train.py
```

预期：5 轮内早停或跑满；`C:/tmp/mod1c/ckpt/best/` 存在 `config.json`、`model.safetensors`（或 `pytorch_model.bin`）、`vocab.txt`、`tokenizer_config.json`。
CPU 训练时长未知——首轮实测后**当场报给用户**，不要闷头重跑。

- [ ] **Step 4: 记录分词器配置（决定 Kotlin 侧的大小写/去重音行为）**

```bash
cat /c/tmp/mod1c/ckpt/best/tokenizer_config.json
```

预期：看到 `do_lower_case`、`strip_accents`、`tokenize_chinese_chars`、`model_max_length`。把实际取值抄进 `train_report.md` 的「分词器配置」一节；计划 B 的常量以此为准。

- [ ] **Step 5: 提交**

```bash
cp /c/tmp/mod1c/train_report.md docs/superpowers/specs/evidence/2026-10-29-mod1c/train_report.md
git add tools/mod1c/train.py docs/superpowers/specs/evidence/2026-10-29-mod1c/train_report.md
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): ELECTRA-small 二分类训练脚本与首轮报告"
```

---

### Task A5: 测试集一次性评测（D10 两条门槛）

**Files:**
- Create: `tools/mod1c/evaluate.py`
- Create: `C:/tmp/mod1c/test_pred.tsv`、`C:/tmp/mod1c/eval_report.md`

**Interfaces:**
- Consumes: `ckpt/best`、`corpus.tsv`、`split.json`。
- Produces: `test_pred.tsv` 列 `id\tlabel\tfit\tstate`（A7 直接复用这份预测做量化回归，**不重新推理 fp32**）；`eval_report.md`；脚本退出码 0=两条门槛全绿，1=未达标。

- [ ] **Step 1: 实现评测脚本**

```python
import json, sys
from pathlib import Path
import numpy as np, torch
from transformers import AutoModelForSequenceClassification, AutoTokenizer
from common import MOD1_MAX_CHARS, tri_state

OUT = Path(r"C:/tmp/mod1c")
BASE = str(OUT / "ckpt" / "best")


def fits(texts):
    tok = AutoTokenizer.from_pretrained(BASE)
    model = AutoModelForSequenceClassification.from_pretrained(BASE).eval()
    out = []
    with torch.no_grad():
        for i in range(0, len(texts), 32):
            batch = tok(texts[i:i+32], truncation=True, max_length=MOD1_MAX_CHARS, padding=True, return_tensors="pt")
            logits = model(**batch).logits
            out += torch.softmax(logits, dim=-1)[:, 1].tolist()
    return out


def main():
    rows = {}
    for line in open(OUT / "corpus.tsv", encoding="utf-8").read().splitlines()[1:]:
        i, lab, text = line.split("\t")
        rows[int(i)] = (text, int(lab))
    test = json.loads((OUT / "split.json").read_text(encoding="utf-8"))["test"]
    ys = [rows[i][1] for i in test]
    ps = fits([rows[i][0] for i in test])

    with (OUT / "test_pred.tsv").open("w", encoding="utf-8", newline="\n") as f:
        f.write("id\tlabel\tfit\tstate\n")
        for i, y, p in zip(test, ys, ps):
            f.write(f"{i}\t{y}\t{p:.6f}\t{tri_state(p)}\n")

    pos = [p for y, p in zip(ys, ps) if y == 1]
    neg = [p for y, p in zip(ys, ps) if y == 0]
    pos_pass = sum(1 for p in pos if p >= 0.85)
    neg_pass = sum(1 for p in neg if p <= 0.25)
    pending = sum(1 for p in ps if 0.25 < p < 0.85)
    ok = pos_pass == len(pos) and neg_pass / len(neg) >= 0.80

    lines = ["# MOD-1C 测试集评测", "", f"- 测试集：{len(ys)} 条（正 {len(pos)} / 负 {len(neg)}）",
             f"- 零误杀：{pos_pass}/{len(pos)} 落 ≥0.85 —— {'PASS' if pos_pass == len(pos) else 'FAIL'}",
             f"- 负样本：{neg_pass}/{len(neg)} 落 ≤0.25（{neg_pass/len(neg):.1%}）—— {'PASS' if neg_pass/len(neg) >= 0.80 else 'FAIL'}",
             f"- 待确认（0.25–0.85）：{pending} 条（{pending/len(ys):.1%}）",
             "", "> 测试集仅 1 次；本条结果不与旧模型基线（spec §8.3）直接比较——两者分母与口径都不同。"]
    (OUT / "eval_report.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print("\n".join(lines))
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
```

- [ ] **Step 2: 跑一次（本轮唯一一次）**

```bash
cd tools/mod1c && "$USERPROFILE/miniconda3/envs/mod1c/python.exe" evaluate.py; echo "exit=$?"
```

预期：打印四条统计与 `exit=0`。
若 `exit=1`：**停手**，把实测数如实报用户，按 spec §8.2 由用户决定重训还是改超参；不许调阈值、不许换测试集、不许重跑取好看的那次。

- [ ] **Step 3: 报数并提交**

把 `eval_report.md` 原文贴进对话。然后：

```bash
cp /c/tmp/mod1c/eval_report.md docs/superpowers/specs/evidence/2026-10-29-mod1c/eval_report.md
git add tools/mod1c/evaluate.py docs/superpowers/specs/evidence/2026-10-29-mod1c/eval_report.md
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): 测试集一次性评测与 D10 门槛判据"
```

---

### Task A6: 导出 ONNX（opset 17，动态轴）并做 fp32 对齐

**Files:**
- Create: `tools/mod1c/export_onnx.py`
- Create: `C:/tmp/mod1c/model_fp32.onnx`、`C:/tmp/mod1c/fp32_alignment.txt`

**Interfaces:**
- Consumes: `ckpt/best`、`test_pred.tsv`。
- Produces: `model_fp32.onnx`（输入名 `input_ids`/`attention_mask`/`token_type_ids`，输出名 `logits`，全动态轴）；`fp32_alignment.txt` 记录 20 条 |Δ|。

- [ ] **Step 1: 实现导出**

```python
from pathlib import Path
import json, numpy as np, torch
import onnxruntime as ort
from transformers import AutoModelForSequenceClassification, AutoTokenizer
from common import MOD1_MAX_CHARS

OUT = Path(r"C:/tmp/mod1c")
BASE = str(OUT / "ckpt" / "best")
DST = str(OUT / "model_fp32.onnx")


def main():
    tok = AutoTokenizer.from_pretrained(BASE)
    model = AutoModelForSequenceClassification.from_pretrained(BASE).eval()
    dummy = tok("红军长征的故事", return_tensors="pt", max_length=16, truncation=True, padding="max_length")
    torch.onnx.export(
        model, (dummy["input_ids"], dummy["attention_mask"], dummy["token_type_ids"]), DST,
        input_names=["input_ids", "attention_mask", "token_type_ids"],
        output_names=["logits"], opset_version=17,
        dynamic_axes={
            "input_ids": {0: "batch", 1: "seq"}, "attention_mask": {0: "batch", 1: "seq"},
            "token_type_ids": {0: "batch", 1: "seq"}, "logits": {0: "batch"},
        },
    )
    sess = ort.InferenceSession(DST, providers=["CPUExecutionProvider"])
    print([(i.name, i.shape) for i in sess.get_inputs()], [(o.name, o.shape) for o in sess.get_outputs()])

    rows = {}
    for line in open(OUT / "corpus.tsv", encoding="utf-8").read().splitlines()[1:]:
        i, lab, text = line.split("\t")
        rows[int(i)] = text
    test = json.loads((OUT / "split.json").read_text(encoding="utf-8"))["test"][:20]
    diffs = []
    with torch.no_grad():
        for i in test:
            b = tok(rows[i], truncation=True, max_length=MOD1_MAX_CHARS, return_tensors="pt")
            ref = torch.softmax(model(**b).logits, -1)[0, 1].item()
            got = sess.run(None, {k: b[k].numpy().astype(np.int64) for k in
                                  ("input_ids", "attention_mask", "token_type_ids")})[0]
            p = float(np.exp(got[0][1] - np.log(np.exp(got[0]).sum())))
            diffs.append(abs(p - ref))
    text = f"max_delta={max(diffs):.6f}\nmean_delta={sum(diffs)/len(diffs):.6f}\n"
    (OUT / "fp32_alignment.txt").write_text(text, encoding="utf-8")
    print(text)


if __name__ == "__main__":
    main()
```

- [ ] **Step 2: 跑导出与对齐**

```bash
cd tools/mod1c && "$USERPROFILE/miniconda3/envs/mod1c/python.exe" export_onnx.py
```

预期：输入输出形状全部带符号名（`batch`/`seq`）；`max_delta ≤ 0.0001`。
若 `max_delta > 1e-4`：先查是否把 `token_type_ids` 传成了全 0 以外的值，再查 opset；仍不过就停下来报数。

- [ ] **Step 3: 提交**

```bash
git add tools/mod1c/export_onnx.py
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): opset17 动态轴导出与 fp32 对齐"
```

---

### Task A7: INT8 动态量化与三条门槛（含 Gather 探针）

**Files:**
- Create: `tools/mod1c/quantize.py`
- Create: `C:/tmp/mod1c/model_int8.onnx`、`C:/tmp/mod1c/quant_report.md`

**Interfaces:**
- Consumes: `model_fp32.onnx`、`test_pred.tsv`（fp32 分值以它为准，不重跑 fp32 模型）。
- Produces: `model_int8.onnx`；`quant_report.md`（体积、逐条 |Δ| 分布、三态变化数）。

- [ ] **Step 1: 先跑 Gather 量化探针（只回答「支不支持」，不产出交付件）**

```bash
cd tools/mod1c && "$USERPROFILE/miniconda3/envs/mod1c/python.exe" - <<'PY'
from onnxruntime.quantization import quantize_dynamic, QuantType
import traceback, os
src, dst = r"C:/tmp/mod1c/model_fp32.onnx", r"C:/tmp/mod1c/probe_gather.onnx"
try:
    quantize_dynamic(src, dst, weight_type=QuantType.QInt8, per_channel=True,
                     op_types_to_quantize=["MatMul", "Gemm", "Gather"],
                     extra_options={"MatMulConstBOnly": True})
    print("GATHER_OK", os.path.getsize(dst))
except Exception as e:
    print("GATHER_FAIL"); traceback.print_exc()
PY
```

判据：
- 打印 `GATHER_OK <字节数>` 且字节数 ≤ 13 * 1024 * 1024 → 进入 Step 2；
- 抛异常或体积 > 13 MB → **停手**，把异常原文与体积报给用户，按 spec §5.4 由用户选「QDQ 静态量化」还是「裁词表」；不得自行采纳其中任一条。

- [ ] **Step 2: 写量化脚本（含三条门槛）**

```python
import json, sys
from pathlib import Path
import numpy as np, onnxruntime as ort
from onnxruntime.quantization import quantize_dynamic, QuantType
from transformers import AutoTokenizer
from common import MOD1_MAX_CHARS, tri_state

OUT = Path(r"C:/tmp/mod1c")
BASE = str(OUT / "ckpt" / "best")
SRC, DST = str(OUT / "model_fp32.onnx"), str(OUT / "model_int8.onnx")
LIMIT = 13 * 1024 * 1024
DELTA = 0.02


def main():
    quantize_dynamic(SRC, DST, weight_type=QuantType.QInt8, per_channel=True,
                     op_types_to_quantize=["MatMul", "Gemm", "Gather"],
                     extra_options={"MatMulConstBOnly": True})
    size = (OUT / "model_int8.onnx").stat().st_size

    rows = {}
    for line in open(OUT / "corpus.tsv", encoding="utf-8").read().splitlines()[1:]:
        i, lab, text = line.split("\t")
        rows[int(i)] = text
    fp32 = {}
    for line in open(OUT / "test_pred.tsv", encoding="utf-8").read().splitlines()[1:]:
        i, lab, fit, st = line.split("\t")
        fp32[int(i)] = (float(fit), int(st))

    tok = AutoTokenizer.from_pretrained(BASE)
    sess = ort.InferenceSession(DST, providers=["CPUExecutionProvider"])
    deltas, flips, outs = [], 0, []
    for i, (ref, ref_state) in fp32.items():
        b = tok(rows[i], truncation=True, max_length=MOD1_MAX_CHARS, return_tensors="np")
        logits = sess.run(None, {k: b[k].astype(np.int64) for k in
                                 ("input_ids", "attention_mask", "token_type_ids")})[0][0]
        e = np.exp(logits - logits.max())
        p = float(e[1] / e.sum())
        d = abs(p - ref)
        deltas.append(d)
        if tri_state(p) != ref_state:
            flips += 1
        outs.append((i, ref, p, d, ref_state, tri_state(p)))

    ok = size <= LIMIT and max(deltas) <= DELTA and flips == 0
    lines = ["# MOD-1C 量化报告", "",
             f"- 源：`model_fp32.onnx`（{(OUT/'model_fp32.onnx').stat().st_size} B）",
             f"- 产物：`model_int8.onnx`（{size} B）—— 体积门槛 ≤13 MB：{'PASS' if size <= LIMIT else 'FAIL'}",
             f"- 测试集 {len(deltas)} 条：max|Δ|={max(deltas):.6f}，mean|Δ|={sum(deltas)/len(deltas):.6f} —— 门槛 ≤{DELTA}：{'PASS' if max(deltas) <= DELTA else 'FAIL'}",
             f"- 三态变化：{flips} 条 —— 门槛 0：{'PASS' if flips == 0 else 'FAIL'}", "",
             "## 逐条明细", "", "| id | fp32 | int8 | |Δ| | 三态(fp32→int8) |", "|---|---|---|---|---|"]
    for i, a, b2, d, s1, s2 in outs:
        lines.append(f"| {i} | {a:.6f} | {b2:.6f} | {d:.6f} | {s1}→{s2} |")
    (OUT / "quant_report.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print("\n".join(lines[:6]))
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
```

- [ ] **Step 3: 跑三条门槛**

```bash
cd tools/mod1c && "$USERPROFILE/miniconda3/envs/mod1c/python.exe" quantize.py; echo "exit=$?"
```

预期：三行都 `PASS`、`exit=0`。
任一条 `FAIL`：停手报数，不许改门槛值、不许换测试集。

- [ ] **Step 4: 提交**

```bash
cp /c/tmp/mod1c/quant_report.md docs/superpowers/specs/evidence/2026-10-29-mod1c/quant_report.md
git add tools/mod1c/quantize.py docs/superpowers/specs/evidence/2026-10-29-mod1c/quant_report.md
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): INT8 动态量化与三条门槛"
```

---

### Task A8: 产物入库、一致性夹具与清单

**Files:**
- Create: `app/src/main/assets/mod1/model_int8.onnx`、`app/src/main/assets/mod1/vocab.txt`
- Create: `tools/mod1c/make_parity_fixture.py`
- Create: `app/src/test/resources/mod1/parity.tsv`
- Create: `docs/superpowers/specs/evidence/2026-10-29-mod1c/artifact_manifest.txt`
- Create: `docs/superpowers/specs/evidence/2026-10-29-mod1c/tokenizer_config.json`（原样拷贝，供计划 B 核 `do_lower_case` / `strip_accents` / `tokenize_chinese_chars`）

**Interfaces:**
- Consumes: `model_int8.onnx`、`ckpt/best/vocab.txt`、`corpus.tsv`。
- Produces: 计划 B 直接消费的三件资产 + `parity.tsv`（列 `raw\tclean\tchars\tinput_ids\tfit`）。

- [ ] **Step 1: 生成夹具（Python 侧为唯一真值）**

```python
import random
from pathlib import Path
import numpy as np, onnxruntime as ort
from transformers import AutoTokenizer
from common import clean, MOD1_MAX_CHARS

OUT = Path(r"C:/tmp/mod1c")
DEST = Path(r"app/src/test/resources/mod1/parity.tsv")


def main():
    rows = [l.split("\t", 2)[2] for l in open(OUT / "corpus.tsv", encoding="utf-8").read().splitlines()[1:]]
    rng = random.Random(20261029)
    picked = rng.sample(rows, 50)

    tok = AutoTokenizer.from_pretrained(str(OUT / "ckpt" / "best"))
    sess = ort.InferenceSession(str(OUT / "model_int8.onnx"), providers=["CPUExecutionProvider"])
    DEST.parent.mkdir(parents=True, exist_ok=True)
    with DEST.open("w", encoding="utf-8", newline="\n") as f:
        f.write("raw\tclean\tchars\tinput_ids\tfit\n")
        for raw in picked:
            text, chars = clean("", raw, MOD1_MAX_CHARS, False)
            ids = tok(text, truncation=True, max_length=MOD1_MAX_CHARS)["input_ids"]
            b = tok(text, truncation=True, max_length=MOD1_MAX_CHARS, return_tensors="np")
            logits = sess.run(None, {k: b[k].astype(np.int64) for k in
                                     ("input_ids", "attention_mask", "token_type_ids")})[0][0]
            e = np.exp(logits - logits.max())
            fit = float(e[1] / e.sum())
            f.write("\t".join([raw.replace("\t", " ").replace("\n", " "), text,
                               str(chars), ",".join(map(str, ids)), f"{fit:.6f}"]) + "\n")
    print(f"50 条 → {DEST}")


if __name__ == "__main__":
    main()
```

```bash
cd /d/../.. 2>/dev/null; cd "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv"
mkdir -p app/src/main/assets/mod1
cp /c/tmp/mod1c/model_int8.onnx app/src/main/assets/mod1/model_int8.onnx
cp /c/tmp/mod1c/ckpt/best/vocab.txt app/src/main/assets/mod1/vocab.txt
mkdir -p docs/superpowers/specs/evidence/2026-10-29-mod1c
cp /c/tmp/mod1c/ckpt/best/tokenizer_config.json docs/superpowers/specs/evidence/2026-10-29-mod1c/tokenizer_config.json
"$USERPROFILE/miniconda3/envs/mod1c/python.exe" tools/mod1c/make_parity_fixture.py
```

拷贝后立刻核对分词器开关，这三项决定 Kotlin 侧 WordPiece 的实现细节（大小写、去重音、中文字间加空格）：

```bash
grep -E '"(do_lower_case|strip_accents|tokenize_chinese_chars)"' docs/superpowers/specs/evidence/2026-10-29-mod1c/tokenizer_config.json
```

- [ ] **Step 2: 核对资产不变量**

```bash
ls -l app/src/main/assets/mod1/
wc -l app/src/main/assets/mod1/vocab.txt
head -5 app/src/main/assets/mod1/vocab.txt
md5sum app/src/main/assets/mod1/model_int8.onnx app/src/main/assets/mod1/vocab.txt
wc -l app/src/test/resources/mod1/parity.tsv
```

预期：
- `model_int8.onnx` ≤ 13 MB；
- `vocab.txt` 行数 = 21128（与 spec §4.4 的词表规模一致；若不同如实记录）；
- 首行是 `[PAD]`；
- `parity.tsv` = 51 行（表头 + 50）。

- [ ] **Step 3: 写产物清单**

`docs/superpowers/specs/evidence/2026-10-29-mod1c/artifact_manifest.txt`：

```
model_int8.onnx  <bytes>  <md5>
vocab.txt        <bytes>  <md5>  lines=<N>
parity.tsv       <lines>  <md5>
tokenizer        do_lower_case=<值> strip_accents=<值> tokenize_chinese_chars=<值>
base=hfl/chinese-electra-small-discriminator
opset=17  quant=dynamic QInt8 per-channel (MatMul,Gemm,Gather)
eval=<pos_pass>/<pos>  neg=<neg_pass>/<neg>  test=<N>
```

数字全部由上面命令的实测值填入，不许估。

- [ ] **Step 4: 提交（大二进制按名 add）**

```bash
git add tools/mod1c/make_parity_fixture.py app/src/main/assets/mod1/model_int8.onnx app/src/main/assets/mod1/vocab.txt app/src/test/resources/mod1/parity.tsv docs/superpowers/specs/evidence/2026-10-29-mod1c/artifact_manifest.txt docs/superpowers/specs/evidence/2026-10-29-mod1c/tokenizer_config.json
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(mod1c): 随包 INT8 模型、词表与 50 条一致性夹具"
```

---

### Task A9: 计划 A 收口

- [ ] **Step 1: 复核 spec 覆盖**

逐条对照 spec §4–§5，确认：清洗顺序、384 截断、8:1:1、训练配置、opset 17 动态轴、INT8 三门槛、产物三件，全部有对应产出。缺哪条就补，不写「已完成」了事。

- [ ] **Step 2: 把四个实测数报给用户**

训练耗时、测试集正/负通过数、量化 max|Δ|、模型字节数。并说明：**计划 B 才有 app 接入**，此时代码树仍不可运行新通道。

- [ ] **Step 3: 交接**

计划 B 读取本计划产出的三件资产与 `parity.tsv`，不再重训、不再改动阈值。
