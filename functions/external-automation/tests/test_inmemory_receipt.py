from __future__ import annotations

import asyncio

import pytest

from saasforge_external_automation.application.invocation_service import ReceiptClaimKind
from saasforge_external_automation.infrastructure.inmemory_receipt import InMemoryExecutionReceiptStore


@pytest.mark.asyncio
async def test_concurrent_first_claims_produce_one_claimed() -> None:
    store = InMemoryExecutionReceiptStore(now_epoch=lambda: 100)

    claims = await asyncio.gather(*[
        store.claim("invocation-00001", "sha256:same", 300)
        for _ in range(8)
    ])

    assert [claim.kind for claim in claims].count(ReceiptClaimKind.CLAIMED) == 1
    assert [claim.kind for claim in claims].count(ReceiptClaimKind.IN_PROGRESS) == 7


@pytest.mark.asyncio
async def test_writeback_pending_and_completed_states_match_receipt_contract() -> None:
    store = InMemoryExecutionReceiptStore(now_epoch=lambda: 100)
    stored_result = b'{"result":"safe"}'

    assert (await store.claim("invocation-00001", "sha256:one", 300)).kind is ReceiptClaimKind.CLAIMED
    assert (await store.claim("invocation-00001", "sha256:two", 300)).kind is ReceiptClaimKind.DIGEST_CONFLICT
    await store.mark_writeback_pending("invocation-00001", "sha256:one", stored_result, 900)

    pending = await store.claim("invocation-00001", "sha256:one", 300)

    assert pending.kind is ReceiptClaimKind.WRITEBACK_PENDING
    assert pending.stored_result == stored_result

    await store.mark_completed("invocation-00001", "sha256:one", 900)

    assert (await store.claim("invocation-00001", "sha256:one", 300)).kind is ReceiptClaimKind.COMPLETED
    assert (await store.claim("invocation-00001", "sha256:two", 300)).kind is ReceiptClaimKind.DIGEST_CONFLICT


@pytest.mark.asyncio
async def test_expired_in_progress_lease_can_be_reclaimed() -> None:
    now = 100
    store = InMemoryExecutionReceiptStore(now_epoch=lambda: now)

    assert (await store.claim("invocation-00001", "sha256:one", 5)).kind is ReceiptClaimKind.CLAIMED
    now = 106

    assert (await store.claim("invocation-00001", "sha256:one", 5)).kind is ReceiptClaimKind.CLAIMED
