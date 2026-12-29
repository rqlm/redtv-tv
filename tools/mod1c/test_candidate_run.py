import unittest


class GateTest(unittest.TestCase):
    def test_strict_accuracy_pending_rejection_and_hard_negative_denominators(self):
        from candidate_run import metrics
        m = metrics([1, 1, 1, 0, 0, 0], [.85, .25, .5, .85, .25, .5],
                    ["test"] * 3 + ["hard-test", "hard-test", "test"])
        self.assertEqual((2, 2, 1, 1), (m["correct"], m["pending"], m["false_reject"], m["false_fit"]))
        self.assertEqual(2 / 6, m["accuracy"])
        self.assertEqual(0.5, m["hard_false_fit_rate"])
        self.assertEqual(1, m["by_source"]["test"]["false_reject"])
        self.assertFalse(m["passed"])

    def test_exact_gate_boundaries_and_missing_denominators(self):
        from candidate_run import metrics
        sources = ["test"] * 30 + ["hard-test"] * 20
        self.assertTrue(metrics([1] * 30 + [0] * 20, [1.] * 31 + [0.] * 19, sources)["passed"])
        for ys, ps, groups in [([1], [1.], ["test"]), ([0], [0.], ["hard-test"]),
                               ([1, 0], [float("nan"), 0.], ["test", "hard-test"]),
                               ([1, 0], [1., 0.], ["hard-test", "test"])]:
            with self.assertRaises(ValueError):
                metrics(ys, ps, groups)
