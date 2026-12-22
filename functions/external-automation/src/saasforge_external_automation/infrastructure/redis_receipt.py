from __future__ import annotations

import asyncio
import time
from collections.abc import Callable
from typing import Any

from saasforge_external_automation.application.invocation_service import (
    ReceiptClaim,
    ReceiptClaimKind,
    normalize_receipt_ttl,
)


_CLAIM_SCRIPT = """
-- claim-receipt
local key = KEYS[1]
local digest = ARGV[1]
local nowEpoch = tonumber(ARGV[2])
local leaseUntilEpoch = tonumber(ARGV[3])
local ttlSeconds = tonumber(ARGV[4])

if redis.call('EXISTS', key) == 0 then
  redis.call('HSET', key, 'digest', digest, 'state', 'IN_PROGRESS', 'leaseUntilEpoch', tostring(leaseUntilEpoch))
  redis.call('EXPIRE', key, ttlSeconds)
  return {'CLAIMED'}
end

if redis.call('HGET', key, 'digest') ~= digest then
  return {'DIGEST_CONFLICT'}
end

local state = redis.call('HGET', key, 'state')
if state == 'IN_PROGRESS' then
  local lease = tonumber(redis.call('HGET', key, 'leaseUntilEpoch') or '0')
  if lease <= nowEpoch then
    redis.call('HSET', key, 'state', 'IN_PROGRESS', 'leaseUntilEpoch', tostring(leaseUntilEpoch))
    redis.call('EXPIRE', key, ttlSeconds)
    return {'CLAIMED'}
  end
  return {'IN_PROGRESS'}
end

if state == 'WRITEBACK_PENDING' then
  return {'WRITEBACK_PENDING', redis.call('HGET', key, 'result') or ''}
end

if state == 'COMPLETED' then
  return {'COMPLETED'}
end

return {'DIGEST_CONFLICT'}
"""

_MARK_WRITEBACK_PENDING_SCRIPT = """
-- mark-writeback-pending
local key = KEYS[1]
local digest = ARGV[1]
local result = ARGV[2]
local ttlSeconds = tonumber(ARGV[3])

if redis.call('EXISTS', key) == 0 or redis.call('HGET', key, 'digest') ~= digest then
  return {'DIGEST_CONFLICT'}
end

redis.call('HSET', key, 'state', 'WRITEBACK_PENDING', 'result', result)
redis.call('HDEL', key, 'leaseUntilEpoch')
redis.call('EXPIRE', key, ttlSeconds)
return {'WRITEBACK_PENDING'}
"""

_MARK_COMPLETED_SCRIPT = """
-- mark-completed
local key = KEYS[1]
local digest = ARGV[1]
local completedAtEpoch = ARGV[2]
local ttlSeconds = tonumber(ARGV[3])

if redis.call('EXISTS', key) == 0 or redis.call('HGET', key, 'digest') ~= digest then
  return {'DIGEST_CONFLICT'}
end

redis.call('HSET', key, 'state', 'COMPLETED', 'completedAtEpoch', completedAtEpoch)
redis.call('HDEL', key, 'result', 'leaseUntilEpoch')
redis.call('EXPIRE', key, ttlSeconds)
return {'COMPLETED'}
"""


class RedisExecutionReceiptStore:
    def __init__(
        self,
        client_or_url: Any,
        *,
        key_prefix: str = "saasforge:external-automation:receipt:",
        now_epoch: Callable[[], int] | None = None,
    ) -> None:
        if isinstance(client_or_url, str):
            if not client_or_url:
                raise ValueError("receipt Redis URL is required")
            try:
                import redis
            except ImportError as exc:
                raise RuntimeError("redis package is required for the receipt store") from exc
            self._client = redis.Redis.from_url(client_or_url, decode_responses=True)
        else:
            self._client = client_or_url
        self._key_prefix = key_prefix
        self._now_epoch = now_epoch or (lambda: int(time.time()))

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
        ttl = normalize_receipt_ttl(ttl_seconds)
        now = self._now_epoch()
        result = self._client.eval(
            _CLAIM_SCRIPT,
            1,
            self._key(invocation_code),
            request_digest,
            now,
            now + ttl,
            ttl,
        )
        return _claim_from_result(result)

    def _mark_writeback_pending_sync(
        self,
        invocation_code: str,
        request_digest: str,
        stored_result: bytes,
        ttl_seconds: int,
    ) -> None:
        result = self._client.eval(
            _MARK_WRITEBACK_PENDING_SCRIPT,
            1,
            self._key(invocation_code),
            request_digest,
            stored_result.decode("utf-8"),
            normalize_receipt_ttl(ttl_seconds),
        )
        _raise_if_conflict(result)

    def _mark_completed_sync(self, invocation_code: str, request_digest: str, ttl_seconds: int) -> None:
        result = self._client.eval(
            _MARK_COMPLETED_SCRIPT,
            1,
            self._key(invocation_code),
            request_digest,
            self._now_epoch(),
            normalize_receipt_ttl(ttl_seconds),
        )
        _raise_if_conflict(result)

    def _key(self, invocation_code: str) -> str:
        if not invocation_code:
            raise ValueError("invocation_code is required")
        return self._key_prefix + invocation_code


def _claim_from_result(result: Any) -> ReceiptClaim:
    parts = [_text(part) for part in result]
    kind = ReceiptClaimKind(parts[0])
    if kind is ReceiptClaimKind.CLAIMED:
        return ReceiptClaim.claimed()
    if kind is ReceiptClaimKind.IN_PROGRESS:
        return ReceiptClaim.in_progress()
    if kind is ReceiptClaimKind.WRITEBACK_PENDING:
        return ReceiptClaim.writeback_pending(parts[1].encode("utf-8"))
    if kind is ReceiptClaimKind.COMPLETED:
        return ReceiptClaim.completed()
    return ReceiptClaim.digest_conflict()


def _raise_if_conflict(result: Any) -> None:
    parts = [_text(part) for part in result]
    if parts[0] == ReceiptClaimKind.DIGEST_CONFLICT.value:
        raise ValueError("receipt digest conflict")


def _text(value: Any) -> str:
    if isinstance(value, bytes):
        return value.decode("utf-8")
    return str(value)
