import unittest
from common import take_utf16, effective_chars, clean
from prep import keep_eligible, dedup_rows, build_corpus_rows, split_ids

class CleanTest(unittest.TestCase):
    def test_utf16_truncation_never_splits_surrogate(self):
        s = "a" * 383 + "😀"
        out = take_utf16(s, 384)          # 😀 占 2 个 UTF-16 单元
        self.assertEqual(383, len(out))   # 半个代理对被丢弃，不产生乱码

    def test_effective_chars_ignores_punctuation(self):
        self.assertEqual(4, effective_chars("红军，长征！"))

    def test_trailing_year_removed(self):
        text, _ = clean("", "本剧讲述了红军长征的故事 (2021)", 384, False)
        self.assertNotIn("2021", text)

class SplitTest(unittest.TestCase):
    def test_short_synopsis_is_dropped_and_counted(self):
        rows = [("短", 1), ("红军长征" * 20, 1), ("总裁爱上我" * 20, 0)]
        kept, dropped = keep_eligible(rows)
        self.assertEqual(2, len(kept))
        self.assertEqual(1, dropped)

    def test_short_boundary_29_30_31(self):
        # effective_chars 只数中英文数字："红"*29 有效字符 29，30/31 为边界另一侧
        rows = [("红" * 29, 1), ("红" * 30, 1), ("红" * 31, 0)]
        kept, dropped = keep_eligible(rows)
        self.assertEqual([("红" * 30, 1), ("红" * 31, 0)], kept)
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

    def test_split_is_deterministic_per_seed(self):
        rows = [(f"红军长征{i}" * 20, 1) for i in range(100)] + [(f"总裁爱上我{i}" * 20, 0) for i in range(100)]
        texts, labels = build_corpus_rows(rows)
        by_id = dict(zip(range(len(texts)), labels))
        a = split_ids(by_id, seed=20261029)
        b = split_ids(by_id, seed=20261029)
        for part in ("train", "val", "test"):
            self.assertEqual(a[part], b[part])
        # 换种子必须改变切分；删掉 rng.shuffle 后这里会退化成完全相同
        c = split_ids(by_id, seed=1)
        self.assertTrue(any(a[part] != c[part] for part in ("train", "val", "test")))

if __name__ == "__main__":
    unittest.main()
