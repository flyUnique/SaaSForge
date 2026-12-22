import base64
import json

import pytest
from pydantic import ValidationError

from saasforge_external_automation.api.contracts import ExecutionRequest, ManagedInvocationEnvelope
from saasforge_external_automation.api.request_handler import ExternalAutomationHandler


@pytest.mark.asyncio
async def test_default_runtime_has_no_demo_function() -> None:
    body = json.dumps({
        "schemaVersion": "v1", "functionCode": "demo.echo", "invocationCode": "invocation-00001",
        "invocationMode": "SYNC", "jobId": "1001", "issuedAt": "2026-07-15T12:00:00Z",
        "expiresAt": "2026-07-15T12:05:00Z", "input": {"message": "hello"},
    }).encode()
    status, response = await ExternalAutomationHandler(base64.b64encode(b"x" * 32).decode()).handle(body, {})
    assert status == 400
    assert response["code"] == "UNKNOWN_FUNCTION"


def test_managed_invocation_wire_requires_declared_camel_case_fields() -> None:
    with pytest.raises(ValidationError):
        ManagedInvocationEnvelope.model_validate({
            "schema_version": "v1", "function_code": "external.site-operation",
            "invocation_code": "invocation-00001", "invocation_mode": "ASYNC", "job_id": "1001",
            "issued_at": "2026-07-15T12:00:00Z", "expires_at": "2026-07-15T12:05:00Z", "input": {},
        })


def test_execution_input_has_one_credential_binding_shape() -> None:
    with pytest.raises(ValidationError):
        ExecutionRequest.model_validate({
            "job_id": "1001", "site_code": "mock", "operation_code": "account.verify",
            "operation_version": "v1", "operation_type": "VERIFY_ACCOUNT", "nonce": "nonce-12345678901",
            "account_id": "2001", "credential_id": "4001", "material_version": "1", "account_binding_generation": "1", "credential_lease": "x" * 32,
        })


@pytest.mark.asyncio
async def test_default_operation_service_has_no_implicit_mock_site_route() -> None:
    from saasforge_external_automation.application.execution_service import ExecutionService

    result = await ExecutionService().execute(ExecutionRequest(
        job_id="1001", site_code="mock:mfa", operation_code="account.verify", operation_version="v1",
        operation_type="VERIFY_ACCOUNT", nonce="nonce-12345678901",
    ))
    assert result.outcome.value == "PERMANENT_FAILURE"
    assert result.summary == "operation is not configured"


def test_writeback_context_preserves_only_current_callback_fields() -> None:
    from saasforge_external_automation.api.contracts import ManagedWriteback

    callback = ManagedWriteback.model_validate({
        "baseUrl": "https://callback.example.invalid/api/v1/async-jobs/1001",
        "token": "task-scoped-callback-token-123456789",
        "expiresAt": "2026-07-15T12:05:00Z",
    })
    assert set(callback.to_writeback_context().model_dump()) == {"base_url", "token", "expires_at"}
