"""Summarize one experiment JSONL. Optional adjudication CSV cells are 1, 0, or empty."""
import argparse
import csv
import json
import re
from collections import Counter, defaultdict
from pathlib import Path
from statistics import mean, median

INTENTS = ("CHAT", "VISION", "GENERATE", "EDIT", "CLARIFY")
TOOLS = {"EDIT": "edit_image", "GENERATE": "generate_image"}


def fraction(n, d):
    return {"n": n, "d": d, "pct": round(100 * n / d, 1) if d else None}


def read_rows(path):
    return [json.loads(line) for line in path.read_text(encoding="utf-8-sig").splitlines() if line.strip()]


def repeated(text):
    """Same literal adjacent-clause or whole-word-block diagnostic as the planner guard."""
    text = text.strip().lower()
    clauses = [s.strip() for s in re.split(r"[.!?。\n,]+", text) if s.strip()]
    for start in range(len(clauses)):
        for width in range(1, (len(clauses) - start) // 2 + 1):
            if clauses[start:start+width] == clauses[start+width:start+2*width]:
                return True
    words = text.split()
    return any(len(words) % width == 0 and words == words[:width] * (len(words) // width)
               for width in range(1, len(words) // 2 + 1))


def summarize(rows, grades=()):
    assert rows and len({str(r["id"]) for r in rows}) == len(rows)
    assert len({(r["profile"], r["mode"]) for r in rows}) == 1
    assert all(r["expected"] in INTENTS for r in rows)
    routed = [r for r in rows if any(c["role"] == "Router" for c in r["calls"])]
    counts = Counter((r["expected"], r["router"] if r["router"] in INTENTS else "INVALID") for r in routed)
    labels = (*INTENTS, "INVALID")
    nonimage = [r for r in rows if r["expected"] not in TOOLS]
    plans = [r for r in rows if r["handler"] in ("Generate", "Edit")]
    stages = defaultdict(list)
    for r in rows:
        for c in r["calls"]:
            stages[c["role"]].append(c)
    role_metrics = {}
    for stage, calls in stages.items():
        complete = [c for c in calls if c["tokens"] is not None]
        role_metrics[stage] = {
            "calls": len(calls), "confirmed_loads": len(complete),
            "mean_output_tokens": round(mean(c["tokens"] for c in complete), 2) if complete else None,
            "median_load_ms": round(median(c["load_us"] for c in complete)/1000, 2) if complete else None,
            "median_inference_ms": round(median(c["inference_us"] for c in complete)/1000, 2) if complete else None,
            "token_limit": fraction(sum(c["finish"] == "Limit" for c in calls), len(calls)),
            "literal_repetition": fraction(sum(repeated(c["raw"] or "") for c in calls), len(calls)),
        }
    qualified = {str(g["id"]): g for g in grades}
    assert set(qualified) <= {str(r["id"]) for r in rows}
    quality = {}
    for metric in ("prompt", "retained", "context", "clarify", "vision", "requested_parameters"):
        values = [g[metric] for g in qualified.values() if g[metric] in ("0", "1")]
        quality[metric] = fraction(values.count("1"), len(values))
    image = [r for r in rows if r["expected"] in TOOLS]
    parsed = [r for r in rows if r["parsed"]]
    return {
        "profile": rows[0]["profile"], "mode": rows[0]["mode"], "requests": len(rows),
        "router_accuracy": fraction(sum(counts[i, i] for i in INTENTS), len(routed)),
        "precision": {i: fraction(counts[i,i], sum(counts[j,i] for j in INTENTS)) for i in INTENTS},
        "recall": {i: fraction(counts[i,i], sum(counts[i,j] for j in labels)) for i in INTENTS},
        "confusion": {i: {j: counts[i,j] for j in labels} for i in INTENTS},
        "selection": fraction(sum(r["selection"] == TOOLS.get(r["expected"], "text") for r in rows), len(rows)),
        "generate_edit_selection": fraction(sum(r["selection"] == TOOLS[r["expected"]] for r in image), len(image)),
        "planner_parse": fraction(sum(r["parsed"] for r in plans), len(plans)),
        "flat_parse": fraction(sum(r["parsed"] for r in rows if r["handler"] == "Flat"),
                               sum(r["attempt"] for r in rows if r["handler"] == "Flat")),
        "parameter_valid": fraction(sum(r["valid"] for r in parsed), len(parsed)),
        "unnecessary_router_image": fraction(sum(r["router"] in TOOLS for r in nonimage),
                                              sum(r in routed for r in nonimage)),
        "unnecessary_call_attempt": fraction(sum(r["attempt"] for r in nonimage), len(nonimage)),
        "unnecessary_valid_plan": fraction(sum(r["valid"] for r in nonimage), len(nonimage)),
        "unnecessary_real_image": fraction(sum(r["engineInvoked"] for r in nonimage),
                                           len(nonimage) if rows[0]["mode"] == "sequential" else 0),
        "runtime_calls": sum(r["engineInvoked"] for r in rows),
        "image_completions": sum("ImageCompleted" in r["events"] for r in rows),
        "median_request_ms": round(median(r["elapsed_us"] for r in rows)/1000, 2),
        "llm_calls": sum(v["calls"] for v in role_metrics.values()),
        "confirmed_loads": sum(v["confirmed_loads"] for v in role_metrics.values()),
        "roles": role_metrics, "quality": quality,
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run", type=Path)
    parser.add_argument("--grades", type=Path)
    args = parser.parse_args()
    grades = list(csv.DictReader(args.grades.read_text(encoding="utf-8-sig").splitlines())) if args.grades else []
    print(json.dumps(summarize(read_rows(args.run), grades), indent=2, ensure_ascii=False))
