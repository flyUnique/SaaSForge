import logging
import re
from dataclasses import dataclass
from typing import Protocol

import httpx

from saasforge_external_automation.infrastructure.observability import event, exception_event


LOGGER = logging.getLogger("saasforge_external_automation.ai.captcha_solver")


@dataclass(frozen=True)
class CaptchaSolveResult:
    solved: bool
    text: str | None
    error_code: str | None = None


class CaptchaSolver(Protocol):
    async def solve(self, image_data_url: str) -> CaptchaSolveResult:
        """Return CAPTCHA text or a stable failure code."""


class DisabledCaptchaSolver:
    async def solve(self, image_data_url: str) -> CaptchaSolveResult:
        del image_data_url
        event(LOGGER, "captcha_solver_disabled")
        return CaptchaSolveResult(solved=False, text=None, error_code="CAPTCHA_SOLVER_DISABLED")


class LlmCaptchaClient(Protocol):
    async def complete_messages(self, messages: list[dict[str, object]], max_tokens: int) -> str:
        """Return the model's text response for chat messages."""


class LlmCaptchaSolver:
    def __init__(self, client: LlmCaptchaClient) -> None:
        self._client = client

    async def solve(self, image_data_url: str) -> CaptchaSolveResult:
        if not image_data_url.startswith("data:image/"):
            event(LOGGER, "captcha_input_rejected", logging.WARNING)
            return CaptchaSolveResult(solved=False, text=None, error_code="CAPTCHA_INPUT_REJECTED")
        event(LOGGER, "captcha_solver_started")
        try:
            text = await self._client.complete_messages(
                [
                    {
                        "role": "system",
                        "content": (
                            "You are a CAPTCHA reader. Read only the CAPTCHA challenge characters "
                            "shown in the image. Reply with those characters alone: uppercase "
                            "letters and digits, length 3 to 8. Do not explain."
                        ),
                    },
                    {
                        "role": "user",
                        "content": [
                            {
                                "type": "text",
                                "text": "CAPTCHA text only (3-8 alphanumeric characters, no spaces or punctuation).",
                            },
                            {"type": "image_url", "image_url": {"url": image_data_url}},
                        ],
                    },
                ],
                max_tokens=32,
            )
        except (httpx.HTTPError, ValueError, TypeError, KeyError, IndexError):
            exception_event(LOGGER, "captcha_solver_unavailable")
            return CaptchaSolveResult(solved=False, text=None, error_code="CAPTCHA_SOLVER_UNAVAILABLE")
        normalized = _normalize_captcha_text(text)
        if normalized is None:
            event(
                LOGGER,
                "captcha_output_rejected",
                logging.WARNING,
                normalized_length=len("".join(character for character in text.upper() if character.isalnum())),
            )
            return CaptchaSolveResult(solved=False, text=None, error_code="CAPTCHA_OUTPUT_REJECTED")
        event(LOGGER, "captcha_solver_completed", normalized_length=len(normalized))
        return CaptchaSolveResult(solved=True, text=normalized)


def _normalize_captcha_text(text: str) -> str | None:
    compact = "".join(character for character in text.upper() if character.isalnum())
    if 3 <= len(compact) <= 8:
        return compact
    # Models sometimes wrap the answer in a short sentence; prefer an explicit token.
    candidates = re.findall(r"[A-Z0-9]{3,8}", text.upper())
    if not candidates:
        return None
    # Prefer mid-length tokens typical of text captchas.
    candidates.sort(key=lambda value: (abs(len(value) - 5), len(value)))
    return candidates[0]
