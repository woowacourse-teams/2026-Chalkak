"""실제 운영 DNS는 변경하지 않고, 응답 패킷만 만들어 당시 상황을 재현한다."""

import sys
import unittest
from unittest.mock import patch

import dns.exception
import dns.flags
import dns.message
import dns.rcode
import dns.rrset

from api_checker import CheckResult, inspect_api
from dns_checker import PUBLIC_RESOLVERS, compare_dns, query_a

HOST = "api.example.com"
AUTHORITIES = ("192.0.2.10", "192.0.2.11")
EXPECTED = ("192.0.2.1",)
OK = CheckResult("2026-12-29T00:00:00Z", 50, 200, None, None)
FAILED = CheckResult("2026-12-29T00:00:00Z", 10, None, "DNS", "DNS")


def answer(question, ip="192.0.2.1", *, authoritative=True):
    response = dns.message.make_response(question)
    if authoritative:
        response.flags |= dns.flags.AA
    if ip:
        response.answer.append(dns.rrset.from_text(HOST + ".", 60, "IN", "A", ip))
    # 네트워크에서 받은 것처럼 패킷을 읽어 DNS 응답의 이름별 인덱스도 생성한다.
    return dns.message.from_wire(response.to_wire()), False


class DnsCheckerTest(unittest.TestCase):
    def setUp(self):
        self.query = self.enterContext(patch("dns_checker.dns.query.udp_with_fallback"))

    def test_dns_failure_compares_four_servers_without_changing_primary_result(self):
        def lookup(question, server, timeout):
            response = dns.message.make_response(question)
            if server in PUBLIC_RESOLVERS:
                self.assertTrue(question.flags & dns.flags.RD)
                response.set_rcode(dns.rcode.SERVFAIL)
            else:
                self.assertFalse(question.flags & dns.flags.RD)
                response.set_rcode(dns.rcode.REFUSED)
            return response, False

        self.query.side_effect = lookup
        with patch("api_checker.check_api", side_effect=[FAILED, OK]) as probe:
            report = inspect_api(HOST, origin_ip=EXPECTED[0], authorities=AUTHORITIES)
        self.assertFalse(report["success"])
        self.assertTrue(report["origin"]["success"])
        probe.assert_called_with(HOST, origin_ip=EXPECTED[0])
        self.assertEqual(self.query.call_count, 4)
        self.assertEqual(report["dns"]["public"]["1.1.1.1"]["status"], "SERVFAIL")
        self.assertEqual(report["dns"]["authority"][AUTHORITIES[0]]["status"], "REFUSED")

    def test_authority_recovers_after_one_timeout_and_keeps_the_first_result(self):
        question = dns.message.make_query(HOST, "A")
        self.query.side_effect = [dns.exception.Timeout(), answer(question)]
        result = query_a(HOST, AUTHORITIES[0], authoritative=True, expected_ips=EXPECTED)
        self.assertEqual(result["status"], "OK")
        self.assertEqual(result["first_status"], "TIMEOUT")
        self.assertEqual(result["addresses"], list(EXPECTED))

    def test_public_resolver_timeout_is_not_retried(self):
        self.query.side_effect = TimeoutError()
        result = query_a(HOST, PUBLIC_RESOLVERS[0], authoritative=False, expected_ips=())
        self.assertEqual(result["status"], "TIMEOUT")
        self.query.assert_called_once()

    def test_scheduled_check_can_see_partial_failure_even_when_api_succeeds(self):
        def lookup(question, server, timeout):
            if server == AUTHORITIES[0]:
                raise TimeoutError()
            return answer(question)

        self.query.side_effect = lookup
        with patch("api_checker.check_api", return_value=OK):
            report = inspect_api(HOST, authorities=AUTHORITIES, check_dns=True)
        self.assertTrue(report["success"])
        self.assertNotIn("public", report["dns"])
        authorities = report["dns"]["authority"]
        servers = [call.args[1] for call in self.query.call_args_list]
        self.assertCountEqual(servers, [AUTHORITIES[0], AUTHORITIES[0], AUTHORITIES[1]])
        self.assertEqual(authorities[AUTHORITIES[0]]["status"], "TIMEOUT")
        self.assertEqual(authorities[AUTHORITIES[1]]["status"], "OK")

    def test_normal_check_does_not_send_extra_requests(self):
        with patch("api_checker.check_api", return_value=OK) as probe:
            report = inspect_api(HOST, origin_ip=EXPECTED[0], authorities=AUTHORITIES)
        self.assertNotIn("dns", report)
        self.query.assert_not_called()
        probe.assert_called_once_with(HOST)

    def test_missing_dns_package_does_not_erase_first_failure(self):
        with patch("api_checker.check_api", return_value=FAILED):
            with patch.dict(sys.modules, {"dns": None}):
                # dns_checker는 다시 읽고 외부 패키지 dns만 찾지 못하는 환경을 만든다.
                sys.modules.pop("dns_checker")
                report = inspect_api(HOST)
        self.assertEqual(report["failure"], "DNS")
        self.assertIn("diagnostic_error", report)

    def test_non_authoritative_empty_and_unexpected_replies_are_distinct(self):
        question = dns.message.make_query(HOST, "A")
        for reply, expected in [
            (answer(question, authoritative=False), "NOT_AUTHORITATIVE"),
            (answer(question, ip=None), "NO_A_RECORD"),
            (answer(question, ip="192.0.2.99"), "UNEXPECTED_IP"),
        ]:
            with self.subTest(expected=expected):
                self.query.return_value = reply
                actual = query_a(HOST, AUTHORITIES[0], authoritative=True, expected_ips=EXPECTED)
                self.assertEqual(actual["status"], expected)

    def test_one_unreachable_resolver_does_not_hide_other_results(self):
        def lookup(question, server, timeout):
            if server == PUBLIC_RESOLVERS[0]:
                raise OSError()
            return answer(question, authoritative=False)

        self.query.side_effect = lookup
        results = compare_dns(HOST, (), EXPECTED, include_public=True)
        self.assertEqual(results["public"][PUBLIC_RESOLVERS[0]]["status"], "QUERY_ERROR")
        self.assertEqual(results["public"][PUBLIC_RESOLVERS[1]]["addresses"], list(EXPECTED))

    def test_early_tcp_close_preserves_the_other_authority_answer(self):
        def lookup(question, server, timeout):
            if server == AUTHORITIES[0]:
                raise EOFError()
            return answer(question)

        self.query.side_effect = lookup
        results = compare_dns(HOST, AUTHORITIES, EXPECTED, include_public=False)["authority"]
        self.assertEqual(results[AUTHORITIES[0]]["status"], "QUERY_ERROR")
        self.assertEqual(results[AUTHORITIES[0]]["error"], "EOFError")
        self.assertEqual(results[AUTHORITIES[1]]["status"], "OK")
