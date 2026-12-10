# Windows 하네스 종료 회귀

2026-12-10에 Stage 1-C의 구현과 보관 데이터를 검증했다. Q의 프롬프트·샘플링·도구·역할 구성을 바꾸지 않았다. [실행 및 재현 명령](../../README.md)과 [최종 선정 근거](../stage1c/report.md)를 함께 참고한다.

## 계약 및 도구 테스트

| 검증 | 결과 |
| --- | --- |
| Gradle `:harness:test --rerun` · Windows JVM | 30/30 통과, 건너뜀 없음 |
| Rust Windows 워커 | 고정 lockfile로 release 빌드, 단위 테스트 1/1, fmt 및 clippy(경고를 오류로 처리) 통과 |
| Python 평가 도구 | Stage 1-B 3/3, Stage 1-C 5/5 통과 |
| Gradle `:app:testDebugUnitTest --rerun` | 57/58 통과, 1건 실패, 건너뜀 없음 |

Android의 [unsentDraftSurvivesTabChangeAndRotation](../../../app/src/test/java/com/example/pocketmusepp/PocketMuseTest.kt#L34)은 Market의 Text 탭에서 ‘내 모델’ 표시를 기대하는 단언에 실패했다. 화면 재생성 단계에 도달하기 전이다. [Stage 1에서도 기록된 실패](../report.md)이며 앱 코드와 테스트는 변경하지 않았다. APK 빌드나 arm64 기기에서의 검증은 수행하지 않았다.

## 고정 Q로 실제 순차 11턴 재실행

[종료 회귀 원문](regression-Q.jsonl)과 [Stage 1-B의 Q 원문](../stage1b/runs/regression-Q.jsonl)을 턴 ID로 대조했다. 같은 순서와 대화별 Seed에서 Router·Handler 22회 호출의 원문과 종료 사유, 도구·인자, 실제 이미지 엔진 진입 여부가 모두 일치했다. 시간과 프리뷰 도착 횟수는 일치 판정 기준에 넣지 않았다.

| 관측 | 종료 회귀 |
| --- | ---: |
| 최종 행동이 기대와 일치 | 8/11 |
| SD 실행 / 완료 | 4 / 4 |
| 이미지가 필요 없는 7턴에서 실제 SD 실행 | 1/7 |
| 요청 종료 | Completed 9건, Failed 2건 |

r3과 r11은 Chat의 2048토큰 상한에서 실패했다. r8은 과거 이미지를 지목했는데도 최신 이미지를 실제 편집했다. 같은 결과가 재현됐다는 사실과 요청이 올바르게 처리됐는지는 별개다. 이 재실행을 새 독립 평가에 합산하지 않았다.

## 실제 SD 생성·편집·취소

`smoke`의 생성과 편집은 각각 512×512 PNG와 프리뷰 4장을 반환했다. SHA-256은 생성 `9800faa7927c4ac563a1c622dace082344fb4aa6171d54e4766b7c905d6b6a68`, 편집 `f0fd1172561967cce16dad0fe6511f2513d635056f02daa5902411f3a52b7d0b`로 [Stage 1 기록](../report.md)과 일치했다. 세 번째 요청은 진행 중 취소됐고 직전 성공 이미지가 유지됐다. 이 검사는 고정 호출을 사용하므로 Q의 분류·편집 품질 점수에는 들어가지 않는다.

## 보존과 정리

[Stage 1](../report.md), [Stage 1-B](../stage1b/report.md), [Stage 1-C](../stage1c/report.md)의 입력·원문·채점 자료를 보존했다. 빌드 폴더에만 있던 실행과 입력은 [개발 중간 기록](../development/README.md)으로 분리했다. 중단된 실행, 상한 도달, 잘못된 도구 선택도 원래 평가에 남겼다.

보존본 대조 후 `harness/build`(이전 실험 배포본 포함), `harness/windows-runtime/target`, 평가 도구의 Python 바이트코드 캐시 두 개를 삭제했다. 합계는 약 484 MiB다. 모델, 네이티브 패키지, Android 빌드 디렉터리와 공유 도구 캐시는 유지했다. 다시 실행하려면 README의 워커 빌드와 CLI 설치부터 진행한다.
