import time
from collections.abc import Mapping

import httpx

from saasforge_external_automation.security.hmac import NONCE_HEADER, SIGNATURE_HEADER, TIMESTAMP_HEADER, sign_request


class SignedFunctionClient:
    """Optional Python client for local contract tests; Java remains the production caller."""

    def __init__(self, base_url: str, secret: str, timeout_seconds: float = 60.0) -> None:
        if not base_url.startswith("https://"):
            raise ValueError("function base URL must use HTTPS")
        self._base_url = base_url.rstrip("/")
        self._secret = secret
        self._timeout_seconds = timeout_seconds

    async def post(self, body: bytes, headers: Mapping[str, str] | None = None) -> httpx.Response:
        timestamp = str(int(time.time()))
        nonce = (headers or {}).get(NONCE_HEADER)
        if not nonce:
            raise ValueError("X-SaaSForge-Nonce is required")
        request_headers = {
            "Content-Type": "application/json",
            TIMESTAMP_HEADER: timestamp,
            NONCE_HEADER: nonce,
            SIGNATURE_HEADER: sign_request(self._secret, timestamp, nonce, body),
        }
        request_headers.update(headers or {})
        async with httpx.AsyncClient(timeout=self._timeout_seconds) as client:
            return await client.post(self._base_url + "/invoke", content=body, headers=request_headers)
