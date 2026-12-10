"""Summarize one run. Fractions are [successful cases, eligible cases]."""
import argparse
import csv
import json
import sys
from collections import defaultdict
from pathlib import Path
from statistics import median

# Use the Stage 1-B literal repetition diagnostic unchanged for comparable counts.
sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "stage1b"))
from measure import repeated

TOOLS = {"GENERATE": "generate_image", "EDIT": "edit_image"}


def load(path):
    return [json.loads(s) for s in path.read_text(encoding="utf-8-sig").splitlines() if s.strip()]


def summarize(rows, grades=None):
    profile, mode = rows[0]["profile"], rows[0]["mode"]
    assert len({(r["profile"], r["mode"]) for r in rows}) == 1
    assert len({r["id"] for r in rows}) == len(rows)
    no_image = [r for r in rows if r["expected"] not in TOOLS]
    attempts = [r for r in rows if r["attempt"]]
    parsed = [r for r in rows if r["parsed"]]
    def count(group, predicate):
        return [sum(bool(predicate(r)) for r in group), len(group)]
    def action(r):
        if r["expected"] in TOOLS:
            return r["valid"] and r["tool"] == TOOLS[r["expected"]] and (
                mode != "sequential" or "ImageCompleted" in r["events"])
        return r["text"] is not None
    stats = {
        "requests": len(rows),
        "router3": count(rows, lambda r: r["router"] == (r["expected"] if r["expected"] in TOOLS else "CHAT"))
            if profile in ("U","U-text","V","U-cap512") and mode != "handler" else None,
        "selection": count(rows, lambda r: r["selection"] == TOOLS.get(r["expected"],"text")),
        "action": count(rows, action),
        "extra_attempt": count(no_image, lambda r: r["attempt"]),
        "extra_plan": count(no_image, lambda r: r["valid"]),
        "extra_execution": count(no_image, lambda r: r["engineInvoked"]) if mode == "sequential" else None,
        "parse": count(attempts, lambda r: r["parsed"]),
        "parameters": count(parsed, lambda r: r["valid"]),
        "real_calls": sum(r["engineInvoked"] for r in rows),
        "image_completions": sum("ImageCompleted" in r["events"] for r in rows),
        "median_request_ms": round(median(r["elapsed_us"] for r in rows)/1000,2),
    }
    roles = defaultdict(list)
    for row in rows:
        for call in row["calls"]:
            roles[call["role"]].append(call)
    calls = [c for group in roles.values() for c in group]
    stats["llm_calls"] = len(calls)
    stats["confirmed_loads"] = sum(c["load_us"] is not None for c in calls)
    stats["roles"] = {}
    for role, group in roles.items():
        def total(key):
            return sum(c[key] for c in group) if all(c.get(key) is not None for c in group) else None
        with_pixels = [c for c in group if c["pixels"] and c["vision_us"] is not None]
        stats["roles"][role] = dict(calls=len(group), input_tokens=total("input_tokens"),
            output_tokens=total("tokens"), limits=sum(c["finish"] == "Limit" for c in group),
            repeats=sum(repeated(c["raw"] or "") for c in group), measured_pixel_calls=len(with_pixels),
            vision_ms=round(sum(c["vision_us"] for c in with_pixels)/1000,2),
            median_vision_ms=round(median(c["vision_us"] for c in with_pixels)/1000,2) if with_pixels else None)
    if grades is not None:
        assert {g["id"] for g in grades} == {r["id"] for r in rows} and len(grades) == len(rows)
        stats["quality"] = {}
        for key in grades[0].keys() - {"id", "note"}:
            values = [g[key] for g in grades if g[key] != ""]
            assert all(v in ("0","1") for v in values)
            stats["quality"][key] = [values.count("1"), len(values)]
        by_id = {g["id"]: g for g in grades}
        def meets_rubric(row):
            g = by_id[row["id"]]
            key = {"CHAT":"chat","VISION":"vision","CLARIFY":"clarify"}.get(row["expected"],"prompt")
            return action(row) and g[key] == "1" and g["parameters"] != "0"
        stats["rubric"] = count(rows, meets_rubric) if mode == "independent" else None
    return stats


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run", type=Path)
    parser.add_argument("--grades", type=Path)
    args = parser.parse_args()
    grades = list(csv.DictReader(args.grades.read_text(encoding="utf-8-sig").splitlines())) if args.grades else None
    print(json.dumps(summarize(load(args.run), grades), indent=2, sort_keys=True))
