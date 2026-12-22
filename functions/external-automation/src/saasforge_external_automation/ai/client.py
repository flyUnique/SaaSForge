import json
import logging
import time
from collections.abc import Mapping

import httpx

from saasforge_external_automation.infrastructure.observability import event, exception_event


LOGGER = logging.getLogger("saasforge_external_automation.ai.client")


class OpenAiCompatibleLlmClient:
    """Small adapter for the OpenAI-compatible chat completions endpoint."""

    def __init__(
        self,
        base_url: str,
        api_key: str,
        model: str,
        timeout_seconds: float,
        transport: httpx.AsyncBaseTransport | None = None,
    ) -> None:
        self._endpoint = base_url.rstrip("/") + "/chat/completions"
        self._api_key = api_key
        self._model = model
        self._timeout_seconds = timeout_seconds
        self._transport = transport

    async def complete(self, system_prompt: str, user_payload: Mapping[str, object]) -> str:
        return await self.complete_messages(
            [
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": json.dumps(user_payload, ensure_ascii=False)},
            ],
            max_tokens=300,
        )

    async def complete_messages(self, messages: list[Mapping[str, object]], max_tokens: int = 300) -> str:
        started_at = time.perf_counter()
        event(
            LOGGER,
            "llm_request_started",
            provider="openai_compatible",
            message_count=len(messages),
            max_tokens=max_tokens,
        )
        payload = {
            "model": self._model,
            "temperature": 0,
            "max_tokens": max_tokens,
            "messages": messages,
        }
        try:
            async with httpx.AsyncClient(
                timeout=self._timeout_seconds,
                transport=self._transport,
            ) as client:
                response = await client.post(
                    self._endpoint,
                    headers={"Authorization": "Bearer " + self._api_key},
                    json=payload,
                )
            response.raise_for_status()
            content = _extract_content(response.json())
        except (httpx.HTTPError, ValueError, TypeError, KeyError, IndexError):
            exception_event(LOGGER, "llm_request_failed", provider="openai_compatible")
            raise
        event(
            LOGGER,
            "llm_request_completed",
            provider="openai_compatible",
            status_code=response.status_code,
            duration_ms=round((time.perf_counter() - started_at) * 1000),
            content_length=len(content),
        )
        return content


def _extract_content(body: object) -> str:
    if not isinstance(body, Mapping):
        raise ValueError("provider response must be an object")
    choices = body.get("choices")
    if not isinstance(choices, list) or not choices:
        raise ValueError("provider response must include a choice")
    first_choice = choices[0]
    if not isinstance(first_choice, Mapping):
        raise ValueError("provider choice must be an object")
    message = first_choice.get("message")
    if not isinstance(message, Mapping):
        raise ValueError("provider response must include a message")
    content = message.get("content")
    if not isinstance(content, str):
        raise ValueError("provider response content must be text")
    return content.strip()[:1000]
