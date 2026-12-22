from __future__ import annotations

import base64
import json
from collections.abc import Mapping, Sequence
from typing import Any

import httpx
import pytest

from saasforge_external_automation.chat_completion.client import (
    ChatCompletionLlmClient,
    LlmContentMissingError,
    LlmHttpError,
    LlmOutputTruncatedError,
    LlmProtocolError,
    LlmProviderRefusalError,
)
from saasforge_external_automation.chat_completion.executor import ChatCompletionExecutor
from saasforge_external_automation.api.request_handler import ExternalAutomationHandler


PROMPT = "Summarize the secret document: CLASSIFIED-PROMPT"
API_KEY = "sk-must-not-appear"
KEY = base64.b64encode(b"x" * 32).decode()


class _FakeClient:
    def __init__(self, result: tuple[dict[str, Any], str | None, int, int] | BaseException) -> None:
        self._result = result

    async def complete(
        self,
        messages: Sequence[Mapping[str, object]],
        model: str,
        temperature: float,
        max_tokens: int,
        response_schema: Mapping[str, Any] | None,
    ) -> tuple[dict[str, Any], str | None, int, int]:
        del messages, model, temperature, max_tokens, response_schema
        if isinstance(self._result, BaseException):
            raise self._result
        return self._result


def _envelope(
    function_code: str = "ai.chat-completion",
    invocation_mode: str = "SYNC",
    input_overrides: dict[str, object] | None = None,
) -> bytes:
    payload_input: dict[str, object] = {
        "modelProfileCode": "structured-default",
        "model": "qwen2.5-72b",
        "temperature": 0.2,
        "maxTokens": 2000,
        "timeoutMillis": 60000,
        "messages": [
            {"role": "system", "content": "Return JSON only."},
            {"role": "user", "content": PROMPT},
        ],
    }
    if input_overrides:
        payload_input.update(input_overrides)
    return json.dumps(
        {
            "schemaVersion": "v1",
            "functionCode": function_code,
            "invocationCode": "inv-00000000000001",
            "invocationMode": invocation_mode,
            "jobId": "ai-inv-00000000000001",
            "issuedAt": "2026-08-20T03:00:00Z",
            "expiresAt": "2026-08-20T03:01:00Z",
            "input": payload_input,
        },
        separators=(",", ":"),
    ).encode("utf-8")


def _handler(client: _FakeClient, allowed_models: frozenset[str] | None = None) -> ExternalAutomationHandler:
    return ExternalAutomationHandler(
        KEY,
        chat_completion_executor=ChatCompletionExecutor(client, allowed_models=allowed_models),
    )


@pytest.mark.asyncio
async def test_valid_sync_envelope_returns_completed_content() -> None:
    handler = _handler(_FakeClient(({"summary": "ok"}, "chatcmpl-123", 10, 4)))

    status, result = await handler.handle(_envelope(), {})

    assert status == 200
    assert result["executionStatus"] == "COMPLETED"
    assert result["output"]["content"]["summary"] == "ok"
    assert result["output"]["providerRequestId"] == "chatcmpl-123"
    assert PROMPT not in json.dumps(result)
    assert API_KEY not in json.dumps(result)


@pytest.mark.asyncio
async def test_async_mode_is_input_invalid() -> None:
    handler = _handler(_FakeClient(({"summary": "ok"}, None, 0, 0)))

    status, result = await handler.handle(_envelope(invocation_mode="ASYNC"), {})

    assert status == 200
    assert result["error"]["code"] == "INPUT_INVALID"
    assert result["error"]["retryable"] is False


@pytest.mark.asyncio
async def test_model_not_in_allowlist_is_rejected() -> None:
    handler = _handler(_FakeClient(({"summary": "ok"}, None, 0, 0)), allowed_models=frozenset({"allowed-model"}))

    status, result = await handler.handle(_envelope(), {})

    assert status == 200
    assert result["error"]["code"] == "AI_MODEL_NOT_ALLOWED"
    assert result["error"]["retryable"] is False


@pytest.mark.asyncio
async def test_http_429_is_retryable() -> None:
    handler = _handler(_FakeClient(LlmHttpError(status_code=429, retryable=True)))

    status, result = await handler.handle(_envelope(), {})

    assert status == 200
    assert result["error"]["code"] == "AI_PROVIDER_HTTP_429"
    assert result["error"]["retryable"] is True


@pytest.mark.asyncio
async def test_credential_override_keys_are_rejected() -> None:
    handler = _handler(_FakeClient(({"summary": "ok"}, None, 0, 0)))

    status, result = await handler.handle(
        _envelope(input_overrides={"apiKey": API_KEY, "baseUrl": "https://evil.example"}),
        {},
    )

    assert status == 200
    assert result["error"]["code"] == "INPUT_INVALID"
    assert result["error"]["retryable"] is False
    assert API_KEY not in json.dumps(result)


@pytest.mark.asyncio
async def test_timeout_is_retryable() -> None:
    handler = _handler(_FakeClient(httpx.TimeoutException("timed out")))

    status, result = await handler.handle(_envelope(), {})

    assert status == 200
    assert result["error"]["code"] == "AI_PROVIDER_TIMEOUT"
    assert result["error"]["retryable"] is True


@pytest.mark.asyncio
async def test_output_truncation_is_retryable() -> None:
    handler = _handler(_FakeClient(LlmOutputTruncatedError("provider response was truncated")))

    status, result = await handler.handle(_envelope(), {})

    assert status == 200
    assert result["error"]["code"] == "AI_PROVIDER_OUTPUT_TRUNCATED"
    assert result["error"]["retryable"] is True


@pytest.mark.asyncio
async def test_provider_refusal_is_not_protocol_error() -> None:
    handler = _handler(_FakeClient(LlmProviderRefusalError("safety refusal")))

    status, result = await handler.handle(_envelope(), {})

    assert status == 200
    assert result["error"]["code"] == "AI_PROVIDER_REFUSAL"
    assert result["error"]["retryable"] is False


@pytest.mark.asyncio
async def test_missing_content_is_retryable() -> None:
    handler = _handler(_FakeClient(LlmContentMissingError("missing content")))

    status, result = await handler.handle(_envelope(), {})

    assert status == 200
    assert result["error"]["code"] == "AI_PROVIDER_CONTENT_MISSING"
    assert result["error"]["retryable"] is True


@pytest.mark.asyncio
async def test_non_json_model_content_is_protocol_error() -> None:
    handler = _handler(_FakeClient(LlmProtocolError("provider response content must be JSON")))

    status, result = await handler.handle(_envelope(), {})

    assert status == 200
    assert result["error"]["code"] == "AI_PROVIDER_PROTOCOL_ERROR"
    assert result["error"]["retryable"] is False


@pytest.mark.asyncio
async def test_missing_executor_fails_without_using_site_llm() -> None:
    handler = ExternalAutomationHandler(KEY)

    status, result = await handler.handle(_envelope(), {})

    assert status == 200
    assert result["error"]["code"] == "AI_FUNCTION_LLM_UNAVAILABLE"
    assert result["error"]["retryable"] is False


@pytest.mark.asyncio
async def test_real_client_maps_length_finish_reason_to_retryable_truncation() -> None:
    def transport(_: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200,
            json={
                "choices": [{
                    "finish_reason": "length",
                    "message": {"content": "{\"matches\": ["},
                }],
            },
        )

    client = ChatCompletionLlmClient("https://llm.example/v1", "runtime-key", 15, httpx.MockTransport(transport))

    with pytest.raises(LlmOutputTruncatedError):
        await client.complete([], "doubao-seed", 0, 10, None)


@pytest.mark.asyncio
async def test_real_client_accepts_structured_object_content() -> None:
    def transport(_: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200,
            json={
                "id": "chatcmpl-object",
                "choices": [{"message": {"content": {"matches": []}}}],
                "usage": {"prompt_tokens": 3, "completion_tokens": 4},
            },
        )

    client = ChatCompletionLlmClient("https://llm.example/v1", "runtime-key", 15, httpx.MockTransport(transport))

    content, request_id, prompt_tokens, completion_tokens = await client.complete([], "doubao-seed", 0, 10, None)

    assert content == {"matches": []}
    assert request_id == "chatcmpl-object"
    assert prompt_tokens == 3
    assert completion_tokens == 4


@pytest.mark.asyncio
async def test_real_client_maps_refusal_to_provider_refusal() -> None:
    def transport(_: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200,
            json={"choices": [{"message": {"refusal": "Cannot comply.", "content": ""}}]},
        )

    client = ChatCompletionLlmClient("https://llm.example/v1", "runtime-key", 15, httpx.MockTransport(transport))

    with pytest.raises(LlmProviderRefusalError):
        await client.complete([], "doubao-seed", 0, 10, None)


@pytest.mark.asyncio
async def test_real_client_maps_missing_content_to_retryable_missing_content() -> None:
    def transport(_: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json={"choices": [{"message": {}}]})

    client = ChatCompletionLlmClient("https://llm.example/v1", "runtime-key", 15, httpx.MockTransport(transport))

    with pytest.raises(LlmContentMissingError):
        await client.complete([], "doubao-seed", 0, 10, None)


@pytest.mark.asyncio
async def test_real_client_can_disable_environment_proxy_trust(monkeypatch: pytest.MonkeyPatch) -> None:
    observed: dict[str, object] = {}

    class CapturingAsyncClient:
        def __init__(self, **kwargs: object) -> None:
            observed.update(kwargs)

        async def __aenter__(self) -> "CapturingAsyncClient":
            return self

        async def __aexit__(self, *_: object) -> None:
            return None

        async def post(self, _: str, **__: object) -> httpx.Response:
            return httpx.Response(
                200,
                json={
                    "id": "chatcmpl-trust-env",
                    "choices": [{"message": {"content": {"ok": True}}}],
                    "usage": {"prompt_tokens": 1, "completion_tokens": 1},
                },
            )

    monkeypatch.setattr(httpx, "AsyncClient", CapturingAsyncClient)
    client = ChatCompletionLlmClient("https://llm.example/v1", "runtime-key", 15, trust_env=False)

    content, request_id, _, _ = await client.complete([], "doubao-seed", 0, 10, None)

    assert content == {"ok": True}
    assert request_id == "chatcmpl-trust-env"
    assert observed["trust_env"] is False
