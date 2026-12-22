from __future__ import annotations

import base64
import pathlib

from saasforge_sandbox_runtime.api import handle_operation
from saasforge_sandbox_runtime import processes
from test_runtime_operations import envelope


def ok(root: pathlib.Path, operation: str, operation_id: str, *, process_id: str = "8100", payload=None):
    result = handle_operation(
        envelope(operation, operation_id=operation_id, process_id=process_id, payload=payload or {}),
        root,
    )
    assert result["status"] == "SUCCEEDED", result
    return result["result"]


def test_resize_changes_stty_size_and_pty_input_is_ordered(tmp_path: pathlib.Path):
    ok(tmp_path, "SANDBOX_CREATE", "9001")
    started = ok(
        tmp_path,
        "PROCESS_START",
        "9100",
        payload={
            "executable": "/bin/sh",
            "args": [],
            "cwd": ".",
            "limits": {"timeoutSeconds": 10, "maxOutputBytes": 1024 * 1024},
            "pty": True,
        },
    )

    assert started["pty"] is True
    assert started["rows"] == 24
    assert started["columns"] == 80
    ok(tmp_path, "PROCESS_RESIZE", "9101", payload={"columns": 132, "rows": 42})
    resized = ok(tmp_path, "PROCESS_INSPECT", "9105")
    assert resized["rows"] == 42
    assert resized["columns"] == 132
    ok(
        tmp_path,
        "PROCESS_INPUT",
        "9102",
        payload={"bytesBase64": base64.b64encode(b"stty size\nprintf 'done\\n'\nexit\n").decode()},
    )
    waited = ok(tmp_path, "PROCESS_WAIT", "9103", payload={"timeoutSeconds": 5})
    attached = ok(tmp_path, "PROCESS_ATTACH", "9104", payload={"afterSequence": 0})

    output = "".join(frame["text"] for frame in attached["streams"])
    assert waited["exitCode"] == 0
    assert "42 132" in output
    assert "done" in output
    assert [frame["sequence"] for frame in attached["streams"]] == list(
        range(1, len(attached["streams"]) + 1)
    )


def test_close_input_sends_terminal_eof_without_discarding_output(tmp_path: pathlib.Path):
    ok(tmp_path, "SANDBOX_CREATE", "9001")
    ok(
        tmp_path,
        "PROCESS_START",
        "9200",
        payload={
            "executable": "/bin/sh",
            "args": ["-c", "cat; printf eof-observed"],
            "pty": True,
            "limits": {"timeoutSeconds": 10, "maxOutputBytes": 1024 * 1024},
        },
    )
    ok(
        tmp_path,
        "PROCESS_INPUT",
        "9201",
        payload={"bytesBase64": base64.b64encode(b"hello\n").decode()},
    )
    ok(tmp_path, "PROCESS_CLOSE_INPUT", "9202")
    assert ok(tmp_path, "PROCESS_WAIT", "9203", payload={"timeoutSeconds": 5})["exitCode"] == 0

    attached = ok(tmp_path, "PROCESS_ATTACH", "9204")
    output = "".join(frame["text"] for frame in attached["streams"])
    assert "hello" in output
    assert "eof-observed" in output


def test_resize_rejects_non_pty_process(tmp_path: pathlib.Path):
    ok(tmp_path, "SANDBOX_CREATE", "9001")
    ok(
        tmp_path,
        "PROCESS_START",
        "9300",
        payload={"executable": "/bin/sh", "args": ["-c", "sleep 2"], "pty": False},
    )

    result = handle_operation(
        envelope(
            "PROCESS_RESIZE",
            operation_id="9301",
            process_id="8100",
            payload={"columns": 100, "rows": 30},
        ),
        tmp_path,
    )

    assert result["status"] == "FAILED"
    assert result["error"]["code"] == "SANDBOX_PROCESS_NOT_PTY"
    ok(tmp_path, "PROCESS_KILL", "9302")


def test_signal_reaches_the_pty_process_group(tmp_path: pathlib.Path):
    ok(tmp_path, "SANDBOX_CREATE", "9001")
    ok(
        tmp_path,
        "PROCESS_START",
        "9350",
        payload={
            "executable": "/bin/sh",
            "args": ["-c", "sleep 10"],
            "pty": True,
            "limits": {"timeoutSeconds": 20, "maxOutputBytes": 1024 * 1024},
        },
    )

    ok(tmp_path, "PROCESS_SIGNAL", "9351", payload={"signal": "TERM"})
    waited = ok(tmp_path, "PROCESS_WAIT", "9352", payload={"timeoutSeconds": 5})

    assert waited["status"] == "EXITED"
    assert waited["exitCode"] != 0


def test_lost_pty_registry_converges_to_unknown_and_reports_attach_gap(tmp_path: pathlib.Path):
    ok(tmp_path, "SANDBOX_CREATE", "9001")
    ok(
        tmp_path,
        "PROCESS_START",
        "9400",
        payload={
            "executable": "/bin/sh",
            "args": ["-c", "sleep 10"],
            "pty": True,
            "limits": {"timeoutSeconds": 20, "maxOutputBytes": 1024 * 1024},
        },
    )
    key = next(key for key in processes.PROCESS_REGISTRY if key[1:] == ("7001", "8100"))
    real_process = processes.PROCESS_REGISTRY.pop(key)
    runtime = processes.PROCESS_RUNTIME.pop(key)
    try:
        inspected = ok(tmp_path, "PROCESS_INSPECT", "9401")
        attached = ok(tmp_path, "PROCESS_ATTACH", "9402")
        assert inspected["status"] == "UNKNOWN"
        assert attached["attached"] is False
        assert attached["gap"] is True
    finally:
        runtime["timer"].cancel()
        real_process.kill()
        real_process.wait(timeout=5)
