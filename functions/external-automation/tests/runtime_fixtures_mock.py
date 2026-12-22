from saasforge_external_automation.adapters.base import SiteOperationAdapter
from saasforge_external_automation.api.contracts import ExecutionOutcome, ExecutionResult
from saasforge_external_automation.application.context import OperationExecutionContext


class MockSiteAdapter(SiteOperationAdapter):
    """Test-only adapter proving the contract without accessing an external service."""

    _ALLOWED_MODES = {"success", "mfa", "captcha", "auth-failed", "retry"}

    def __init__(self, mode: str | None = None) -> None:
        if mode is not None and mode not in self._ALLOWED_MODES:
            raise ValueError("unsupported mock site mode")
        self._mode = mode

    async def execute(self, context: OperationExecutionContext) -> ExecutionResult:
        mode = self._mode or str(context.parameters.get("mode", "success"))
        if mode not in self._ALLOWED_MODES:
            raise ValueError("unsupported mock site mode")
        if mode == "success":
            return ExecutionResult(
                outcome=ExecutionOutcome.VERIFIED,
                summary="mock account verified",
                site_code=context.request.site_code,
                operation_code=context.request.operation_code,
                operation_version=context.request.operation_version,
            )
        if mode == "mfa":
            return ExecutionResult(
                outcome=ExecutionOutcome.MFA_REQUIRED,
                summary="customer MFA input required",
                checkpoint="mock-mfa-checkpoint",
                site_code=context.request.site_code,
                operation_code=context.request.operation_code,
                operation_version=context.request.operation_version,
            )
        if mode == "captcha":
            return ExecutionResult(
                outcome=ExecutionOutcome.CAPTCHA_REQUIRED,
                summary="manual handling required",
                message="CAPTCHA requires manual handling",
                site_code=context.request.site_code,
                operation_code=context.request.operation_code,
                operation_version=context.request.operation_version,
            )
        if mode == "auth-failed":
            return ExecutionResult(
                outcome=ExecutionOutcome.AUTHENTICATION_FAILED,
                summary="authentication failed",
                site_code=context.request.site_code,
                operation_code=context.request.operation_code,
                operation_version=context.request.operation_version,
            )
        return ExecutionResult(
            outcome=ExecutionOutcome.RETRYABLE_FAILURE,
            summary="temporary mock failure",
            message="temporary function failure",
            site_code=context.request.site_code,
            operation_code=context.request.operation_code,
            operation_version=context.request.operation_version,
        )


def mock_operation_registry():
    from saasforge_external_automation.api.contracts import OperationType
    from saasforge_external_automation.application.operation_registry import OperationDefinition, OperationRegistry

    definitions = [
        OperationDefinition("mock", "account.verify", "v1", OperationType.VERIFY_ACCOUNT,
                            lambda: MockSiteAdapter(), True),
        OperationDefinition("mock", "collection.read", "v1", OperationType.READ_COLLECTION,
                            lambda: MockSiteAdapter(), False, True),
    ]
    definitions.extend(
        OperationDefinition("mock:" + mode, "account.verify", "v1", OperationType.VERIFY_ACCOUNT,
                            lambda mode=mode: MockSiteAdapter(mode), False)
        for mode in MockSiteAdapter._ALLOWED_MODES
    )
    return OperationRegistry(definitions)


def mock_execution_service():
    from saasforge_external_automation.application.execution_service import ExecutionService
    return ExecutionService(mock_operation_registry())
