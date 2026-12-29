import io
import json
import socket
import ssl
import unittest
from http.client import HTTPResponse
from unittest.mock import Mock, patch

import api_checker


class ApiCheckerTest(unittest.TestCase):
    def setUp(self):
        # 실제 네트워크만 대체하고 HTTP 상태와 본문은 표준 라이브러리가 읽게 한다.
        self.resolve = self.enterContext(patch("api_checker.socket.getaddrinfo"))
        self.address = (socket.AF_INET, socket.SOCK_STREAM, 6, "", ("192.0.2.1", 443))
        self.resolve.return_value = [self.address]
        self.tcp = self.enterContext(patch("api_checker.socket.socket")).return_value
        self.tcp.__enter__.return_value = self.tcp
        self.tls = self.enterContext(patch("api_checker.ssl.create_default_context")).return_value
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
        self.connect.assert_called_once_with("example.com", context=self.tls)
        self.tcp.connect.assert_called_once_with(("192.0.2.1", 443))
        self.tls.wrap_socket.assert_called_once_with(self.tcp, server_hostname="example.com")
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

    def test_dns_failure_stops_before_connect(self):
        self.resolve.side_effect = socket.gaierror()
        result = api_checker.check_api("example.com")
        self.assertEqual(result.failure, "DNS")
        self.assertIsNone(result.http_status)
        self.tcp.connect.assert_not_called()

    def test_tcp_refusal_stops_before_tls(self):
        self.tcp.connect.side_effect = ConnectionRefusedError()
        result = api_checker.check_api("example.com")
        self.assertEqual(result.failure, "TCP")
        self.tcp.close.assert_called_once()
        self.tls.wrap_socket.assert_not_called()

    def test_next_address_can_succeed_if_first_connection_fails(self):
        first = (socket.AF_INET, socket.SOCK_STREAM, 6, "", ("192.0.2.2", 443))
        self.resolve.return_value = [first, self.address]
        self.tcp.connect.side_effect = [ConnectionRefusedError(), None]
        self.assertTrue(self.respond(json.dumps(self.data).encode()).success)
        self.assertEqual(self.tcp.connect.call_count, 2)

    def test_invalid_certificate_stops_before_sending_request(self):
        self.tls.wrap_socket.side_effect = ssl.SSLCertVerificationError()
        self.assertEqual(api_checker.check_api("example.com").failure, "TLS")
        self.connection.request.assert_not_called()

    def test_origin_check_preserves_sni_and_http_host(self):
        self.connection.getresponse.return_value.__enter__.return_value.status = 500
        result = api_checker.check_api("example.com", origin_ip="192.0.2.1")
        self.resolve.assert_called_once_with(
            "192.0.2.1", 443, type=socket.SOCK_STREAM, flags=socket.AI_NUMERICHOST
        )
        self.tls.wrap_socket.assert_called_once_with(self.tcp, server_hostname="example.com")
        self.connect.assert_called_once_with("example.com", context=self.tls)
        self.assertEqual(result.http_status, 500)

    def test_timeout_reports_the_step_that_waited(self):
        self.tls.wrap_socket.side_effect = TimeoutError()
        result = api_checker.check_api("example.com")
        self.assertEqual((result.failure, result.failed_stage), ("TIMEOUT", "TLS"))
        self.assertIsNone(result.http_status)

    def test_http_disconnect_is_not_a_dns_error(self):
        self.connection.getresponse.side_effect = ConnectionResetError()
        self.assertEqual(api_checker.check_api("example.com").failure, "HTTP")

    def test_time_spent_looking_up_address_reduces_tcp_budget(self):
        with patch("api_checker.monotonic") as clock:
            clock.return_value = 0

            def slow_lookup(*args, **kwargs):
                clock.return_value = 4
                return [self.address]

            self.resolve.side_effect = slow_lookup
            self.respond(json.dumps(self.data).encode())
            self.tcp.settimeout.assert_called_with(1)

    def test_five_seconds_is_inclusive_even_when_rounding_hides_overrun(self):
        for seconds, success in [(5, True), (5.0001, False)]:
            with self.subTest(seconds=seconds), patch("api_checker.monotonic") as clock:
                clock.return_value = 0
                # 마지막 바이트를 받았을 때까지의 시간을 바꿔서 경계값을 검사한다.
                def read_body(_):
                    clock.return_value = seconds
                    return json.dumps(self.data).encode()

                response = self.connection.getresponse.return_value.__enter__.return_value
                response.status = 200
                response.length = 0
                response.read.side_effect = read_body
                result = api_checker.check_api("example.com")
                self.assertEqual(result.success, success)
                self.assertEqual(result.duration_ms, 5000)
                if not success:
                    self.assertEqual(result.failure, "TIMEOUT")
