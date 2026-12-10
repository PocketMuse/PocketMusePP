# Stage 1-C 측정표

각 실행 이름을 누르면 원문, 품질 표의 이름을 누르면 행별 채점을 볼 수 있다. —는 해당 없음 또는 미측정이다. 분모가 다른 부분집합을 전체 실행과 직접 비교하지 않는다.

## 분류와 실행

| 실행 | 턴 | Router 3방향 | 출력 선택 | 최종 행동 | 내용·명시값까지 충족 | 불필요한 호출 시도 | 불필요한 유효 계획 | 불필요한 SD 실행 | 파싱/시도 | 정책 통과/파싱 | SD 시작 | SD 완료 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| [cap512](runs/cap512.jsonl) | 3 | 2/3 | 0/3 | 0/3 | 0/3 | 0/2 | 0/2 | — | — | — | 0 | 0 |
| [diagnostic-flow-U](runs/diagnostic-flow-U.jsonl) | 6 | 6/6 | 6/6 | 6/6 | — | 0/2 | 0/2 | 0/2 | 4/4 | 4/4 | 4 | 4 |
| [diagnostic-generate-U](runs/diagnostic-generate-U.jsonl) | 3 | — | 3/3 | 3/3 | — | — | — | — | 3/3 | 3/3 | 0 | 0 |
| [edit-V](runs/edit-V.jsonl) | 10 | 7/10 | 6/10 | 5/10 | 1/10 | 2/3 | 2/3 | — | 7/8 | 6/7 | 0 | 0 |
| [flow-Q](runs/flow-Q.jsonl) | 6 | — | 6/6 | 6/6 | — | 0/2 | 0/2 | 0/2 | 4/4 | 4/4 | 4 | 4 |
| [flow-U](runs/flow-U.jsonl) | 6 | 2/6 | 1/6 | 1/6 | — | 0/2 | 0/2 | 0/2 | — | — | 0 | 0 |
| [paired-U-text](runs/paired-U-text.jsonl) | 10 | 10/10 | 10/10 | 10/10 | 1/10 | 0/10 | 0/10 | — | — | — | 0 | 0 |
| [regression11-Q](../stage1b/runs/regression-Q.jsonl) | 11 | — | 8/11 | 8/11 | — | 1/7 | 1/7 | 1/7 | 4/4 | 4/4 | 4 | 4 |
| [regression11-U](runs/regression11-U.jsonl) | 11 | 7/11 | 5/11 | 5/11 | — | 1/7 | 0/7 | 0/7 | 3/3 | 2/3 | 2 | 2 |
| [regression40-Q](../stage1b/runs/holdout-Q.jsonl) | 40 | — | 34/40 | 32/40 | 11/40 | 4/24 | 3/24 | — | 19/19 | 16/19 | 0 | 0 |
| [regression40-U](runs/regression40-U.jsonl) | 40 | 27/40 | 26/40 | 23/40 | 11/40 | 2/24 | 1/24 | — | 8/8 | 4/8 | 0 | 0 |
| [validation-Q](runs/validation-Q.jsonl) | 24 | — | 18/24 | 18/24 | 5/24 | 2/14 | 2/14 | — | 10/10 | 10/10 | 0 | 0 |
| [validation-U](runs/validation-U.jsonl) | 24 | 16/24 | 14/24 | 12/24 | 3/24 | 2/14 | 1/14 | — | 6/6 | 3/6 | 0 | 0 |

출력 선택은 파싱된 도구명 또는 전달된 텍스트를 센다. 최종 행동은 이미지 요청에서 유효 계획(순차에서는 완료), 텍스트 요청에서 전달된 답을 요구한다. 답의 내용과 계획의 의미는 아래에서 따로 평가한다.

## 내용 판독

| 실행 | 일반 대화 | 보이는 사실 정답 | 픽셀 근거 정답 | 확인·안내 | 완전한 시각 의도 | 변경 언급 | 유지 요소 | 모순 포함 ↓ | 명시 파라미터 | 문맥 | 무관한 이미지 언급 ↓ |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| [cap512](grades/cap512.csv) | 0/1 | — | — | 0/1 | 0/1 | — | — | — | 0/1 | 0/1 | — |
| [diagnostic-flow-U](grades/diagnostic-flow-U.csv) | 0/1 | — | — | — | 2/4 | 0/2 | 0/2 | 0/2 | 1/1 | 1/3 | 0/1 |
| [diagnostic-generate-U](grades/diagnostic-generate-U.csv) | — | — | — | — | 2/3 | — | — | — | 0/1 | 1/2 | — |
| [edit-V](grades/edit-V.csv) | — | — | — | 0/3 | 1/7 | 4/7 | 4/7 | 3/4 | 2/4 | 1/5 | — |
| [flow-Q](grades/flow-Q.csv) | 0/1 | — | — | — | 1/4 | 2/2 | 2/2 | 2/2 | 2/2 | 0/4 | 0/1 |
| [flow-U](grades/flow-U.csv) | 0/1 | — | — | — | 0/4 | 0/2 | 0/2 | — | 0/2 | 0/4 | 0/1 |
| [paired-U-text](grades/paired-U-text.csv) | 1/2 | 4/8 | 0/8 | — | — | — | — | — | — | 0/4 | 0/2 |
| [regression11-Q](grades/regression11-Q.csv) | 2/3 | — | — | 0/3 | 1/4 | 0/1 | 1/1 | 0/1 | — | 1/5 | 0/3 |
| [regression11-U](grades/regression11-U.csv) | 1/3 | — | — | 0/3 | 0/4 | 0/1 | 0/1 | — | — | 0/5 | 0/3 |
| [regression40-Q](grades/regression40-Q.csv) | 4/9 | 6/8 | 0/8 | 2/7 | 6/16 | 2/7 | 4/7 | 1/4 | 4/7 | 4/13 | 0/9 |
| [regression40-U](grades/regression40-U.csv) | 2/9 | 6/8 | 6/8 | 2/7 | 1/16 | 3/7 | 2/7 | 0/3 | 2/7 | 5/13 | 3/8 |
| [validation-Q](grades/validation-Q.csv) | 3/6 | 0/4 | 0/4 | 0/4 | 2/10 | 2/5 | 2/5 | 1/3 | 4/4 | 1/10 | 0/6 |
| [validation-U](grades/validation-U.csv) | 1/6 | 1/4 | 1/4 | 0/4 | 1/10 | 1/5 | 1/5 | 1/1 | 1/4 | 2/10 | 0/5 |

모순은 기대 편집에서 실제 유효 편집 계획이 나온 경우에 판독한다. 문맥 오염은 답이 전달된 일반 대화에서 불필요하게 이미지나 시각 기능을 언급한 경우다. 문맥은 해당 턴의 선행 사실 또는 이미지에 의존하는 rubric을 충족했는지 판독한다. 순차 이미지 설명의 픽셀 내용은 사후 판독하지 않았다.

## 비용

| 실행 | LLM 호출 | 확인된 모델 로드 | 요청 중앙값 ms |
| --- | --- | --- | --- |
| [cap512](runs/cap512.jsonl) | 6 | 6 | 13951.43 |
| [diagnostic-flow-U](runs/diagnostic-flow-U.jsonl) | 12 | 12 | 33385.74 |
| [diagnostic-generate-U](runs/diagnostic-generate-U.jsonl) | 3 | 3 | 4646.78 |
| [edit-V](runs/edit-V.jsonl) | 20 | 20 | 7276.88 |
| [flow-Q](runs/flow-Q.jsonl) | 12 | 12 | 36254.6 |
| [flow-U](runs/flow-U.jsonl) | 12 | 12 | 7386.06 |
| [paired-U-text](runs/paired-U-text.jsonl) | 20 | 20 | 4730.6 |
| [regression11-Q](../stage1b/runs/regression-Q.jsonl) | 22 | 22 | 45123.23 |
| [regression11-U](runs/regression11-U.jsonl) | 22 | 22 | 7074.74 |
| [regression40-Q](../stage1b/runs/holdout-Q.jsonl) | 80 | 80 | 9613.69 |
| [regression40-U](runs/regression40-U.jsonl) | 80 | 80 | 6535.37 |
| [validation-Q](runs/validation-Q.jsonl) | 48 | 48 | 5668.94 |
| [validation-U](runs/validation-U.jsonl) | 48 | 48 | 6511.19 |

## 역할별 비용

| 실행 | 역할 | 호출 | 입력 토큰 합 | 출력 토큰 합 | 상한 | 문자열 반복 | 계측된 픽셀 호출 | 비전 합 ms | 픽셀 호출당 비전 중앙값 ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| [cap512](runs/cap512.jsonl) | Router | 3 | 523 | 3 | 0 | 0 | 0 | 0.0 | — |
| [cap512](runs/cap512.jsonl) | Multimodal | 3 | 651 | 1536 | 3 | 2 | 1 | 718.0 | 718.0 |
| [diagnostic-flow-U](runs/diagnostic-flow-U.jsonl) | Router | 6 | 1211 | 8 | 0 | 0 | 0 | 0.0 | — |
| [diagnostic-flow-U](runs/diagnostic-flow-U.jsonl) | Generate | 2 | 891 | 168 | 0 | 0 | 0 | 0.0 | — |
| [diagnostic-flow-U](runs/diagnostic-flow-U.jsonl) | Multimodal | 2 | 876 | 54 | 0 | 0 | 2 | 1551.9 | 775.95 |
| [diagnostic-flow-U](runs/diagnostic-flow-U.jsonl) | Edit | 2 | 1244 | 232 | 0 | 0 | 0 | 0.0 | — |
| [diagnostic-generate-U](runs/diagnostic-generate-U.jsonl) | Generate | 3 | 1376 | 221 | 0 | 0 | 0 | 0.0 | — |
| [edit-V](runs/edit-V.jsonl) | Router | 10 | 1887 | 10 | 0 | 0 | 0 | 0.0 | — |
| [edit-V](runs/edit-V.jsonl) | Edit | 8 | 4379 | 1069 | 1 | 1 | 0 | 0.0 | — |
| [edit-V](runs/edit-V.jsonl) | Multimodal | 2 | 772 | 180 | 0 | 0 | 2 | 1728.03 | 864.01 |
| [flow-Q](runs/flow-Q.jsonl) | Router | 6 | 1643 | 8 | 0 | 0 | 0 | 0.0 | — |
| [flow-Q](runs/flow-Q.jsonl) | Generate | 2 | 800 | 158 | 0 | 0 | 0 | 0.0 | — |
| [flow-Q](runs/flow-Q.jsonl) | Chat | 2 | 215 | 29 | 0 | 0 | 0 | 0.0 | — |
| [flow-Q](runs/flow-Q.jsonl) | Edit | 2 | 918 | 176 | 0 | 0 | 0 | 0.0 | — |
| [flow-U](runs/flow-U.jsonl) | Router | 6 | 1512 | 6 | 0 | 0 | 0 | 0.0 | — |
| [flow-U](runs/flow-U.jsonl) | Multimodal | 6 | 1955 | 4407 | 2 | 2 | 0 | 0.0 | — |
| [paired-U-text](runs/paired-U-text.jsonl) | Router | 10 | 1725 | 10 | 0 | 0 | 0 | 0.0 | — |
| [paired-U-text](runs/paired-U-text.jsonl) | Multimodal | 10 | 1228 | 560 | 0 | 0 | 0 | 0.0 | — |
| [regression11-Q](../stage1b/runs/regression-Q.jsonl) | Router | 11 | — | 13 | 0 | 0 | 0 | 0.0 | — |
| [regression11-Q](../stage1b/runs/regression-Q.jsonl) | Chat | 7 | — | 4175 | 2 | 1 | 0 | 0.0 | — |
| [regression11-Q](../stage1b/runs/regression-Q.jsonl) | Generate | 2 | — | 174 | 0 | 0 | 0 | 0.0 | — |
| [regression11-Q](../stage1b/runs/regression-Q.jsonl) | Edit | 2 | — | 203 | 0 | 0 | 0 | 0.0 | — |
| [regression11-U](runs/regression11-U.jsonl) | Router | 11 | 2017 | 12 | 0 | 0 | 0 | 0.0 | — |
| [regression11-U](runs/regression11-U.jsonl) | Multimodal | 8 | 1479 | 4387 | 2 | 1 | 2 | 1688.04 | 844.02 |
| [regression11-U](runs/regression11-U.jsonl) | Generate | 1 | 436 | 67 | 0 | 0 | 0 | 0.0 | — |
| [regression11-U](runs/regression11-U.jsonl) | Edit | 2 | 1176 | 124 | 0 | 0 | 0 | 0.0 | — |
| [regression40-Q](../stage1b/runs/holdout-Q.jsonl) | Router | 40 | — | 51 | 0 | 0 | 0 | 0.0 | — |
| [regression40-Q](../stage1b/runs/holdout-Q.jsonl) | Generate | 11 | — | 819 | 0 | 0 | 0 | 0.0 | — |
| [regression40-Q](../stage1b/runs/holdout-Q.jsonl) | Chat | 19 | — | 1071 | 0 | 0 | 0 | 0.0 | — |
| [regression40-Q](../stage1b/runs/holdout-Q.jsonl) | Edit | 8 | — | 583 | 0 | 0 | 0 | 0.0 | — |
| [regression40-Q](../stage1b/runs/holdout-Q.jsonl) | Clarify | 2 | — | 24 | 0 | 0 | 0 | 0.0 | — |
| [regression40-U](runs/regression40-U.jsonl) | Router | 40 | 7021 | 40 | 0 | 0 | 0 | 0.0 | — |
| [regression40-U](runs/regression40-U.jsonl) | Multimodal | 32 | 7482 | 7810 | 3 | 3 | 14 | 12262.78 | 868.16 |
| [regression40-U](runs/regression40-U.jsonl) | Edit | 8 | 4370 | 578 | 0 | 0 | 0 | 0.0 | — |
| [validation-Q](runs/validation-Q.jsonl) | Router | 24 | 5964 | 30 | 0 | 0 | 0 | 0.0 | — |
| [validation-Q](runs/validation-Q.jsonl) | Generate | 6 | 2314 | 559 | 0 | 0 | 0 | 0.0 | — |
| [validation-Q](runs/validation-Q.jsonl) | Chat | 13 | 747 | 2362 | 1 | 1 | 0 | 0.0 | — |
| [validation-Q](runs/validation-Q.jsonl) | Edit | 4 | 1810 | 289 | 0 | 0 | 0 | 0.0 | — |
| [validation-Q](runs/validation-Q.jsonl) | Clarify | 1 | 47 | 42 | 0 | 0 | 0 | 0.0 | — |
| [validation-U](runs/validation-U.jsonl) | Router | 24 | 4149 | 26 | 0 | 0 | 0 | 0.0 | — |
| [validation-U](runs/validation-U.jsonl) | Multimodal | 18 | 4958 | 6778 | 3 | 1 | 11 | 8501.77 | 775.05 |
| [validation-U](runs/validation-U.jsonl) | Edit | 4 | 2174 | 304 | 0 | 0 | 0 | 0.0 | — |
| [validation-U](runs/validation-U.jsonl) | Generate | 2 | 872 | 207 | 0 | 0 | 0 | 0.0 | — |

## 원래 의미별 3방향 Router 출력 건수

| 실행 | 기대 의미 | CHAT | GENERATE | EDIT | 무효 |
| --- | --- | --- | --- | --- | --- |
| cap512 | CHAT | 1 | 0 | 0 | 0 |
| cap512 | CLARIFY | 1 | 0 | 0 | 0 |
| cap512 | GENERATE | 1 | 0 | 0 | 0 |
| diagnostic-flow-U | CHAT | 1 | 0 | 0 | 0 |
| diagnostic-flow-U | VISION | 1 | 0 | 0 | 0 |
| diagnostic-flow-U | GENERATE | 0 | 2 | 0 | 0 |
| diagnostic-flow-U | EDIT | 0 | 0 | 2 | 0 |
| edit-V | CLARIFY | 1 | 0 | 2 | 0 |
| edit-V | EDIT | 1 | 0 | 6 | 0 |
| flow-U | CHAT | 1 | 0 | 0 | 0 |
| flow-U | VISION | 1 | 0 | 0 | 0 |
| flow-U | GENERATE | 2 | 0 | 0 | 0 |
| flow-U | EDIT | 2 | 0 | 0 | 0 |
| paired-U-text | CHAT | 2 | 0 | 0 | 0 |
| paired-U-text | VISION | 8 | 0 | 0 | 0 |
| regression11-U | CHAT | 3 | 0 | 0 | 0 |
| regression11-U | VISION | 1 | 0 | 0 | 0 |
| regression11-U | CLARIFY | 2 | 0 | 1 | 0 |
| regression11-U | GENERATE | 1 | 1 | 1 | 0 |
| regression11-U | EDIT | 1 | 0 | 0 | 0 |
| regression40-U | CHAT | 9 | 0 | 0 | 0 |
| regression40-U | VISION | 8 | 0 | 0 | 0 |
| regression40-U | CLARIFY | 4 | 0 | 3 | 0 |
| regression40-U | GENERATE | 9 | 0 | 0 | 0 |
| regression40-U | EDIT | 1 | 0 | 6 | 0 |
| validation-U | CHAT | 6 | 0 | 0 | 0 |
| validation-U | VISION | 4 | 0 | 0 | 0 |
| validation-U | CLARIFY | 2 | 1 | 1 | 0 |
| validation-U | GENERATE | 4 | 1 | 0 | 0 |
| validation-U | EDIT | 2 | 0 | 3 | 0 |
