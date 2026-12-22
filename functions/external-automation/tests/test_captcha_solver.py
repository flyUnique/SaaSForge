import pytest

from saasforge_external_automation.ai.captcha_solver import (
    CaptchaSolveResult,
    DisabledCaptchaSolver,
    LlmCaptchaSolver,
)


@pytest.mark.asyncio
async def test_disabled_solver_returns_unavailable() -> None:
    result = await DisabledCaptchaSolver().solve("data:image/png;base64,abc")

    assert result == CaptchaSolveResult(solved=False, text=None, error_code="CAPTCHA_SOLVER_DISABLED")


@pytest.mark.asyncio
async def test_llm_captcha_solver_sends_image_through_unified_client() -> None:
    client = RecordingCaptchaClient(" A B 1 2 ")
    solver = LlmCaptchaSolver(client)

    result = await solver.solve("data:image/png;base64,abc")

    assert result == CaptchaSolveResult(solved=True, text="AB12", error_code=None)
    assert client.max_tokens == 32
    assert client.messages[0]["role"] == "system"
    assert "CAPTCHA reader" in str(client.messages[0]["content"])
    assert client.messages[1]["content"][1] == {
        "type": "image_url",
        "image_url": {"url": "data:image/png;base64,abc"},
    }


@pytest.mark.asyncio
async def test_llm_captcha_solver_extracts_token_from_verbose_response() -> None:
    client = RecordingCaptchaClient("The CAPTCHA text is AB12X.")
    solver = LlmCaptchaSolver(client)

    result = await solver.solve("data:image/png;base64,abc")

    assert result == CaptchaSolveResult(solved=True, text="AB12X", error_code=None)


@pytest.mark.asyncio
async def test_solver_rejects_non_image_data_url() -> None:
    solver = LlmCaptchaSolver(RecordingCaptchaClient("unexpected"))

    result = await solver.solve("data:text/plain;base64,abc")

    assert result.solved is False
    assert result.error_code == "CAPTCHA_INPUT_REJECTED"


class RecordingCaptchaClient:
    def __init__(self, text: str) -> None:
        self.text = text
        self.messages = None
        self.max_tokens = None

    async def complete_messages(self, messages, max_tokens: int) -> str:
        self.messages = messages
        self.max_tokens = max_tokens
        return self.text
