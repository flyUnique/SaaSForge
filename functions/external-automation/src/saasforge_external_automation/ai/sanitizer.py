from collections.abc import Mapping


_ALLOWED_PUBLIC_FIELDS = frozenset({
    "trade_mark_number",
    "trade_mark_text",
    "status",
    "class_numbers",
    "applicant_name",
    "mark_type",
    "priority_date",
    "failure_reason",
})
_FORBIDDEN_CONCEPTS = (
    "captcha",
    "otp",
    "cookie",
    "credential",
    "password",
    "secret",
    "token",
    "apikey",
    "email",
    "phone",
    "address",
)


class LlmInputRejectedError(ValueError):
    """Raised before a forbidden or non-public value can leave the function."""

    def __init__(self) -> None:
        super().__init__("LLM_INPUT_REJECTED")


def sanitize_public_context(context: Mapping[str, object]) -> dict[str, str | list[str]]:
    """Return only explicitly allowed, simple public values for model enrichment."""
    sanitized: dict[str, str | list[str]] = {}
    for key, value in context.items():
        if not isinstance(key, str) or _contains_forbidden_concept(key):
            raise LlmInputRejectedError()
        if isinstance(value, Mapping):
            raise LlmInputRejectedError()
        if key not in _ALLOWED_PUBLIC_FIELDS:
            continue
        if isinstance(value, str):
            sanitized[key] = value
            continue
        if isinstance(value, list) and all(isinstance(item, str) for item in value):
            sanitized[key] = list(value)
            continue
        raise LlmInputRejectedError()
    return sanitized


def _contains_forbidden_concept(key: str) -> bool:
    normalized = "".join(character for character in key.lower() if character.isalnum())
    return any(concept in normalized for concept in _FORBIDDEN_CONCEPTS)
