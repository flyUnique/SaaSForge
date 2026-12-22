import pytest
from pydantic import ValidationError

from saasforge_external_automation.api.contracts import (
    CaptchaMode,
    ExecutionOutcome,
    ExecutionRequest,
    ExecutionResult,
    OperationType,
    ReturnMode,
)
from saasforge_external_automation.api.contracts import ManagedInvocationEnvelope


def test_execution_result_uses_only_supported_outcomes() -> None:
    result = ExecutionResult(outcome=ExecutionOutcome.VERIFIED, summary="account verified")

    dumped = result.model_dump(mode="json")

    assert dumped["outcome"] == "VERIFIED"
    assert dumped["summary"] == "account verified"
    assert dumped["checkpoint"] is None
    assert dumped["message"] is None
    assert dumped["data"] == {}
    assert dumped["artifacts"] == []


def test_request_exposes_only_opaque_credential_lease() -> None:
    request = ExecutionRequest(
        job_id="1001",
        site_code="mock",
        credential_binding={"account_id": "2001", "credential_id": "4001", "material_version": "1", "account_binding_generation": "1", "credential_lease": "a" * 32},
        nonce="12345678-1234-1234-1234-123456789012",
    )

    assert request.credential_binding.credential_lease == "a" * 32


def test_collection_request_accepts_operation_parameters_without_credentials() -> None:
    request = ExecutionRequest(
        job_id="1001",
        site_code="sample-site",
        operation_code="catalog.lookup",
        operation_version="v1",
        operation_type=OperationType.READ_COLLECTION,
        credential_binding=None,
        nonce="12345678-1234-1234-1234-123456789012",
        parameters={
            "searchText": "apple",
            "searchMethod": "WILDCARD",
            "pageNo": 1,
            "pageSize": 10,
        },
        execution_options={
            "captchaMode": CaptchaMode.AUTO_SOLVE,
            "timeoutSeconds": 90,
            "returnMode": ReturnMode.INLINE,
        },
    )

    assert request.operation_code == "catalog.lookup"
    assert request.credential_binding is None
    assert request.parameters["searchText"] == "apple"
    assert request.execution_options.captchaMode is CaptchaMode.AUTO_SOLVE


def test_execution_options_default_to_auto_captcha_solving() -> None:
    request = ExecutionRequest(
        job_id="1001",
        site_code="hk-cr",
        nonce="12345678-1234-1234-1234-123456789012",
    )

    assert request.execution_options.captchaMode is CaptchaMode.AUTO_SOLVE


def test_collection_result_can_return_raw_structured_data() -> None:
    result = ExecutionResult(
        outcome=ExecutionOutcome.SUCCEEDED,
        summary="1 trade mark record found",
        site_code="sample-site",
        operation_code="catalog.lookup",
        operation_version="v1",
        schema_version="sample-site.catalog.lookup.v1",
        data={
            "pagination": {"pageNo": 1, "pageSize": 10, "total": 1, "hasNext": False},
            "items": [{"itemCode": "301104722", "searchText": "APPLE"}],
        },
        artifacts=[],
        warnings=[],
    )

    assert result.model_dump(mode="json")["outcome"] == "SUCCEEDED"
    assert result.data["items"][0]["searchText"] == "APPLE"


def test_parameters_must_be_object() -> None:
    with pytest.raises(ValidationError):
        ExecutionRequest(
            job_id="1001",
            site_code="sample-site",
            operation_code="catalog.lookup",
            operation_version="v1",
            operation_type=OperationType.READ_COLLECTION,
            nonce="12345678-1234-1234-1234-123456789012",
            parameters=["apple"],
        )


def test_execution_input_uses_its_declared_fields() -> None:
    raw_body = b"""{
        "job_id": "1001",
        "site_code": "mock",
        "operation_code": "account.verify",
        "operation_version": "v1",
        "operation_type": "VERIFY_ACCOUNT",
        "nonce": "12345678-1234-1234-1234-123456789012",
        "parameters": {"mode": "success"}
    }"""

    request = ExecutionRequest.model_validate_json(raw_body)

    assert request.job_id == "1001"
    assert request.site_code == "mock"
    assert request.operation_type is OperationType.VERIFY_ACCOUNT
    assert request.parameters == {"mode": "success"}


def test_async_invocation_envelope_allows_runtime_no_writeback_mode() -> None:
    envelope = ManagedInvocationEnvelope.model_validate({
        "schemaVersion": "v1",
        "functionCode": "external.site-operation",
        "jobId": "1001",
        "issuedAt": "2026-07-15T12:00:00Z",
        "expiresAt": "2026-07-15T12:05:00Z",
        "invocationCode": "invocation-00001",
        "invocationMode": "ASYNC",
        "input": _minimal_execution_request(),
    })

    assert envelope.writeback is None


def test_sync_invocation_envelope_rejects_writeback_context() -> None:
    with pytest.raises(ValidationError):
        ManagedInvocationEnvelope.model_validate({
            "schemaVersion": "v1",
            "functionCode": "external.site-operation",
        "jobId": "1001",
        "issuedAt": "2026-07-15T12:00:00Z",
        "expiresAt": "2026-07-15T12:05:00Z",
        "invocationCode": "invocation-00001",
            "invocationMode": "SYNC",
            "input": _minimal_execution_request(),
            "writeback": {
                "baseUrl": "https://api.example.test/api/v1/async-jobs/1001",
                "token": "t" * 32,
                "expiresAt": "2026-07-15T12:00:00Z",
            },
        })


def _minimal_execution_request() -> dict[str, object]:
    return {
        "job_id": "1001",
        "site_code": "mock",
        "operation_code": "account.verify",
        "operation_version": "v1",
        "operation_type": "VERIFY_ACCOUNT",
        "nonce": "12345678-1234-1234-1234-123456789012",
    }
