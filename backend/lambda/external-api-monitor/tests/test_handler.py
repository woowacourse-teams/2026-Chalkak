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
        self.output = io.StringIO()
        with redirect_stdout(self.output):
            result = handler.lambda_handler({"scheduled_at": scheduled.isoformat()}, Mock(aws_request_id="run-1"))
        if result == "STALE":
            return result
        if result == "DUPLICATE":
            self.assertEqual(self.output.getvalue(), "")
            return result
        self.assertEqual(result, "CHECKED")
        # API와 진단 기록을 함께 찾을 수 있어야 하고, 가용성 표본은 API에만 있어야 한다.
        api, self.diagnostic = map(json.loads, self.output.getvalue().splitlines())
        for key in ("Site", "scheduled_minute", "request_id"):
            self.assertEqual(api[key], self.diagnostic[key])
        self.assertEqual(api["request_id"], "run-1")
        self.assertNotIn("AuthorityFailure", api)
        for key in ("CheckSuccess", "AlarmFailure", "DurationMs"):
            self.assertNotIn(key, self.diagnostic)
        return api

    def test_api_result_is_already_printed_if_origin_or_dns_check_stops_execution(self):
        failure = CheckResult(OK.checked_at, 10, None, "DNS", "DNS")
        # 강제 종료처럼 일반 예외 처리로 복구할 수 없는 중단을 두 위치에서 재현한다.
        for minute, origin in enumerate((SystemExit(), OK), start=1):
            self.request.side_effect = [failure, failure, origin]
            self.dns.side_effect = SystemExit()
            with self.assertRaises(SystemExit):
                self.tick(minute)
            api = json.loads(self.output.getvalue())
            self.assertEqual((api["CheckSuccess"], api["AlarmFailure"]), (0, 1))
            self.assertIn("_aws", api)

    def test_success_checks_both_authorities_without_retry_or_public_dns(self):
        entry = self.tick(1)
        self.assertEqual((entry["CheckSuccess"], entry["AlarmFailure"]), (1, 0))
        self.assertEqual(entry["Site"], "seoul")
        self.request.assert_called_once_with(HOST)
        self.wait.assert_not_called()
        self.dns.assert_called_once_with(HOST, ("192.0.2.2", "192.0.2.3"), (), include_public=False)

    def test_real_log_times_are_separate_from_the_scheduled_metric_minute(self):
        self.dns.return_value = {"authority": {"192.0.2.2": {"status": "REFUSED"}}}
        before = datetime.now(timezone.utc)
        api = self.tick(1)
        dns = self.diagnostic
        times = [
            before,
            datetime.fromisoformat(api["emitted_at"]),
            datetime.fromisoformat(dns["report"]["dns_started_at"]),
            datetime.fromisoformat(dns["emitted_at"]),
            datetime.now(timezone.utc),
        ]
        self.assertEqual(times, sorted(times))
        for entry in (api, dns):
            self.assertEqual(entry["_aws"]["Timestamp"], api["scheduled_minute"] * 60_000)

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
        self.assertTrue(self.diagnostic["report"]["origin"]["success"])
        self.assertEqual(entry["AlarmFailure"], 1)
        self.assertEqual(self.diagnostic["AuthorityFailure"], 1)

    def test_dns_diagnostic_exception_preserves_failed_sample_and_alarm(self):
        failure = CheckResult(OK.checked_at, 10, None, "DNS", "DNS")
        self.request.side_effect = [failure, failure, OK]
        self.dns.side_effect = RuntimeError("diagnostic failed")
        entry = self.tick(1)
        self.assertEqual((entry["CheckSuccess"], entry["AlarmFailure"]), (0, 1))
        self.assertEqual(entry["report"]["retry"]["failed_stage"], "DNS")
        self.assertTrue(self.diagnostic["report"]["origin"]["success"])
        self.assertEqual(self.diagnostic["report"]["diagnostic_error"], "RuntimeError")
        self.assertIn("_aws", entry)

    def test_periodic_diagnostic_exception_does_not_invent_a_dns_result(self):
        self.dns.side_effect = EOFError()
        entry = self.tick(5)
        self.assertEqual((entry["CheckSuccess"], entry["AlarmFailure"]), (1, 0))
        self.assertEqual(self.diagnostic["report"]["diagnostic_error"], "EOFError")
        self.assertNotIn("AuthorityFailure", self.diagnostic)

    def test_dns_recovers_while_api_still_fails_with_cached_negative_answer(self):
        # 첫 분에는 기존 IP로 API가 열리고, 다음 분부터는 일반 조회만 계속 실패한다.
        failure = CheckResult(OK.checked_at, 10, None, "DNS", "DNS")
        # API 첫 요청과 재시도가 실패해도 IP를 직접 지정한 진단 요청은 성공한다.
        self.request.side_effect = [OK] + [failure, failure, OK] * 2
        self.dns.return_value = {"authority": {
            "192.0.2.2": {"status": "NXDOMAIN"}, "192.0.2.3": {"status": "NXDOMAIN"},
        }}
        entry = self.tick(5)
        self.assertEqual(self.diagnostic["AuthorityFailure"], 1)
        metrics = self.diagnostic["_aws"]["CloudWatchMetrics"][0]["Metrics"]
        self.assertEqual(metrics, [{"Name": "AuthorityFailure", "Unit": "Count"}])
        self.assertEqual((entry["CheckSuccess"], entry["AlarmFailure"]), (1, 0))
        self.assertEqual(self.tick(6)["AlarmFailure"], 1)
        self.assertEqual(self.diagnostic["AuthorityFailure"], 1)

        # 권한 서버가 모두 정상으로 돌아와도 API 장애 신호는 그대로 남아야 한다.
        self.dns.return_value = {"authority": {
            "192.0.2.2": {"status": "OK"}, "192.0.2.3": {"status": "OK"},
        }}
        self.assertEqual(self.tick(7)["AlarmFailure"], 1)
        self.assertEqual(self.diagnostic["AuthorityFailure"], 0)
        self.assertEqual(self.diagnostic["_aws"]["CloudWatchMetrics"][0]["Metrics"], metrics)

    def test_partial_success_does_not_clear_dns_alarm(self):
        self.dns.return_value = {"authority": {"192.0.2.2": {"status": "OK"}}}
        self.assertEqual(self.tick(1)["CheckSuccess"], 1)
        self.assertNotIn("AuthorityFailure", self.diagnostic)
        self.assertNotIn("_aws", self.diagnostic)
        self.assertIn("192.0.2.2", self.diagnostic["report"]["dns"]["authority"])

    def test_repeated_reservation_in_same_environment_does_not_add_samples(self):
        self.tick(1)
        self.assertEqual(self.tick(1), "DUPLICATE")
        self.request.assert_called_once_with(HOST)

    def test_skipped_schedule_logs_the_reason_without_measuring_availability(self):
        for delay, reason in [(-1, "EARLY_SCHEDULE"), (-0.001, "EARLY_SCHEDULE"), (60, "LATE_SCHEDULE")]:
            with self.subTest(delay=delay):
                self.assertEqual(self.tick(1, delay=delay), "STALE")
                entry = json.loads(self.output.getvalue())
                self.assertEqual(entry["kind"], "schedule_skipped")
                self.assertEqual(entry["reason"], reason)
                self.assertEqual(entry["delay_seconds"], delay)
                self.assertEqual(entry["scheduled_at"], "2026-12-29T01:01:00+00:00")
                self.assertEqual((entry["Site"], entry["mode"], entry["request_id"]), ("seoul", "LIVE", "run-1"))
                for key in ("_aws", "CheckSuccess", "AlarmFailure", "AuthorityFailure", "DurationMs"):
                    self.assertNotIn(key, entry)
        self.request.assert_not_called()
        self.wait.assert_not_called()
        self.dns.assert_not_called()

    def test_early_skip_does_not_block_a_valid_run_in_the_same_minute(self):
        self.assertEqual(self.tick(1, delay=-0.1), "STALE")
        self.assertEqual(self.tick(1, delay=0)["CheckSuccess"], 1)
        self.assertEqual(self.tick(2, delay=59.999)["CheckSuccess"], 1)
        self.assertEqual(self.request.call_count, 2)

    def test_drill_only_writes_logs(self):
        self.dns.return_value = {"authority": {"192.0.2.2": {"status": "REFUSED"}}}
        with patch.dict(os.environ, MODE="DRILL"):
            self.assertNotIn("_aws", self.tick(1))
            self.assertNotIn("_aws", self.diagnostic)
