from __future__ import annotations

import os
import pathlib
import platform
import re
import ctypes.util
import hashlib
import json
import stat
from http.cookies import CookieError, SimpleCookie
from typing import Mapping

from .security import RuntimeFailure


SESSION_INSTANCE_BACKEND = "session-instance"
TRUSTED_LOCAL_BACKEND = "trusted-local"
DEFAULT_USER_UID = 60000
DEFAULT_USER_GID = 60000
SETPRIV_PATH = pathlib.Path("/usr/bin/setpriv")
PRLIMIT_PATH = pathlib.Path("/usr/bin/prlimit")
GUARD_PATH = pathlib.Path("/usr/local/libexec/saasforge-sandbox-guard.py")
DEFAULT_LOCAL_RUNTIME_DIRECTORY = pathlib.Path("/tmp/saasforge-sandbox-runtime")
WORKSPACE_BINDING_PATTERN = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._:/-]{0,255}$")
PHYSICAL_BINDING_PATTERN = re.compile(r"^sha256:[0-9a-f]{64}$")
MAX_RUNTIME_IDENTITY = 2_000_000_000
RUNTIME_IDENTITY_SPAN = 1_000_000_000
REQUIRED_SUPERVISOR_CAPABILITIES = {
    0: "CHOWN",
    1: "DAC_OVERRIDE",
    5: "KILL",
    6: "SETGID",
    7: "SETUID",
    8: "SETPCAP",
}


def backend() -> str:
    selected = os.environ.get(
        "SANDBOX_EXECUTION_BACKEND",
        SESSION_INSTANCE_BACKEND,
    )
    if selected == TRUSTED_LOCAL_BACKEND:
        if os.environ.get("SANDBOX_ALLOW_TRUSTED_LOCAL_TEST_BACKEND") == "true":
            return selected
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
            "trusted-local execution is available only under the explicit test gate",
        )
    if selected != SESSION_INSTANCE_BACKEND:
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
            "unsupported execution backend",
        )
    return selected


def runtime_user() -> tuple[int, int]:
    try:
        uid = int(os.environ.get("SANDBOX_USER_UID", str(DEFAULT_USER_UID)))
        gid = int(os.environ.get("SANDBOX_USER_GID", str(DEFAULT_USER_GID)))
    except ValueError as exc:
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
            "sandbox user identity is invalid",
        ) from exc
    if uid <= 0 or gid <= 0 or uid == os.geteuid():
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
            "sandbox user must be a distinct non-root identity",
        )
    return uid, gid


def configured_runtime_directory() -> pathlib.Path:
    raw = os.environ.get("SANDBOX_RUNTIME_DIR")
    mode = backend()
    if raw is None or not raw.strip():
        if mode == TRUSTED_LOCAL_BACKEND:
            return DEFAULT_LOCAL_RUNTIME_DIRECTORY
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
            "session-instance runtime requires an explicit durable runtime directory",
        )
    path = pathlib.Path(raw)
    if not path.is_absolute() or raw != raw.strip():
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
            "sandbox runtime directory must be an absolute unpadded path",
        )
    resolved = path.resolve()
    temporary_root = pathlib.Path("/tmp").resolve()
    if mode == SESSION_INSTANCE_BACKEND and (resolved == temporary_root or temporary_root in resolved.parents):
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
            "session-instance runtime directory must be backed by durable shared storage",
        )
    if mode == SESSION_INSTANCE_BACKEND:
        configured_workspace_binding()
    return resolved


def configured_workspace_binding() -> str | None:
    value = os.environ.get("SANDBOX_WORKSPACE_BINDING")
    if value is None or not value:
        if backend() == TRUSTED_LOCAL_BACKEND:
            return None
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
            "session-instance runtime requires an explicit workspace binding",
        )
    if not WORKSPACE_BINDING_PATTERN.fullmatch(value):
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
            "sandbox workspace binding is invalid",
        )
    return value


def trusted_physical_session_binding(headers: Mapping[str, str] | None = None) -> str:
    injected = os.environ.get("SANDBOX_PHYSICAL_SESSION_BINDING")
    if injected is not None:
        if not PHYSICAL_BINDING_PATTERN.fullmatch(injected):
            raise RuntimeFailure(
                "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
                "sandbox physical session binding is invalid",
            )
        return injected

    routing_type = os.environ.get("SANDBOX_SESSION_ROUTING_TYPE", "").strip().upper()
    key_name = os.environ.get("SANDBOX_SESSION_ROUTING_KEY_NAME", "").strip()
    if routing_type not in {"HEADER", "COOKIE"} or not key_name:
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
            "sandbox session routing source is not configured",
        )
    normalized = {str(key).lower(): str(value) for key, value in (headers or {}).items()}
    if routing_type == "HEADER":
        raw = normalized.get(key_name.lower())
    else:
        cookie_header = normalized.get("cookie", "")
        cookie = SimpleCookie()
        try:
            cookie.load(cookie_header)
        except CookieError as exc:
            raise RuntimeFailure(
                "SANDBOX_PHYSICAL_SESSION_MISMATCH",
                "sandbox session routing cookie is invalid",
                "LEASE_LOST",
            ) from exc
        morsel = cookie.get(key_name)
        raw = morsel.value if morsel is not None else None
    if raw is None or not raw or raw != raw.strip():
        raise RuntimeFailure(
            "SANDBOX_PHYSICAL_SESSION_MISMATCH",
            "sandbox request did not arrive through the expected physical session",
            "LEASE_LOST",
        )
    if os.environ.get("FC_INSTANCE_ID"):
        physical_instance_id = os.environ["FC_INSTANCE_ID"]
    elif os.environ.get("TENCENTCLOUD_RUNENV") == "SCF" and os.environ.get("HOSTNAME"):
        physical_instance_id = os.environ["HOSTNAME"]
    else:
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
            "cloud runtime did not expose a provider-controlled physical instance identity",
        )
    if not physical_instance_id or physical_instance_id != physical_instance_id.strip():
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
            "cloud physical instance identity is invalid",
        )
    return "sha256:" + hashlib.sha256(physical_instance_id.encode("utf-8")).hexdigest()


def runtime_affinity(
        envelope: dict[str, object],
        trusted_physical_binding: str | None = None,
) -> tuple[str | None, str | None]:
    payload = envelope.get("payload")
    values = payload if isinstance(payload, dict) else {}
    workspace_binding = values.get("workspaceBinding")
    physical_session_binding = values.get("physicalSessionBinding")
    configured_binding = configured_workspace_binding()
    required = backend() == SESSION_INSTANCE_BACKEND or configured_binding is not None
    if required:
        if not isinstance(workspace_binding, str) or not WORKSPACE_BINDING_PATTERN.fullmatch(workspace_binding):
            raise RuntimeFailure(
                "SANDBOX_WORKSPACE_BINDING_MISMATCH",
                "runtime request does not carry the configured workspace binding",
                "LEASE_LOST",
            )
        if workspace_binding != configured_binding:
            raise RuntimeFailure(
                "SANDBOX_WORKSPACE_BINDING_MISMATCH",
                "runtime request workspace binding does not match this deployment",
                "LEASE_LOST",
            )
        if (not isinstance(physical_session_binding, str)
                or not PHYSICAL_BINDING_PATTERN.fullmatch(physical_session_binding)):
            raise RuntimeFailure(
                "SANDBOX_PHYSICAL_SESSION_MISMATCH",
                "runtime request does not carry a valid physical session binding",
                "LEASE_LOST",
            )
        if trusted_physical_binding is None or physical_session_binding != trusted_physical_binding:
            raise RuntimeFailure(
                "SANDBOX_PHYSICAL_SESSION_MISMATCH",
                "runtime request did not arrive through its bound physical session",
                "LEASE_LOST",
            )
    return (
        workspace_binding if isinstance(workspace_binding, str) else None,
        physical_session_binding if isinstance(physical_session_binding, str) else None,
    )


def allocate_runtime_identity(
        store,
        sandbox_id: str,
        reserved: set[tuple[int, int]] | None = None,
) -> tuple[int, int]:
    base_uid, _base_gid = runtime_user()
    used = set(reserved or set())
    for session in store.sessions():
        try:
            execution = json.loads(session.get("execution_json") or "{}")
            uid = int(execution["runtimeUid"])
            gid = int(execution["runtimeGid"])
            used.add((uid, gid))
        except (KeyError, TypeError, ValueError, json.JSONDecodeError):
            continue
    start = base_uid + int.from_bytes(hashlib.sha256(str(sandbox_id).encode("utf-8")).digest()[:8], "big") % RUNTIME_IDENTITY_SPAN
    for offset in range(RUNTIME_IDENTITY_SPAN):
        identity = base_uid + ((start - base_uid + offset) % RUNTIME_IDENTITY_SPAN)
        if identity <= 0 or identity > MAX_RUNTIME_IDENTITY or identity == os.geteuid():
            continue
        candidate = (identity, identity)
        if candidate not in used:
            return candidate
    raise RuntimeFailure(
        "SANDBOX_EXECUTION_UNAVAILABLE",
        "sandbox runtime identity pool is exhausted",
    )


def session_runtime_identity(session: dict[str, object]) -> tuple[int, int]:
    try:
        execution = json.loads(str(session.get("execution_json") or "{}"))
        uid = int(execution["runtimeUid"])
        gid = int(execution["runtimeGid"])
    except (KeyError, TypeError, ValueError, json.JSONDecodeError) as exc:
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
            "sandbox runtime identity is missing or invalid",
        ) from exc
    if uid <= 0 or gid <= 0 or uid > MAX_RUNTIME_IDENTITY or gid > MAX_RUNTIME_IDENTITY or uid == os.geteuid():
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_CONFIGURATION_INVALID",
            "sandbox runtime identity is outside the allowed range",
        )
    return uid, gid


def prepare_workspace(path: pathlib.Path, uid: int | None = None, gid: int | None = None) -> None:
    path.mkdir(parents=True, exist_ok=True)
    if backend() != SESSION_INSTANCE_BACKEND:
        path.chmod(0o700)
        return
    if uid is None or gid is None:
        uid, gid = runtime_user()
    flags = os.O_RDONLY | os.O_CLOEXEC | getattr(os, "O_DIRECTORY", 0) | getattr(os, "O_NOFOLLOW", 0)
    try:
        descriptor = os.open(path, flags)
        try:
            metadata = os.fstat(descriptor)
            if not stat.S_ISDIR(metadata.st_mode):
                raise RuntimeFailure(
                    "SANDBOX_EXECUTION_UNAVAILABLE",
                    "sandbox workspace is not an isolated directory",
                )
            if metadata.st_uid == uid and metadata.st_gid == gid and stat.S_IMODE(metadata.st_mode) == 0o700:
                return
            os.fchown(descriptor, 0, 0)
            os.fchmod(descriptor, 0o700)
            os.fchown(descriptor, uid, gid)
        finally:
            os.close(descriptor)
    except (AttributeError, PermissionError, OSError) as exc:
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_UNAVAILABLE",
            "sandbox workspace ownership could not be isolated",
        ) from exc


def health() -> dict[str, object]:
    mode = backend()
    capabilities = [
        "SANDBOX_LIFECYCLE",
        "PROCESS_EXEC",
        "PROCESS_INPUT",
        "PROCESS_ATTACH",
        "PROCESS_RESIZE",
        "FILES",
        "FILE_WATCH",
        "PORT_PROXY",
        "TCP_RELAY",
        "SNAPSHOT",
        "USAGE",
    ]
    if mode == TRUSTED_LOCAL_BACKEND:
        return {
            "ok": True,
            "protocolVersion": "sandbox-function-v1",
            "executionBackend": mode,
            "isolated": False,
            "capabilities": capabilities,
        }
    configured_runtime_directory()
    if platform.system() != "Linux" or os.geteuid() != 0:
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_UNAVAILABLE",
            "session-instance execution requires a root Linux runtime",
        )
    runtime_user()
    if not SETPRIV_PATH.is_file() or not os.access(SETPRIV_PATH, os.X_OK):
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_UNAVAILABLE",
            "setpriv is unavailable in the session runtime image",
        )
    if not PRLIMIT_PATH.is_file() or not os.access(PRLIMIT_PATH, os.X_OK):
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_UNAVAILABLE",
            "prlimit is unavailable in the session runtime image",
        )
    if not GUARD_PATH.is_file() or not os.access(GUARD_PATH, os.R_OK):
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_UNAVAILABLE",
            "sandbox policy guard is unavailable in the session runtime image",
        )
    if ctypes.util.find_library("seccomp") is None:
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_UNAVAILABLE",
            "libseccomp is unavailable in the session runtime image",
        )
    try:
        status = pathlib.Path("/proc/self/status").read_text()
        effective = int(status.split("CapEff:\t", 1)[1].splitlines()[0], 16)
    except (FileNotFoundError, PermissionError, OSError, ValueError, IndexError) as exc:
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_UNAVAILABLE",
            "sandbox supervisor capabilities could not be inspected",
        ) from exc
    missing = [name for bit, name in REQUIRED_SUPERVISOR_CAPABILITIES.items() if not effective & (1 << bit)]
    if missing:
        raise RuntimeFailure(
            "SANDBOX_EXECUTION_UNAVAILABLE",
            "sandbox supervisor is missing required capabilities",
        )
    return {
        "ok": True,
        "protocolVersion": "sandbox-function-v1",
        "executionBackend": mode,
        "isolated": True,
        "capabilities": capabilities,
    }


class SessionInstanceExecution:
    def __init__(self, user_uid: int | None = None, user_gid: int | None = None) -> None:
        from .launcher import ProcessLauncher

        if user_uid is None or user_gid is None:
            configured_uid, configured_gid = runtime_user()
            user_uid = configured_uid if user_uid is None else user_uid
            user_gid = configured_gid if user_gid is None else user_gid
        self.launcher = ProcessLauncher(user_uid, user_gid)

    def launch(self, spec, **stdio):
        return self.launcher.launch(spec, **stdio)
