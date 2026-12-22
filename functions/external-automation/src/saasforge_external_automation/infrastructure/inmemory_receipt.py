from __future__ import annotations

import asyncio
import threading
import time
from collections.abc import Callable
from dataclasses import dataclass

from saasforge_external_automation.application.invocation_service import ReceiptClaim, normalize_receipt_ttl


@dataclass
class _ReceiptEntry:
    digest: str
    state: str
    expires_at_epoch: int
    lease_until_epoch: int | None = None
    stored_result: bytes | None = None


class InMemoryExecutionReceiptStore:
    """Process-local receipt store for manual async tests.

    This store is intentionally not durable and not shared across function
    instances. Production async invocation should use Redis.
    """

    def __init__(self, now_epoch: Callable[[], int] | None = None) -> None:
        self._now_epoch = now_epoch or (lambda: int(time.time()))
        self._entries: dict[str, _ReceiptEntry] = {}
        self._lock = threading.Lock()

    async def claim(self, invocation_code: str, request_digest: str, ttl_seconds: int) -> ReceiptClaim:
        return await asyncio.to_thread(self._claim_sync, invocation_code, request_digest, ttl_seconds)

    async def mark_writeback_pending(
        self,
        invocation_code: str,
        request_digest: str,
        stored_result: bytes,
        ttl_seconds: int,
    ) -> None:
        await asyncio.to_thread(
            self._mark_writeback_pending_sync,
            invocation_code,
            request_digest,
            stored_result,
            ttl_seconds,
        )

    async def mark_completed(self, invocation_code: str, request_digest: str, ttl_seconds: int) -> None:
        await asyncio.to_thread(self._mark_completed_sync, invocation_code, request_digest, ttl_seconds)

    def _claim_sync(self, invocation_code: str, request_digest: str, ttl_seconds: int) -> ReceiptClaim:
        if not invocation_code:
            raise ValueError("invocation_code is required")
        ttl = normalize_receipt_ttl(ttl_seconds)
        now = self._now_epoch()
        with self._lock:
            self._remove_if_expired(invocation_code, now)
            current = self._entries.get(invocation_code)
            if current is None:
                self._entries[invocation_code] = _ReceiptEntry(
                    digest=request_digest,
                    state="IN_PROGRESS",
                    expires_at_epoch=now + ttl,
                    lease_until_epoch=now + ttl,
                )
                return ReceiptClaim.claimed()
            if current.digest != request_digest:
                return ReceiptClaim.digest_conflict()
            if current.state == "IN_PROGRESS":
                if (current.lease_until_epoch or 0) <= now:
                    current.lease_until_epoch = now + ttl
                    current.expires_at_epoch = max(current.expires_at_epoch, now + ttl)
                    return ReceiptClaim.claimed()
                return ReceiptClaim.in_progress()
            if current.state == "WRITEBACK_PENDING":
                return ReceiptClaim.writeback_pending(current.stored_result or b"")
            if current.state == "COMPLETED":
                return ReceiptClaim.completed()
            return ReceiptClaim.digest_conflict()

    def _mark_writeback_pending_sync(
        self,
        invocation_code: str,
        request_digest: str,
        stored_result: bytes,
        ttl_seconds: int,
    ) -> None:
        now = self._now_epoch()
        with self._lock:
            self._remove_if_expired(invocation_code, now)
            current = self._entries.get(invocation_code)
            if current is None or current.digest != request_digest:
                raise ValueError("receipt digest conflict")
            current.state = "WRITEBACK_PENDING"
            current.lease_until_epoch = None
            current.stored_result = stored_result
            current.expires_at_epoch = max(current.expires_at_epoch, now + normalize_receipt_ttl(ttl_seconds))

    def _mark_completed_sync(self, invocation_code: str, request_digest: str, ttl_seconds: int) -> None:
        now = self._now_epoch()
        with self._lock:
            self._remove_if_expired(invocation_code, now)
            current = self._entries.get(invocation_code)
            if current is None or current.digest != request_digest:
                raise ValueError("receipt digest conflict")
            current.state = "COMPLETED"
            current.lease_until_epoch = None
            current.stored_result = None
            current.expires_at_epoch = max(current.expires_at_epoch, now + normalize_receipt_ttl(ttl_seconds))

    def _remove_if_expired(self, invocation_code: str, now_epoch: int) -> None:
        current = self._entries.get(invocation_code)
        if current is not None and current.expires_at_epoch <= now_epoch:
            self._entries.pop(invocation_code, None)
