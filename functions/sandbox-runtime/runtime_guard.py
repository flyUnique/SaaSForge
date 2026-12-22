#!/usr/local/bin/python3
"""Fail-closed seccomp and descendant supervisor for one sandbox command."""

from __future__ import annotations

import ctypes
import ctypes.util
import errno
import fcntl
import json
import os
import pathlib
import signal
import sys
import termios
import time


SCMP_ACT_ALLOW = 0x7FFF0000
SCMP_ACT_ERRNO = 0x00050000
PR_SET_CHILD_SUBREAPER = 36
NETWORK_SYSCALLS = (
    "socket",
    "socketpair",
    "connect",
    "bind",
    "listen",
    "accept",
    "accept4",
    "sendto",
    "sendmsg",
    "sendmmsg",
    "recvfrom",
    "recvmsg",
    "recvmmsg",
    "getsockname",
    "getpeername",
    "setsockopt",
    "getsockopt",
    "shutdown",
)
NAMESPACE_SYSCALLS = ("unshare", "setns")
BACKGROUND_SYSCALLS = ("setsid", "setpgid")


def main(argv: list[str]) -> int:
    if len(argv) >= 5 and argv[1] == "--join-cgroup" and argv[3] == "--":
        # Only the root launcher invokes this stage, in an isolated interpreter
        # and a clean environment. Join before dropping privileges or execing.
        if os.geteuid() != 0:
            raise RuntimeError("cgroup joining requires the trusted supervisor")
        (pathlib.Path(argv[2]) / "cgroup.procs").write_text(str(os.getpid()))
        os.execve(argv[4], argv[4:], os.environ)
    ready_fd = None
    start_gate_fd = None
    while len(argv) > 4 and argv[3] in {"--ready-fd", "--start-gate-fd"}:
        if argv[3] == "--ready-fd":
            ready_fd = int(argv[4])
        else:
            start_gate_fd = int(argv[4])
        argv = argv[:3] + argv[5:]
    allow_network, allow_background, environment, command = _arguments(argv)
    _become_subreaper()
    if os.isatty(0):
        # The trusted launcher made this guard the session leader. Claim the
        # supplied PTY so terminal-generated signals reach the user group.
        fcntl.ioctl(0, termios.TIOCSCTTY, 0)
    for signum in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP, signal.SIGQUIT, signal.SIGUSR1, signal.SIGUSR2):
        # Group/terminal signals already reach the user child. The supervisor
        # must wait for that child's handler rather than exit first and cause
        # root cleanup to kill it. Caught (not SIG_IGN) dispositions reset to
        # SIG_DFL at exec, preserving the user's normal signal contract.
        signal.signal(signum, lambda _signum, _frame: None)
    denied = list(NAMESPACE_SYSCALLS)
    if not allow_network:
        denied.extend(NETWORK_SYSCALLS)
    if not allow_background:
        denied.extend(BACKGROUND_SYSCALLS)
    _install_filter(denied)
    if ready_fd is not None:
        # The root-owned readiness pipe is never inherited by user code. At
        # this point CPU membership, UID/capability drop and seccomp are active.
        os.write(ready_fd, b"R")
        os.close(ready_fd)
    if start_gate_fd is not None:
        try:
            if os.read(start_gate_fd, 1) != b"G":
                raise RuntimeError("sandbox process initialization was not committed")
        finally:
            os.close(start_gate_fd)
    child = os.fork()
    if child == 0:
        try:
            os.execvpe(command[0], command, environment)
        except OSError as exc:
            os.write(2, f"sandbox command launch failed: {exc.strerror}\n".encode())
            os._exit(126 if exc.errno == errno.EACCES else 127)
    status = _wait_for(child)
    if not allow_background:
        _terminate_group_members(os.getpgrp())
    _reap_children()
    code = os.waitstatus_to_exitcode(status)
    return code if code >= 0 else 128 + abs(code)


def _arguments(argv: list[str]) -> tuple[bool, bool, dict[str, str], list[str]]:
    if len(argv) < 7 or argv[3] != "--environment-json" or argv[5] != "--":
        raise SystemExit("usage: runtime_guard.py NETWORK BACKGROUND --environment-json JSON -- COMMAND [ARGS...]")
    network = argv[1]
    background = argv[2]
    if network not in {"--allow-network", "--deny-network"}:
        raise SystemExit("invalid network policy")
    if background not in {"--allow-background", "--deny-background"}:
        raise SystemExit("invalid background policy")
    environment = json.loads(argv[4])
    if not isinstance(environment, dict) or any(
        not isinstance(k, str) or not isinstance(v, str) or not k or "=" in k or "\x00" in k + v
        for k, v in environment.items()
    ):
        raise SystemExit("invalid command environment")
    return network == "--allow-network", background == "--allow-background", environment, argv[6:]


def _become_subreaper() -> None:
    libc = ctypes.CDLL(None, use_errno=True)
    if libc.prctl(PR_SET_CHILD_SUBREAPER, 1, 0, 0, 0) != 0:
        code = ctypes.get_errno()
        raise OSError(code, os.strerror(code))


def _install_filter(names: list[str]) -> None:
    library_name = ctypes.util.find_library("seccomp")
    if not library_name:
        raise RuntimeError("libseccomp is unavailable")
    library = ctypes.CDLL(library_name, use_errno=True)
    library.seccomp_init.argtypes = [ctypes.c_uint32]
    library.seccomp_init.restype = ctypes.c_void_p
    library.seccomp_syscall_resolve_name.argtypes = [ctypes.c_char_p]
    library.seccomp_syscall_resolve_name.restype = ctypes.c_int
    library.seccomp_rule_add.argtypes = [ctypes.c_void_p, ctypes.c_uint32, ctypes.c_int, ctypes.c_uint]
    library.seccomp_rule_add.restype = ctypes.c_int
    library.seccomp_load.argtypes = [ctypes.c_void_p]
    library.seccomp_load.restype = ctypes.c_int
    library.seccomp_release.argtypes = [ctypes.c_void_p]
    context = library.seccomp_init(SCMP_ACT_ALLOW)
    if not context:
        raise RuntimeError("seccomp filter allocation failed")
    try:
        action = SCMP_ACT_ERRNO | errno.EPERM
        for name in names:
            number = library.seccomp_syscall_resolve_name(name.encode("ascii"))
            if number < 0:
                continue
            result = library.seccomp_rule_add(context, action, number, 0)
            if result != 0:
                raise OSError(abs(result), f"seccomp rule failed for {name}")
        result = library.seccomp_load(context)
        if result != 0:
            raise OSError(abs(result), "seccomp filter load failed")
    finally:
        library.seccomp_release(context)


def _wait_for(child: int) -> int:
    while True:
        try:
            waited, status = os.waitpid(child, 0)
            if waited == child:
                return status
        except InterruptedError:
            continue


def _terminate_group_members(process_group: int) -> None:
    own_pid = os.getpid()
    members = _group_members(process_group, own_pid)
    for member in members:
        _signal(member, signal.SIGTERM)
    deadline = time.monotonic() + 0.25
    while time.monotonic() < deadline:
        if not _group_members(process_group, own_pid):
            return
        _reap_children()
        time.sleep(0.01)
    for member in _group_members(process_group, own_pid):
        _signal(member, signal.SIGKILL)


def _group_members(process_group: int, own_pid: int) -> list[int]:
    members: list[int] = []
    for entry in pathlib.Path("/proc").iterdir():
        if not entry.name.isdigit() or int(entry.name) == own_pid:
            continue
        try:
            raw = (entry / "stat").read_text()
            suffix = raw[raw.rindex(")") + 2:].split()
            group = int(suffix[2])
        except (FileNotFoundError, PermissionError, OSError, ValueError, IndexError):
            continue
        if group == process_group:
            members.append(int(entry.name))
    return members


def _signal(pid: int, signum: int) -> None:
    try:
        os.kill(pid, signum)
    except ProcessLookupError:
        pass


def _reap_children() -> None:
    while True:
        try:
            pid, _status = os.waitpid(-1, os.WNOHANG)
        except ChildProcessError:
            return
        if pid == 0:
            return


if __name__ == "__main__":
    try:
        raise SystemExit(main(sys.argv))
    except Exception as exc:
        os.write(2, f"sandbox policy guard failed: {exc}\n".encode())
        raise SystemExit(125)
