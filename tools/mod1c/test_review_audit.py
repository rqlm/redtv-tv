from contextlib import closing
import hashlib
import json
from pathlib import Path
import sqlite3
import subprocess
import sys
import tempfile
import unittest


TEXT = "甲" * 30 + " 乙"
HEADER = "pool\tid\ttitle\tyear\tsynmatch\tverdict\tnote\tlabeled_at\n"


def ledger_row(i=7, title="样本", year="2001", match="同", verdict="notred"):
    return f"C\t{i}\t{title}\t{year}\t{match}\t{verdict}\t保密备注\t2026-10-12T18:16\n"


def library(path, rows):
    db = sqlite3.connect(path)
    try:
        db.execute("CREATE TABLE tb_video(id INTEGER PRIMARY KEY, title, year, description, deleted)")
        db.executemany("INSERT INTO tb_video VALUES (?,?,?,?,1)", rows)
        db.commit()
    finally:
        db.close()


class AuditTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.labels = self.root / "labels.tsv"
        self.labels.write_text("# 注释\n" * 6 + HEADER + ledger_row(), encoding="utf-8-sig")
        (self.root / "corpus.tsv").write_text(
            f"id\tlabel\ttext\n3\t1\t{TEXT}\n8\t0\t{'丙' * 30}\n", encoding="utf-8")
        (self.root / "split.json").write_text('{"train":[3],"val":[],"test":[8]}')
        self.asset = self.root / "asset.db"
        self.snapshot = self.root / "device.db"
        self.video = (7, "样本", "2001", "<p>" + "甲" * 30 + "&nbsp;\t乙</p> (2020)")

    def run_audit(self):
        before = {p: p.read_bytes() for p in self.root.iterdir()}
        proc = subprocess.run([sys.executable, "-B", "-X", "utf8", str(Path(__file__).with_name("review_audit.py")),
                               "--labels", str(self.labels), "--asset", str(self.asset),
                               "--snapshot", str(self.snapshot), "--history", str(self.root)],
                              capture_output=True, encoding="utf-8", cwd=self.root)
        self.assertEqual(before, {p: p.read_bytes() for p in self.root.iterdir()})
        return proc

    def report(self):
        proc = self.run_audit()
        self.assertEqual(0, proc.returncode, proc.stderr)
        self.assertNotIn("保密备注", proc.stdout)
        self.assertNotIn("样本", proc.stdout)
        self.assertNotIn("甲", proc.stdout)
        return json.loads(proc.stdout)

    def test_read_only_including_tombstones_and_original_line_numbers(self):
        library(self.asset, [self.video])
        library(self.snapshot, [self.video])
        result = self.report()
        self.assertEqual([(8, 3, "train", "verified")],
                         [(c["line"], c["id"], c["split"], c["status"]) for c in result["conflicts"]])

    def test_unchecked_or_different_description_never_becomes_verified(self):
        library(self.asset, [self.video])
        library(self.snapshot, [self.video])
        for marker in ("未比", "不同", "总表无"):
            self.labels.write_text(HEADER + ledger_row(match=marker), encoding="utf-8")
            self.assertEqual("unverified", self.report()["conflicts"][0]["status"])

    def test_nonconflicting_match_is_traceable_and_not_counted_as_a_conflict(self):
        library(self.asset, [self.video])
        library(self.snapshot, [self.video])
        self.labels.write_text(HEADER + ledger_row(verdict="keep"), encoding="utf-8")
        result = self.report()
        self.assertEqual([], result["conflicts"])
        self.assertEqual([{"line": 2, "status": "verified", "ids": [3]}], result["matches"])
        self.assertEqual({"2": hashlib.sha256(TEXT.encode()).hexdigest()}, result.get("text_sha256"))

    def test_one_library_or_different_full_description_is_only_a_lead(self):
        library(self.asset, [])
        library(self.snapshot, [self.video])
        self.assertEqual("unverified", self.report()["conflicts"][0]["status"])
        self.assertEqual({}, self.report().get("identity_checks"))
        with closing(sqlite3.connect(self.asset)) as db, db:
            db.execute("INSERT INTO tb_video VALUES (7,'样本','2001',?,1)", (TEXT + "另一结局",))
        self.assertEqual("unverified", self.report()["conflicts"][0]["status"])
        self.assertEqual({}, self.report()["identity_checks"])

    def test_reused_id_wrong_year_missing_year_missing_description_and_short_text(self):
        rows = [(1, "别名", "2001", TEXT), (2, "样本", "1999", TEXT),
                (3, "样本", "", TEXT), (4, "样本", "2001", None),
                (5, "短片", "2001", "甲" * 29)]
        self.labels.write_text(HEADER + "".join([
            ledger_row(1, "本名"), ledger_row(2), ledger_row(3, year=""),
            ledger_row(4), ledger_row(5, "短片"), ledger_row("", "无记录")]), encoding="utf-8")
        library(self.asset, rows)
        library(self.snapshot, rows)
        r = self.report()
        self.assertEqual([], r["conflicts"])
        self.assertEqual({"missing": 5, "short": 1}, r["status"])

    def test_only_binary_verdicts_can_conflict(self):
        verdicts = ["keep", "notred", "form-reject", "red-reject", "wrong-work"]
        rows = [(i, str(i), "2001", "丙" * 30 if i == 1 else TEXT) for i in range(1, 6)]
        self.labels.write_text(HEADER + "".join(ledger_row(i, str(i), verdict=v)
                                                for i, v in enumerate(verdicts, 1)), encoding="utf-8")
        library(self.asset, rows)
        library(self.snapshot, rows)
        result = self.report()
        self.assertEqual({v: 1 for v in verdicts}, result["verdicts"])
        self.assertEqual([("keep", 8), ("notred", 3)],
                         [(c["verdict"], c["id"]) for c in result["conflicts"]])

    def test_bad_inputs_are_rejected_without_creating_a_database(self):
        library(self.asset, [self.video])
        self.assertNotEqual(0, self.run_audit().returncode)
        library(self.snapshot, [self.video])
        self.labels.write_text(HEADER + ledger_row(verdict="typo"), encoding="utf-8")
        self.assertIn("verdict", self.run_audit().stderr)
        self.labels.write_text(HEADER + ledger_row(), encoding="utf-8")
        (self.root / "split.json").write_text('{"train":[3],"val":[3],"test":[8]}')
        self.assertIn("split", self.run_audit().stderr)
