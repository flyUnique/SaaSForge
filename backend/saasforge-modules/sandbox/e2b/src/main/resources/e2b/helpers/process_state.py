"""Root-private process identity and atomic state, shared by envd helpers."""
import contextlib
import fcntl
import json
import os
import pathlib
import re
import signal
import socket
import stat
import struct
import tempfile

from saasforge_sandbox_runtime.security import RuntimeFailure


ROOT = pathlib.Path("/run/saasforge-e2b/processes")
MAX_INPUT = 1024 * 1024


def receive_packet(connection):
    data = bytearray()
    while len(data) <= 2 * MAX_INPUT:
        chunk = connection.recv(min(65536, 2 * MAX_INPUT + 1 - len(data)))
        if not chunk:
            raise ValueError("incomplete IPC packet")
        data.extend(chunk)
        if data.endswith(b"\n"):
            return json.loads(data)
    raise ValueError("oversized IPC packet")


def root_peer(connection, expected_pid=None):
    pid, uid, _gid = struct.unpack("3i", connection.getsockopt(socket.SOL_SOCKET, socket.SO_PEERCRED, 12))
    if uid != 0 or expected_pid is not None and pid != expected_pid:
        raise RuntimeFailure("SANDBOX_PROCESS_NOT_FOUND", "untrusted input peer")


def directory(process_id):
    if not isinstance(process_id, str) or not re.fullmatch(r"[1-9][0-9]{0,18}", process_id):
        raise RuntimeFailure("SANDBOX_PROCESS_REQUEST_INVALID", "invalid process identity")
    return ROOT / process_id


def identity(pid):
    try:
        raw = pathlib.Path(f"/proc/{int(pid)}/stat").read_text()
        fields = raw[raw.rindex(")") + 2:].split()
        return fields[19] if fields[0] != "Z" else None
    except (OSError, ValueError, IndexError):
        return None


def save(path, record):
    fd, name = tempfile.mkstemp(prefix=".state-", dir=path)
    try:
        with os.fdopen(fd, "w") as handle:
            json.dump(record, handle, separators=(",", ":"))
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(name, path / "state.json")
    finally:
        if os.path.exists(name):
            os.unlink(name)


@contextlib.contextmanager
def locked(path):
    info = path.lstat()
    if not stat.S_ISDIR(info.st_mode) or info.st_uid != 0 or stat.S_IMODE(info.st_mode) != 0o700:
        raise RuntimeFailure("SANDBOX_PROCESS_NOT_FOUND", "untrusted process directory")
    with (path / "control.lock").open("a") as handle:
        fcntl.flock(handle, fcntl.LOCK_EX)
        yield


def load(request):
    path = directory(request.get("processId"))
    pid = request.get("runnerPid")
    if isinstance(pid, bool) or not isinstance(pid, int) or pid <= 0:
        raise RuntimeFailure("SANDBOX_PROCESS_REQUEST_INVALID", "invalid runner identity")
    try:
        record = json.loads((path / "state.json").read_text())
    except FileNotFoundError:
        code = "SANDBOX_PROCESS_NOT_READY" if identity(pid) else "SANDBOX_PROCESS_NOT_FOUND"
        raise RuntimeFailure(code, "process metadata unavailable")
    if record["runnerPid"] != pid or (request.get("runnerStartTime") is not None and
                                     str(request["runnerStartTime"]) != record["runnerStartTime"]):
        raise RuntimeFailure("SANDBOX_PROCESS_NOT_FOUND", "runner identity does not match")
    live = identity(pid)
    if live is not None and live != record["runnerStartTime"]:
        raise RuntimeFailure("SANDBOX_PROCESS_NOT_FOUND", "runner identity has been reused")
    if record["status"] in {"STARTING", "RUNNING"} and live is None:
        record = {**record, "status": "FAILED", "error": "SANDBOX_PROCESS_STATE_UNKNOWN"}
    return path, record


def recover(request):
    """Resolve an ambiguous Start from durable root state, without spawning."""
    path = directory(request.get("processId"))
    try:
        source = path / "state.json"
        info = source.lstat()
        if not stat.S_ISREG(info.st_mode) or info.st_uid != 0 or info.st_mode & 0o022:
            raise RuntimeFailure("SANDBOX_PROCESS_NOT_FOUND", "untrusted process metadata")
        record = json.loads(source.read_text())
    except FileNotFoundError:
        raise RuntimeFailure("SANDBOX_PROCESS_NOT_FOUND", "process metadata unavailable")
    return load({**request, "runnerPid": record["runnerPid"]})


def signal_child(record, signum):
    child = record.get("childPid")
    if record["status"] not in {"STARTING", "RUNNING"} or not child:
        raise RuntimeFailure("SANDBOX_PROCESS_NOT_RUNNING", "process is no longer running")
    if identity(child) != record.get("childStartTime"):
        raise RuntimeFailure("SANDBOX_PROCESS_NOT_RUNNING", "process identity is no longer current")
    try:
        os.killpg(child, signum)
    except ProcessLookupError:
        raise RuntimeFailure("SANDBOX_PROCESS_NOT_RUNNING", "process exited")
