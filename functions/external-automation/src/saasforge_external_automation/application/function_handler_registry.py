from __future__ import annotations

from collections.abc import Sequence

from saasforge_external_automation.application.function_handler import ManagedFunctionHandler
from saasforge_external_automation.application.handlers.chat_completion import ChatCompletionFunctionHandler
from saasforge_external_automation.application.handlers.site_operation import SiteOperationFunctionHandler
from saasforge_external_automation.application.invocation_execution import InvocationExecutionPipeline
from saasforge_external_automation.application.invocation_service import AsyncInvocationService
from saasforge_external_automation.chat_completion.executor import ChatCompletionExecutor


class ManagedFunctionHandlerRegistry:
    """Lookup table from functionCode to handler. Duplicate codes fail at construction."""

    def __init__(self, handlers: Sequence[ManagedFunctionHandler]) -> None:
        collected: dict[str, ManagedFunctionHandler] = {}
        for handler in handlers:
            previous = collected.get(handler.function_code)
            if previous is not None:
                raise ValueError("duplicate functionCode: " + handler.function_code)
            collected[handler.function_code] = handler
        self._handlers = collected

    def find(self, function_code: str) -> ManagedFunctionHandler | None:
        return self._handlers.get(function_code)

    def function_codes(self) -> frozenset[str]:
        return frozenset(self._handlers)


def default_function_handler_registry(
    execution_pipeline: InvocationExecutionPipeline,
    async_invocation_service: AsyncInvocationService | None = None,
    chat_completion_executor: ChatCompletionExecutor | None = None,
) -> ManagedFunctionHandlerRegistry:
    """Single registration point for Python runtime function codes."""

    return ManagedFunctionHandlerRegistry(
        [
            SiteOperationFunctionHandler(execution_pipeline, async_invocation_service),
            ChatCompletionFunctionHandler(chat_completion_executor),
        ]
    )
