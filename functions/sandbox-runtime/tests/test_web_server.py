from __future__ import annotations

import json
import pathlib
import urllib.request
from datetime import UTC, datetime, timedelta

from runtime_http_server import runtime_server


DIGEST_A = "sha256:" + "a" * 64
DIGEST_B = "sha256:" + "b" * 64
DIGEST_C = "sha256:" + "c" * 64
DIGEST_D = "sha256:" + "d" * 64
DIGEST_E = "sha256:" + "e" * 64


def test_health_endpoint_reports_runtime_metadata(tmp_path: pathlib.Path) -> None:
    with runtime_server(tmp_path) as base_url:
        response = get_json(base_url, "/healthz")

    assert response["ok"] is True
    assert response["service"] == "saasforge-sandbox-runtime"


def test_managed_function_invoke_endpoint_returns_managed_result_envelope(tmp_path: pathlib.Path) -> None:
    with runtime_server(tmp_path) as base_url:
        response = post_json(base_url, "/invoke", managed_invocation(operation_envelope("SANDBOX_CREATE")))

    assert response["schemaVersion"] == "v1"
    assert response["functionCode"] == "sandbox.runtime-operation"
    assert response["invocationCode"] == "inv-1"
    assert response["executionStatus"] == "COMPLETED"
    assert response["runtimeRequestId"] == "runtime-9001"
    assert response["output"]["status"] == "SUCCEEDED"
    assert response["output"]["result"]["logicalSandboxId"] == "7001"
    assert response["output"]["sessionUpdate"]["action"] == "REPLACE"


def test_raw_operation_endpoint_returns_sandbox_function_result(tmp_path: pathlib.Path) -> None:
    with runtime_server(tmp_path) as base_url:
        response = post_json(base_url, "/operations", operation_envelope("SANDBOX_CREATE"))

    assert response["schemaVersion"] == "sandbox-function-v1"
    assert response["operationId"] == "9001"
    assert response["status"] == "SUCCEEDED"
    assert response["result"]["reference"] == "cf-session-7001"


def test_raw_operation_endpoint_supports_shared_runtime_health_protocol(tmp_path: pathlib.Path) -> None:
    with runtime_server(tmp_path) as base_url:
        response = post_json(base_url, "/operations", {
            "schemaVersion": "sandbox-function-v1",
            "operation": "HEALTH",
            "tenantId": "10",
            "sourceAppId": "2",
            "routeBindingDigest": DIGEST_D,
            "providerScopeTag": "provider-scope-tag-7001",
        })

    assert response["ok"] is True
    assert response["protocolVersion"] == "sandbox-function-v1"
    assert response["executionBackend"] == "trusted-local"


def test_legacy_operation_type_command_is_not_accepted(tmp_path: pathlib.Path) -> None:
    with runtime_server(tmp_path) as base_url:
        response = post_json(base_url, '/operations', {'operationType': 'HEALTH'})

    assert response['status'] == 'FAILED'
    assert response['error']['code'] == 'SANDBOX_CONTRACT_INVALID'


def test_event_endpoint_preserves_provider_event_slot_idempotency(tmp_path: pathlib.Path) -> None:
    event = provider_event()
    with runtime_server(tmp_path) as base_url:
        first = post_json(base_url, "/events", event)
        retry = post_json(base_url, "/events", event)

    assert first["accepted"] is True
    assert retry == first


def get_json(base_url: str, path: str) -> dict[str, object]:
    with urllib.request.urlopen(base_url + path, timeout=5) as response:
        return json.loads(response.read().decode("utf-8"))


def post_json(base_url: str, path: str, body: dict[str, object]) -> dict[str, object]:
    request = urllib.request.Request(
        base_url + path,
        data=json.dumps(body).encode("utf-8"),
        headers={"Content-Type": "application/json", "Authorization": "Bearer test-control-token"},
        method="POST",
    )
    with urllib.request.urlopen(request, timeout=5) as response:
        return json.loads(response.read().decode("utf-8"))


def managed_invocation(command: dict[str, object]) -> dict[str, object]:
    return {
        "schemaVersion": "v1",
        "functionCode": "sandbox.runtime-operation",
        "invocationCode": "inv-1",
        "invocationMode": "SYNC",
        "jobId": "job-1",
        "tenantId": "10",
        "appId": "2",
        "issuedAt": now_iso(),
        "expiresAt": future_iso(),
        "input": command,
    }


def operation_envelope(operation: str) -> dict[str, object]:
    return {
        "schemaVersion": "sandbox-function-v1",
        "operation": operation,
        "operationId": "9001",
        "requestId": "sandbox-request-9001",
        "idempotencyKey": "raw-create-7001",
        "canonicalRequestDigest": DIGEST_A,
        "sandboxId": "7001",
        "tenantId": "10",
        "sourceAppId": "2",
        "profileDigest": DIGEST_B,
        "templateDigest": DIGEST_C,
        "routeBindingDigest": DIGEST_D,
        "providerScopeTag": "provider-scope-tag-7001",
        "leaseId": "lease-7001-9001",
        "fencingToken": "7",
        "issuedAt": now_iso(),
        "deadline": future_iso(),
        "payload": {"ttlSeconds": 600},
        "callbackCapability": {
            "capabilityId": "callback-9001",
            "capabilityNonceDigest": DIGEST_E,
            "expiresAt": future_iso(),
            "maxSequence": 100,
            "eventTypes": ["OPERATION_COMPLETED"],
        },
    }


def provider_event() -> dict[str, object]:
    return {
        "schemaVersion": "sandbox-function-v1",
        "providerEventId": "event-1",
        "canonicalEventDigest": DIGEST_A,
        "operationId": "9001",
        "operation": "SANDBOX_CREATE",
        "sandboxId": "7001",
        "tenantId": "10",
        "sourceAppId": "2",
        "providerBindingDigest": DIGEST_D,
        "capabilityNonceDigest": DIGEST_E,
        "sequence": 1,
        "fencingToken": "7",
        "eventType": "OPERATION_COMPLETED",
        "occurredAt": now_iso(),
        "payload": {"status": "RUNNING"},
    }


def now_iso() -> str:
    return datetime.now(UTC).replace(microsecond=0).isoformat().replace("+00:00", "Z")


def future_iso() -> str:
    return (datetime.now(UTC) + timedelta(hours=1)).replace(microsecond=0).isoformat().replace("+00:00", "Z")
