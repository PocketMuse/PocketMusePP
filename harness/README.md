# PocketMuse Chat Harness · Stage 1

Windows에서 Android 기기 없이 자연어 대화와 이미지 도구 선택을 검증하는 JVM 모듈이다. [실측 결과와 제한](eval/report.md), [평가 질문](eval/cases.jsonl), [구현 계획](../tasks/chat-harness-stage1.md)을 함께 참고한다.

Stage 1-B는 같은 모델로 Router와 Handler를 분리한 Windows 실험이다. [비교 결과와 권장 구성](eval/stage1b/report.md), [실험 조건과 재현 명령](eval/stage1b/protocol.md), [역할별 수치와 원문](eval/stage1b/metrics.md)을 제공한다. 기존 `chat`과 `eval`의 Flat 동작은 유지한다. 계층형 대화는 `chat-profile Q <요청> [다음 요청 ...]`으로 실행한다. 워커 입출력 계약이 바뀌었으므로 이전 Stage 1 바이너리를 사용하던 경우에도 아래 Cargo 빌드를 다시 실행한다.

## 실행

저장소 루트의 PowerShell에서 실행한다. JDK 21과 Gradle 의존성이 있으면 첫 명령에는 모델, 네이티브 패키지, Android 기기가 필요 없다.

```powershell
.\gradlew.bat :harness:test
```

실제 엔진에는 Windows x64, Rust 1.100.1 MSVC 도구 체인, CMake, 아래 파일이 필요하다.

| 경로 | 내용 |
| --- | --- |
| `external/to-mnn-rust/artifacts/native/x86_64-pc-windows-msvc/` | 서브모듈이 고정한 MNN Windows 패키지. [공식 빌드 절차](../external/to-mnn-rust/docs/crates/mnn.md)의 Windows x64 절 참조 |
| `external/to-mnn-rust/crates/runtime/assets/tokenizer/tokenizer.json` | [서브모듈 생성 절차와 SHA-256](../external/to-mnn-rust/crates/runtime/assets/tokenizer/README.md)에 맞는 CLIP 토크나이저 |
| `assets/models/llm/Qwen3.5-0.8B-MNN/` | 앱과 같은 Qwen MNN 패키지 전체. [평가한 리비전](https://huggingface.co/taobao-mnn/Qwen3.5-0.8B-MNN/tree/3208b55b2e3c948016c9d380a697be881a1f12f8) |
| `assets/models/image/dream-shaper8-lcm-hqq20/` | DreamShaper 8과 LCM LoRA를 병합한 HQQ 모델. `unet.mnn`, `text_encoder.mnn`, `vae_decoder.mnn`, `template.sha256` |
| `assets/models/image/taesd/` | 고정 Runtime용 `taesd_encoder.mnn`, `taesd_decoder.mnn` |

모델과 빌드 산출물은 Git에 포함하지 않는다. 신뢰하는 변환 결과를 설치하고 네이티브 워커가 종료될 때까지 모델 디렉터리의 파일을 변경하지 않는다. MNN은 Windows에서 좁은 문자열 파일 경로를 사용하므로 ASCII 경로를 권장한다.

```powershell
git submodule update --init external/to-mnn-rust
cargo +1.100.1 build --locked --release --manifest-path harness/windows-runtime/Cargo.toml
.\gradlew.bat :harness:run '--args=chat "빨간 등대를 수채화로 그려 줘" "방금 그림을 설명해 줘"'
.\gradlew.bat :harness:run --args=eval
.\gradlew.bat :harness:run --args=smoke
```

`chat`은 인수 하나를 한 턴으로 처리하고 같은 Conversation을 사용한다. 종료하면 이미지 데이터가 사라진다. `eval [데이터셋] [출력파일]`은 대화 그룹 순서대로 실제 엔진을 실행한다. 기본 출력은 `harness/build/eval/results.jsonl`이고 매번 새로 쓴다. 각 행에는 사용자 입력, 원문 응답, 선택 도구와 인자, 비전 처리 시간, 이벤트 이름, 종료 상태가 들어 있다. 원문은 평가 진단 전용이다. `smoke`는 언어 판단을 고정된 호출로 대체하고 실제 이미지 엔진의 생성·수정·취소를 확인한다. 모델 점수에서는 제외한다.

## 한 요청의 실행 계약

- [ChatHarness](src/main/kotlin/pocketmuse/harness/ChatHarness.kt) 인스턴스 하나를 대화들 사이에 공유한다. 반환된 cold Flow는 요청마다 한 번 수집한다. 중복 요청은 이력을 변경하지 않고 Failed로 끝난다. UI에서 중지를 요청할 때는 `StopSignal.cancel()`을 호출한 뒤 최종 이벤트까지 수집한다. 수집 자체를 취소한 관찰자에게는 종료 이벤트를 전달할 수 없다.
- 언어 엔진은 세션을 해제한 뒤 전체 응답과 종료 사유를 반환한다. EOS를 확인한 응답만 분류한다. 일반 텍스트도 전체 분류 후 TextDelta 한 건으로 전달해 잘린 호출이 채팅창에 표시되는 일을 피한다. 이미지 완료 뒤에는 LLM을 호출하지 않는다.
- [Conversation](src/main/kotlin/pocketmuse/harness/Conversation.kt)은 무작위 UInt Seed와 시간순 메시지를 소유한다. 이미지 ID는 대화 안에서의 메시지 순번이다. 이미지 본문과 모델·프롬프트·모드·Seed·Steps·Strength는 성공 시 함께 추가한다. 최신 이미지는 이력에서 찾으며 프리뷰와 실패·취소된 출력은 이력에 추가하지 않는다.
- 문맥에는 텍스트 이력, 최신 이미지 메시지의 메타데이터, 읽을 수 있는 경우 그 이미지의 픽셀만 넣는다. 오래된 이미지 본문과 메타데이터는 빠진다. 최신 데이터가 없으면 편집 도구도 빠지고, 이전 이미지를 탐색하지 않는다. 엔진과 이벤트 소비자는 건네받은 이미지 바이트를 읽기 전용으로 취급한다.
- 이미지 모델과 백엔드는 호스트가 선택한다. SD 1.5 LCM, CPU, 512×512와 대화 Seed를 고정한다. 모델은 영어 프롬프트와 4·6·8 Steps, 편집 시 정책이 지정한 Strength만 제안할 수 있다. 알 수 없는 도구·필드, 중복·누락 필드, 범위 밖 값, 복수 호출과 혼합 출력은 거부한다. 프롬프트에 영문자가 있어야 하지만 이 검사만으로 문장 전체의 언어나 의미가 올바른지는 보장할 수 없다.
- Windows 어댑터는 요청 전용 임시 디렉터리에서 짧게 실행되는 워커를 사용한다. Qwen은 모델 파일을 직접 수정하지 않고 세션 설정 사본을 읽는다. 이미지 워커는 JSON으로 프롬프트를 읽어 따옴표와 역슬래시를 보존한다. 워커가 스텝별 프리뷰 파일을 닫은 뒤 완료를 알린다. 한 번에 도착한 프리뷰 중 최신 한 장만 내보내고 읽거나 건너뛴 파일은 삭제한다. 정상·오류·중지 경로에서 자식 프로세스의 종료를 기다린 뒤 요청 디렉터리를 정리한다. JVM 자체가 강제 종료되는 장애 복구는 검증 범위 밖이다.

## Qwen 템플릿과 도구

[실행 정책·시스템 메시지·도구 정의·파서](src/main/kotlin/pocketmuse/harness/ToolCalls.kt)가 허용 값을 관리한다. [Qwen 공식 템플릿](https://huggingface.co/Qwen/Qwen3.5-0.8B/blob/main/chat_template.jinja)은 `tools` 배열로 사용 가능한 함수와 호출 규약을 렌더링한다. [고정 Rust 메시지](../external/to-mnn-rust/crates/llm/src/message.rs)는 역할과 텍스트·이미지 파트를 받고 tools 인자는 제공하지 않는다. [고정 MNN 토크나이저](https://github.com/alibaba/MNN/blob/cda4a6f441b8ed58cc5c6f389359e5851e9d6322/transformers/llm/engine/src/tokenizer/tokenizer.cpp)와 [Jinja 구현](https://github.com/alibaba/MNN/blob/cda4a6f441b8ed58cc5c6f389359e5851e9d6322/transformers/llm/engine/src/tokenizer/jinja.hpp)을 따라 세션 설정의 `jinja.context.tools`로 스키마를 전달한다. 모델의 `chat_template` 원문은 유지한다. Thinking을 끄고 greedy 샘플링과 384 출력 토큰 상한을 사용한다.

시스템 메시지에 호출 형식만 수동으로 적었던 초기 실험에서는 여는 태그가 빠지거나 함수명과 인자가 합쳐졌다. 최종 구현은 공식 템플릿이 출력하는 `<tool_call><function=…><parameter=…>` 형식을 사용한다. 요청 한 건을 하나의 행동으로 제한하기 위해 설명과 호출이 섞인 출력도 거부한다. 잘못된 호출을 보완하거나 재시도하지 않는다.

## Stage 2에서 바뀔 지점

| 대상 | 통합 시 필요한 작업 |
| --- | --- |
| [PocketMuseApp.kt](../app/src/main/java/com/example/pocketmusepp/PocketMuseApp.kt) | 앱 수명 동안 공유하는 ChatHarness에 Android 언어·이미지 엔진을 연결하고 ChatSession에 주입 |
| [ChatSession.kt](../app/src/main/java/com/example/pocketmusepp/ChatSession.kt) | 앱 소유 실행기와 StopSignal, 화면 회전·백그라운드·화면 꺼짐, 단일 요청 상태 연결 |
| [ConversationStore.kt](../app/src/main/java/com/example/pocketmusepp/ConversationStore.kt) | 기존 JSON 복원 경로를 유지하며 대화 Seed와 이미지 메시지·파일 참조를 저장하고 중단된 응답 복원 |
| [ChatEngine.kt](../app/src/main/java/com/example/pocketmusepp/ChatEngine.kt), [Rust JNI](../app/native/src/lib.rs) | LanguageEngine 계약에 system·도구 정의·한 장의 이미지·Stop/Limit/Cancelled를 연결하고 같은 네이티브 스레드에서 세션 소유·해제 |
| [앱 Rust 의존성](../app/native/Cargo.toml), [앱 Gradle](../app/build.gradle.kts) | 설치된 LCM 모델을 선택하는 ImageEngine과 TAESD 자산·JNI 패키징. JVM CLI 코드는 앱에 포함하지 않도록 코어와 데스크톱 실행기 소스 분리 |
| [ChatPane.kt](../app/src/main/java/com/example/pocketmusepp/ChatPane.kt) | 전체 이미지 이력, 최신 프리뷰 교체, 진행·종료 상태 표시 |

Stage 1에서는 이 Android 파일이나 서브모듈의 추적 소스를 변경하지 않는다. 평가의 오선택과 확인 질문 품질은 자동 이미지 실행을 앱에 연결하기 전에 재검토할 항목이다.
