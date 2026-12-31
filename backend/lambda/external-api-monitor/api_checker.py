"""외부에서 앱 버전 API를 한 번 검사한다. 실행 예시: python3 api_checker.py api.example.com"""

import argparse
import json
import socket
import ssl
from dataclasses import asdict, dataclass
from datetime import datetime, timezone
from http.client import HTTPException, HTTPSConnection
from ipaddress import ip_address
from time import monotonic, sleep

PATH = "/api/v1/app-version?platform=IOS"
TIMEOUT_SECONDS = 5
RETRY_DELAY_SECONDS = 5
MAX_BODY_BYTES = 16 * 1024


@dataclass(frozen=True)
class CheckResult:
    checked_at: str
    duration_ms: int
    http_status: int | None  # 응답 전 연결이 끊기면 HTTP 상태 코드가 없다.
    failure: str | None
    failed_stage: str | None  # 예: TIMEOUT만으로는 어느 단계에서 기다렸는지 알 수 없다.

    def to_dict(self) -> dict:
        # dataclass의 필드에 계산된 성공 여부도 함께 넣어 출력한다.
        return {"success": self.success, **asdict(self)}

    @property
    def success(self) -> bool:
        return self.failure is None


def valid_app_version(body: bytes) -> bool:
    """HTTP 200이어도 오류 페이지나 다른 플랫폼의 응답이면 실패로 본다."""
    # 검사 조건을 바꿀 때는 서버의 AppVersionResponse와 AppVersionControllerTest를 함께 확인한다.
    # 서버와 검사기가 기대하는 필드가 다르면 HTTP 200을 받아도 RESPONSE 오류로 기록된다.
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


def remaining(deadline: float) -> float:
    """단계가 바뀔 때마다 5초를 새로 주면 한 번의 검사가 너무 길어진다."""
    seconds = deadline - monotonic()
    if seconds <= 0:
        raise TimeoutError
    return seconds


def connect_tcp(addresses: list, deadline: float) -> socket.socket:
    """IPv6 등 첫 번째 주소가 연결되지 않으면 남은 시간 안에 다음 주소를 시도한다."""
    last_error = OSError("연결 가능한 주소가 없습니다.")
    for family, kind, protocol, _, address in addresses:
        try:
            client = socket.socket(family, kind, protocol)
        except OSError as error:
            last_error = error
            continue
        try:
            client.settimeout(remaining(deadline))
            client.connect(address)
            return client
        except OSError as error:
            client.close()
            last_error = error
    raise last_error


def check_api(host: str, *, origin_ip: str | None = None) -> CheckResult:
    """일반 검사와 IP 지정 검사는 같은 도메인, 경로, 인증서 검증을 사용한다."""
    checked_at = datetime.now(timezone.utc).isoformat()
    start = monotonic()
    deadline = start + TIMEOUT_SECONDS
    status = None
    failure = None
    context = ssl.create_default_context()
    connection = HTTPSConnection(host, context=context)
    try:
        # ① DNS. 평소에는 사용자처럼 시스템에 도메인을 묻는다.
        # 비교할 때만 미리 확인한 IP를 쓰고, 숫자 주소를 DNS로 다시 조회하지 않는다.
        stage = "DNS"
        target = host if origin_ip is None else str(ip_address(origin_ip))
        flags = 0 if origin_ip is None else socket.AI_NUMERICHOST
        addresses = socket.getaddrinfo(target, 443, type=socket.SOCK_STREAM, flags=flags)
        if not addresses:
            raise socket.gaierror("주소 조회 결과가 없습니다.")

        remaining(deadline)

        # ② TCP. 위에서 찾은 주소의 HTTPS 포트에 실제 연결을 시도한다.
        stage = "TCP"
        with connect_tcp(addresses, deadline) as tcp:
            # ③ TLS. IP를 지정해도 원래 도메인으로 SNI를 보내고 인증서를 검증한다.
            stage = "TLS"
            tcp.settimeout(remaining(deadline))
            connection.sock = context.wrap_socket(tcp, server_hostname=host)

        # ④ HTTP. 연결한 소켓을 그대로 써야 별도의 DNS 조회가 발생하지 않는다.
        stage = "HTTP"
        connection.sock.settimeout(remaining(deadline))
        connection.request("GET", PATH, headers={"Accept": "application/json"})
        connection.sock.settimeout(remaining(deadline))
        with connection.getresponse() as response:
            status = response.status
            if status != 200:
                failure = "HTTP"
            else:
                # 응답이 너무 크거나 전송 중 잘렸다면 정상 JSON처럼 보여도 실패다.
                body = response.read(MAX_BODY_BYTES + 1)
                if monotonic() > deadline:
                    raise TimeoutError
                stage = "RESPONSE"
                if response.length or len(body) > MAX_BODY_BYTES or not valid_app_version(body):
                    failure = "RESPONSE"
    except TimeoutError:
        failure = "TIMEOUT"
    except (OSError, HTTPException):
        # DNS, TCP, TLS 오류가 모두 OSError일 수 있어 실행 중인 단계를 함께 남긴다.
        failure = stage
    finally:
        connection.close()

    elapsed = monotonic() - start
    if elapsed > TIMEOUT_SECONDS:
        failure = "TIMEOUT"
    return CheckResult(checked_at, round(elapsed * 1000), status, failure, stage if failure else None)


def check_with_retry(host: str, *, retry_on_failure: bool = True) -> dict:
    """첫 요청과 필요한 재검사만 마친다. 여기까지 끝나면 가용성과 경보 값이 정해진다."""
    report = check_api(host).to_dict()
    if retry_on_failure and not report["success"]:
        sleep(RETRY_DELAY_SECONDS)
        report["retry"] = check_api(host).to_dict()
    return report


def inspect_api(
    host: str,
    *,
    origin_ip: str | None = None,
    authorities: tuple[str, ...] = (),
    expected_ips: tuple[str, ...] = (),
    check_dns: bool = False,
    retry_on_failure: bool = False,
) -> dict:
    """터미널에서 직접 실행할 때는 기존처럼 검사와 진단을 한 결과로 보여 준다."""
    report = check_with_retry(host, retry_on_failure=retry_on_failure)
    dns_failed = report["failed_stage"] == "DNS"
    if dns_failed or check_dns:
        report.update(diagnose(host, dns_failed=dns_failed, origin_ip=origin_ip,
                               authorities=authorities, expected_ips=expected_ips))
    return report


def diagnose(host: str, *, dns_failed: bool, origin_ip: str | None,
             authorities: tuple[str, ...], expected_ips: tuple[str, ...]) -> dict:
    """접속 결과와 별개로 원인을 조사한다. 이 결과는 가용성 표본에 포함하지 않는다."""
    report = {}
    try:
        # curl --resolve처럼 접속 IP만 바꾸고 원래 도메인으로 인증서를 검증한다.
        if dns_failed and origin_ip:
            report["origin"] = check_api(host, origin_ip=origin_ip).to_dict()

        from dns_checker import compare_dns

        # IP 직접 요청에 걸린 시간과 권한 DNS 조회 시간을 구분한다.
        report["dns_started_at"] = datetime.now(timezone.utc).isoformat()
        report["dns"] = compare_dns(host, authorities, expected_ips, include_public=dns_failed)
    except Exception as error:
        # 진단 불가를 DNS 정상이나 장애로 단정하지 않는다. 예외 원문 대신 종류만 기록한다.
        report["diagnostic_error"] = type(error).__name__
        if isinstance(error, ModuleNotFoundError) and error.name == "dns":
            report["diagnostic_error"] = "dnspython 미설치. requirements.txt를 설치하세요."
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="찰칵 앱 버전 API를 한 번 검사합니다.")
    parser.add_argument("host", help="https://와 경로를 제외한 도메인 이름")
    parser.add_argument("--origin-ip", type=ip_address, help="DNS 실패 시 비교할 원본 서버 IP")
    parser.add_argument("--authority", action="append", type=ip_address, default=[], help="권한 DNS 서버 IP (반복 가능)")
    parser.add_argument("--expected-ip", action="append", type=ip_address, default=[], help="정상 A 레코드 IP (반복 가능)")
    parser.add_argument("--check-dns", action="store_true", help="API가 성공해도 권한 DNS를 별도 검사")
    args = parser.parse_args()
    if args.check_dns and not args.authority:
        parser.error("--check-dns 사용 시 --authority로 권한 DNS 서버 IP를 지정하세요.")
    result = inspect_api(
        args.host,
        origin_ip=str(args.origin_ip) if args.origin_ip else None,
        authorities=tuple(map(str, args.authority)),
        expected_ips=tuple(map(str, args.expected_ip)),
        check_dns=args.check_dns,
    )
    print(json.dumps(result))
    raise SystemExit(0 if result["success"] else 1)
