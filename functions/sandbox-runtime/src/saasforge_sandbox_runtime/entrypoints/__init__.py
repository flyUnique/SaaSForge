from __future__ import annotations

import os
from typing import Any

from saasforge_sandbox_runtime.api import handle_operation, managed_result
from saasforge_sandbox_runtime.session_instance import (
    SESSION_INSTANCE_BACKEND,
    backend,
    trusted_physical_session_binding,
)


def handle_cloud_event(event: dict[str, Any], carrier_directory: str | object) -> dict[str, Any]:
    payload = event.get("body", event)
    invocation = payload if isinstance(payload, dict) else None
    if isinstance(invocation, dict) and "input" in invocation and isinstance(invocation["input"], dict):
        payload = invocation["input"]
    if not isinstance(payload, dict):
        raise ValueError("sandbox cloud event body must be an object")
    headers = event.get("headers")
    physical_binding = (
        trusted_physical_session_binding(headers if isinstance(headers, dict) else {})
        if (
            backend() == SESSION_INSTANCE_BACKEND
            or os.environ.get("SANDBOX_PHYSICAL_SESSION_BINDING") is not None
            or os.environ.get("SANDBOX_SESSION_ROUTING_TYPE") is not None
        )
        else None
    )
    output = handle_operation(
        payload,
        carrier_directory,
        trusted_physical_session_binding=physical_binding,
    )
    if invocation is None or "input" not in invocation:
        return output
    return managed_result(invocation, payload, output)
