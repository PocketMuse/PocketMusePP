# SD 1.5 다운로드와 HQQ 변환

Market에서 모델을 고른 사용자가 한 번만 확인하면 화면을 떠나거나 꺼도 다운로드, 검증, 변환이 차례로 진행된다. 완료 기준은 기기에서 사용할 MNN 모델 세트의 검증과 등록이다. 아래는 구현 전 합의와 설계안이다. 실행 순서와 검증은 [작업 목록](todo.md)에 둔다.

## 확정한 사용자 동작

1. Market의 Image 카드에서 **다운로드**를 누르면 모델명, 버전, 예상 전송량과 아래 설정을 담은 바텀 시트가 열린다. 닫으면 아무 작업도 생기지 않는다.
2. **최종 다운로드**를 누를 때 모델 버전·파일 ID와 선택값을 함께 고정한다. 이후 화면 전환이나 다른 모델의 설정은 진행 중인 작업에 영향을 주지 않는다.
3. HQQ W8 B128 양자화는 모든 요청에 적용한다. LCM을 선택하면 내장 SD 1.5 LoRA를 변환 중 가중치에 병합한 뒤 양자화한다. 별도 LoRA 다운로드는 없다.

| 바텀 시트 항목 | 선택 | 기본값 |
| --- | --- | --- |
| HQQ 보정 횟수 | 0, 5, 10, 15, 20회. 0회도 초기 범위로 8비트 양자화를 수행한다. | 10회 |
| LCM LoRA 적용 | 켬 또는 끔 | 켬 |
| 변환 후 원본 보관 | 켬 또는 끔 | 끔 |

## 실행 설계안

**한 번 시작한 서비스가 끝까지 처리한다.** [프로토타입의 다운로드](https://github.com/PocketMuse/PocketMusePrototype/blob/main/docs/Model-Downloads.md)와 [변환](https://github.com/PocketMuse/PocketMusePrototype/blob/main/docs/Converter.md)은 별도 Worker를 쓰고 공용 LoRA 준비를 기다린다. 이번에는 LoRA를 동봉하므로 사용자가 앱을 보고 있을 때 `dataSync` 포그라운드 서비스를 시작해 두 단계를 한 작업으로 실행한다. 앱이 백그라운드에 있을 때 다음 서비스를 새로 시작할 필요가 없다. 네트워크는 다운로드에만 필요하다.

- 앱 전용 Room DB에 요청 ID, 모델·버전·파일 ID, 선택값, 단계, 검증 결과와 출력 위치를 기록한다. 서비스는 대기 순서로 한 건씩 처리한다. 같은 버전·파일의 중복 탭은 기존 작업을 표시한다. 화면과 알림은 동일한 단계와 진행률을 표시하고 취소를 제공한다. Compose는 읽기 전용 상태를 생명주기에 맞춰 관찰한다. 채팅의 화면 꺼짐·백그라운드 중지 정책은 그대로 둔다.
- Android 13 이상에서는 알림 권한 거부 시에도 앱에서 상태와 취소를 제공한다. 화면을 껐을 때 CPU 작업에 필요한 구간만 제한적으로 깨우기 잠금을 사용하고 종료 경로마다 해제한다. [서비스 유형](https://developer.android.com/develop/background-work/services/fgs/service-types)과 [시간 제한](https://developer.android.com/develop/background-work/services/fgs/timeout)을 따른다. Android 15 이상의 시간 초과 시 서비스를 즉시 종료하고 미완료 작업은 복구 대상으로 남긴다. 강제 종료 후 자동 실행 시점은 보장하지 않는다.
- 프로토타입처럼 탐색은 비로그인으로 허용하고 다운로드는 Civitai 연결을 사용한다. 현재 앱의 `UserRead`만으로는 [모델 다운로드 권한](https://github.com/civitai/civitai/blob/main/docs/auth/oauth-developer-docs.md#scopes)이 부족하다. `ModelsRead`를 요청하고 기존 세션이 권한을 갖지 않으면 선택값을 유지한 채 재연결을 안내한다. 인증 완료 후 선택한 요청만 한 번 등록한다. 인증 취소 시 전송하지 않는다.

## 단계와 실패 처리

| 단계 | 성공 조건과 다음 동작 | 중단 시 처리 |
| --- | --- | --- |
| 다운로드 | 버전 메타데이터로 모델·버전·파일 ID를 대조하고 앱 전용 경로의 `.part`에 스트리밍한다. 전체 크기를 모르면 받은 바이트만 표시한다. | HTTP 호출을 취소하고 스트림을 닫은 뒤 임시 파일을 정리한다. 미검증 전송은 재시도 시 처음부터 받는다. |
| 검증 | 응답 길이와 제공된 SHA-256을 대조하고 SafeTensors 헤더·범위를 검사한다. 원본을 원자적으로 확정하고 변환 대기를 기록한다. | 불일치 시 JNI를 호출하지 않는다. 이름 변경 직후 종료됐다면 파일을 다시 검증한다. |
| 변환 | Rust `converter::plan`으로 호환성과 출력 공간을 확인하고 `execute`를 호출한다. LCM을 켰을 때만 `StaticLora` 하나를 강도 1.0으로 전달한다. | 콜백에서 취소를 전달하고 네이티브 반환 후 해당 시도의 임시 출력만 정리한다. 검증된 원본과 선택값으로 오프라인 재시도한다. |
| 등록 | `text_encoder.mnn`, `unet.mnn`, `vae_decoder.mnn`과 `template.sha256`을 확인하고 작업 ID, 옵션, 출력 크기·해시를 저장한다. | 출력 공개 직후 종료되면 해당 시도 경로의 완성본을 검사해 등록을 마친다. 이미 등록한 모델은 보존한다. |
| 완료 | 등록 성공 후 **원본 보관 끔**인 작업만 원본을 지운다. | 삭제 실패는 정리 대기로 남긴다. 변환을 반복하지 않는다. |

인증 정보와 서명된 URL은 작업 DB·알림·로그에 남기지 않는다. 인증 헤더는 Civitai HTTPS 원본에만 보내고 외부 리다이렉트에서 제거한다. 앱 재진입 시 DB와 실제 파일을 대조한다. 시스템 중단은 마지막으로 확정한 단계부터 복구하고 사용자 취소는 자동으로 재개하지 않는다. 검증된 원본은 변환 실패·취소 시에도 보존한다.

## Rust와 앱 자산

- **서브모듈 변경 포함.** [변환 옵션](../external/to-mnn-rust/crates/converter/src/request.rs)에 보정 횟수를 추가하고 실제 [보정 루프](../external/to-mnn-rust/crates/converter/src/execution/pipeline/codec.rs)까지 전달한다. 기존 호출자의 기본값은 20회로 유지하고 앱이 매번 선택값을 넘긴다. 템플릿의 표준 레시피 검증과 식별자는 유지한다. 선택한 횟수와 LoRA 적용 여부는 결과 메타데이터로 구분한다.
- 앱 Rust 크레이트에서 `converter` 공개 API를 호출한다. JNI는 진행·취소·오류 전달을 담당하고 앱이 파일과 작업 수명을 관리한다. Gradle은 변환기 소스도 Cargo 빌드 입력에 포함한다.
- 로컬 `assets/models/image/lcm-lora-sd15.safetensors`는 134,621,556바이트이며 [프로토타입의 해시](https://github.com/PocketMuse/PocketMusePrototype/blob/main/app/src/main/java/com/example/pocketmuseprototype/download/SharedLcmTransfer.kt)와 일치한다. [배포 원본](https://huggingface.co/latent-consistency/lcm-lora-sdv1-5)의 라이선스와 템플릿 출처·고지 파일을 패키징 단계에서 확인한다.
- 현재 앱의 서브모듈에는 변환 템플릿이 없다. 동일 리비전의 별도 로컬 체크아웃에서 `artifacts/templates/sd15-hqq-b128/{manifest.json,graph.bin}`을 확인했다. 계산한 식별자 `166511c5a2d66db75159a4aeb121f6f39ef1d4a4c738e1e1b5853665598eef56`는 런타임 요구값과 일치한다. 재현 가능한 프로젝트 내 입력으로 준비하고 Gradle에 개발자 PC의 경로를 넣지 않는다.
- 이 템플릿의 출력 세 파일 합은 1,264,264,364바이트다. 원본을 지우도록 선택해도 변환 도중에는 원본과 출력이 함께 존재한다. 시트에서 예상 최대 필요 공간과 완료 후 용량을 구분하고 실제 쓰기 실패도 처리한다.

## 이번 범위 밖

이미지 생성 화면, 임의 LoRA 선택·강도 조절, 별도 라이브러리 편집 화면, 다운로드 중 텐서 단위 변환, HTTP 구간 이어받기와 시각 디자인 마감은 이번 계획에서 제외한다.
