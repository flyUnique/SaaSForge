from __future__ import annotations

from dataclasses import dataclass
import ctypes
import json
import math
import os
import pathlib
import re
import signal
import stat
import subprocess
import threading
import time
from typing import Mapping, Sequence

from .cpu import CpuQuota
from .security import RuntimeFailure


SETPRIV = "/usr/bin/setpriv"
PRLIMIT = "/usr/bin/prlimit"
PYTHON = "/usr/local/bin/python3"
POLICY_GUARD = "/usr/local/libexec/saasforge-sandbox-guard.py"
ENVIRONMENT_NAME = re.compile(r"^[A-Za-z_][A-Za-z0-9_]{0,127}$")


@dataclass(frozen=True)
class ProcessLimits:
    memory_bytes: int
    output_bytes: int
    wall_clock_seconds: float
    process_count: int = 128
    open_files: int = 256
    cpu_count: float = 1

    def __post_init__(self) -> None:
        if isinstance(self.cpu_count, bool) or not math.isfinite(self.cpu_count) or self.cpu_count <= 0:
            raise RuntimeFailure("SANDBOX_LIMIT_INVALID", "sandbox CPU limit must be finite and positive")
        if self.memory_bytes < 32 * 1024 * 1024:
            raise RuntimeFailure("SANDBOX_LIMIT_INVALID", "sandbox memory limit is too small")
        if self.output_bytes <= 0:
            raise RuntimeFailure("SANDBOX_LIMIT_INVALID", "sandbox output limit must be positive")
        if self.wall_clock_seconds <= 0:
            raise RuntimeFailure("SANDBOX_LIMIT_INVALID", "sandbox wall clock limit must be positive")
        if not 1 <= self.process_count <= 4096 or not 16 <= self.open_files <= 4096:
            raise RuntimeFailure("SANDBOX_LIMIT_INVALID", "sandbox process or file limit is invalid")


@dataclass(frozen=True)
class ProcessLaunchSpec:
    executable: str
    args: Sequence[str]
    cwd: pathlib.Path
    environment_literals: Mapping[str, str]
    limits: ProcessLimits
    network_allowed: bool = False
    background_process_allowed: bool = False

    def __post_init__(self) -> None:
        if not self.executable or "\x00" in self.executable:
            raise RuntimeFailure("SANDBOX_PROCESS_REQUEST_INVALID", "sandbox executable is invalid")
        if not self.cwd.is_absolute() or not self.cwd.is_dir():
            raise RuntimeFailure("SANDBOX_PROCESS_REQUEST_INVALID", "sandbox working directory is invalid")
        if len(self.args) > 256 or any("\x00" in str(value) for value in self.args):
            raise RuntimeFailure("SANDBOX_PROCESS_REQUEST_INVALID", "sandbox arguments are invalid")
        if len(self.environment_literals) > 256:
            raise RuntimeFailure("SANDBOX_PROCESS_REQUEST_INVALID", "sandbox environment is too large")
        if not isinstance(self.network_allowed, bool) or not isinstance(self.background_process_allowed, bool):
            raise RuntimeFailure("SANDBOX_PROCESS_REQUEST_INVALID", "sandbox execution policy is invalid")


class ProcessLauncher:
    def __init__(self, user_uid: int, user_gid: int, *, guard_path: str = POLICY_GUARD, python_path: str = PYTHON) -> None:
        if user_uid <= 0 or user_gid <= 0:
            raise ValueError("sandbox user identity must be non-root and positive")
        self.user_uid = user_uid
        self.user_gid = user_gid
        if not pathlib.Path(guard_path).is_absolute() or not pathlib.Path(python_path).is_absolute():
            raise ValueError("trusted launcher paths must be absolute")
        self.guard_path = guard_path
        self.python_path = python_path

    def prepare(self, spec: ProcessLaunchSpec) -> tuple[list[str], dict[str, str]]:
        user_environment = self._environment(spec)
        wrapper_environment = {
            "PATH": "/usr/bin:/bin",
            "LANG": "C.UTF-8",
        }
        limits = spec.limits
        command = [
            PRLIMIT,
            f"--as={limits.memory_bytes}:{limits.memory_bytes}",
            f"--fsize={limits.output_bytes}:{limits.output_bytes}",
            "--core=0:0",
            f"--nofile={limits.open_files}:{limits.open_files}",
            f"--nproc={limits.process_count}:{limits.process_count}",
            "--",
            SETPRIV,
            f"--reuid={self.user_uid}",
            f"--regid={self.user_gid}",
            "--clear-groups",
            "--no-new-privs",
            "--inh-caps=-all",
            "--ambient-caps=-all",
            "--bounding-set=-all",
            "--",
            self.python_path,
            "-I",
            "-S",
            self.guard_path,
            "--allow-network" if spec.network_allowed else "--deny-network",
            "--allow-background" if spec.background_process_allowed else "--deny-background",
            "--environment-json",
            json.dumps(user_environment, ensure_ascii=True, separators=(",", ":")),
            "--",
            spec.executable,
            *[str(value) for value in spec.args],
        ]
        return command, wrapper_environment

    def launch(
        self,
        spec: ProcessLaunchSpec,
        *,
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        policy_ready_fd: int | None = None,
        start_gate_fd: int | None = None,
    ) -> SupervisedProcess:
        command, environment = self.prepare(spec)
        quota = CpuQuota.acquire(spec.limits.cpu_count)
        owned_gate = ()
        if start_gate_fd is None:
            try:
                owned_gate = os.pipe()
                start_gate_fd = owned_gate[0]
            except OSError as exc:
                quota.release_empty()
                raise RuntimeFailure("SANDBOX_PROCESS_START_FAILED", "sandbox start gate is unavailable") from exc

        def close_owned_gate() -> None:
            nonlocal owned_gate
            for descriptor in owned_gate:
                os.close(descriptor)
            owned_gate = ()

        inherited = []
        for option, descriptor in (("--ready-fd", policy_ready_fd), ("--start-gate-fd", start_gate_fd)):
            if descriptor is not None:
                index = command.index("--environment-json")
                command[index:index] = [option, str(descriptor)]
                inherited.append(descriptor)
        if quota.path is not None:
            command = [self.python_path, "-I", "-S", self.guard_path, "--join-cgroup", str(quota.path), "--", *command]
        try:
            # Adopt orphaned descendants even if user code kills its own guard.
            libc = ctypes.CDLL(None, use_errno=True)
            if os.geteuid() != 0 or libc.prctl(36, 1, 0, 0, 0) != 0:
                raise OSError("root process supervision is unavailable")
            process = SupervisedProcess(
                command,
                cwd=spec.cwd,
                env=environment,
                stdin=stdin,
                stdout=stdout,
                stderr=stderr,
                start_new_session=True,
                pass_fds=tuple(inherited),
            )
        except Exception as exc:
            close_owned_gate()
            quota.release_empty()
            raise RuntimeFailure(
                "SANDBOX_PROCESS_START_FAILED",
                "sandbox process could not be started",
            ) from exc
        def supervise() -> None:
            try:
                process.wait()
                if not spec.background_process_allowed:
                    # This supervisor retains root's CAP_KILL. User code can
                    # kill its same-UID guard, but cannot disable this cleanup.
                    try:
                        os.killpg(process.pid, signal.SIGKILL)
                    except ProcessLookupError:
                        pass
                    while True:
                        try:
                            os.waitpid(-process.pid, 0)
                        except InterruptedError:
                            continue
                        except ChildProcessError:
                            break
                quota.release_after(process)
            except OSError as exc:
                process.supervision_error = exc
            finally:
                process.supervision_completed.set()

        try:
            threading.Thread(target=supervise, name="sandbox-process-supervisor", daemon=True).start()
            if owned_gate:
                # Even callers without a persistence gate may not execute user
                # code until the root supervisor has actually started.
                os.write(owned_gate[1], b"G")
        except Exception as exc:
            try:
                os.killpg(process.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
            process.wait()
            while True:
                try:
                    os.waitpid(-process.pid, 0)
                except InterruptedError:
                    continue
                except ChildProcessError:
                    break
            quota.release_empty()
            for stream in (process.stdin, process.stdout, process.stderr):
                if stream is not None:
                    stream.close()
            process.supervision_completed.set()
            raise RuntimeFailure("SANDBOX_PROCESS_START_FAILED", "sandbox supervision could not be started") from exc
        finally:
            close_owned_gate()
        return process

    def _environment(self, spec: ProcessLaunchSpec) -> dict[str, str]:
        temporary = spec.cwd / ".tmp"
        if temporary.exists() or temporary.is_symlink():
            metadata = temporary.lstat()
            if (
                    not stat.S_ISDIR(metadata.st_mode)
                    or stat.S_ISLNK(metadata.st_mode)
                    or stat.S_IMODE(metadata.st_mode) != 0o700
                    or metadata.st_uid != self.user_uid
                    or metadata.st_gid != self.user_gid
            ):
                raise RuntimeFailure(
                    "SANDBOX_PROCESS_START_FAILED",
                    "sandbox temporary directory is not isolated",
                )
        else:
            temporary.mkdir(mode=0o700)
            temporary.chmod(0o700)
            if os.geteuid() == 0:
                os.chown(temporary, self.user_uid, self.user_gid)
        environment = {
            "PATH": "/usr/local/bin:/usr/bin:/bin",
            "HOME": str(spec.cwd),
            "LANG": "C.UTF-8",
            "TMPDIR": str(temporary),
        }
        for raw_name, raw_value in spec.environment_literals.items():
            name = str(raw_name)
            value = str(raw_value)
            if not ENVIRONMENT_NAME.fullmatch(name) or "\x00" in value:
                raise RuntimeFailure(
                    "SANDBOX_PROCESS_REQUEST_INVALID",
                    "sandbox environment contains an invalid entry",
                )
            environment[name] = value
        return environment


class SupervisedProcess(subprocess.Popen[bytes]):
    """A root runner can await cleanup before exiting its own process."""

    def __init__(self, *args, **kwargs) -> None:
        self.supervision_completed = threading.Event()
        self.supervision_error: OSError | None = None
        super().__init__(*args, **kwargs)

    def wait_supervised(self, timeout: float | None = None) -> int:
        deadline = None if timeout is None else time.monotonic() + timeout
        result = self.wait(timeout=timeout)
        remaining = None if deadline is None else max(0, deadline - time.monotonic())
        if not self.supervision_completed.wait(timeout=remaining):
            raise subprocess.TimeoutExpired(self.args, timeout)
        if self.supervision_error is not None:
            raise RuntimeFailure("SANDBOX_PROCESS_CLEANUP_FAILED", "sandbox descendants could not be cleaned up") from self.supervision_error
        return result
