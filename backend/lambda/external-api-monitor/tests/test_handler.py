"""검사 Lambda의 요청 순서와 CloudWatch로 나가는 표본을 실제 네트워크 없이 검증한다."""

import io
import json
import os
import unittest
from contextlib import redirect_stdout
from datetime import datetime, timedelta, timezone
from unittest.mock import Mock, call, patch

import handler
from api_checker import CheckResult

HOST = "api.example.com"
CONFIG = dict(SITE="seoul", HOST=HOST, MODE="LIVE", ORIGIN_IP="192.0.2.1",
              AUTHORITIES="192.0.2.2,192.0.2.3", EXPECTED_IPS="")
OK = CheckResult("2026-12-29T01:00:00Z", 42, 200, None, None)
FAILED = CheckResult(OK.checked_at, 5000, None, "TIMEOUT", "TCP")


class HandlerTest(unittest.TestCase):
    def setUp(self):
        self.enterContext(patch.dict(os.environ, CONFIG))
        self.enterContext(patch("handler._last_minute", None))
        self.clock = self.enterContext(patch("handler.datetime", wraps=datetime))
        self.request = self.enterContext(patch("api_checker.check_api", return_value=OK))
        self.wait = self.enterContext(patch("api_checker.sleep"))
        self.dns = self.enterContext(patch("dns_checker.compare_dns", return_value={}))

    def tick(self, minute, delay=10):
        scheduled = datetime(2026, 12, 29, 1, minute, tzinfo=timezone.utc)
        self.clock.now.return_value = scheduled + timedelta(seconds=delay)
        output = io.StringIO()
        with redirect_stdout(output):
            result = handler.lambda_handler({"scheduled_at": scheduled.isoformat()}, None)
        if result != "CHECKED":
            self.assertEqual(output.getvalue(), "")
            return result
        # 한 실행에서 재검사와 DNS 비교까지 하더라도 JSON은 한 줄이어야 한다.
        return json.loads(output.getvalue())

    def test_success_checks_both_authorities_without_retry_or_public_dns(self):
        entry = self.tick(1)
        self.assertEqual((entry["CheckSuccess"], entry["AlarmFailure"]), (1, 0))
        self.assertEqual(entry["Site"], "seoul")
        self.request.assert_called_once_with(HOST)
        self.wait.assert_not_called()
        self.dns.assert_called_once_with(HOST, ("192.0.2.2", "192.0.2.3"), (), include_public=False)

    def test_retry_success_is_a_failed_sample_without_an_alarm(self):
        self.request.side_effect = [FAILED, OK]
        entry = self.tick(1)
        self.assertEqual((entry["CheckSuccess"], entry["AlarmFailure"]), (0, 0))
        self.wait.assert_called_once_with(5)

    def test_each_failed_minute_retries_once_and_emits_one_alarm_signal(self):
        self.request.return_value = FAILED
        for minute in (1, 2, 3):
            entry = self.tick(minute)
            self.assertEqual((entry["CheckSuccess"], entry["AlarmFailure"]), (0, 1))
        self.assertEqual(self.request.call_count, 6)
        self.assertEqual(self.wait.call_args_list, [call(5)] * 3)

    def test_same_domain_retry_precedes_ip_and_dns_diagnostics(self):
        failure = CheckResult(OK.checked_at, 10, None, "DNS", "DNS")
        self.request.side_effect = [failure, failure, OK]
        self.dns.return_value = {"authority": {"192.0.2.2": {"status": "REFUSED"}}}
        order = Mock()
        order.attach_mock(self.request, "request")
        order.attach_mock(self.wait, "wait")
        order.attach_mock(self.dns, "compare")
        entry = self.tick(1)
        self.assertEqual(order.mock_calls, [
            call.request(HOST), call.wait(5), call.request(HOST),
            call.request(HOST, origin_ip="192.0.2.1"),
            call.compare(HOST, ("192.0.2.2", "192.0.2.3"), (), include_public=True),
        ])
        self.assertTrue(entry["report"]["origin"]["success"])
        self.assertEqual(entry["AlarmFailure"], 1)
        self.assertNotIn("AuthorityFailure", entry)

    def test_dns_diagnostic_exception_preserves_failed_sample_and_alarm(self):
        failure = CheckResult(OK.checked_at, 10, None, "DNS", "DNS")
        self.request.side_effect = [failure, failure, OK]
        self.dns.side_effect = RuntimeError("diagnostic failed")
        entry = self.tick(1)
        self.assertEqual((entry["CheckSuccess"], entry["AlarmFailure"]), (0, 1))
        self.assertEqual(entry["report"]["retry"]["failed_stage"], "DNS")
        self.assertTrue(entry["report"]["origin"]["success"])
        self.assertEqual(entry["report"]["diagnostic_error"], "RuntimeError")
        self.assertIn("_aws", entry)

    def test_periodic_diagnostic_exception_does_not_invent_a_dns_result(self):
        self.dns.side_effect = EOFError()
        entry = self.tick(5)
        self.assertEqual((entry["CheckSuccess"], entry["AlarmFailure"]), (1, 0))
        self.assertEqual(entry["report"]["diagnostic_error"], "EOFError")
        self.assertNotIn("AuthorityFailure", entry)

    def test_dns_warning_preserves_api_success_and_can_clear_next_minute(self):
        self.dns.return_value = {"authority": {"192.0.2.2": {"status": "REFUSED"}}}
        entry = self.tick(5)
        self.assertEqual(entry["AuthorityFailure"], 1)
        self.assertEqual((entry["CheckSuccess"], entry["AlarmFailure"]), (1, 0))
        self.dns.return_value = {"authority": {"192.0.2.2": {"status": "OK"}}}
        self.assertEqual(self.tick(6)["AuthorityFailure"], 0)

    def test_repeated_reservation_in_same_environment_and_late_runs_do_not_add_samples(self):
        self.tick(1)
        self.assertEqual(self.tick(1), "DUPLICATE")
        self.assertEqual(self.tick(2, delay=60), "STALE")
        self.assertEqual(self.tick(3, delay=-1), "STALE")
        self.request.assert_called_once_with(HOST)

    def test_drill_only_writes_logs(self):
        with patch.dict(os.environ, MODE="DRILL"):
            self.assertNotIn("_aws", self.tick(1))
