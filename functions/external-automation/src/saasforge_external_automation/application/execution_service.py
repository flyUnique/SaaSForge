import logging
import time

from saasforge_external_automation.ai.service import LlmEnrichmentService
from saasforge_external_automation.api.contracts import ExecutionOutcome, ExecutionRequest, ExecutionResult
from saasforge_external_automation.application.context import OperationExecutionContext
from saasforge_external_automation.application.operation_registry import OperationRegistry, default_operation_registry
from saasforge_external_automation.infrastructure.observability import InvocationLogContext, event, exception_event
from saasforge_external_automation.security.credential_lease import CredentialLease


LOGGER = logging.getLogger("saasforge_external_automation.application.execution_service")


class ExecutionService:
    """Routes a validated invocation to its configured site operation adapter."""

    def __init__(
        self,
        registry: OperationRegistry | None = None,
        llm_enrichment_service: LlmEnrichmentService | None = None,
    ) -> None:
        self.registry = registry or default_operation_registry()
        self.llm_enrichment_service = llm_enrichment_service

    async def execute(self, request: ExecutionRequest, credential_lease: CredentialLease | None = None) -> ExecutionResult:
        log_context = InvocationLogContext.from_request(request).fields()
        started_at = time.perf_counter()
        event(LOGGER, "operation_execution_started", **log_context, has_credential=credential_lease is not None)
        try:
            definition = self.registry.find(request.site_code, request.operation_code, request.operation_version)
            if definition is None:
                event(LOGGER, "operation_not_configured", logging.WARNING, **log_context)
                result = ExecutionResult(
                    outcome=ExecutionOutcome.PERMANENT_FAILURE,
                    summary="operation is not configured",
                    site_code=request.site_code,
                    operation_code=request.operation_code,
                    operation_version=request.operation_version,
                    message="operation is not configured",
                )
                return self._completed(result, log_context, started_at)
            if definition.credential_required and request.credential_binding is None:
                event(LOGGER, "credential_required", logging.WARNING, **log_context)
                result = ExecutionResult(
                    outcome=ExecutionOutcome.PERMANENT_FAILURE,
                    summary="credential binding is required",
                    site_code=request.site_code,
                    operation_code=request.operation_code,
                    operation_version=request.operation_version,
                    message="credential binding is required",
                )
                return self._completed(result, log_context, started_at)
            adapter = definition.adapter_factory()
            event(LOGGER, "operation_routed", **log_context, adapter=adapter.__class__.__name__)
            context = OperationExecutionContext(request=request, parameters=request.parameters, credential_lease=credential_lease)
            result = await adapter.execute(context)
            return self._completed(result, log_context, started_at)
        except Exception:
            exception_event(LOGGER, "operation_execution_failed", **log_context)
            raise

    def _completed(self, result: ExecutionResult, log_context: dict[str, str], started_at: float) -> ExecutionResult:
        items = result.data.get("items")
        result_count = len(items) if isinstance(items, list) else None
        event(
            LOGGER,
            "operation_execution_completed",
            **log_context,
            outcome=result.outcome.value,
            duration_ms=round((time.perf_counter() - started_at) * 1000),
            schema_version=result.schema_version,
            result_count=result_count,
        )
        return result
