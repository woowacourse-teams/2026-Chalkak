"""CloudWatch가 API 검사와 추가 진단 로그에서 서로 다른 지표를 읽도록 한다."""

import json

NAMESPACE = "Chalkak/ExternalApi"


def log_skipped_schedule(*, site, mode, request_id, scheduled_at: str, delay_seconds: float) -> None:
    # API를 호출하지 않았으므로 성공도 실패도 아니다. _aws와 검사 지표 없이 사유만 남긴다.
    _write_log({
        "kind": "schedule_skipped",
        "Site": site,
        "mode": mode,
        "request_id": request_id,
        "scheduled_at": scheduled_at,
        "reason": "EARLY_SCHEDULE" if delay_seconds < 0 else "LATE_SCHEDULE",
        "delay_seconds": delay_seconds,
    })


def log_check(site: str, minute: int, report: dict, *, request_id: str | None = None, drill: bool = False) -> None:
    # 가용성은 첫 요청으로만 계산한다. 재검사도 실패한 경우에만 장애 경보를 울린다.
    values = {
        "CheckSuccess": int(report["success"]),
        "AlarmFailure": int(failed_twice(report)),
        "DurationMs": report["duration_ms"],
    }
    _emit("api", site, minute, request_id, report, values, drill)


def failed_twice(report: dict) -> bool:
    return not report["success"] and not report["retry"]["success"]


def log_diagnostics(site: str, minute: int, report: dict, *, api_failed: bool,
                    request_id: str | None, drill: bool) -> None:
    # API 장애와 중복으로 알리지 않는다. 진단 결과가 없을 때도 정상 신호를 만들지 않는다.
    authority = report.get("dns", {}).get("authority", {})
    values = {}
    if authority and not api_failed:
        values["AuthorityFailure"] = int(any(result["status"] != "OK" for result in authority.values()))
    _emit("dns", site, minute, request_id, report, values, drill)


def _emit(kind, site, minute, request_id, report, values, drill):
    # 두 줄은 실행 ID로 연결한다. 지표는 기존처럼 검사 지점(Site)별로만 집계한다.
    entry = {
        "kind": f"{kind}_drill" if drill else f"{kind}_check",
        "Site": site,
        "scheduled_minute": minute,
        "request_id": request_id,
        "report": report,
        **values,
    }
    if values and not drill:
        # EMF의 _aws에는 이 줄에서 수집할 지표만 넣는다. DNS 로그에서 API를 또 세지 않는다.
        entry["_aws"] = {
            "Timestamp": minute * 60_000,
            "CloudWatchMetrics": [{
                "Namespace": NAMESPACE,
                "Dimensions": [["Site"]],
                "Metrics": [
                    {"Name": name, "Unit": "Milliseconds" if name == "DurationMs" else "Count"}
                    for name in values
                ],
            }],
        }
    _write_log(entry)


def _write_log(entry: dict) -> None:
    # 강제 종료되면 마지막에 버퍼를 비울 기회가 없다. 로그 한 줄을 쓸 때마다 바로 내보낸다.
    print(json.dumps(entry, ensure_ascii=False, allow_nan=False), flush=True)
