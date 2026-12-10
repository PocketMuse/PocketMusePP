import unittest
from pathlib import Path

from measure import INTENTS, read_rows, repeated, summarize

ROOT = Path(__file__).resolve().parent


class EvaluationContract(unittest.TestCase):
    def test_disjoint_inputs_and_valid_fixtures(self):
        import json
        from struct import unpack
        sets = [read_rows(ROOT / name) for name in ("dev.jsonl", "context-dev.jsonl", "holdout.jsonl")]
        rows = [r for group in sets for r in group]
        self.assertGreaterEqual(len(rows), 50)
        self.assertEqual(len({r["input"] for r in rows}), len(rows))
        self.assertEqual(len({r["id"] for r in rows}), len(rows))
        self.assertEqual(set(INTENTS), {r["intent"] for r in sets[-1]})
        fixtures = json.loads((ROOT / "fixtures/index.json").read_text(encoding="utf8"))
        for row in rows:
            ids = [value for role, value in row.get("history", []) if role == "Image"]
            if "fixture" in row:
                ids.append(row["fixture"])
            for key in ids:
                data = (ROOT / "fixtures" / fixtures[key]["file"]).read_bytes()
                self.assertEqual(data[:8], b"\x89PNG\r\n\x1a\n")
                self.assertEqual(unpack(">II", data[16:24]), (512, 512))

    def test_unavailable_edit_is_a_router_mistake_without_an_image_attempt(self):
        row = dict(id="x", profile="D", mode="independent", expected="CLARIFY", router="EDIT",
                   handler="Clarify", selection="text", attempt=False, parsed=False, valid=False,
                   engineInvoked=False, elapsed_us=1234, events=[], calls=[
                       dict(role=r, raw=t, finish="Stop", tokens=1, load_us=5, inference_us=8)
                       for r,t in [("Router","EDIT"),("Clarify","Which image?")]])
        stats = summarize([row])
        self.assertEqual(stats["unnecessary_router_image"]["n"], 1)
        self.assertEqual(stats["unnecessary_call_attempt"]["n"], 0)
        self.assertIsNone(stats["unnecessary_real_image"]["pct"])
        self.assertEqual(stats["confusion"]["CLARIFY"]["EDIT"], 1)
        self.assertEqual(stats["confirmed_loads"], 2)

    def test_literal_repetition(self):
        self.assertTrue(repeated("red sail. white sky. red sail. white sky."))
        self.assertTrue(repeated("a sail a sail"))
        self.assertFalse(repeated("red sail, blue water"))


if __name__ == "__main__":
    unittest.main()
