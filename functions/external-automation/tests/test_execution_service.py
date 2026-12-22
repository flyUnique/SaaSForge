from runtime_fixtures_mock import mock_execution_service
import base64

import pytest

from saasforge_external_automation.adapters.base import SiteOperationAdapter
from saasforge_external_automation.api.contracts import ExecutionOutcome, ExecutionRequest, ExecutionResult, OperationType
from saasforge_external_automation.application.context import OperationExecutionContext
from saasforge_external_automation.application.execution_service import ExecutionService
from saasforge_external_automation.application.operation_registry import OperationDefinition, OperationRegistry, default_operation_registry
from saasforge_external_automation.infrastructure.settings import FunctionSettings
from saasforge_external_automation.security.credential_lease import CredentialLease


KEY = base64.b64encode(b"x" * 32).decode()


@pytest.mark.asyncio
async def test_execution_service_routes_by_site_operation_and_version() -> None:
    request = ExecutionRequest(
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
        parameters={"mode": "mfa"},
    )

    result = await mock_execution_service().execute(request)

    assert result.outcome is ExecutionOutcome.MFA_REQUIRED


@pytest.mark.asyncio
async def test_unknown_operation_returns_permanent_failure() -> None:
    request = ExecutionRequest(
        job_id="1001",
        site_code="sample-site",
        operation_code="unknown.operation",
        operation_version="v1",
        operation_type=OperationType.READ_COLLECTION,
        nonce="12345678-1234-1234-1234-123456789012",
        parameters={},
    )

    result = await ExecutionService(default_operation_registry()).execute(request)

    assert result.outcome is ExecutionOutcome.PERMANENT_FAILURE
    assert result.message == "operation is not configured"


@pytest.mark.asyncio
async def test_execution_service_passes_decrypted_credential_lease_to_adapter() -> None:
    request = ExecutionRequest(
        job_id="1001",
        site_code="lease-test",
        operation_code="credential.echo",
        operation_version="v1",
        operation_type=OperationType.READ_COLLECTION,
        credential_binding={
            "account_id": "2001",
            "credential_id": "4001", "material_version": "1", "account_binding_generation": "1",
            "credential_lease": "a" * 32,
        },
        nonce="12345678-1234-1234-1234-123456789012",
        parameters={},
    )
    lease = CredentialLease(
        sourceAppId="1", tenantId="1",
        jobId="1001",
        accountId="2001",
        credentialId="4001", materialVersion="1", accountBindingGeneration="1",
        credentialJson='{"password":"runtime-value"}',
        checkpoint=None,
        mfaCode=None,
        expiresAtEpochSecond=1783814460,
        nonce="12345678-1234-1234-1234-123456789012",
    )
    registry = OperationRegistry([
        OperationDefinition(
            site_code="lease-test",
            operation_code="credential.echo",
            operation_version="v1",
            operation_type=OperationType.READ_COLLECTION,
            adapter_factory=lambda: _CredentialEchoAdapter(),
            credential_required=True,
        ),
    ])

    result = await ExecutionService(registry).execute(request, credential_lease=lease)

    assert result.outcome is ExecutionOutcome.SUCCEEDED
    assert result.data == {"credentialReceived": True}
    assert "runtime-value" not in result.model_dump_json()


def test_settings_does_not_require_shared_replay_redis_url_by_default() -> None:
    settings = FunctionSettings.from_environment({
        "EXTERNAL_AUTOMATION_FUNCTION_TRANSPORT_ENCRYPTION_KEY": KEY,
    })

    assert settings.replay_redis_enabled is False
    assert settings.replay_redis_url is None


class _CredentialEchoAdapter(SiteOperationAdapter):
    async def execute(self, context: OperationExecutionContext) -> ExecutionResult:
        return ExecutionResult(
            outcome=ExecutionOutcome.SUCCEEDED,
            summary="credential lease received",
            site_code=context.request.site_code,
            operation_code=context.request.operation_code,
            operation_version=context.request.operation_version,
            data={"credentialReceived": context.credential_lease is not None},
        )
