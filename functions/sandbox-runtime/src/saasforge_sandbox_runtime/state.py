from __future__ import annotations

import json
import fcntl
import os
import pathlib
import sqlite3
import threading
from collections.abc import Iterator
from contextlib import contextmanager
from datetime import UTC, datetime
from typing import Any


STREAM_LOCK = threading.Lock()
WATCH_LOCK = threading.Lock()
WATCH_EVENT_LIMIT = 4096
WORKSPACE_BINDING_MARKER = ".workspace-binding"


class RuntimeStateStore:
    def __init__(self, root: str | pathlib.Path) -> None:
        self.root = pathlib.Path(root).resolve()
        self.root.mkdir(parents=True, exist_ok=True)
        self.root.chmod(0o711)
        self.workspace_root = self.root / "workspaces"
        self.snapshot_root = self.root / "snapshots"
        self.spool_root = self.root / "spool"
        self.workspace_root.mkdir(mode=0o711, exist_ok=True)
        self.workspace_root.chmod(0o711)
        self.snapshot_root.mkdir(mode=0o700, exist_ok=True)
        self.snapshot_root.chmod(0o700)
        self.spool_root.mkdir(mode=0o700, exist_ok=True)
        self.spool_root.chmod(0o700)
        self.database_path = self.root / "runtime.sqlite3"
        self._initialise()

    @contextmanager
    def operation_lock(self):
        # A filesystem lock also serializes independent cloud-function ingress processes.
        lock_path = self.root / 'operations.lock'
        with lock_path.open('a') as lock:
            lock_path.chmod(0o600)
            fcntl.flock(lock.fileno(), fcntl.LOCK_EX)
            try:
                yield lock
            finally:
                fcntl.flock(lock.fileno(), fcntl.LOCK_UN)

    @contextmanager
    def release_while_waiting(self, lock):
        fcntl.flock(lock.fileno(), fcntl.LOCK_UN)
        try:
            yield
        finally:
            fcntl.flock(lock.fileno(), fcntl.LOCK_EX)

    def sessions(self) -> list[dict[str, Any]]:
        with self.connect() as connection:
            return [dict(row) for row in connection.execute('SELECT * FROM sessions')]

    def bind_workspace(self, workspace_binding: str) -> None:
        marker = self.root / WORKSPACE_BINDING_MARKER
        try:
            try:
                descriptor = os.open(marker, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_CLOEXEC, 0o600)
            except FileExistsError:
                descriptor = None
            if descriptor is not None:
                try:
                    os.write(descriptor, workspace_binding.encode("utf-8"))
                    os.fsync(descriptor)
                finally:
                    os.close(descriptor)
            marker.chmod(0o600)
            persisted = marker.read_text(encoding="utf-8")
        except OSError as exc:
            from .security import RuntimeFailure

            raise RuntimeFailure(
                "SANDBOX_EXECUTION_UNAVAILABLE",
                "durable workspace binding marker is unavailable",
            ) from exc
        if persisted != workspace_binding:
            from .security import RuntimeFailure

            raise RuntimeFailure(
                "SANDBOX_WORKSPACE_BINDING_MISMATCH",
                "runtime storage belongs to a different workspace binding",
                "LEASE_LOST",
            )

    @contextmanager
    def connect(self) -> Iterator[sqlite3.Connection]:
        connection = sqlite3.connect(self.database_path)
        try:
            self._secure_database_files()
            connection.row_factory = sqlite3.Row
            connection.execute("PRAGMA foreign_keys = ON")
            connection.execute("PRAGMA busy_timeout = 5000")
            yield connection
            connection.commit()
        except Exception:
            connection.rollback()
            raise
        finally:
            connection.close()
            self._secure_database_files()

    def session(self, sandbox_id: str) -> dict[str, Any] | None:
        with self.connect() as connection:
            row = connection.execute("SELECT * FROM sessions WHERE sandbox_id = ?", (sandbox_id,)).fetchone()
            return _row(row)

    def save_session(self, session: dict[str, Any]) -> None:
        with self.connect() as connection:
            connection.execute(
                """
                INSERT INTO sessions (
                    sandbox_id, tenant_id, source_app_id, provider_scope_tag, reference, status,
                    fence, profile_digest, template_digest, route_binding_digest, workspace_path,
                    carrier_agent_id, epoch, descriptor_json, resource_attempt_json, expires_at,
                    created_at, updated_at, execution_json
                ) VALUES (
                    :sandbox_id, :tenant_id, :source_app_id, :provider_scope_tag, :reference, :status,
                    :fence, :profile_digest, :template_digest, :route_binding_digest, :workspace_path,
                    :carrier_agent_id, :epoch, :descriptor_json, :resource_attempt_json, :expires_at,
                    :created_at, :updated_at, :execution_json
                )
                ON CONFLICT(sandbox_id) DO UPDATE SET
                    status = excluded.status,
                    fence = excluded.fence,
                    workspace_path = excluded.workspace_path,
                    carrier_agent_id = excluded.carrier_agent_id,
                    epoch = excluded.epoch,
                    descriptor_json = excluded.descriptor_json,
                    resource_attempt_json = excluded.resource_attempt_json,
                    expires_at = excluded.expires_at,
                    updated_at = excluded.updated_at,
                    execution_json = excluded.execution_json
                """,
                session,
            )

    def receipt(self, idempotency_key: str) -> dict[str, Any] | None:
        with self.connect() as connection:
            row = connection.execute(
                "SELECT request_digest, response_json FROM receipts WHERE idempotency_key = ?",
                (idempotency_key,),
            ).fetchone()
            if row is None:
                return None
            return {
                "request_digest": row["request_digest"],
                "response": json.loads(row["response_json"]),
            }

    def save_receipt(self, idempotency_key: str, request_digest: str, response: dict[str, Any]) -> None:
        with self.connect() as connection:
            connection.execute(
                """
                INSERT INTO receipts(idempotency_key, request_digest, response_json, created_at)
                VALUES (?, ?, ?, ?)
                """,
                (idempotency_key, request_digest, json.dumps(response, sort_keys=True), now_iso()),
            )

    def complete_receipt(self, idempotency_key: str, response: dict[str, Any]) -> None:
        with self.connect() as connection:
            connection.execute('UPDATE receipts SET response_json = ? WHERE idempotency_key = ?', (json.dumps(response, sort_keys=True), idempotency_key))

    def process(self, sandbox_id: str, process_id: str) -> dict[str, Any] | None:
        with self.connect() as connection:
            row = connection.execute(
                "SELECT * FROM processes WHERE sandbox_id = ? AND process_id = ?",
                (sandbox_id, process_id),
            ).fetchone()
            return _row(row)

    def save_process(self, process: dict[str, Any]) -> None:
        with self.connect() as connection:
            connection.execute(
                """
                INSERT INTO processes (
                    sandbox_id, process_id, provider_process_id, pid, pgid, status, exit_code,
                    stdout_path, stderr_path, pty, pty_rows, pty_columns,
                    start_operation_id, start_request_digest, created_at, updated_at
                ) VALUES (
                    :sandbox_id, :process_id, :provider_process_id, :pid, :pgid, :status, :exit_code,
                    :stdout_path, :stderr_path, :pty, :pty_rows, :pty_columns,
                    :start_operation_id, :start_request_digest, :created_at, :updated_at
                )
                ON CONFLICT(sandbox_id, process_id) DO UPDATE SET
                    pid = excluded.pid,
                    pgid = excluded.pgid,
                    status = excluded.status,
                    exit_code = excluded.exit_code,
                    pty_rows = excluded.pty_rows,
                    pty_columns = excluded.pty_columns,
                    updated_at = excluded.updated_at
                """,
                process,
            )

    def list_processes(self, sandbox_id: str, limit: int) -> list[dict[str, Any]]:
        with self.connect() as connection:
            rows = connection.execute(
                "SELECT * FROM processes WHERE sandbox_id = ? ORDER BY created_at, process_id LIMIT ?",
                (sandbox_id, limit),
            ).fetchall()
            return [_row(row) for row in rows]

    def append_stream(self, sandbox_id: str, process_id: str, stream: str, data: bytes) -> None:
        with STREAM_LOCK:
            with self.connect() as connection:
                row = connection.execute(
                    "SELECT COALESCE(MAX(sequence), 0) AS last_sequence FROM streams WHERE sandbox_id = ? AND process_id = ?",
                    (sandbox_id, process_id),
                ).fetchone()
                sequence = int(row["last_sequence"]) + 1
                connection.execute(
                    """
                    INSERT INTO streams(sandbox_id, process_id, sequence, stream, data_text, occurred_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """,
                    (sandbox_id, process_id, sequence, stream, data.decode("utf-8", errors="replace"), now_iso()),
                )

    def streams(self, sandbox_id: str, process_id: str, after_sequence: int = 0) -> list[dict[str, Any]]:
        with self.connect() as connection:
            rows = connection.execute(
                """
                SELECT sequence, stream, data_text, occurred_at
                FROM streams
                WHERE sandbox_id = ? AND process_id = ? AND sequence > ?
                ORDER BY sequence
                """,
                (sandbox_id, process_id, after_sequence),
            ).fetchall()
            return [_row(row) for row in rows]

    def save_port(self, port: dict[str, Any]) -> None:
        with self.connect() as connection:
            connection.execute(
                """
                INSERT INTO ports(
                    lease_id, sandbox_id, port, protocol, status, epoch,
                    route_binding_digest, policy_json, bytes_in, bytes_out,
                    expires_at, created_at, updated_at
                ) VALUES(
                    :lease_id, :sandbox_id, :port, :protocol, :status, :epoch,
                    :route_binding_digest, :policy_json, :bytes_in, :bytes_out,
                    :expires_at, :created_at, :updated_at
                )
                ON CONFLICT(lease_id) DO UPDATE SET
                    status = excluded.status,
                    bytes_in = excluded.bytes_in,
                    bytes_out = excluded.bytes_out,
                    updated_at = excluded.updated_at
                """,
                port,
            )

    def port(self, lease_id: str) -> dict[str, Any] | None:
        with self.connect() as connection:
            row = connection.execute("SELECT * FROM ports WHERE lease_id = ?", (lease_id,)).fetchone()
            return _row(row)

    def list_ports(self, sandbox_id: str) -> list[dict[str, Any]]:
        with self.connect() as connection:
            rows = connection.execute(
                "SELECT * FROM ports WHERE sandbox_id = ? ORDER BY created_at, lease_id",
                (sandbox_id,),
            ).fetchall()
            return [_row(row) for row in rows]

    def update_port_status(self, lease_id: str, status: str) -> None:
        with self.connect() as connection:
            connection.execute(
                "UPDATE ports SET status = ?, updated_at = ? WHERE lease_id = ?",
                (status, now_iso(), lease_id),
            )

    def add_port_bytes(self, lease_id: str, bytes_in: int, bytes_out: int) -> None:
        if bytes_in == 0 and bytes_out == 0:
            return
        with self.connect() as connection:
            connection.execute(
                """
                UPDATE ports
                SET bytes_in = bytes_in + ?, bytes_out = bytes_out + ?, updated_at = ?
                WHERE lease_id = ?
                """,
                (bytes_in, bytes_out, now_iso(), lease_id),
            )

    def save_snapshot(self, snapshot: dict[str, Any]) -> None:
        with self.connect() as connection:
            connection.execute(
                """
                INSERT INTO snapshots(
                    snapshot_id, sandbox_id, provider_snapshot_id, digest, archive_path,
                    manifest_json, workspace_digest, size_bytes, created_at
                ) VALUES(
                    :snapshot_id, :sandbox_id, :provider_snapshot_id, :digest, :archive_path,
                    :manifest_json, :workspace_digest, :size_bytes, :created_at
                )
                ON CONFLICT(snapshot_id) DO UPDATE SET
                    digest = excluded.digest,
                    archive_path = excluded.archive_path,
                    manifest_json = excluded.manifest_json,
                    workspace_digest = excluded.workspace_digest,
                    size_bytes = excluded.size_bytes
                """,
                snapshot,
            )

    def snapshot(self, snapshot_id_or_ref: str) -> dict[str, Any] | None:
        with self.connect() as connection:
            row = connection.execute(
                """
                SELECT * FROM snapshots
                WHERE snapshot_id = ? OR provider_snapshot_id = ?
                """,
                (snapshot_id_or_ref, snapshot_id_or_ref),
            ).fetchone()
            return _row(row)

    def save_watch(self, watch: dict[str, Any]) -> None:
        with self.connect() as connection:
            connection.execute(
                """
                INSERT INTO watches(
                    watch_id, sandbox_id, path, recursive, status, sequence, created_at, updated_at
                ) VALUES(
                    :watch_id, :sandbox_id, :path, :recursive, :status, :sequence, :created_at, :updated_at
                )
                ON CONFLICT(watch_id) DO UPDATE SET
                    status = excluded.status,
                    sequence = excluded.sequence,
                    updated_at = excluded.updated_at
                """,
                watch,
            )

    def watch(self, sandbox_id: str, watch_id: str) -> dict[str, Any] | None:
        with self.connect() as connection:
            row = connection.execute(
                "SELECT * FROM watches WHERE sandbox_id = ? AND watch_id = ?",
                (sandbox_id, watch_id),
            ).fetchone()
            return _row(row)

    def list_watches(self, sandbox_id: str) -> list[dict[str, Any]]:
        with self.connect() as connection:
            rows = connection.execute(
                "SELECT * FROM watches WHERE sandbox_id = ? ORDER BY created_at, watch_id",
                (sandbox_id,),
            ).fetchall()
            return [_row(row) for row in rows]

    def append_watch_event(
            self,
            sandbox_id: str,
            watch_id: str,
            path: str,
            event_type: str,
            digest: str,
            gap: bool,
    ) -> int:
        with WATCH_LOCK:
            with self.connect() as connection:
                watch = connection.execute(
                    "SELECT sequence FROM watches WHERE sandbox_id = ? AND watch_id = ?",
                    (sandbox_id, watch_id),
                ).fetchone()
                if watch is None:
                    raise KeyError("watch does not exist")
                sequence = int(watch["sequence"]) + 1
                occurred_at = now_iso()
                connection.execute(
                    """
                    INSERT INTO watch_events(
                        sandbox_id, watch_id, sequence, path, event_type, digest, gap, occurred_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (sandbox_id, watch_id, sequence, path, event_type, digest, int(gap), occurred_at),
                )
                connection.execute(
                    "UPDATE watches SET sequence = ?, updated_at = ? WHERE sandbox_id = ? AND watch_id = ?",
                    (sequence, occurred_at, sandbox_id, watch_id),
                )
                connection.execute(
                    """
                    DELETE FROM watch_events
                    WHERE sandbox_id = ? AND watch_id = ? AND sequence <= ?
                    """,
                    (sandbox_id, watch_id, sequence - WATCH_EVENT_LIMIT),
                )
                return sequence

    def watch_events(self, sandbox_id: str, watch_id: str, after_sequence: int) -> list[dict[str, Any]]:
        with self.connect() as connection:
            rows = connection.execute(
                """
                SELECT sequence, path, event_type, digest, gap, occurred_at
                FROM watch_events
                WHERE sandbox_id = ? AND watch_id = ? AND sequence > ?
                ORDER BY sequence
                """,
                (sandbox_id, watch_id, after_sequence),
            ).fetchall()
            return [_row(row) for row in rows]

    def watch_event_bounds(self, sandbox_id: str, watch_id: str) -> tuple[int | None, int | None]:
        with self.connect() as connection:
            row = connection.execute(
                """
                SELECT MIN(sequence) AS first_sequence, MAX(sequence) AS last_sequence
                FROM watch_events WHERE sandbox_id = ? AND watch_id = ?
                """,
                (sandbox_id, watch_id),
            ).fetchone()
            return row["first_sequence"], row["last_sequence"]

    def update_watch_status(self, sandbox_id: str, watch_id: str, status: str) -> None:
        with self.connect() as connection:
            connection.execute(
                "UPDATE watches SET status = ?, updated_at = ? WHERE sandbox_id = ? AND watch_id = ?",
                (status, now_iso(), sandbox_id, watch_id),
            )

    def _initialise(self) -> None:
        with self.connect() as connection:
            connection.executescript(
                """
                PRAGMA journal_mode = DELETE;
                CREATE TABLE IF NOT EXISTS sessions (
                    sandbox_id TEXT PRIMARY KEY,
                    tenant_id TEXT NOT NULL,
                    source_app_id TEXT NOT NULL,
                    provider_scope_tag TEXT NOT NULL,
                    reference TEXT NOT NULL,
                    status TEXT NOT NULL,
                    fence INTEGER NOT NULL,
                    profile_digest TEXT NOT NULL,
                    template_digest TEXT NOT NULL,
                    route_binding_digest TEXT NOT NULL,
                    workspace_path TEXT NOT NULL,
                    carrier_agent_id TEXT NOT NULL,
                    epoch INTEGER NOT NULL,
                    descriptor_json TEXT NOT NULL,
                    resource_attempt_json TEXT,
                    expires_at TEXT,
                    created_at TEXT NOT NULL,
                    updated_at TEXT NOT NULL,
                    execution_json TEXT NOT NULL DEFAULT '{}'
                );
                CREATE TABLE IF NOT EXISTS receipts (
                    idempotency_key TEXT PRIMARY KEY,
                    request_digest TEXT NOT NULL,
                    response_json TEXT NOT NULL,
                    created_at TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS processes (
                    sandbox_id TEXT NOT NULL,
                    process_id TEXT NOT NULL,
                    provider_process_id TEXT NOT NULL,
                    pid INTEGER,
                    pgid INTEGER,
                    status TEXT NOT NULL,
                    exit_code INTEGER,
                    stdout_path TEXT NOT NULL,
                    stderr_path TEXT NOT NULL,
                    pty INTEGER NOT NULL,
                    pty_rows INTEGER NOT NULL DEFAULT 0,
                    pty_columns INTEGER NOT NULL DEFAULT 0,
                    start_operation_id TEXT NOT NULL,
                    start_request_digest TEXT NOT NULL,
                    created_at TEXT NOT NULL,
                    updated_at TEXT NOT NULL,
                    PRIMARY KEY(sandbox_id, process_id)
                );
                CREATE TABLE IF NOT EXISTS streams (
                    sandbox_id TEXT NOT NULL,
                    process_id TEXT NOT NULL,
                    sequence INTEGER NOT NULL,
                    stream TEXT NOT NULL,
                    data_text TEXT NOT NULL,
                    occurred_at TEXT NOT NULL,
                    PRIMARY KEY(sandbox_id, process_id, sequence)
                );
                CREATE TABLE IF NOT EXISTS ports (
                    lease_id TEXT PRIMARY KEY,
                    sandbox_id TEXT NOT NULL,
                    port INTEGER NOT NULL,
                    protocol TEXT NOT NULL,
                    status TEXT NOT NULL,
                    epoch INTEGER NOT NULL,
                    route_binding_digest TEXT NOT NULL,
                    policy_json TEXT NOT NULL,
                    bytes_in INTEGER NOT NULL DEFAULT 0,
                    bytes_out INTEGER NOT NULL DEFAULT 0,
                    expires_at TEXT NOT NULL,
                    created_at TEXT NOT NULL,
                    updated_at TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS snapshots (
                    snapshot_id TEXT PRIMARY KEY,
                    sandbox_id TEXT NOT NULL,
                    provider_snapshot_id TEXT NOT NULL,
                    digest TEXT NOT NULL,
                    archive_path TEXT NOT NULL,
                    manifest_json TEXT NOT NULL DEFAULT '[]',
                    workspace_digest TEXT NOT NULL DEFAULT '',
                    size_bytes INTEGER NOT NULL DEFAULT 0,
                    created_at TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS watches (
                    watch_id TEXT PRIMARY KEY,
                    sandbox_id TEXT NOT NULL,
                    path TEXT NOT NULL,
                    recursive INTEGER NOT NULL,
                    status TEXT NOT NULL,
                    sequence INTEGER NOT NULL,
                    created_at TEXT NOT NULL,
                    updated_at TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS watch_events (
                    sandbox_id TEXT NOT NULL,
                    watch_id TEXT NOT NULL,
                    sequence INTEGER NOT NULL,
                    path TEXT NOT NULL,
                    event_type TEXT NOT NULL,
                    digest TEXT NOT NULL,
                    gap INTEGER NOT NULL,
                    occurred_at TEXT NOT NULL,
                    PRIMARY KEY(sandbox_id, watch_id, sequence)
                );
                CREATE TABLE IF NOT EXISTS provider_event_slots (
                    slot_key TEXT PRIMARY KEY,
                    provider_event_id TEXT NOT NULL,
                    canonical_event_digest TEXT NOT NULL,
                    response_json TEXT NOT NULL,
                    created_at TEXT NOT NULL
                );
                """
            )
            columns = {row[1] for row in connection.execute('PRAGMA table_info(sessions)')}
            if 'execution_json' not in columns:
                connection.execute("ALTER TABLE sessions ADD COLUMN execution_json TEXT NOT NULL DEFAULT '{}'")
            process_columns = {row[1] for row in connection.execute('PRAGMA table_info(processes)')}
            if 'pty_rows' not in process_columns:
                connection.execute("ALTER TABLE processes ADD COLUMN pty_rows INTEGER NOT NULL DEFAULT 0")
            if 'pty_columns' not in process_columns:
                connection.execute("ALTER TABLE processes ADD COLUMN pty_columns INTEGER NOT NULL DEFAULT 0")
            if 'start_operation_id' not in process_columns:
                connection.execute("ALTER TABLE processes ADD COLUMN start_operation_id TEXT NOT NULL DEFAULT ''")
            if 'start_request_digest' not in process_columns:
                connection.execute("ALTER TABLE processes ADD COLUMN start_request_digest TEXT NOT NULL DEFAULT ''")
            snapshot_columns = {row[1] for row in connection.execute('PRAGMA table_info(snapshots)')}
            if 'manifest_json' not in snapshot_columns:
                connection.execute("ALTER TABLE snapshots ADD COLUMN manifest_json TEXT NOT NULL DEFAULT '[]'")
            if 'workspace_digest' not in snapshot_columns:
                connection.execute("ALTER TABLE snapshots ADD COLUMN workspace_digest TEXT NOT NULL DEFAULT ''")
            if 'size_bytes' not in snapshot_columns:
                connection.execute("ALTER TABLE snapshots ADD COLUMN size_bytes INTEGER NOT NULL DEFAULT 0")
            port_columns = {row[1] for row in connection.execute('PRAGMA table_info(ports)')}
            if 'epoch' not in port_columns:
                connection.execute("ALTER TABLE ports ADD COLUMN epoch INTEGER NOT NULL DEFAULT 0")
            if 'route_binding_digest' not in port_columns:
                connection.execute("ALTER TABLE ports ADD COLUMN route_binding_digest TEXT NOT NULL DEFAULT ''")
            if 'policy_json' not in port_columns:
                connection.execute("ALTER TABLE ports ADD COLUMN policy_json TEXT NOT NULL DEFAULT '{}'")
            if 'bytes_in' not in port_columns:
                connection.execute("ALTER TABLE ports ADD COLUMN bytes_in INTEGER NOT NULL DEFAULT 0")
            if 'bytes_out' not in port_columns:
                connection.execute("ALTER TABLE ports ADD COLUMN bytes_out INTEGER NOT NULL DEFAULT 0")
            if 'created_at' not in port_columns:
                connection.execute("ALTER TABLE ports ADD COLUMN created_at TEXT NOT NULL DEFAULT ''")
            if 'updated_at' not in port_columns:
                connection.execute("ALTER TABLE ports ADD COLUMN updated_at TEXT NOT NULL DEFAULT ''")

    def _secure_database_files(self) -> None:
        self.database_path.chmod(0o600)
        for path in (
            pathlib.Path(str(self.database_path) + "-wal"),
            pathlib.Path(str(self.database_path) + "-shm"),
        ):
            try:
                path.chmod(0o600)
            except FileNotFoundError:
                pass


def now_iso() -> str:
    return datetime.now(UTC).replace(microsecond=0).isoformat().replace("+00:00", "Z")


def _row(row: sqlite3.Row | None) -> dict[str, Any] | None:
    if row is None:
        return None
    return dict(row)
