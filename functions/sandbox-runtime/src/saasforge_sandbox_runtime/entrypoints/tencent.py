from __future__ import annotations

from typing import Any

from . import handle_cloud_event
from saasforge_sandbox_runtime.session_instance import configured_runtime_directory


def main_handler(event: dict[str, Any], context: Any = None, *, carrier_directory: str | object | None = None) -> dict[str, Any]:
    return handle_cloud_event(event, carrier_directory if carrier_directory is not None else configured_runtime_directory())
