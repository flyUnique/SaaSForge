from runtime_fixtures_mock import mock_execution_service
import base64
import json
from datetime import UTC, datetime

import pytest

from saasforge_external_automation.api.contracts import (
    ManagedInvocationEnvelope,
    ManagedResultEnvelope,
    ManagedWriteback,
)
from saasforge_external_automation.api.request_handler import ExternalAutomationHandler


KEY = base64.b64encode(b"x" * 32).decode()
ISSUED_AT = "2026-07-24T15:00:00Z"
EXPIRES_AT = "2026-07-24T15:02:00Z"


def _managed_body(
    *,
    function_code: str = "external.site-operation",
    input_payload: dict[str, object],
    invocation_mode: str = "SYNC",
    writeback: dict[str, object] | None = None,
) -> bytes:
    payload: dict[str, object] = {
        "schemaVersion": "v1",
        "functionCode": function_code,
        "invocationCode": "inv-00000000000001",
        "invocationMode": invocation_mode,
        "jobId": "9007199254740993",
        "tenantId": "1",
        "appId": "1",
        "traceId": "trace-0001",
        "issuedAt": ISSUED_AT,
        "expiresAt": EXPIRES_AT,
        "input": input_payload,
    }
    if writeback is not None:
        payload["writeback"] = writeback
    return json.dumps(payload, separators=(",", ":")).encode()


@pytest.mark.asyncio
async def test_managed_demo_echo_returns_input_as_output() -> None:
    body = _managed_body(
        function_code="demo.echo",
        input_payload={"message": "hello"},
    )
    from saasforge_external_automation.application.function_handler_registry import ManagedFunctionHandlerRegistry
    from runtime_fixtures_demo import DemoEchoFunctionHandler
    handler = ExternalAutomationHandler(KEY, function_handlers=ManagedFunctionHandlerRegistry([DemoEchoFunctionHandler()]), execution_service=mock_execution_service())

    status, response = await handler.handle(body, {})

    assert status == 200
    assert response["schemaVersion"] == "v1"
    assert response["functionCode"] == "demo.echo"
    assert response["executionStatus"] == "COMPLETED"
    assert response["output"] == {"message": "hello"}
    assert response["error"] is None


@pytest.mark.asyncio
async def test_managed_site_operation_sync_runs_mock_adapter() -> None:
    body = _managed_body(
        input_payload={
            "job_id": "9007199254740993",
            "site_code": "mock:mfa",
            "operation_code": "account.verify",
            "operation_version": "v1",
            "operation_type": "VERIFY_ACCOUNT",
            "nonce": "12345678-1234-1234-1234-123456789012",
        },
    )
    handler = ExternalAutomationHandler(KEY, now_epoch=lambda: 1783814400, execution_service=mock_execution_service())

    status, response = await handler.handle(body, {})

    assert status == 200
    assert response["functionCode"] == "external.site-operation"
    assert response["executionStatus"] == "COMPLETED"
    assert response["output"]["outcome"] == "MFA_REQUIRED"


@pytest.mark.asyncio
async def test_managed_unknown_function_code_returns_400() -> None:
    body = _managed_body(function_code="unknown.function", input_payload={"message": "hello"})
    handler = ExternalAutomationHandler(KEY, execution_service=mock_execution_service())

    status, response = await handler.handle(body, {})

    assert status == 400
    assert response["code"] == "UNKNOWN_FUNCTION"


def test_managed_writeback_maps_to_callback_context() -> None:
    writeback = ManagedWriteback.model_validate({
        "baseUrl": "https://api.example.test/api/v1/async-jobs/9001",
        "token": "writeback-token-" + "t" * 32,
        "expiresAt": "2026-07-15T12:00:00Z",
    })

    context = writeback.to_writeback_context()

    assert context.base_url == "https://api.example.test/api/v1/async-jobs/9001"
    assert context.token == writeback.token
    assert context.expires_at == datetime(2026, 7, 15, 12, 0, 0, tzinfo=UTC)


def test_managed_result_envelope_serializes_camel_case() -> None:
    envelope = ManagedResultEnvelope(
        function_code="demo.echo",
        invocation_code="inv-00000000000001",
        execution_status="COMPLETED",
        runtime_request_id="runtime-0001",
        output={"message": "hello"},
        error=None,
    )

    dumped = envelope.model_dump(mode="json", by_alias=True)

    assert dumped["schemaVersion"] == "v1"
    assert dumped["functionCode"] == "demo.echo"
    assert dumped["executionStatus"] == "COMPLETED"
    assert dumped["runtimeRequestId"] == "runtime-0001"
    assert dumped["output"] == {"message": "hello"}
    assert dumped["error"] is None


@pytest.mark.asyncio
@pytest.mark.parametrize("mode", ["SYNC", "ASYNC"])
@pytest.mark.parametrize("field,value", [("appId", None), ("tenantId", "01"), ("jobId", "1002")])
async def test_site_operation_rejects_missing_scope_or_mismatched_job_before_execution(mode, field, value):
    class NeverExecuteAsync:
        async def invoke(self, *args, **kwargs):
            raise AssertionError("invalid scope must not reach async execution")
    wire = json.loads(_managed_body(input_payload={"job_id": "9007199254740993", "site_code": "mock:mfa",
                                                "nonce": "12345678-1234-1234-1234-123456789012"}, invocation_mode=mode))
    wire[field] = value
    handler = ExternalAutomationHandler(KEY, execution_service=mock_execution_service(),
                                        async_invocation_service=NeverExecuteAsync())
    status, response = await handler.handle(json.dumps(wire).encode(), {})
    assert status == 400 and response["code"] == "INVALID_INPUT"
