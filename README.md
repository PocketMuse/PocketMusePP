# PocketMuse

Android 10 이상 arm64 기기에서 Qwen3.5-0.8B를 실행하는 오프라인 채팅 앱입니다.

## 빌드

1. `external/to-mnn-rust` 서브모듈을 초기화합니다.
2. `assets/models/llm/Qwen3.5-0.8B-MNN/`에 Qwen MNN 패키지를 둡니다. Gradle이 언어 모델, 비전 인코더, 토크나이저와 설정을 APK에 포함합니다.
3. `external/to-mnn-rust/MNN_REVISION`이 지정한 커밋의 깨끗한 MNN 소스를 준비합니다. Windows에서 `.\scripts\build-android-mnn.ps1 -MnnSource <MNN 소스 경로>`를 실행하면 16 KB 페이지를 지원하는 arm64 라이브러리가 `external/to-mnn-rust/artifacts/native/aarch64-linux-android/`에 설치됩니다. Cargo 빌드 중 패키지 해시를 검증합니다.
4. Android SDK 36.1, NDK 27.1.12297006, JDK 21, CMake와 Rust 1.100.1을 준비합니다. Rust 타깃은 `rustup target add aarch64-linux-android --toolchain 1.100.1`로 설치합니다.
5. Windows에서는 `.\gradlew.bat :app:assembleDebug`로 빌드합니다. 출력은 `app/build/outputs/apk/debug/app-debug.apk`입니다. 기록 복원과 생성 제어 테스트는 `.\gradlew.bat :app:testDebugUnitTest`로 실행합니다.

## 대화와 모델

첫 메시지를 보내면 앱이 내장 모델을 내부 저장소에 준비합니다. 답변은 Rust/MNN 워커가 생성하고 Compose 화면은 `StateFlow`로 변경을 관찰합니다. 한 번에 한 요청을 실행합니다. 앱이 백그라운드로 가거나 화면이 꺼지면 진행 중인 생성을 중지합니다.

대화는 `filesDir/conversations/<UUID>/conversation.json`에 저장합니다. 스트리밍 중에는 주기적으로 체크포인트를 기록하고 완료·중지 시 마지막 내용을 저장합니다. 다음 실행에서 끝나지 않은 응답은 중단 상태로 복구합니다. 탭이나 대화를 전환하면 작성 중인 메시지는 해당 대화의 초안으로 유지됩니다. 이미지 입력 경로는 대화 폴더 안의 `attachments/`를 사용합니다. 사진 선택 UI와 이미지 생성은 후속 단계입니다.
