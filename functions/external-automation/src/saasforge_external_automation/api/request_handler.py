import json
import logging
from collections.abc import Callable, Mapping

from pydantic import ValidationError

from saasforge_external_automation.api.contracts import ManagedInvocationEnvelope
from saasforge_external_automation.application.execution_service import ExecutionService
from saasforge_external_automation.application.function_handler_registry import (
    ManagedFunctionHandlerRegistry,
    default_function_handler_registry,
)
from saasforge_external_automation.application.invocation_execution import InvocationExecutionPipeline
from saasforge_external_automation.application.invocation_service import AsyncInvocationService
from saasforge_external_automation.chat_completion.executor import ChatCompletionExecutor
from saasforge_external_automation.infrastructure.observability import event
from saasforge_external_automation.security.replay import NonceReplayStore


LOGGER = logging.getLogger("saasforge_external_automation.api.request_handler")


class ExternalAutomationHandler:
    """Accepts encrypted credential leases; never accepts plaintext secrets over HTTP."""

    def __init__(
        self,
        transport_encryption_key: str,
        replay_store: NonceReplayStore | None = None,
        execution_service: ExecutionService | None = None,
        async_invocation_service: AsyncInvocationService | None = None,
        chat_completion_executor: ChatCompletionExecutor | None = None,
        function_handlers: ManagedFunctionHandlerRegistry | None = None,
        now_epoch: Callable[[], int] | None = None,
        replay_ttl_seconds: int = 300,
    ) -> None:
        if not transport_encryption_key:
            raise ValueError("transport encryption key is required")
        self._execution_service = execution_service or ExecutionService()
        self._execution_pipeline = InvocationExecutionPipeline(
            transport_encryption_key=transport_encryption_key,
            execution_service=self._execution_service,
            replay_store=replay_store,
            now_epoch=now_epoch,
            replay_ttl_seconds=replay_ttl_seconds,
        )
        self._async_invocation_service = async_invocation_service
        self._function_handlers = function_handlers or default_function_handler_registry(
            execution_pipeline=self._execution_pipeline,
            async_invocation_service=async_invocation_service,
            chat_completion_executor=chat_completion_executor,
        )

    async def handle(self, body: bytes, headers: Mapping[str, str]) -> tuple[int, dict[str, object]]:
        return await self.handle_envelope(body, headers, None)

    async def handle_envelope(
        self,
        body: bytes,
        headers: Mapping[str, str],
        runtime_request_id: str | None,
    ) -> tuple[int, dict[str, object]]:
        del headers
        try:
            payload = json.loads(body)
        except json.JSONDecodeError:
            event(LOGGER, "request_rejected", logging.WARNING, error_code="INVALID_REQUEST", body_length=len(body))
            return 400, {"code": "INVALID_REQUEST", "message": "request payload is invalid"}
        if not isinstance(payload, dict) or "functionCode" not in payload:
            event(LOGGER, "request_rejected", logging.WARNING, error_code="INVALID_REQUEST", body_length=len(body))
            return 400, {"code": "INVALID_REQUEST", "message": "request payload is invalid"}
        try:
            envelope = ManagedInvocationEnvelope.model_validate(payload)
        except ValidationError:
            event(LOGGER, "request_rejected", logging.WARNING, error_code="INVALID_REQUEST", body_length=len(body))
            return 400, {"code": "INVALID_REQUEST", "message": "request payload is invalid"}
        event(
            LOGGER,
            "managed_invocation_envelope_validated",
            function_code=envelope.function_code,
            invocation_mode=envelope.invocation_mode.value,
            invocation_suffix=_safe_invocation_suffix(envelope.invocation_code),
            has_writeback=envelope.writeback is not None,
            has_runtime_request_id=runtime_request_id is not None,
        )
        handler = self._function_handlers.find(envelope.function_code)
        if handler is None:
            event(
                LOGGER,
                "request_rejected",
                logging.WARNING,
                error_code="UNKNOWN_FUNCTION",
                function_code=envelope.function_code,
            )
            return 400, {
                "code": "UNKNOWN_FUNCTION",
                "message": f"unknown functionCode: {envelope.function_code}",
            }
        return await handler.handle(envelope, runtime_request_id)

    async def handle_initialize(self) -> tuple[int, dict[str, object]]:
        event(LOGGER, "function_initialized")
        return 200, {"code": "INITIALIZED", "message": "function initialized"}


def _safe_invocation_suffix(invocation_code: str) -> str:
    return invocation_code[-8:]
