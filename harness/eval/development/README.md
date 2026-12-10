# 개발 중간 기록

Windows 하네스 빌드 디렉터리를 정리하기 전에 발견한 중간 실행과 입력을 보존했다. 정식 Stage 1 결과는 [windows-qwen.jsonl](../windows-qwen.jsonl)이다. 아래 네 실행을 공식 점수에 합산하지 않는다. 파일명만으로 알 수 없는 모델 설정이나 실행 순서는 추정하지 않았다.

| 기존 파일명 | 남아 있는 증거 |
| --- | --- |
| [results.jsonl](results.jsonl), [revised.jsonl](revised.jsonl) | 같은 11개 입력의 개발 실행 두 건. 파싱 실패와 실제 호출을 포함한다. |
| [official.jsonl](official.jsonl) | 11턴 중 6턴에 Windows 워커 실행 파일을 찾지 못한 오류가 있다. 모델 실패와 구분한다. |
| [final.jsonl](final.jsonl) | 11턴의 모델 원문과 행동 선택은 정식 실행과 일치하며 측정값에는 차이가 있다. |

공개용 `official.jsonl`은 운영체제 오류 메시지의 로컬 홈 경로만 `%USERPROFILE%`로 치환했다. 입력, 모델 원문, 오류 코드와 종료 상태는 유지했다. 치환 전 파일은 이 작업공간의 `local-original/official.jsonl`에 보존했다. 원본 SHA-256은 `2ff0cce6ad1febeb3afaca16b944ae11d9188c743b9d5d4d38d4ce51f3249a71`이다. 빌드 폴더의 `verified.jsonl`은 [정식 원문](../windows-qwen.jsonl)과 바이트 단위로 일치했다.

[inputs](inputs)에는 기존 빌드 폴더에 남아 있던 Handler·시간 측정용 입력과 Stage 1-B 순차 평가의 11턴·18턴 입력을 모았다. 이 파일들은 모델 출력이 아니다. Stage 1-B에서 중단된 실행의 원문과 사유는 [기존 위치](../stage1b/runs/interrupted/README.md)에 보존했다.
