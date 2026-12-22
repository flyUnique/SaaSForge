from saasforge_external_automation.api.contracts import (
    InvocationMode,
    ManagedExecutionStatus,
    ManagedInvocationEnvelope,
    ManagedResultError,
)
from saasforge_external_automation.application.function_handler import ManagedFunctionHandler, managed_result_response
from saasforge_external_automation.chat_completion.executor import ChatCompletionError, ChatCompletionExecutor


class ChatCompletionFunctionHandler(ManagedFunctionHandler):
    function_code = "ai.chat-completion"

    def __init__(self, executor: ChatCompletionExecutor | None) -> None:
        self._executor = executor

    async def handle(
        self,
        envelope: ManagedInvocationEnvelope,
        runtime_request_id: str | None,
    ) -> tuple[int, dict[str, object]]:
        if envelope.invocation_mode is InvocationMode.ASYNC:
            return 200, managed_result_response(
                envelope,
                runtime_request_id,
                ManagedExecutionStatus.FAILED,
                error=ManagedResultError(
                    code="INPUT_INVALID",
                    message="invocationMode must be SYNC",
                    retryable=False,
                ),
            )
        if self._executor is None:
            return 200, managed_result_response(
                envelope,
                runtime_request_id,
                ManagedExecutionStatus.FAILED,
                error=ManagedResultError(
                    code="AI_FUNCTION_LLM_UNAVAILABLE",
                    message="ai.chat-completion LLM is not configured",
                    retryable=False,
                ),
            )
        try:
            output = await self._executor.execute(envelope.input)
        except ChatCompletionError as exc:
            return 200, managed_result_response(
                envelope,
                runtime_request_id,
                ManagedExecutionStatus.FAILED,
                error=ManagedResultError(code=exc.code, message=exc.message, retryable=exc.retryable),
            )
        return 200, managed_result_response(
            envelope,
            runtime_request_id,
            ManagedExecutionStatus.COMPLETED,
            output=output,
        )
