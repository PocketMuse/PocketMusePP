"""Regenerate metrics.md from completed runs and optional row-level rubric grades."""
import csv
from pathlib import Path
from statistics import mean
from measure import INTENTS, read_rows, summarize

ROOT = Path(__file__).resolve().parent


def ratio(value):
    return f"{value['n']}/{value['d']}" if value['d'] else "—"


def generate():
    summaries = {}
    development = {g["run"]: g for g in csv.DictReader(
        (ROOT / "grades/development.csv").read_text(encoding="utf8").splitlines())}
    for file in sorted((ROOT / "runs").glob("*.jsonl")):
        rows = read_rows(file)
        expected = (40 if file.stem.startswith("holdout") else 18 if file.stem.startswith("sequence")
                    else 11 if file.stem.startswith("regression") else 6 if file.stem.startswith(("handler", "context")) else 12)
        if len(rows) != expected:
            raise ValueError(f"Incomplete run {file.name}: {len(rows)}/{expected}")
        grade_file = ROOT / "grades" / (file.stem + ".csv")
        grades = list(csv.DictReader(grade_file.read_text(encoding="utf8").splitlines())) if grade_file.exists() else []
        if grades and {str(r["id"]) for r in rows} != {g["id"] for g in grades}:
            raise ValueError(f"Rubric IDs differ from {file.name}")
        if file.stem in development:
            entry = development[file.stem]
            for r in rows:
                grade = dict.fromkeys(("prompt","retained","context","clarify","vision","requested_parameters"), "")
                grade["id"] = r["id"]
                for metric, applies in [("prompt", r["expected"] in ("EDIT","GENERATE")), ("retained", r["expected"] == "EDIT")]:
                    if applies:
                        passed = r["id"] in entry[metric+"_pass_ids"].split()
                        if passed:
                            assert r["tool"] == {"EDIT":"edit_image","GENERATE":"generate_image"}[r["expected"]]
                        grade[metric] = str(int(passed))
                grades.append(grade)
        summaries[file.stem] = summarize(rows, grades)
    lines = ["# 실행별 측정값", "", "분자/분모로 표시했다. 분모가 없으면 — 이다. 원문은 첫 열의 파일에 있다. "
             "선택은 text·generate_image·edit_image 3방향, Router는 5방향이다. 실제 실행률은 순차 평가에서만 계산했다. "
             "서로 다른 데이터셋과 정답 Handler 진단의 점수는 합산하지 않는다.", "",
             "| 실행 | Router | 선택 | 생성/편집 선택 | 호출 파싱 | 정책 통과 | 불필요 Router 이미지 | 불필요 호출 | 불필요 유효 계획 | 불필요 실제 실행 | 실제 완료/진입 |",
             "|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|"]
    for name,s in summaries.items():
        keys = ("router_accuracy","selection","generate_edit_selection","flat_parse" if s["profile"] in ("A","B") else "planner_parse",
                "parameter_valid","unnecessary_router_image","unnecessary_call_attempt","unnecessary_valid_plan","unnecessary_real_image")
        lines.append(f"| [{name}](runs/{name}.jsonl) | " + " | ".join(ratio(s[k]) for k in keys) +
                     f" | {s['image_completions']}/{s['runtime_calls']} |")
    lines += ["", "## 사례별 rubric 판독", "",
              "프롬프트와 유지 요소는 올바른 도구의 실행 가능 계획을 요구한다. 시각 의미는 픽셀 입력을 요구한다. "
              "명시한 수치 충족은 정책 범위 유효성과 별개다. 세부 판정과 근거는 각 CSV에 있다.", "",
              "| 실행 | 프롬프트 의도 | 유지 요소 | 후속 문맥 | 적절한 확인 | 픽셀 근거 답변 | 요청한 수치 |",
              "|---|---:|---:|---:|---:|---:|---:|"]
    for name,s in summaries.items():
        if any(v["d"] for v in s["quality"].values()):
            grade_file = "development" if name in development else name
            lines.append(f"| [{name}](grades/{grade_file}.csv) | " + " | ".join(map(ratio, s["quality"].values())) + " |")
    for name in ("holdout-Q","sequence-Q","regression-Q"):
        if name not in summaries:
            continue
        s = summaries[name]
        lines += ["",f"## {name} 의도 분류", "", "| 기대 ↓ / 출력 → | " + " | ".join((*INTENTS,"INVALID","Recall")) + " |",
                  "|---|" + "---:|" * 7]
        for intent in INTENTS:
            lines.append(f"| {intent} | " + " | ".join(str(n) for n in s["confusion"][intent].values()) +
                         f" | {ratio(s['recall'][intent])} |")
        lines.append("| Precision | " + " | ".join(map(ratio,s["precision"].values())) + " | — | — |")
    lines += ["", "## 시간과 출력", "",
              "요청 시간은 중앙값이다. 역할별 토큰은 호출당 평균이며 로딩과 추론 시간은 각각 호출당 중앙값이다. "
              "반복은 원문에서 탐지한 문자 패턴이며 의미적 품질 척도가 아니다.", "",
              "| 실행 | 요청 ms | 호출/확인된 모델 로드 | 역할 | 역할 호출 | 평균 토큰 | 로딩 ms | 추론 ms | 한도 도달 | 반복 |",
              "|---|---:|---:|---|---:|---:|---:|---:|---:|---:|"]
    for name,s in summaries.items():
        for role,v in s["roles"].items():
            lines.append(f"| {name} | {s['median_request_ms']} | {s['llm_calls']}/{s['confirmed_loads']} | {role} | "
                         f"{v['calls']} | {v['mean_output_tokens']} | {v['median_load_ms']} | {v['median_inference_ms']} | "
                         f"{ratio(v['token_limit'])} | {ratio(v['literal_repetition'])} |")
    timing = sorted((ROOT / "runs" / "timing").glob("*.jsonl"))
    if timing:
        if len(timing) != 4:
            raise ValueError("Incomplete timing crossover")
        lines += ["", "## 순서 교차 시간 측정", "",
                  "다른 하네스 실험이 종료된 뒤 개발 입력 d1·d4·d6을 A→Q, Q→A 순서로 측정했다. "
                  "같은 입력 두 회의 산술 평균이며 요청당 LLM 워커만 사용했다. "
                  "로딩·추론 열은 각 요청 안의 모든 언어 호출을 합한 값이다. "
                  "운영체제 파일 캐시를 비우지 않았으므로 최초 설치 후의 콜드 스타트 추정치로 쓰지 않는다.", "",
                  "| 입력 | 구성 | 요청 ms | 모델 로드 ms | 추론 ms | 호출/요청 |",
                  "|---|---|---:|---:|---:|---:|"]
        runs = [read_rows(file) for file in timing]
        if any([r["id"] for r in rows] != ["d1","d4","d6"] for rows in runs):
            raise ValueError("Timing case mismatch")
        for case in ("d1","d4","d6"):
            for profile in ("A","Q"):
                rows = [r for run in runs for r in run if r["id"] == case and r["profile"] == profile]
                assert len(rows) == 2
                elapsed = mean(r["elapsed_us"] for r in rows)/1000
                load = mean(sum(c["load_us"] for c in r["calls"]) for r in rows)/1000
                inference = mean(sum(c["inference_us"] for c in r["calls"]) for r in rows)/1000
                lines.append(f"| {case} | {profile} | {elapsed:.0f} | {load:.0f} | {inference:.0f} | {len(rows[0]['calls'])} |")
        lines += ["", " · ".join(f"[{f.stem}](runs/timing/{f.name})" for f in timing)]
    (ROOT / "metrics.md").write_text("\n".join(lines)+"\n",encoding="utf8")


if __name__ == "__main__":
    generate()
