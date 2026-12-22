from __future__ import annotations

import base64
import errno
import json
import os
import pathlib
import select
import signal
import subprocess
import threading
import time
from typing import Any, Callable

from .durations import duration_seconds
from .filesystem import workspace
from .launcher import ProcessLaunchSpec, ProcessLimits
from .output import read_output
from .pty_process import PtyProcessHandle
from .security import RuntimeFailure, safe_workspace_path
from .session_instance import (
    SESSION_INSTANCE_BACKEND,
    SessionInstanceExecution,
    backend,
    prepare_workspace,
    session_runtime_identity,
)
from .state import RuntimeStateStore, now_iso


PROCESS_REGISTRY: dict[tuple[str, str, str], subprocess.Popen[bytes]] = {}
PROCESS_RUNTIME: dict[tuple[str, str, str], dict[str, Any]] = {}


def start_process(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any], process_id: str) -> dict[str, Any]:
    existing = store.process(session["sandbox_id"], process_id)
    if existing is not None:
        if (
                existing["start_operation_id"] != str(payload.get("_operationId", ""))
                or existing["start_request_digest"] != str(payload.get("_requestDigest", ""))
        ):
            raise RuntimeFailure(
                "SANDBOX_PROCESS_ID_CONFLICT",
                "sandbox process id is already bound to another start operation",
                "PERMANENT",
            )
        _refresh_process(store, session, existing)
        return process_view(store.process(session["sandbox_id"], process_id) or existing)
    executable = str(payload.get("executable", "")).strip()
    if not executable:
        raise RuntimeFailure("SANDBOX_PROCESS_REQUEST_INVALID", "sandbox process executable is required", "PERMANENT")
    args = [str(value) for value in payload.get("args", [])]
    cwd = safe_workspace_path(workspace(session), payload.get("cwd", "."))
    cwd.mkdir(parents=True, exist_ok=True)
    if "env" in payload:
        raise RuntimeFailure("SANDBOX_PROCESS_REQUEST_INVALID", "payload.env is not supported", "PERMANENT")
    environment_literals = payload.get("environmentLiterals", {})
    if not isinstance(environment_literals, dict):
        raise RuntimeFailure("SANDBOX_PROCESS_REQUEST_INVALID", "sandbox environment is invalid")
    limits = _process_limits(payload)
    execution = json.loads(session.get("execution_json") or "{}")
    policy = execution.get("policy") or {}
    if not isinstance(policy, dict):
        raise RuntimeFailure("SANDBOX_POLICY_INVALID", "sandbox execution policy is invalid")
    launch_spec = ProcessLaunchSpec(
        executable=executable,
        args=args,
        cwd=cwd,
        environment_literals={str(key): str(value) for key, value in environment_literals.items()},
        limits=limits,
        network_allowed=policy.get("networkAllowed") is True,
        background_process_allowed=policy.get("backgroundProcessAllowed") is True,
    )
    process = None
    pty_handle = None
    runtime = None
    record = None
    gate_read = gate_write = ready_read = ready_write = None
    key = _key(store, session["sandbox_id"], process_id)
    stdout_path = store.spool_root / session["sandbox_id"] / process_id / "stdout.log"
    stderr_path = stdout_path.with_name("stderr.log")
    deadline = time.monotonic() + limits.wall_clock_seconds
    try:
        # Check and reserve private output storage before spawning anything.
        stdout_path.parent.mkdir(parents=True, exist_ok=True)
        stdout_path.touch(mode=0o600)
        stderr_path.touch(mode=0o600)
        mode = backend()
        if mode == SESSION_INSTANCE_BACKEND:
            runtime_uid, runtime_gid = session_runtime_identity(session)
            prepare_workspace(cwd, runtime_uid, runtime_gid)
            gate_read, gate_write = os.pipe()
            ready_read, ready_write = os.pipe()
            launch = lambda **stdio: SessionInstanceExecution(runtime_uid, runtime_gid).launch(
                launch_spec, start_gate_fd=gate_read, policy_ready_fd=ready_write, **stdio)
        else:
            environment = {
                'PATH': '/usr/local/bin:/usr/bin:/bin',
                'HOME': str(cwd),
                'LANG': 'C.UTF-8',
                'TMPDIR': str(cwd),
            }
            environment.update({str(key): str(value) for key, value in environment_literals.items()})
            launch = lambda **stdio: subprocess.Popen(
                [executable, *args], cwd=cwd, env=environment, start_new_session=True, **stdio)
        pty_requested = payload.get("pty", False) is True
        pty_handle = PtyProcessHandle.launch(launch) if pty_requested else None
        process = pty_handle.process if pty_handle is not None else launch(
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
        )
        _close_descriptor(gate_read)
        _close_descriptor(ready_write)
        gate_read = ready_write = None
        provider_process_id = f"proc-{process_id}"
        record = {
            "sandbox_id": session["sandbox_id"],
            "process_id": process_id,
            "provider_process_id": provider_process_id,
            "pid": process.pid,
            "pgid": process.pid,
            "status": "RUNNING",
            "exit_code": None,
            "stdout_path": str(stdout_path),
            "stderr_path": str(stderr_path),
            "pty": 1 if pty_handle is not None else 0,
            "pty_rows": pty_handle.rows if pty_handle is not None else 0,
            "pty_columns": pty_handle.columns if pty_handle is not None else 0,
            "start_operation_id": str(payload.get("_operationId", "")),
            "start_request_digest": str(payload.get("_requestDigest", "")),
            "created_at": now_iso(),
            "updated_at": now_iso(),
        }
        store.save_process(record)
        PROCESS_REGISTRY[key] = process
        runtime = {
            "output_limit": limits.output_bytes,
            "output_size": 0,
            "lock": threading.Lock(),
            "readers": [],
            "expected_readers": 1 if pty_handle is not None else 2,
        }
        if pty_handle is not None:
            runtime["pty_handle"] = pty_handle
        PROCESS_RUNTIME[key] = runtime
        if pty_handle is not None:
            _spool(
                store,
                session["sandbox_id"],
                process_id,
                "stdout",
                pty_handle.master_fd,
                stdout_path,
                process,
                runtime,
                close_source=pty_handle.close,
            )
        else:
            _spool(store, session["sandbox_id"], process_id, "stdout", process.stdout, stdout_path, process, runtime)
            _spool(store, session["sandbox_id"], process_id, "stderr", process.stderr, stderr_path, process, runtime)
        timer = threading.Timer(max(0, deadline - time.monotonic()), _kill_for_limit, args=(process,))
        timer.daemon = True
        runtime["timer"] = timer
        timer.start()
        view = process_view(record)
        if ready_read is not None:
            ready = select.select([ready_read], [], [], min(5, max(0, deadline - time.monotonic())))[0]
            if not ready or os.read(ready_read, 1) != b"R":
                raise RuntimeFailure("SANDBOX_POLICY_UNAVAILABLE", "sandbox isolation initialization failed")
        # User code (including background fork/setsid) cannot run until every
        # runtime owner, reader and timeout has been installed successfully.
        if gate_write is not None and os.write(gate_write, b"G") != 1:
            raise RuntimeFailure("SANDBOX_PROCESS_START_FAILED", "sandbox execution could not be released")
        return view
    except Exception as exc:
        _close_descriptor(gate_write)
        gate_write = None
        cleaned = _cleanup_failed_start(process, pty_handle, runtime)
        PROCESS_RUNTIME.pop(key, None)
        PROCESS_REGISTRY.pop(key, None)
        if record is not None:
            record.update(status="FAILED" if cleaned else "UNKNOWN", exit_code=125 if cleaned else None, updated_at=now_iso())
            try:
                store.save_process(record)
            except Exception:
                pass  # Preserve the original failure; no user work remains on successful cleanup.
        if not cleaned:
            raise RuntimeFailure("SANDBOX_PROCESS_CLEANUP_FAILED", "sandbox failed startup cleanup could not be confirmed", "ACCEPTANCE_UNKNOWN") from exc
        if isinstance(exc, RuntimeFailure):
            raise
        raise RuntimeFailure("SANDBOX_PROCESS_START_FAILED", "sandbox process initialization failed", "PERMANENT") from exc
    finally:
        for descriptor in (gate_read, gate_write, ready_read, ready_write):
            _close_descriptor(descriptor)


def _close_descriptor(descriptor: int | None) -> None:
    if descriptor is not None:
        try:
            os.close(descriptor)
        except OSError:
            pass


def _cleanup_failed_start(process, pty_handle, runtime) -> bool:
    if runtime is not None:
        runtime["output_failed"] = True
        runtime["process_exited"] = True
        if runtime.get("timer") is not None:
            runtime["timer"].cancel()
    cleaned = True
    if process is not None:
        try:
            # The group ID is fixed at launch, even if its guard already exited.
            os.killpg(process.pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
        except OSError:
            cleaned = False
        try:
            wait = getattr(process, "wait_supervised", process.wait)
            wait(timeout=5)
            # A background-enabled guard can have trusted initialization helpers
            # adopted by the root subreaper; user fork is still behind the gate.
            while True:
                try:
                    os.waitpid(-process.pid, 0)
                except InterruptedError:
                    continue
                except ChildProcessError:
                    break
        except (OSError, subprocess.TimeoutExpired, RuntimeFailure):
            cleaned = False
    if runtime is not None:
        for thread in runtime.get("reader_threads", []):
            if thread.ident is not None:
                thread.join(timeout=1)
    if pty_handle is not None:
        pty_handle.close()
    if process is not None:
        for handle in (process.stdin, process.stdout, process.stderr):
            if handle is not None:
                try:
                    handle.close()
                except OSError:
                    cleaned = False
    return cleaned


def list_processes(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any]) -> list[dict[str, Any]]:
    found = store.list_processes(session["sandbox_id"], int(payload.get("limit", 256)))
    for process in found:
        _refresh_process(store, session, process)
    return [
        process_view(store.process(session["sandbox_id"], str(process["process_id"])) or process)
        for process in found
    ]


def inspect_process(store: RuntimeStateStore, session: dict[str, Any], process_id: str) -> dict[str, Any]:
    process = _require_process(store, session, process_id)
    _refresh_process(store, session, process)
    return process_view(store.process(session["sandbox_id"], process_id) or process)


def attach_process(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any], process_id: str) -> dict[str, Any]:
    process = _require_process(store, session, process_id)
    _refresh_process(store, session, process)
    process = store.process(session["sandbox_id"], process_id) or process
    after_sequence = int(payload.get("afterSequence", 0))
    frames = [] if "cursor" in payload or "maxBytes" in payload else store.streams(session["sandbox_id"], process_id, after_sequence)
    streams = [
        {
            "sequence": frame["sequence"],
            "stream": frame["stream"],
            "text": frame["data_text"],
            "occurredAt": frame["occurred_at"],
        }
        for frame in frames
    ]
    attached = process["status"] != "UNKNOWN"
    return {
        "logicalProcessId": process_id,
        "processId": process_id,
        "attached": attached,
        "gap": not attached,
        "streams": streams,
        **read_output(process, payload, readers_present=_runtime(store, session["sandbox_id"], process_id) is not None),
    }


def input_process(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any], process_id: str) -> dict[str, Any]:
    process = _registry_process(store, session["sandbox_id"], process_id)
    runtime = _runtime(store, session["sandbox_id"], process_id)
    if process is None or runtime is None:
        raise RuntimeFailure("SANDBOX_PROCESS_UNKNOWN", "sandbox process input state is unknown", "ACCEPTANCE_UNKNOWN", False)
    raw = payload.get("bytesBase64") or payload.get("bytes")
    data = base64.b64decode(str(raw).encode("ascii"), validate=True) if isinstance(raw, str) else bytes(raw or [])
    pty_handle = runtime.get("pty_handle")
    if process.poll() is not None:
        _mark_exited(store, session["sandbox_id"], process_id, process.returncode)
        raise RuntimeFailure("SANDBOX_PROCESS_NOT_RUNNING", "sandbox process is not running")
    if pty_handle is not None:
        pty_handle.write(data)
    else:
        if process.stdin is None:
            raise RuntimeFailure("SANDBOX_PROCESS_INPUT_CLOSED", "sandbox process input is closed")
        try:
            process.stdin.write(data)
            process.stdin.flush()
        except (BrokenPipeError, ValueError) as exc:
            raise RuntimeFailure("SANDBOX_PROCESS_INPUT_CLOSED", "sandbox process input is closed") from exc
    return {}


def close_input(store: RuntimeStateStore, session: dict[str, Any], process_id: str) -> dict[str, Any]:
    process = _registry_process(store, session["sandbox_id"], process_id)
    runtime = _runtime(store, session["sandbox_id"], process_id)
    if process is None or runtime is None:
        raise RuntimeFailure("SANDBOX_PROCESS_UNKNOWN", "sandbox process input state is unknown", "ACCEPTANCE_UNKNOWN", False)
    pty_handle = runtime.get("pty_handle")
    if process.poll() is not None:
        _mark_exited(store, session["sandbox_id"], process_id, process.returncode)
        return {}
    if pty_handle is not None:
        pty_handle.close_input()
    elif process.stdin is not None:
        process.stdin.close()
    return {}


def signal_process(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any], process_id: str) -> dict[str, Any]:
    _require_process(store, session, process_id)
    handle = _registry_process(store, session["sandbox_id"], process_id)
    if handle is None:
        _mark_unknown(store, session["sandbox_id"], process_id)
        raise RuntimeFailure("SANDBOX_PROCESS_UNKNOWN", "sandbox process supervisor state is unknown", "ACCEPTANCE_UNKNOWN", False)
    signum = _signal_number(str(payload.get("signal", "TERM")))
    if handle.poll() is None:
        runtime = _runtime(store, session["sandbox_id"], process_id)
        pty_handle = runtime.get("pty_handle") if runtime is not None else None
        if pty_handle is not None:
            pty_handle.signal(signum)
        else:
            os.killpg(handle.pid, signum)
    return {}


def resize_process(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any], process_id: str) -> dict[str, Any]:
    process = _require_process(store, session, process_id)
    if not bool(process["pty"]):
        raise RuntimeFailure("SANDBOX_PROCESS_NOT_PTY", "sandbox process does not have a PTY")
    runtime = _runtime(store, session["sandbox_id"], process_id)
    pty_handle = runtime.get("pty_handle") if runtime is not None else None
    if pty_handle is None:
        _mark_unknown(store, session["sandbox_id"], process_id)
        raise RuntimeFailure("SANDBOX_PROCESS_UNKNOWN", "sandbox PTY state is unknown", "ACCEPTANCE_UNKNOWN", False)
    if pty_handle.process.poll() is not None:
        _mark_exited(store, session["sandbox_id"], process_id, pty_handle.process.returncode)
        raise RuntimeFailure("SANDBOX_PROCESS_NOT_RUNNING", "sandbox process is not running")
    try:
        rows = int(payload["rows"])
        columns = int(payload["columns"])
    except (KeyError, TypeError, ValueError, OverflowError) as exc:
        raise RuntimeFailure("SANDBOX_PROCESS_RESIZE_INVALID", "sandbox PTY dimensions are invalid") from exc
    pty_handle.resize(rows, columns)
    process["pty_rows"] = rows
    process["pty_columns"] = columns
    process["updated_at"] = now_iso()
    store.save_process(process)
    return {}


def wait_process(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any], process_id: str) -> dict[str, Any]:
    record = _require_process(store, session, process_id)
    process = _registry_process(store, session["sandbox_id"], process_id)
    if process is None:
        if record["status"] == "RUNNING":
            _mark_unknown(store, session["sandbox_id"], process_id)
            raise RuntimeFailure("SANDBOX_PROCESS_UNKNOWN", "sandbox process supervisor state is unknown", "ACCEPTANCE_UNKNOWN", False)
        return process_view(record)
    try:
        exit_code = process.wait(timeout=float(payload.get("timeoutSeconds", 30)))
    except subprocess.TimeoutExpired:
        return process_view(record)
    _mark_exited(store, session["sandbox_id"], process_id, exit_code)
    return process_view(store.process(session["sandbox_id"], process_id) or record)


def kill_process(store: RuntimeStateStore, session: dict[str, Any], process_id: str) -> dict[str, Any]:
    record = _require_process(store, session, process_id)
    process = _registry_process(store, session["sandbox_id"], process_id)
    if process is None:
        if record["status"] == "RUNNING":
            _mark_unknown(store, session["sandbox_id"], process_id)
            raise RuntimeFailure("SANDBOX_PROCESS_UNKNOWN", "sandbox process supervisor state is unknown", "ACCEPTANCE_UNKNOWN", False)
        return process_view(record)
    if process.poll() is None:
        os.killpg(process.pid, signal.SIGTERM)
        try:
            process.wait(timeout=2)
        except subprocess.TimeoutExpired:
            os.killpg(process.pid, signal.SIGKILL)
            process.wait(timeout=2)
    _mark_exited(store, session["sandbox_id"], process_id, process.returncode)
    return process_view(store.process(session["sandbox_id"], process_id) or record)


def kill_all_processes(store: RuntimeStateStore, session: dict[str, Any]) -> None:
    if backend() == SESSION_INSTANCE_BACKEND:
        runtime_uid, _runtime_gid = session_runtime_identity(session)
        _signal_runtime_user(runtime_uid, signal.SIGTERM)
        deadline = time.monotonic() + 0.5
        while _runtime_user_process_ids(runtime_uid) and time.monotonic() < deadline:
            time.sleep(0.02)
        _signal_runtime_user(runtime_uid, signal.SIGKILL)
    for process in store.list_processes(session["sandbox_id"], 256):
        if process["status"] == "RUNNING":
            try:
                kill_process(store, session, str(process["process_id"]))
            except RuntimeFailure:
                _mark_unknown(store, session["sandbox_id"], str(process["process_id"]))


def pause_all_processes(store: RuntimeStateStore, session: dict[str, Any]) -> None:
    _signal_all_processes(store, session, signal.SIGSTOP)


def resume_all_processes(store: RuntimeStateStore, session: dict[str, Any]) -> None:
    _signal_all_processes(store, session, signal.SIGCONT)


def process_view(process: dict[str, Any]) -> dict[str, Any]:
    view = {
        "logicalProcessId": str(process["process_id"]),
        "processId": str(process["process_id"]),
        "providerProcessId": process["provider_process_id"],
        "reference": process["provider_process_id"],
        "status": process["status"],
        "pty": bool(process.get("pty", False)),
    }
    if view["pty"]:
        view["rows"] = int(process.get("pty_rows", 0))
        view["columns"] = int(process.get("pty_columns", 0))
    if process.get("exit_code") is not None:
        view["exitCode"] = int(process["exit_code"])
    return view


def _spool(
    store: RuntimeStateStore,
    sandbox_id: str,
    process_id: str,
    stream: str,
    pipe,
    path,
    process: subprocess.Popen[bytes],
    runtime: dict[str, Any],
    close_source: Callable[[], None] | None = None,
) -> None:
    done = threading.Event()
    runtime["readers"].append(done)
    source_fd = None if pipe is None else pipe if isinstance(pipe, int) else pipe.fileno()
    # Open output storage synchronously, while the user is still behind the
    # launch gate. A reader that cannot initialize must fail the start itself.
    output_handle = path.open("ab")

    def run() -> None:
        try:
            with output_handle as handle:
                if source_fd is None:
                    return
                while True:
                    try:
                        chunk = os.read(source_fd, 65536)
                    except OSError as exc:
                        if exc.errno == errno.EIO:
                            break
                        raise
                    if not chunk:
                        break
                    with runtime["lock"]:
                        remaining = max(0, runtime["output_limit"] - runtime["output_size"])
                        kept = chunk[:remaining]
                        runtime["output_size"] += len(kept)
                    handle.write(kept)
                    handle.flush()
                    if kept:
                        store.append_stream(sandbox_id, process_id, stream, kept)
                    if len(kept) != len(chunk):
                        (path.parent / "output.truncated").touch(mode=0o600)
                        _kill_for_limit(process)
                        break
        except Exception:
            runtime["output_failed"] = True
        finally:
            if close_source is not None:
                close_source()
            done.set()
            _finish_output(store, sandbox_id, process_id, process, runtime, path.parent)
    try:
        thread = threading.Thread(target=run, name=f"sandbox-{sandbox_id}-{process_id}-{stream}", daemon=True)
        runtime.setdefault("reader_threads", []).append(thread)
        thread.start()
    except Exception:
        output_handle.close()
        done.set()
        raise


def _refresh_process(store: RuntimeStateStore, session: dict[str, Any], process: dict[str, Any]) -> None:
    handle = _registry_process(store, session["sandbox_id"], str(process["process_id"]))
    if handle is None and process["status"] == "RUNNING":
        _mark_unknown(store, session["sandbox_id"], str(process["process_id"]))
    elif handle is not None and handle.poll() is not None and process["status"] != "EXITED":
        _mark_exited(store, session["sandbox_id"], str(process["process_id"]), int(handle.returncode))


def _mark_exited(store: RuntimeStateStore, sandbox_id: str, process_id: str, exit_code: int | None) -> None:
    process = store.process(sandbox_id, process_id)
    if process is None:
        return
    process["status"] = "EXITED"
    process["exit_code"] = 0 if exit_code is None else int(exit_code)
    process["updated_at"] = now_iso()
    store.save_process(process)
    key = _key(store, sandbox_id, process_id)
    runtime = PROCESS_RUNTIME.get(key)
    if runtime is not None and runtime.get("timer") is not None:
        runtime["timer"].cancel()
    if runtime is not None:
        runtime["process_exited"] = True
        for reader in runtime.get("readers", []):
            reader.wait(timeout=1)
        handle = PROCESS_REGISTRY.get(key)
        if handle is not None:
            _finish_output(store, sandbox_id, process_id, handle, runtime, pathlib.Path(process["stdout_path"]).parent)


def _finish_output(store, sandbox_id, process_id, process, runtime, directory) -> None:
    readers = runtime.get("readers", [])
    if len(readers) != runtime.get("expected_readers") or not all(reader.is_set() for reader in readers):
        return
    if process.poll() is None:
        return
    marker = "output.gap" if runtime.get("output_failed") else "output.complete"
    try:
        (directory / marker).touch(mode=0o600)
    except OSError:
        runtime["output_failed"] = True
    if runtime.get("process_exited"):
        key = _key(store, sandbox_id, process_id)
        PROCESS_RUNTIME.pop(key, None)
        PROCESS_REGISTRY.pop(key, None)


def _mark_unknown(store: RuntimeStateStore, sandbox_id: str, process_id: str) -> None:
    process = store.process(sandbox_id, process_id)
    if process is None or process["status"] != "RUNNING":
        return
    process["status"] = "UNKNOWN"
    process["exit_code"] = None
    process["updated_at"] = now_iso()
    store.save_process(process)


def _require_process(store: RuntimeStateStore, session: dict[str, Any], process_id: str) -> dict[str, Any]:
    process = store.process(session["sandbox_id"], process_id)
    if process is None:
        raise RuntimeFailure("SANDBOX_PROCESS_NOT_FOUND", "sandbox process does not exist", "PERMANENT")
    return process


def _registry_process(store: RuntimeStateStore, sandbox_id: str, process_id: str) -> subprocess.Popen[bytes] | None:
    return PROCESS_REGISTRY.get(_key(store, sandbox_id, process_id))


def _runtime(store: RuntimeStateStore, sandbox_id: str, process_id: str) -> dict[str, Any] | None:
    return PROCESS_RUNTIME.get(_key(store, sandbox_id, process_id))


def _key(store: RuntimeStateStore, sandbox_id: str, process_id: str) -> tuple[str, str, str]:
    return (str(store.root), sandbox_id, process_id)


def _signal_number(signal_name: str) -> int:
    normalized = signal_name.upper().removeprefix("SIG")
    return getattr(signal, f"SIG{normalized}", signal.SIGTERM)


def _signal_all_processes(store: RuntimeStateStore, session: dict[str, Any], signum: int) -> None:
    missing = False
    for record in store.list_processes(session["sandbox_id"], 4096):
        if record["status"] != "RUNNING":
            continue
        process = _registry_process(store, session["sandbox_id"], str(record["process_id"]))
        if process is None:
            _mark_unknown(store, session["sandbox_id"], str(record["process_id"]))
            missing = True
            continue
        if process.poll() is None:
            try:
                os.killpg(process.pid, signum)
            except (ProcessLookupError, PermissionError, OSError) as exc:
                raise RuntimeFailure(
                    "SANDBOX_EXECUTION_STATE_UNKNOWN",
                    "sandbox process state could not be changed",
                    "ACCEPTANCE_UNKNOWN",
                ) from exc
    if backend() == SESSION_INSTANCE_BACKEND:
        runtime_uid, _runtime_gid = session_runtime_identity(session)
        _signal_runtime_user(runtime_uid, signum)
        return
    if missing:
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_STATE_UNKNOWN",
            "sandbox process supervisor state is unknown",
            "ACCEPTANCE_UNKNOWN",
        )


def _signal_runtime_user(runtime_uid: int, signum: int) -> None:
    for pid in _runtime_user_process_ids(runtime_uid):
        try:
            os.kill(pid, signum)
        except ProcessLookupError:
            continue
        except (PermissionError, OSError) as exc:
            raise RuntimeFailure(
                "SANDBOX_EXECUTION_STATE_UNKNOWN",
                "sandbox user process state could not be changed",
                "ACCEPTANCE_UNKNOWN",
            ) from exc


def _runtime_user_process_ids(runtime_uid: int) -> list[int]:
    if backend() != SESSION_INSTANCE_BACKEND:
        return []
    pids = []
    for entry in pathlib.Path("/proc").iterdir():
        if not entry.name.isdigit():
            continue
        try:
            status = (entry / "status").read_text()
            real_uid = int(status.split("Uid:\t", 1)[1].split()[0])
        except (FileNotFoundError, PermissionError, OSError, ValueError, IndexError):
            continue
        if real_uid == runtime_uid:
            pids.append(int(entry.name))
    return pids


def _process_limits(payload: dict[str, Any]) -> ProcessLimits:
    raw = payload.get("limits") or {}
    if not isinstance(raw, dict):
        raise RuntimeFailure("SANDBOX_LIMIT_INVALID", "sandbox process limits are invalid")
    try:
        memory = int(raw.get("memoryBytes", 256 * 1024 * 1024))
        output = int(raw.get("outputBytes", raw.get("maxOutputBytes", 1024 * 1024)))
        timeout = duration_seconds(raw.get("wallClockTimeout", raw.get("timeoutSeconds", 30)))
        process_count = int(raw.get("processCount", 128))
        open_files = int(raw.get("openFiles", 256))
        cpu_value = raw.get("cpuCount", 1)
        if isinstance(cpu_value, bool):
            raise ValueError("boolean CPU count")
        cpu_count = float(cpu_value)
    except (TypeError, ValueError, OverflowError) as exc:
        raise RuntimeFailure("SANDBOX_LIMIT_INVALID", "sandbox process limits are invalid") from exc
    return ProcessLimits(memory, output, timeout, process_count, open_files, cpu_count)


def _kill_for_limit(process: subprocess.Popen[bytes]) -> None:
    if process.poll() is not None:
        return
    try:
        os.killpg(os.getpgid(process.pid), signal.SIGKILL)
    except (ProcessLookupError, PermissionError, OSError):
        pass
