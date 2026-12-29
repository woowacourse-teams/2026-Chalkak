"""네트워크와 5초 대기만 대체하고 실제 판정 코드로 장애 시나리오를 따라간다."""

import json
import unittest
from dataclasses import asdict
from unittest.mock import Mock, call, patch

from api_checker import CheckResult
from incident import IncidentState

HOST = "api.example.com"
OK = CheckResult("2026-12-29T01:00:00Z", 50, 200, None, None)
FAILED = CheckResult("2026-12-29T01:00:00Z", 100, 503, "HTTP", "HTTP")


class IncidentTest(unittest.TestCase):
    def setUp(self):
        self.state = IncidentState(["서울", "도쿄"])
        self.request = self.enterContext(patch("api_checker.check_api", return_value=OK))
        self.wait = self.enterContext(patch("api_checker.sleep"))

    def test_regular_success_needs_no_retry(self):
        result = self.state.check_site("서울", 1, HOST)
        self.request.assert_called_once_with(HOST)
        self.wait.assert_not_called()
        self.assertNotIn("retry", result)
        self.assertIsNone(result["event"])

    def test_retry_success_keeps_the_original_failure_without_opening_an_incident(self):
        self.request.side_effect = [FAILED, OK]
        result = self.state.check_site("서울", 1, HOST)
        self.assertFalse(result["success"])
        self.assertTrue(result["retry"]["success"])
        self.assertIsNone(result["event"])
        self.assertFalse(self.state.is_open)

    def test_same_domain_retry_precedes_ip_and_dns_diagnostics(self):
        dns_failure = CheckResult(FAILED.checked_at, 20, None, "DNS", "DNS")
        self.request.side_effect = [dns_failure, dns_failure, OK]
        order = Mock()
        order.attach_mock(self.request, "request")
        order.attach_mock(self.wait, "wait")
        with patch("dns_checker.compare_dns", return_value={}) as compare:
            order.attach_mock(compare, "compare")
            result = self.state.check_site("서울", 1, HOST, origin_ip="192.0.2.1")
        self.assertEqual(order.mock_calls, [
            call.request(HOST), call.wait(5), call.request(HOST),
            call.request(HOST, origin_ip="192.0.2.1"), call.compare(HOST, (), (), include_public=True),
        ])
        self.assertTrue(result["origin"]["success"])
        self.assertEqual(result["event"], "OPENED")

    def test_one_retry_and_one_alert_until_all_sites_recover(self):
        self.request.return_value = FAILED
        first = self.state.check_site("서울", 1, HOST)
        self.assertEqual(first["event"], "OPENED")
        self.assertIsNone(self.state.check_site("도쿄", 1, HOST)["event"])
        self.assertIsNone(self.state.check_site("서울", 2, HOST)["event"])
        self.wait.assert_called_once_with(5)
        self.assertEqual(self.request.call_count, 4)  # 정기 3회 + 재검사 1회

        # 다음 실행에서 상태를 다시 읽어도 같은 장애를 새로 알리지 않아야 한다.
        self.state = IncidentState(**json.loads(json.dumps(asdict(self.state))))
        self.request.return_value = OK
        for minute in (3, 4, 5, 6):
            self.assertIsNone(self.state.check_site("서울", minute, HOST)["event"])
            event = self.state.check_site("도쿄", minute, HOST)["event"]
            self.assertEqual(event, "RECOVERED" if minute == 5 else None)
        self.request.return_value = FAILED
        self.assertEqual(self.state.check_site("서울", 7, HOST)["event"], "OPENED")

    def test_duplicate_site_cannot_replace_a_missing_site(self):
        self.state.is_open = True
        for minute in (1, 2, 3):
            self.state.check_site("서울", minute, HOST)
            self.assertIsNone(self.state.check_site("서울", minute, HOST))
        self.assertEqual(self.request.call_count, 3)
        self.assertTrue(self.state.is_open)

    def test_failure_or_missing_minute_breaks_the_streak(self):
        for gap in ("한 지점 실패", "한 지점 누락", "한 분 전체 누락"):
            with self.subTest(gap=gap):
                state = IncidentState(["서울", "도쿄"], is_open=True)
                for minute in range(1, 7):
                    if minute == 3 and gap == "한 분 전체 누락":
                        continue
                    self.assertIsNone(state.record("서울", minute, OK.to_dict()))
                    if minute == 3 and gap == "한 지점 누락":
                        continue
                    result = FAILED if minute == 3 and gap == "한 지점 실패" else OK
                    event = state.record("도쿄", minute, result.to_dict())
                    self.assertEqual(event, "RECOVERED" if minute == 6 else None)

    def test_late_result_counts_in_its_own_minute_and_old_failures_cannot_reopen(self):
        self.state.is_open = True
        for minute in (1, 2, 3):
            self.state.record("서울", minute, OK.to_dict())
        for minute in (1, 3):
            self.assertIsNone(self.state.record("도쿄", minute, OK.to_dict()))
        self.assertEqual(self.state.record("도쿄", 2, OK.to_dict()), "RECOVERED")
        for minute in (0, 1, 3):
            duplicate = {**FAILED.to_dict(), "retry": FAILED.to_dict()}
            self.assertIsNone(self.state.record("도쿄", minute, duplicate))
        self.assertFalse(self.state.is_open)

    def test_partial_dns_problem_is_not_an_api_outage(self):
        with patch("dns_checker.compare_dns", return_value={"authority": {"192.0.2.1": {"status": "REFUSED"}}}):
            report = self.state.check_site("서울", 1, HOST, check_dns=True, authorities=("192.0.2.1",))
        self.assertTrue(report["success"])
        self.assertEqual(report["dns"]["authority"]["192.0.2.1"]["status"], "REFUSED")
        self.assertIsNone(report["event"])
        self.wait.assert_not_called()

    def test_invalid_sites_are_rejected_before_the_request(self):
        for sites in ([], ["서울", "서울"]):
            with self.assertRaises(ValueError):
                IncidentState(sites)
        with self.assertRaises(ValueError):
            self.state.check_site("미등록", 1, HOST)
        self.request.assert_not_called()


if __name__ == "__main__":
    unittest.main()
