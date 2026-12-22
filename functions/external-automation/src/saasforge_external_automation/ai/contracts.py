from dataclasses import dataclass
from enum import StrEnum
from typing import Mapping


class LlmTask(StrEnum):
    """The only enrichment tasks permitted at the external-model boundary."""

    RESULT_SUMMARY = "RESULT_SUMMARY"
    RESULT_CLASSIFICATION = "RESULT_CLASSIFICATION"
    MANUAL_REVIEW_NOTE = "MANUAL_REVIEW_NOTE"


@dataclass(frozen=True)
class LlmEnrichmentRequest:
    task: LlmTask
    public_context: Mapping[str, object]


@dataclass(frozen=True)
class LlmEnrichmentResult:
    enriched: bool
    text: str | None
    error_code: str | None = None
