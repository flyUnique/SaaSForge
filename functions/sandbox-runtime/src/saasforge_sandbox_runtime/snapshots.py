from __future__ import annotations

import ctypes
import errno
import json
import os
import pathlib
import secrets
import shutil
import stat
import tarfile
import tempfile
from dataclasses import dataclass
from typing import Any

from .filesystem import read_directory_flags, read_file_flags, workspace
from .security import RuntimeFailure, canonical_json_bytes, sha256_bytes
from .state import RuntimeStateStore, now_iso


@dataclass(frozen=True)
class _CapturedEntry:
    metadata: os.stat_result
    directory: _CapturedDirectory | None


@dataclass(frozen=True)
class _CapturedDirectory:
    metadata: os.stat_result
    entries: dict[str, _CapturedEntry]


def create_snapshot(
        store: RuntimeStateStore,
        session: dict[str, Any],
        payload: dict[str, Any],
        snapshot_id: str,
) -> dict[str, Any]:
    options = payload.get("snapshot") if isinstance(payload.get("snapshot"), dict) else payload
    if options.get("includeMemory") is True:
        raise RuntimeFailure(
            "SANDBOX_MEMORY_SNAPSHOT_UNSUPPORTED",
            "session-instance snapshots preserve only workspace files",
        )
    existing = store.snapshot(snapshot_id)
    if existing is not None:
        if existing["sandbox_id"] != session["sandbox_id"]:
            raise RuntimeFailure("SANDBOX_SNAPSHOT_SCOPE_DENIED", "snapshot belongs to another sandbox")
        existing_archive = pathlib.Path(existing["archive_path"])
        if not existing_archive.is_file() or sha256_bytes(existing_archive.read_bytes()) != existing["digest"]:
            raise RuntimeFailure("SANDBOX_SNAPSHOT_INVALID", "persisted snapshot integrity verification failed")
        return _snapshot_view(existing)
    provider_snapshot_id = f"snapshot-{snapshot_id}"
    archive_path = store.snapshot_root / f"{provider_snapshot_id}.tar"
    temporary_archive = store.snapshot_root / f".{provider_snapshot_id}.{os.getpid()}.tmp"
    root = workspace(session)
    capture_root = pathlib.Path(tempfile.mkdtemp(prefix="snapshot-capture-", dir=store.snapshot_root))
    try:
        _capture_workspace(root, capture_root)
        _flush_tree(capture_root)
        expected_manifest = _manifest(capture_root)
        _write_archive(capture_root, temporary_archive)
        _fsync_file(temporary_archive)
        verification_root = pathlib.Path(tempfile.mkdtemp(prefix="snapshot-verify-", dir=store.snapshot_root))
        try:
            _extract_validated(temporary_archive, verification_root)
            verified_manifest = _manifest(verification_root)
            if verified_manifest != expected_manifest:
                raise RuntimeFailure(
                    "SANDBOX_SNAPSHOT_INCONSISTENT",
                    "workspace changed while the snapshot was being created",
                    "ACCEPTANCE_UNKNOWN",
                )
            manifest = verified_manifest
        finally:
            shutil.rmtree(verification_root, ignore_errors=True)
        os.replace(temporary_archive, archive_path)
    finally:
        temporary_archive.unlink(missing_ok=True)
        shutil.rmtree(capture_root, ignore_errors=True)
    _fsync_directory(store.snapshot_root)
    archive_digest = sha256_bytes(archive_path.read_bytes())
    workspace_digest = sha256_bytes(canonical_json_bytes(manifest))
    size_bytes = sum(item["sizeBytes"] for item in manifest if item["type"] == "file")
    record = {
        "snapshot_id": snapshot_id,
        "sandbox_id": session["sandbox_id"],
        "provider_snapshot_id": provider_snapshot_id,
        "digest": archive_digest,
        "archive_path": str(archive_path),
        "manifest_json": json.dumps(manifest, sort_keys=True, separators=(",", ":")),
        "workspace_digest": workspace_digest,
        "size_bytes": size_bytes,
        "created_at": now_iso(),
    }
    store.save_snapshot(record)
    return _snapshot_view(record)


def restore_snapshot(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any]) -> dict[str, Any]:
    snapshot_ref = str(payload.get("snapshot") or payload.get("providerSnapshotId") or payload.get("snapshotId"))
    snapshot = store.snapshot(snapshot_ref)
    if snapshot is None:
        raise RuntimeFailure("SANDBOX_SNAPSHOT_NOT_FOUND", "sandbox snapshot does not exist", "PERMANENT")
    if snapshot["sandbox_id"] != session["sandbox_id"]:
        raise RuntimeFailure("SANDBOX_SNAPSHOT_SCOPE_DENIED", "snapshot belongs to another sandbox")
    archive_path = pathlib.Path(snapshot["archive_path"])
    if not archive_path.is_file() or sha256_bytes(archive_path.read_bytes()) != snapshot["digest"]:
        raise RuntimeFailure("SANDBOX_SNAPSHOT_INVALID", "snapshot integrity verification failed")
    root = workspace(session)
    expected_manifest = json.loads(snapshot["manifest_json"])
    expected_workspace_digest = sha256_bytes(canonical_json_bytes(expected_manifest))
    if expected_workspace_digest != snapshot["workspace_digest"]:
        raise RuntimeFailure("SANDBOX_SNAPSHOT_INVALID", "snapshot manifest integrity verification failed")
    restored_root = pathlib.Path(tempfile.mkdtemp(prefix=".workspace-restore-", dir=root.parent))
    try:
        _extract_validated(archive_path, restored_root)
        restored_manifest = _manifest(restored_root)
        if restored_manifest != expected_manifest:
            raise RuntimeFailure("SANDBOX_SNAPSHOT_INVALID", "snapshot files do not match the manifest")
        _flush_tree(restored_root)
        root_stat = root.stat()
        _apply_owner(restored_root, root_stat.st_uid, root_stat.st_gid)
        _exchange_directories(root, restored_root)
        _fsync_directory(root.parent)
        # After an exchange this path contains the previous workspace.
        shutil.rmtree(restored_root, ignore_errors=True)
    except Exception:
        shutil.rmtree(restored_root, ignore_errors=True)
        raise
    return _session_view(session)


def _write_archive(root: pathlib.Path, archive_path: pathlib.Path) -> None:
    manifest = _manifest(root)
    try:
        with tarfile.open(archive_path, "w", format=tarfile.PAX_FORMAT) as archive:
            for item in manifest:
                path = root / item["path"]
                archive.add(path, arcname=item["path"], recursive=False)
    except (OSError, tarfile.TarError) as exc:
        archive_path.unlink(missing_ok=True)
        raise RuntimeFailure("SANDBOX_SNAPSHOT_FAILED", "workspace snapshot archive could not be created") from exc


def _capture_workspace(source_root: pathlib.Path, capture_root: pathlib.Path) -> None:
    try:
        source_fd = os.open(source_root, read_directory_flags())
    except OSError as exc:
        raise _capture_failure(exc) from exc
    try:
        captured = _copy_directory(source_fd, capture_root)
        _verify_captured_directory(source_fd, captured)
    finally:
        os.close(source_fd)


def _copy_directory(source_fd: int, target: pathlib.Path) -> _CapturedDirectory:
    try:
        opened_directory = os.fstat(source_fd)
        initial_names = sorted(os.listdir(source_fd))
        initial_entries = {
            name: os.stat(name, dir_fd=source_fd, follow_symlinks=False)
            for name in initial_names
        }
        captured_entries: dict[str, _CapturedEntry] = {}
        for name in initial_names:
            before = initial_entries[name]
            destination = target / name
            if stat.S_ISLNK(before.st_mode):
                raise RuntimeFailure(
                    "SANDBOX_SNAPSHOT_UNSUPPORTED_ENTRY",
                    "workspace snapshot contains a symbolic link or special file",
                )
            if stat.S_ISDIR(before.st_mode):
                child_fd = os.open(name, read_directory_flags(), dir_fd=source_fd)
                try:
                    opened = os.fstat(child_fd)
                    _same_entry(before, opened)
                    destination.mkdir(mode=0o700)
                    captured_directory = _copy_directory(child_fd, destination)
                    after = os.fstat(child_fd)
                    _same_entry(opened, after)
                    destination.chmod(stat.S_IMODE(opened.st_mode))
                    captured_entries[name] = _CapturedEntry(before, captured_directory)
                finally:
                    os.close(child_fd)
                continue
            if not stat.S_ISREG(before.st_mode) or before.st_nlink != 1:
                raise RuntimeFailure(
                    "SANDBOX_SNAPSHOT_UNSUPPORTED_ENTRY",
                    "workspace snapshot contains a symbolic link or special file",
                )
            source = os.open(name, read_file_flags(), dir_fd=source_fd)
            try:
                opened = os.fstat(source)
                _same_entry(before, opened)
                if not stat.S_ISREG(opened.st_mode) or opened.st_nlink != 1:
                    raise RuntimeFailure(
                        "SANDBOX_SNAPSHOT_UNSUPPORTED_ENTRY",
                        "workspace snapshot contains a linked or special file",
                    )
                with destination.open("xb") as output:
                    while True:
                        chunk = os.read(source, 1024 * 1024)
                        if not chunk:
                            break
                        output.write(chunk)
                    output.flush()
                    os.fsync(output.fileno())
                after = os.fstat(source)
                _same_file_version(opened, after)
                destination.chmod(stat.S_IMODE(opened.st_mode))
                captured_entries[name] = _CapturedEntry(before, None)
            finally:
                os.close(source)
        if sorted(os.listdir(source_fd)) != initial_names:
            raise RuntimeFailure(
                "SANDBOX_SNAPSHOT_INCONSISTENT",
                "workspace changed while the snapshot was being created",
                "ACCEPTANCE_UNKNOWN",
            )
        for name, before in initial_entries.items():
            current = os.stat(name, dir_fd=source_fd, follow_symlinks=False)
            _same_entry(before, current)
            if stat.S_ISREG(before.st_mode):
                _same_file_version(before, current)
        _same_directory_version(opened_directory, os.fstat(source_fd))
        return _CapturedDirectory(opened_directory, captured_entries)
    except RuntimeFailure:
        raise
    except OSError as exc:
        raise _capture_failure(exc) from exc


def _verify_captured_directory(source_fd: int, captured: _CapturedDirectory) -> None:
    try:
        _same_directory_version(captured.metadata, os.fstat(source_fd))
        current_names = sorted(os.listdir(source_fd))
        if current_names != sorted(captured.entries):
            raise RuntimeFailure(
                "SANDBOX_SNAPSHOT_INCONSISTENT",
                "workspace changed while the snapshot was being created",
                "ACCEPTANCE_UNKNOWN",
            )
        for name in current_names:
            expected = captured.entries[name]
            current = os.stat(name, dir_fd=source_fd, follow_symlinks=False)
            if expected.directory is None:
                _same_file_version(expected.metadata, current)
                continue
            _same_entry(expected.metadata, current)
            child_fd = os.open(name, read_directory_flags(), dir_fd=source_fd)
            try:
                _same_entry(expected.metadata, os.fstat(child_fd))
                _verify_captured_directory(child_fd, expected.directory)
            finally:
                os.close(child_fd)
        _same_directory_version(captured.metadata, os.fstat(source_fd))
    except RuntimeFailure:
        raise
    except OSError as exc:
        raise _capture_failure(exc) from exc


def _same_entry(expected: os.stat_result, actual: os.stat_result) -> None:
    if expected.st_dev != actual.st_dev or expected.st_ino != actual.st_ino:
        raise RuntimeFailure(
            "SANDBOX_SNAPSHOT_INCONSISTENT",
            "workspace entry changed while the snapshot was being created",
            "ACCEPTANCE_UNKNOWN",
        )


def _same_file_version(expected: os.stat_result, actual: os.stat_result) -> None:
    _same_entry(expected, actual)
    if (
            expected.st_size != actual.st_size
            or expected.st_mtime_ns != actual.st_mtime_ns
            or expected.st_ctime_ns != actual.st_ctime_ns
            or actual.st_nlink != 1
    ):
        raise RuntimeFailure(
            "SANDBOX_SNAPSHOT_INCONSISTENT",
            "workspace file changed while the snapshot was being created",
            "ACCEPTANCE_UNKNOWN",
        )


def _same_directory_version(expected: os.stat_result, actual: os.stat_result) -> None:
    _same_entry(expected, actual)
    if (
            expected.st_mtime_ns != actual.st_mtime_ns
            or expected.st_ctime_ns != actual.st_ctime_ns
    ):
        raise RuntimeFailure(
            "SANDBOX_SNAPSHOT_INCONSISTENT",
            "workspace directory changed while the snapshot was being created",
            "ACCEPTANCE_UNKNOWN",
        )


def _capture_failure(exc: OSError) -> RuntimeFailure:
    if exc.errno in {errno.ELOOP, errno.ENOTDIR}:
        return RuntimeFailure(
            "SANDBOX_SNAPSHOT_UNSUPPORTED_ENTRY",
            "workspace snapshot contains a symbolic link or special file",
        )
    return RuntimeFailure(
        "SANDBOX_SNAPSHOT_INCONSISTENT",
        "workspace changed while the snapshot was being created",
        "ACCEPTANCE_UNKNOWN",
    )


def _extract_validated(archive_path: pathlib.Path, target_root: pathlib.Path) -> None:
    seen: set[str] = set()
    try:
        with tarfile.open(archive_path, "r") as archive:
            members = archive.getmembers()
            for member in members:
                relative = pathlib.PurePosixPath(member.name)
                if (
                        relative.is_absolute()
                        or not relative.parts
                        or any(part in {"", ".", ".."} for part in relative.parts)
                        or member.name in seen
                        or not (member.isdir() or member.isreg())
                ):
                    raise RuntimeFailure("SANDBOX_SNAPSHOT_INVALID", "snapshot contains an unsafe entry")
                seen.add(member.name)
                destination = target_root.joinpath(*relative.parts)
                if member.isdir():
                    destination.mkdir(parents=True, exist_ok=True)
                    destination.chmod(member.mode & 0o777)
                    continue
                destination.parent.mkdir(parents=True, exist_ok=True)
                source = archive.extractfile(member)
                if source is None:
                    raise RuntimeFailure("SANDBOX_SNAPSHOT_INVALID", "snapshot file content is missing")
                with source, destination.open("xb") as output:
                    shutil.copyfileobj(source, output, length=1024 * 1024)
                    output.flush()
                    os.fsync(output.fileno())
                destination.chmod(member.mode & 0o777)
    except RuntimeFailure:
        raise
    except (OSError, tarfile.TarError) as exc:
        raise RuntimeFailure("SANDBOX_SNAPSHOT_INVALID", "snapshot archive could not be verified") from exc


def _manifest(root: pathlib.Path) -> list[dict[str, Any]]:
    manifest: list[dict[str, Any]] = []
    for path in sorted(root.rglob("*"), key=lambda item: item.relative_to(root).as_posix()):
        metadata = path.lstat()
        relative = path.relative_to(root).as_posix()
        if stat.S_ISLNK(metadata.st_mode) or not (stat.S_ISDIR(metadata.st_mode) or stat.S_ISREG(metadata.st_mode)):
            raise RuntimeFailure(
                "SANDBOX_SNAPSHOT_UNSUPPORTED_ENTRY",
                "workspace snapshot contains a symbolic link or special file",
            )
        if stat.S_ISDIR(metadata.st_mode):
            entry_type = "directory"
            size_bytes = 0
            digest = sha256_bytes(relative.encode("utf-8", errors="surrogateescape"))
        else:
            entry_type = "file"
            data = path.read_bytes()
            size_bytes = len(data)
            digest = sha256_bytes(data)
        manifest.append({
            "path": relative,
            "type": entry_type,
            "sizeBytes": size_bytes,
            "digest": digest,
        })
    return manifest


def _flush_tree(root: pathlib.Path) -> None:
    for path in sorted(root.rglob("*"), reverse=True):
        try:
            metadata = path.lstat()
            if stat.S_ISREG(metadata.st_mode):
                _fsync_file(path)
            elif stat.S_ISDIR(metadata.st_mode):
                _fsync_directory(path)
        except FileNotFoundError as exc:
            raise RuntimeFailure(
                "SANDBOX_SNAPSHOT_INCONSISTENT",
                "workspace changed while snapshot data was being flushed",
                "ACCEPTANCE_UNKNOWN",
            ) from exc
    _fsync_directory(root)


def _fsync_file(path: pathlib.Path) -> None:
    with path.open("rb") as handle:
        os.fsync(handle.fileno())


def _fsync_directory(path: pathlib.Path) -> None:
    try:
        descriptor = os.open(path, os.O_RDONLY)
        try:
            os.fsync(descriptor)
        finally:
            os.close(descriptor)
    except OSError:
        # Some local test filesystems do not support directory fsync. The
        # publishable Linux image does, and the file data was already fsynced.
        pass


def _apply_owner(root: pathlib.Path, uid: int, gid: int) -> None:
    if os.geteuid() != 0:
        return
    os.chown(root, uid, gid)
    for path in root.rglob("*"):
        os.chown(path, uid, gid, follow_symlinks=False)


def _exchange_directories(current: pathlib.Path, restored: pathlib.Path) -> None:
    renameat2 = getattr(ctypes.CDLL(None, use_errno=True), "renameat2", None)
    if renameat2 is not None:
        renameat2.argtypes = [ctypes.c_int, ctypes.c_char_p, ctypes.c_int, ctypes.c_char_p, ctypes.c_uint]
        renameat2.restype = ctypes.c_int
        result = renameat2(-100, os.fsencode(current), -100, os.fsencode(restored), 2)
        if result == 0:
            return
    backup = current.parent / f".{current.name}.previous-{secrets.token_hex(8)}"
    os.replace(current, backup)
    try:
        os.replace(restored, current)
    except Exception:
        os.replace(backup, current)
        raise
    os.replace(backup, restored)


def _session_view(session: dict[str, Any]) -> dict[str, Any]:
    return {
        "logicalSandboxId": session["sandbox_id"],
        "reference": session["reference"],
        "providerScopeTag": session["provider_scope_tag"],
        "status": "RUNNING",
    }


def _snapshot_view(snapshot: dict[str, Any]) -> dict[str, Any]:
    return {
        "snapshotId": snapshot["snapshot_id"],
        "providerSnapshotId": snapshot["provider_snapshot_id"],
        "digest": snapshot["digest"],
        "workspaceDigest": snapshot["workspace_digest"],
        "sizeBytes": int(snapshot["size_bytes"]),
    }
