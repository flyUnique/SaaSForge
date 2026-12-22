import asyncio
import json
import logging
import time
from enum import StrEnum
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit

from saasforge_external_automation.api.request_handler import ExternalAutomationHandler
from saasforge_external_automation.api.vendor_event import VendorEventBodyError, extract_invocation_body
from saasforge_external_automation.infrastructure.observability import event, exception_event


LOGGER = logging.getLogger("saasforge_external_automation.api.http_server")
MAX_BODY_BYTES = 256 * 1024


class RequestKind(StrEnum):
    VENDOR_INVOKE = "VENDOR_INVOKE"
    INITIALIZE = "INITIALIZE"


POST_PATHS = {
    "/invoke": RequestKind.VENDOR_INVOKE,
    "/event-invoke": RequestKind.VENDOR_INVOKE,
    "/initialize": RequestKind.INITIALIZE,
    "/init": RequestKind.INITIALIZE,
}


def _safe_request_path(raw_path: str) -> str:
    path = urlsplit(raw_path).path
    return path if path in POST_PATHS else "unmatched"


def create_server(handler: ExternalAutomationHandler, host: str, port: int) -> ThreadingHTTPServer:
    """Dependency-free HTTP adapter for a container-based cloud function."""

    class RequestHandler(BaseHTTPRequestHandler):
        def do_POST(self) -> None:  # noqa: N802
            started_at = time.perf_counter()
            request_path = _safe_request_path(self.path)
            request_kind = POST_PATHS.get(request_path)
            if request_kind is None:
                event(LOGGER, "http_request_rejected", logging.WARNING, path=request_path, status=404)
                self._send_json(404, {"code": "NOT_FOUND", "message": "request path is not supported"})
                return
            try:
                length = int(self.headers.get("Content-Length", "0"))
                if length > MAX_BODY_BYTES:
                    event(LOGGER, "http_request_rejected", logging.WARNING, path=request_path, status=413)
                    self.rfile.read(length)
                    self._send_json(413, {"code": "PAYLOAD_TOO_LARGE", "message": "request payload is too large"})
                    return
                event(LOGGER, "http_request_received", path=request_path, content_length=length)
                body = self.rfile.read(length)
                headers = _normalized_headers(self.headers.items())
                if request_kind is RequestKind.INITIALIZE:
                    status, response = asyncio.run(handler.handle_initialize())
                else:
                    invocation_body = body
                    invocation_headers = headers
                    if request_path == "/event-invoke":
                        extracted = extract_invocation_body(body)
                        invocation_body = extracted.body
                        invocation_headers = headers | extracted.headers
                        event(
                            LOGGER,
                            "vendor_event_body_extracted",
                            wrapper_type=extracted.wrapper_type,
                            extracted_body_length=len(invocation_body),
                            nested_header_count=len(extracted.headers),
                        )
                    status, response = asyncio.run(
                        handler.handle_envelope(
                            invocation_body,
                            invocation_headers,
                            _runtime_request_id(invocation_headers),
                        )
                    )
                self._send_json(status, response)
                event(
                    LOGGER,
                    "http_request_completed",
                    path=request_path,
                    status=status,
                    duration_ms=round((time.perf_counter() - started_at) * 1000),
                )
            except (ValueError, VendorEventBodyError):
                event(
                    LOGGER,
                    "http_request_rejected",
                    logging.WARNING,
                    path=request_path,
                    status=400,
                    duration_ms=round((time.perf_counter() - started_at) * 1000),
                )
                self._send_json(400, {"code": "BAD_REQUEST", "message": "request is malformed"})
            except Exception:
                exception_event(
                    LOGGER,
                    "http_request_failed",
                    path=request_path,
                    duration_ms=round((time.perf_counter() - started_at) * 1000),
                )
                self._send_json(500, {"code": "INTERNAL_ERROR", "message": "request failed"})

        def do_GET(self) -> None:  # noqa: N802
            self._reject_method()

        def do_HEAD(self) -> None:  # noqa: N802
            self._reject_method()

        def do_OPTIONS(self) -> None:  # noqa: N802
            self._reject_method()

        def do_PUT(self) -> None:  # noqa: N802
            self._reject_method()

        def do_PATCH(self) -> None:  # noqa: N802
            self._reject_method()

        def do_DELETE(self) -> None:  # noqa: N802
            self._reject_method()

        def _reject_method(self) -> None:
            event(LOGGER, "http_request_rejected", logging.WARNING, path=_safe_request_path(self.path), status=405)
            self._send_json(405, {"code": "METHOD_NOT_ALLOWED", "message": "request method is not supported"})

        def _send_json(self, status: int, response: dict[str, object]) -> None:
            encoded = json.dumps(response, separators=(",", ":")).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(encoded)))
            self.end_headers()
            self.wfile.write(encoded)

        def log_message(self, format: str, *args: object) -> None:
            return

    return ThreadingHTTPServer((host, port), RequestHandler)


def serve(handler: ExternalAutomationHandler, host: str, port: int) -> None:
    create_server(handler, host, port).serve_forever()


def _normalized_headers(headers: object) -> dict[str, str]:
    return {str(key).lower(): str(value) for key, value in headers}


def _runtime_request_id(headers: dict[str, str]) -> str | None:
    for header_name in ("x-fc-request-id", "x-scf-request-id", "x-cff-request-id"):
        request_id = headers.get(header_name)
        if request_id:
            return request_id
    return None
