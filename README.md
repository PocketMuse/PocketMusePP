# PocketMuse

Android 10 이상 arm64 기기에서 내장 Qwen3.5 0.8B 또는 선택 설치한 2B로 오프라인 채팅을 할 수 있습니다. 기본 이미지 모델 DreamShaper 8도 APK에 포함됩니다. 디버그 빌드에서는 내장 모델 또는 추가 설치한 LCM 모델로 채팅 안에서 그림을 만들고 수정할 수 있습니다.

## 빌드

1. `external/to-mnn-rust` 서브모듈을 초기화합니다.
2. `assets/models/llm/Qwen3.5-0.8B-MNN/`에 Qwen MNN 패키지를 둡니다. Gradle이 언어 모델, 비전 인코더, 토크나이저와 설정을 APK에 포함합니다.
3. [LCM LoRA SD 1.5](https://huggingface.co/latent-consistency/lcm-lora-sdv1-5/blob/cf2fced511dbe7e26c8d1d397e728fbab875db4b/pytorch_lora_weights.safetensors)를 `assets/models/image/lcm-lora-sd15.safetensors`에 둡니다. Gradle이 SHA-256을 확인하고 [SD 1.5 템플릿](app/src/main/assets/sd15)과 함께 APK에 포함합니다. `converter` 크레이트는 요청별 `ConversionOptions.hqq_iterations`를 지원해야 합니다.
4. `assets/models/image/taesd/`에 Stage 1의 `taesd_encoder.mnn`과 `taesd_decoder.mnn`을 두고, [고정 CLIP 토크나이저](external/to-mnn-rust/crates/runtime/assets/tokenizer/README.md)를 준비합니다. [자산 출처와 필수 SHA-256](docs/stage2/README.md#빌드-자산)을 확인하세요. 같은 `assets/models/image/` 아래에 `dream-shaper8-lcm-hqq20/` 디렉터리를 준비합니다. Gradle이 [DreamShaper 8 파일별 SHA-256](app/src/main/assets/dreamshaper8.properties)을 확인하고 변환된 MNN 파일 3개와 `template.sha256`을 APK에 포함합니다.
5. `external/to-mnn-rust/MNN_REVISION`이 지정한 커밋의 깨끗한 MNN 소스를 준비합니다. Windows에서 `.\scripts\build-android-mnn.ps1 -MnnSource <MNN 소스 경로>`를 실행하면 16 KB 페이지를 지원하는 arm64 라이브러리가 `external/to-mnn-rust/artifacts/native/aarch64-linux-android/`에 설치됩니다. Cargo 빌드 중 패키지 해시를 검증합니다.
6. Android SDK 36.1, NDK 27.1.12297006, JDK 21, CMake와 Rust 1.100.1을 준비합니다. Rust 타깃은 `rustup target add aarch64-linux-android --toolchain 1.100.1`로 설치합니다.
7. Windows에서는 `.\gradlew.bat :app:assembleDebug`로 빌드합니다. 출력은 `app/build/outputs/apk/debug/app-debug.apk`입니다. 기록 복원과 생성 제어 테스트는 `.\gradlew.bat :app:testDebugUnitTest`로 실행합니다.

## Windows Chat Harness

Windows 프로토타이핑은 Stage 1-C에서 종료했습니다. 권장 실험 프로필은 **Q**입니다. 새 독립 입력 24건에서 최종 행동은 18건, 응답 내용과 명시된 파라미터까지 맞은 것은 5건이었습니다. 사용자가 과거 그림을 지정해도 최신 그림을 수정할 수 있어 Android의 자동 실행은 개발용 실험으로만 제공합니다.

[하네스 실행·테스트·평가 방법](harness/README.md) · [Q 구조와 선정 근거](harness/README.md#권장-실험-구성-q) · [최종 회귀 기록](harness/eval/closeout/README.md) · [Android 재사용 범위](harness/README.md#android-통합-시-재사용할-인터페이스와-변경-지점)

## 대화와 모델

기본 모델은 APK에 포함된 Qwen3.5 0.8B입니다. 첫 사용 시 앱이 내장 모델을 내부 저장소에 준비합니다. 답변은 Rust/MNN 워커가 생성하고 Compose 화면은 `StateFlow`로 변경을 관찰합니다. 한 번에 한 요청을 실행합니다. 앱이 백그라운드로 가거나 화면이 꺼지면 진행 중인 생성을 중지합니다.

### Qwen3.5 2B 설치와 전환

1. **Market → Text**의 **다운로드 가능**에서 Qwen3.5 2B 옆의 **다운로드**를 누릅니다. Hugging Face의 [고정 MNN 패키지](https://huggingface.co/taobao-mnn/Qwen3.5-2B-MNN/tree/35781816d7b6a9dcb273a6765ac9563401951c3c)에서 약 1.38 GB를 받습니다. 계정이 필요 없으며 첫 추론 시 캐시 공간도 필요합니다.
2. **Text**와 **Library**의 **설치 작업**에서 받은 용량과 진행률을 확인합니다. 진행률 원을 누르면 다운로드가 멈추고, 원 안의 ▶를 누르면 이어받습니다. 프로세스가 종료되면 남은 파일을 이어받으세요. 서버가 범위 요청을 지원하지 않으면 해당 파일을 처음부터 받습니다. [필수 파일 7개](app/src/main/java/com/example/pocketmusepp/download/QwenTransfer.kt)의 크기와 SHA-256이 모두 맞아야 설치가 완료됩니다.
3. **Chat → Qwen**에서 2B를 선택합니다. 선택은 앱 재시작 후에도 유지됩니다. 이전 대화를 이어갈 수 있으며 생성 중 선택을 바꿔도 현재 요청은 전송 당시 모델로 마칩니다. 디버그 Q 실험의 Router와 Handler에도 같은 선택을 적용합니다.
4. 생성이 끝나면 **Market → Text** 또는 **Library**에서 2B를 삭제할 수 있습니다. 모델 파일과 캐시가 삭제되고 내장 0.8B로 돌아갑니다. 대화 기록과 갤러리는 유지됩니다.

MNN `cda4a6f`의 Windows 하네스에서 2B 패키지 `77cc78a`는 비정상 종료됐습니다. 앱은 Windows와 Galaxy S20+에서 텍스트 응답을 확인한 `3578181`을 사용합니다. 모델 리비전을 변경할 때는 파일 크기와 해시를 함께 갱신하고 실제 추론까지 확인하세요.

실기기 회귀 검증은 `-PisolatedInstallTest`로 빌드한 앱과 계측 APK를 설치한 뒤 [TextModelDeviceTest](app/src/androidTest/java/com/example/pocketmusepp/TextModelDeviceTest.kt)를 사용합니다. 2B가 없는 격리 앱에서 무제한 네트워크로 첫 명령을 실행하고, 설치가 끝난 뒤 두 번째 명령으로 모델 전환과 대화 복원을 확인합니다.

```powershell
adb shell am instrument -w -e qwenDownload true -e class 'com.example.pocketmusepp.TextModelDeviceTest#downloadPauseAndResume' com.example.pocketmusepp.installcheck.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e qwenSwitch true -e class 'com.example.pocketmusepp.TextModelDeviceTest#switchDuringGenerationAndRestoreHistory' com.example.pocketmusepp.installcheck.test/androidx.test.runner.AndroidJUnitRunner
```

### 대화 저장과 복원

대화는 `filesDir/conversations/<UUID>/conversation.json`에 저장합니다. 스트리밍 중에는 주기적으로 체크포인트를 기록하고 완료·중지 시 마지막 내용을 저장합니다. 다음 실행에서 끝나지 않은 응답은 중단 상태로 복구합니다. 탭이나 대화를 전환하면 작성 중인 메시지는 해당 대화의 초안으로 유지됩니다. 이미지 입력 경로는 대화 폴더 안의 `attachments/`를 사용합니다. 외부 사진 선택 UI는 제공하지 않습니다.

### Android 이미지 실험

1. **Market → Library**에서 내장 DreamShaper 8을 확인합니다. LCM LoRA를 병합하고 HQQ 보정 20회로 변환한 SD 1.5 모델입니다. 첫 이미지 생성 시 APK에서 앱 전용 저장소로 약 1.26 GB를 복사하므로 그만큼 여유 공간이 필요합니다. 계정과 인터넷 연결은 필요하지 않습니다.
2. 디버그 빌드의 **Chat → 이미지 · 꺼짐**에서 **Q 자동 실행 (실험)**을 켭니다. 기본 선택은 DreamShaper 8입니다. **Market → Image**에서 LCM LoRA를 켜고 추가 모델을 설치하면 여기에서 전환할 수 있습니다. 선택은 다음 요청부터 적용됩니다. 일반 배포 빌드에서는 이미지 생성 실험을 켤 수 없습니다.
3. 대화창에서 새 그림이나 직전 그림의 수정·설명을 요청합니다. 실험을 끄면 기본 채팅이 다시 텍스트를 스트리밍합니다. Q는 도구 호출과 텍스트를 구분한 후 답변 전체를 한 번에 표시합니다.
4. 생성 중에는 같은 자리에 TAESD 미리보기가 교체됩니다. 마지막 스텝 뒤 VAE 디코딩까지 끝나야 최종 그림이 됩니다. 중지 버튼을 누른 뒤 엔진이 반환될 때까지 다음 전송은 잠깁니다.

**주의** Q가 그림을 보지 않고 설명하거나 엉뚱한 그림을 수정할 수 있습니다. [실기기 재현 사례와 검증 범위](docs/stage2/README.md)를 확인하세요. 기본 실행은 CPU이며 OpenCL 테스트 빌드는 `-PimageOpenCL`을 추가합니다.

## Gallery

채팅에서 완성한 그림과 수정본은 각각 새 PNG로 기기의 `Pictures/PocketMuse/`에 자동 저장됩니다. 미리보기와 중단·실패한 결과는 저장하지 않습니다. 사진은 기기 갤러리에 표시되며 사용자의 사진 백업 설정에 따라 동기화될 수 있습니다.

**Gallery**는 앱에서 만든 사진을 날짜별로 최신순으로 보여 줍니다. 채팅이나 Gallery에서 사진을 누르면 전체 화면으로 열립니다. 두 손가락으로 확대·이동하거나 두 번 눌러 확대와 원래 크기를 전환하세요. **생성 정보**에서 모델, 실제 생성 프롬프트, 샘플러, 스텝, Seed, 수정 강도 등을 확인하고 프롬프트와 Seed를 복사할 수 있습니다. **공유**는 PNG만 전달합니다. 생성 정보는 앱 내부 Room에 보관하며 PNG에 삽입하지 않습니다.

대화를 삭제해도 사진과 Gallery의 생성 정보는 남습니다. 사진 뷰어에서 삭제를 확인하면 기기 사진과 Gallery의 생성 정보가 삭제됩니다. 기기에서 삭제한 사진도 목록에서 사라집니다. 채팅에는 이미지가 없다는 안내와 해당 요청의 프롬프트·생성 설정이 남습니다. 사라진 최신 그림을 설명하거나 수정할 때 이전 그림으로 대체하지 않습니다. 앱을 삭제하면 기기 사진은 남지만 앱의 생성 정보는 사라집니다. 이전 개발 버전의 이미지 캐시는 가져오지 않습니다.

## Market

Market의 Image 탭에서는 계정 없이 Civitai의 공개 SD 1.5 체크포인트를 둘러볼 수 있습니다. 카드에는 미리보기, 모델명, 버전과 파일 크기가 표시됩니다. 아래로 스크롤하거나 **더 불러오기**를 누르면 다음 후보를 조회합니다. Text 탭에서는 Qwen 모델을 관리합니다. 카탈로그와 계정 연결에는 인터넷이 필요하며 로컬 채팅은 오프라인에서도 동작합니다.

Library 탭은 **텍스트 모델**과 **이미지 모델**을 나누어 보여줍니다. 앱에 포함된 Qwen3.5 0.8B와 DreamShaper 8에는 `default`가 표시됩니다. 추가 이미지 모델이 없으면 **이미지 모델 둘러보기**로 Image 탭을 열 수 있습니다. 진행 중이거나 중단된 작업은 **설치 작업**에서 관리합니다. 모델 목록을 새로 내려받지 않아도 설치 상세를 열 수 있습니다.

Text와 Library에서 Qwen 모델 이름 왼쪽에 로고가 표시됩니다. 이미지 모델은 설치 작업과 설치된 모델 목록에 Civitai 미리보기를 표시합니다. 새 모델을 설치할 때 미리보기도 기기에 저장하므로 오프라인에서 볼 수 있습니다. 이전에 받은 모델은 온라인에서 Library를 열면 해당 버전의 미리보기를 찾아 저장합니다. 미리보기가 없거나 불러올 수 없으면 기본 이미지 아이콘을 표시하며 모델 설치는 계속됩니다.

내장 DreamShaper 8에는 [Civitai의 드래곤본 이미지](https://image.civitai.com/xG1nkqKTMzGDvpLrqFT7WA/71c81ddf-d8c3-46b4-843d-9f8f20a9254a/anim=false,width=800,optimized=true/26072291-4161553119-black%20dragonborn,%20solo,%20red%20eyes,%20male,%20upper%20body,%20male%20focus,%20horns,%20cape,%20armor,%20glowing,%20glowing%20eyes_,%20volumetrics%20dtx,%20%28fi.jpeg)를 기본 썸네일로 포함해 첫 실행부터 오프라인에서도 표시합니다.

**Civitai 연결**을 누르면 브라우저에서 인증합니다. 로그인 후 계정 메뉴에서 사용자명을 확인하고 연결을 해제할 수 있습니다. 앱은 모델 다운로드 권한(`ModelsRead`)을 요청하고 Android Keystore 키로 세션을 암호화합니다. Civitai가 갱신 토큰을 발급하면 세션을 갱신하고, 액세스 토큰만 발급하면 만료 시 다시 연결합니다.

### 다운로드와 변환

Market의 Image 카드에서 모델을 누르면 설치 설정 시트가 열립니다. LCM LoRA는 바로 선택할 수 있고, **고급 옵션**을 펼치면 HQQ 보정 횟수와 원본 보관 여부를 바꿀 수 있습니다. 보정 횟수는 0·5·10·15·20회 중 선택하며 기본값은 10회입니다. 0회도 초기 범위로 8비트 양자화를 수행합니다. 기본적으로 내장 LCM LoRA를 강도 1.0으로 병합하고 변환 성공 후 원본을 삭제합니다. **변환 후 원본 보관**을 켜면 원본을 유지합니다.

**다운로드** 오른쪽에는 원본 보관 선택을 반영한 예상 설치 용량이 표시됩니다. 버튼을 누르면 선택한 옵션이 고정됩니다. 이전에 프로필 권한만 부여한 경우 계정을 다시 연결합니다. 앱은 한 번에 한 모델씩 내려받아 원본을 검증하고, 선택한 LoRA를 병합한 뒤 HQQ W8 B128로 변환합니다. 변환 중에는 원본과 약 1.26 GB의 출력, 처음 사용하는 경우 LoRA와 템플릿을 저장할 공간이 필요합니다.

앱을 벗어나거나 화면을 꺼도 작업은 계속됩니다. Market 카드의 원형 배지로 진행 상태를 확인할 수 있습니다. 카드를 다시 누르면 설치 옵션과 진행률이 표시되며, 상세 시트나 진행 알림에서 실행 중인 작업을 취소할 수 있습니다. 알림 권한을 거부한 경우 Market에서 관리합니다. 운영체제가 서비스를 종료하면 다음 앱 복귀 시 미완료 단계를 다시 실행합니다. 미검증 전송은 처음부터 다시 받고, 변환 중단 시에는 검증된 원본으로 오프라인 재시도할 수 있습니다. 사용자가 취소한 작업은 **다시 시도**를 눌러야 실행됩니다.

앱 전용 저장소의 `noBackupFilesDir/models/<작업 ID>/converted/`에 모델 세 파일과 템플릿 식별자를 보관합니다. Room에 결과 해시와 선택한 옵션이 등록된 뒤에만 원본을 정리합니다. 추론과 HQQ 변환은 같은 연산 잠금을 사용합니다. 네트워크 전송은 채팅과 병행할 수 있습니다.

### 변환 실기기 검증

`-PisolatedInstallTest`를 붙여 디버그 APK와 계측 APK를 빌드하면 별도 패키지 `com.example.pocketmusepp.installcheck`를 사용합니다. 이 패키지의 앱 데이터 루트에 DreamShaper 8 pruned 체크포인트를 `test-checkpoint.safetensors`로 준비한 뒤 [InstallSmokeTest](app/src/androidTest/java/com/example/pocketmusepp/InstallSmokeTest.kt)를 실행합니다. 테스트는 로컬 파일을 모의 HTTP 응답으로 전송해 변환 중 취소를 확인합니다. 검증된 원본에서 시작하는 백그라운드 변환은 보정 0회·LCM 끔과 10회·LCM 켬 조합으로 PC 참조 해시와 비교합니다. 기기에는 원본과 테스트 결과를 보관할 여유 공간이 필요합니다.

### 로그인 설정

로그인 콜백은 `https://pocketmuse.github.io/oauth/callback/`입니다. 배포할 APK의 패키지명 `com.example.pocketmusepp`와 실제 서명 인증서의 SHA-256 지문을 Pages의 Digital Asset Links에 함께 등록해야 합니다. 빌드별 인증서는 `apksigner verify --print-certs`로, Android 12 이상 기기의 도메인 검증 결과는 `adb shell pm get-app-links com.example.pocketmusepp`로 확인합니다. [Pages 연결 설정](https://github.com/PocketMuse/PocketMuse.github.io/blob/main/.well-known/assetlinks.json) · [프로토타입 마켓](https://github.com/PocketMuse/PocketMusePrototype/blob/main/docs/Model-Market.md)
