"""One bounded root-auth control operation; never signals the root supervisor."""
import fcntl
import json
import os
import signal
import socket
import stat
import struct
import termios
import time

from saasforge_sandbox_runtime.output import read_output
from saasforge_sandbox_runtime.security import RuntimeFailure
from process_state import directory, load, locked, recover, signal_child, receive_packet, root_peer


def input_request(path, record, request):
    if record["status"] != "RUNNING":
        raise RuntimeFailure("SANDBOX_PROCESS_NOT_RUNNING", "process is no longer running")
    address = path / "input.sock"
    try:
        metadata = address.lstat()
        if not stat.S_ISSOCK(metadata.st_mode) or metadata.st_uid != 0 or stat.S_IMODE(metadata.st_mode) != 0o600:
            raise RuntimeFailure("SANDBOX_PROCESS_NOT_FOUND", "untrusted input channel")
    except FileNotFoundError:
        raise RuntimeFailure("SANDBOX_PROCESS_NOT_RUNNING", "input channel unavailable")
    dispatched = False
    try:
        with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as connection:
            remaining = (request.get("deadlineEpochMillis", int(time.time() * 1000) + 2000)
                         - time.time() * 1000) / 1000
            if not 0 < remaining <= 86400:
                return {"error": "SANDBOX_PROCESS_INPUT_DEADLINE", "acceptanceUnknown": False}
            connection.settimeout(remaining + .25)
            connection.connect(str(address))
            root_peer(connection, record["runnerPid"])
            packet = {**request, "runnerStartTime": record["runnerStartTime"]}
            dispatched = True
            connection.sendall(json.dumps(packet, separators=(",", ":")).encode() + b"\n")
            return receive_packet(connection)
    except (OSError, ValueError):
        return {"error": "SANDBOX_PROCESS_INPUT_UNCONFIRMED", "acceptanceUnknown": dispatched}


def execute(request):
    path = directory(request.get("processId"))
    if not path.exists():
        if request.get("action") == "recover":
            raise RuntimeFailure("SANDBOX_PROCESS_NOT_FOUND", "process metadata unavailable")
        load(request)  # NOT_READY only if the expected runner still exists.
    if request.get("action") in {"input", "close_input"}:
        with locked(path):
            path, record = load(request)
        # The server owns the pinned input FD; do not hold the state lock while
        # waiting for a possibly slow consumer or block kill/exit publication.
        return input_request(path, record, request)
    with locked(path):
        action = request.get("action")
        path, record = recover(request) if action == "recover" else load(request)
        if action == "recover":
            return {key: record.get(key) for key in ("runnerPid", "runnerStartTime", "status", "exitCode", "error")}
        if action == "inspect":
            return {key: record.get(key) for key in ("status", "exitCode", "error", "runnerStartTime")}
        if action == "output":
            process = {**record, "status": "UNKNOWN" if record.get("error") == "SANDBOX_PROCESS_STATE_UNKNOWN"
                       else "EXITED" if record["status"] == "FAILED" else record["status"]}
            result = read_output(process, request, readers_present=record["status"] in {"STARTING", "RUNNING"})
            return {"stdout": result["stdoutBase64"], "stderr": result["stderrBase64"],
                    **{key: result[key] for key in ("nextCursor", "eof", "truncated", "gap")}}
        if action in {"signal", "kill"}:
            name = "KILL" if action == "kill" else request.get("signal")
            allowed = {"TERM": signal.SIGTERM, "KILL": signal.SIGKILL, "INT": signal.SIGINT,
                       "HUP": signal.SIGHUP, "QUIT": signal.SIGQUIT, "USR1": signal.SIGUSR1,
                       "USR2": signal.SIGUSR2, "STOP": signal.SIGSTOP, "CONT": signal.SIGCONT}
            if name not in allowed:
                raise RuntimeFailure("SANDBOX_PROCESS_SIGNAL_INVALID", "unsupported signal")
            if action == "kill":
                if record["status"] not in {"STARTING", "RUNNING"}:
                    raise RuntimeFailure("SANDBOX_PROCESS_NOT_RUNNING", "process is no longer running")
                (path / "kill.requested").touch(mode=0o600)
            else:
                signal_child(record, allowed[name])
            return {"ok": True}
        if action == "resize":
            # A signal 0 validates both the trusted guard identity and its group.
            signal_child(record, 0)
            rows, columns = request.get("rows"), request.get("columns")
            if any(isinstance(value, bool) or not isinstance(value, int) or not 1 <= value <= 1000
                   for value in (rows, columns)) or not record.get("ptySlave"):
                raise RuntimeFailure("SANDBOX_PROCESS_PTY_INVALID", "invalid PTY resize")
            fd = os.open(record["ptySlave"], os.O_RDWR | os.O_NOCTTY)
            try:
                actual = os.fstat(fd)
                # The still-live guard holds the slave open for its lifetime;
                # its immutable root record pins the devpts device identity.
                if not stat.S_ISCHR(actual.st_mode) or actual.st_rdev != record["ptyDevice"]:
                    raise RuntimeFailure("SANDBOX_PROCESS_PTY_INVALID", "PTY identity changed")
                fcntl.ioctl(fd, termios.TIOCSWINSZ, struct.pack("HHHH", rows, columns, 0, 0))
            finally:
                os.close(fd)
            return {"ok": True}
        raise RuntimeFailure("SANDBOX_PROCESS_REQUEST_INVALID", "unsupported control action")


def main(request):
    try:
        result = execute(request)
    except RuntimeFailure as exc:
        result = {"error": exc.code}
        if request.get("action") in {"input", "close_input"}:
            result["acceptanceUnknown"] = False
    except Exception:
        result = {"error": "SANDBOX_PROCESS_CONTROL_FAILED"}
    print(json.dumps(result, separators=(",", ":")), flush=True)
    return 0
