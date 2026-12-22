import logging

from pydantic import ValidationError

from saasforge_external_automation.api.contracts import (
    ExecutionRequest,
    InvocationMode,
    ManagedExecutionStatus,
    ManagedInvocationEnvelope,
    ManagedResultError,
)
from saasforge_external_automation.application.function_handler import ManagedFunctionHandler, managed_result_response
from saasforge_external_automation.application.invocation_execution import (
    InvalidCredentialLeaseError,
    InvocationExecutionPipeline,
    ReplayedRequestError,
)
from saasforge_external_automation.application.invocation_service import AsyncInvocationService
from saasforge_external_automation.infrastructure.observability import event
from saasforge_external_automation.security.credential_lease import require_execution_bindings


LOGGER = logging.getLogger("saasforge_external_automation.application.handlers.site_operation")


class SiteOperationFunctionHandler(ManagedFunctionHandler):
    function_code = "external.site-operation"

    def __init__(
        self,
        execution_pipeline: InvocationExecutionPipeline,
        async_invocation_service: AsyncInvocationService | None,
    ) -> None:
        self._execution_pipeline = execution_pipeline
        self._async_invocation_service = async_invocation_service

    async def handle(
        self,
        envelope: ManagedInvocationEnvelope,
        runtime_request_id: str | None,
    ) -> tuple[int, dict[str, object]]:
        try:
            execution_request = ExecutionRequest.model_validate(envelope.input)
            require_execution_bindings(execution_request, source_app_id=envelope.app_id,
                                       tenant_id=envelope.tenant_id, envelope_job_id=envelope.job_id)
        except (ValidationError, ValueError):
            event(LOGGER, "request_rejected", logging.WARNING, error_code="INVALID_INPUT")
            return 400, {"code": "INVALID_INPUT", "message": "input is invalid"}
        if envelope.invocation_mode is InvocationMode.ASYNC:
            if self._async_invocation_service is None:
                event(LOGGER, "async_invocation_unavailable", logging.WARNING)
                return 503, {"code": "ASYNC_INVOCATION_UNAVAILABLE", "message": "async invocation is unavailable"}
            status, response = await self._async_invocation_service.invoke(
                envelope,
                runtime_request_id,
                execute_request=self._execution_pipeline.execute,
            )
            return _map_async_response(envelope, runtime_request_id, status, response)
        return await self._execute_sync(envelope, runtime_request_id, execution_request)

    async def _execute_sync(
        self,
        envelope: ManagedInvocationEnvelope,
        runtime_request_id: str | None,
        execution_request: ExecutionRequest,
    ) -> tuple[int, dict[str, object]]:
        try:
            result = await self._execution_pipeline.execute(execution_request, source_app_id=envelope.app_id,
                                                           tenant_id=envelope.tenant_id, envelope_job_id=envelope.job_id)
        except InvalidCredentialLeaseError:
            return 400, {"code": "INVALID_CREDENTIAL_LEASE", "message": "credential lease is invalid or expired"}
        except ReplayedRequestError:
            return 409, {"code": "REPLAYED_REQUEST", "message": "request nonce has already been consumed"}
        return 200, managed_result_response(
            envelope,
            runtime_request_id,
            ManagedExecutionStatus.COMPLETED,
            output=result.model_dump(mode="json"),
        )


def _map_async_response(
    envelope: ManagedInvocationEnvelope,
    runtime_request_id: str | None,
    status: int,
    response: dict[str, object],
) -> tuple[int, dict[str, object]]:
    code = response.get("code")
    if status == 202 or code in {"ACCEPTED", "IN_PROGRESS"}:
        return status if status == 202 else 202, managed_result_response(
            envelope,
            runtime_request_id,
            ManagedExecutionStatus.ACCEPTED,
        )
    if code == "COMPLETED_NO_WRITEBACK":
        output: dict[str, object] = {}
        for key in ("outcome", "summary", "site_code", "operation_code", "operation_version", "data", "credential_identity"):
            value = response.get(key)
            if value is not None:
                output[key] = value
        return 200, managed_result_response(
            envelope,
            runtime_request_id,
            ManagedExecutionStatus.COMPLETED,
            output=output or None,
        )
    if code == "FAILED_NO_WRITEBACK":
        return 200, managed_result_response(
            envelope,
            runtime_request_id,
            ManagedExecutionStatus.FAILED,
            error=ManagedResultError(
                code="EXECUTION_FAILED",
                message=str(response.get("safeErrorSummary") or "runtime execution failed"),
                retryable=bool(response.get("retryable", False)),
            ),
        )
    if code in {"COMPLETED", "TERMINAL_WRITEBACK_REJECTED"}:
        return 200, managed_result_response(
            envelope,
            runtime_request_id,
            ManagedExecutionStatus.COMPLETED,
        )
    if code == "DIGEST_CONFLICT":
        return 409, {"code": "DIGEST_CONFLICT", "message": "request digest conflict"}
    return status, response
