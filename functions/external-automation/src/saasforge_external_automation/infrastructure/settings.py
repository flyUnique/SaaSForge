from dataclasses import dataclass, field
from typing import Mapping
from urllib.parse import urlparse


@dataclass(frozen=True)
class LlmSettings:
    base_url: str
    api_key: str = field(repr=False)
    model: str
    timeout_seconds: float = 15.0


@dataclass(frozen=True)
class AsyncInvocationSettings:
    receipt_store: str
    receipt_redis_url: str | None
    receipt_key_prefix: str
    receipt_ttl_seconds: int
    receipt_in_progress_lease_seconds: int
    writeback_connect_timeout_seconds: float
    writeback_total_timeout_seconds: float
    writeback_max_retries: int


@dataclass(frozen=True)
class ChatCompletionSettings:
    base_url: str
    api_key: str = field(repr=False)
    timeout_seconds: float = 50.0
    allowed_models: frozenset[str] = field(default_factory=frozenset)
    trust_env: bool = True


@dataclass(frozen=True)
class FunctionSettings:
    transport_encryption_key: str
    host: str
    port: int
    llm: LlmSettings | None = None
    chat_completion: ChatCompletionSettings | None = None
    replay_redis_enabled: bool = False
    replay_redis_url: str | None = None
    async_invocation: AsyncInvocationSettings | None = None
    log_level: str = "INFO"

    @classmethod
    def from_environment(cls, environ: Mapping[str, str]) -> "FunctionSettings":
        replay_redis_enabled = environ.get("EXTERNAL_AUTOMATION_REPLAY_REDIS_ENABLED") == "true"
        replay_redis_url = environ.get("EXTERNAL_AUTOMATION_REPLAY_REDIS_URL") or None
        if replay_redis_enabled and replay_redis_url is None:
            raise RuntimeError("EXTERNAL_AUTOMATION_REPLAY_REDIS_URL is required")
        log_level = environ.get("EXTERNAL_AUTOMATION_LOG_LEVEL", "INFO").upper()
        if log_level not in {"DEBUG", "INFO", "WARNING", "ERROR", "CRITICAL"}:
            raise RuntimeError("EXTERNAL_AUTOMATION_LOG_LEVEL is invalid")
        return cls(
            transport_encryption_key=_require(environ, "EXTERNAL_AUTOMATION_FUNCTION_TRANSPORT_ENCRYPTION_KEY"),
            host=environ.get("HOST", "0.0.0.0"),
            port=int(environ.get("PORT", "9000")),
            llm=_optional_llm_settings(environ),
            chat_completion=_optional_chat_completion_settings(environ),
            replay_redis_enabled=replay_redis_enabled,
            replay_redis_url=replay_redis_url,
            async_invocation=_optional_async_invocation_settings(environ),
            log_level=log_level,
        )


def _require(environ: Mapping[str, str], variable_name: str) -> str:
    value = environ.get(variable_name)
    if not value:
        raise RuntimeError(variable_name + " is required")
    return value


def _optional_llm_settings(environ: Mapping[str, str]) -> LlmSettings | None:
    names = (
        "EXTERNAL_AUTOMATION_LLM_BASE_URL",
        "EXTERNAL_AUTOMATION_LLM_API_KEY",
        "EXTERNAL_AUTOMATION_LLM_MODEL",
    )
    configured = {name: environ.get(name) for name in names}
    if all(not value for value in configured.values()):
        return None
    for name, value in configured.items():
        if not value:
            raise RuntimeError(name + " is required")
    timeout_seconds = float(environ.get("EXTERNAL_AUTOMATION_LLM_TIMEOUT_SECONDS", "15"))
    if timeout_seconds <= 0:
        raise RuntimeError("EXTERNAL_AUTOMATION_LLM_TIMEOUT_SECONDS must be positive")
    return LlmSettings(
        base_url=str(configured["EXTERNAL_AUTOMATION_LLM_BASE_URL"]),
        api_key=str(configured["EXTERNAL_AUTOMATION_LLM_API_KEY"]),
        model=str(configured["EXTERNAL_AUTOMATION_LLM_MODEL"]),
        timeout_seconds=timeout_seconds,
    )


def _optional_chat_completion_settings(environ: Mapping[str, str]) -> ChatCompletionSettings | None:
    base_url = (environ.get("AI_FUNCTION_LLM_BASE_URL") or "").strip()
    api_key = (environ.get("AI_FUNCTION_LLM_API_KEY") or "").strip()
    if not base_url and not api_key:
        return None
    if not base_url or not api_key:
        raise RuntimeError("AI_FUNCTION_LLM_BASE_URL and AI_FUNCTION_LLM_API_KEY are required together")
    parsed = urlparse(base_url)
    if parsed.scheme.lower() not in {"http", "https"}:
        raise RuntimeError("AI_FUNCTION_LLM_BASE_URL must use http or https")
    if not parsed.netloc:
        raise RuntimeError("AI_FUNCTION_LLM_BASE_URL must include host")
    timeout_seconds = float(environ.get("AI_FUNCTION_LLM_TIMEOUT_SECONDS", "50"))
    if timeout_seconds <= 0:
        raise RuntimeError("AI_FUNCTION_LLM_TIMEOUT_SECONDS must be positive")
    allowed_models = frozenset(
        model.strip()
        for model in (environ.get("AI_FUNCTION_ALLOWED_MODELS") or "").split(",")
        if model.strip()
    )
    trust_env = _optional_bool(environ, "AI_FUNCTION_LLM_TRUST_ENV", True)
    return ChatCompletionSettings(
        base_url=base_url.rstrip("/"),
        api_key=api_key,
        timeout_seconds=timeout_seconds,
        allowed_models=allowed_models,
        trust_env=trust_env,
    )


def _optional_async_invocation_settings(environ: Mapping[str, str]) -> AsyncInvocationSettings | None:
    if environ.get("EXTERNAL_AUTOMATION_ASYNC_ENABLED") != "true":
        return None
    receipt_store = environ.get("EXTERNAL_AUTOMATION_RECEIPT_STORE", "redis").strip().lower()
    if receipt_store not in {"redis", "inmemory"}:
        raise RuntimeError("EXTERNAL_AUTOMATION_RECEIPT_STORE must be redis or inmemory")
    receipt_redis_url = None
    if receipt_store == "redis":
        receipt_redis_url = _require(environ, "EXTERNAL_AUTOMATION_RECEIPT_REDIS_URL")
    receipt_key_prefix = environ.get(
        "EXTERNAL_AUTOMATION_RECEIPT_KEY_PREFIX",
        "saasforge:external-automation:receipt:",
    )
    receipt_ttl_seconds = _optional_int(environ, "EXTERNAL_AUTOMATION_RECEIPT_TTL_SECONDS", 7200)
    receipt_in_progress_lease_seconds = _optional_int(
        environ,
        "EXTERNAL_AUTOMATION_RECEIPT_IN_PROGRESS_LEASE_SECONDS",
        300,
    )
    writeback_connect_timeout_seconds = _optional_float(
        environ,
        "EXTERNAL_AUTOMATION_WRITEBACK_CONNECT_TIMEOUT_SECONDS",
        2.0,
    )
    writeback_total_timeout_seconds = _optional_float(
        environ,
        "EXTERNAL_AUTOMATION_WRITEBACK_TOTAL_TIMEOUT_SECONDS",
        5.0,
    )
    writeback_max_retries = _optional_int(environ, "EXTERNAL_AUTOMATION_WRITEBACK_MAX_RETRIES", 2)
    if receipt_in_progress_lease_seconds <= 0 or receipt_ttl_seconds <= 0:
        raise RuntimeError("receipt TTL settings must be positive")
    if writeback_connect_timeout_seconds <= 0 or writeback_total_timeout_seconds <= 0:
        raise RuntimeError("writeback timeout settings must be positive")
    if writeback_max_retries < 0:
        raise RuntimeError("EXTERNAL_AUTOMATION_WRITEBACK_MAX_RETRIES must not be negative")
    minimum_receipt_ttl = receipt_in_progress_lease_seconds + int(
        writeback_total_timeout_seconds * (writeback_max_retries + 1)
    )
    if receipt_ttl_seconds < minimum_receipt_ttl:
        raise RuntimeError("EXTERNAL_AUTOMATION_RECEIPT_TTL_SECONDS is too short")
    return AsyncInvocationSettings(
        receipt_store=receipt_store,
        receipt_redis_url=receipt_redis_url,
        receipt_key_prefix=receipt_key_prefix,
        receipt_ttl_seconds=receipt_ttl_seconds,
        receipt_in_progress_lease_seconds=receipt_in_progress_lease_seconds,
        writeback_connect_timeout_seconds=writeback_connect_timeout_seconds,
        writeback_total_timeout_seconds=writeback_total_timeout_seconds,
        writeback_max_retries=writeback_max_retries,
    )


def _optional_int(environ: Mapping[str, str], variable_name: str, default: int) -> int:
    value = environ.get(variable_name)
    if value is None or value == "":
        return default
    try:
        return int(value)
    except ValueError as exc:
        raise RuntimeError(variable_name + " must be an integer") from exc


def _optional_bool(environ: Mapping[str, str], variable_name: str, default: bool) -> bool:
    value = environ.get(variable_name)
    if value is None or value == "":
        return default
    normalized = value.strip().lower()
    if normalized == "true":
        return True
    if normalized == "false":
        return False
    raise RuntimeError(variable_name + " must be true or false")


def _optional_float(environ: Mapping[str, str], variable_name: str, default: float) -> float:
    value = environ.get(variable_name)
    if value is None or value == "":
        return default
    try:
        return float(value)
    except ValueError as exc:
        raise RuntimeError(variable_name + " must be a number") from exc
