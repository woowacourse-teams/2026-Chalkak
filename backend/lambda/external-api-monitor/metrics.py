"""CloudWatch가 한 줄의 JSON에서 그래프와 경보에 필요한 숫자를 꺼내도록 한다."""

import json

NAMESPACE = "Chalkak/ExternalApi"


def log_check(site: str, minute: int, report: dict, *, drill: bool = False) -> None:
    # 예를 들어 첫 요청이 실패하고 재검사가 성공했다면 두 값은 모두 0이다.
    # CheckSuccess 0은 가용성에 실패 한 건, AlarmFailure 0은 긴급 경보를 울리지 않는다는 뜻이다.
    failed_twice = False
    if not report["success"]:
        failed_twice = not report["retry"]["success"]
    entry = {
        "kind": "api_drill" if drill else "api_check",
        "Site": site,
        "scheduled_minute": minute,
        "CheckSuccess": int(report["success"]),
        "AlarmFailure": int(failed_twice),
        "DurationMs": report["duration_ms"],
        "report": report,  # 실패 단계와 DNS 진단 결과는 로그에서 상세히 확인한다.
    }
    metrics = [
        {"Name": "CheckSuccess", "Unit": "Count"},
        {"Name": "AlarmFailure", "Unit": "Count"},
        {"Name": "DurationMs", "Unit": "Milliseconds"},
    ]

    # API 접속이 가능해도 일부 권한 DNS가 조회를 거부할 수 있다.
    # API 장애와 중복으로 알리지 않고, 점검하지 않은 분에 가짜 정상 신호도 보내지 않는다.
    authority = report.get("dns", {}).get("authority", {})
    if authority and not failed_twice:
        entry["AuthorityFailure"] = int(any(result["status"] != "OK" for result in authority.values()))
        metrics.append({"Name": "AuthorityFailure", "Unit": "Count"})

    if not drill:
        # EMF에서 _aws는 어떤 필드를 지점별 지표로 만들지 알려 준다. 훈련은 로그만 남긴다.
        entry["_aws"] = {
            "Timestamp": minute * 60_000,  # 예약 시각을 분에서 밀리초로 변환
            "CloudWatchMetrics": [{
                "Namespace": NAMESPACE,
                "Dimensions": [["Site"]],
                "Metrics": metrics,
            }],
        }
    print(json.dumps(entry, ensure_ascii=False, allow_nan=False))
