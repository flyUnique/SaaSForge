import base64

import pytest

from runtime_fixtures_mock import MockSiteAdapter
from saasforge_external_automation.application.execution_service import ExecutionService
from saasforge_external_automation.application.operation_registry import OperationDefinition, OperationRegistry
from saasforge_external_automation.api.contracts import ExecutionRequest
from saasforge_external_automation.api.contracts import OperationType
from saasforge_external_automation.infrastructure.settings import ChatCompletionSettings, FunctionSettings, LlmSettings


KEY = base64.b64encode(b"x" * 32).decode()


def test_function_settings_default_port_is_9000() -> None:
    settings = FunctionSettings.from_environment(_base_environment())

    assert settings.port == 9000


def test_function_settings_default_log_level_is_info() -> None:
    settings = FunctionSettings.from_environment(_base_environment())

    assert settings.log_level == "INFO"


def test_function_settings_rejects_invalid_log_level() -> None:
    with pytest.raises(RuntimeError, match="EXTERNAL_AUTOMATION_LOG_LEVEL"):
        FunctionSettings.from_environment(_base_environment() | {
            "EXTERNAL_AUTOMATION_LOG_LEVEL": "VERBOSE",
        })


def test_llm_is_disabled_when_unified_provider_configuration_is_absent() -> None:
    settings = FunctionSettings.from_environment(_base_environment())

    assert settings.llm is None


def test_unified_llm_requires_and_loads_provider_configuration() -> None:
    settings = FunctionSettings.from_environment(_base_environment() | {
        "EXTERNAL_AUTOMATION_LLM_BASE_URL": "https://model.example/v1",
        "EXTERNAL_AUTOMATION_LLM_API_KEY": "runtime-key",
        "EXTERNAL_AUTOMATION_LLM_MODEL": "model-name",
        "EXTERNAL_AUTOMATION_LLM_TIMEOUT_SECONDS": "20",
    })

    assert settings.llm == LlmSettings(
        base_url="https://model.example/v1",
        api_key="runtime-key",
        model="model-name",
        timeout_seconds=20,
    )
    assert "runtime-key" not in repr(settings)


def test_partial_unified_llm_configuration_is_rejected() -> None:
    with pytest.raises(RuntimeError, match="EXTERNAL_AUTOMATION_LLM_API_KEY"):
        FunctionSettings.from_environment(_base_environment() | {
            "EXTERNAL_AUTOMATION_LLM_BASE_URL": "https://model.example/v1",
            "EXTERNAL_AUTOMATION_LLM_MODEL": "model-name",
        })


def test_chat_completion_llm_is_disabled_when_absent() -> None:
    settings = FunctionSettings.from_environment(_base_environment())

    assert settings.chat_completion is None


def test_chat_completion_llm_accepts_http_or_https_and_loads_independently_of_captcha_llm() -> None:
    settings = FunctionSettings.from_environment(_base_environment() | {
        "AI_FUNCTION_LLM_BASE_URL": "https://llm.example.invalid/v1",
        "AI_FUNCTION_LLM_API_KEY": "ai-runtime-key",
        "AI_FUNCTION_LLM_TIMEOUT_SECONDS": "30",
        "AI_FUNCTION_ALLOWED_MODELS": "qwen2.5-72b, gpt-4o-mini",
    })

    assert settings.chat_completion == ChatCompletionSettings(
        base_url="https://llm.example.invalid/v1",
        api_key="ai-runtime-key",
        timeout_seconds=30,
        allowed_models=frozenset({"qwen2.5-72b", "gpt-4o-mini"}),
        trust_env=True,
    )
    assert settings.llm is None
    assert "ai-runtime-key" not in repr(settings)


def test_chat_completion_llm_can_disable_environment_proxy_trust() -> None:
    settings = FunctionSettings.from_environment(_base_environment() | {
        "AI_FUNCTION_LLM_BASE_URL": "https://ai.example.invalid/v1",
        "AI_FUNCTION_LLM_API_KEY": "ai-runtime-key",
        "AI_FUNCTION_LLM_TRUST_ENV": "false",
    })

    assert settings.chat_completion == ChatCompletionSettings(
        base_url="https://ai.example.invalid/v1",
        api_key="ai-runtime-key",
        trust_env=False,
    )


def test_chat_completion_llm_rejects_invalid_trust_env_flag() -> None:
    with pytest.raises(RuntimeError, match="AI_FUNCTION_LLM_TRUST_ENV"):
        FunctionSettings.from_environment(_base_environment() | {
            "AI_FUNCTION_LLM_BASE_URL": "https://ai.example.invalid/v1",
            "AI_FUNCTION_LLM_API_KEY": "ai-runtime-key",
            "AI_FUNCTION_LLM_TRUST_ENV": "no",
        })


def test_chat_completion_llm_rejects_invalid_base_url_scheme() -> None:
    with pytest.raises(RuntimeError, match="http or https"):
        FunctionSettings.from_environment(_base_environment() | {
            "AI_FUNCTION_LLM_BASE_URL": "ftp://ai.example.invalid/v1",
            "AI_FUNCTION_LLM_API_KEY": "ai-runtime-key",
        })


def test_chat_completion_llm_rejects_base_url_without_host() -> None:
    with pytest.raises(RuntimeError, match="host"):
        FunctionSettings.from_environment(_base_environment() | {
            "AI_FUNCTION_LLM_BASE_URL": "http:///v1",
            "AI_FUNCTION_LLM_API_KEY": "ai-runtime-key",
        })


def test_partial_chat_completion_llm_configuration_is_rejected() -> None:
    with pytest.raises(RuntimeError, match="AI_FUNCTION_LLM_API_KEY"):
        FunctionSettings.from_environment(_base_environment() | {
            "AI_FUNCTION_LLM_BASE_URL": "https://ai.example.invalid/v1",
        })


def test_replay_redis_is_disabled_by_default() -> None:
    settings = FunctionSettings.from_environment(_base_environment())

    assert settings.replay_redis_enabled is False
    assert settings.replay_redis_url is None


def test_enabled_replay_redis_requires_url() -> None:
    with pytest.raises(RuntimeError, match="EXTERNAL_AUTOMATION_REPLAY_REDIS_URL"):
        FunctionSettings.from_environment(_base_environment() | {
            "EXTERNAL_AUTOMATION_REPLAY_REDIS_ENABLED": "true",
        })


def test_enabled_replay_redis_loads_url() -> None:
    settings = FunctionSettings.from_environment(_base_environment() | {
        "EXTERNAL_AUTOMATION_REPLAY_REDIS_ENABLED": "true",
        "EXTERNAL_AUTOMATION_REPLAY_REDIS_URL": "redis://redis.example/0",
    })

    assert settings.replay_redis_enabled is True
    assert settings.replay_redis_url == "redis://redis.example/0"


def test_async_invocation_is_disabled_by_default() -> None:
    settings = FunctionSettings.from_environment(_base_environment())

    assert settings.async_invocation is None


@pytest.mark.parametrize(
    "missing_name",
    [
        "EXTERNAL_AUTOMATION_RECEIPT_REDIS_URL",
    ],
)
def test_enabled_async_invocation_requires_all_durable_settings(missing_name: str) -> None:
    environment = _async_environment()
    environment.pop(missing_name)

    with pytest.raises(RuntimeError, match=missing_name):
        FunctionSettings.from_environment(environment)


def test_enabled_async_invocation_uses_safe_defaults_for_timing_settings() -> None:
    environment = _async_environment()
    for name in (
        "EXTERNAL_AUTOMATION_RECEIPT_TTL_SECONDS",
        "EXTERNAL_AUTOMATION_RECEIPT_IN_PROGRESS_LEASE_SECONDS",
        "EXTERNAL_AUTOMATION_WRITEBACK_CONNECT_TIMEOUT_SECONDS",
        "EXTERNAL_AUTOMATION_WRITEBACK_TOTAL_TIMEOUT_SECONDS",
        "EXTERNAL_AUTOMATION_WRITEBACK_MAX_RETRIES",
    ):
        environment.pop(name)

    settings = FunctionSettings.from_environment(environment)

    assert settings.async_invocation is not None
    assert settings.async_invocation.receipt_ttl_seconds == 7200
    assert settings.async_invocation.receipt_in_progress_lease_seconds == 300
    assert settings.async_invocation.writeback_connect_timeout_seconds == 2.0
    assert settings.async_invocation.writeback_total_timeout_seconds == 5.0
    assert settings.async_invocation.writeback_max_retries == 2


def test_enabled_async_invocation_allows_explicit_inmemory_receipt_store_without_redis_url() -> None:
    environment = _async_environment() | {
        "EXTERNAL_AUTOMATION_RECEIPT_STORE": "inmemory",
    }
    environment.pop("EXTERNAL_AUTOMATION_RECEIPT_REDIS_URL")

    settings = FunctionSettings.from_environment(environment)

    assert settings.async_invocation is not None
    assert settings.async_invocation.receipt_store == "inmemory"
    assert settings.async_invocation.receipt_redis_url is None


def test_enabled_async_invocation_loads_without_receipt_result_encryption_settings() -> None:
    settings = FunctionSettings.from_environment(_async_environment())

    assert settings.async_invocation is not None
    assert settings.async_invocation.receipt_store == "redis"


def test_enabled_async_invocation_rejects_unknown_receipt_store() -> None:
    with pytest.raises(RuntimeError, match="EXTERNAL_AUTOMATION_RECEIPT_STORE"):
        FunctionSettings.from_environment(_async_environment() | {
            "EXTERNAL_AUTOMATION_RECEIPT_STORE": "database",
        })


def test_async_receipt_ttl_must_cover_writeback_retry_window() -> None:
    with pytest.raises(RuntimeError, match="RECEIPT_TTL_SECONDS"):
        FunctionSettings.from_environment(_async_environment() | {
            "EXTERNAL_AUTOMATION_RECEIPT_TTL_SECONDS": "10",
            "EXTERNAL_AUTOMATION_RECEIPT_IN_PROGRESS_LEASE_SECONDS": "8",
            "EXTERNAL_AUTOMATION_WRITEBACK_TOTAL_TIMEOUT_SECONDS": "5",
            "EXTERNAL_AUTOMATION_WRITEBACK_MAX_RETRIES": "1",
        })


def test_enabled_async_invocation_loads_safe_settings() -> None:
    settings = FunctionSettings.from_environment(_async_environment())

    assert settings.async_invocation is not None
    assert settings.async_invocation.receipt_store == "redis"
    assert settings.async_invocation.receipt_redis_url == "redis://redis.example/0"
    assert settings.async_invocation.receipt_key_prefix == "tenant:test:"
    assert settings.async_invocation.receipt_ttl_seconds == 120
    assert settings.async_invocation.receipt_in_progress_lease_seconds == 30
    assert settings.async_invocation.writeback_connect_timeout_seconds == 1.5
    assert settings.async_invocation.writeback_total_timeout_seconds == 5.0
    assert settings.async_invocation.writeback_max_retries == 2


def test_write_submit_operation_requires_external_idempotency_strategy() -> None:
    with pytest.raises(ValueError, match="external idempotency"):
        OperationRegistry([
            OperationDefinition(
                site_code="mock",
                operation_code="submit",
                operation_version="v1",
                operation_type=OperationType.WRITE_SUBMIT,
                adapter_factory=lambda: MockSiteAdapter(),
                credential_required=False,
            )
        ])


def test_write_submit_idempotency_strategy_receives_invocation_code() -> None:
    definition = OperationDefinition(
        site_code="mock",
        operation_code="submit",
        operation_version="v1",
        operation_type=OperationType.WRITE_SUBMIT,
        adapter_factory=lambda: MockSiteAdapter(),
        credential_required=False,
        external_idempotency_strategy=lambda invocation_code: {"idempotencyKey": invocation_code},
    )

    assert definition.external_idempotency_payload("invocation-00001") == {
        "idempotencyKey": "invocation-00001",
    }


@pytest.mark.asyncio
async def test_mock_execution_never_automatically_calls_optional_llm_service() -> None:
    llm_service = RecordingLlmService()

    await ExecutionService(llm_enrichment_service=llm_service).execute(ExecutionRequest(
        job_id="1001",
        site_code="mock",
        credential_binding={"account_id": "2001", "credential_id": "4001", "material_version": "1", "account_binding_generation": "1", "credential_lease": "a" * 32},
        nonce="12345678-1234-1234-1234-123456789012",
    ))

    assert llm_service.called is False


def _base_environment() -> dict[str, str]:
    return {
        "EXTERNAL_AUTOMATION_FUNCTION_TRANSPORT_ENCRYPTION_KEY": KEY,
    }


def _async_environment() -> dict[str, str]:
    return _base_environment() | {
        "EXTERNAL_AUTOMATION_ASYNC_ENABLED": "true",
        "EXTERNAL_AUTOMATION_RECEIPT_REDIS_URL": "redis://redis.example/0",
        "EXTERNAL_AUTOMATION_RECEIPT_KEY_PREFIX": "tenant:test:",
        "EXTERNAL_AUTOMATION_RECEIPT_TTL_SECONDS": "120",
        "EXTERNAL_AUTOMATION_RECEIPT_IN_PROGRESS_LEASE_SECONDS": "30",
        "EXTERNAL_AUTOMATION_WRITEBACK_CONNECT_TIMEOUT_SECONDS": "1.5",
        "EXTERNAL_AUTOMATION_WRITEBACK_TOTAL_TIMEOUT_SECONDS": "5",
        "EXTERNAL_AUTOMATION_WRITEBACK_MAX_RETRIES": "2",
    }


class RecordingLlmService:
    def __init__(self) -> None:
        self.called = False

    async def enrich(self, request: object) -> object:
        self.called = True
        return object()
