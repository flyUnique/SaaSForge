from __future__ import annotations

import base64
from contextlib import contextmanager
import errno
import hashlib
import os
import pathlib
import stat
from typing import Any

from .security import RuntimeFailure, sha256_bytes
from .session_instance import SESSION_INSTANCE_BACKEND, backend, session_runtime_identity
from .state import RuntimeStateStore


def file_stat(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any]) -> dict[str, Any]:
    raw_path = payload.get("path")
    parts = _workspace_parts(raw_path, allow_root=True)
    try:
        descriptor = _open_path(workspace(session), parts, os.O_RDONLY)
        try:
            metadata = os.fstat(descriptor)
            if stat.S_ISDIR(metadata.st_mode):
                digest = sha256_bytes(_relative_parts(parts).encode("utf-8"))
                size = 0
                directory = True
            else:
                _require_regular_file(metadata)
                digest = _descriptor_digest(descriptor)
                size = metadata.st_size
                directory = False
            return {
                "path": _relative_parts(parts),
                "directory": directory,
                "sizeBytes": size,
                "digest": digest,
            }
        finally:
            os.close(descriptor)
    except OSError as exc:
        raise _filesystem_failure(exc) from exc


def file_read(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any]) -> dict[str, Any]:
    offset = int(payload.get("offset", 0))
    maximum = int(payload.get("maximumBytes", payload.get("maxBytes", 1024 * 1024)))
    if offset < 0 or maximum <= 0:
        raise RuntimeFailure("SANDBOX_FILE_PAYLOAD_INVALID", "sandbox file read range is invalid", "PERMANENT")
    try:
        with _parent_directory(workspace(session), payload.get("path"), create=False) as (parent_fd, leaf):
            descriptor = os.open(leaf, read_file_flags(), dir_fd=parent_fd)
            try:
                metadata = os.fstat(descriptor)
                _require_regular_file(metadata)
                os.lseek(descriptor, offset, os.SEEK_SET)
                chunk = os.read(descriptor, maximum)
                return {
                    "bytesBase64": base64.b64encode(chunk).decode("ascii"),
                    "offset": offset,
                    "eof": offset + len(chunk) >= metadata.st_size,
                    "chunkDigest": sha256_bytes(chunk if chunk else b""),
                }
            finally:
                os.close(descriptor)
    except OSError as exc:
        raise _filesystem_failure(exc) from exc


def file_write(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any]) -> dict[str, Any]:
    data = _payload_bytes(payload)
    offset = int(payload.get("offset", 0))
    if offset < 0:
        raise RuntimeFailure("SANDBOX_FILE_PAYLOAD_INVALID", "sandbox file write offset is invalid", "PERMANENT")
    expected_chunk_digest = payload.get("chunkDigest")
    if expected_chunk_digest and expected_chunk_digest != sha256_bytes(data):
        raise RuntimeFailure("SANDBOX_FILE_DIGEST_MISMATCH", "sandbox file chunk digest mismatch", "PERMANENT")
    try:
        with _parent_directory(
                workspace(session), payload.get("path"), create=True, session=session) as (parent_fd, leaf):
            descriptor = os.open(leaf, _write_flags(), 0o600, dir_fd=parent_fd)
            try:
                _require_regular_file(os.fstat(descriptor))
                os.lseek(descriptor, offset, os.SEEK_SET)
                _write_all(descriptor, data)
                if payload.get("finalChunk"):
                    os.ftruncate(descriptor, offset + len(data))
                _claim_descriptor(descriptor, session)
                whole_digest = payload.get("wholeFileDigest")
                if payload.get("finalChunk") and whole_digest and whole_digest != _descriptor_digest(descriptor):
                    raise RuntimeFailure(
                        "SANDBOX_FILE_DIGEST_MISMATCH",
                        "sandbox file digest mismatch",
                        "PERMANENT",
                    )
                return {}
            finally:
                os.close(descriptor)
    except OSError as exc:
        raise _filesystem_failure(exc) from exc


def file_mkdir(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any]) -> dict[str, Any]:
    root = workspace(session)
    if payload.get("createParents", payload.get("create_parents", False)):
        try:
            descriptor = _open_directory_path(
                root,
                _workspace_parts(payload.get("path"), allow_root=True),
                create=True,
                session=session,
            )
            os.close(descriptor)
        except OSError as exc:
            raise _filesystem_failure(exc) from exc
    else:
        try:
            with _parent_directory(root, payload.get("path"), create=False) as (parent_fd, leaf):
                os.mkdir(leaf, 0o700, dir_fd=parent_fd)
                descriptor = os.open(leaf, read_directory_flags(), dir_fd=parent_fd)
                try:
                    _claim_descriptor(descriptor, session)
                finally:
                    os.close(descriptor)
        except OSError as exc:
            raise _filesystem_failure(exc) from exc
    return {}


def file_list(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any]) -> list[dict[str, Any]]:
    limit = int(payload.get("limit", 256))
    if limit <= 0 or limit > 4096:
        raise RuntimeFailure("SANDBOX_FILE_PAYLOAD_INVALID", "sandbox file list limit is invalid", "PERMANENT")
    parts = _workspace_parts(payload.get("path"), allow_root=True)
    try:
        descriptor = _open_directory_path(workspace(session), parts, create=False)
        try:
            entries = []
            for name in sorted(os.listdir(descriptor))[:limit]:
                metadata = os.stat(name, dir_fd=descriptor, follow_symlinks=False)
                if stat.S_ISLNK(metadata.st_mode):
                    continue
                directory = stat.S_ISDIR(metadata.st_mode)
                if not directory and (not stat.S_ISREG(metadata.st_mode) or metadata.st_nlink != 1):
                    continue
                entries.append({
                    "path": _relative_parts((*parts, name)),
                    "directory": directory,
                    "sizeBytes": 0 if directory else metadata.st_size,
                })
            return entries
        finally:
            os.close(descriptor)
    except OSError as exc:
        raise _filesystem_failure(exc) from exc


def file_move(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any]) -> dict[str, Any]:
    root = workspace(session)
    try:
        with _parent_directory(root, payload.get("source"), create=False) as (source_parent, source_name):
            source_metadata = os.stat(source_name, dir_fd=source_parent, follow_symlinks=False)
            if stat.S_ISLNK(source_metadata.st_mode):
                raise RuntimeFailure(
                    "SANDBOX_FILE_PATH_DENIED",
                    "sandbox source path uses a symbolic link",
                    "PERMANENT",
                )
            with _parent_directory(
                    root, payload.get("target"), create=True, session=session) as (target_parent, target_name):
                try:
                    os.stat(target_name, dir_fd=target_parent, follow_symlinks=False)
                    target_exists = True
                except FileNotFoundError:
                    target_exists = False
                if target_exists and not payload.get("replaceExisting", False):
                    raise RuntimeFailure("SANDBOX_FILE_EXISTS", "sandbox target already exists", "PERMANENT")
                os.rename(
                    source_name,
                    target_name,
                    src_dir_fd=source_parent,
                    dst_dir_fd=target_parent,
                )
                descriptor = os.open(
                    target_name,
                    read_directory_flags() if stat.S_ISDIR(source_metadata.st_mode) else read_file_flags(),
                    dir_fd=target_parent,
                )
                try:
                    _claim_descriptor(descriptor, session)
                finally:
                    os.close(descriptor)
                return {}
    except OSError as exc:
        raise _filesystem_failure(exc) from exc


def file_remove(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any]) -> dict[str, Any]:
    try:
        with _parent_directory(workspace(session), payload.get("path"), create=False) as (parent_fd, leaf):
            try:
                metadata = os.stat(leaf, dir_fd=parent_fd, follow_symlinks=False)
            except FileNotFoundError:
                return {}
            if stat.S_ISLNK(metadata.st_mode):
                raise RuntimeFailure(
                    "SANDBOX_FILE_PATH_DENIED",
                    "sandbox removal path uses a symbolic link",
                    "PERMANENT",
                )
            if stat.S_ISDIR(metadata.st_mode):
                if payload.get("recursive", False):
                    _remove_tree(parent_fd, leaf)
                else:
                    os.rmdir(leaf, dir_fd=parent_fd)
            else:
                _require_regular_file(metadata)
                os.unlink(leaf, dir_fd=parent_fd)
            return {}
    except OSError as exc:
        raise _filesystem_failure(exc) from exc


def file_watch(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any]) -> dict[str, Any]:
    from .watchers import file_watch as watch_workspace

    return watch_workspace(store, session, payload)


def workspace(session: dict[str, Any]):
    path = pathlib.Path(session["workspace_path"])
    path.mkdir(parents=True, exist_ok=True)
    return path


def relative_path(session: dict[str, Any], path) -> str:
    return path.resolve().relative_to(workspace(session).resolve()).as_posix() or "."


def _payload_bytes(payload: dict[str, Any]) -> bytes:
    if "bytesBase64" in payload:
        return base64.b64decode(str(payload["bytesBase64"]).encode("ascii"), validate=True)
    if "bytes" in payload:
        value = payload["bytes"]
        if isinstance(value, str):
            return base64.b64decode(value.encode("ascii"), validate=True)
        if isinstance(value, list):
            return bytes(value)
    raise RuntimeFailure("SANDBOX_FILE_PAYLOAD_INVALID", "sandbox file payload is invalid", "PERMANENT")


def read_file_flags() -> int:
    return os.O_RDONLY | os.O_CLOEXEC | getattr(os, "O_NOFOLLOW", 0)


def _write_flags() -> int:
    return os.O_RDWR | os.O_CREAT | os.O_CLOEXEC | getattr(os, "O_NOFOLLOW", 0)


def read_directory_flags() -> int:
    return os.O_RDONLY | os.O_CLOEXEC | getattr(os, "O_DIRECTORY", 0) | getattr(os, "O_NOFOLLOW", 0)


@contextmanager
def _parent_directory(
        root: pathlib.Path,
        raw_path: object,
        *,
        create: bool,
        session: dict[str, Any] | None = None,
):
    parts = _workspace_parts(raw_path)
    if not parts:
        raise RuntimeFailure("SANDBOX_FILE_PATH_DENIED", "sandbox file path must name a file", "PERMANENT")
    descriptors: list[int] = []
    try:
        current = os.open(root, read_directory_flags())
        descriptors.append(current)
        for part in parts[:-1]:
            if create:
                try:
                    os.mkdir(part, 0o700, dir_fd=current)
                except FileExistsError:
                    pass
            following = os.open(part, read_directory_flags(), dir_fd=current)
            descriptors.append(following)
            current = following
            if create:
                if session is None:
                    raise RuntimeFailure(
                        "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
                        "sandbox identity is required when creating workspace directories",
                    )
                _claim_descriptor(current, session)
        yield current, parts[-1]
    except OSError as exc:
        raise _filesystem_failure(exc) from exc
    finally:
        for descriptor in reversed(descriptors):
            try:
                os.close(descriptor)
            except OSError:
                pass


def _workspace_parts(raw_path: object, *, allow_root: bool = False) -> tuple[str, ...]:
    if raw_path is None and allow_root:
        raw_path = "."
    if isinstance(raw_path, dict):
        raw_path = raw_path.get("value")
    if not isinstance(raw_path, str) or not raw_path:
        raise RuntimeFailure("SANDBOX_FILE_PATH_DENIED", "sandbox workspace path is invalid", "PERMANENT")
    candidate = pathlib.PurePosixPath(raw_path.replace("\\", "/"))
    if candidate.is_absolute() or any(part in {"", ".."} for part in candidate.parts):
        raise RuntimeFailure("SANDBOX_FILE_PATH_DENIED", "sandbox workspace path escapes the workspace", "PERMANENT")
    parts = tuple(part for part in candidate.parts if part != ".")
    if not parts and not allow_root:
        raise RuntimeFailure("SANDBOX_FILE_PATH_DENIED", "sandbox path must not name the workspace root", "PERMANENT")
    return parts


def _open_path(root: pathlib.Path, parts: tuple[str, ...], final_flags: int) -> int:
    if not parts:
        return os.open(root, read_directory_flags())
    with _parent_directory(root, "/".join(parts), create=False) as (parent_fd, leaf):
        return os.open(leaf, final_flags | os.O_CLOEXEC | getattr(os, "O_NOFOLLOW", 0), dir_fd=parent_fd)


def _open_directory_path(
        root: pathlib.Path,
        parts: tuple[str, ...],
        *,
        create: bool,
        session: dict[str, Any] | None = None,
) -> int:
    descriptor = os.open(root, read_directory_flags())
    try:
        for part in parts:
            if create:
                try:
                    os.mkdir(part, 0o700, dir_fd=descriptor)
                except FileExistsError:
                    pass
            following = os.open(part, read_directory_flags(), dir_fd=descriptor)
            if create:
                if session is None:
                    raise RuntimeFailure(
                        "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
                        "sandbox identity is required when creating workspace directories",
                    )
                _claim_descriptor(following, session)
            os.close(descriptor)
            descriptor = following
        return descriptor
    except Exception:
        os.close(descriptor)
        raise


def _relative_parts(parts: tuple[str, ...]) -> str:
    return "/".join(parts) or "."


def _remove_tree(parent_fd: int, name: str) -> None:
    directory = os.open(name, read_directory_flags(), dir_fd=parent_fd)
    try:
        for child in os.listdir(directory):
            metadata = os.stat(child, dir_fd=directory, follow_symlinks=False)
            if stat.S_ISLNK(metadata.st_mode):
                raise RuntimeFailure(
                    "SANDBOX_FILE_PATH_DENIED",
                    "sandbox removal tree contains a symbolic link",
                    "PERMANENT",
                )
            if stat.S_ISDIR(metadata.st_mode):
                _remove_tree(directory, child)
            else:
                _require_regular_file(metadata)
                os.unlink(child, dir_fd=directory)
    finally:
        os.close(directory)
    os.rmdir(name, dir_fd=parent_fd)


def _require_regular_file(metadata: os.stat_result) -> None:
    if not stat.S_ISREG(metadata.st_mode) or metadata.st_nlink != 1:
        raise RuntimeFailure(
            "SANDBOX_FILE_PATH_DENIED",
            "sandbox file must be a regular non-linked workspace file",
            "PERMANENT",
        )


def _claim_descriptor(descriptor: int, session: dict[str, Any]) -> None:
    if backend() != SESSION_INSTANCE_BACKEND:
        return
    uid, gid = session_runtime_identity(session)
    try:
        os.fchown(descriptor, uid, gid)
    except (AttributeError, PermissionError, OSError) as exc:
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_UNAVAILABLE",
            "sandbox workspace ownership could not be isolated",
        ) from exc


def _write_all(descriptor: int, data: bytes) -> None:
    written = 0
    while written < len(data):
        count = os.write(descriptor, data[written:])
        if count <= 0:
            raise OSError(errno.EIO, "file write made no progress")
        written += count


def _descriptor_digest(descriptor: int) -> str:
    digest = hashlib.sha256()
    os.lseek(descriptor, 0, os.SEEK_SET)
    while True:
        chunk = os.read(descriptor, 65536)
        if not chunk:
            break
        digest.update(chunk)
    return "sha256:" + digest.hexdigest()


def _filesystem_failure(exc: OSError) -> RuntimeFailure:
    if exc.errno in {errno.ELOOP, errno.ENOTDIR}:
        return RuntimeFailure(
            "SANDBOX_FILE_PATH_DENIED",
            "sandbox workspace path uses an unsafe link or directory",
            "PERMANENT",
        )
    if exc.errno == errno.ENOENT:
        return RuntimeFailure("SANDBOX_FILE_NOT_FOUND", "sandbox file does not exist", "PERMANENT")
    if exc.errno == errno.EEXIST:
        return RuntimeFailure("SANDBOX_FILE_EXISTS", "sandbox target already exists", "PERMANENT")
    return RuntimeFailure("SANDBOX_FILE_OPERATION_FAILED", "sandbox file operation failed")
