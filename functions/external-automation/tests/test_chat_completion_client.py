from __future__ import annotations

import json

import httpx
import pytest

from saasforge_external_automation.chat_completion.client import (
    ChatCompletionLlmClient,
    LlmHttpError,
    LlmProtocolError,
)


@pytest.mark.asyncio
async def test_complete_posts_chat_completions_and_parses_json_object() -> None:
    captured: dict[str, object] = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured["url"] = str(request.url)
        captured["authorization"] = request.headers.get("Authorization")
        captured["body"] = json.loads(request.content)
        return httpx.Response(
            200,
            json={
                "id": "chatcmpl-123",
                "choices": [{"message": {"content": '{"summary":"ok"}'}}],
                "usage": {"prompt_tokens": 12, "completion_tokens": 4},
            },
        )

    client = ChatCompletionLlmClient(
        base_url="https://llm.example.invalid/v1",
        api_key="secret-key",
        timeout_seconds=5,
        transport=httpx.MockTransport(handler),
    )

    content, request_id, prompt_tokens, completion_tokens = await client.complete(
        [{"role": "user", "content": "hello"}],
        "qwen2.5-72b",
        0.2,
        2000,
        None,
    )

    assert str(captured["url"]).endswith("/chat/completions")
    assert captured["authorization"] == "Bearer secret-key"
    assert captured["body"]["model"] == "qwen2.5-72b"
    assert captured["body"]["response_format"] == {"type": "json_object"}
    assert content == {"summary": "ok"}
    assert request_id == "chatcmpl-123"
    assert prompt_tokens == 12
    assert completion_tokens == 4


@pytest.mark.asyncio
async def test_complete_sends_json_schema_response_format_when_schema_is_available() -> None:
    captured: dict[str, object] = {}
    schema = {
        "type": "object",
        "properties": {"summary": {"type": "string"}},
        "required": ["summary"],
        "additionalProperties": False,
    }

    def handler(request: httpx.Request) -> httpx.Response:
        captured["body"] = json.loads(request.content)
        return httpx.Response(
            200,
            json={"choices": [{"message": {"content": '{"summary":"ok"}'}}]},
        )

    client = ChatCompletionLlmClient(
        base_url="https://llm.example.invalid/v1",
        api_key="secret-key",
        timeout_seconds=5,
        transport=httpx.MockTransport(handler),
    )

    await client.complete(
        [{"role": "user", "content": "hello"}],
        "qwen2.5-72b",
        0.2,
        2000,
        schema,
    )

    assert captured["body"]["response_format"] == {
        "type": "json_schema",
        "json_schema": {
            "name": "saasforge_structured_output",
            "schema": schema,
        },
    }


@pytest.mark.asyncio
async def test_complete_parses_fenced_json_object_content() -> None:
    client = ChatCompletionLlmClient(
        base_url="https://llm.example.invalid/v1",
        api_key="secret-key",
        timeout_seconds=5,
        transport=httpx.MockTransport(
            lambda request: httpx.Response(
                200,
                json={"choices": [{"message": {"content": '```json\n{"summary":"ok"}\n```'}}]},
            )
        ),
    )

    content, _, _, _ = await client.complete(
        [{"role": "user", "content": "hello"}],
        "qwen2.5-72b",
        0,
        16,
        None,
    )

    assert content == {"summary": "ok"}


@pytest.mark.asyncio
async def test_complete_rejects_non_json_content() -> None:
    client = ChatCompletionLlmClient(
        base_url="https://llm.example.invalid/v1",
        api_key="secret-key",
        timeout_seconds=5,
        transport=httpx.MockTransport(
            lambda request: httpx.Response(200, json={"choices": [{"message": {"content": "not-json"}}]})
        ),
    )

    with pytest.raises(LlmProtocolError):
        await client.complete([{"role": "user", "content": "hello"}], "qwen2.5-72b", 0, 16, None)


@pytest.mark.asyncio
async def test_complete_maps_http_429_to_retryable_error() -> None:
    client = ChatCompletionLlmClient(
        base_url="https://llm.example.invalid/v1",
        api_key="secret-key",
        timeout_seconds=5,
        transport=httpx.MockTransport(lambda request: httpx.Response(429, json={"error": "rate limited"})),
    )

    with pytest.raises(LlmHttpError) as exc_info:
        await client.complete([{"role": "user", "content": "hello"}], "qwen2.5-72b", 0, 16, None)

    assert exc_info.value.status_code == 429
    assert exc_info.value.retryable is True
