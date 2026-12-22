import logging
import os

from saasforge_external_automation.api.http_server import serve
from saasforge_external_automation.api.request_handler import ExternalAutomationHandler
from saasforge_external_automation.application.execution_service import ExecutionService
from saasforge_external_automation.application.invocation_service import AsyncInvocationService
from saasforge_external_automation.application.operation_registry import default_operation_registry
from saasforge_external_automation.chat_completion.client import ChatCompletionLlmClient
from saasforge_external_automation.chat_completion.executor import ChatCompletionExecutor
from saasforge_external_automation.infrastructure.env_file import load_function_environment
from saasforge_external_automation.infrastructure.http_writeback import HttpAsyncJobWritebackAdapter
from saasforge_external_automation.infrastructure.inmemory_receipt import InMemoryExecutionReceiptStore
from saasforge_external_automation.infrastructure.observability import configure_logging, event
from saasforge_external_automation.infrastructure.redis_receipt import RedisExecutionReceiptStore
from saasforge_external_automation.infrastructure.settings import FunctionSettings
from saasforge_external_automation.security.replay import RedisNonceReplayStore


LOGGER = logging.getLogger("saasforge_external_automation.infrastructure.runtime")


def main() -> None:
    environment = load_function_environment(os.environ)
    settings = FunctionSettings.from_environment(environment)
    configure_logging(settings.log_level)
    event(
        LOGGER,
        "function_started",
        host=settings.host,
        port=settings.port,
        log_level=settings.log_level,
        replay_redis_enabled=settings.replay_redis_enabled,
        async_enabled=settings.async_invocation is not None,
        llm_enabled=settings.llm is not None,
        chat_completion_enabled=settings.chat_completion is not None,
    )
    replay_store = _replay_store(settings)
    event(LOGGER, "replay_store_configured", enabled=replay_store is not None)
    execution_service = ExecutionService(default_operation_registry())
    serve(
        ExternalAutomationHandler(
            settings.transport_encryption_key,
            replay_store,
            execution_service=execution_service,
            async_invocation_service=_async_invocation_service(settings, execution_service),
            chat_completion_executor=_chat_completion_executor(settings),
        ),
        settings.host,
        settings.port,
    )


def _replay_store(settings: FunctionSettings):
    if not settings.replay_redis_enabled:
        return None
    return RedisNonceReplayStore(settings.replay_redis_url or "")


def _chat_completion_executor(settings: FunctionSettings) -> ChatCompletionExecutor | None:
    if settings.chat_completion is None:
        return None
    return ChatCompletionExecutor(
        ChatCompletionLlmClient(
            base_url=settings.chat_completion.base_url,
            api_key=settings.chat_completion.api_key,
            timeout_seconds=settings.chat_completion.timeout_seconds,
            trust_env=settings.chat_completion.trust_env,
        ),
        allowed_models=settings.chat_completion.allowed_models,
    )


def _async_invocation_service(settings: FunctionSettings, execution_service: ExecutionService):
    async_settings = settings.async_invocation
    if async_settings is None:
        return None
    if async_settings.receipt_store == "inmemory":
        receipt_store = InMemoryExecutionReceiptStore()
    else:
        receipt_store = RedisExecutionReceiptStore(
            async_settings.receipt_redis_url or "",
            key_prefix=async_settings.receipt_key_prefix,
        )
    writeback = HttpAsyncJobWritebackAdapter(
        connect_timeout_seconds=async_settings.writeback_connect_timeout_seconds,
        read_timeout_seconds=async_settings.writeback_total_timeout_seconds,
        total_timeout_seconds=async_settings.writeback_total_timeout_seconds,
        max_retries=async_settings.writeback_max_retries,
    )
    from saasforge_external_automation.application.invocation_execution import InvocationExecutionPipeline
    pipeline = InvocationExecutionPipeline(transport_encryption_key=settings.transport_encryption_key,
                                           execution_service=execution_service)
    return AsyncInvocationService(
        execute_request=pipeline.execute,
        receipt_store=receipt_store,
        writeback=writeback,
        receipt_ttl_seconds=async_settings.receipt_ttl_seconds,
        in_progress_lease_seconds=async_settings.receipt_in_progress_lease_seconds,
    )


if __name__ == "__main__":
    main()
