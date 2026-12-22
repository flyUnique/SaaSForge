import json
import threading
from http.client import HTTPConnection
from typing import Any

import pytest

from saasforge_external_automation.api.contracts import ManagedInvocationEnvelope
from saasforge_external_automation.api.http_server import (
    MAX_BODY_BYTES,
    _safe_request_path,
    create_server,
)
def test_safe_request_path_redacts_unmatched_path_and_query_parameters() -> None:
    assert _safe_request_path("/not-execute?token=must-not-appear") == "unmatched"


@pytest.fixture
def running_server():
    handler = _FakeHandler()
    server = create_server(handler, "127.0.0.1", 0)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        yield server, handler
    finally:
        server.shutdown()
        server.server_close()
        thread.join(timeout=5)


@pytest.mark.parametrize("path", ["/invoke", "/event-invoke"])
def test_vendor_event_paths_use_the_same_envelope(running_server, path: str) -> None:
    server, handler = running_server

    status, payload, _ = _request(server, "POST", path, _envelope_json())

    assert status == 200
    assert payload == {"ok": True, "runtimeRequestId": None}
    assert handler.seen_envelopes[-1].invocation_code == "inv-00000000000001"


def test_event_invoke_extracts_tencent_scf_wrapped_body(running_server) -> None:
    server, handler = running_server
    vendor_event = {
        "body": _envelope_json().decode("utf-8"),
        "headers": {
            "accept": "*/*",
            "x-scf-request-id": "scf-event-request-1",
        },
        "httpMethod": "POST",
        "path": "/",
        "queryString": {},
    }

    status, payload, _ = _request(
        server,
        "POST",
        "/event-invoke",
        json.dumps(vendor_event, separators=(",", ":")).encode("utf-8"),
    )

    assert status == 200
    assert payload == {"ok": True, "runtimeRequestId": "scf-event-request-1"}
    assert handler.seen_envelopes[-1].invocation_code == "inv-00000000000001"
    assert handler.runtime_request_ids == ["scf-event-request-1"]


def test_event_invoke_rejects_malformed_vendor_body(running_server) -> None:
    server, handler = running_server

    status, payload, _ = _request(
        server,
        "POST",
        "/event-invoke",
        b'{"body":true,"headers":{"x-scf-request-id":"scf-event-request-1"}}',
    )

    assert status == 400
    assert payload == {"code": "BAD_REQUEST", "message": "request is malformed"}
    assert handler.envelope_count == 0


@pytest.mark.parametrize("path", ["/initialize", "/init"])
def test_initialization_paths_do_not_execute_operation(running_server, path: str) -> None:
    server, handler = running_server

    status, payload, _ = _request(server, "POST", path, b"")

    assert status == 200
    assert payload == {"ok": True}
    assert handler.initialize_count == 1
    assert handler.envelope_count == 0


def test_unknown_path_returns_json_404(running_server) -> None:
    server, handler = running_server

    status, payload, headers = _request(server, "POST", "/unknown?token=must-not-appear", b"{}")

    assert status == 404
    assert headers["content-type"] == "application/json"
    assert payload == {"code": "NOT_FOUND", "message": "request path is not supported"}
    assert handler.envelope_count == 0


def test_execute_path_is_not_supported(running_server) -> None:
    server, handler = running_server

    status, payload, headers = _request(server, "POST", "/execute", b"{}")

    assert status == 404
    assert headers["content-type"] == "application/json"
    assert payload == {"code": "NOT_FOUND", "message": "request path is not supported"}
    assert handler.envelope_count == 0


@pytest.mark.parametrize("method", ["GET", "OPTIONS"])
def test_unsupported_method_returns_json_405(running_server, method: str) -> None:
    server, handler = running_server

    status, payload, headers = _request(server, method, "/invoke", b"")

    assert status == 405
    assert headers["content-type"] == "application/json"
    assert payload == {"code": "METHOD_NOT_ALLOWED", "message": "request method is not supported"}
    assert handler.envelope_count == 0


def test_body_larger_than_256_kib_is_rejected_before_parsing(running_server) -> None:
    server, handler = running_server

    status, payload, _ = _request(server, "POST", "/invoke", b"{" + b" " * MAX_BODY_BYTES + b"}")

    assert status == 413
    assert payload == {"code": "PAYLOAD_TOO_LARGE", "message": "request payload is too large"}
    assert handler.envelope_count == 0


@pytest.mark.parametrize(
    ("header_name", "header_value"),
    [
        ("x-fc-request-id", "fc-request-1"),
        ("x-scf-request-id", "scf-request-1"),
        ("x-cff-request-id", "cff-request-1"),
    ],
)
def test_runtime_request_id_is_normalized_from_vendor_headers(
    running_server,
    header_name: str,
    header_value: str,
) -> None:
    server, handler = running_server

    status, payload, _ = _request(
        server,
        "POST",
        "/invoke",
        _envelope_json(),
        headers={
            header_name: header_value,
            "x-arbitrary-secret-header": "must-not-be-copied",
        },
    )

    assert status == 200
    assert payload == {"ok": True, "runtimeRequestId": header_value}
    assert handler.runtime_request_ids == [header_value]


def _request(server, method: str, path: str, body: bytes, headers: dict[str, str] | None = None):
    host, port = server.server_address
    connection = HTTPConnection(host, port, timeout=5)
    request_headers = {"Content-Type": "application/json"}
    if headers:
        request_headers.update(headers)
    connection.request(method, path, body=body, headers=request_headers)
    response = connection.getresponse()
    response_body = response.read()
    response_headers = {key.lower(): value for key, value in response.getheaders()}
    connection.close()
    payload = json.loads(response_body.decode("utf-8")) if response_body else None
    return response.status, payload, response_headers


def _envelope_json() -> bytes:
    return json.dumps({
        "schemaVersion": "v1",
        "functionCode": "external.site-operation",
        "invocationCode": "inv-00000000000001",
        "invocationMode": "SYNC",
        "jobId": "1001",
        "issuedAt": "2026-07-24T15:00:00Z",
        "expiresAt": "2026-07-24T15:02:00Z",
        "input": {
            "job_id": "1001",
            "site_code": "mock",
            "operation_code": "account.verify",
            "operation_version": "v1",
            "operation_type": "VERIFY_ACCOUNT",
            "nonce": "12345678-1234-1234-1234-123456789012",
        },
    }, separators=(",", ":")).encode("utf-8")


class _FakeHandler:
    def __init__(self) -> None:
        self.envelope_count = 0
        self.initialize_count = 0
        self.seen_envelopes: list[ManagedInvocationEnvelope] = []
        self.runtime_request_ids: list[str | None] = []

    async def handle_envelope(
        self,
        body: bytes,
        headers: dict[str, str],
        runtime_request_id: str | None,
    ) -> tuple[int, dict[str, object]]:
        del headers
        self.envelope_count += 1
        self.seen_envelopes.append(ManagedInvocationEnvelope.model_validate_json(body))
        self.runtime_request_ids.append(runtime_request_id)
        return 200, {"ok": True, "runtimeRequestId": runtime_request_id}

    async def handle_initialize(self) -> tuple[int, dict[str, Any]]:
        self.initialize_count += 1
        return 200, {"ok": True}
