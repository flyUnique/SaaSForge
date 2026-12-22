"""Root envd runner: shared policy launcher, bounded private spool and PTY I/O."""
import errno
import base64
import fcntl
import hashlib
import json
import math
import os
import pathlib
import select
import signal
import socket
import struct
import subprocess
import sys
import termios
import threading
import time

from saasforge_sandbox_runtime.launcher import ProcessLauncher, ProcessLaunchSpec, ProcessLimits
from saasforge_sandbox_runtime.security import RuntimeFailure
from process_state import directory, identity, locked, save, MAX_INPUT, receive_packet, root_peer


class InputChannel:
    """Logical-identity IPC to this runner's held FD, never a reusable PID."""

    def __init__(self, path, record, process, master):
        self.path, self.record, self.process, self.master = path, record, process, master
        self.closed = False
        self.stopped = threading.Event()
        self.fd = master if master is not None else process.stdin.fileno()
        os.set_blocking(self.fd, False)
        self.server = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.server.bind(str(path / "input.sock"))
        os.chmod(path / "input.sock", 0o600)
        self.server.listen(8)
        self.server.settimeout(.1)
        self.thread = threading.Thread(target=self.serve, name="logical-process-input", daemon=True)

    def receipt(self, path, value):
        temporary = path.with_suffix(".pending")
        with temporary.open("w") as output:
            json.dump(value, output, separators=(",", ":"))
            output.flush()
            os.fsync(output.fileno())
        os.replace(temporary, path)

    def handle(self, request):
        if any(request.get(key) != value for key, value in (
                ("processId", self.path.name), ("runnerPid", self.record["runnerPid"]),
                ("runnerStartTime", self.record["runnerStartTime"]))):
            return {"error": "SANDBOX_PROCESS_NOT_FOUND", "acceptanceUnknown": False}
        operation = request.get("operationId")
        try:
            directory(operation)  # Same positive decimal identifier contract.
            action = request["action"]
            data = base64.b64decode(request.get("dataBase64", ""), validate=True)
            if action not in {"input", "close_input"} or len(data) > MAX_INPUT or action == "close_input" and data:
                raise ValueError("invalid input")
            remaining = (request.get("deadlineEpochMillis", int(time.time() * 1000) + 2000)
                         - time.time() * 1000) / 1000
            if not 0 < remaining <= 86400:
                return {"error": "SANDBOX_PROCESS_INPUT_DEADLINE", "acceptanceUnknown": False}
        except (ValueError, TypeError, RuntimeFailure):
            return {"error": "SANDBOX_PROCESS_REQUEST_INVALID", "acceptanceUnknown": False}
        digest = hashlib.sha256(action.encode() + b"\0" + data).hexdigest()
        receipt = self.path / ("input-" + operation + ".json")
        if receipt.exists():
            previous = json.loads(receipt.read_text())
            if previous["digest"] != digest:
                return {"error": "SANDBOX_PROCESS_INPUT_CONFLICT", "acceptanceUnknown": False}
            return previous["result"]
        if self.closed or self.stopped.is_set() or self.process.poll() is not None:
            return {"error": "SANDBOX_PROCESS_NOT_RUNNING", "acceptanceUnknown": False}
        unknown = {"error": "SANDBOX_PROCESS_INPUT_UNCONFIRMED", "acceptanceUnknown": True}
        self.receipt(receipt, {"digest": digest, "result": unknown})
        try:
            deadline = time.monotonic() + remaining
            if action == "close_input":
                if self.master is None:
                    self.process.stdin.close()
                    data = b""
                else:
                    data = bytes([termios.tcgetattr(self.master)[6][termios.VEOF][0]])
                self.closed = True
            while data:
                available = deadline - time.monotonic()
                if available <= 0 or self.stopped.is_set():
                    raise TimeoutError("input deadline")
                if not select.select([], [self.fd], [], min(.1, available))[1]:
                    continue
                try:
                    data = data[os.write(self.fd, data[:4096]):]
                except BlockingIOError:
                    continue
            result = {"ok": True}
            self.receipt(receipt, {"digest": digest, "result": result})
            return result
        except (OSError, ValueError):
            return unknown

    def serve(self):
        while not self.stopped.is_set():
            try:
                connection, _address = self.server.accept()
            except socket.timeout:
                continue
            except OSError:
                break
            with connection:
                try:
                    connection.settimeout(2)
                    root_peer(connection)
                    result = self.handle(receive_packet(connection))
                    connection.sendall(json.dumps(result, separators=(",", ":")).encode() + b"\n")
                except Exception:
                    # Unknown/no acknowledgement never permits an input replay.
                    pass

    def stop(self):
        self.stopped.set()
        self.server.close()
        if self.thread.ident is not None:
            self.thread.join(timeout=1)
        (self.path / "input.sock").unlink(missing_ok=True)


def specification(request):
    workspace = pathlib.Path("/workspace")
    info = workspace.lstat()
    if workspace.is_symlink() or not workspace.is_dir() or info.st_uid != 60000 or info.st_gid != 60000:
        raise RuntimeFailure("SANDBOX_TEMPLATE_UNAVAILABLE", "workspace identity must be 60000:60000")
    cwd = pathlib.Path(request.get("cwd", "/workspace"))
    if not cwd.is_absolute() or (cwd.resolve() != workspace and workspace not in cwd.resolve().parents):
        raise RuntimeFailure("SANDBOX_PROCESS_REQUEST_INVALID", "working directory escapes workspace")
    values = request.get("limits", {})
    memory, output = values.get("memoryBytes"), values.get("outputBytes")
    wall, cpu = values.get("wallClockTimeoutSeconds"), values.get("cpuCount")
    if any(isinstance(v, bool) or not isinstance(v, int) for v in (memory, output)) or any(
            isinstance(v, bool) or not isinstance(v, (int, float)) for v in (wall, cpu)):
        raise RuntimeFailure("SANDBOX_LIMIT_INVALID", "explicit process limits required")
    if not math.isfinite(wall) or wall > 86400 or output > 64 * 1024 * 1024:
        raise RuntimeFailure("SANDBOX_LIMIT_INVALID", "process limits exceed runner bounds")
    if not isinstance(request.get("pty", False), bool):
        raise RuntimeFailure("SANDBOX_PROCESS_PTY_INVALID", "invalid PTY flag")
    return ProcessLaunchSpec(request.get("executable"), request.get("args", []), cwd,
                             request.get("environment", {}), ProcessLimits(memory, output, wall, cpu_count=cpu),
                             request.get("networkAllowed", False), request.get("backgroundProcessAllowed", False))


def configure_cpu_delegation():
    # Only template provisioning can select a writable delegated cgroup root.
    # envd's root process environment intentionally contains no user variables.
    config = pathlib.Path("/etc/saasforge-e2b/cpu-cgroup-root")
    os.environ.pop("SANDBOX_CPU_CGROUP_ROOT", None)
    if not config.exists() and not config.is_symlink():
        return
    for path in (config, config.parent):
        info = path.lstat()
        if path.is_symlink() or info.st_uid != 0 or info.st_mode & 0o022:
            raise RuntimeFailure("SANDBOX_CPU_LIMIT_UNAVAILABLE", "untrusted template CPU configuration")
    os.environ["SANDBOX_CPU_CGROUP_ROOT"] = config.read_text().strip()


def descendants():
    """The root runner is a dedicated subreaper; no unrelated child workloads."""
    children = {}
    for path in pathlib.Path("/proc").iterdir():
        if not path.name.isdigit():
            continue
        try:
            raw = (path / "stat").read_text()
            fields = raw[raw.rindex(")") + 2:].split()
            children.setdefault(int(fields[1]), []).append((int(path.name), fields[0]))
        except (OSError, ValueError, IndexError):
            continue
    found, pending = [], [os.getpid()]
    while pending:
        for pid, state in children.get(pending.pop(), []):
            found.append((pid, state))
            pending.append(pid)
    return found


def terminate(process):
    try:
        os.killpg(process.pid, signal.SIGKILL)
    except ProcessLookupError:
        pass
    # Background-enabled children may use setsid; the dedicated root subreaper
    # remains responsible for their lifetime as well as the original group.
    for pid, _state in reversed(descendants()):
        try:
            os.kill(pid, signal.SIGKILL)
        except ProcessLookupError:
            pass


def main(request):
    path = directory(request.get("processId"))
    try:
        path.mkdir(mode=0o700)
    except FileExistsError:
        return 125  # A repeated start never executes the command a second time.
    record = {"runnerPid": os.getpid(), "runnerStartTime": identity(os.getpid()),
              "status": "STARTING", "exitCode": None,
              "stdout_path": str(path / "stdout.log"), "stderr_path": str(path / "stderr.log")}
    for stream in ("stdout", "stderr"):
        (path / (stream + ".log")).touch(mode=0o600)
    save(path, record)
    process = None
    master = None
    input_channel = None
    ready_read = ready_write = start_read = start_write = None
    readers = []
    failed = threading.Event()
    try:
        spec = specification(request)
        configure_cpu_delegation()
        deadline = time.monotonic() + spec.limits.wall_clock_seconds
        input_fd, output_fd, error_fd = subprocess.PIPE, subprocess.PIPE, subprocess.PIPE
        slave = None
        if request.get("pty", False):
            rows, columns = request.get("rows", 24), request.get("columns", 80)
            if any(isinstance(v, bool) or not isinstance(v, int) or not 1 <= v <= 1000 for v in (rows, columns)):
                raise RuntimeFailure("SANDBOX_PROCESS_PTY_INVALID", "invalid PTY dimensions")
            master, slave = os.openpty()
            fcntl.ioctl(slave, termios.TIOCSWINSZ, struct.pack("HHHH", rows, columns, 0, 0))
            input_fd = output_fd = error_fd = slave
            record["ptySlave"] = os.ttyname(slave)
            record["ptyDevice"] = os.fstat(slave).st_rdev
        ready_read, ready_write = os.pipe()
        start_read, start_write = os.pipe()
        try:
            launcher = ProcessLauncher(60000, 60000, guard_path=str(pathlib.Path(__file__).with_name("runtime_guard.py")),
                                       python_path=sys.executable)
            process = launcher.launch(spec, stdin=input_fd, stdout=output_fd, stderr=error_fd,
                                      policy_ready_fd=ready_write, start_gate_fd=start_read)
        finally:
            os.close(ready_write)
            ready_write = None
            os.close(start_read)
            start_read = None
            if slave is not None:
                os.close(slave)
        record.update(childPid=process.pid, childStartTime=identity(process.pid))
        save(path, record)
        total = 0
        spool_lock = threading.Lock()

        def read_stream(fd, name, terminal=False):
            nonlocal total
            try:
                with (path / (name + ".log")).open("ab", buffering=0) as output:
                    while True:
                        try:
                            data = os.read(fd, 16384)
                        except OSError as exc:
                            if exc.errno in (errno.EAGAIN, errno.EWOULDBLOCK):
                                select.select([fd], [], [], .1)
                                continue
                            if terminal and exc.errno == errno.EIO:
                                break
                            raise
                        if not data:
                            break
                        with spool_lock:
                            retained = data[:max(0, spec.limits.output_bytes - total)]
                            output.write(retained)
                            total += len(retained)
                            if len(retained) < len(data):
                                (path / "output.truncated").touch(mode=0o600)
                                terminate(process)
            except OSError:
                failed.set()
                terminate(process)

        streams = [(master, "stdout", True)] if master is not None else [
            (process.stdout.fileno(), "stdout", False), (process.stderr.fileno(), "stderr", False)]
        for fd, name, terminal in streams:
            thread = threading.Thread(target=read_stream, args=(fd, name, terminal), daemon=True)
            thread.start()
            readers.append(thread)

        try:
            readable = select.select([ready_read], [], [], min(5, max(0, deadline - time.monotonic())))[0]
            if not readable or os.read(ready_read, 1) != b"R":
                raise RuntimeFailure("SANDBOX_POLICY_UNAVAILABLE", "isolation initialization did not complete")
        finally:
            os.close(ready_read)
            ready_read = None
        input_channel = InputChannel(path, record, process, master)
        input_channel.thread.start()
        record["status"] = "RUNNING"
        save(path, record)
        # User exec is approved only after private IPC, readers and durable
        # state exist. Policy readiness and execution approval are distinct.
        os.write(start_write, b"G")
        os.close(start_write)
        start_write = None
        for signum in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):
            signal.signal(signum, lambda _s, _f: terminate(process))
        while not process.supervision_completed.wait(.02):
            if time.monotonic() >= deadline or (path / "kill.requested").exists():
                terminate(process)
        code = process.wait_supervised(5)
        # Keep the root subreaper alive for detached background workloads. The
        # original command's wall-clock and output ceilings continue to apply.
        while descendants():
            for pid, state in descendants():
                if state == "Z":
                    try:
                        os.waitpid(pid, os.WNOHANG)
                    except ChildProcessError:
                        pass
            if time.monotonic() >= deadline or (path / "kill.requested").exists():
                terminate(process)
            time.sleep(.02)
        for thread in readers:
            thread.join(timeout=2)
        if any(thread.is_alive() for thread in readers):
            failed.set()
        (path / ("output.gap" if failed.is_set() else "output.complete")).touch(mode=0o600)
        with locked(path):
            record.update(status="EXITED", exitCode=code if code >= 0 else 128 - code)
            save(path, record)
        return record["exitCode"]
    except Exception as exc:
        if process is not None:
            terminate(process)
            try:
                process.wait_supervised(5)
            except Exception:
                failed.set()
        for thread in readers:
            thread.join(timeout=2)
        (path / ("output.gap" if failed.is_set() or any(t.is_alive() for t in readers)
                 else "output.complete")).touch(mode=0o600)
        with locked(path):
            record.update(status="FAILED", exitCode=125, error=exc.code if isinstance(exc, RuntimeFailure)
                          else "SANDBOX_TEMPLATE_UNAVAILABLE")
            save(path, record)
        return 125
    finally:
        for descriptor in (ready_read, ready_write, start_read, start_write):
            if descriptor is not None:
                os.close(descriptor)
        if input_channel is not None:
            input_channel.stop()
        if master is not None:
            os.close(master)
