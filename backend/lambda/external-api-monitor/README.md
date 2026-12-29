# 외부 API 모니터링

DNS 조회가 실패하면 요청이 서버에 도착하지 않아 서버 로그만으로는 장애를 찾기 어렵다.
그래서 서버 밖에서 1분마다 로그인 없이 앱 버전 API를 호출한다.

## 무엇을 확인하나?

[검사 Lambda](handler.py)는 DNS 조회 → TCP 연결 → TLS 인증서 확인 → HTTP 응답 순서로 검사하고 실패한 단계를 기록한다.
5초 안에 HTTP 200을 받고 iOS 응답 형식이 맞으면 성공이다. 버전 번호는 고정하지 않는다.

- **가용성**은 매분 첫 요청만 집계한다. 재검사가 성공해도 첫 실패는 남는다.
- **장애 경보**는 첫 실패 5초 뒤 한 번 더 요청해 두 번 모두 실패하면 울린다.
- **복구**는 지점별로 판단한다. 표본이 빠짐없이 들어오면 재검사 성공을 포함해 세 구간 연속 정상일 때 경보가 해제된다.

[CloudWatch 설정](monitoring.yaml)에서 권한 DNS 오류와 검사 누락도 별도로 감시한다.
[설계 근거](../../docs/interviews/외부-접속-성공을-판단하는-기준.md)에서 경보와 가용성 기준을 나눈 이유를 설명한다.

## 로컬에서 테스트하기

저장소 루트에서 Python 3.14로 실행한다. 네트워크 응답을 모의하므로 AWS 계정은 필요 없다.

```bash
cd backend/lambda/external-api-monitor
python3.14 -m venv ../../build/external-api-monitor-venv
source ../../build/external-api-monitor-venv/bin/activate
python -m pip install --requirement requirements.txt
python -m unittest discover --start-directory tests --verbose
```

[백엔드 PR 검사](../../../.github/workflows/backend-ci.yml)에서도 같은 테스트를 실행한다. AWS 배포는 별도로 진행한다.
