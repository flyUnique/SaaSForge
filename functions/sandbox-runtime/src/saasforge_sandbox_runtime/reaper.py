"""Instance-local expiry cleanup that shares live process supervision state."""
from __future__ import annotations

import threading

from .security import RuntimeFailure
from .state import RuntimeStateStore


REAPER_LOCK = threading.Lock()
REAPERS: dict[str, threading.Thread] = {}


def ensure_reaper(store: RuntimeStateStore, physical_session_binding: str | None = None) -> None:
    key = str(store.root) + "\0" + (physical_session_binding or "trusted-local")
    with REAPER_LOCK:
        existing = REAPERS.get(key)
        if existing is not None and existing.is_alive():
            return
        thread = threading.Thread(
            target=_run,
            args=(str(store.root), physical_session_binding, key),
            name="sandbox-session-expiry-reaper",
            daemon=True,
        )
        REAPERS[key] = thread
        thread.start()


def _run(root: str, physical_session_binding: str | None, key: str) -> None:
    from .session import ReferenceSandboxRuntime

    store = RuntimeStateStore(root)
    try:
        while store.database_path.exists():
            try:
                with store.operation_lock():
                    runtime = ReferenceSandboxRuntime(store)
                    runtime.reap_expired(physical_session_binding)
                    if not any(
                            session["status"] in {"RUNNING", "PAUSED", "ROTATING"}
                            and _physical_session_binding(session) == physical_session_binding
                            for session in store.sessions()
                    ):
                        return
            except RuntimeFailure:
                # Cleanup remains pending when process state cannot be established.
                pass
            threading.Event().wait(0.25)
    finally:
        with REAPER_LOCK:
            if REAPERS.get(key) is threading.current_thread():
                REAPERS.pop(key, None)


def _physical_session_binding(session: dict[str, object]) -> str | None:
    import json

    execution = json.loads(str(session.get("execution_json") or "{}"))
    value = execution.get("physicalSessionBinding")
    return value if isinstance(value, str) else None
