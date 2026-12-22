import pytest

from saasforge_external_automation.ai.sanitizer import (
    LlmInputRejectedError,
    sanitize_public_context,
)


def test_sanitize_public_context_keeps_only_explicitly_allowed_public_fields() -> None:
    sanitized = sanitize_public_context({
        "trade_mark_number": "301104722",
        "trade_mark_text": "APPLE",
        "status": "Application Divided",
        "class_numbers": ["14", "16", "25"],
        "applicant_name": "Apple Inc.",
        "internal_trace_id": "must-not-be-forwarded",
    })

    assert sanitized == {
        "trade_mark_number": "301104722",
        "trade_mark_text": "APPLE",
        "status": "Application Divided",
        "class_numbers": ["14", "16", "25"],
        "applicant_name": "Apple Inc.",
    }


@pytest.mark.parametrize("context", [
    {"captcha_token": "secret"},
    {"otp": "123456"},
    {"customer_phone": "+852 1234 5678"},
    {"trade_mark_text": {"nested": "value"}},
    {"class_numbers": [14, "16"]},
])
def test_sanitize_public_context_rejects_sensitive_or_non_scalar_input(context: dict[str, object]) -> None:
    with pytest.raises(LlmInputRejectedError, match="LLM_INPUT_REJECTED"):
        sanitize_public_context(context)
