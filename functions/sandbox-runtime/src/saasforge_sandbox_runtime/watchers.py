from __future__ import annotations

from dataclasses import dataclass
import os
import pathlib
import secrets
import stat
import time
from typing import Any

from .durations import duration_seconds
from .filesystem import relative_path, workspace
from .security import RuntimeFailure, safe_workspace_path, sha256_bytes
from .session_instance import SESSION_INSTANCE_BACKEND, backend
from .state import RuntimeStateStore, now_iso


WATCH_REGISTRY: dict[tuple[str, str, str], "WorkspaceWatch"] = {}
EMPTY_DIGEST = sha256_bytes(b"")


@dataclass(frozen=True)
class FileObservation:
    kind: str
    size: int
    modified_ns: int
    digest: str


class WorkspaceWatch:
    def __init__(
            self,
            store: RuntimeStateStore,
            session: dict[str, Any],
            watch_id: str,
            target: pathlib.Path,
            recursive: bool,
    ) -> None:
        self.store = store
        self.session = session
        self.watch_id = watch_id
        self.workspace = workspace(session).resolve()
        self.target = target
        self.recursive = recursive

    def collect(self, timeout_millis: int) -> None:
        raise NotImplementedError

    def mark_gap(self, event_type: str) -> None:
        self.store.append_watch_event(
            self.session["sandbox_id"],
            self.watch_id,
            relative_path(self.session, self.target),
            event_type,
            EMPTY_DIGEST,
            True,
        )

    def close(self) -> None:
        pass

    def append(self, path: pathlib.Path, event_type: str, *, gap: bool = False) -> None:
        if not _inside(self.workspace, path):
            self.mark_gap("PATH_ESCAPE")
            return
        self.store.append_watch_event(
            self.session["sandbox_id"],
            self.watch_id,
            path.relative_to(self.workspace).as_posix() or ".",
            event_type,
            _path_digest(path),
            gap,
        )


class PollingWorkspaceWatch(WorkspaceWatch):
    """Portable test adapter; production session instances use inotify."""

    def __init__(self, *args, **kwargs) -> None:
        super().__init__(*args, **kwargs)
        self.observations = _scan(self.workspace, self.target, self.recursive)

    def collect(self, timeout_millis: int) -> None:
        deadline = time.monotonic() + (timeout_millis / 1000)
        while True:
            current = _scan(self.workspace, self.target, self.recursive)
            if current != self.observations:
                self._record_changes(current)
                self.observations = current
                return
            if time.monotonic() >= deadline:
                return
            time.sleep(min(0.02, max(0, deadline - time.monotonic())))

    def _record_changes(self, current: dict[str, FileObservation]) -> None:
        previous_paths = set(self.observations)
        current_paths = set(current)
        for raw_path in sorted(previous_paths - current_paths):
            self.append(self.workspace / raw_path, "DELETED")
        for raw_path in sorted(current_paths - previous_paths):
            self.append(self.workspace / raw_path, "CREATED")
        for raw_path in sorted(previous_paths & current_paths):
            if self.observations[raw_path] != current[raw_path]:
                self.append(self.workspace / raw_path, "MODIFIED")


class InotifyWorkspaceWatch(WorkspaceWatch):
    def __init__(self, *args, **kwargs) -> None:
        super().__init__(*args, **kwargs)
        try:
            from inotify_simple import INotify, flags
        except ImportError as exc:
            raise RuntimeFailure(
                "SANDBOX_FILE_WATCH_UNAVAILABLE",
                "inotify support is unavailable in the session runtime",
            ) from exc
        self.flags = flags
        self.inotify = INotify()
        self.paths_by_descriptor: dict[int, pathlib.Path] = {}
        self.mask = (
            flags.CREATE
            | flags.DELETE
            | flags.MODIFY
            | flags.CLOSE_WRITE
            | flags.MOVED_FROM
            | flags.MOVED_TO
            | flags.ATTRIB
            | flags.DELETE_SELF
            | flags.MOVE_SELF
        )
        self._add_initial_watches()

    def collect(self, timeout_millis: int) -> None:
        try:
            events = self.inotify.read(timeout=timeout_millis)
        except OSError as exc:
            raise RuntimeFailure(
                "SANDBOX_FILE_WATCH_FAILED",
                "sandbox file watch could not read events",
            ) from exc
        for event in events:
            masks = self.flags.from_mask(event.mask)
            if self.flags.Q_OVERFLOW in masks:
                self.mark_gap("OVERFLOW")
                continue
            base = self.paths_by_descriptor.get(event.wd)
            if base is None:
                self.mark_gap("WATCH_DESCRIPTOR_LOST")
                continue
            if self.flags.IGNORED in masks:
                self.mark_gap("WATCH_DESCRIPTOR_LOST")
                continue
            changed = base / event.name if event.name else base
            if not self._accept(changed):
                continue
            event_type = _inotify_event_type(self.flags, masks)
            invalidated = self.flags.DELETE_SELF in masks or self.flags.MOVE_SELF in masks
            self.append(changed, event_type, gap=invalidated)
            if (
                    self.recursive
                    and self.flags.ISDIR in masks
                    and event_type == "CREATED"
                    and changed.is_dir()
                    and not changed.is_symlink()
            ):
                self._add_tree(changed)
                for raw_path in sorted(_scan(self.workspace, changed, True)):
                    candidate = self.workspace / raw_path
                    if candidate != changed:
                        self.append(candidate, "CREATED")

    def close(self) -> None:
        self.inotify.close()

    def _add_initial_watches(self) -> None:
        if self.target.is_dir():
            self._add_tree(self.target)
        else:
            self._add(self.target.parent)

    def _add_tree(self, root: pathlib.Path) -> None:
        self._add(root)
        if not self.recursive:
            return
        for current, directories, _files in os.walk(root, followlinks=False):
            current_path = pathlib.Path(current)
            directories[:] = [
                name for name in directories if not (current_path / name).is_symlink()
            ]
            for name in directories:
                self._add(current_path / name)

    def _add(self, path: pathlib.Path) -> None:
        if path.is_symlink() or not _inside(self.workspace, path):
            return
        descriptor = self.inotify.add_watch(str(path), self.mask)
        self.paths_by_descriptor[descriptor] = path

    def _accept(self, changed: pathlib.Path) -> bool:
        if not _inside(self.workspace, changed):
            return False
        if self.target.is_dir():
            return changed == self.target or self.target in changed.parents
        return changed == self.target


def file_watch(
        store: RuntimeStateStore,
        session: dict[str, Any],
        payload: dict[str, Any],
) -> dict[str, Any]:
    action = str(payload.get("action") or "")
    if action not in {"CREATE", "POLL", "CLOSE"}:
        raise RuntimeFailure("SANDBOX_FILE_WATCH_INVALID", "sandbox file watch action is invalid")
    watch_id = str(payload.get("watchId") or "")
    if action == "POLL":
        return _poll_watch(store, session, payload, watch_id)
    if action == "CLOSE":
        return _close_watch(store, session, payload, watch_id)
    if watch_id or _non_negative_int(payload.get("afterSequence", 0), "afterSequence") != 0:
        raise RuntimeFailure("SANDBOX_FILE_WATCH_INVALID", "CREATE watch must not carry a cursor")
    target = safe_workspace_path(workspace(session), payload.get("path"))
    if not target.exists():
        raise RuntimeFailure("SANDBOX_FILE_NOT_FOUND", "sandbox watch path does not exist", "PERMANENT")
    recursive = payload.get("recursive", False) is True
    watch_id = f"watch-{session['sandbox_id']}-{secrets.token_hex(8)}"
    record = {
        "watch_id": watch_id,
        "sandbox_id": session["sandbox_id"],
        "path": relative_path(session, target),
        "recursive": int(recursive),
        "status": "ACTIVE",
        "sequence": 0,
        "created_at": now_iso(),
        "updated_at": now_iso(),
    }
    store.save_watch(record)
    watch_class = InotifyWorkspaceWatch if backend() == SESSION_INSTANCE_BACKEND else PollingWorkspaceWatch
    try:
        live_watch = watch_class(store, session, watch_id, target, recursive)
    except Exception:
        store.update_watch_status(session["sandbox_id"], watch_id, "FAILED")
        raise
    WATCH_REGISTRY[_key(store, session["sandbox_id"], watch_id)] = live_watch
    return _view(record, [], attached=True, gap=False)


def close_all(store: RuntimeStateStore, session: dict[str, Any]) -> None:
    for record in store.list_watches(session["sandbox_id"]):
        key = _key(store, session["sandbox_id"], str(record["watch_id"]))
        live = WATCH_REGISTRY.pop(key, None)
        if live is not None:
            live.close()
        store.update_watch_status(session["sandbox_id"], str(record["watch_id"]), "CLOSED")


def _poll_watch(
        store: RuntimeStateStore,
        session: dict[str, Any],
        payload: dict[str, Any],
        watch_id: str,
) -> dict[str, Any]:
    record = store.watch(session["sandbox_id"], watch_id)
    if record is None:
        raise RuntimeFailure("SANDBOX_FILE_WATCH_NOT_FOUND", "sandbox file watch does not exist", "PERMANENT")
    _validate_watch_scope(session, payload, record)
    if record["status"] == "CLOSED":
        raise RuntimeFailure("SANDBOX_FILE_WATCH_CLOSED", "sandbox file watch is closed", "PERMANENT")
    after_sequence = _non_negative_int(payload.get("afterSequence", 0), "afterSequence")
    try:
        timeout_millis = round(duration_seconds(payload.get("waitTimeout", "PT0S"), allow_zero=True) * 1000)
    except RuntimeFailure as exc:
        raise RuntimeFailure("SANDBOX_FILE_WATCH_INVALID", "sandbox file watch waitTimeout is invalid") from exc
    if timeout_millis > 30_000:
        raise RuntimeFailure("SANDBOX_FILE_WATCH_INVALID", "sandbox file watch timeout is too large")
    first_sequence, _last_sequence = store.watch_event_bounds(session["sandbox_id"], watch_id)
    cursor_gap = (
        after_sequence > int(record["sequence"])
        or (first_sequence is not None and after_sequence < int(first_sequence) - 1)
    )
    key = _key(store, session["sandbox_id"], watch_id)
    live = WATCH_REGISTRY.get(key)
    if live is None:
        if record["status"] == "ACTIVE":
            store.append_watch_event(
                session["sandbox_id"], watch_id, record["path"], "RUNTIME_RESTART", EMPTY_DIGEST, True)
            store.update_watch_status(session["sandbox_id"], watch_id, "UNKNOWN")
        events = store.watch_events(session["sandbox_id"], watch_id, after_sequence)
        return _view(store.watch(session["sandbox_id"], watch_id) or record, events, attached=False, gap=True)
    live.collect(timeout_millis)
    record = store.watch(session["sandbox_id"], watch_id) or record
    retained_first, _retained_last = store.watch_event_bounds(session["sandbox_id"], watch_id)
    cursor_gap = cursor_gap or (
        retained_first is not None and after_sequence < int(retained_first) - 1
    )
    events = store.watch_events(session["sandbox_id"], watch_id, after_sequence)
    return _view(
        record,
        events,
        attached=True,
        gap=cursor_gap or any(bool(event["gap"]) for event in events),
    )


def _close_watch(
        store: RuntimeStateStore,
        session: dict[str, Any],
        payload: dict[str, Any],
        watch_id: str,
) -> dict[str, Any]:
    record = store.watch(session["sandbox_id"], watch_id)
    if record is None:
        raise RuntimeFailure("SANDBOX_FILE_WATCH_NOT_FOUND", "sandbox file watch does not exist", "PERMANENT")
    _validate_watch_scope(session, payload, record)
    live = WATCH_REGISTRY.pop(_key(store, session["sandbox_id"], watch_id), None)
    if live is not None:
        live.close()
    store.update_watch_status(session["sandbox_id"], watch_id, "CLOSED")
    return _view(store.watch(session["sandbox_id"], watch_id) or record, [], attached=False, gap=False)


def _validate_watch_scope(
        session: dict[str, Any],
        payload: dict[str, Any],
        record: dict[str, Any],
) -> None:
    requested_path = relative_path(
        session,
        safe_workspace_path(workspace(session), payload.get("path")),
    )
    if requested_path != record["path"] or (payload.get("recursive", False) is True) != bool(record["recursive"]):
        raise RuntimeFailure("SANDBOX_FILE_WATCH_SCOPE_DENIED", "sandbox file watch scope does not match")


def _view(
        record: dict[str, Any],
        events: list[dict[str, Any]],
        *,
        attached: bool,
        gap: bool,
) -> dict[str, Any]:
    return {
        "path": record["path"],
        "watchId": record["watch_id"],
        "sequence": int(record["sequence"]),
        "attached": attached,
        "gap": gap,
        "events": [
            {
                "sequence": int(event["sequence"]),
                "path": event["path"],
                "eventType": event["event_type"],
                "digest": event["digest"],
                "gap": bool(event["gap"]),
                "occurredAt": event["occurred_at"],
            }
            for event in events
        ],
    }


def _scan(
        workspace_root: pathlib.Path,
        target: pathlib.Path,
        recursive: bool,
) -> dict[str, FileObservation]:
    paths: list[pathlib.Path] = [target]
    if target.is_dir():
        if recursive:
            for current, directories, files in os.walk(target, followlinks=False):
                current_path = pathlib.Path(current)
                directories[:] = sorted(directories)
                paths.extend(current_path / name for name in directories)
                paths.extend(current_path / name for name in sorted(files))
        else:
            paths.extend(sorted(target.iterdir(), key=lambda path: path.name))
    observations: dict[str, FileObservation] = {}
    for path in paths:
        if path == target:
            continue
        if not _inside(workspace_root, path):
            continue
        try:
            metadata = path.lstat()
        except FileNotFoundError:
            continue
        relative = path.relative_to(workspace_root).as_posix()
        if stat.S_ISLNK(metadata.st_mode):
            kind = "symlink"
        elif stat.S_ISDIR(metadata.st_mode):
            kind = "directory"
        elif stat.S_ISREG(metadata.st_mode):
            kind = "file"
        else:
            kind = "other"
        observations[relative] = FileObservation(
            kind,
            metadata.st_size,
            metadata.st_mtime_ns,
            _path_digest(path),
        )
    return observations


def _path_digest(path: pathlib.Path) -> str:
    try:
        metadata = path.lstat()
        if stat.S_ISLNK(metadata.st_mode):
            return sha256_bytes(os.readlink(path).encode("utf-8", errors="surrogateescape"))
        if stat.S_ISREG(metadata.st_mode):
            return sha256_bytes(path.read_bytes())
        if stat.S_ISDIR(metadata.st_mode):
            return sha256_bytes(path.name.encode("utf-8", errors="surrogateescape"))
    except (FileNotFoundError, PermissionError, OSError):
        pass
    return EMPTY_DIGEST


def _inside(root: pathlib.Path, path: pathlib.Path) -> bool:
    absolute = pathlib.Path(os.path.abspath(path))
    return absolute == root or root in absolute.parents


def _inotify_event_type(flags, masks) -> str:
    if flags.DELETE in masks or flags.DELETE_SELF in masks or flags.MOVED_FROM in masks:
        return "DELETED"
    if flags.CREATE in masks or flags.MOVED_TO in masks:
        return "CREATED"
    return "MODIFIED"


def _non_negative_int(value: Any, name: str) -> int:
    try:
        parsed = int(value)
    except (TypeError, ValueError, OverflowError) as exc:
        raise RuntimeFailure("SANDBOX_FILE_WATCH_INVALID", f"sandbox file watch {name} is invalid") from exc
    if parsed < 0:
        raise RuntimeFailure("SANDBOX_FILE_WATCH_INVALID", f"sandbox file watch {name} is invalid")
    return parsed


def _key(store: RuntimeStateStore, sandbox_id: str, watch_id: str) -> tuple[str, str, str]:
    return (str(store.root), sandbox_id, watch_id)
