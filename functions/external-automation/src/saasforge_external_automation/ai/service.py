import logging
from collections.abc import Mapping
from typing import Protocol

import httpx

from saasforge_external_automation.ai.contracts import (
    LlmEnrichmentRequest,
    LlmEnrichmentResult,
    LlmTask,
)
from saasforge_external_automation.ai.sanitizer import LlmInputRejectedError, sanitize_public_context
from saasforge_external_automation.infrastructure.observability import event, exception_event


LOGGER = logging.getLogger("saasforge_external_automation.ai.service")


class LlmCompletionClient(Protocol):
    async def complete(self, system_prompt: str, user_payload: Mapping[str, object]) -> str:
        """Return the provider's text response."""


_SYSTEM_PROMPTS = {
    LlmTask.RESULT_SUMMARY: (
        "Summarize only the public trade mark search data supplied by the user. "
        "Do not infer or request personal, credential, verification, or CAPTCHA data."
    ),
    LlmTask.RESULT_CLASSIFICATION: (
        "Classify only the public trade mark search data supplied by the user. "
        "Do not infer or request personal, credential, verification, or CAPTCHA data."
    ),
    LlmTask.MANUAL_REVIEW_NOTE: (
        "Draft a concise manual-review note using only the public trade mark search data supplied by the user. "
        "Do not infer or request personal, credential, verification, or CAPTCHA data."
    ),
}


class LlmEnrichmentService:
    """Best-effort enrichment that never changes the primary automation result."""

    def __init__(self, client: LlmCompletionClient) -> None:
        self._client = client

    async def enrich(self, request: LlmEnrichmentRequest) -> LlmEnrichmentResult:
        if not isinstance(request.task, LlmTask):
            event(LOGGER, "llm_enrichment_rejected", logging.WARNING)
            return LlmEnrichmentResult(
                enriched=False,
                text=None,
                error_code="LLM_INPUT_REJECTED",
            )
        try:
            public_context = sanitize_public_context(request.public_context)
        except LlmInputRejectedError:
            event(LOGGER, "llm_enrichment_rejected", logging.WARNING, task=request.task.value)
            return LlmEnrichmentResult(
                enriched=False,
                text=None,
                error_code="LLM_INPUT_REJECTED",
            )
        event(
            LOGGER,
            "llm_enrichment_started",
            task=request.task.value,
            context_field_count=len(public_context),
        )
        try:
            text = await self._client.complete(
                _SYSTEM_PROMPTS[request.task],
                {"task": request.task.value, "context": public_context},
            )
        except (httpx.HTTPError, ValueError, TypeError, KeyError, IndexError):
            exception_event(LOGGER, "llm_enrichment_failed", task=request.task.value)
            return LlmEnrichmentResult(
                enriched=False,
                text=None,
                error_code="LLM_UNAVAILABLE",
            )
        event(LOGGER, "llm_enrichment_completed", task=request.task.value, text_length=len(text))
        return LlmEnrichmentResult(enriched=True, text=text)
