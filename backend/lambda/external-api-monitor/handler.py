"""EventBridge가 매분 호출하는 함수다. 알림을 보낼 시점은 CloudWatch가 판단한다."""

import os
from datetime import datetime, timezone
from ipaddress import ip_address

from api_checker import check_with_retry, diagnose
from metrics import log_check, log_diagnostics, log_skipped_schedule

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
    request_id = getattr(context, "aws_request_id", None)
    # 현재 시각에서 예약 시각을 뺀다. 음수면 아직 이르고, 60초 이상이면 다음 검사 시간이다.
    delay = (datetime.now(timezone.utc) - scheduled).total_seconds()
    if not 0 <= delay < 60:
        # 작은 시계 차이인지 실제로 일찍 호출된 것인지는 이 값만으로 구분할 수 없다.
        log_skipped_schedule(
            site=os.environ.get("SITE"),
            mode=os.environ.get("MODE"),
            request_id=request_id,
            scheduled_at=scheduled.isoformat(),
            delay_seconds=delay,
        )
        return "STALE"

    minute = int(scheduled.timestamp()) // 60
    if minute == _last_minute:
        return "DUPLICATE"

    host = os.environ["HOST"]
    site = os.environ["SITE"]
    drill = os.environ["MODE"] == "DRILL"

    # ② 첫 요청과 필요한 재검사가 끝나면 즉시 기록한다. Lambda가 45초에 강제 종료되면
    # 예외 처리도 실행되지 않으므로 IP 우회 요청이나 DNS 응답을 기다리기 전에 출력한다.
    report = check_with_retry(host)
    log_check(site, minute, report, request_id=request_id, drill=drill)
    _last_minute = minute

    # ③ 캐시로 API가 열릴 수 있어 권한 DNS는 매분 확인한다. 첫 요청에서 주소를 찾지
    # 못했을 때만 IP 직접 요청과 공용 DNS 비교도 한다. 결과는 같은 실행 ID로 따로 남긴다.
    authorities = addresses(os.environ["AUTHORITIES"])
    diagnostics = diagnose(
        host,
        dns_failed=report["failed_stage"] == "DNS",
        authorities=authorities,
        expected_ips=addresses(os.environ["EXPECTED_IPS"]),
        origin_ip=str(ip_address(os.environ["ORIGIN_IP"])),
    )

    log_diagnostics(
        site, minute, diagnostics, authorities=authorities, request_id=request_id, drill=drill,
    )
    return "CHECKED"
