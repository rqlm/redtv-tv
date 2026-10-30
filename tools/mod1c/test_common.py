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
        self.assertNotIn("2021", text)

if __name__ == "__main__":
    unittest.main()
