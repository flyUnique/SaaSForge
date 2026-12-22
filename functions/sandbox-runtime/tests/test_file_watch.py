from __future__ import annotations

import os
import hashlib
import pathlib
import platform

import pytest

from saasforge_sandbox_runtime import watchers
from saasforge_sandbox_runtime.api import handle_operation
from test_runtime_operations import envelope


def ok(root: pathlib.Path, operation: str, operation_id: str, *, payload=None):
    result = handle_operation(
        envelope(operation, operation_id=operation_id, payload=payload or {}),
        root,
    )
    assert result["status"] == "SUCCEEDED", result
    return result["result"]


def test_recursive_watch_reports_nested_changes_in_sequence(tmp_path: pathlib.Path):
    ok(tmp_path, "SANDBOX_CREATE", "9001")
    workspace = tmp_path / "workspaces" / "7001" / "workspace"
    (workspace / "project").mkdir()
    watch = ok(
        tmp_path,
        "FILE_WATCH",
        "9100",
        payload={"path": "project", "recursive": True, "action": "CREATE", "afterSequence": 0, "waitTimeout": "PT0S"},
    )

    (workspace / "project" / "nested").mkdir()
    (workspace / "project" / "nested" / "a.txt").write_text("v1")
    polled = ok(
        tmp_path,
        "FILE_WATCH",
        "9101",
        payload={
            "path": "project",
            "recursive": True,
            "action": "POLL",
            "watchId": watch["watchId"],
            "afterSequence": 0,
            "waitTimeout": "PT0.5S",
        },
    )

    assert polled["attached"] is True
    assert polled["gap"] is False
    assert "project/nested/a.txt" in {event["path"] for event in polled["events"]}
    sequences = [event["sequence"] for event in polled["events"]]
    assert sequences == list(range(1, len(sequences) + 1))
    assert all(event["digest"].startswith("sha256:") for event in polled["events"])


def test_recursive_watch_never_follows_a_symlink_outside_workspace(tmp_path: pathlib.Path):
    ok(tmp_path, "SANDBOX_CREATE", "9001")
    workspace = tmp_path / "workspaces" / "7001" / "workspace"
    watched = workspace / "project"
    watched.mkdir()
    outside = tmp_path / "outside"
    outside.mkdir()
    watch = ok(tmp_path, "FILE_WATCH", "9200", payload={
        "path": "project", "recursive": True, "action": "CREATE", "afterSequence": 0, "waitTimeout": "PT0S"})

    (watched / "external").symlink_to(outside, target_is_directory=True)
    (outside / "secret.txt").write_text("not in workspace")
    polled = ok(
        tmp_path,
        "FILE_WATCH",
        "9201",
        payload={"path": "project", "recursive": True, "action": "POLL", "watchId": watch["watchId"],
                 "afterSequence": 0, "waitTimeout": "PT0.1S"},
    )

    paths = {event["path"] for event in polled["events"]}
    assert "project/external" in paths
    assert all("secret.txt" not in path for path in paths)


def test_overflow_and_lost_runtime_report_an_explicit_gap(tmp_path: pathlib.Path):
    ok(tmp_path, "SANDBOX_CREATE", "9001")
    workspace = tmp_path / "workspaces" / "7001" / "workspace"
    (workspace / "project").mkdir()
    watch = ok(tmp_path, "FILE_WATCH", "9300", payload={
        "path": "project", "recursive": True, "action": "CREATE", "afterSequence": 0, "waitTimeout": "PT0S"})
    key = next(key for key in watchers.WATCH_REGISTRY if key[1:] == ("7001", watch["watchId"]))
    live_watch = watchers.WATCH_REGISTRY[key]

    live_watch.mark_gap("OVERFLOW")
    overflow = ok(
        tmp_path,
        "FILE_WATCH",
        "9301",
        payload={"path": "project", "recursive": True, "action": "POLL", "watchId": watch["watchId"],
                 "afterSequence": 0, "waitTimeout": "PT0S"},
    )
    assert overflow["gap"] is True
    assert overflow["events"][-1]["eventType"] == "OVERFLOW"

    watchers.WATCH_REGISTRY.pop(key).close()
    lost = ok(
        tmp_path,
        "FILE_WATCH",
        "9302",
        payload={
            "path": "project",
            "recursive": True,
            "action": "POLL",
            "watchId": watch["watchId"],
            "afterSequence": overflow["sequence"],
            "waitTimeout": "PT0S",
        },
    )
    assert lost["attached"] is False
    assert lost["gap"] is True


def test_watch_can_be_closed_explicitly(tmp_path: pathlib.Path):
    ok(tmp_path, "SANDBOX_CREATE", "9001")
    workspace = tmp_path / "workspaces" / "7001" / "workspace"
    (workspace / "project").mkdir()
    watch = ok(tmp_path, "FILE_WATCH", "9400", payload={
        "path": "project", "recursive": True, "action": "CREATE", "afterSequence": 0, "waitTimeout": "PT0S"})

    closed = ok(tmp_path, "FILE_WATCH", "9401", payload={
        "path": "project", "recursive": True, "action": "CLOSE", "watchId": watch["watchId"],
        "afterSequence": 0, "waitTimeout": "PT0S"})

    assert closed["attached"] is False
    assert closed["gap"] is False


def test_watch_rejects_a_future_cursor_as_a_gap(tmp_path: pathlib.Path):
    ok(tmp_path, "SANDBOX_CREATE", "9001")
    workspace = tmp_path / "workspaces" / "7001" / "workspace"
    (workspace / "project").mkdir()
    watch = ok(tmp_path, "FILE_WATCH", "9500", payload={
        "path": "project", "recursive": True, "action": "CREATE", "afterSequence": 0, "waitTimeout": "PT0S"})

    polled = ok(tmp_path, "FILE_WATCH", "9501", payload={
        "path": "project", "recursive": True, "action": "POLL", "watchId": watch["watchId"],
        "afterSequence": 99, "waitTimeout": "PT0S"})

    assert polled["attached"] is True
    assert polled["gap"] is True


@pytest.mark.skipif(platform.system() != "Linux" or os.geteuid() != 0, reason="requires root Linux inotify runtime")
def test_session_instance_uses_native_inotify(tmp_path: pathlib.Path, monkeypatch):
    pytest.importorskip("inotify_simple")
    monkeypatch.setenv("SANDBOX_EXECUTION_BACKEND", "session-instance")
    monkeypatch.setenv("SANDBOX_RUNTIME_DIR", "/var/lib/saasforge-sandbox-runtime")
    monkeypatch.setenv("SANDBOX_WORKSPACE_BINDING", "native-watch-workspace")
    physical_binding = "sha256:" + hashlib.sha256(b"native-watch-instance").hexdigest()

    def session_ok(operation, operation_id, payload=None):
        result = handle_operation(envelope(operation, operation_id=operation_id, payload={
            **(payload or {}),
            "workspaceBinding": "native-watch-workspace",
            "physicalSessionBinding": physical_binding,
        }), tmp_path, trusted_physical_session_binding=physical_binding)
        assert result["status"] == "SUCCEEDED", result
        return result["result"]

    session_ok("SANDBOX_CREATE", "9001")
    workspace = tmp_path / "workspaces" / "7001" / "workspace"
    (workspace / "project").mkdir()
    watch = session_ok("FILE_WATCH", "9600", payload={
        "path": "project", "recursive": True, "action": "CREATE", "afterSequence": 0, "waitTimeout": "PT0S"})

    (workspace / "project" / "native.txt").write_text("inotify")
    polled = session_ok("FILE_WATCH", "9601", payload={
        "path": "project", "recursive": True, "action": "POLL", "watchId": watch["watchId"],
        "afterSequence": 0, "waitTimeout": "PT1S"})

    assert "project/native.txt" in {event["path"] for event in polled["events"]}
