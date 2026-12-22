from __future__ import annotations

import json
from collections.abc import Mapping, Sequence
from typing import Any

import httpx


class LlmProtocolError(ValueError):
    """Raised when the model response cannot be parsed as a JSON object."""


class LlmOutputTruncatedError(LlmProtocolError):
    """Raised when the provider stopped before completing structured JSON."""


class LlmProviderRefusalError(LlmProtocolError):
    """Raised when the provider explicitly refused to produce content."""


class LlmContentMissingError(LlmProtocolError):
    """Raised when the provider response does not include usable content."""


class LlmHttpError(RuntimeError):
    def __init__(self, status_code: int, retryable: bool) -> None:
        super().__init__(f"AI provider request failed with HTTP {status_code}")
        self.status_code = status_code
        self.retryable = retryable


class ChatCompletionLlmClient:
    """OpenAI-compatible Chat Completions client for ai.chat-completion.

    Model name comes from the managed-function input, not from captcha LLM settings.
    """

    def __init__(
        self,
        base_url: str,
        api_key: str,
        timeout_seconds: float,
        transport: httpx.AsyncBaseTransport | None = None,
        trust_env: bool = True,
    ) -> None:
        self._endpoint = base_url.rstrip("/") + "/chat/completions"
        self._api_key = api_key
        self._timeout_seconds = timeout_seconds
        self._transport = transport
        self._trust_env = trust_env

    async def complete(
        self,
        messages: Sequence[Mapping[str, object]],
        model: str,
        temperature: float,
        max_tokens: int,
        response_schema: Mapping[str, Any] | None = None,
    ) -> tuple[dict[str, Any], str | None, int, int]:
        payload = {
            "model": model,
            "temperature": temperature,
            "max_tokens": max_tokens,
            "response_format": _response_format(response_schema),
            "messages": list(messages),
        }
        try:
            async with httpx.AsyncClient(
                timeout=self._timeout_seconds,
                transport=self._transport,
                trust_env=self._trust_env,
            ) as client:
                response = await client.post(
                    self._endpoint,
                    headers={"Authorization": "Bearer " + self._api_key},
                    json=payload,
                )
        except httpx.TimeoutException:
            raise
        except httpx.HTTPError as exc:
            raise LlmHttpError(status_code=0, retryable=True) from exc
        if response.status_code == 429 or response.status_code >= 500:
            raise LlmHttpError(status_code=response.status_code, retryable=True)
        if response.status_code < 200 or response.status_code >= 300:
            raise LlmHttpError(status_code=response.status_code, retryable=False)
        try:
            body = response.json()
        except json.JSONDecodeError as exc:
            raise LlmProtocolError("provider response body must be JSON") from exc
        content = _extract_content(body)
        usage = body.get("usage") if isinstance(body, Mapping) else {}
        prompt_tokens = _token_count(usage, "prompt_tokens")
        completion_tokens = _token_count(usage, "completion_tokens")
        request_id = body.get("id") if isinstance(body, Mapping) else None
        return content, request_id if isinstance(request_id, str) else None, prompt_tokens, completion_tokens


def _extract_content(body: object) -> dict[str, Any]:
    if not isinstance(body, Mapping):
        raise LlmProtocolError("provider response must be an object")
    choices = body.get("choices")
    if not isinstance(choices, list) or not choices:
        raise LlmProtocolError("provider response must include a choice")
    first_choice = choices[0]
    if not isinstance(first_choice, Mapping):
        raise LlmProtocolError("provider choice must be an object")
    finish_reason = first_choice.get("finish_reason")
    if isinstance(finish_reason, str) and finish_reason.lower() == "length":
        raise LlmOutputTruncatedError("provider response was truncated")
    message = first_choice.get("message")
    if not isinstance(message, Mapping):
        raise LlmProtocolError("provider response must include a message")
    refusal = message.get("refusal")
    if isinstance(refusal, str) and refusal.strip():
        raise LlmProviderRefusalError("provider refused the request")
    content = message.get("content")
    if isinstance(content, Mapping):
        return dict(content)
    if not isinstance(content, str) or not content.strip():
        raise LlmContentMissingError("provider response content is missing")
    try:
        parsed = json.loads(_json_text(content))
    except json.JSONDecodeError as exc:
        if _looks_truncated_json(exc):
            raise LlmOutputTruncatedError("provider response content was truncated") from exc
        raise LlmProtocolError("provider response content must be JSON") from exc
    if not isinstance(parsed, dict):
        raise LlmProtocolError("provider response content must be a JSON object")
    return parsed


def _looks_truncated_json(error: json.JSONDecodeError) -> bool:
    doc = error.doc.rstrip()
    if not doc:
        return False
    if error.msg.startswith("Unterminated string"):
        return True
    if error.pos >= len(doc) - 1:
        return error.msg.startswith((
            "Expecting value",
            "Expecting property name enclosed in double quotes",
            "Expecting ',' delimiter",
            "Expecting ':' delimiter",
        ))
    return False


def _response_format(response_schema: Mapping[str, Any] | None) -> dict[str, Any]:
    if response_schema:
        return {
            "type": "json_schema",
            "json_schema": {
                "name": "saasforge_structured_output",
                "schema": dict(response_schema),
            },
        }
    return {"type": "json_object"}


def _json_text(content: str) -> str:
    text = content.strip()
    if not text.startswith("```"):
        return text
    first_line_break = text.find("\n")
    if first_line_break < 0:
        return text
    body = text[first_line_break + 1 :]
    closing = body.rfind("```")
    if closing >= 0:
        body = body[:closing]
    return body.strip()


def _token_count(usage: object, key: str) -> int:
    if not isinstance(usage, Mapping):
        return 0
    value = usage.get(key, 0)
    if isinstance(value, int) and value >= 0:
        return value
    return 0
