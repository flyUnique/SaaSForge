from __future__ import annotations

import base64
import hashlib
import hmac
import json
import secrets
import select
import socket
import ssl
import threading
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from pathlib import Path
from urllib.parse import urlsplit

from .ports import port_is_current
from .security import RuntimeFailure, canonical_json_bytes
from .state import RuntimeStateStore


CAPABILITY_LIFETIME = timedelta(seconds=30)
CONNECT_TIMEOUT_SECONDS = 3
RECONNECT_DELAY_SECONDS = 0.25
MAX_CAPABILITY_BYTES = 4096
_MANAGER_LOCK = threading.Lock()
_MANAGERS: dict[tuple[str, str], "TcpRelayManager"] = {}


@dataclass(frozen=True)
class TcpRelaySettings:
    host: str
    port: int
    ca_certificate: Path
    client_certificate: Path
    client_key: Path
    capability_key: bytes

    @classmethod
    def from_environment(cls) -> "TcpRelaySettings":
        import os

        endpoint = os.environ.get("SANDBOX_TCP_RELAY_ENDPOINT", "")
        parsed = urlsplit(endpoint)
        ca_certificate = Path(os.environ.get("SANDBOX_TCP_RELAY_CA_CERT", ""))
        client_certificate = Path(os.environ.get("SANDBOX_TCP_RELAY_CLIENT_CERT", ""))
        client_key = Path(os.environ.get("SANDBOX_TCP_RELAY_CLIENT_KEY", ""))
        encoded_key = os.environ.get("SANDBOX_TCP_RELAY_CAPABILITY_KEY_BASE64", "")
        try:
            capability_key = base64.b64decode(encoded_key, validate=True)
            port = parsed.port
        except (ValueError, TypeError):
            capability_key = b""
            port = None
        valid_endpoint = (
            parsed.scheme == "tls"
            and bool(parsed.hostname)
            and port is not None
            and not parsed.username
            and not parsed.password
            and parsed.path in {"", "/"}
            and not parsed.query
            and not parsed.fragment
        )
        if (
                not valid_endpoint
                or not ca_certificate.is_file()
                or not client_certificate.is_file()
                or not client_key.is_file()
                or len(capability_key) < 32
        ):
            raise RuntimeFailure(
                "SANDBOX_TCP_RELAY_CONFIGURATION_INVALID",
                "TCP relay requires a valid mTLS endpoint, certificates, and capability key",
                "PERMANENT",
            )
        return cls(
            host=str(parsed.hostname),
            port=int(port),
            ca_certificate=ca_certificate.resolve(),
            client_certificate=client_certificate.resolve(),
            client_key=client_key.resolve(),
            capability_key=capability_key,
        )

    def ssl_context(self) -> ssl.SSLContext:
        context = ssl.create_default_context(ssl.Purpose.SERVER_AUTH, cafile=str(self.ca_certificate))
        context.minimum_version = ssl.TLSVersion.TLSv1_2
        context.load_cert_chain(str(self.client_certificate), str(self.client_key))
        return context


class TcpRelayManager:
    def __init__(self, store: RuntimeStateStore, lease_id: str, settings: TcpRelaySettings) -> None:
        self.store = store
        self.lease_id = lease_id
        self.settings = settings
        self.stop_event = threading.Event()
        self.connection_lock = threading.Lock()
        self.connections: tuple[socket.socket, ...] = ()
        self.thread = threading.Thread(
            target=self._run,
            name="sandbox-tcp-relay-" + lease_id[-12:],
            daemon=True,
        )

    def start(self) -> None:
        self.thread.start()

    def stop(self) -> None:
        self.stop_event.set()
        with self.connection_lock:
            connections = self.connections
            self.connections = ()
        _close_sockets(connections)

    def _run(self) -> None:
        try:
            while not self.stop_event.is_set():
                port = self.store.port(self.lease_id)
                if port is None or port["status"] != "ACTIVE":
                    return
                session = self.store.session(str(port["sandbox_id"]))
                if session is None or not port_is_current(port, session):
                    self.store.update_port_status(self.lease_id, "EXPIRED")
                    return
                if session["status"] != "RUNNING":
                    return
                try:
                    self._connect_and_pump(port, session)
                except (ConnectionError, OSError, ssl.SSLError, ValueError):
                    pass
                if not self.stop_event.wait(RECONNECT_DELAY_SECONDS):
                    continue
        finally:
            self.stop()
            with _MANAGER_LOCK:
                key = _manager_key(self.store, self.lease_id)
                if _MANAGERS.get(key) is self:
                    _MANAGERS.pop(key, None)

    def _connect_and_pump(self, port: dict[str, object], session: dict[str, object]) -> None:
        local = socket.create_connection(("127.0.0.1", int(port["port"])), CONNECT_TIMEOUT_SECONDS)
        try:
            raw_relay = socket.create_connection((self.settings.host, self.settings.port), CONNECT_TIMEOUT_SECONDS)
        except Exception:
            local.close()
            raise
        try:
            relay = self.settings.ssl_context().wrap_socket(raw_relay, server_hostname=self.settings.host)
        except Exception:
            local.close()
            raw_relay.close()
            raise
        local.settimeout(None)
        relay.settimeout(None)
        with self.connection_lock:
            if self.stop_event.is_set():
                _close_sockets((local, relay))
                return
            self.connections = (local, relay)
        bytes_in = 0
        bytes_out = 0
        try:
            capability = self._capability(port, session)
            if len(capability) > MAX_CAPABILITY_BYTES:
                raise ValueError("relay capability exceeds the frame limit")
            relay.sendall(len(capability).to_bytes(4, "big") + capability)
            while not self.stop_event.is_set():
                current_port = self.store.port(self.lease_id)
                current_session = self.store.session(str(port["sandbox_id"]))
                if (
                        current_port is None
                        or current_session is None
                        or current_port["status"] != "ACTIVE"
                        or current_session["status"] != "RUNNING"
                        or not port_is_current(current_port, current_session)
                        or int(current_session["fence"]) != int(session["fence"])
                ):
                    return
                readable, _writable, _errors = select.select((local, relay), (), (), 0.25)
                for source in readable:
                    data = source.recv(64 * 1024)
                    if not data:
                        return
                    if source is relay:
                        local.sendall(data)
                        bytes_in += len(data)
                    else:
                        relay.sendall(data)
                        bytes_out += len(data)
        finally:
            self.store.add_port_bytes(self.lease_id, bytes_in, bytes_out)
            with self.connection_lock:
                self.connections = ()
            _close_sockets((local, relay))

    def _capability(self, port: dict[str, object], session: dict[str, object]) -> bytes:
        now = datetime.now(UTC)
        lease_expiry = datetime.fromisoformat(str(port["expires_at"]).replace("Z", "+00:00"))
        expires_at = min(now + CAPABILITY_LIFETIME, lease_expiry)
        unsigned = {
            "version": "sandbox-port-relay-v1",
            "leaseId": self.lease_id,
            "issuedAt": _iso(now),
            "expiresAt": _iso(expires_at),
            "epoch": int(session["epoch"]),
            "fence": int(session["fence"]),
            "nonce": secrets.token_urlsafe(18),
        }
        mac = "sha256:" + hmac.new(
            self.settings.capability_key,
            canonical_json_bytes(unsigned),
            hashlib.sha256,
        ).hexdigest()
        return canonical_json_bytes(unsigned | {"mac": mac})


def start_tcp_relay(store: RuntimeStateStore, lease_id: str, settings: TcpRelaySettings) -> None:
    key = _manager_key(store, lease_id)
    with _MANAGER_LOCK:
        previous = _MANAGERS.get(key)
        if previous is not None:
            previous.stop()
        manager = TcpRelayManager(store, lease_id, settings)
        _MANAGERS[key] = manager
        manager.start()


def stop_tcp_relay(lease_id: str) -> None:
    with _MANAGER_LOCK:
        managers = [manager for key, manager in _MANAGERS.items() if key[1] == lease_id]
    for manager in managers:
        manager.stop()


def _manager_key(store: RuntimeStateStore, lease_id: str) -> tuple[str, str]:
    return str(store.root), lease_id


def _close_sockets(connections: tuple[socket.socket, ...]) -> None:
    for connection in connections:
        try:
            connection.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass
        try:
            connection.close()
        except OSError:
            pass


def _iso(value: datetime) -> str:
    return value.replace(microsecond=0).isoformat().replace("+00:00", "Z")
