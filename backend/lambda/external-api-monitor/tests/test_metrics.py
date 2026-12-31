"""AWS에 로그를 보내지 않고 검사 로그와 대시보드가 같은 지표를 쓰는지 확인한다."""

import io
import json
import re
import unittest
from contextlib import redirect_stdout
from pathlib import Path

from api_checker import CheckResult
from metrics import NAMESPACE, log_check

NOW = 30_000_000  # 테스트 기준 시각을 분으로 표시
TEMPLATE = Path(__file__).resolve().parents[1] / "monitoring.yaml"
OK = CheckResult("2026-12-29T01:00:00Z", 40, 200, None, None)
FAILED = CheckResult(OK.checked_at, 5000, None, "TIMEOUT", "TCP")


def log_event(site, minute, report, *, drill=False):
    output = io.StringIO()
    with redirect_stdout(output):
        log_check(site, minute, report, drill=drill)
    return output.getvalue().strip()


class MetricsTest(unittest.TestCase):
    def test_retry_success_does_not_replace_failure_or_double_the_sample_count(self):
        report = {**FAILED.to_dict(), "retry": OK.to_dict()}

        entry = json.loads(log_event("seoul", NOW, report))
        self.assertEqual(entry["CheckSuccess"], 0)
        self.assertEqual(entry["AlarmFailure"], 0)
        self.assertEqual(entry["DurationMs"], 5000)
        self.assertEqual(entry["report"]["failed_stage"], "TCP")
        self.assertTrue(entry["report"]["retry"]["success"])
        self.assertEqual(entry["_aws"]["Timestamp"], NOW * 60_000)
        metrics = entry["_aws"]["CloudWatchMetrics"][0]
        self.assertEqual(metrics["Dimensions"], [["Site"]])
        self.assertEqual([item["Name"] for item in metrics["Metrics"]], ["CheckSuccess", "AlarmFailure", "DurationMs"])
        self.assertNotIn("AuthorityFailure", entry)

    def test_drill_is_logged_without_production_metrics(self):
        entry = json.loads(log_event("seoul", NOW, OK.to_dict(), drill=True))
        self.assertEqual(entry["kind"], "api_drill")
        self.assertNotIn("_aws", entry)

    def test_api_and_dns_alarms_evaluate_one_failure_in_three_minutes_independently(self):
        template = TEMPLATE.read_text(encoding="utf-8")
        for name, metric in (("ApiFailure", "AlarmFailure"), ("AuthorityFailure", "AuthorityFailure")):
            with self.subTest(alarm=name):
                # 다른 경보의 설정으로 테스트가 통과하지 않도록 해당 리소스만 확인한다.
                section = template.split(f"\n  {name}:\n", 1)[1]
                alarm = re.split(r"\n  \w+:\n", section, maxsplit=1)[0]
                settings = {line.partition("#")[0].strip() for line in alarm.splitlines()}
                self.assertIn(f"MetricName: {metric}", settings)
                self.assertIn("Period: 60", settings)
                self.assertIn("EvaluationPeriods: 3", settings)
                self.assertIn("DatapointsToAlarm: 1", settings)
                self.assertIn("ComparisonOperator: GreaterThanOrEqualToThreshold", settings)
                self.assertIn("Threshold: 1", settings)
                self.assertIn("TreatMissingData: ignore", settings)

    def test_aggregate_uses_total_successes_and_observed_samples_from_the_same_site(self):
        # CloudFormation이 치환하는 이름만 예시 값으로 바꿔 대시보드 JSON을 읽는다.
        body = TEMPLATE.read_text(encoding="utf-8").split("DashboardBody: !Sub |", 1)[1]
        body = body.replace("${Site}", "seoul").replace("${AWS::Region}", "ap-northeast-2")
        dashboard, _ = json.JSONDecoder().raw_decode(body.lstrip())
        self.assertEqual(dashboard["start"], "-P30D")
        summary = next(widget["properties"] for widget in dashboard["widgets"]
                       if widget["properties"].get("view") == "singleValue")
        entry = json.loads(log_event("seoul", NOW, OK.to_dict()))
        self.assertEqual(entry["CheckSuccess"], 1)
        self.assertEqual(entry["_aws"]["CloudWatchMetrics"][0]["Namespace"], NAMESPACE)
        inputs = {}
        formulas = {}
        for row in summary["metrics"]:
            options = row[-1]
            if "expression" in options:
                formulas[options["id"]] = options["expression"]
            else:
                self.assertEqual(row[0], NAMESPACE)
                self.assertEqual(row[2:4], ["Site", entry["Site"]])
                inputs[options["id"]] = (row[1], options["stat"])
        self.assertEqual(inputs["checks"], ("CheckSuccess", "SampleCount"))
        self.assertEqual(inputs["successes"], ("CheckSuccess", "Sum"))
        self.assertEqual(inputs["elapsed"], ("DurationMs", "Sum"))
        # 일부 검사 결과가 없을 때도 각 5분 구간을 같은 비중으로 평균 내지 않는다.
        self.assertEqual(formulas["passed"], "TIME_SERIES(SUM(successes))")
        self.assertEqual(formulas["total"], "TIME_SERIES(SUM(checks))")
        self.assertEqual(formulas["rate"], "100 * passed / total")
        self.assertEqual(formulas["failed"], "IF(total > 0, total - passed)")
        self.assertEqual(formulas["budget"], "IF(total > 0, FLOOR(total / 1000) - failed)")

        # 관측률만 예정 횟수를 분모로 쓴다. 누락은 기존 5분 구간별 추정치를 그대로 쓴다.
        self.assertEqual(summary["period"], 300)
        self.assertFalse(summary["liveData"])
        self.assertIn("${MonitoringStartEpoch}", formulas["sinceStart"])
        self.assertEqual(formulas["gap"], "expected - filled")
        self.assertEqual(formulas["missing"], "TIME_SERIES(SUM(IF(gap > 0, gap, 0)))")
        self.assertEqual(formulas["planned"], "TIME_SERIES(SUM(expected))")
        self.assertEqual(formulas["coverage"], "IF(planned > 0, 100 * (planned - missing) / planned)")
