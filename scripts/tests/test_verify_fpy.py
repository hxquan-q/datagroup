import sys
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
with patch("urllib.request.urlopen", side_effect=AssertionError("unexpected network access")):
    import verify_fpy as verify


def result(columns, rows, **options):
    statement = dict(success=True, columns=columns, rows=rows, returned_rows=len(rows), truncated=False)
    statement.update(options)
    return {"success": True, "data": {"metric": {"code": "fpy"}, "execution": {"results": [statement]}}}


class FpyTest(unittest.TestCase):
    def test_total(self):
        for value, valid in [(0.9, True), ("0.900000", True), (0.98, False), (None, False), ("NaN", False)]:
            self.assertEqual(verify.matches(result(["metric_value"], [[value]]), {None: "0.90"}), valid)

    def test_groups(self):
        expected = {"L1": "0.96", "L2": "0.84"}
        rows = [[0.84, "L2"], [0.96, "L1"]]
        def check(data, **options):
            return verify.matches(result(["metric_value", "line"], data, **options), expected)
        self.assertTrue(check(rows))
        self.assertFalse(check(rows, truncated=True))
        self.assertFalse(check(rows, success=False))
        self.assertFalse(check(rows, returned_rows=1))
        self.assertFalse(check(rows + rows[:1]))
        self.assertFalse(check(rows[:1]))
        self.assertFalse(check([[0.84, "L1"], [0.96, "L2"]]))

    def test_only_explicit_tool_denial_counts(self):
        denied = {"success": False, "error": {"error_category": "PERMISSION_DENIED"}}
        self.assertTrue(verify.denied(denied))
        for invalid in [{"_err": 403}, {}, {**denied, "success": True}, {**denied, "data": {"rows": [[1]]}},
                        {"success": False, "error": {"error_category": "TIMEOUT"}}]:
            self.assertFalse(verify.denied(invalid))
