from __future__ import annotations

import hmac
import os
import pathlib
from typing import Any

from aiohttp import web

from . import __version__
from .api import handle_operation, managed_result
from .callback import ProviderEventInbox
from .port_proxy import CARRIER_DIRECTORY_KEY, proxy_port
from .security import RuntimeFailure
from .session_instance import (
    DEFAULT_LOCAL_RUNTIME_DIRECTORY,
    SESSION_INSTANCE_BACKEND,
    backend,
    configured_runtime_directory,
    trusted_physical_session_binding,
)


DEFAULT_CARRIER_DIRECTORY = str(DEFAULT_LOCAL_RUNTIME_DIRECTORY)
DEFAULT_HOST = "0.0.0.0"
DEFAULT_PORT = 8080
DEFAULT_MAX_BODY_BYTES = 2 * 1024 * 1024


def create_app(
        carrier_directory: str | pathlib.Path = DEFAULT_CARRIER_DIRECTORY,
        max_body_bytes: int = DEFAULT_MAX_BODY_BYTES,
) -> web.Application:
    app = web.Application(client_max_size=max_body_bytes)
    app[CARRIER_DIRECTORY_KEY] = pathlib.Path(carrier_directory).resolve()
    app.router.add_get("/healthz", _health)
    for path in (
            "/",
            "/invoke",
            "/managed-function",
            "/operations",
            "/api/v1/sandbox-runtime/operations",
            "/events",
            "/api/v1/sandbox-runtime/events",
    ):
        app.router.add_post(path, _post)
    app.router.add_route("*", "/sandbox-ports/{lease_id}/{tail:.*}", proxy_port)
    return app


async def _health(_request: web.Request) -> web.Response:
    return web.json_response({
        "ok": True,
        "service": "saasforge-sandbox-runtime",
        "version": __version__,
    })


async def _post(request: web.Request) -> web.Response:
    token = os.environ.get("SANDBOX_RUNTIME_TOKEN", "")
    authorization = request.headers.get("Authorization", "")
    if not token or not hmac.compare_digest(authorization, "Bearer " + token):
        return web.json_response(
            _error("SANDBOX_RUNTIME_UNAUTHORIZED", "valid runtime bearer token is required"),
            status=401,
        )
    try:
        document = await request.json()
        if not isinstance(document, dict):
            raise ValueError("request body must be a JSON object")
        path = request.path
        root = request.app[CARRIER_DIRECTORY_KEY]
        physical_binding = (
            trusted_physical_session_binding(request.headers)
            if (
                backend() == SESSION_INSTANCE_BACKEND
                or os.environ.get("SANDBOX_PHYSICAL_SESSION_BINDING") is not None
                or os.environ.get("SANDBOX_SESSION_ROUTING_TYPE") is not None
            )
            else None
        )
        if path in {"/", "/invoke", "/managed-function"}:
            return web.json_response(_managed_invocation(document, root, physical_binding))
        if path in {"/operations", "/api/v1/sandbox-runtime/operations"}:
            return web.json_response(
                handle_operation(
                    document,
                    root,
                    trusted_physical_session_binding=physical_binding,
                )
            )
        if path in {"/events", "/api/v1/sandbox-runtime/events"}:
            return web.json_response(ProviderEventInbox(root).accept(document))
    except RuntimeFailure as exception:
        return web.json_response(
            _error(exception.code, exception.safe_message),
            status=409,
        )
    except (ValueError, TypeError, KeyError, web.HTTPError) as exception:
        return web.json_response(
            _error("SANDBOX_RUNTIME_HTTP_BAD_REQUEST", str(exception) or "sandbox runtime request is invalid"),
            status=400,
        )
    return web.json_response(
        _error("SANDBOX_RUNTIME_HTTP_NOT_FOUND", "sandbox runtime endpoint not found"),
        status=404,
    )


def _managed_invocation(
        document: dict[str, Any],
        root: pathlib.Path,
        physical_binding: str | None,
) -> dict[str, Any]:
    command = _managed_input(document)
    output = handle_operation(
        command,
        root,
        trusted_physical_session_binding=physical_binding,
    )
    return managed_result(document, command, output)


def main() -> None:
    host = os.environ.get("SANDBOX_RUNTIME_HOST", DEFAULT_HOST)
    port = int(os.environ.get("PORT", os.environ.get("SANDBOX_RUNTIME_PORT", str(DEFAULT_PORT))))
    carrier_directory = configured_runtime_directory()
    max_body_bytes = int(
        os.environ.get("SANDBOX_RUNTIME_MAX_BODY_BYTES", str(DEFAULT_MAX_BODY_BYTES))
    )
    web.run_app(create_app(carrier_directory, max_body_bytes), host=host, port=port, print=None)


def _managed_input(document: dict[str, Any]) -> dict[str, Any]:
    if isinstance(document.get("input"), dict):
        return dict(document["input"])
    if isinstance(document.get("body"), dict) and isinstance(document["body"].get("input"), dict):
        return dict(document["body"]["input"])
    if document.get("schemaVersion") == "sandbox-function-v1":
        return dict(document)
    raise ValueError("managed function input is required")


def _error(code: str, message: str) -> dict[str, Any]:
    return {
        "schemaVersion": "v1",
        "error": {"code": code, "message": message, "retryable": False},
    }


if __name__ == "__main__":
    main()
