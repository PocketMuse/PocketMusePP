"""Report matched U/U-text latency and the isolated token-cap diagnostic."""
from pathlib import Path
from statistics import median
from results import load

ROOT = Path(__file__).resolve().parent / "runs"


def main():
    full = {r["id"]: r for r in load(ROOT / "regression40-U.jsonl")}
    for file in ("paired-U-text", "cap512"):
        matched = load(ROOT / (file + ".jsonl"))
        baseline = [full[r["id"]] for r in matched]
        print(file)
        for a, b in zip(baseline, matched):
            assert (a["input"], a["seed"], a["router"], a["handler"]) == (b["input"], b["seed"], b["router"], b["handler"])
            x, y = a["calls"][-1], b["calls"][-1]
            assert x["tools"] == y["tools"] == 0
            if file == "paired-U-text":
                assert x["pixels"] and not y["pixels"] and x["limit"] == y["limit"]
            else:
                assert x["pixels"] == y["pixels"] and y["limit"] == 512
            print(a["id"], "vision ms", round(x["vision_us"]/1000,1), round(y["vision_us"]/1000,1),
                  "tokens", x["tokens"], y["tokens"], "finish", x["finish"], y["finish"])
        for rows in (baseline, matched):
            print(rows[0]["profile"], "median request ms", round(median(r["elapsed_us"] for r in rows)/1000,2),
                  "median vision ms", round(median(r["calls"][-1]["vision_us"] for r in rows)/1000,2))


if __name__ == "__main__":
    main()
