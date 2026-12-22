from __future__ import annotations

import base64
import copy
import hashlib
import json
import pathlib
import sys
from datetime import UTC, datetime, timedelta

import pytest

from saasforge_sandbox_runtime.api import handle_operation
from saasforge_sandbox_runtime.callback import ProviderEventInbox
from saasforge_sandbox_runtime.contracts import operation_codes


DIGEST_A = "sha256:" + "a" * 64
DIGEST_B = "sha256:" + "b" * 64
DIGEST_C = "sha256:" + "c" * 64
DIGEST_D = "sha256:" + "d" * 64
DIGEST_E = "sha256:" + "e" * 64


def test_create_inspect_and_duplicate_request_reuse_the_persisted_session(tmp_path: pathlib.Path) -> None:
    create = envelope("SANDBOX_CREATE", payload={"ttlSeconds": 600})

    first = handle_operation(create, tmp_path)
    second = handle_operation(copy.deepcopy(create), tmp_path)
    inspected = handle_operation(envelope("SANDBOX_INSPECT"), tmp_path)

    assert first["status"] == "SUCCEEDED"
    assert second == first
    assert inspected["result"]["reference"] == first["result"]["reference"]
    assert inspected["result"]["providerScopeTag"] == "provider-scope-tag-7001"
    assert "sessionUpdate" in first
    assert "encryptionPrivateKey" not in json.dumps(first)


def test_same_idempotency_key_with_different_digest_is_rejected(tmp_path: pathlib.Path) -> None:
    first = envelope("SANDBOX_CREATE", idempotency_key="create-7001", digest=DIGEST_A)
    changed = envelope("SANDBOX_CREATE", idempotency_key="create-7001", digest=DIGEST_B)

    assert handle_operation(first, tmp_path)["status"] == "SUCCEEDED"
    result = handle_operation(changed, tmp_path)

    assert result["status"] == "FAILED"
    assert result["error"]["code"] == "SANDBOX_IDEMPOTENCY_CONFLICT"


def test_stale_fencing_token_is_rejected_without_changing_session(tmp_path: pathlib.Path) -> None:
    assert handle_operation(envelope("SANDBOX_CREATE", fence="7"), tmp_path)["status"] == "SUCCEEDED"

    result = handle_operation(envelope("SANDBOX_KILL", fence="6", operation_id="9002"), tmp_path)
    inspected = handle_operation(envelope("SANDBOX_INSPECT", fence="7", operation_id="9003"), tmp_path)

    assert result["status"] == "FAILED"
    assert result["error"]["code"] == "SANDBOX_LEASE_LOST"
    assert inspected["result"]["status"] == "RUNNING"


def test_session_lifecycle_renew_pause_resume_list_and_kill(tmp_path: pathlib.Path) -> None:
    assert handle_operation(envelope("SANDBOX_CREATE"), tmp_path)["status"] == "SUCCEEDED"

    renewed_expires_at = future_iso()
    renewed = handle_operation(
        envelope("SANDBOX_RENEW", operation_id="9050", payload={"expiresAt": renewed_expires_at}),
        tmp_path,
    )
    paused = handle_operation(envelope("SANDBOX_PAUSE", operation_id="9051"), tmp_path)
    resumed = handle_operation(envelope("SANDBOX_RESUME", operation_id="9052"), tmp_path)
    listed = handle_operation(
        envelope(
            "SANDBOX_LIST",
            operation_id="9053",
            payload={
                "selectors": [{
                    "logicalSandboxId": "7001",
                    "providerScopeTag": "provider-scope-tag-7001",
                    "expectedReference": "cf-session-7001",
                }],
                "limit": 10,
            },
        ),
        tmp_path,
    )
    killed = handle_operation(envelope("SANDBOX_KILL", operation_id="9054"), tmp_path)

    assert renewed["result"]["status"] == "RUNNING"
    assert renewed["result"]["expiresAt"] == renewed_expires_at
    assert paused["result"]["status"] == "PAUSED"
    assert resumed["result"]["status"] == "RUNNING"
    assert listed["result"][0]["logicalSandboxId"] == "7001"
    assert killed["result"]["status"] == "KILLED"
    assert killed["sessionUpdate"]["action"] == "CLEAR"


def test_process_start_wait_and_attach_survive_function_ingress_recreation(tmp_path: pathlib.Path) -> None:
    handle_operation(envelope("SANDBOX_CREATE"), tmp_path)
    start = envelope(
        "PROCESS_START",
        operation_id="9100",
        process_id="8100",
        payload={
            "executable": sys.executable,
            "args": ["-c", "import sys; print('out'); print('err', file=sys.stderr)"],
            "cwd": ".",
            "environmentLiterals": {"VISIBLE_VALUE": "child-only"},
            "limits": {"timeoutSeconds": 5, "maxOutputBytes": 1048576},
            "pty": False,
        },
    )

    started = handle_operation(start, tmp_path)
    waited = handle_operation(
        envelope("PROCESS_WAIT", operation_id="9101", process_id="8100", payload={"timeoutSeconds": 5}),
        tmp_path,
    )
    attached = handle_operation(
        envelope("PROCESS_ATTACH", operation_id="9102", process_id="8100", payload={"afterSequence": 0}),
        tmp_path,
    )

    assert started["result"]["providerProcessId"] == "proc-8100"
    assert waited["result"]["status"] == "EXITED"
    assert waited["result"]["exitCode"] == 0
    streams = attached["result"]["streams"]
    assert [frame["sequence"] for frame in streams] == sorted(frame["sequence"] for frame in streams)
    assert {frame["stream"] for frame in streams} == {"stdout", "stderr"}
    assert "child-only" not in json.dumps(started)


def test_port_expose_resolve_revoke_and_usage_read(tmp_path: pathlib.Path) -> None:
    handle_operation(envelope("SANDBOX_CREATE"), tmp_path)

    exposed = handle_operation(
        envelope(
            "PORT_EXPOSE",
            operation_id="9150",
            payload={
                "target": {"instance": "cf-session-7001", "port": 8080, "protocol": "http"},
                "policy": {"publicAccess": False, "ttlSeconds": 300, "allowedCidrs": []},
            },
        ),
        tmp_path,
    )
    resolved = handle_operation(
        envelope("PORT_RESOLVE", operation_id="9151", payload={"leaseId": exposed["result"]["leaseId"]}),
        tmp_path,
    )
    usage = handle_operation(envelope("USAGE_READ", operation_id="9152"), tmp_path)
    revoked = handle_operation(
        envelope("PORT_REVOKE", operation_id="9153", payload={"leaseId": exposed["result"]["leaseId"]}),
        tmp_path,
    )
    missing_after_revoke = handle_operation(
        envelope("PORT_RESOLVE", operation_id="9154", payload={"leaseId": exposed["result"]["leaseId"]}),
        tmp_path,
    )

    assert resolved["result"]["port"] == 8080
    assert resolved["result"]["opaqueLeaseId"].startswith("sandbox-port-")
    assert usage["result"]["dimensions"]["runtime"] == "sandbox-function-v1-session-instance"
    assert usage["result"]["dimensions"]["executionBackend"] == "trusted-local"
    assert "provider" not in usage["result"]["dimensions"]
    assert usage["result"]["counters"]["runtime.portIngressBytes"] == 0
    assert usage["result"]["counters"]["runtime.portEgressBytes"] == 0
    assert revoked["status"] == "SUCCEEDED"
    assert missing_after_revoke["status"] == "FAILED"
    assert missing_after_revoke["error"]["code"] == "SANDBOX_PORT_NOT_FOUND"


def test_filesystem_operations_stay_inside_workspace(tmp_path: pathlib.Path) -> None:
    handle_operation(envelope("SANDBOX_CREATE"), tmp_path)
    data = b"hello sandbox"
    write = envelope(
        "FILE_WRITE",
        operation_id="9200",
        payload={
            "path": "work/result.txt",
            "bytesBase64": base64.b64encode(data).decode("ascii"),
            "offset": 0,
            "chunkDigest": sha256(data),
            "finalChunk": True,
            "wholeFileDigest": sha256(data),
        },
    )

    assert handle_operation(envelope("FILE_MKDIR", operation_id="9199", payload={"path": "work", "createParents": True}), tmp_path)["status"] == "SUCCEEDED"
    assert handle_operation(write, tmp_path)["status"] == "SUCCEEDED"
    read = handle_operation(envelope("FILE_READ", operation_id="9201", payload={"path": "work/result.txt", "offset": 0, "maximumBytes": 64}), tmp_path)
    listed = handle_operation(envelope("FILE_LIST", operation_id="9202", payload={"path": "work", "limit": 20}), tmp_path)
    denied = handle_operation(envelope("FILE_STAT", operation_id="9203", payload={"path": "../outside"}), tmp_path)

    assert base64.b64decode(read["result"]["bytesBase64"]) == data
    assert listed["result"][0]["path"] == "work/result.txt"
    assert denied["status"] == "FAILED"
    assert denied["error"]["code"] == "SANDBOX_FILE_PATH_DENIED"


def test_file_move_stat_remove_and_watch_use_workspace_paths(tmp_path: pathlib.Path) -> None:
    handle_operation(envelope("SANDBOX_CREATE"), tmp_path)
    write_file(tmp_path, "move-me")

    moved = handle_operation(
        envelope(
            "FILE_MOVE",
            operation_id="9250",
            payload={"source": "state.txt", "target": "archive/state.txt", "replaceExisting": False},
        ),
        tmp_path,
    )
    stat = handle_operation(envelope("FILE_STAT", operation_id="9251", payload={"path": "archive/state.txt"}), tmp_path)
    watched = handle_operation(envelope(
        "FILE_WATCH",
        operation_id="9252",
        payload={
            "path": "archive",
            "recursive": False,
            "action": "CREATE",
            "afterSequence": 0,
            "waitTimeout": "PT0S",
        },
    ), tmp_path)
    removed = handle_operation(
        envelope("FILE_REMOVE", operation_id="9253", payload={"path": "archive", "recursive": True}),
        tmp_path,
    )
    missing = handle_operation(envelope("FILE_STAT", operation_id="9254", payload={"path": "archive/state.txt"}), tmp_path)

    assert moved["status"] == "SUCCEEDED"
    assert stat["result"]["path"] == "archive/state.txt"
    assert watched["result"]["path"] == "archive"
    assert watched["result"]["watchId"].startswith("watch-7001-")
    assert removed["status"] == "SUCCEEDED"
    assert missing["error"]["code"] == "SANDBOX_FILE_NOT_FOUND"


def test_snapshot_restore_replaces_workspace_contents(tmp_path: pathlib.Path) -> None:
    handle_operation(envelope("SANDBOX_CREATE"), tmp_path)
    write_file(tmp_path, "before")
    snapshot = handle_operation(
        envelope("SNAPSHOT_CREATE", operation_id="9300", snapshot_id="8300", payload={"label": "baseline"}),
        tmp_path,
    )
    write_file(tmp_path, "after", operation_id="9301")

    restored = handle_operation(
        envelope(
            "SNAPSHOT_RESTORE",
            operation_id="9302",
            snapshot_id="8300",
            payload={"snapshot": snapshot["result"]["providerSnapshotId"], "replaceInstance": False},
        ),
        tmp_path,
    )
    read = handle_operation(
        envelope("FILE_READ", operation_id="9303", payload={"path": "state.txt", "offset": 0, "maximumBytes": 64}),
        tmp_path,
    )

    assert restored["result"]["status"] == "RUNNING"
    assert base64.b64decode(read["result"]["bytesBase64"]) == b"before"


def test_cloud_function_entrypoint_accepts_wrapped_managed_function_payload(tmp_path: pathlib.Path) -> None:
    from saasforge_sandbox_runtime.entrypoints.aliyun import handler

    event = {
        "body": {
            "schemaVersion": "v1",
            "functionCode": "sandbox.runtime-operation",
            "invocationCode": "invocation-9001",
            "input": envelope("SANDBOX_CREATE"),
        },
    }

    output = handler(event, carrier_directory=tmp_path)

    assert output["schemaVersion"] == "v1"
    assert output["executionStatus"] == "COMPLETED"
    assert output["output"]["status"] == "SUCCEEDED"
    assert output["output"]["result"]["reference"] == "cf-session-7001"


def test_manifest_operations_are_recognized_by_the_dispatcher(tmp_path: pathlib.Path) -> None:
    assert len(operation_codes()) == 33
    unsupported = set(operation_codes()) - {
        "SANDBOX_CREATE",
        "SANDBOX_INSPECT",
        "SANDBOX_CONNECT",
        "SANDBOX_RENEW",
        "SANDBOX_PAUSE",
        "SANDBOX_RESUME",
        "SANDBOX_KILL",
        "SANDBOX_LIST",
        "PROCESS_START",
        "PROCESS_INSPECT",
        "PROCESS_ATTACH",
        "PROCESS_INPUT",
        "PROCESS_CLOSE_INPUT",
        "PROCESS_SIGNAL",
        "PROCESS_RESIZE",
        "PROCESS_WAIT",
        "PROCESS_LIST",
        "PROCESS_KILL",
        "FILE_STAT",
        "FILE_READ",
        "FILE_WRITE",
        "FILE_LIST",
        "FILE_MKDIR",
        "FILE_MOVE",
        "FILE_REMOVE",
        "FILE_WATCH",
        "PORT_EXPOSE",
        "PORT_RESOLVE",
        "PORT_REVOKE",
        "PORT_REQUEST",
        "SNAPSHOT_CREATE",
        "SNAPSHOT_RESTORE",
        "USAGE_READ",
    }
    assert unsupported == set()


def test_provider_event_inbox_preserves_sequence_slot_idempotency(tmp_path: pathlib.Path) -> None:
    inbox = ProviderEventInbox(tmp_path)
    event = provider_event(sequence=1, event_id="event-1", payload={"status": "RUNNING"})

    first = inbox.accept(event)
    retry = inbox.accept(copy.deepcopy(event))
    changed = inbox.accept(provider_event(sequence=1, event_id="event-2", payload={"status": "RUNNING"}))

    assert first["accepted"] is True
    assert retry == first
    assert changed["accepted"] is False
    assert changed["reason"] == "SLOT_ALREADY_BOUND"


def write_file(tmp_path: pathlib.Path, text: str, operation_id: str = "9299") -> None:
    data = text.encode("utf-8")
    result = handle_operation(
        envelope(
            "FILE_WRITE",
            operation_id=operation_id,
            payload={
                "path": "state.txt",
                "bytesBase64": base64.b64encode(data).decode("ascii"),
                "offset": 0,
                "chunkDigest": sha256(data),
                "finalChunk": True,
                "wholeFileDigest": sha256(data),
            },
        ),
        tmp_path,
    )
    assert result["status"] == "SUCCEEDED"


def envelope(
    operation: str,
    *,
    operation_id: str = "9001",
    sandbox_id: str = "7001",
    process_id: str | None = None,
    snapshot_id: str | None = None,
    idempotency_key: str | None = None,
    provider_resource_attempt_tag: str | None = None,
    digest: str = DIGEST_A,
    fence: str = "7",
    payload: dict[str, object] | None = None,
) -> dict[str, object]:
    document: dict[str, object] = {
        "schemaVersion": "sandbox-function-v1",
        "operation": operation,
        "operationId": operation_id,
        "requestId": f"sandbox-request-{operation_id}",
        "idempotencyKey": idempotency_key or f"sandbox-{sandbox_id}-{operation}-{operation_id}",
        "canonicalRequestDigest": digest,
        "sandboxId": sandbox_id,
        "tenantId": "10",
        "sourceAppId": "2",
        "profileDigest": DIGEST_B,
        "templateDigest": DIGEST_C,
        "routeBindingDigest": DIGEST_D,
        "providerScopeTag": f"provider-scope-tag-{sandbox_id}",
        "leaseId": f"lease-{sandbox_id}-{operation_id}",
        "fencingToken": fence,
        "issuedAt": now_iso(),
        "deadline": future_iso(),
        "payload": payload or {},
        "callbackCapability": {
            "capabilityId": f"callback-{operation_id}",
            "capabilityNonceDigest": DIGEST_E,
            "expiresAt": future_iso(),
            "maxSequence": 100,
            "eventTypes": ["PROCESS_EXITED", "OPERATION_COMPLETED"],
        },
    }
    if process_id is not None:
        document["processId"] = process_id
    if snapshot_id is not None:
        document["snapshotId"] = snapshot_id
    if provider_resource_attempt_tag is not None:
        document["providerResourceAttemptTag"] = provider_resource_attempt_tag
    return document


def provider_event(*, sequence: int, event_id: str, payload: dict[str, object]) -> dict[str, object]:
    body = {
        "schemaVersion": "sandbox-function-v1",
        "providerEventId": event_id,
        "canonicalEventDigest": DIGEST_A,
        "operationId": "9001",
        "operation": "SANDBOX_CREATE",
        "sandboxId": "7001",
        "tenantId": "10",
        "sourceAppId": "2",
        "providerBindingDigest": DIGEST_D,
        "capabilityNonceDigest": DIGEST_E,
        "sequence": sequence,
        "fencingToken": "7",
        "eventType": "OPERATION_COMPLETED",
        "occurredAt": now_iso(),
        "payload": payload,
    }
    canonical = json.dumps(body | {"canonicalEventDigest": ""}, sort_keys=True, separators=(",", ":")).encode()
    body["canonicalEventDigest"] = "sha256:" + hashlib.sha256(canonical).hexdigest()
    return body


def sha256(data: bytes) -> str:
    return "sha256:" + hashlib.sha256(data).hexdigest()


def now_iso() -> str:
    return datetime.now(UTC).replace(microsecond=0).isoformat().replace("+00:00", "Z")


def future_iso() -> str:
    return (datetime.now(UTC) + timedelta(hours=1)).replace(microsecond=0).isoformat().replace("+00:00", "Z")
