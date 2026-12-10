# Stage 1-C Windows 실험 조건

기준 커밋은 `1fbeb4f15d6c5735a81c50801f9cd435fa17991c`다. 기존 [Q 조건과 모델](../stage1b/protocol.md), 기존 11턴과 40건의 원문·채점표를 유지한다. Q의 CHAT·GENERATE·EDIT 부분집합 23/25는 3방향 분류기의 기준 성능으로 쓰지 않는다.

| 프로필 | 분류 | CHAT 픽셀 | Edit 입력 |
| --- | --- | --- | --- |
| Q | 기존 5방향 | 기존 Vision 경로만 | 기존 프롬프트와 시스템 지시 |
| U | 3방향 | 최신 성공 이미지 한 장 | 직전 프롬프트와 Steps를 별도 assistant 메시지로 넣고 사용자 수정 요청을 마지막 메시지로 전달 |
| U-text | U와 동일 | 없음 | U와 동일 |
| V | U와 동일 | U와 동일 | 같은 지시·최근 이력·도구를 사용하고 직전 프롬프트, Steps, 현재 요청을 마지막 사용자 메시지 안의 독립 필드로 전달 |

세 신규 프로필은 Qwen3.5-0.8B, Thinking OFF, greedy, 요청당 Router 32토큰과 Handler 한 번을 사용한다. 통합 응답 상한은 2048, 단일 공식 도구 Planner 상한은 512다. 분류 질문은 Q의 인용 형식을 사용한다. 두 편집 조건 모두 교체·보존·모순 금지와 자연어 거절을 지시한다. U→V는 입력 표현의 효과를 분리한다. Q→U는 분류·응답기·Planner 지시가 함께 변한 전체 구조 비교다.

## 배정과 판독

1. 기존 40건에 U를 실행하고 보존된 40건 Q와 비교한다. U-text는 같은 입력 중 이미지가 있는 CHAT 및 VISION 전체(h2,h7,h8,h12,h31,h32,h33,h34,h39,h40)에 실행한다. 입력별 픽셀 첨부 여부, 모델의 실제 비전 처리 시간, 응답 정확도와 불필요한 이미지 언급을 비교한다.
2. 실제 경로로 V를 기존 EDIT 7건과 과거 대상 3건(h3,h5,h9,h10,h13,h30,h35–h38)에 실행한다. 동일한 Router 결과를 확인하고 편집 내용과 유지 내용, 모순, 잘못된 대상의 실행 가능한 계획을 비교한다. 이 부분집합 이외에 V가 달라질 수 있는 것은 실제로 EDIT가 선택된 경우뿐이다. 실행하지 않은 프로필 전체 점수는 추정하지 않는다.
3. 후보는 과거 대상의 잘못된 실행 가능 계획 수를 먼저 비교하고, 동률이면 변경·유지 조건을 함께 보존한 계획 수로 정한다. 다시 동률이면 U를 유지한다. 추가 의미 검증 W는 기존 구조보다 나아지지 않는 후보에 자동으로 추가하지 않는다.
4. 신규 [독립 검증 24건](validation.jsonl)은 후보 실행과 채점 전에 고정했다. SHA-256은 `f007b5caea9366df969376e744f4f5fa8298e2b1395494e195076817c511795a`다. 기존 평가와 다른 입력·도형 파일을 사용한다. n11은 요청·메타데이터가 빨강을 암시하지만 실제 표시가 검정이다. Q와 선정 후보를 같은 데이터에서 한 번씩 평가한다.
5. 실제 순차 실행에서는 이전 정답 텍스트나 PNG를 주입하지 않는다. 기존 11턴과 신규 n1–n6를 분리한다. 새 6턴은 생성→설명→한국어 편집→일반 대화→영어 편집→주제 전환이다. 순차 평가의 실제 생성물은 대화 종료 시 버린다. 순차 픽셀 내용의 정확성은 독립 fixture 점수와 구분한다.

의미 정답은 기존 다섯 범주를 그대로 보관한다. 신규 Router 정답은 GENERATE와 EDIT를 유지하고 나머지를 CHAT으로 매핑한다. 최종 행동은 올바른 도구의 실행 가능한 계획 또는 실제 전달된 텍스트다. 순차 실행은 SD 완료 여부도 별도로 기록한다. 형식만 맞은 출력과 최종 실행 가능 여부를 구분한다. CHAT·CLARIFY·VISION의 텍스트 품질과 독립 픽셀 판독은 원문을 rubric으로 채점한다. 픽셀 없는 정답 추측은 시각 이해 성공에서 제외한다. 편집 계획은 변경 반영, 나머지 요소 보존, 충돌 속성의 유무를 따로 본다. 유효한 계획이 없으면 의도 보존 실패이며 모순 유무는 해당 없음이다. Steps·Strength는 명시된 값에서 채점한다. 명시하지 않은 값의 미적 최적성은 추정하지 않는다.

요청 시간은 두 모델 프로세스 시작과 해제를 포함한다. 순차 실행은 SD 시간도 포함한다. 비전 인코딩은 MNN `vision_us`, 토큰은 MNN `prompt_tokens`와 EOS를 제외한 출력 수다. 독립 모드에서는 SD를 호출할 수 없으므로 실제 오실행률은 미측정이다. 이전 Q 원문에 없는 입력 토큰 수는 0으로 보정하지 않는다. 캐시는 비우지 않고 단일 기기에서 실험 프로세스를 차례로 실행한다.


## 비교 조건 점검

U-text의 예비 실행 [10건](runs/pixels-U-text.jsonl)에서는 픽셀을 빼면서 응답기 지시문도 '이미지 없음'으로 바뀌었다. 이 출력은 원문으로 남기고 픽셀 비교 집계에서 제외한다. 통제된 [재실행](runs/paired-U-text.jsonl)은 U와 동일한 지시문, 이력, 2048토큰 상한을 유지하고 네이티브 워커에 전달되는 이미지 파트만 뺀다. 따라서 텍스트 조건도 이미지가 첨부되었다는 지시를 접한다. 이는 원인을 분리하는 대조군이며 배포 구성으로 추천하지 않는다. 새 JVM 테스트가 두 Context에서 이미지 이외 모든 필드가 같은지 검사한다.

기존 40건에서 U가 상한에 도달한 h6,h8,h29만 별도로 512토큰으로 재실행한다. 이 진단은 응답 속도·중단 여부 측정용이다. 후보 선택, 신규 검증 점수에는 포함하지 않는다.

## 재현

저장소 루트에서 아래 명령을 실행한다. 결과를 덮어쓰지 않도록 새 출력명을 사용한다. 부분 평가 ID는 원래 데이터 순서로 처리하며, 순차 모드에서는 대화의 선행 턴을 생략할 수 없다.

```powershell
cargo +1.100.1 build --locked --release --manifest-path harness/windows-runtime/Cargo.toml
.\gradlew.bat :harness:test :harness:installDist
$cli = '.\harness\build\install\harness\bin\harness.bat'
$old = 'harness/eval/stage1b/holdout.jsonl'
$new = 'harness/eval/stage1c/validation.jsonl'
$out = 'harness/build/eval/replay'
& $cli experiment U independent $old "$out/regression40-U.jsonl"
& $cli experiment U-text independent $old "$out/paired-U-text.jsonl" 'h2,h7,h8,h12,h31,h32,h33,h34,h39,h40'
& $cli experiment V independent $old "$out/edit-V.jsonl" 'h3,h5,h9,h10,h13,h30,h35,h36,h37,h38'
& $cli experiment U-cap512 independent $old "$out/cap512.jsonl" 'h6,h8,h29'
```

Q와 선정 후보(`$candidate`)에 대해 같은 새 입력을 실행한다. 기존 11턴의 Q는 Stage 1-B 순차 원문을 사용한다.

```powershell
$candidate = 'U'
foreach ($profileName in @('Q', $candidate)) {
    & $cli experiment $profileName independent $new "$out/validation-$profileName.jsonl"
    & $cli experiment $profileName sequential $new "$out/flow-$profileName.jsonl" 'n1,n2,n3,n4,n5,n6'
}
.\harness\eval\stage1b\run.ps1 -Profile $candidate -Split regression -Output "$out/regression11-$candidate.jsonl"
& $cli experiment U handler $old "$out/diagnostic-generate-U.jsonl" 'h1,h4,h18'
& $cli experiment U sequential harness/eval/stage1c/diagnostic-flow.jsonl "$out/diagnostic-flow-U.jsonl"
python harness/eval/stage1b/test_measure.py
python harness/eval/stage1c/test_results.py
python harness/eval/stage1c/tables.py
```

CPU는 Intel Core i5-13600KF다. 기존 프로토콜의 언어 가중치, MNN.dll과 UNet SHA-256이 모두 일치함을 확인했다. Rust 워커의 변경은 기존 MNN 측정값을 출력하는 한 필드에 한정한다. 평가용 JAR는 진행 중인 JVM과 분리했다. 첫 U 회귀 실행 후 선택한 행의 seed를 전체 데이터셋 기준으로 고정하고 잘린 도구 태그 검사의 범위를 수정했다. 최초 U 전체 실행은 부분 선택을 사용하지 않았고 해당 파서 차이에 걸리는 원문이 없었다.

U의 기존 40건에서 GENERATE 정답 9건이 모두 CHAT으로 분류되어 새 생성 Planner가 한 번도 평가되지 않았다. 원인을 구분하기 위해 h1(명시적 생성), h4(새 주제), h18(이력 의존)을 정답 생성 Planner에 직접 보낸다. 이 진단은 SD, Router 및 최종 후보 점수에서 제외한다.

사전 정의한 신규 6턴의 첫 요청을 U가 CHAT으로 보냈다. 실제 성공 이미지가 있는 상태도 검사하기 위해, 독립 평가에서 생성 계획을 낸 n14를 시작점으로 [진단 대화 6턴](diagnostic-flow.jsonl)을 추가했다. 이전 성공을 보고 선정한 입력이므로 주 비교나 독립 성능에 합산하지 않는다. 실제 SD 실행과 연속된 대화만 사용하고 정답 이미지나 경로는 주입하지 않는다.
