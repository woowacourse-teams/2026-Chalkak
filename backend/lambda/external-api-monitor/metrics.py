"""Lambda가 한 번 출력한 JSON을 CloudWatch에서 로그와 그래프에 함께 사용한다."""

import json

NAMESPACE = "Chalkak/ExternalApi"


def log_check(site: str, minute: int, report: dict | None, *, drill: bool = False) -> None:
    """IncidentState.check_site()가 돌려준 정기 검사 한 건을 기록한다."""
    if report is None:
        # 이미 처리한 예약은 check_site가 None을 돌려준다. 검사 횟수를 늘리지 않는다.
        return

    entry = {
        "kind": "api_drill" if drill else "api_check",
        "Site": site,
        "scheduled_minute": minute,
        # 성공은 1, 실패는 0이다. 예를 들어 1, 0, 1이면 합계는 성공 2회, 표본은 3회다.
        # monitoring.yaml에서 이 두 수로 가용성을 계산한다. 재검사와 DNS 진단은 report에만 남긴다.
        "CheckSuccess": int(report["success"]),
        "DurationMs": report["duration_ms"],
        "report": report,
    }
    if not drill:
        # 이 JSON 형식을 EMF라고 한다. CloudWatch가 _aws에 지정한 두 값을 지점별 지표로 만든다.
        # 같은 예약을 두 번 출력하면 두 표본이 되므로, 중복 예약은 출력 전에 걸러야 한다.
        entry["_aws"] = {
            "Timestamp": minute * 60_000,  # 예약 시각을 분에서 밀리초로 변환
            "CloudWatchMetrics": [{
                "Namespace": NAMESPACE,
                "Dimensions": [["Site"]],
                "Metrics": [
                    {"Name": "CheckSuccess", "Unit": "Count"},
                    {"Name": "DurationMs", "Unit": "Milliseconds"},
                ],
            }],
        }

    # 훈련 기록은 _aws가 없어 운영 그래프에 들어가지 않는다.
    # CloudWatch가 지표를 읽을 수 있도록 시간이나 로그 등급을 앞에 붙이지 않는다.
    print(json.dumps(entry, ensure_ascii=False, allow_nan=False))
