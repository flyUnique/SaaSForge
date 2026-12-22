from __future__ import annotations

import asyncio
import json
import threading

import pytest

from saasforge_external_automation.application.invocation_service import ReceiptClaimKind
from saasforge_external_automation.infrastructure.redis_receipt import RedisExecutionReceiptStore


@pytest.mark.asyncio
async def test_concurrent_first_claims_produce_one_claimed() -> None:
    redis = _FakeRedis()
    store = RedisExecutionReceiptStore(redis, now_epoch=lambda: 100)

    claims = await asyncio.gather(*[
        store.claim("invocation-00001", "sha256:same", 300)
        for _ in range(8)
    ])

    assert [claim.kind for claim in claims].count(ReceiptClaimKind.CLAIMED) == 1
    assert [claim.kind for claim in claims].count(ReceiptClaimKind.IN_PROGRESS) == 7


@pytest.mark.asyncio
async def test_same_invocation_different_digest_conflicts_in_every_state() -> None:
    redis = _FakeRedis()
    store = RedisExecutionReceiptStore(redis, now_epoch=lambda: 100)

    assert (await store.claim("invocation-00001", "sha256:one", 300)).kind is ReceiptClaimKind.CLAIMED
    assert (await store.claim("invocation-00001", "sha256:two", 300)).kind is ReceiptClaimKind.DIGEST_CONFLICT

    stored_result = b'{"result":"safe"}'
    await store.mark_writeback_pending("invocation-00001", "sha256:one", stored_result, 900)
    assert (await store.claim("invocation-00001", "sha256:two", 300)).kind is ReceiptClaimKind.DIGEST_CONFLICT

    await store.mark_completed("invocation-00001", "sha256:one", 900)
    assert (await store.claim("invocation-00001", "sha256:two", 300)).kind is ReceiptClaimKind.DIGEST_CONFLICT


@pytest.mark.asyncio
async def test_writeback_pending_returns_stored_result_as_plaintext_json() -> None:
    redis = _FakeRedis()
    store = RedisExecutionReceiptStore(redis, now_epoch=lambda: 100)
    plaintext = b'{"outcome":"VERIFIED","summary":"result-marker"}'

    await store.claim("invocation-00001", "sha256:one", 300)
    await store.mark_writeback_pending("invocation-00001", "sha256:one", plaintext, 900)

    claim = await store.claim("invocation-00001", "sha256:one", 300)

    assert claim.kind is ReceiptClaimKind.WRITEBACK_PENDING
    assert claim.stored_result == plaintext
    dumped = redis.dump("saasforge:external-automation:receipt:invocation-00001")
    assert b"VERIFIED" in dumped
    assert b"result-marker" in dumped


@pytest.mark.asyncio
async def test_completed_removes_stored_result_and_subsequent_claims_complete() -> None:
    redis = _FakeRedis()
    store = RedisExecutionReceiptStore(redis, now_epoch=lambda: 100)
    stored_result = b'{"result":"safe"}'

    await store.claim("invocation-00001", "sha256:one", 300)
    await store.mark_writeback_pending("invocation-00001", "sha256:one", stored_result, 900)
    await store.mark_completed("invocation-00001", "sha256:one", 900)
    claim = await store.claim("invocation-00001", "sha256:one", 300)

    assert claim.kind is ReceiptClaimKind.COMPLETED
    stored = redis.hgetall("saasforge:external-automation:receipt:invocation-00001")
    assert "result" not in stored


@pytest.mark.asyncio
async def test_expired_in_progress_lease_can_be_reclaimed_without_losing_digest() -> None:
    now = 100
    redis = _FakeRedis()
    store = RedisExecutionReceiptStore(redis, now_epoch=lambda: now)

    assert (await store.claim("invocation-00001", "sha256:one", 5)).kind is ReceiptClaimKind.CLAIMED
    now = 106
    assert (await store.claim("invocation-00001", "sha256:one", 5)).kind is ReceiptClaimKind.CLAIMED

    stored = redis.hgetall("saasforge:external-automation:receipt:invocation-00001")
    assert stored["digest"] == "sha256:one"
    assert stored["state"] == "IN_PROGRESS"


@pytest.mark.asyncio
async def test_receipt_ttl_is_extended_for_writeback_window() -> None:
    redis = _FakeRedis()
    store = RedisExecutionReceiptStore(redis, now_epoch=lambda: 100)
    stored_result = b'{"result":"safe"}'

    await store.claim("invocation-00001", "sha256:one", 300)
    await store.mark_writeback_pending("invocation-00001", "sha256:one", stored_result, 1_800)

    assert redis.ttl("saasforge:external-automation:receipt:invocation-00001") >= 1_800


class _FakeRedis:
    def __init__(self) -> None:
        self._hashes: dict[str, dict[str, str]] = {}
        self._ttls: dict[str, int] = {}
        self._lock = threading.Lock()

    def eval(self, script: str, keys_count: int, key: str, *args):
        assert keys_count == 1
        with self._lock:
            if "-- claim-receipt" in script:
                return self._claim(key, *args)
            if "-- mark-writeback-pending" in script:
                return self._mark_writeback_pending(key, *args)
            if "-- mark-completed" in script:
                return self._mark_completed(key, *args)
            raise AssertionError("unknown script")

    def hgetall(self, key: str) -> dict[str, str]:
        with self._lock:
            return dict(self._hashes.get(key, {}))

    def dump(self, key: str) -> bytes:
        with self._lock:
            return json.dumps(self._hashes.get(key, {}), sort_keys=True).encode("utf-8")

    def ttl(self, key: str) -> int:
        with self._lock:
            return self._ttls.get(key, -2)

    def _claim(self, key: str, digest: str, now_epoch: int, lease_until_epoch: int, ttl_seconds: int):
        current = self._hashes.get(key)
        if current is None:
            self._hashes[key] = {
                "digest": digest,
                "state": "IN_PROGRESS",
                "leaseUntilEpoch": str(lease_until_epoch),
            }
            self._ttls[key] = ttl_seconds
            return ["CLAIMED"]
        if current.get("digest") != digest:
            return ["DIGEST_CONFLICT"]
        state = current.get("state")
        if state == "IN_PROGRESS":
            if int(current.get("leaseUntilEpoch", "0")) <= int(now_epoch):
                current["leaseUntilEpoch"] = str(lease_until_epoch)
                self._ttls[key] = max(self._ttls.get(key, 0), ttl_seconds)
                return ["CLAIMED"]
            return ["IN_PROGRESS"]
        if state == "WRITEBACK_PENDING":
            return ["WRITEBACK_PENDING", current.get("result", "")]
        if state == "COMPLETED":
            return ["COMPLETED"]
        raise AssertionError(f"unknown state {state}")

    def _mark_writeback_pending(
        self,
        key: str,
        digest: str,
        result: str,
        ttl_seconds: int,
    ):
        current = self._hashes.get(key)
        if current is None or current.get("digest") != digest:
            return ["DIGEST_CONFLICT"]
        current.update({
            "state": "WRITEBACK_PENDING",
            "result": result,
        })
        current.pop("leaseUntilEpoch", None)
        self._ttls[key] = max(self._ttls.get(key, 0), ttl_seconds)
        return ["WRITEBACK_PENDING"]

    def _mark_completed(self, key: str, digest: str, completed_at_epoch: int, ttl_seconds: int):
        current = self._hashes.get(key)
        if current is None or current.get("digest") != digest:
            return ["DIGEST_CONFLICT"]
        current.update({
            "state": "COMPLETED",
            "completedAtEpoch": str(completed_at_epoch),
        })
        current.pop("result", None)
        current.pop("leaseUntilEpoch", None)
        self._ttls[key] = max(self._ttls.get(key, 0), ttl_seconds)
        return ["COMPLETED"]
