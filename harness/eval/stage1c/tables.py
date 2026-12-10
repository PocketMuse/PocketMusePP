"""Write Markdown tables for available complete, adjudicated runs."""
import csv
from pathlib import Path
from results import load, summarize

HERE = Path(__file__).resolve().parent
BASELINES = {"regression40-Q": "../stage1b/runs/holdout-Q.jsonl",
             "regression11-Q": "../stage1b/runs/regression-Q.jsonl"}


def fmt(value):
    if isinstance(value, list):
        return f"{value[0]}/{value[1]}" if value[1] else "—"
    return str(value) if value is not None else "—"


def table(labels, rows):
    return "\n".join("| " + " | ".join(map(fmt, row)) + " |" for row in
                     [labels, ["---"] * len(labels), *rows])


def main():
    items = []
    for grade in sorted((HERE/"grades").glob("*.csv")):
        name = grade.stem
        path = BASELINES.get(name, f"runs/{name}.jsonl")
        rows = load(HERE/path)
        with grade.open(encoding="utf8", newline="") as f:
            result = summarize(rows, list(csv.DictReader(f)))
        items.append((f"[{name}]({path})", f"[{name}](grades/{name}.csv)", result))

    def columns(title, keys, labels):
        return "## " + title + "\n\n" + table(["실행", *labels],
            [[name, *(s[k] for k in keys)] for name, _, s in items])

    routing = []
    for grade in sorted((HERE/"grades").glob("*.csv")):
        path = BASELINES.get(grade.stem, f"runs/{grade.stem}.jsonl")
        rows = load(HERE/path)
        if rows[0]["profile"] not in ("U","V","U-text","U-cap512") or rows[0]["mode"] == "handler":
            continue
        for intent in ("CHAT","VISION","CLARIFY","GENERATE","EDIT"):
            group = [r for r in rows if r["expected"] == intent]
            if group:
                counts = [sum(r["router"] == k for r in group) for k in ("CHAT","GENERATE","EDIT")]
                routing.append([grade.stem, intent, *counts, len(group)-sum(counts)])
    chunks = ["# Stage 1-C 측정표",
        "각 실행 이름을 누르면 원문, 품질 표의 이름을 누르면 행별 채점을 볼 수 있다. —는 해당 없음 또는 미측정이다. 분모가 다른 부분집합을 전체 실행과 직접 비교하지 않는다.",
        columns("분류와 실행", ["requests","router3","selection","action","rubric","extra_attempt","extra_plan",
            "extra_execution","parse","parameters","real_calls","image_completions"],
            ["턴","Router 3방향","출력 선택","최종 행동","내용·명시값까지 충족","불필요한 호출 시도","불필요한 유효 계획",
             "불필요한 SD 실행","파싱/시도","정책 통과/파싱","SD 시작","SD 완료"]),
        "출력 선택은 파싱된 도구명 또는 전달된 텍스트를 센다. 최종 행동은 이미지 요청에서 유효 계획(순차에서는 완료), 텍스트 요청에서 전달된 답을 요구한다. 답의 내용과 계획의 의미는 아래에서 따로 평가한다.",
        "## 내용 판독\n\n" + table(["실행","일반 대화","보이는 사실 정답","픽셀 근거 정답","확인·안내","완전한 시각 의도",
            "변경 언급","유지 요소","모순 포함 ↓","명시 파라미터","문맥","무관한 이미지 언급 ↓"],
            [[grade, *(s["quality"][k] for k in ("chat","visible_answer","vision","clarify","prompt","changed","retained",
                "conflict","parameters","context","contamination"))] for _, grade, s in items]),
        "모순은 기대 편집에서 실제 유효 편집 계획이 나온 경우에 판독한다. 문맥 오염은 답이 전달된 일반 대화에서 불필요하게 이미지나 시각 기능을 언급한 경우다. 문맥은 해당 턴의 선행 사실 또는 이미지에 의존하는 rubric을 충족했는지 판독한다. 순차 이미지 설명의 픽셀 내용은 사후 판독하지 않았다.",
        columns("비용", ["llm_calls","confirmed_loads","median_request_ms"],
                ["LLM 호출","확인된 모델 로드","요청 중앙값 ms"]),
        "## 역할별 비용\n\n" + table(["실행","역할","호출","입력 토큰 합","출력 토큰 합","상한",
            "문자열 반복","계측된 픽셀 호출","비전 합 ms","픽셀 호출당 비전 중앙값 ms"],
            [[name, role, *(v[k] for k in ("calls","input_tokens","output_tokens","limits","repeats",
                "measured_pixel_calls","vision_ms","median_vision_ms"))]
             for name, _, s in items for role, v in s["roles"].items()])]
    chunks.append("## 원래 의미별 3방향 Router 출력 건수\n\n" +
        table(["실행","기대 의미","CHAT","GENERATE","EDIT","무효"],routing))
    (HERE/"metrics.md").write_text("\n\n".join(chunks) + "\n", encoding="utf8")


if __name__ == "__main__":
    main()
