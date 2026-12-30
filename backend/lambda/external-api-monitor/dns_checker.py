"""DNS가 답하지 않은 경우와 답은 왔지만 주소가 다른 경우를 구분한다."""

from concurrent.futures import ThreadPoolExecutor

import dns.exception
import dns.flags
import dns.message
import dns.query
import dns.rcode

PUBLIC_RESOLVERS = ("1.1.1.1", "8.8.8.8")
DNS_TIMEOUT_SECONDS = 2


def query_a(host: str, server: str, *, authoritative: bool, expected_ips: tuple[str, ...]) -> dict:
    """권한 DNS가 시간 안에 답하지 않은 경우에만 같은 서버에 한 번 더 묻는다."""
    first = _query_a_once(host, server, authoritative, expected_ips)
    # 공용 DNS는 원인 비교용이다. REFUSED처럼 서버가 명확히 답한 경우도 재시도하지 않는다.
    if not authoritative or first["status"] != "TIMEOUT":
        return first

    # 응답 한 번이 유실됐을 수 있으므로 다음 정기 점검까지 기다리지 않고 바로 확인한다.
    # 경보는 최종 status로 판단하고, 첫 시간 초과는 로그에서 확인할 수 있게 남긴다.
    retry = _query_a_once(host, server, authoritative, expected_ips)
    return {**retry, "first_status": first["status"]}


def _query_a_once(host: str, server: str, authoritative: bool, expected_ips: tuple[str, ...]) -> dict:
    # 공용 DNS에는 대신 찾아 달라고 요청한다. 권한 DNS에는 직접 관리하는 답만 묻는다.
    flags = 0 if authoritative else dns.flags.RD
    question = dns.message.make_query(host, "A", flags=flags)
    try:
        answer, _ = dns.query.udp_with_fallback(question, server, timeout=DNS_TIMEOUT_SECONDS)
    except (dns.exception.Timeout, TimeoutError):
        return {"status": "TIMEOUT"}
    except (dns.exception.DNSException, OSError, EOFError) as error:
        # TCP로 다시 묻다가 연결이 끊겨도 이 서버의 오류만 남기고 다른 서버의 답은 살린다.
        return {"status": "QUERY_ERROR", "error": type(error).__name__}

    # REFUSED나 SERVFAIL도 서버가 보낸 응답이다. 무응답과 구별해 원문 코드를 보존한다.
    if answer.rcode() != dns.rcode.NOERROR:
        return {"status": dns.rcode.to_text(answer.rcode())}
    if authoritative and not answer.flags & dns.flags.AA:
        return {"status": "NOT_AUTHORITATIVE"}

    # 다른 이름에 딸려 온 IP를 섞지 않고 질문한 도메인의 별칭(CNAME)을 따라간다.
    try:
        records = answer.resolve_chaining().answer
    except dns.exception.DNSException:
        return {"status": "INVALID_ANSWER"}
    if not records:
        return {"status": "NO_A_RECORD"}
    addresses = sorted(record.address for record in records)
    # 프록시를 거치면 공개 주소와 원본 서버 IP가 다를 수 있어 두 설정을 분리한다.
    if expected_ips and not set(addresses).issubset(expected_ips):
        return {"status": "UNEXPECTED_IP", "addresses": addresses}
    return {"status": "OK", "addresses": addresses}


def compare_dns(host: str, authorities: tuple[str, ...], expected_ips: tuple[str, ...],
                *, include_public: bool) -> dict:
    """장애 시 공용·권한 DNS를 대조한다. 평소 별도 점검에서는 권한 DNS만 확인한다."""
    servers = {"authority": authorities}
    if include_public:
        servers["public"] = PUBLIC_RESOLVERS

    # 한 서버의 무응답 때문에 나머지 서버 점검까지 순서대로 지연되지 않도록 한다.
    with ThreadPoolExecutor(max_workers=8) as pool:
        jobs = {}
        for role, group in servers.items():
            for server in group:
                jobs[role, server] = pool.submit(
                    query_a, host, server, authoritative=(role == "authority"), expected_ips=expected_ips
                )
        results = {role: {} for role in servers}
        for (role, server), job in jobs.items():
            results[role][server] = job.result()
    return results
