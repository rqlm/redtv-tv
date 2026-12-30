from contextlib import closing
import csv
import hashlib
import json
from pathlib import Path
import sqlite3
import subprocess
import sys
import tempfile
import unittest

from test_review_audit import HEADER, ledger_row, library


def digest(text):
    return hashlib.sha256(text.encode()).hexdigest()


class CandidateTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.out = self.root / "new"
        self.historical = [(f"旧{i}", i % 2, f"历史{i}" * 15) for i in range(10)]
        # 0、2 同作品不同简介，2、4 同文不同作品。三者不得分区。
        self.historical[2] = ("旧·0", 0, "桥" * 30)
        self.historical[4] = ("旧4", 0, "桥" * 30)
        self.current = {
            11: ("旧1", "notred", "同", "历史1" * 15),
            12: ("旧3", "notred", "未比", "历史3" * 15),
            13: ("红而拒", "red-reject", "同", "红" * 30),
            14: ("形态拒", "form-reject", "同", "形" * 30),
            15: ("异物", "wrong-work", "同", "异" * 30),
            16: ("新正", "keep", "同", "新正" * 20),
            17: ("新负", "notred", "同", "新负" * 20),
            18: ("困难", "notred", "同", "难" * 30),
            19: ("旧4", "notred", "同", "另外的简介" * 8),
        }
        self.cohorts = {11: "hard-train", 16: "test", 17: "hard-test"}
        self.seen = [11, 12]
        self.write_history()

    def write_history(self):
        corpus = "id\tlabel\ttext\n"
        works = "id\ttitle\tyear\tsha256\n"
        for i, (title, y, text) in enumerate(self.historical):
            corpus += f"{i}\t{y}\t{text}\n"
            works += f"{i}\t{title}\t2001\t{digest(text)}\n"
        (self.root / "corpus.tsv").write_text(corpus, encoding="utf-8")
        (self.root / "works.tsv").write_text(works, encoding="utf-8")
        (self.root / "split.json").write_text('{"train":[0,1,2,3,4,5],"val":[6,7],"test":[8,9]}')

    def prepare(self):
        records, seen, videos = [], [], []
        for i, (title, verdict, match, text) in self.current.items():
            row = ledger_row(i, title, match=match, verdict=verdict)
            records.append(row)
            if i in self.seen:
                seen.append(row)
            videos.append((i, title, 2001, text))
        (self.root / "labels.tsv").write_text(HEADER + "".join(records), encoding="utf-8")
        (self.root / "seen.tsv").write_text(HEADER + "".join(seen), encoding="utf-8")
        selected = "".join(f"{i}\t{digest(self.current[i][3])}\t{group}\n"
                           for i, group in self.cohorts.items())
        (self.root / "cohorts.tsv").write_text("id\tsha256\tcohort\n" + selected, encoding="utf-8")
        for name in ("a.db", "s.db"):
            library(self.root / name, videos)

    def build(self, out="new", *extra):
        return subprocess.run(
            [sys.executable, "-B", "-X", "utf8", str(Path(__file__).with_name("candidates.py")),
             "--labels", "labels.tsv", "--asset", "a.db", "--snapshot", "s.db", "--history", ".",
             "--seen-labels", "seen.tsv", "--works", "works.tsv", "--cohorts", "cohorts.tsv",
             "--out", out, *extra], cwd=self.root, capture_output=True, encoding="utf-8")

    def success(self):
        self.prepare()
        result = self.build()
        self.assertEqual(0, result.returncode, result.stderr)
        return json.loads((self.out / "split.json").read_text(encoding="utf-8"))

    def test_only_verified_binary_rows_replace_a_conflicting_historical_label(self):
        old = (self.root / "corpus.tsv").read_bytes()
        split = self.success()
        corpus = (self.out / "corpus.tsv").read_text(encoding="utf-8")
        self.assertEqual(1, corpus.count("历史1" * 15))
        self.assertIn("\t0\t" + "历史1" * 15, corpus)
        for text in ("历史3" * 15, "红" * 30, "异" * 30, "形" * 30):
            self.assertNotIn(text, corpus)
        self.assertEqual(old, (self.root / "corpus.tsv").read_bytes())
        self.assertEqual([1], split["replaced"])
        self.assertEqual([3], split["quarantined"])
        self.assertEqual({"hard-test", "test"}, {split["sources"][str(i)] for i in split["test"]})
        self.assertIn("hard-train", [split["sources"][str(i)] for i in split["train"]])

    def test_work_and_text_transitive_groups_never_cross_splits_and_build_is_repeatable(self):
        split = self.success()
        lines = (self.out / "corpus.tsv").read_text(encoding="utf-8").split("\n")[1:-1]
        ids = {text: int(i) for i, _, text in (line.split("\t") for line in lines)}
        self.assertEqual(len(lines), len(ids))
        parts = {i: p for p in ("train", "val", "test") for i in split[p]}
        self.assertEqual(set(ids.values()), set(parts))
        self.assertEqual({"新正" * 20, "新负" * 20}, {t for t, i in ids.items() if parts[i] == "test"})
        self.assertEqual(1, len({parts[ids[t]] for t in ("历史0" * 15, "桥" * 30, "另外的简介" * 8)}))
        self.assertEqual(0, self.build("again").returncode)
        for name in ("corpus.tsv", "split.json"):
            self.assertEqual((self.out / name).read_bytes(), (self.root / "again" / name).read_bytes())
        self.assertNotEqual(0, self.build().returncode)
        self.assertIn("已存在", self.build(".").stderr)

    def test_test_work_seen_in_frozen_ledger_is_rejected(self):
        self.seen.append(16)
        self.prepare()
        self.assertIn("已见", self.build().stderr)
        self.assertFalse(self.out.exists())

    def test_unresolved_frozen_id_blocks_renamed_holdouts_only(self):
        self.prepare()
        seen = self.root / "seen.tsv"
        for video_id in (16, 17, "016", "0017"):
            with self.subTest(video_id=video_id):
                seen.write_text(HEADER + ledger_row(video_id, "旧名"), encoding="utf-8")
                out = f"renamed-{video_id}"
                self.assertIn("已见", self.build(out).stderr)
                self.assertFalse((self.root / out).exists())
        # 不同编号的同名翻拍可独立评测。已见编号仍可用于开发。
        seen.write_text(HEADER + ledger_row(77, "新正", year="1980") + ledger_row(11, "旧名"),
                        encoding="utf-8")
        result = self.build()
        self.assertEqual(0, result.returncode, result.stderr)
        manifest = json.loads((self.out / "split.json").read_text(encoding="utf-8"))
        self.assertIn("hard-train", [manifest["sources"][str(i)] for i in manifest["train"]])

    def test_seen_library_id_blocks_renamed_and_rewritten_holdouts_only(self):
        self.prepare()
        library(self.root / "old.db", [(16, "旧名", 1980, "旧简介" * 20)])
        result = self.build("new", "--seen-library", "old.db")
        self.assertIn("已见", result.stderr)
        self.assertFalse(self.out.exists())

        library(self.root / "other.db", [(77, "新正", 1980, "翻拍前" * 20),
                                         (11, "开发旧名", 1991, "原简介" * 20)])
        result = self.build("other", "--seen-library", "other.db")
        self.assertEqual(0, result.returncode, result.stderr)
        manifest = json.loads((self.root / "other/split.json").read_text(encoding="utf-8"))
        self.assertIn("hard-train", [manifest["sources"][str(i)] for i in manifest["train"]])

    def test_seen_text_in_frozen_ledger_survives_a_title_change(self):
        self.prepare()
        with (self.root / "seen.tsv").open("a", encoding="utf-8") as f:
            f.write(ledger_row(77, "旧名"))
        for name in ("s.db", "a.db"):
            with closing(sqlite3.connect(self.root / name)) as db, db:
                db.execute("INSERT INTO tb_video VALUES (77,'旧名',2001,?,1)",
                           ("<b>" + "新负" * 20 + "</b>",))
        self.assertIn("已见", self.build().stderr)
        self.assertFalse(self.out.exists())

    def test_missing_year_blocks_renamed_holdout_in_current_and_frozen_ledgers(self):
        self.prepare()
        for name in ("a.db", "s.db"):
            with closing(sqlite3.connect(self.root / name)) as db, db:
                db.execute("INSERT INTO tb_video VALUES (20,'别名',NULL,?,1)", ("<b>" + "新负" * 20 + "</b>",))
        for ledger, reason in (("labels.tsv", "身份"), ("seen.tsv", "已见")):
            with self.subTest(ledger=ledger):
                path = self.root / ledger
                original = path.read_text(encoding="utf-8")
                path.write_text(original + ledger_row(20, "别名", year="", match="不同"), encoding="utf-8")
                result = self.build(ledger + "-out")
                path.write_text(original, encoding="utf-8")
                self.assertEqual(2, result.returncode, result.stderr)
                self.assertIn(reason, result.stderr)
                self.assertFalse((self.root / (ledger + "-out")).exists())

    def test_missing_year_text_only_excludes_without_identity_or_web_credentials(self):
        from review_audit import audit, report
        from web_pool import screen
        self.prepare()
        for name in ("a.db", "s.db"):
            with closing(sqlite3.connect(self.root / name)) as db, db:
                db.execute("INSERT INTO tb_video VALUES (20,'别名',2002,?,1)", ("旧简介" * 15,))
        self.write_uncertain("web.tsv", "异名", "2002", "旧简介" * 15)
        labels = self.root / "labels.tsv"
        for marker in ("同", "未比"):
            with self.subTest(marker=marker):
                labels.write_text(HEADER + ledger_row("020", "别名", year="", match=marker), encoding="utf-8")
                rows = audit(labels, self.root / "a.db", self.root / "s.db", [])
                hints = report(rows, [])
                self.assertEqual({"missing": 1}, hints["status"])
                self.assertEqual({}, hints["identity_checks"])
                self.assertEqual({}, hints["text_sha256"])
                plot, = screen(self.root / "web.tsv", rows, set(), set())
                self.assertEqual("seen", plot["bucket"])
                self.assertEqual("", plot["link_sha256"])

    def test_repeated_seen_labels_exclude_holdout_found_in_first_ledger_only(self):
        self.prepare()
        seen = self.root / "seen.tsv"
        (self.root / "second.tsv").write_bytes(seen.read_bytes())
        with seen.open("a", encoding="utf-8") as f:
            f.write(ledger_row(17, "新负"))
        result = self.build("new", "--seen-labels", "second.tsv")
        self.assertEqual(2, result.returncode, result.stderr)
        self.assertIn("已见", result.stderr)
        self.assertFalse(self.out.exists())

    def test_seen_snapshot_and_earlier_training_round_exclude_old_examples(self):
        self.prepare()
        library(self.root / "before.db", [(76, "之前的题名", 2010, "新正" * 20)])
        self.assertIn("已见", self.build("new", "--seen-library", "before.db").stderr)
        archive = self.root / "archive"
        archive.mkdir()
        text = "新负" * 20
        (archive / "split.json").write_text('{"train":[],"val":[],"test":[0]}')
        (archive / "corpus.tsv").write_text(f"id\tlabel\ttext\n0\t0\t{text}\n", encoding="utf-8")
        (archive / "works.tsv").write_text(
            f"id\ttitle\tyear\tsha256\n0\t同文\t2018\t{digest(text)}\n", encoding="utf-8")
        self.assertIn("已见", self.build("new", "--prior-history", "archive", "archive/works.tsv").stderr)
        self.assertFalse(self.out.exists())

    def test_unchecked_identity_requires_explicit_confirmation_bound_to_the_ruling(self):
        self.current[16] = ("新正", "keep", "未比", "新正" * 20)
        self.prepare()
        self.assertIn("身份", self.build().stderr)
        from review_audit import audit, report
        rows = audit(self.root / "labels.tsv", self.root / "a.db", self.root / "s.db", [])
        hints = report(rows, []).get("identity_checks", {})
        self.assertIn("7", hints)
        (self.root / "checked.tsv").write_text(f"line\tsha256\n7\t{hints['7']}\n", encoding="utf-8")
        result = self.build("new", "--confirmed-identities", "checked.tsv")
        self.assertEqual(0, result.returncode, result.stderr)
        manifest = json.loads((self.out / "split.json").read_text(encoding="utf-8"))
        self.assertEqual([7], manifest["confirmed_lines"])
        labels = self.root / "labels.tsv"
        labels.write_text(labels.read_text(encoding="utf-8").replace("18:16", "19:17"), encoding="utf-8")
        result = self.build("stale", "--confirmed-identities", "checked.tsv")
        self.assertIn("身份", result.stderr)
        self.assertFalse((self.root / "stale").exists())

    def test_only_unchecked_marker_can_be_confirmed(self):
        from review_audit import audit, report
        self.prepare()
        labels = self.root / "labels.tsv"
        original = labels.read_text(encoding="utf-8")
        for marker in ("未比", "不同", "总表无", "未知", ""):
            with self.subTest(marker=marker):
                labels.write_text(original.replace("新正\t2001\t同", f"新正\t2001\t{marker}"), encoding="utf-8")
                out = f"check-{marker}"
                self.assertIn("身份", self.build(out).stderr)
                self.assertFalse((self.root / out).exists())
                rows = audit(labels, self.root / "a.db", self.root / "s.db", [])
                hints = report(rows, [])
                # 也试用旧版对任意标记发放的指纹，避免只在输出里隐藏它。
                old_check = digest(json.dumps([7, "C", "16", "新正", "2001", marker, "keep",
                                               "2026-10-12T18:16", "新正" * 20], ensure_ascii=False))
                (self.root / "checked.tsv").write_text(f"line\tsha256\n7\t{old_check}\n", encoding="utf-8")
                result = self.build(out, "--confirmed-identities", "checked.tsv")
                if marker == "未比":
                    self.assertEqual(old_check, hints["identity_checks"]["7"])
                    self.assertEqual(digest("新正" * 20), hints["text_sha256"]["7"])
                    self.assertEqual(0, result.returncode, result.stderr)
                else:
                    self.assertIn("身份", result.stderr)
                    self.assertNotIn("7", hints["identity_checks"])
                    self.assertNotIn("7", hints["text_sha256"])
                    self.assertFalse((self.root / out).exists())

    def test_isolated_markers_do_not_issue_web_links(self):
        from review_audit import audit
        from web_pool import screen
        self.prepare()
        self.write_uncertain("plot.tsv", "困难", "2001", "网上剧情" * 10)
        labels = self.root / "labels.tsv"
        original = labels.read_text(encoding="utf-8")
        for marker in ("同", "未比", "不同", "总表无", "未知", ""):
            with self.subTest(marker=marker):
                labels.write_text(original.replace("困难\t2001\t同", f"困难\t2001\t{marker}"), encoding="utf-8")
                rows = audit(labels, self.root / "a.db", self.root / "s.db", [])
                plot, = screen(self.root / "plot.tsv", rows, set(), set())
                if marker in {"同", "未比"}:
                    self.assertEqual("linked", plot["bucket"])
                    self.assertTrue(plot["link_sha256"])
                else:
                    self.assertEqual("seen", plot["bucket"])
                    self.assertEqual("", plot["link_sha256"])
                    self.assertEqual("", plot["line"])

    def test_fresh_text_for_a_historical_work_is_not_independent(self):
        self.current[16] = ("旧9", "keep", "同", "新正" * 20)
        self.prepare()
        self.assertIn("已见", self.build().stderr)

    def test_equivalent_historical_text_cannot_be_an_independent_negative(self):
        self.current[17] = ("新负", "notred", "同", "历史8" * 15)
        self.prepare()
        self.assertIn("已见", self.build().stderr)

    def test_ambiguous_hard_sample_and_stale_work_map_fail_closed(self):
        self.cohorts[12] = "hard-train"
        self.prepare()
        self.assertIn("身份", self.build().stderr)
        path = self.root / "works.tsv"
        path.write_text(path.read_text(encoding="utf-8").replace(digest("历史1" * 15), "x"), encoding="utf-8")
        self.assertIn("works", self.build().stderr)
        self.assertFalse(self.out.exists())

    def test_opposing_verified_labels_on_the_same_text_cannot_silently_override(self):
        self.current[20] = ("新作", "keep", "同", "难" * 30)
        self.prepare()
        self.assertIn("冲突", self.build().stderr)
        self.assertFalse(self.out.exists())

    def test_holdout_requires_both_classes_and_explicit_hard_negatives(self):
        self.cohorts[17] = "test"
        self.prepare()
        self.assertIn("hard-test", self.build().stderr)
        self.assertFalse(self.out.exists())

    def test_unverified_text_equivalent_to_new_holdout_is_not_admitted(self):
        self.current[20] = ("别的作品", "notred", "未比", "新负" * 20)
        self.prepare()
        self.assertIn("身份", self.build().stderr)
        self.assertFalse(self.out.exists())

    def test_review_corrected_group_stratifies_by_new_label(self):
        self.historical = [(f"旧{i}", 1, f"历史{i}" * 15) for i in range(10)]
        self.write_history()
        self.current.pop(19)
        self.current.pop(18)
        self.current[20] = ("旧2", "notred", "同", "历史2" * 15)
        split = self.success()
        self.assertEqual([1, 2], split["replaced"])
        self.assertIn("review", [split["sources"][str(i)] for i in split["val"]])

    def screen(self):
        self.prepare()
        rows = [
            ("困难", "另一个版本的完整剧情" * 5),
            ("网上新作", "从前未比对的剧情" * 6),
            ("改名", "历史9" * 15),
            ("同篇甲", "重合" * 20), ("同篇乙", "重合" * 20),
            ("简介不足", "短" * 29), ("形态拒", "只供人工核查" * 8),
        ]
        with (self.root / "web.tsv").open("w", encoding="utf-8", newline="") as f:
            writer = csv.writer(f, delimiter="\t")
            writer.writerow("title year plot page_id revision_id source_url attribution license license_url changes".split())
            for n, (title, plot) in enumerate(rows, 1):
                writer.writerow([title, "2001", plot, n, n+10, f"https://example.org/{n}",
                                 "作者", "CC BY-SA 4.0", "https://example.org/license", "提取剧情"])
        result = subprocess.run(
            [sys.executable, "-B", "-X", "utf8", str(Path(__file__).with_name("web_pool.py")),
             "--labels", "labels.tsv", "--asset", "a.db", "--snapshot", "s.db", "--history", ".",
             "--web", "web.tsv", "--out", "pool"], cwd=self.root, capture_output=True, encoding="utf-8")
        self.assertEqual(0, result.returncode, result.stderr)
        with (self.root / "pool/screened.tsv").open(encoding="utf-8-sig", newline="") as f:
            return list(csv.DictReader(f, delimiter="\t"))

    def test_web_pool_preserves_sources_without_assigning_labels(self):
        rows = self.screen()
        self.assertEqual(["linked", "pending", "seen", "ambiguous", "ambiguous", "short", "seen"],
                         [r["bucket"] for r in rows])
        self.assertTrue(rows[0]["link_sha256"])
        self.assertFalse(any(r["link_sha256"] for r in rows[1:]))
        self.assertNotIn("label", rows[0])
        self.assertEqual("https://example.org/2", rows[1]["source_url"])
        self.assertEqual("作者", rows[1]["attribution"])

    def test_web_examples_already_read_are_excluded_even_without_a_training_link(self):
        self.current[16] = ("网上新作", "keep", "同", "不同版本的剧情" * 8)
        self.screen()
        result = self.build("new", "--seen-web", "web.tsv")
        self.assertIn("已见", result.stderr)
        self.assertFalse(self.out.exists())

    def write_uncertain(self, path, title, year, plot, /, **overrides):
        fields = ("title year plot kind source_title source_url page_id revision_id revision_utc "
                  "fetched_utc section category_hint year_evidence attribution license license_url changes").split()
        with (self.root / path).open("w", encoding="utf-8-sig", newline="") as f:
            writer = csv.DictWriter(f, fieldnames=fields, delimiter="\t")
            writer.writeheader()
            row = dict(title=title, year=year, plot=plot, page_id=77, revision_id=88,
                       source_url="https://example.org/77", attribution="作者", license="CC BY-SA 4.0",
                       license_url="https://example.org/license", changes="提取剧情")
            writer.writerow(row | overrides)

    def test_uncertain_web_blocks_all_years_and_cleaned_text_even_after_renaming(self):
        self.prepare()
        for n, (title, year, plot) in enumerate([
            ("新·正", "", "另一版本" * 10),
            ("新负", "1948", "另一个版本" * 10),
            ("网上旧名", "", "<p>" + "新负" * 20 + "</p>"),
        ]):
            with self.subTest(title=title):
                self.write_uncertain("year_uncertain.tsv", title, year, plot)
                out = f"excluded-{n}"
                result = self.build(out, "--seen-web-uncertain", "year_uncertain.tsv")
                self.assertIn("已见", result.stderr)
                self.assertFalse((self.root / out).exists())

    def test_uncertain_web_only_excludes_and_keeps_other_holdouts(self):
        self.prepare()
        self.write_uncertain("first.tsv", "困难", "", "只见过的剧情" * 10)
        self.write_uncertain("next.tsv", "网上新作", "2002", "另一段剧情" * 10)
        args = ("--seen-web-uncertain", "first.tsv", "--seen-web-uncertain", "next.tsv")
        result = self.build("new", *args)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(0, self.build("control").returncode)
        self.assertEqual((self.root / "control/corpus.tsv").read_bytes(), (self.out / "corpus.tsv").read_bytes())
        manifest = json.loads((self.out / "split.json").read_text(encoding="utf-8"))
        self.assertEqual({}, manifest["web_plots"])
        self.write_uncertain("first.tsv", "新正", "", "只见过的剧情" * 10)
        self.assertIn("已见", self.build("repeated", *args).stderr)
        self.assertFalse((self.root / "repeated").exists())

    def test_uncertain_web_keeps_required_source_content_and_strict_regular_years(self):
        self.prepare()
        self.write_uncertain("missing.tsv", "网上新作", "", "待核剧情" * 10)
        self.assertIn("外部剧情", self.build("strict", "--seen-web", "missing.tsv").stderr)
        self.assertFalse((self.root / "strict").exists())
        for field in ("plot", "source_url", "license", "attribution", "changes"):
            with self.subTest(field=field):
                # 使用真实表头，除年份和当前字段外，必填列均有值。
                self.write_uncertain("bad.tsv", "网上新作", "", "待核剧情" * 10, **{field: ""})
                result = self.build(field, "--seen-web-uncertain", "bad.tsv")
                self.assertIn("缺少来源、许可或内容", result.stderr)
                self.assertFalse((self.root / field).exists())

    def test_uncertain_web_cannot_also_be_confirmed_as_training_input(self):
        linked = self.screen()[0]
        (self.root / "links.tsv").write_text(
            "page_id\tline\tsha256\n1\t9\t" + linked["link_sha256"] + "\n", encoding="utf-8")
        result = self.build("new", "--seen-web-uncertain", str(self.root / "web.tsv"),
                            "--confirmed-plots", "web.tsv", "links.tsv")
        self.assertIn("年份待核", result.stderr)
        self.assertFalse(self.out.exists())

    def test_uncertain_web_excludes_selected_copies_extracts_page_and_clean_text(self):
        linked = self.screen()[0]
        (self.root / "links.tsv").write_text(
            "page_id\tline\tsha256\n1\t9\t" + linked["link_sha256"] + "\n", encoding="utf-8")
        web = (self.root / "web.tsv").read_bytes()
        (self.root / "copy.tsv").write_bytes(web)
        (self.root / "extract.tsv").write_bytes(b"".join(web.splitlines(keepends=True)[:2]))
        self.write_uncertain("page.tsv", "旧标题", "", "修订之前" * 10, page_id=1)
        self.write_uncertain("text.tsv", "另一页面", "1981", "<p>" + linked["plot"] + "</p>")
        args = ("--confirmed-plots", "web.tsv", "links.tsv")
        for case in ("copy", "extract", "page", "text"):
            with self.subTest(case=case):
                result = self.build(case, "--seen-web-uncertain", case + ".tsv", *args)
                self.assertIn("年份待核", result.stderr)
                self.assertFalse((self.root / case).exists())

        # 待核表命中未选中的第 2 页，不影响第 1 页和对应台账。
        self.write_uncertain("other.tsv", "困难", "", "从前未比对的剧情" * 6, page_id=2)
        result = self.build("new", "--seen-web-uncertain", "other.tsv", *args)
        self.assertEqual(0, result.returncode, result.stderr)
        manifest = json.loads((self.out / "split.json").read_text(encoding="utf-8"))
        self.assertEqual({"1"}, set(manifest["web_plots"]))
        self.assertIn("web-train", [manifest["sources"][str(i)] for i in manifest["train"]])
        self.assertIn("难" * 30, (self.out / "corpus.tsv").read_text(encoding="utf-8"))

    def test_only_explicitly_linked_web_plot_is_training_only_and_stale_link_fails(self):
        linked = self.screen()[0]
        (self.root / "links.tsv").write_text(
            "page_id\tline\tsha256\n1\t9\t" + linked["link_sha256"] + "\n", encoding="utf-8")
        args = ("--confirmed-plots", "web.tsv", "links.tsv")
        result = self.build("new", *args)
        self.assertEqual(0, result.returncode, result.stderr)
        split = json.loads((self.out / "split.json").read_text(encoding="utf-8"))
        ids = [int(i) for i,s in split["sources"].items() if s == "web-train"]
        self.assertEqual(1, len(ids))
        self.assertIn(ids[0], split["train"])
        self.assertEqual(1, split["origins"][str(ids[0])])
        corpus = (self.out / "corpus.tsv").read_text(encoding="utf-8")
        self.assertIn(f"{ids[0]}\t0\t" + "另一个版本的完整剧情" * 5, corpus)
        self.assertNotIn("从前未比对", corpus)
        web = self.root / "web.tsv"
        web.write_text(web.read_text(encoding="utf-8").replace("完整剧情", "修改剧情"), encoding="utf-8")
        self.assertIn("指纹", self.build("stale", *args).stderr)
        self.assertFalse((self.root / "stale").exists())

    def registry(self, *extra):
        return subprocess.run(
            [sys.executable, "-B", "-X", "utf8", str(Path(__file__).with_name("source_registry.py")),
             "register", "sources.json", "--seen-labels", "seen.tsv", *extra],
            cwd=self.root, capture_output=True, encoding="utf-8")

    def registered_build(self, out="new", *extra):
        return subprocess.run(
            [sys.executable, "-B", "-X", "utf8", str(Path(__file__).with_name("candidates.py")),
             "--labels", "labels.tsv", "--asset", "a.db", "--snapshot", "s.db", "--history", ".",
             "--source-registry", "sources.json", "--works", "works.tsv", "--cohorts", "cohorts.tsv",
             "--out", out, *extra], cwd=self.root, capture_output=True, encoding="utf-8")

    def checklist(self):
        return subprocess.run(
            [sys.executable, "-B", "-X", "utf8", str(Path(__file__).with_name("source_registry.py")),
             "check", "sources.json"], cwd=self.root, capture_output=True, encoding="utf-8")

    def test_registry_checks_counts_duplicates_and_all_missing_sources_before_build(self):
        self.prepare()
        (self.root / "copy.tsv").write_bytes((self.root / "seen.tsv").read_bytes())
        dup = self.registry("--seen-labels", "copy.tsv")
        self.assertIn("重复", dup.stderr)
        self.assertFalse((self.root / "sources.json").exists())
        library(self.root / "old.db", [(77, "旧作", 1981, "资料" * 20)])
        self.assertEqual(0, self.registry("--seen-library", "old.db").returncode)
        report = json.loads(self.checklist().stdout)
        self.assertEqual([2, 1], [r["rows"] for r in report["sources"]])
        self.assertFalse(self.out.exists())
        registry = self.root / "sources.json"
        original = registry.read_text(encoding="utf-8")
        record = json.loads(original)
        record["sources"].pop()
        registry.write_text(json.dumps(record), encoding="utf-8")
        self.assertNotEqual(0, self.checklist().returncode)
        registry.write_text(original, encoding="utf-8")
        (self.root / "old.db").unlink()
        (self.root / "seen.tsv").unlink()
        missing = self.checklist()
        self.assertEqual(2, missing.returncode)
        self.assertIn("seen.tsv", missing.stderr)
        self.assertIn("old.db", missing.stderr)
        self.assertEqual(2, self.registered_build().returncode)
        self.assertFalse(self.out.exists())

    def test_registered_archive_is_checked_as_a_pair_and_never_overwritten(self):
        self.prepare()
        result = self.registry("--prior-history", ".", "works.tsv")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(10, json.loads(self.checklist().stdout)["sources"][1]["rows"])
        original = (self.root / "sources.json").read_bytes()
        self.assertNotEqual(0, self.registry().returncode)
        self.assertEqual(original, (self.root / "sources.json").read_bytes())
        (self.root / "works.tsv").unlink()
        self.assertIn("works.tsv", self.checklist().stderr)

    def test_registry_rejects_incomplete_permissions_and_keeps_uncertain_web_exclusion_only(self):
        self.prepare()
        self.write_uncertain("bad.tsv", "另作", "1997", "未授权" * 12, license="")
        self.assertIn("许可", self.registry("--seen-web", "bad.tsv").stderr)
        self.write_uncertain("early.tsv", "新正", "", "只见过的剧情" * 10)
        result = self.registry("--seen-web-uncertain", "early.tsv")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("已见", self.registered_build().stderr)
        result = self.registered_build("other", "--confirmed-plots", "early.tsv", "links.tsv")
        self.assertIn("已登记", result.stderr)
        self.assertFalse(self.out.exists())
        self.assertFalse((self.root / "other").exists())

    def test_registry_drives_exclusions_and_cannot_be_mixed_with_unregistered_inputs(self):
        self.prepare()
        library(self.root / "old.db", [(16, "改名", 1981, "资料" * 20)])
        self.assertEqual(0, self.registry("--seen-library", "old.db").returncode)
        self.assertIn("已见", self.registered_build().stderr)
        self.assertIn("混用", self.registered_build("mixed", "--seen-labels", "seen.tsv").stderr)
        self.assertFalse((self.root / "mixed").exists())
        self.assertFalse(self.out.exists())

    def test_candidate_requires_intact_frozen_registry_again_before_evaluation(self):
        from candidate_run import load_candidate
        self.success()
        with self.assertRaisesRegex(ValueError, "登记"):
            load_candidate(self.out)
        self.assertEqual(0, self.registry().returncode)
        built = self.registered_build("checked")
        self.assertEqual(0, built.returncode, built.stderr)
        checked = self.root / "checked"
        directory = self.root / "sources.json"
        _, split = load_candidate(checked, directory)
        self.assertEqual(2, len(split["test"]))
        self.assertNotIn(str(self.root), json.dumps(split))
        seen = self.root / "seen.tsv"
        seen.write_text(seen.read_text(encoding="utf-8").replace("旧1", "旧9"), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "变动"):
            load_candidate(checked, directory)
        self.assertFalse((checked / "run").exists())

    def test_split_manifest_validation_rejects_change_before_training(self):
        split = self.success()
        split["val"][0], split["test"][0] = split["test"][0], split["val"][0]
        (self.out / "split.json").write_text(json.dumps(split), encoding="utf-8")
        result = subprocess.run([sys.executable, "-B", "-X", "utf8",
                                 str(Path(__file__).with_name("candidate_run.py")), str(self.out)],
                                capture_output=True, encoding="utf-8", cwd=self.root)
        self.assertEqual(2, result.returncode)
        self.assertIn("切分", result.stderr)
        self.assertFalse((self.out / "run").exists())

    def test_offline_tiny_electra_train_export_qdq_and_single_evaluation(self):
        # 固定的 32 条验证集校准需要每类至少 16 个独立作品。
        self.historical.extend((f"合成{i}", i % 2, f"合成简介{i}" * 8) for i in range(10, 350))
        self.write_history()
        (self.root / "split.json").write_text(json.dumps(
            {"train": list(range(348)), "val": [348], "test": [349]}))
        self.prepare()
        self.assertEqual(0, self.registry().returncode)
        self.assertEqual(0, self.registered_build().returncode)
        split = json.loads((self.out / "split.json").read_text(encoding="utf-8"))
        from candidate_run import run
        from transformers import BertTokenizerFast, ElectraConfig, ElectraForSequenceClassification
        import torch

        torch.manual_seed(1234)
        model_dir = self.root / "tiny"
        model_dir.mkdir()
        vocab = ["[PAD]", "[UNK]", "[CLS]", "[SEP]", "[MASK]"] + list("合成简介历史新正负0123456789")
        vocab_file = model_dir / "vocab.txt"
        vocab_file.write_text("\n".join(vocab) + "\n", encoding="utf-8")
        BertTokenizerFast(vocab_file=str(vocab_file)).save_pretrained(model_dir)
        config = ElectraConfig(vocab_size=len(vocab), embedding_size=8, hidden_size=8,
                               num_hidden_layers=1, num_attention_heads=1, intermediate_size=16)
        ElectraForSequenceClassification(config).save_pretrained(model_dir)
        result = run(self.out, base=str(model_dir), registry=self.root / "sources.json")
        report = json.loads((self.out / "run/candidate_report.json").read_text(encoding="utf-8"))
        self.assertEqual(1, result)  # 随机小模型不应通过准确率门槛
        self.assertFalse(report["offline_passed"])
        self.assertEqual(2, report["int8"]["n"])
        self.assertEqual(2, report["fp32"]["n"])
        self.assertEqual(32, len(report["calibration"]))
        self.assertTrue(set(report["calibration"]) <= set(split["val"]))
        self.assertTrue((self.out / "run/model_int8.onnx").is_file())
        self.assertEqual(51, len((self.out / "run/parity.tsv").read_text(encoding="utf-8").splitlines()))
        with self.assertRaises(FileExistsError):
            run(self.out, base=str(model_dir))
