"""EventBridge가 매분 호출하는 함수다. 알림을 보낼 시점은 CloudWatch가 판단한다."""

import os
from datetime import datetime, timezone
from ipaddress import ip_address

from api_checker import inspect_api
from metrics import log_check

# 같은 실행 환경에 예약이 두 번 도착하면 지표를 한 번만 남긴다.
# Lambda가 새로 시작되면 이 값은 사라진다. 장애·복구 판단은 이 변수에 의존하지 않는다.
_last_minute = None


def addresses(value):
    """설정에 쉼표로 구분해 둔 DNS 서버 주소를 검사기에 넘긴다."""
    return tuple(str(ip_address(item.strip())) for item in value.split(",") if item.strip())


def lambda_handler(event, context):
    global _last_minute

    # ① 예약 시각으로 어느 분의 검사인지 결정한다. 늦게 온 이전 예약으로 과거 기록을 채우지 않는다.
    scheduled = datetime.fromisoformat(event["scheduled_at"])
    if scheduled.tzinfo is None:
        raise ValueError("예약 시각에 시간대가 필요합니다.")
    delay = (datetime.now(timezone.utc) - scheduled).total_seconds()
    if not 0 <= delay < 60:
        return "STALE"

    minute = int(scheduled.timestamp()) // 60
    if minute == _last_minute:
        return "DUPLICATE"

    # ② 첫 요청이 실패한 분에만 5초 뒤 한 번 더 검사한다. 재검사 자체는 새 표본이 아니다.
    # 10:00, 10:05 등에는 캐시가 DNS 장애를 가리고 있는지도 확인한다.
    report = inspect_api(
        os.environ["HOST"],
        retry_on_failure=True,
        check_dns=minute % 5 == 0,
        authorities=addresses(os.environ["AUTHORITIES"]),
        expected_ips=addresses(os.environ["EXPECTED_IPS"]),
        origin_ip=str(ip_address(os.environ["ORIGIN_IP"])),
    )

    # ③ 지표를 한 번 출력하면 끝이다. Slack으로 직접 보내면 실패할 때마다 알림이 반복된다.
    log_check(os.environ["SITE"], minute, report, drill=os.environ["MODE"] == "DRILL")
    _last_minute = minute
    return "CHECKED"
