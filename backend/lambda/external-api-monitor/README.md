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
API가 두 번 실패해도 권한 DNS는 매분 따로 판단한다. 한 곳이라도 오류면 경고하고, 모든 곳이 정상일 때만 정상값을 보낸다.
캐시 때문에 DNS 경보가 해제된 뒤에도 API 장애가 이어질 수 있다.
[설계 근거](../../docs/interviews/외부-접속-성공을-판단하는-기준.md)에서 경보와 가용성 기준을 나눈 이유를 설명한다.

## 대시보드의 관측률과 미관측 횟수

**관측률 추정치**는 예정 횟수에서 미관측 횟수를 뺀 뒤 예정 횟수로 나눈 비율이다.
10회 중 5회만 기록되고 모두 성공했다면 가용성은 100%, 관측률은 50%다. 나머지 5회의 접속 상태는 알 수 없다.

CloudWatch는 1분 단위 지표를 15일간 보관한다. 최근 30일 전체를 같은 단위로 조회하려고
[5분 단위 집계](https://docs.aws.amazon.com/AmazonCloudWatch/latest/APIReference/API_MetricStat.html)를 사용한다.
가용성 위젯은 [`liveData: false`](https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/cloudwatch-live-data.html)로
진행 중인 구간을 제외한다. 예를 들어 10시부터 10시 5분까지의 결과는 10시 6분부터 표시된다.
검사와 경보 평가는 계속 1분 단위로 동작한다.

조회 기간 중 운영 시작 이후에 매분 한 번씩 검사했다고 가정하고, 5분 구간마다 부족한 기록 수를 더한다.
운영 시작 전은 제외한다. 시작 후에는 **의도적으로 검사를 중지한 시간도 미관측에 포함한다.**
그동안의 접속 상태를 알 수 없기 때문이다. 미관측은 가용성 계산에서 제외하고, 기록된 API 실패는 실패로 센다.

- 17시 22분에 시작해 17시 30분까지 기록이 없다면 첫 구간 3회와 다음 구간 5회를 더해 미관측은 8회다.
- 구간이 끝난 뒤에도 결과 수집이 늦으면 미관측이 일시적으로 늘 수 있다.
- 같은 구간의 중복과 누락은 서로 상쇄될 수 있다. 다른 구간의 중복은 누락을 줄이지 않는다.

CloudFormation에서 `LIVE`로 전환할 때 `MonitoringStartEpoch`에 해당 지점의 **첫 운영 예약 시각**을
Unix 초 단위로 입력한다. 예를 들어 한국 시간 2026년 12월 30일 17시 20분은 `1798618800`이다.
기존 스택에 처음 적용할 때도 원래 시작 시각을 사용한다. 검사 재개나 스택 업데이트 때 이 값을 바꾸면 이전 누락이 집계에서 빠진다.

## 장애와 복구 알림이 늦은 구간 찾기

1. 검사 로그에서 같은 `request_id`의 API 첫 요청 시작(`report.checked_at`), DNS 조회 시작(`report.dns_started_at`), 각 결과 출력(`emitted_at`)을 비교한다. 지표의 예약 시각과 실제 실행 시각은 다를 수 있다.
2. 해당 지점의 경보 이름과 상태로 [알림 Lambda](../alarm-notifier/handler.py)의 `alarm_notification_sent` 로그를 찾는다. 경보 전환(`stateChangedAt`), SNS 발행(`snsPublishedAt`), Slack 요청과 수락(`webhookStartedAt`, `webhookAcceptedAt`)을 순서대로 본다.
3. 복구 때는 첫 성공과 세 번째 연속 성공을 구분하고, 세 번째 결과 출력부터 경보 전환까지 따로 잰다. 이 구간에는 지표 수집과 경보 평가가 모두 포함된다.

실험에서 오류를 켠 시각과 Slack에 실제로 표시된 시각은 별도로 기록한다. 로그 수집 시각만으로 지표가 조회 가능해진 시각을 확정할 수 없다.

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
