import unittest
from pathlib import Path

from results import load, summarize

HERE = Path(__file__).resolve().parent


class ResultsTest(unittest.TestCase):
    def test_wrong_route_can_still_clarify_without_image_attempt(self):
        row = dict(id="x", expected="CLARIFY", profile="U", mode="independent", router="EDIT",
                   selection="text", tool=None, text="Which one?", valid=False, attempt=False,
                   parsed=False, engineInvoked=False, calls=[], events=[], elapsed_us=1000)
        stats = summarize([row])
        self.assertEqual(stats["router3"], [0, 1])
        self.assertEqual(stats["action"], [1, 1])
        self.assertEqual(stats["extra_attempt"], [0, 1])
        self.assertIsNone(stats["extra_execution"])

    def test_parsed_invalid_call_does_not_count_as_an_executable_action(self):
        row = dict(id="x", expected="EDIT", profile="V", mode="independent", router="EDIT",
                   selection="edit_image", tool=None, text=None, valid=False, attempt=True,
                   parsed=True, engineInvoked=False, calls=[], events=[], elapsed_us=1000)
        stats = summarize([row])
        self.assertEqual(stats["action"], [0, 1])
        self.assertEqual(stats["parameters"], [0, 1])
        self.assertEqual(stats["parse"], [1, 1])

    def test_correct_chat_route_cannot_hide_wrong_pixel_answer(self):
        row = dict(id="x", expected="VISION", profile="U", mode="independent", router="CHAT",
                   selection="text", tool=None, text="Red.", valid=False, attempt=False,
                   parsed=False, engineInvoked=False, calls=[], events=[], elapsed_us=1000)
        stats = summarize([row], [dict(id="x", vision="0", parameters="", note="Black fixture.")])
        self.assertEqual(stats["router3"], [1,1])
        self.assertEqual(stats["action"], [1,1])
        self.assertEqual(stats["rubric"], [0,1])

    def test_sequential_image_failure_is_not_a_successful_final_action(self):
        row = dict(id="x", expected="GENERATE", profile="U", mode="sequential", router="GENERATE",
                   selection="generate_image", tool="generate_image", text=None, valid=True, attempt=True,
                   parsed=True, engineInvoked=True, calls=[], events=["ToolCallStarted","Failed"], elapsed_us=1000)
        stats = summarize([row])
        self.assertEqual(stats["selection"], [1,1])
        self.assertEqual(stats["action"], [0,1])
        self.assertEqual(stats["real_calls"], 1)
        self.assertEqual(stats["image_completions"], 0)

    def test_validation_is_disjoint_and_has_pixel_counterexample(self):
        import hashlib
        import struct
        import json
        data = HERE / "validation.jsonl"
        self.assertEqual(hashlib.sha256(data.read_bytes().replace(b"\r\n", b"\n")).hexdigest(),
                         "f007b5caea9366df969376e744f4f5fa8298e2b1395494e195076817c511795a")
        rows = load(data)
        self.assertEqual(len({r["id"] for r in rows}), 24)
        old = [r["input"] for file in ("../cases.jsonl","../stage1b/dev.jsonl",
               "../stage1b/context-dev.jsonl","../stage1b/holdout.jsonl") for r in load(HERE/file)]
        self.assertFalse(set(old) & {r["input"] for r in rows})
        fixtures = json.loads((HERE/"fixtures/index.json").read_text(encoding="utf8"))
        for row in rows:
            for role, key in row.get("history", []):
                if role == "Image":
                    data = (HERE/"fixtures"/fixtures[key]["file"]).read_bytes()
                    self.assertEqual(struct.unpack(">II",data[16:24]), (512,512))
        self.assertIn("red", fixtures["mark"]["prompt"])
        self.assertIn("Black", next(r["rubric"] for r in rows if r["id"] == "n11"))


if __name__ == "__main__":
    unittest.main()
