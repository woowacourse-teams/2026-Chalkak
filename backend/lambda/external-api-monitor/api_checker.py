"""외부에서 앱 버전 API를 한 번 검사한다. 실행 예시: python3 api_checker.py api.example.com"""

import argparse
import json
from dataclasses import asdict, dataclass
from datetime import datetime, timezone
from http.client import HTTPException, HTTPSConnection
from time import monotonic

PATH = "/api/v1/app-version?platform=IOS"
TIMEOUT_SECONDS = 5
MAX_BODY_BYTES = 16 * 1024


@dataclass(frozen=True)
class CheckResult:
    checked_at: str
    duration_ms: int
    http_status: int | None  # 응답 전 연결이 끊기면 HTTP 상태 코드가 없다.
    failure: str | None

    @property
    def success(self) -> bool:
        return self.failure is None


def valid_app_version(body: bytes) -> bool:
    """HTTP 200이어도 오류 페이지나 다른 플랫폼의 응답이면 실패로 본다."""
    try:
        data = json.loads(body.decode("utf-8"))
    except (ValueError, RecursionError):
        return False

    if not isinstance(data, dict) or data.get("platform") != "IOS":
        return False

    # 버전 설정이 없는 날에는 두 키의 값이 null이다. 키 누락과 구분한다.
    for key in ("minimumSupportedVersion", "storeUrl"):
        if key not in data:
            return False
        if data[key] is not None and not isinstance(data[key], str):
            return False
    return True


def check_api(host: str) -> CheckResult:
    """호출 시각은 UTC로 남기고, 소요 시간은 시스템 시각 변경에 영향받지 않도록 잰다."""
    checked_at = datetime.now(timezone.utc).isoformat()
    start = monotonic()
    status = None
    failure = None

    # 매번 새 HTTPS 연결을 맺는다. 인증서 검증을 유지하고 다른 URL로 따라가지 않는다.
    connection = HTTPSConnection(host, timeout=TIMEOUT_SECONDS)
    try:
        connection.request("GET", PATH, headers={"Accept": "application/json"})
        with connection.getresponse() as response:
            status = response.status
            if status != 200:
                failure = "HTTP"
            else:
                # 잘못 연결된 서버가 큰 파일을 돌려줘도 본문 전체를 읽지 않는다.
                body = response.read(MAX_BODY_BYTES + 1)
                # 읽은 뒤에도 Content-Length가 남으면 JSON이 파싱돼도 불완전한 응답이다.
                if response.length or len(body) > MAX_BODY_BYTES or not valid_app_version(body):
                    failure = "RESPONSE"
    except TimeoutError:
        failure = "TIMEOUT"
    except (OSError, HTTPException):
        failure = "NETWORK"
    finally:
        connection.close()

    # 소켓의 대기 제한은 각 통신에 적용된다. 전체 시간이 길어진 응답도 성공에서 제외한다.
    elapsed = monotonic() - start
    if elapsed > TIMEOUT_SECONDS:
        failure = "TIMEOUT"
    return CheckResult(checked_at, round(elapsed * 1000), status, failure)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="찰칵 앱 버전 API를 한 번 검사합니다.")
    parser.add_argument("host", help="https://와 경로를 제외한 도메인 이름")
    result = check_api(parser.parse_args().host)
    print(json.dumps({"success": result.success, **asdict(result)}))
    raise SystemExit(0 if result.success else 1)
