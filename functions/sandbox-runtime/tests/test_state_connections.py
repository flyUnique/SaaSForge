import pathlib
import sqlite3

import pytest

from saasforge_sandbox_runtime.state import RuntimeStateStore


@pytest.mark.parametrize("scenario", ["success", "invalid_database", "permission_denied"])
def test_state_connections_close_without_waiting_for_garbage_collection(tmp_path, monkeypatch, scenario):
    # Retain the handles so implicit finalization cannot hide a missing close.
    connections = []
    connect = sqlite3.connect

    def track_connection(*args, **kwargs):
        connection = connect(*args, **kwargs)
        connections.append(connection)
        return connection

    monkeypatch.setattr(sqlite3, "connect", track_connection)
    database = tmp_path / "runtime.sqlite3"
    if scenario == "invalid_database":
        database.write_bytes(b"invalid SQLite header")
        with pytest.raises(sqlite3.DatabaseError):
            RuntimeStateStore(tmp_path)
    elif scenario == "permission_denied":
        chmod = pathlib.Path.chmod

        def restrict_database(path, mode, **kwargs):
            if path == database:
                raise PermissionError("cannot secure runtime state")
            chmod(path, mode, **kwargs)

        monkeypatch.setattr(pathlib.Path, "chmod", restrict_database)
        with pytest.raises(PermissionError):
            RuntimeStateStore(tmp_path)
    else:
        assert RuntimeStateStore(tmp_path).sessions() == []

    assert connections
    for connection in connections:
        with pytest.raises(sqlite3.ProgrammingError):
            connection.execute("SELECT 1")
