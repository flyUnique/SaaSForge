from __future__ import annotations

import base64
import json
import pathlib
import os
import subprocess
import sys

from saasforge_sandbox_runtime.api import handle_operation
from saasforge_sandbox_runtime.security import sha256_bytes
from saasforge_sandbox_runtime.state import RuntimeStateStore
from test_runtime_operations import envelope


def ok(
        root: pathlib.Path,
        operation: str,
        operation_id: str,
        *,
        snapshot_id=None,
        payload=None,
        idempotency_key=None,
        provider_resource_attempt_tag=None,
):
    result = handle_operation(
        envelope(
            operation,
            operation_id=operation_id,
            snapshot_id=snapshot_id,
            payload=payload or {},
            idempotency_key=idempotency_key,
            provider_resource_attempt_tag=provider_resource_attempt_tag,
        ),
        root,
    )
    assert result["status"] == "SUCCEEDED", result
    return result["result"]


def write(root: pathlib.Path, operation_id: str, path: str, data: bytes) -> None:
    ok(
        root,
        "FILE_WRITE",
        operation_id,
        payload={
            "path": path,
            "bytesBase64": base64.b64encode(data).decode(),
            "offset": 0,
            "finalChunk": True,
        },
    )


def test_snapshot_has_verified_workspace_manifest_and_restores_files(tmp_path: pathlib.Path):
    ok(tmp_path, "SANDBOX_CREATE", "9001")
    write(tmp_path, "9100", "project/a.txt", b"before")
    snapshot = ok(tmp_path, "SNAPSHOT_CREATE", "9101", snapshot_id="8300")
    persisted = RuntimeStateStore(tmp_path).snapshot(snapshot["providerSnapshotId"])
    manifest = json.loads(persisted["manifest_json"])

    assert snapshot["workspaceDigest"].startswith("sha256:")
    assert snapshot["sizeBytes"] == len(b"before")
    assert manifest == [
        {
            "path": "project",
            "type": "directory",
            "sizeBytes": 0,
            "digest": manifest[0]["digest"],
        },
        {
            "path": "project/a.txt",
            "type": "file",
            "sizeBytes": len(b"before"),
            "digest": manifest[1]["digest"],
        },
    ]

    write(tmp_path, "9102", "project/a.txt", b"after")
    ok(
        tmp_path,
        "SNAPSHOT_RESTORE",
        "9103",
        snapshot_id="8300",
        payload={"snapshot": snapshot["providerSnapshotId"], "replaceInstance": False},
    )
    restored = ok(
        tmp_path,
        "FILE_READ",
        "9104",
        payload={"path": "project/a.txt", "offset": 0, "maximumBytes": 64},
    )
    assert base64.b64decode(restored["bytesBase64"]) == b"before"


def test_tampered_snapshot_is_rejected_before_workspace_replacement(tmp_path: pathlib.Path):
    ok(tmp_path, "SANDBOX_CREATE", "9001")
    write(tmp_path, "9200", "state.txt", b"before")
    snapshot = ok(tmp_path, "SNAPSHOT_CREATE", "9201", snapshot_id="8300")
    write(tmp_path, "9202", "state.txt", b"current")
    store = RuntimeStateStore(tmp_path)
    archive = pathlib.Path(store.snapshot(snapshot["providerSnapshotId"])["archive_path"])
    archive.write_bytes(archive.read_bytes() + b"tampered")

    failed = handle_operation(
        envelope(
            "SNAPSHOT_RESTORE",
            operation_id="9203",
            snapshot_id="8300",
            payload={"snapshot": snapshot["providerSnapshotId"], "replaceInstance": False},
        ),
        tmp_path,
    )
    current = ok(
        tmp_path,
        "FILE_READ",
        "9204",
        payload={"path": "state.txt", "offset": 0, "maximumBytes": 64},
    )

    assert failed["status"] == "FAILED"
    assert failed["error"]["code"] == "SANDBOX_SNAPSHOT_INVALID"
    assert base64.b64decode(current["bytesBase64"]) == b"current"


def test_memory_snapshot_claim_is_rejected_and_usage_marks_unavailable_values(tmp_path: pathlib.Path):
    ok(tmp_path, "SANDBOX_CREATE", "9001")
    denied = handle_operation(
        envelope(
            "SNAPSHOT_CREATE",
            operation_id="9300",
            snapshot_id="8300",
            payload={"includeMemory": True},
        ),
        tmp_path,
    )
    write(tmp_path, "9301", "data.bin", b"1234")
    usage = ok(tmp_path, "USAGE_READ", "9302")

    assert denied["status"] == "FAILED"
    assert denied["error"]["code"] == "SANDBOX_MEMORY_SNAPSHOT_UNSUPPORTED"
    assert usage["counters"]["runtime.workspaceBytes"] == 4
    assert "provider.cpuMillis" not in usage["counters"]
    assert usage["dimensions"]["provider.cpuMillis.available"] == "false"
    assert usage["dimensions"]["runtime.networkBytes.available"] == "false"


def test_snapshot_rejects_symbolic_links_instead_of_following_them(tmp_path: pathlib.Path):
    ok(tmp_path, "SANDBOX_CREATE", "9001")
    workspace = tmp_path / "workspaces" / "7001" / "workspace"
    outside = tmp_path / "outside.txt"
    outside.write_text("secret")
    (workspace / "linked.txt").symlink_to(outside)

    denied = handle_operation(
        envelope("SNAPSHOT_CREATE", operation_id="9400", snapshot_id="8300"),
        tmp_path,
    )

    assert denied["status"] == "FAILED"
    assert denied["error"]["code"] == "SANDBOX_SNAPSHOT_UNSUPPORTED_ENTRY"


def test_snapshot_rejects_symlink_substitution_during_source_open(tmp_path, monkeypatch):
    from saasforge_sandbox_runtime import snapshots

    ok(tmp_path, "SANDBOX_CREATE", "9450")
    workspace = tmp_path / "workspaces" / "7001" / "workspace"
    victim = workspace / "victim.txt"
    outside = tmp_path / "outside.txt"
    victim.write_text("inside")
    outside.write_text("outside-secret")
    real_open = snapshots.os.open
    substituted = False

    def racing_open(path, flags, mode=0o777, *, dir_fd=None):
        nonlocal substituted
        if path == "victim.txt" and dir_fd is not None and not substituted:
            substituted = True
            victim.unlink()
            victim.symlink_to(outside)
        return real_open(path, flags, mode, dir_fd=dir_fd)

    monkeypatch.setattr(snapshots.os, "open", racing_open)
    denied = handle_operation(
        envelope("SNAPSHOT_CREATE", operation_id="9451", snapshot_id="8350"),
        tmp_path,
    )

    assert substituted is True
    assert denied["status"] == "FAILED"
    assert denied["error"]["code"] == "SANDBOX_SNAPSHOT_UNSUPPORTED_ENTRY"


def test_snapshot_rejects_name_exchange_after_files_were_captured(tmp_path, monkeypatch):
    from saasforge_sandbox_runtime import snapshots

    ok(tmp_path, "SANDBOX_CREATE", "9460")
    workspace = tmp_path / "workspaces" / "7001" / "workspace"
    first = workspace / "first.txt"
    second = workspace / "second.txt"
    first.write_text("first")
    second.write_text("second")
    real_listdir = snapshots.os.listdir
    calls = 0

    def racing_listdir(path):
        nonlocal calls
        names = real_listdir(path)
        calls += 1
        if calls == 2:
            temporary = workspace / ".exchange"
            first.rename(temporary)
            second.rename(first)
            temporary.rename(second)
        return names

    monkeypatch.setattr(snapshots.os, "listdir", racing_listdir)
    denied = handle_operation(
        envelope("SNAPSHOT_CREATE", operation_id="9461", snapshot_id="8360"),
        tmp_path,
    )

    assert denied["status"] == "UNKNOWN"
    assert denied["error"]["code"] == "SANDBOX_SNAPSHOT_INCONSISTENT"


def test_snapshot_rechecks_nested_entries_after_the_entire_tree_was_captured(tmp_path, monkeypatch):
    from saasforge_sandbox_runtime import snapshots

    ok(tmp_path, "SANDBOX_CREATE", "9462")
    workspace = tmp_path / "workspaces" / "7001" / "workspace"
    nested = workspace / "early"
    nested.mkdir()
    first = nested / "first.txt"
    second = nested / "second.txt"
    first.write_text("first")
    second.write_text("second")
    (workspace / "later.txt").write_text("later")
    real_listdir = snapshots.os.listdir
    calls = 0

    def racing_listdir(path):
        nonlocal calls
        names = real_listdir(path)
        calls += 1
        if calls == 4:
            temporary = nested / ".exchange"
            first.rename(temporary)
            second.rename(first)
            temporary.rename(second)
        return names

    monkeypatch.setattr(snapshots.os, "listdir", racing_listdir)
    denied = handle_operation(
        envelope("SNAPSHOT_CREATE", operation_id="9463", snapshot_id="8361"),
        tmp_path,
    )

    assert calls >= 4
    assert denied["status"] == "UNKNOWN"
    assert denied["error"]["code"] == "SANDBOX_SNAPSHOT_INCONSISTENT"


def test_physical_session_replacement_preserves_workspace_but_not_processes_or_ports(
        tmp_path: pathlib.Path,
):
    ok(tmp_path, "SANDBOX_CREATE", "9500")
    write(tmp_path, "9501", "project/state.txt", b"durable")
    started = ok(
        tmp_path,
        "PROCESS_START",
        "9502",
        payload={
            "logicalProcessId": "8100",
            "executable": sys.executable,
            "args": ["-c", "import time; time.sleep(30)"],
            "cwd": ".",
            "environmentLiterals": {},
            "limits": {"timeoutSeconds": 60, "maxOutputBytes": 1048576},
            "pty": False,
        },
    )
    exposed = ok(
        tmp_path,
        "PORT_EXPOSE",
        "9503",
        payload={
            "target": {"instance": "cf-session-7001", "port": 8080, "protocol": "http"},
            "policy": {"publicAccess": False, "ttlSeconds": 300, "allowedCidrs": []},
        },
    )
    expires_at = "2099-09-14T12:00:00Z"

    prepared = ok(
        tmp_path,
        "SANDBOX_RENEW",
        "9504",
        payload={
            "instance": "provider-session-old",
            "expiresAt": expires_at,
            "sessionReplacementStage": "PREPARE",
            "generation": 2,
            "workspaceBinding": "workspace-7001",
            "returnStatus": "RUNNING",
        },
        idempotency_key="rotation-9504-prepare",
        provider_resource_attempt_tag="session_replacement-9504-aaaaaaaaaaaaaaaa",
    )
    activated = ok(
        tmp_path,
        "SANDBOX_RENEW",
        "9504",
        payload={
            "instance": "provider-session-new",
            "expiresAt": expires_at,
            "sessionReplacementStage": "ACTIVATE",
            "generation": 2,
            "workspaceBinding": "workspace-7001",
            "returnStatus": "RUNNING",
        },
        idempotency_key="rotation-9504-activate",
        provider_resource_attempt_tag="session_replacement-9504-aaaaaaaaaaaaaaaa",
    )
    restored = ok(
        tmp_path,
        "FILE_READ",
        "9505",
        payload={"path": "project/state.txt", "offset": 0, "maximumBytes": 64},
    )
    process = ok(
        tmp_path,
        "PROCESS_INSPECT",
        "9506",
        payload={"logicalProcessId": "8100"},
    )
    revoked_port = handle_operation(
        envelope(
            "PORT_RESOLVE",
            operation_id="9507",
            payload={"leaseId": exposed["leaseId"]},
        ),
        tmp_path,
    )

    assert started["status"] == "RUNNING"
    assert prepared["status"] == "ROTATING"
    assert activated["status"] == "RUNNING"
    assert activated["resourceAttempt"]["kind"] == "SESSION_REPLACEMENT"
    assert activated["resourceAttempt"]["operationType"] == "SANDBOX_RENEW"
    assert base64.b64decode(restored["bytesBase64"]) == b"durable"
    assert process["status"] != "RUNNING"
    assert revoked_port["status"] == "FAILED"
    assert revoked_port["error"]["code"] == "SANDBOX_PORT_NOT_FOUND"


def test_cloud_entrypoint_rotation_reopens_the_same_durable_workspace_from_a_fresh_ingress(
        tmp_path: pathlib.Path,
        monkeypatch,
):
    from saasforge_sandbox_runtime.entrypoints.aliyun import handler

    monkeypatch.setenv('SANDBOX_RUNTIME_DIR', str(tmp_path / 'durable-runtime'))
    monkeypatch.setenv('SANDBOX_WORKSPACE_BINDING', 'durable-workspace-v1')
    monkeypatch.setenv('SANDBOX_SESSION_ROUTING_TYPE', 'HEADER')
    monkeypatch.setenv('SANDBOX_SESSION_ROUTING_KEY_NAME', 'X-Sandbox-Session')
    monkeypatch.setenv('FC_INSTANCE_ID', 'container-old')

    def routed(command, physical_session_id):
        return {
            'input': command,
            'headers': {'X-Sandbox-Session': physical_session_id},
        }

    create = envelope('SANDBOX_CREATE', operation_id='9600', payload={
        'ttlSeconds': 600,
        'workspaceBinding': 'durable-workspace-v1',
        'physicalSessionBinding': sha256_bytes(b'container-old'),
    })
    assert handler(routed(create, 'provider-session-old'))['output']['status'] == 'SUCCEEDED'
    durable = b'durable'
    write_request = envelope('FILE_WRITE', operation_id='9601', payload={
        'path': 'state.txt',
        'bytesBase64': base64.b64encode(durable).decode(),
        'offset': 0,
        'chunkDigest': sha256_bytes(durable),
        'finalChunk': True,
        'wholeFileDigest': sha256_bytes(durable),
        'workspaceBinding': 'durable-workspace-v1',
        'physicalSessionBinding': sha256_bytes(b'container-old'),
    })
    assert handler(routed(write_request, 'provider-session-old'))['output']['status'] == 'SUCCEEDED'
    expires_at = "2099-09-14T12:00:00Z"
    prepare = envelope(
        'SANDBOX_RENEW',
        operation_id='9602',
        idempotency_key='rotation-9602-prepare',
        provider_resource_attempt_tag='session_replacement-9602-aaaaaaaaaaaaaaaa',
        payload={
            'instance': 'provider-session-old',
            'expiresAt': expires_at,
            'sessionReplacementStage': 'PREPARE',
            'generation': 2,
            'workspaceBinding': 'durable-workspace-v1',
            'physicalSessionBinding': sha256_bytes(b'container-old'),
            'returnStatus': 'RUNNING',
        },
    )
    assert handler(routed(prepare, 'provider-session-old'))['output']['status'] == 'SUCCEEDED'

    # A new cloud-function process reconstructs the store from the shared mount.
    activate = envelope(
        'SANDBOX_RENEW',
        operation_id='9602',
        idempotency_key='rotation-9602-activate',
        provider_resource_attempt_tag='session_replacement-9602-aaaaaaaaaaaaaaaa',
        payload={
            'instance': 'provider-session-new',
            'expiresAt': expires_at,
            'sessionReplacementStage': 'ACTIVATE',
            'generation': 2,
            'workspaceBinding': 'durable-workspace-v1',
            'physicalSessionBinding': sha256_bytes(b'container-new'),
            'returnStatus': 'RUNNING',
        },
    )
    script = (
        "import json,sys;"
        "from saasforge_sandbox_runtime.entrypoints.aliyun import handler;"
        "print(json.dumps(handler(json.load(sys.stdin))))"
    )
    environment = os.environ | {
        'PYTHONPATH': str(pathlib.Path(__file__).resolve().parents[1] / 'src'),
        'FC_INSTANCE_ID': 'container-new',
    }
    activated_process = subprocess.run(
        [sys.executable, '-c', script],
        input=json.dumps(routed(activate, 'provider-session-new')),
        text=True,
        capture_output=True,
        env=environment,
        check=True,
    )
    assert json.loads(activated_process.stdout)['output']['status'] == 'SUCCEEDED'
    read_request = envelope('FILE_READ', operation_id='9603', payload={
        'path': 'state.txt',
        'offset': 0,
        'maximumBytes': 64,
        'workspaceBinding': 'durable-workspace-v1',
        'physicalSessionBinding': sha256_bytes(b'container-new'),
    })
    monkeypatch.setenv('FC_INSTANCE_ID', 'container-new')
    read = handler(routed(read_request, 'provider-session-new'))['output']

    assert read['status'] == 'SUCCEEDED'
    assert base64.b64decode(read['result']['bytesBase64']) == b'durable'


def test_runtime_rejects_a_different_workspace_binding(tmp_path: pathlib.Path, monkeypatch):
    from saasforge_sandbox_runtime.entrypoints.tencent import main_handler

    monkeypatch.setenv('SANDBOX_RUNTIME_DIR', str(tmp_path / 'durable-runtime'))
    monkeypatch.setenv('SANDBOX_WORKSPACE_BINDING', 'durable-workspace-v1')
    request = envelope('SANDBOX_CREATE', operation_id='9700', payload={
        'workspaceBinding': 'other-workspace',
        'physicalSessionBinding': sha256_bytes(b'provider-session-old'),
    })

    result = main_handler({'input': request})['output']

    assert result['status'] == 'FAILED'
    assert result['error']['code'] == 'SANDBOX_WORKSPACE_BINDING_MISMATCH'
