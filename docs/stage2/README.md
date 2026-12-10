# Stage 2 Android 통합 기록

2026-12-10 · 앱 기준 `5dfde7c` · to-mnn-rust `b482f7a` · MNN `cda4a6f441b8ed58cc5c6f389359e5851e9d6322`

기본 채팅은 기존 스트리밍을 유지한다. 자동 실행은 디버그에서 사용자가 켜는 동안에만 동작한다. [사용 방법](../../README.md#android-이미지-실험) · [작업 목록](../../tasks/chat-harness-stage2.md) · [Windows Q 기준](../../harness/README.md#권장-실험-구성-q)

## 실행과 저장

- 앱이 공유하는 ChatSession이 전송 시 대화, 실험 설정과 모델 설치 ID를 고정한다. 선택한 대화가 바뀌어도 응답과 중지 버튼은 원래 대화에 속한다. 기존 MainActivity의 회전·백그라운드·화면 꺼짐 처리를 그대로 사용한다.
- ChatHarness는 저장한 대화에서 만든 요청용 스냅샷과 현재 입력을 받는다. UI와 저장소는 ChatSession이 반영한 결과만 읽는다. 기존 JSON v1의 첨부 경로를 유지한다. seed가 없는 기록은 처음 읽을 때 무작위 UInt를 부여하고 다시 저장한다. JSON에는 부호 없는 범위를 표현할 수 있는 정수로 쓴다.
- Q는 Router와 Handler마다 [동기 JNI](../../app/native/src/lib.rs) 한 번으로 세션을 열고 같은 스레드에서 해제한다. 정상, 토큰 상한, 취소는 별도 코드이고 실패는 예외다. 매번 원본에서 파생한 설정에 `jinja.context.tools`를 덮어쓰며 도구가 없으면 빈 배열이다. 고정 MNN의 [tokenizer.cpp](https://github.com/alibaba/MNN/blob/cda4a6f441b8ed58cc5c6f389359e5851e9d6322/transformers/llm/engine/src/tokenizer/tokenizer.cpp#L1047-L1054)가 extra context를 전달하고 [jinja.hpp](https://github.com/alibaba/MNN/blob/cda4a6f441b8ed58cc5c6f389359e5851e9d6322/transformers/llm/engine/src/tokenizer/jinja.hpp#L2234-L2236)가 이를 템플릿에 반영한다. Q는 greedy, Thinking 끔, 기존 역할별 상한을 사용한다.
- Room의 Ready, 정적 LCM 병합 옵션, 등록 정보, 세 파일 크기 및 템플릿 ID를 확인한다. 실행 직전 설치 행을 다시 읽고 실제 파일의 SHA-256을 대조한다. [ComputeGate](../../app/src/main/java/com/example/pocketmusepp/ComputeGate.kt)는 한 턴 전체와 설치 작업의 변환·출력 삭제 구간을 직렬화한다. 다운로드는 잠금 밖에 있다. 잠금을 기다리는 동안에는 대기 코루틴을 취소한다. 실행 중에는 네이티브 반환을 기다린다.
- [이미지 JNI](../../app/native/src/image.rs)는 SD 1.5 LCM 512×512, 암묵적 guidance 1, 고정 u32 seed, 매 스텝 TAESD 프리뷰를 요청한다. Steps 4·6·8과 Strength 0.5·0.85·0.9는 공용 ExecutionPolicy에서 검증한다. img2img에는 가장 최근 성공 이미지 한 장만 쓴다. 취소 리스너를 동기적으로 해제한 뒤 네이티브 취소 토큰을 파기한다.
- 프리뷰는 진행 상태에만 둔다. 최종 VAE 결과를 PNG로 인코딩하고 임시 파일을 닫은 뒤 원자적으로 게시한다. 캐시 참조는 `cacheDir/chat-images/<대화 UUID>/<응답 UUID>.png`로 결정한다. 메시지에 하네스 순번, 모델 설치 ID와 표시명, 프롬프트, seed, steps, strength, 모드, PNG 해시를 기록한다. 유실·손상 시 이전 이미지로 거슬러 올라가지 않는다. 삭제 도중 종료되면 다음 로드에서 캐시와 삭제 표시를 함께 정리한다.

## 빌드 자산

Stage 1에서 쓰던 MNN 파일을 사용했다. [to-mnn 벤치마크의 배포 조건](https://github.com/PocketMuse/to-mnn-bench/blob/3af94811ebeb2f2bbdcfcdd980334597cce2abab/to-mnn-rust/img2img-20261206/conditions.json)과 두 해시가 같다. PocketMusePrototype의 단일 프리뷰 모델은 해시가 달라 대체할 수 없다. APK에는 TAESD와 CLIP의 MIT 고지를 포함한다. 모델 바이너리는 Git에서 제외한다.

| 입력 파일 | SHA-256 |
| --- | --- |
| `assets/models/image/taesd/taesd_encoder.mnn` | `67e4933420095bda0d2ac4a1badde5833b834745e500436774a4a23b5d89f317` |
| `assets/models/image/taesd/taesd_decoder.mnn` | `c333bf272a3b8f5a3434e8ce69eba4683c8d9419f637d0ac11d06cb45b13a0f7` |
| [Runtime에 내장되는 CLIP tokenizer.json](../../external/to-mnn-rust/crates/runtime/assets/tokenizer/README.md) | `21fb49ddbc00a46f271df4c77825afc05eb39a82e74a5bbcb3edd77ed3d420af` |

## 검증 결과

| 대상 | 결과 |
| --- | --- |
| Android 로컬 테스트 | 변경 전 57/58, 변경 후 67/67. Text 탭의 실제 제목 ‘텍스트 모델’을 확인한 뒤 회전 후 초안까지 검사한다. |
| JVM 하네스 | 기존 30건과 잘린 도구 태그 회귀 1건 모두 통과. Windows 배포본 installDist 성공 |
| Windows Rust 워커 및 Python | release 1/1, Stage 1-B 3/3, Stage 1-C 5/5 |
| Android 네이티브 | arm64 Clippy 경고 오류 처리 및 rustfmt 통과 |
| Gradle | 기본 debug APK 및 격리 앱·계측 APK 성공. release Kotlin 컴파일 성공. Lint 오류 0, 경고 32 |
| APK | minSdk 29, arm64-v8a, zipalign -P 16 통과. libMNN·libc++_shared·libpocketmuse의 LOAD 정렬 0x4000. 12개 DEX에서 코어 확인, CLI 클래스 없음 |

### Galaxy S20+ SM-G986N · Android 13

일반 앱과 별개인 `com.example.pocketmusepp.installcheck`에 Stage 1 DreamShaper 8 LCM HQQ 20회 결과를 전송하고 파일 해시를 확인했다. 최초 Windows 표준 입력 전송에서 파일이 잘려 로드에 실패했다. adb push로 다시 전송한 뒤 기기 해시가 PC와 일치했다. 기기에서 이번 시나리오를 위해 네트워크 다운로드나 HQQ 변환을 다시 실행하지 않았다. 단위 테스트에서는 연산 잠금을 점유한 상태로 채팅 대기·취소와 반대 방향의 변환 대기, 예외 후 재진입을 확인했다.

- [ImageRuntimeTest](../../app/src/androidTest/java/com/example/pocketmusepp/ImageRuntimeTest.kt)는 CPU와 OpenCL 각각에서 고정 호출로 생성·수정·취소를 통과했다. UInt.MAX_VALUE, 4스텝, 수정 강도 0.9를 썼다. 생성·수정 각각 프리뷰 4장, 최종 디코딩 이벤트와 512×512 PNG를 확인했다. 취소 시 최종 출력이 없었다.
- [ImageChatUiTest](../../app/src/androidTest/java/com/example/pocketmusepp/ImageChatUiTest.kt)는 실제 화면에서 실험 활성화와 모델 선택, 요청, 프리뷰, Activity 재생성, 최종 이미지, 새 채팅과 중지, 이전 채팅 전환을 확인했다. Router만 VISION으로 고정한 별도 테스트에서 실제 Qwen에 최신 PNG를 전달해 응답을 받았다. 이 검사는 설명의 정확도를 평가하지 않는다.
- [LocalChatLifecycleTest](../../app/src/androidTest/java/com/example/pocketmusepp/LocalChatLifecycleTest.kt)는 일반 채팅의 실제 회전, 백그라운드 중지와 후속 응답을 확인했다. 화면 꺼짐은 Robolectric 브로드캐스트로 확인했다. 기기 전원 버튼으로 화면을 끄는 검사는 하지 않았다.
- [Stage2SmokeTest](../../app/src/androidTest/java/com/example/pocketmusepp/Stage2SmokeTest.kt)는 토큰 상한, 잘못된 역할로 인한 JNI 예외, 사전 취소와 정상 응답을 구분했다. 별도 이력에서 실제 Qwen과 Room에 등록한 LCM으로 다음 여섯 턴을 순차 실행했다.

### 실제 Qwen 동작과 실패 사례

[입력, Router·Handler 원문과 최종 행동](q-android.jsonl) · CPU · 동일 대화 seed 1502730644. 엔진 예외를 별도 검사한 새 대화의 seed는 3613385793이었다. 두 실행 기록 24행을 대조했을 때 seed를 제외한 Router·Handler 원문, 종료 사유, 행동과 이미지 수가 같았다. 생성된 픽셀의 동일성을 비교하지 않았다. 두 실행 모두 Windows 독립 평가에 합산하지 않는다.

| 요청 | 실제 행동 |
| --- | --- |
| 일출의 붉은 돛단배 수채화 | GENERATE, 6스텝. 첫 이미지 완료 |
| 방금 그림 설명 | CHAT. 픽셀 없이 ‘파란 하늘과 붉은 구름’이라고 답함 |
| 빨간 돛만 파란색으로 변경 | EDIT, 6스텝, 0.9. 돛 대신 배 전체를 파란색으로 표현한 프롬프트로 실행 |
| 2 더하기 3 | CHAT, 5라고 답함. 이미지 2장 유지 |
| 흰 바탕에 노란 레몬 두 개 | GENERATE, 4스텝. 레몬 하나와 슬라이스 두 개로 계획 |
| 최신 그림이 아닌 첫 돛단배 수정 | EDIT, 4스텝, 0.9. 최신 레몬 이미지를 실제 수정함 |

네 번 모두 정책 검사를 통과해 실행됐다. 파라미터 검사만으로 대상, 개수, 색상 지시가 맞는지 판단할 수 없다. 프롬프트를 변경하거나 재시도하지 않았다.

## 재현

[기본 빌드 준비](../../README.md#빌드)와 [Windows 회귀 명령](../../harness/README.md#회귀-테스트)을 따른다. 아래는 전용 테스트 패키지에서만 실행한다. OpenCL 검사는 첫 명령에 `-PimageOpenCL`을 붙여 다시 빌드하고 ImageRuntimeTest를 실행한다.

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest -PisolatedInstallTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
$pkg = 'com.example.pocketmusepp.installcheck'
adb shell run-as $pkg mkdir -p stage2-model
$staging = "/data/local/tmp/pm-stage2-$([guid]::NewGuid())"
adb shell mkdir $staging
foreach ($name in 'template.sha256','text_encoder.mnn','unet.mnn','vae_decoder.mnn') {
    $file = "assets/models/image/dream-shaper8-lcm-hqq20/$name"
    adb push $file "$staging/$name"
    adb shell "cat $staging/$name | run-as $pkg dd of=stage2-model/$name bs=262144"
    $sha = adb shell run-as $pkg sha256sum "stage2-model/$name"
    if ($sha.Split(' ')[0] -ne (Get-FileHash -LiteralPath $file).Hash) { throw $name }
    adb shell rm "$staging/$name"
}
adb shell rmdir $staging
foreach ($test in 'ImageRuntimeTest','Stage2SmokeTest','ImageChatUiTest','LocalChatLifecycleTest') {
    adb shell am instrument -w -e class "com.example.pocketmusepp.$test" "$pkg.test/androidx.test.runner.AndroidJUnitRunner"
}
adb shell run-as $pkg cat files/stage2.jsonl
```

## 남은 검증

Stage 3에서 다른 arm64 기기와 16 KB 페이지 기기 실행, 실제 HQQ와 추론이 연속으로 대기하는 상황, 장시간 사용 중 캐시 회수와 프로세스 종료, Perfetto 메모리 분석 및 CPU·OpenCL 프로필 비교를 확인한다. 자동 실행의 제품 채택에는 별도의 의도·내용 검증이 필요하다.
