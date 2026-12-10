# PocketMuse Windows Chat Harness

Windows 프로토타이핑은 Stage 1-C에서 종료했다. **권장 실험 구성은 5방향 계층형 Q**다. Android의 기본 채팅은 스트리밍을 유지하며 디버그에서만 Q를 켤 수 있다.

| 실험 | 결과와 원시 데이터 |
| --- | --- |
| Stage 1 · Flat | [결과](eval/report.md) · [입력 11턴](eval/cases.jsonl) · [실행 원문](eval/windows-qwen.jsonl) · [개발 중간 기록](eval/development/README.md) |
| Stage 1-B · 계층형 Q | [결과](eval/stage1b/report.md) · [재현 조건](eval/stage1b/protocol.md) · [원문·채점표 색인](eval/stage1b/metrics.md) · [중단 기록](eval/stage1b/runs/interrupted/README.md) |
| Stage 1-C · 3방향 U/U-text/V | [결과](eval/stage1c/report.md) · [재현 조건](eval/stage1c/protocol.md) · [원문·채점표 색인](eval/stage1c/metrics.md) |
| 종료 회귀 | [테스트 결과와 고정 Q 재실행](eval/closeout/README.md) |

## 실행

저장소 루트의 PowerShell에서 실행한다. JVM 하네스에는 JDK 21을 사용한다.

실제 엔진에는 Windows x64, Rust 1.100.1 MSVC 도구 체인, CMake, 아래 파일이 필요하다.

| 경로 | 내용 |
| --- | --- |
| `external/to-mnn-rust/artifacts/native/x86_64-pc-windows-msvc/` | 서브모듈이 고정한 MNN Windows 패키지. [공식 빌드 절차](https://github.com/PocketMuse/to-mnn-rust/blob/b482f7aebc0767de4a8d32708be2cad4d1688fdd/docs/crates/mnn.md)의 Windows x64 절 참조 |
| `external/to-mnn-rust/crates/runtime/assets/tokenizer/tokenizer.json` | [서브모듈 생성 절차와 SHA-256](https://github.com/PocketMuse/to-mnn-rust/blob/b482f7aebc0767de4a8d32708be2cad4d1688fdd/crates/runtime/assets/tokenizer/README.md)에 맞는 CLIP 토크나이저 |
| `assets/models/llm/Qwen3.5-0.8B-MNN/` | 앱과 같은 Qwen MNN 패키지 전체. [평가한 리비전](https://huggingface.co/taobao-mnn/Qwen3.5-0.8B-MNN/tree/3208b55b2e3c948016c9d380a697be881a1f12f8) |
| `assets/models/image/dream-shaper8-lcm-hqq20/` | DreamShaper 8과 LCM LoRA를 병합한 HQQ 모델. `unet.mnn`, `text_encoder.mnn`, `vae_decoder.mnn`, `template.sha256` |
| `assets/models/image/taesd/` | 고정 Runtime용 `taesd_encoder.mnn`, `taesd_decoder.mnn` |

모델과 빌드 산출물은 Git에 포함하지 않는다. 신뢰하는 변환 결과를 설치하고 네이티브 워커가 종료될 때까지 모델 디렉터리의 파일을 변경하지 않는다. MNN은 Windows에서 좁은 문자열 파일 경로를 사용하므로 ASCII 경로를 권장한다.

```powershell
git submodule update --init external/to-mnn-rust
cargo +1.100.1 build --locked --release --manifest-path harness/windows-runtime/Cargo.toml
.\gradlew.bat :harness:installDist
$cli = '.\harness\build\install\harness\bin\harness.bat'
& $cli chat-profile Q "빨간 등대를 수채화로 그려 줘" "방금 그림을 설명해 줘"
```

인수 하나가 한 턴이다. 같은 프로세스에서 대화와 이미지 이력을 유지하고 종료하면 이미지 데이터가 사라진다. `chat`과 `eval`의 기본값은 기존 Flat(A)이다. Q를 재현할 때는 프로필을 명시한다.

## 회귀 테스트

저장소 루트의 PowerShell에서 실행한다. 첫 세 명령은 모델 없이 JVM 계약과 평가 집계를 검사한다. Windows 워커 테스트와 실제 SD 검사는 위의 네이티브 빌드 전제를 사용한다.

```powershell
.\gradlew.bat :harness:test
python -B harness/eval/stage1b/test_measure.py
python -B harness/eval/stage1c/test_results.py
cargo +1.100.1 test --locked --release --manifest-path harness/windows-runtime/Cargo.toml
cargo +1.100.1 fmt --check --manifest-path harness/windows-runtime/Cargo.toml
cargo +1.100.1 clippy --locked --release --all-targets --manifest-path harness/windows-runtime/Cargo.toml -- -D warnings
& $cli smoke
```

`smoke`는 고정된 도구 호출로 실제 생성·편집·진행 중 취소와 최신 이미지 유지를 검사한다. Qwen의 판단 성적에는 포함하지 않는다. Android 단위 테스트는 별도로 `.\gradlew.bat :app:testDebugUnitTest`로 실행한다. [종료 회귀 기록](eval/closeout/README.md)에 알려진 실패를 포함했다.

## 평가 실행과 보관 결과 재집계

아래 첫 명령은 고정 11턴을 Q로 순차 실행한다. 두 번째는 독립 입력 24건의 텍스트 응답과 계획을 검사한다. 순차 실행은 실제 선행 응답과 SD 결과만 다음 턴에 전달하고, 독립 실행은 매번 고정 이력과 PNG를 제공하며 SD를 실행하지 않는다. 새 실행에는 사용하지 않은 출력 파일명을 지정한다.

```powershell
.\harness\eval\stage1b\run.ps1 -Profile Q -Split regression -Output harness/build/eval/replay-Q.jsonl
& $cli experiment Q independent harness/eval/stage1c/validation.jsonl harness/build/eval/independent-Q.jsonl
```

보관된 결과는 모델 없이 재집계할 수 있다. 마지막 명령은 보관 원문과 **그 원문에 대한** 행별 채점표를 사용한다. 새 출력의 내용 점수에는 새 판독이 필요하다.

```powershell
.\harness\eval\measure.ps1 -Report harness/eval/windows-qwen.jsonl
python -B harness/eval/stage1b/measure.py harness/eval/stage1b/runs/holdout-Q.jsonl --grades harness/eval/stage1b/grades/holdout-Q.csv
python -B harness/eval/stage1c/results.py harness/eval/stage1c/runs/validation-Q.jsonl --grades harness/eval/stage1c/grades/validation-Q.csv
```

## 한 요청의 실행 계약

- [ChatHarness](src/main/kotlin/pocketmuse/harness/ChatHarness.kt) 인스턴스 하나를 대화들 사이에 공유한다. 반환된 cold Flow는 요청마다 한 번 수집한다. 중복 요청은 이력을 변경하지 않고 Failed로 끝난다. UI에서 중지를 요청할 때는 `StopSignal.cancel()`을 호출한 뒤 최종 이벤트까지 수집한다. 수집 자체를 취소한 관찰자에게는 종료 이벤트를 전달할 수 없다.
- 언어 엔진은 세션을 해제한 뒤 전체 응답과 종료 사유를 반환한다. EOS를 확인한 응답만 분류한다. 일반 텍스트도 전체 분류 후 TextDelta 한 건으로 전달해 잘린 호출이 채팅창에 표시되는 일을 피한다. 이미지 완료 뒤에는 LLM을 호출하지 않는다.
- [Conversation](src/main/kotlin/pocketmuse/harness/Conversation.kt)은 무작위 UInt Seed와 시간순 메시지를 소유한다. 이미지 ID는 대화 안에서의 메시지 순번이다. 이미지 본문과 모델·프롬프트·모드·Seed·Steps·Strength는 성공 시 함께 추가한다. 최신 이미지는 이력에서 찾으며 프리뷰와 실패·취소된 출력은 이력에 추가하지 않는다.
- Flat은 텍스트 이력과 최신 이미지 메타데이터 및 픽셀을 함께 사용한다. Q에서는 아래 역할별 범위로 정보를 제한한다. 오래된 이미지 본문과 메타데이터는 빠진다. 최신 데이터가 없으면 편집 도구도 빠지고, 이전 이미지를 탐색하지 않는다. 엔진과 이벤트 소비자는 건네받은 이미지 바이트를 읽기 전용으로 취급한다.
- 이미지 모델과 백엔드는 호스트가 선택한다. SD 1.5 LCM, CPU, 512×512와 대화 Seed를 고정한다. 모델은 영어 프롬프트와 4·6·8 Steps 중 하나를 지정한다. 이미지 편집 시 Strength는 0.85와 0.9 중 하나를 선택해야 한다. 알 수 없는 도구·필드, 중복·누락 필드, 범위 밖 값, 복수 호출과 혼합 출력은 거부한다. 프롬프트에 영문자가 있어야 하지만 이 검사만으로 문장 전체의 언어나 의미가 올바른지는 보장할 수 없다.
- Windows 어댑터는 요청 전용 임시 디렉터리에서 짧게 실행되는 워커를 사용한다. Qwen은 모델 파일을 직접 수정하지 않고 세션 설정 사본을 읽는다. 이미지 워커는 JSON으로 프롬프트를 읽어 따옴표와 역슬래시를 보존한다. 워커가 스텝별 프리뷰 파일을 닫은 뒤 완료를 알린다. 한 번에 도착한 프리뷰 중 최신 한 장만 내보내고 읽거나 건너뛴 파일은 삭제한다. 정상·오류·중지 경로에서 자식 프로세스의 종료를 기다린 뒤 요청 디렉터리를 정리한다. JVM 자체가 강제 종료되는 장애 복구는 검증 범위 밖이다.

## Qwen 템플릿과 도구

[실행 정책·시스템 메시지·도구 정의·파서](src/main/kotlin/pocketmuse/harness/ToolCalls.kt)가 허용 값을 관리한다. [Qwen 공식 템플릿](https://huggingface.co/Qwen/Qwen3.5-0.8B/blob/main/chat_template.jinja)은 `tools` 배열로 사용 가능한 함수와 호출 규약을 렌더링한다. [고정 Rust 메시지](https://github.com/PocketMuse/to-mnn-rust/blob/b482f7aebc0767de4a8d32708be2cad4d1688fdd/crates/llm/src/message.rs)는 역할과 텍스트·이미지 파트를 받고 tools 인자는 제공하지 않는다. [고정 MNN 토크나이저](https://github.com/alibaba/MNN/blob/cda4a6f441b8ed58cc5c6f389359e5851e9d6322/transformers/llm/engine/src/tokenizer/tokenizer.cpp)와 [Jinja 구현](https://github.com/alibaba/MNN/blob/cda4a6f441b8ed58cc5c6f389359e5851e9d6322/transformers/llm/engine/src/tokenizer/jinja.hpp)을 따라 세션 설정의 `jinja.context.tools`로 스키마를 전달한다. 모델의 `chat_template` 원문은 유지한다. Q와 Flat은 Thinking을 끄고 greedy 샘플링을 사용한다. Flat의 출력 상한은 384토큰이며 Q의 역할별 상한은 아래 표에 있다.

시스템 메시지에 호출 형식만 수동으로 적었던 초기 실험에서는 여는 태그가 빠지거나 함수명과 인자가 합쳐졌다. 최종 구현은 공식 템플릿이 출력하는 `<tool_call><function=…><parameter=…>` 형식을 사용한다. 요청 한 건을 하나의 행동으로 제한하기 위해 설명과 호출이 섞인 출력도 거부한다. 잘못된 호출을 보완하거나 재시도하지 않는다.

## 권장 실험 구성 Q

[고정된 Q 프로필](src/main/kotlin/pocketmuse/harness/TurnPlanner.kt)에서 같은 Qwen3.5-0.8B가 먼저 요청을 분류한 뒤 선택된 Handler가 한 번 응답한다. Windows에서는 호출마다 새 프로세스에서 모델을 로드하고 해제한다. Router의 내부 라벨과 Planner 명령은 일반 대화 이력에 추가하지 않는다.

| 역할 | 전달하는 입력 | 허용 출력과 상한 |
| --- | --- | --- |
| Router | 현재 요청 포함 최근 텍스트 최대 3개와 직전 이미지 존재 여부. 픽셀·도구 없음 | CHAT, VISION, GENERATE, EDIT, CLARIFY 중 하나, 32토큰 |
| Chat / Clarify | 현재 요청 포함 최근 텍스트 최대 9개 / 3개. 도구 없음 | 자연어 응답 2048 / 256토큰 |
| Vision | 현재 요청과 읽을 수 있는 최신 성공 이미지 한 장. 도구 없음 | 자연어 응답 1024토큰 |
| Generate | 현재 요청 포함 최근 텍스트 최대 3개, 생성 도구 하나 | 공식 `generate_image` 호출, 512토큰 |
| Edit | 현재 수정 요청, 직전 성공 이미지의 프롬프트와 Steps, 편집 도구 하나 | 공식 `edit_image` 호출, 512토큰. 원본 픽셀은 하네스가 SD에 주입 |

Vision이나 Edit에서 원본을 읽을 수 없으면 Clarify로 전환한다. 잘못된 라벨, 토큰 상한 도달, 불완전한 호출에서는 이미지를 실행하지 않는다. [TurnPlanner](src/main/kotlin/pocketmuse/harness/TurnPlanner.kt)가 역할을 선택하고 [ExecutionPolicy](src/main/kotlin/pocketmuse/harness/ToolCalls.kt)가 실제 실행 가능성을 검증한다.

### 선택 근거와 남은 문제

- Stage 1의 Flat은 순차 11턴 중 4턴에서 기대 행동을 골랐다. 같은 11턴에서 Q는 8턴을 맞혔지만, 과거 이미지를 요청한 턴에 최신 이미지를 실제로 수정했다. [11턴 비교](eval/stage1b/report.md)
- Stage 1-C의 새 독립 24건에서 Q는 유효 계획 또는 텍스트 행동 18/24, 내용과 명시 파라미터까지 5/24였다. 3방향 후보 U는 각각 12/24, 3/24였다. 이 비교를 근거로 Windows 기준은 Q로 유지한다. [독립 및 순차 결과](eval/stage1c/report.md)
- Q는 기존 독립 40건에서 이미지 질문 8건과 확인·안내 7건을 한 건도 해당 역할로 분류하지 못했다. 픽셀을 보지 않고 설명하거나 사용자가 충분히 지정한 변경을 누락했다. 정상 파싱된 계획도 과거 대상을 최신 이미지로 바꾸거나 서로 모순되는 색을 담을 수 있다. [Q 행별 기록](eval/stage1b/grades/holdout-Q.csv)
- U는 기존 40건의 픽셀 질문 6/8을 맞혔지만 새 그림 요청 9건을 모두 CHAT으로 보냈다. 출력 상한에 도달한 3건은 상한을 2048에서 512토큰으로 내려도 모두 중단됐다. V의 편집 필드 분리도 과거 그림을 잘못 수정하는 문제를 해결하지 못했다. [경로·내용·비용 측정](eval/stage1c/metrics.md)
- 이 결론은 고정된 모델과 Windows 입력에서의 결과다. 자동 실행의 안전성, 생성된 그림의 미적 품질, 모바일 성능은 입증되지 않았다. 외부 검증 호출, 프롬프트 변경, 다른 모델은 이번 종료 결정에 포함하지 않는다.

## Android 통합 시 재사용할 인터페이스와 변경 지점

재사용할 경계는 [LanguageEngine·ImageEngine·StopSignal·HarnessEvent](src/main/kotlin/pocketmuse/harness/Engines.kt), [대화와 이미지 데이터](src/main/kotlin/pocketmuse/harness/Conversation.kt), 위의 실행 정책이다. `LanguageEngine.respond`는 세션 해제 후 응답과 종료 사유를 반환한다. `ImageEngine.generate`는 완료·중단 시 워커 정리를 마치고 진행 및 프리뷰를 순서대로 전달한다. JVM의 프로세스 실행기와 평가 CLI는 Windows 전용으로 남긴다.

| 대상 | Android 구현 |
| --- | --- |
| [PocketMuseApp.kt](../app/src/main/java/com/example/pocketmusepp/PocketMuseApp.kt) | 앱 수명 동안 공유하는 ChatHarness에 Android 언어·이미지 엔진을 연결하고 ChatSession에 주입 |
| [ChatSession.kt](../app/src/main/java/com/example/pocketmusepp/ChatSession.kt) | 앱 소유 실행기와 StopSignal, 화면 회전·백그라운드·화면 꺼짐, 단일 요청 상태 연결 |
| [ConversationStore.kt](../app/src/main/java/com/example/pocketmusepp/ConversationStore.kt) | 기존 JSON 복원 경로를 유지하며 대화 Seed와 이미지 메시지·파일 참조를 저장하고 중단된 응답 복원 |
| [ChatEngine.kt](../app/src/main/java/com/example/pocketmusepp/ChatEngine.kt), [Rust JNI](../app/native/src/lib.rs) | LanguageEngine 계약에 system·도구 정의·한 장의 이미지·정상 종료·토큰 한도·취소 및 JNI 실행 오류를 구분하고 세션을 연 스레드에서 정확히 한 번 해제 |
| [앱 Rust 의존성](../app/native/Cargo.toml), [앱 Gradle](../app/build.gradle.kts) | 설치된 LCM 모델을 선택하는 ImageEngine과 TAESD 자산·JNI 패키징. JVM CLI 코드는 앱에 포함하지 않도록 코어와 데스크톱 실행기 소스 분리 |
| [ChatPane.kt](../app/src/main/java/com/example/pocketmusepp/ChatPane.kt) | 전체 이미지 이력, 최신 프리뷰 교체, 진행·종료 상태 표시 |

Android는 `:harness`의 `androidCore` JAR만 의존한다. 앱은 저장 이력으로 요청마다 임시 Conversation을 만들고 선택된 ImageEngine을 execute에 전달한다. Windows CLI의 기본 Flat, Q 프롬프트, 샘플링 및 평가 데이터는 그대로다. 계층형 텍스트 응답의 끝에 잘린 도구 태그가 붙어도 사용자에게 보내지 않도록 기존 파서의 부분 태그 검사를 적용했다. [Android 실행·검증 기록](../docs/stage2/README.md)
