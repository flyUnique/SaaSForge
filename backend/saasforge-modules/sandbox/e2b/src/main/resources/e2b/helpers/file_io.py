"""Bounded file I/O over the official envd Process API; requires Python 3.

This helper is a file operation, not an untrusted-process security boundary.
Requests use stdin so maximum-sized chunks never exceed Linux argv limits.
"""
import base64
import ctypes
import errno
import fcntl
import hashlib
import json
import os
import shutil
import stat
import sys

MAX_CHUNK = 1024 * 1024
mutating = False


def digest_prefix(file, length):
    result = hashlib.sha256()
    file.seek(0)
    remaining = length
    while remaining:
        chunk = file.read(min(65536, remaining))
        if not chunk:
            raise ValueError("FILE_CHANGED")
        result.update(chunk)
        remaining -= len(chunk)
    return result


def absolute_path(path):
    if not isinstance(path, str) or not os.path.isabs(path) or ".." in path.split("/"):
        raise ValueError("INVALID_PATH")
    return path


def flag(request, name):
    value = request[name]
    if type(value) is not bool:
        raise ValueError("INVALID_REQUEST")
    return value


def move_without_replacement(source, target):
    # An existence check followed by rename would overwrite a racing target.
    # Linux is the deployment platform; Darwin supports local contract tests.
    libc = ctypes.CDLL(None, use_errno=True)
    if sys.platform == "linux" and hasattr(libc, "renameat2"):
        rename = libc.renameat2
        rename.argtypes = [ctypes.c_int, ctypes.c_char_p, ctypes.c_int, ctypes.c_char_p, ctypes.c_uint]
        rename.restype = ctypes.c_int
        result = rename(-100, os.fsencode(source), -100, os.fsencode(target), 1)  # RENAME_NOREPLACE
    elif sys.platform == "darwin" and hasattr(libc, "renamex_np"):
        rename = libc.renamex_np
        rename.argtypes = [ctypes.c_char_p, ctypes.c_char_p, ctypes.c_uint]
        rename.restype = ctypes.c_int
        result = rename(os.fsencode(source), os.fsencode(target), 4)  # RENAME_EXCL
    else:
        raise ValueError("ATOMIC_MOVE_UNAVAILABLE")
    if result:
        failure = ctypes.get_errno()
        if failure in (errno.ENOSYS, errno.EINVAL, errno.ENOTSUP):
            raise ValueError("ATOMIC_MOVE_UNAVAILABLE")
        raise OSError(failure, "atomic move failed")


try:
    raw = sys.stdin.buffer.read(2 * MAX_CHUNK + 1)
    if len(raw) > 2 * MAX_CHUNK:
        raise ValueError("REQUEST_TOO_LARGE")
    request = json.loads(raw)
    path = absolute_path(request["path"])
    action = request["action"]
    if action == "stat":
        details = os.stat(path)
        directory = stat.S_ISDIR(details.st_mode)
        if directory:
            digest = hashlib.sha256(b"").hexdigest()
        else:
            with open(path, "rb") as file:
                fcntl.flock(file.fileno(), fcntl.LOCK_SH)
                digest = digest_prefix(file, details.st_size).hexdigest()
        result = {"directory": directory, "size": details.st_size, "digest": "sha256:" + digest}
    elif action == "read":
        offset = request["offset"]
        maximum = request["maximumBytes"]
        if not isinstance(offset, int) or offset < 0 or not 0 < maximum <= MAX_CHUNK:
            raise ValueError("INVALID_RANGE")
        with open(path, "rb") as file:
            fcntl.flock(file.fileno(), fcntl.LOCK_SH)
            file.seek(offset)
            data = file.read(maximum)
            eof = file.tell() >= os.fstat(file.fileno()).st_size
        result = {"data": base64.b64encode(data).decode("ascii"), "eof": eof}
    elif action == "write":
        offset = request["offset"]
        data = base64.b64decode(request["data"], validate=True)
        if not isinstance(offset, int) or offset < 0 or len(data) > MAX_CHUNK \
                or not data and (offset != 0 or not request["final"]):
            raise ValueError("INVALID_RANGE")
        os.makedirs(os.path.dirname(path), exist_ok=True)
        # O_CREAT does not truncate the old file before final digest verification.
        descriptor = os.open(path, os.O_RDWR | os.O_CREAT, 0o600)
        with os.fdopen(descriptor, "r+b") as file:
            fcntl.flock(file.fileno(), fcntl.LOCK_EX)
            if offset > os.fstat(file.fileno()).st_size:
                raise ValueError("INVALID_OFFSET")
            if request["final"]:
                digest = digest_prefix(file, offset)
                digest.update(data)
                if "sha256:" + digest.hexdigest() != request["wholeDigest"]:
                    raise ValueError("DIGEST_MISMATCH")
            mutating = True
            file.seek(offset)
            file.write(data)
            if offset == 0 or request["final"]:
                file.truncate(offset + len(data))
            file.flush()
            os.fsync(file.fileno())
        result = {"writtenBytes": len(data)}
    elif action == "mkdir":
        if flag(request, "createParents"):
            # A multi-directory creation may partially succeed before failure.
            mutating = True
            os.makedirs(path, exist_ok=True)
        else:
            os.mkdir(path)
        result = {}
    elif action == "move":
        target = absolute_path(request["target"])
        if flag(request, "replaceExisting"):
            os.replace(path, target)
        else:
            move_without_replacement(path, target)
        # Deliberately no copy/delete fallback for EXDEV or nonempty directories.
        result = {}
    elif action == "remove":
        recursive = flag(request, "recursive")
        if stat.S_ISDIR(os.lstat(path).st_mode):
            if recursive:
                mutating = True
                shutil.rmtree(path)
            else:
                os.rmdir(path)
        else:
            os.unlink(path)
        result = {}
    else:
        raise ValueError("UNSUPPORTED_ACTION")
    print(json.dumps(result, separators=(",", ":")))
except ValueError as error:
    safe = str(error)
    if safe not in {"FILE_CHANGED", "REQUEST_TOO_LARGE", "INVALID_PATH", "INVALID_RANGE", "INVALID_OFFSET",
                    "DIGEST_MISMATCH", "UNSUPPORTED_ACTION", "ATOMIC_MOVE_UNAVAILABLE"}:
        safe = "INVALID_REQUEST"
    print(json.dumps({"error": safe, "acceptanceUnknown": mutating}))
except OSError as error:
    code = {errno.ENOENT: "FILE_NOT_FOUND", errno.EEXIST: "FILE_ALREADY_EXISTS",
            errno.ENOTEMPTY: "DIRECTORY_NOT_EMPTY", errno.EXDEV: "CROSS_DEVICE_MOVE_UNSUPPORTED",
            errno.EACCES: "FILE_ACCESS_DENIED", errno.EPERM: "FILE_ACCESS_DENIED"}.get(error.errno, "FILE_IO_FAILED")
    print(json.dumps({"error": code, "acceptanceUnknown": mutating}))
