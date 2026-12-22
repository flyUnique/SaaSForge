from __future__ import annotations

import json
from dataclasses import dataclass
from typing import Any


@dataclass(frozen=True)
class ExtractedInvocationBody:
    body: bytes
    headers: dict[str, str]
    wrapper_type: str


class VendorEventBodyError(ValueError):
    pass


def extract_invocation_body(raw_body: bytes) -> ExtractedInvocationBody:
    """Extract the SaaSForge invocation envelope from a vendor async event body.

    Direct async events may already be the invocation envelope. Some providers,
    such as Tencent SCF, wrap the original HTTP body under a top-level `body`
    field and copy request headers into a nested `headers` object.
    """

    try:
        event = json.loads(raw_body.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise VendorEventBodyError("vendor event body must be JSON") from exc
    if not isinstance(event, dict):
        raise VendorEventBodyError("vendor event body must be a JSON object")
    if "body" not in event:
        return ExtractedInvocationBody(body=raw_body, headers={}, wrapper_type="direct")

    nested_body = event["body"]
    if isinstance(nested_body, str):
        body = nested_body.encode("utf-8")
    elif isinstance(nested_body, dict):
        body = json.dumps(nested_body, separators=(",", ":")).encode("utf-8")
    else:
        raise VendorEventBodyError("vendor event body field must be a JSON string or object")
    return ExtractedInvocationBody(
        body=body,
        headers=_normalized_nested_headers(event.get("headers")),
        wrapper_type=_wrapper_type(event),
    )


def _normalized_nested_headers(headers: Any) -> dict[str, str]:
    if headers is None:
        return {}
    if not isinstance(headers, dict):
        raise VendorEventBodyError("vendor event headers field must be an object")
    return {str(key).lower(): str(value) for key, value in headers.items()}


def _wrapper_type(event: dict[str, Any]) -> str:
    if "httpMethod" in event or "queryString" in event:
        return "tencent_scf"
    return "body_wrapper"
