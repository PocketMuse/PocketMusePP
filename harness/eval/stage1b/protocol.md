# Stage 1-B 실험 조건

Windows x64에서 동일한 Qwen3.5-0.8B로 실행한다. Android와 서브모듈은 변경하지 않았다. 비교 출발점은 `e4c29cce51ae2b75a3877a53fdc3c0ca8a18f65c`이며, [Stage 1 입력](../cases.jsonl), [실행 원문](../windows-qwen.jsonl), [기존 보고서](../report.md)는 그대로 남겼다.

## 모델과 엔진

- Qwen MNN 패키지 리비전은 `3208b55b2e3c948016c9d380a697be881a1f12f8`이다. 언어 가중치 SHA-256은 `4e25ef4cbfb49a33013d17300c2f68cd9c9ce8f2e3f7b947fd2c574ec297ca5e`이다. CPU 4스레드와 패키지 정밀도를 사용한다.
- to-mnn-rust는 `b482f7aebc0767de4a8d32708be2cad4d1688fdd`, MNN은 `cda4a6f441b8ed58cc5c6f389359e5851e9d6322`이다. Windows MNN.dll SHA-256은 `3adc2949ca252f4731a47b7b5ba6252d6b795ffc34ce2379815e0de179911520`이다.
- 실제 이미지 실행은 Stage 1의 DreamShaper 8 SD 1.5 LCM HQQ20, CPU, 512×512다. UNet SHA-256은 `b625477a331dd6abcb8218f91a9194eeb748fb070ba686f083dff5444c6a19cf`이다. 대화별 seed를 로그에 남긴다. 이 seed는 LLM 샘플러의 seed가 아니다. 서로 다른 대화에 같은 이미지를 공유하지 않는다.
- [Qwen 모델 카드](https://huggingface.co/Qwen/Qwen3.5-0.8B)의 non-thinking 권장은 텍스트에서 temperature 1, top-p 1, presence penalty 2이고, 비전에서 각각 0.7, 0.8, 1.5다. 양쪽 모두 top-k 20, min-p 0, repetition penalty 1이다. [Qwen-Agent](https://github.com/QwenLM/Qwen-Agent)의 함수 호출 예시는 공식 경로의 참고 자료다. 하네스는 설치된 패키지의 Jinja 템플릿으로 함수 하나를 렌더링하며 Agent 프레임워크는 사용하지 않는다.
- [고정 MNN의 설정 키](https://github.com/alibaba/MNN/blob/cda4a6f441b8ed58cc5c6f389359e5851e9d6322/transformers/llm/engine/src/llmconfig.hpp)와 [실제 샘플러](https://github.com/alibaba/MNN/blob/cda4a6f441b8ed58cc5c6f389359e5851e9d6322/transformers/llm/engine/src/sampler.cpp)에서 혼합 샘플러, topK, topP, min_p, repetition 및 presence penalty를 확인했다. 패키지 기본은 penalty, topK, topP, min_p, temperature 순이며 penalty 1.1, topK 20, topP 0.95, min_p 0, temperature 1을 사용한다. E-tuned는 세션용 설정 사본에서 공식 권장값에 맞춘다. Thinking은 모든 호출에서 Disabled다.
- 고정 [Session API](../../../external/to-mnn-rust/crates/llm/src/lib.rs)는 같은 세션에 다른 메시지와 토큰 상한을 전달할 수 있다. [LoadOptions](../../../external/to-mnn-rust/crates/mnn/src/llm.rs)의 sampling과 도구를 담은 Jinja context는 모델을 열 때 정한다. 안전하게 교체하는 공개 setter가 없다. 따라서 역할마다 프로세스를 하나 열고 끝까지 기다린다. 모델을 연 스레드에서 해제한 뒤 이미지 워커가 시작한다.

## 배정과 문맥

| 구성 | 변경 변수 |
| --- | --- |
| A | 원래 Flat 시스템 프롬프트, 공식 템플릿, greedy, 384토큰 |
| B | Flat 시스템 프롬프트에서 무조건 호출 지시 제거. 잘못된 동작을 자연어로 복구하지 않음 |
| C | Router와 Handler 분리, greedy, 공식 단일 도구. Router에는 현재 요청과 최신 이미지 존재 여부만 제공 |
| D | C의 Router에 이전 텍스트 최대 2개 추가 |
| D-topic / D-pixels | 각각 D에서 Router에 최신 영어 프롬프트를 추가하거나 Edit Planner에 최신 픽셀을 추가. 주제 정보는 원래 프롬프트를 대용으로 사용. 별도 요약 모델은 없음 |
| D-history | 문맥 개발 세트에서 Edit과 Vision에 최근 텍스트 최대 3개를 공급. 고정 후보 Q와 최종 평가는 변경하지 않음 |
| E-package / E-tuned | D의 Router는 greedy로 고정. 나머지 역할에 패키지 기본 또는 위 권장 샘플링 적용. 각각 3회 독립 실행 |
| E-router | D의 Router에만 패키지 기본 샘플링 적용. Handler는 greedy로 고정하고 3회 실행 |
| F | D의 Planner만 JSON 단일 객체로 변경. 코드 블록, 잘린 출력, 중복 필드, 잘못된 타입은 거부 |
| R / Q / S / T | D에서 분류 지시 표현만 변경. R은 한영 인라인 예시, Q는 R에 요청을 인용한 분류 질문 추가, S는 사용자·정답 메시지 쌍, T는 선택지 설명을 요청 뒤에 표시 |
| R-json / Q-json / S-json / T-json | 해당 Router를 고정하고 Planner 형식만 변경 |

실제 변경 지점은 [프로필](../../src/main/kotlin/pocketmuse/harness/cli/Experiment.kt), [Router 문맥](../../src/main/kotlin/pocketmuse/harness/RouterContext.kt), [Handler 문맥과 제한](../../src/main/kotlin/pocketmuse/harness/TurnPlanner.kt)에 있다. A/B와 C 간에는 역할 분리, 문맥 및 토큰 상한이 함께 바뀌므로 계층 분리 하나의 효과로 해석할 수 없다.

Router에는 픽셀과 도구가 없다. Chat은 최근 텍스트 최대 9개를 사용한다. Vision은 현재 요청과 직전 성공 이미지의 픽셀을 사용한다. Generate와 Clarify는 현재 요청을 포함한 텍스트 최대 3개를 사용한다. Edit은 현재 요청, 직전 이미지의 프롬프트와 스텝을 받는다. 편집 원본 바이트는 하네스가 주입한다. 내부 역할 응답은 UI 이력에 추가하지 않는다. 토큰 상한은 Router 32, Chat 2048, Vision 1024, 두 Planner 512, Clarify 256이다. `HarnessConfig.limits`와 `sampling`은 역할별 설정을 받는다.

## 데이터와 채점

- [개발 12건](dev.jsonl), [문맥 비교용 개발 6건](context-dev.jsonl), [최종 검증 40건](holdout.jsonl)은 서로 다른 입력이다. 최종 40건은 한국어·영어를 포함하며 CHAT 9건, VISION 8건, GENERATE 9건, EDIT 7건, CLARIFY 7건이다. 기존 11건과 별개다. 최종 검증 결과를 보고 프롬프트를 바꾸지 않는다.
- 독립 평가에서는 매번 새 Conversation에 명시된 텍스트와 [고정 PNG](fixtures/index.json)를 넣는다. 오래된 참조 사례에는 서로 다른 과거와 최신 이미지를 넣었다. 파일명이 분류 힌트가 되지 않도록 언어 엔진은 텍스트 또는 인코딩된 픽셀만 받는다. 독립 평가기는 프로덕션과 같은 의사결정 함수를 사용하지만 이미지 엔진을 호출하지 않는다.
- 순차 평가는 원래 11건 및 최종 세트 중 자체 시작 턴이 있는 5개 대화 18건을 대상으로 한다. fixture와 정답 이력은 무시한다. 모델이 실제로 남긴 텍스트와 성공 이미지만 다음 턴에 사용한다. 독립 평가의 단독 이미지 질의를 빈 이미지 대화로 바꿔 채점하지 않는다.
- `handler` 진단은 개발 세트의 Generate·Edit·Vision 6건에 정답 경로를 직접 제공한다. 여기서 Router 호출은 0건이다. 이미지 엔진은 실행하지 않으며, 전체 하네스 점수와 분리한다.
- [집계기](measure.py)는 Router 원문에 정확히 일치하는 라벨만 인정한다. 잘못된 형식과 토큰 한도는 INVALID다. Precision과 recall의 빈 분모는 null이다. 3방향 선택 점수에서는 CHAT, VISION, CLARIFY를 text로 묶는다. 잘못된 텍스트 경로도 이 점수를 얻을 수 있으므로 5방향 의도 점수와 같이 본다.
- 불필요한 Router 이미지 선택, Planner 또는 Flat 도구 호출 시도, 검증을 통과한 계획, 실제 엔진 진입은 각각 별도 지표다. 독립 평가에서 실제 이미지 실행률의 분모는 0이다. Planner 파싱은 EOS 단일 호출/JSON을 분모 내에서 집계하고 파싱 이후 정책 통과를 별도로 집계한다. 문장 의미와 영어 품질은 rubric으로 따로 읽는다.
- 일반 텍스트와 원문 호출의 문자 단위 반복 진단은 인접한 동일 절 블록 또는 프롬프트 전체의 동일 단어 블록 반복만 센다. 의미를 바꿔 말한 반복은 검출하지 못한다. 두 개의 호출 또는 잘린 구조화 명령은 파싱 단계에서 거부한다.
- 역할별 출력 토큰(EOS 제외), load·inference·vision 마이크로초는 Rust 워커가 계측한다. 요청 시간은 JVM에서 의사결정 시작부터 결과 또는 이벤트 종료까지다. 모델 로드와 프로세스 정리를 포함한다. 실험 프로필 일부를 같은 PC에서 동시에 실행했으므로 그 시간으로 구성 간 속도 우열을 추정하지 않는다.
- 실제 이미지 품질과 미적 선호는 채점하지 않았다. 순차 실행 이미지의 내용을 나중에 확인할 수 있도록 보관하지도 않는다. 독립 Vision은 실제 고정 PNG와 답을 비교하고, 순차 Vision은 별도 시각 판독이 없으면 픽셀 사용과 응답 경로까지만 평가한다.

## 재현

저장소 루트에서 [Stage 1 설치 조건](../../README.md)에 맞춰 모델과 DLL을 준비한다. 평가 대상 코드를 빌드한 후 실행 중인 배포 폴더를 바꾸지 않는다. 각 명령은 새 결과 파일을 요구한다.

```powershell
cargo +1.100.1 build --locked --release --manifest-path harness/windows-runtime/Cargo.toml
.\gradlew.bat :harness:test :harness:installDist
.\harness\eval\stage1b\run.ps1 -Profile D -Split dev -Output harness/build/eval/dev-d.jsonl
.\harness\eval\stage1b\run.ps1 -Profile Q -Split holdout -Output harness/build/eval/holdout-q.jsonl
.\harness\eval\stage1b\run.ps1 -Profile Q -Split regression -Output harness/build/eval/regression-q.jsonl
.\harness\eval\stage1b\run.ps1 -Profile Q -Split sequence -Output harness/build/eval/sequence-q.jsonl
python harness/eval/stage1b/measure.py harness/build/eval/holdout-q.jsonl
python harness/eval/stage1b/measure.py harness/eval/stage1b/runs/holdout-Q.jsonl --grades harness/eval/stage1b/grades/holdout-Q.csv
python harness/eval/stage1b/tables.py
python harness/eval/stage1b/test_measure.py
.\harness\build\install\harness\bin\harness.bat chat-profile Q "흰 바탕에 초록 나뭇잎을 그려줘"
```

A–F와 추가 후보는 같은 명령의 `-Profile`을 바꿔 비교한다. `-Split context-dev`는 문맥 민감도 비교이며, 확률적 프로필은 매번 새 출력 경로를 지정한다. 일반 `chat`과 `eval`은 기존 Flat 경로를 유지한다.

정답 경로를 제공하는 별도 Handler 진단은 `-Profile D -Split handler`로 실행한다. 문맥 개발 6건 모두를 같은 방식으로 진단하려면 CLI에 `experiment D-history handler harness/eval/stage1b/context-dev.jsonl <새 결과 파일>`을 전달한다. 집계기는 Python 표준 라이브러리만 사용한다.
