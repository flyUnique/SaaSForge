from __future__ import annotations

from collections.abc import Mapping, Sequence
from typing import Any, Protocol

import httpx

from saasforge_external_automation.chat_completion.client import (
    LlmContentMissingError,
    LlmHttpError,
    LlmOutputTruncatedError,
    LlmProtocolError,
    LlmProviderRefusalError,
)

FUNCTION_CODE = "ai.chat-completion"
FORBIDDEN_INPUT_KEYS = frozenset({"apiKey", "baseUrl", "tenantId", "userId"})


class ChatCompletionError(Exception):
    def __init__(self, code: str, message: str, retryable: bool) -> None:
        super().__init__(message)
        self.code = code
        self.message = message
        self.retryable = retryable


class ChatCompletionClient(Protocol):
    async def complete(
        self,
        messages: Sequence[Mapping[str, object]],
        model: str,
        temperature: float,
        max_tokens: int,
        response_schema: Mapping[str, Any] | None,
    ) -> tuple[dict[str, Any], str | None, int, int]: ...


class ChatCompletionExecutor:
    def __init__(self, client: ChatCompletionClient, allowed_models: frozenset[str] | None = None) -> None:
        self._client = client
        self._allowed_models = allowed_models or frozenset()

    async def execute(self, input_payload: Mapping[str, Any]) -> dict[str, Any]:
        try:
            model, messages, temperature, max_tokens, response_schema = _validated_input(input_payload)
        except ValueError as exc:
            raise ChatCompletionError("INPUT_INVALID", str(exc), False) from exc
        if self._allowed_models and model not in self._allowed_models:
            raise ChatCompletionError("AI_MODEL_NOT_ALLOWED", "model is not allowed", False)
        try:
            content, provider_request_id, prompt_tokens, completion_tokens = await self._client.complete(
                messages,
                model,
                temperature,
                max_tokens,
                response_schema,
            )
        except LlmOutputTruncatedError as exc:
            raise ChatCompletionError("AI_PROVIDER_OUTPUT_TRUNCATED", "AI provider response was truncated", True) from exc
        except LlmProviderRefusalError as exc:
            raise ChatCompletionError("AI_PROVIDER_REFUSAL", "AI provider refused the request", False) from exc
        except LlmContentMissingError as exc:
            raise ChatCompletionError("AI_PROVIDER_CONTENT_MISSING", "AI provider response content is missing", True) from exc
        except LlmProtocolError as exc:
            raise ChatCompletionError("AI_PROVIDER_PROTOCOL_ERROR", "AI provider response is invalid", False) from exc
        except LlmHttpError as exc:
            raise ChatCompletionError(_http_error_code(exc), "AI provider request failed", exc.retryable) from exc
        except httpx.TimeoutException as exc:
            raise ChatCompletionError("AI_PROVIDER_TIMEOUT", "AI provider request timed out", True) from exc
        except httpx.HTTPError as exc:
            raise ChatCompletionError("AI_PROVIDER_NETWORK_ERROR", "AI provider request failed", True) from exc
        return {
            "content": content,
            "providerRequestId": provider_request_id,
            "promptTokens": prompt_tokens,
            "completionTokens": completion_tokens,
        }


def _validated_input(input_payload: Mapping[str, Any]) -> tuple[str, list[Mapping[str, object]], float, int, Mapping[str, Any] | None]:
    for forbidden in FORBIDDEN_INPUT_KEYS:
        if forbidden in input_payload:
            raise ValueError("input must not include credential or identity override fields")
    model = input_payload.get("model")
    if not isinstance(model, str) or not model.strip():
        raise ValueError("model is required")
    messages = input_payload.get("messages")
    if not isinstance(messages, list) or not messages:
        raise ValueError("messages is required")
    temperature = _optional_float(input_payload.get("temperature"), 0.0)
    max_tokens = _optional_int(input_payload.get("maxTokens"), 1)
    if max_tokens < 1:
        raise ValueError("maxTokens must be positive")
    response_schema = input_payload.get("responseSchema")
    if response_schema is not None and not isinstance(response_schema, Mapping):
        raise ValueError("responseSchema must be an object")
    return model.strip(), messages, temperature, max_tokens, response_schema


def _optional_float(value: object, default: float) -> float:
    if value is None:
        return default
    if isinstance(value, bool) or not isinstance(value, int | float):
        raise ValueError("temperature is invalid")
    return float(value)


def _optional_int(value: object, default: int) -> int:
    if value is None:
        return default
    if isinstance(value, bool) or not isinstance(value, int):
        raise ValueError("maxTokens is invalid")
    return value


def _http_error_code(error: LlmHttpError) -> str:
    if error.status_code <= 0:
        return "AI_PROVIDER_NETWORK_ERROR"
    return f"AI_PROVIDER_HTTP_{error.status_code}"
