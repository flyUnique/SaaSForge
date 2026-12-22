from __future__ import annotations

import json
import pathlib
from typing import Any

from .security import sha256_json
from .state import RuntimeStateStore, now_iso


class ProviderEventInbox:
    def __init__(self, root: str | pathlib.Path) -> None:
        self.store = RuntimeStateStore(root)

    def accept(self, event: dict[str, Any]) -> dict[str, Any]:
        slot_key = ":".join([
            str(event["tenantId"]),
            str(event["sourceAppId"]),
            str(event["providerBindingDigest"]),
            str(event["sandboxId"]),
            str(event["capabilityNonceDigest"]),
            str(event["sequence"]),
        ])
        response = {
            "accepted": True,
            "providerEventId": event["providerEventId"],
            "canonicalEventDigest": event["canonicalEventDigest"],
        }
        with self.store.connect() as connection:
            existing = connection.execute(
                "SELECT provider_event_id, canonical_event_digest, response_json FROM provider_event_slots WHERE slot_key = ?",
                (slot_key,),
            ).fetchone()
            if existing is not None:
                if (existing["provider_event_id"] == event["providerEventId"]
                        and existing["canonical_event_digest"] == event["canonicalEventDigest"]):
                    return json.loads(existing["response_json"])
                return {
                    "accepted": False,
                    "reason": "SLOT_ALREADY_BOUND",
                    "providerEventId": event["providerEventId"],
                }
            connection.execute(
                """
                INSERT INTO provider_event_slots(
                    slot_key, provider_event_id, canonical_event_digest, response_json, created_at
                ) VALUES (?, ?, ?, ?, ?)
                """,
                (
                    slot_key,
                    event["providerEventId"],
                    event["canonicalEventDigest"],
                    json.dumps(response, sort_keys=True),
                    now_iso(),
                ),
            )
        return response
