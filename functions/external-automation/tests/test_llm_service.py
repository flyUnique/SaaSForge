import json
from typing import cast

import httpx
import pytest

from saasforge_external_automation.ai.client import OpenAiCompatibleLlmClient
from saasforge_external_automation.ai.contracts import LlmEnrichmentRequest, LlmTask
from saasforge_external_automation.ai.service import LlmEnrichmentService


@pytest.mark.asyncio
async def test_openai_compatible_client_uses_chat_completions_contract() -> None:
    captured: dict[str, object] = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured["method"] = request.method
        captured["url"] = str(request.url)
        captured["authorization"] = request.headers["Authorization"]
        captured["body"] = json.loads(request.content)
        return httpx.Response(200, json={
            "choices": [{"message": {"content": "  concise public summary  "}}],
        })

    client = OpenAiCompatibleLlmClient(
        base_url="https://llm.example/v1/",
        api_key="runtime-only-key",
        model="test-model",
        timeout_seconds=15,
        transport=httpx.MockTransport(handler),
    )

    text = await client.complete("Summarize public data.", {"trade_mark_text": "APPLE"})

    assert text == "concise public summary"
    assert captured == {
        "method": "POST",
        "url": "https://llm.example/v1/chat/completions",
        "authorization": "Bearer runtime-only-key",
        "body": {
            "model": "test-model",
            "temperature": 0,
            "max_tokens": 300,
            "messages": [
                {"role": "system", "content": "Summarize public data."},
                {"role": "user", "content": '{"trade_mark_text": "APPLE"}'},
            ],
        },
    }


@pytest.mark.asyncio
async def test_openai_compatible_client_supports_image_messages_for_captcha() -> None:
    captured: dict[str, object] = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured["authorization"] = request.headers["Authorization"]
        captured["body"] = json.loads(request.content)
        return httpx.Response(200, json={"choices": [{"message": {"content": " AB12 "}}]})

    client = OpenAiCompatibleLlmClient(
        base_url="https://llm.example/v1/",
        api_key="runtime-only-key",
        model="vision-model",
        timeout_seconds=15,
        transport=httpx.MockTransport(handler),
    )

    text = await client.complete_messages(
        [
            {"role": "system", "content": "Read the CAPTCHA."},
            {
                "role": "user",
                "content": [
                    {"type": "text", "text": "Return only the CAPTCHA text."},
                    {"type": "image_url", "image_url": {"url": "data:image/png;base64,abc"}},
                ],
            },
        ],
        max_tokens=20,
    )

    assert text == "AB12"
    assert captured["authorization"] == "Bearer runtime-only-key"
    assert captured["body"]["model"] == "vision-model"
    assert captured["body"]["max_tokens"] == 20


@pytest.mark.asyncio
async def test_enrichment_service_returns_unavailable_for_provider_failure() -> None:
    service = LlmEnrichmentService(FailingClient())

    result = await service.enrich(LlmEnrichmentRequest(
        task=LlmTask.RESULT_SUMMARY,
        public_context={"trade_mark_text": "APPLE"},
    ))

    assert result.enriched is False
    assert result.text is None
    assert result.error_code == "LLM_UNAVAILABLE"


@pytest.mark.asyncio
async def test_enrichment_service_does_not_send_rejected_input_to_provider() -> None:
    client = RecordingClient()
    service = LlmEnrichmentService(client)

    result = await service.enrich(LlmEnrichmentRequest(
        task=LlmTask.MANUAL_REVIEW_NOTE,
        public_context={"captcha_token": "must-never-leave-the-function"},
    ))

    assert client.called is False
    assert result.enriched is False
    assert result.text is None
    assert result.error_code == "LLM_INPUT_REJECTED"


@pytest.mark.asyncio
async def test_enrichment_service_rejects_unknown_task_before_calling_provider() -> None:
    client = RecordingClient()
    service = LlmEnrichmentService(client)

    result = await service.enrich(LlmEnrichmentRequest(
        task=cast(LlmTask, "CAPTCHA_SOLVE"),
        public_context={"trade_mark_text": "APPLE"},
    ))

    assert client.called is False
    assert result.enriched is False
    assert result.error_code == "LLM_INPUT_REJECTED"


class FailingClient:
    async def complete(self, system_prompt: str, user_payload: dict[str, object]) -> str:
        raise httpx.TimeoutException("provider timeout")


class RecordingClient:
    def __init__(self) -> None:
        self.called = False

    async def complete(self, system_prompt: str, user_payload: dict[str, object]) -> str:
        self.called = True
        return "unexpected"
