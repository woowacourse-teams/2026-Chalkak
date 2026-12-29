import io
import json
import unittest
from http.client import HTTPResponse
from unittest.mock import Mock, patch

import api_checker


class ApiCheckerTest(unittest.TestCase):
    def setUp(self):
        # 실제 네트워크만 대체하고 HTTP 상태와 본문은 표준 라이브러리가 읽게 한다.
        self.connect = self.enterContext(patch("api_checker.HTTPSConnection"))
        self.connection = self.connect.return_value
        self.data = {"platform": "IOS", "minimumSupportedVersion": None, "storeUrl": None}

    def respond(self, body: bytes, status: int = 200, length: int | None = None):
        if length is None:
            length = len(body)
        header = f"HTTP/1.1 {status} Test\r\nContent-Length: {length}\r\n\r\n"
        socket = Mock()
        socket.makefile.return_value = io.BytesIO(header.encode() + body)
        response = HTTPResponse(socket)
        response.begin()
        self.connection.getresponse.return_value = response
        return api_checker.check_api("example.com")

    def test_checks_ios_over_https_and_accepts_unconfigured_version(self):
        result = self.respond(json.dumps(self.data).encode())
        self.assertTrue(result.success)
        self.assertEqual(result.http_status, 200)
        self.connect.assert_called_once_with("example.com", timeout=5)
        self.connection.request.assert_called_once_with(
            "GET", "/api/v1/app-version?platform=IOS", headers={"Accept": "application/json"}
        )
        self.connection.close.assert_called_once()

    def test_accepts_version_changes_and_new_fields(self):
        self.data.update(minimumSupportedVersion="7.2.0", storeUrl="https://example.com", new=True)
        self.assertTrue(self.respond(json.dumps(self.data).encode()).success)

    def test_distinguishes_bad_body_from_http_error(self):
        for body in (b"<html>", b"\xff", b"[]", b'{"platform":"IOS"}',
                     b" " * api_checker.MAX_BODY_BYTES + json.dumps(self.data).encode()):
            with self.subTest(size=len(body)):
                self.assertEqual(self.respond(body).failure, "RESPONSE")

    def test_rejects_wrong_platform_and_invalid_field_types(self):
        for override in ({"platform": "ANDROID"}, {"storeUrl": 3}, {"minimumSupportedVersion": []}):
            with self.subTest(override=override):
                body = json.dumps(self.data | override).encode()
                self.assertEqual(self.respond(body).failure, "RESPONSE")

    def test_rejects_truncated_response_even_when_json_parses(self):
        body = json.dumps(self.data).encode()
        self.assertEqual(self.respond(body, length=len(body) + 1).failure, "RESPONSE")

    def test_does_not_follow_redirect_or_accept_http_error(self):
        for status in (302, 404, 500):
            with self.subTest(status=status):
                result = self.respond(b"", status)
                self.assertEqual((result.http_status, result.failure), (status, "HTTP"))

    def test_transport_failures_have_no_http_status(self):
        for error, failure in [(TimeoutError(), "TIMEOUT"), (ConnectionError(), "NETWORK")]:
            with self.subTest(error=error):
                self.connection.request.side_effect = error
                result = api_checker.check_api("example.com")
                self.assertEqual((result.http_status, result.failure), (None, failure))
        self.assertEqual(self.connection.close.call_count, 2)

    def test_five_seconds_is_inclusive_even_when_rounding_hides_overrun(self):
        for seconds, success in [(5, True), (5.0001, False)]:
            with self.subTest(seconds=seconds), patch("api_checker.monotonic", side_effect=[0, seconds]):
                result = self.respond(json.dumps(self.data).encode())
                self.assertEqual(result.success, success)
                self.assertEqual(result.duration_ms, 5000)
                if not success:
                    self.assertEqual(result.failure, "TIMEOUT")
