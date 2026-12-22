from __future__ import annotations

import json
import logging
import sys
import traceback
from collections.abc import Mapping
from dataclasses import asdict, dataclass
from datetime import UTC, datetime
from typing import Any


_VALID_LEVELS = {"DEBUG", "INFO", "WARNING", "ERROR", "CRITICAL"}
_SENSITIVE_FIELD_PARTS = (
    "password",
    "lease",
    "captcha",
    "cookie",
    "authorization",
    "token",
    "api_key",
    "secret",
    "payload",
    "body",
    "response",
    "checkpoint",
    "pending",
    "url_query",
    "identity",
    "passport",
    "hkid",
)


@dataclass(frozen=True)
class InvocationLogContext:
    job_id: str
    site_code: str
    operation_code: str
    operation_version: str

    @classmethod
    def from_request(cls, request: Any) -> "InvocationLogContext":
        return cls(
            job_id=str(request.job_id),
            site_code=str(request.site_code),
            operation_code=str(request.operation_code),
            operation_version=str(request.operation_version),
        )

    def fields(self) -> dict[str, str]:
        return asdict(self)


class _JsonFormatter(logging.Formatter):
    def format(self, record: logging.LogRecord) -> str:
        payload: dict[str, object] = {
            "timestamp": datetime.fromtimestamp(record.created, UTC).isoformat().replace("+00:00", "Z"),
            "level": record.levelname,
            "logger": record.name,
            "event": record.getMessage(),
        }
        fields = getattr(record, "structured_fields", None)
        if isinstance(fields, Mapping):
            payload.update(fields)
        return json.dumps(payload, ensure_ascii=False, separators=(",", ":"))


def configure_logging(
    level: str,
    logger: logging.Logger | None = None,
    stream: Any | None = None,
) -> logging.Logger:
    normalized_level = level.upper()
    if normalized_level not in _VALID_LEVELS:
        raise ValueError("log level must be DEBUG, INFO, WARNING, ERROR, or CRITICAL")
    target = logger or logging.getLogger("saasforge_external_automation")
    target.handlers.clear()
    handler = logging.StreamHandler(stream or sys.stdout)
    handler.setFormatter(_JsonFormatter())
    target.addHandler(handler)
    target.setLevel(normalized_level)
    target.propagate = False
    return target


def event(logger: logging.Logger, name: str, level: int = logging.INFO, **fields: object) -> None:
    safe_fields, redacted_field_count = _safe_fields(fields)
    if redacted_field_count:
        safe_fields["redacted_field_count"] = redacted_field_count
    logger.log(level, name, extra={"structured_fields": safe_fields})


def exception_event(logger: logging.Logger, name: str, **fields: object) -> None:
    exception_type, _, trace = sys.exc_info()
    stack = []
    if trace is not None:
        stack = [
            {"file": frame.filename, "function": frame.name, "line": frame.lineno}
            for frame in traceback.extract_tb(trace)
        ]
    event(
        logger,
        name,
        logging.ERROR,
        **fields,
        exception_type=exception_type.__name__ if exception_type is not None else "UnknownException",
        stack=stack,
    )


def _safe_fields(fields: Mapping[str, object]) -> tuple[dict[str, object], int]:
    safe_fields: dict[str, object] = {}
    redacted_field_count = 0
    for name, value in fields.items():
        if _is_sensitive_name(name) or not _is_safe_value(value):
            redacted_field_count += 1
            continue
        safe_fields[name] = value
    return safe_fields, redacted_field_count


def _is_sensitive_name(name: str) -> bool:
    normalized_name = name.lower()
    return normalized_name in {"credential", "credential_json", "credential_binding"} or any(
        part in normalized_name for part in _SENSITIVE_FIELD_PARTS
    )


def _is_safe_value(value: object) -> bool:
    if value is None or isinstance(value, str | int | float | bool):
        return True
    if isinstance(value, list):
        return all(_is_safe_value(item) for item in value)
    if isinstance(value, dict):
        return all(
            isinstance(key, str) and not _is_sensitive_name(key) and _is_safe_value(item)
            for key, item in value.items()
        )
    return False
