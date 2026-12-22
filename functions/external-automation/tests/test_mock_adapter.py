import pytest

from runtime_fixtures_mock import MockSiteAdapter
from saasforge_external_automation.application.context import OperationExecutionContext
from saasforge_external_automation.api.contracts import ExecutionOutcome, ExecutionRequest, OperationType


def mock_request(mode: str) -> ExecutionRequest:
    return ExecutionRequest(
        job_id="1001",
        site_code="mock",
        operation_code="account.verify",
        operation_version="v1",
        operation_type=OperationType.VERIFY_ACCOUNT,
        credential_binding={
            "account_id": "2001",
            "credential_id": "4001", "material_version": "1", "account_binding_generation": "1",
            "credential_lease": "a" * 32,
        },
        nonce="12345678-1234-1234-1234-123456789012",
        parameters={"mode": mode},
    )


@pytest.mark.asyncio
async def test_mock_adapter_requests_mfa_without_echoing_credentials() -> None:
    request = mock_request("mfa")

    result = await MockSiteAdapter().execute(OperationExecutionContext(request=request, parameters=request.parameters))

    assert result.outcome is ExecutionOutcome.MFA_REQUIRED
    assert "secret" not in result.model_dump_json()


@pytest.mark.asyncio
async def test_mock_adapter_never_attempts_to_solve_captcha() -> None:
    request = mock_request("captcha")

    result = await MockSiteAdapter().execute(OperationExecutionContext(request=request, parameters=request.parameters))

    assert result.outcome is ExecutionOutcome.CAPTCHA_REQUIRED
    assert result.checkpoint is None
