from __future__ import annotations

import os
import pathlib
import stat
from typing import Any

from .filesystem import workspace
from .session_instance import backend
from .state import RuntimeStateStore


PROVIDER_COUNTERS = (
    "provider.cpuMillis",
    "provider.memoryByteSeconds",
    "provider.activeMillis",
    "provider.idleMillis",
)


def usage_read(store: RuntimeStateStore, session: dict[str, Any]) -> dict[str, Any]:
    processes = store.list_processes(session["sandbox_id"], 4096)
    counters = {
        "runtime.processCount": len(processes),
        "runtime.runningProcessCount": sum(1 for process in processes if process["status"] == "RUNNING"),
        "runtime.outputBytes": _output_bytes(processes),
        "runtime.workspaceBytes": _workspace_bytes(workspace(session)),
        "runtime.portIngressBytes": sum(int(port["bytes_in"]) for port in store.list_ports(session["sandbox_id"])),
        "runtime.portEgressBytes": sum(int(port["bytes_out"]) for port in store.list_ports(session["sandbox_id"])),
    }
    dimensions = {
        "runtime": "sandbox-function-v1-session-instance",
        "executionBackend": backend(),
        "runtime.processCount.available": "true",
        "runtime.runningProcessCount.available": "true",
        "runtime.outputBytes.available": "true",
        "runtime.workspaceBytes.available": "true",
        "runtime.portIngressBytes.available": "true",
        "runtime.portEgressBytes.available": "true",
        "runtime.networkBytes.available": "false",
    }
    dimensions.update({f"{counter}.available": "false" for counter in PROVIDER_COUNTERS})
    return {"counters": counters, "dimensions": dimensions}


def _output_bytes(processes: list[dict[str, Any]]) -> int:
    paths = {
        pathlib.Path(raw_path)
        for process in processes
        for raw_path in (process.get("stdout_path"), process.get("stderr_path"))
        if raw_path
    }
    total = 0
    for path in paths:
        try:
            total += path.stat().st_size
        except (FileNotFoundError, PermissionError, OSError):
            continue
    return total


def _workspace_bytes(root: pathlib.Path) -> int:
    total = 0
    for current, directories, files in os.walk(root, followlinks=False):
        current_path = pathlib.Path(current)
        directories[:] = [name for name in directories if not (current_path / name).is_symlink()]
        for name in files:
            path = current_path / name
            try:
                metadata = path.lstat()
            except (FileNotFoundError, PermissionError, OSError):
                continue
            if stat.S_ISREG(metadata.st_mode):
                total += metadata.st_size
    return total
