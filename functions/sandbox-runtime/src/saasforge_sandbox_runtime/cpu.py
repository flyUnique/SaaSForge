"""Kernel CPU bandwidth ceilings, never a CPU-time lifetime budget.

Delegated cgroups provide a command-tree quota. Without delegation, a read-only
inherited quota can satisfy a requested ceiling, but cannot promise reservation
or independent capacity: all processes in that container share the quota.
"""

from __future__ import annotations

from dataclasses import dataclass
import os
import pathlib
import stat
import subprocess
import threading
import time
import uuid

from .security import RuntimeFailure


CGROUP_MOUNT = pathlib.Path("/sys/fs/cgroup")
CGROUP_MEMBERSHIP = pathlib.Path("/proc/self/cgroup")
MOUNTINFO = pathlib.Path("/proc/self/mountinfo")
DELEGATION_ENV = "SANDBOX_CPU_CGROUP_ROOT"
PERIOD_US = 100_000


@dataclass(frozen=True)
class CpuQuota:
    path: pathlib.Path | None = None

    @classmethod
    def acquire(cls, cpu_count: float) -> CpuQuota:
        created = None
        try:
            current, read_only = _current_cgroup()
            delegation = os.environ.get(DELEGATION_ENV)
            if delegation is not None:
                root = pathlib.Path(delegation)
                # The supervisor must be in a sibling leaf: cgroup v2 forbids
                # internal processes on a node that distributes CPU to children.
                if not root.is_absolute() or root.resolve(strict=True) != root or not root.is_relative_to(CGROUP_MOUNT):
                    raise ValueError("CPU delegation must be inside the visible cgroup mount")
                for directory in (root, *root.parents):
                    metadata = directory.stat()
                    if metadata.st_uid != 0 or stat.S_IMODE(metadata.st_mode) & 0o022:
                        raise ValueError("CPU delegation must be controlled by root")
                    if directory == CGROUP_MOUNT:
                        break
                if "cpu" not in (root / "cgroup.subtree_control").read_text().split():
                    raise ValueError("CPU controller is not delegated")
                quota = int(cpu_count * PERIOD_US)
                if quota < 1000:
                    raise ValueError("requested CPU quota is below the supported kernel period resolution")
                created = root / ("saasforge-command-" + uuid.uuid4().hex)
                created.mkdir(mode=0o700)
                (created / "cpu.max").write_text(f"{quota} {PERIOD_US}")
                if (created / "cpu.max").read_text().split() != [str(quota), str(PERIOD_US)]:
                    raise ValueError("CPU quota was not installed")
                return cls(created)
            if not read_only:
                raise ValueError("inherited CPU controller must be mounted read-only")
            ceilings = []
            for directory in (current, *current.parents):
                limit = directory / "cpu.max"
                if limit.exists():
                    maximum, period = limit.read_text().split()
                    if int(period) <= 0:
                        raise ValueError("invalid CPU bandwidth period")
                    if maximum != "max":
                        if int(maximum) <= 0:
                            raise ValueError("invalid CPU bandwidth quota")
                        ceilings.append(int(maximum) / int(period))
                if directory == CGROUP_MOUNT:
                    break
            if not ceilings or min(ceilings) > cpu_count:
                raise ValueError("inherited CPU ceiling exceeds the requested cpuCount or is unlimited")
            return cls()
        except (OSError, ValueError, OverflowError) as exc:
            if created is not None:
                cls(created).release_empty()
            raise RuntimeFailure(
                "SANDBOX_CPU_LIMIT_UNAVAILABLE",
                "sandbox CPU ceiling cannot be enforced; configure a cgroup v2 quota no greater than "
                "cpuCount or a root-owned delegated CPU cgroup",
            ) from exc

    def release_empty(self) -> None:
        if self.path is not None:
            try:
                self.path.rmdir()
            except (FileNotFoundError, OSError):
                # Populated groups must retain their kernel limits.
                pass

    def release_after(self, process: subprocess.Popen[bytes]) -> None:
        if self.path is None:
            return

        def clean_up() -> None:
            process.wait()
            while self.path.exists():
                self.release_empty()
                if self.path.exists():
                    time.sleep(1)

        threading.Thread(target=clean_up, name="sandbox-cpu-cgroup-reaper", daemon=True).start()


def _current_cgroup() -> tuple[pathlib.Path, bool]:
    """Require an actual cgroup2 mount; ordinary files cannot attest a quota."""
    mount = None
    for line in MOUNTINFO.read_text().splitlines():
        fields = line.split()
        separator = fields.index("-")
        if fields[4] == str(CGROUP_MOUNT) and fields[separator + 1] == "cgroup2":
            mount = fields
            break
    if mount is None:
        raise ValueError("cgroup v2 is unavailable")
    membership = next((line[3:] for line in CGROUP_MEMBERSHIP.read_text().splitlines() if line.startswith("0::")), "")
    relative = pathlib.PurePosixPath(membership)
    if not relative.is_absolute() or ".." in relative.parts:
        raise ValueError("current cgroup is outside the visible hierarchy")
    # A non-root mount can expose only a subtree of the membership namespace.
    mount_root = pathlib.PurePosixPath(mount[3])
    current = CGROUP_MOUNT / relative.relative_to(mount_root)
    if current.resolve(strict=True) != current:
        raise ValueError("invalid cgroup membership")
    return current, "ro" in mount[5].split(",")
