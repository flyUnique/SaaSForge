from __future__ import annotations

import base64
import hashlib
import hmac
import json
import pathlib
import socket
import ssl
import subprocess
import threading
from datetime import datetime

from saasforge_sandbox_runtime.api import handle_operation
from test_runtime_operations import envelope


def test_tcp_expose_requires_complete_mtls_relay_configuration(tmp_path: pathlib.Path, monkeypatch) -> None:
    handle_operation(envelope("SANDBOX_CREATE"), tmp_path)

    result = handle_operation(envelope(
        "PORT_EXPOSE",
        operation_id="9300",
        payload={
            "target": {"instance": "cf-session-7001", "port": 5432, "protocol": "tcp"},
            "policy": {"publicAccess": False, "ttlSeconds": 300, "allowedCidrs": []},
        },
    ), tmp_path)

    assert result["status"] == "FAILED"
    assert result["error"]["code"] == "SANDBOX_TCP_RELAY_CONFIGURATION_INVALID"


def test_tcp_relay_uses_mtls_capability_and_stops_on_revoke(
        tmp_path: pathlib.Path,
        monkeypatch,
) -> None:
    certificates = _certificates(tmp_path / "certificates")
    capability_key = b"test-relay-capability-key-material-32-bytes"
    relay_listener = socket.socket()
    relay_listener.bind(("127.0.0.1", 0))
    relay_listener.listen(1)
    relay_port = relay_listener.getsockname()[1]
    target_listener = socket.socket()
    target_listener.bind(("127.0.0.1", 0))
    target_listener.listen(1)
    target_port = target_listener.getsockname()[1]
    completed = [threading.Event(), threading.Event()]
    disconnected = [threading.Event(), threading.Event()]
    observed: dict[str, object] = {"capabilities": [], "echoes": []}

    monkeypatch.setenv("SANDBOX_TCP_RELAY_ENDPOINT", f"tls://localhost:{relay_port}")
    monkeypatch.setenv("SANDBOX_TCP_RELAY_CA_CERT", str(certificates["ca"]))
    monkeypatch.setenv("SANDBOX_TCP_RELAY_CLIENT_CERT", str(certificates["client_cert"]))
    monkeypatch.setenv("SANDBOX_TCP_RELAY_CLIENT_KEY", str(certificates["client_key"]))
    monkeypatch.setenv(
        "SANDBOX_TCP_RELAY_CAPABILITY_KEY_BASE64",
        base64.b64encode(capability_key).decode("ascii"),
    )

    def echo_target() -> None:
        for _index in range(2):
            connection, _address = target_listener.accept()
            with connection:
                data = _receive_exact(connection, len(b"relay-to-sandbox"))
                connection.sendall(data)

    def relay_gateway() -> None:
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(certificates["server_cert"], certificates["server_key"])
        context.load_verify_locations(certificates["ca"])
        context.verify_mode = ssl.CERT_REQUIRED
        for index in range(2):
            connection, _address = relay_listener.accept()
            with context.wrap_socket(connection, server_side=True) as secure:
                assert secure.getpeercert()
                length = int.from_bytes(_receive_exact(secure, 4), "big")
                capability = json.loads(_receive_exact(secure, length))
                observed["capabilities"].append(capability)
                unsigned = {key: value for key, value in capability.items() if key != "mac"}
                canonical = json.dumps(unsigned, sort_keys=True, separators=(",", ":")).encode("utf-8")
                assert hmac.compare_digest(
                    capability["mac"],
                    "sha256:" + hmac.new(capability_key, canonical, hashlib.sha256).hexdigest(),
                )
                secure.sendall(b"relay-to-sandbox")
                observed["echoes"].append(_receive_exact(secure, len(b"relay-to-sandbox")))
                completed[index].set()
                try:
                    if secure.recv(1) == b"":
                        disconnected[index].set()
                except (ConnectionError, OSError, ssl.SSLError):
                    disconnected[index].set()

    target_thread = threading.Thread(target=echo_target, daemon=True)
    relay_thread = threading.Thread(target=relay_gateway, daemon=True)
    target_thread.start()
    relay_thread.start()
    try:
        handle_operation(envelope("SANDBOX_CREATE"), tmp_path)
        exposed = handle_operation(envelope(
            "PORT_EXPOSE",
            operation_id="9301",
            payload={
                "target": {"instance": "cf-session-7001", "port": target_port, "protocol": "tcp"},
                "policy": {"publicAccess": False, "ttlSeconds": 300, "allowedCidrs": []},
            },
        ), tmp_path)
        assert exposed["status"] == "SUCCEEDED", exposed
        assert completed[0].wait(5), "TCP relay did not pass bytes"
        capability = observed["capabilities"][0]
        assert observed["echoes"][0] == b"relay-to-sandbox"
        assert capability["version"] == "sandbox-port-relay-v1"
        assert capability["leaseId"] == exposed["result"]["leaseId"]
        assert capability["epoch"] == 1
        assert capability["fence"] == 7
        assert (
            datetime.fromisoformat(capability["expiresAt"].replace("Z", "+00:00"))
            - datetime.fromisoformat(capability["issuedAt"].replace("Z", "+00:00"))
        ).total_seconds() <= 30
        assert "sandboxId" not in capability
        assert "providerSessionId" not in capability

        paused = handle_operation(envelope("SANDBOX_PAUSE", operation_id="9302"), tmp_path)
        assert paused["status"] == "SUCCEEDED"
        assert disconnected[0].wait(5), "pause did not close the relay"
        resumed = handle_operation(envelope("SANDBOX_RESUME", operation_id="9303"), tmp_path)
        assert resumed["status"] == "SUCCEEDED"
        assert completed[1].wait(5), "resume did not reconnect the relay"
        assert observed["echoes"][1] == b"relay-to-sandbox"

        result = handle_operation(envelope(
            "PORT_REVOKE",
            operation_id="9304",
            payload={"lease": exposed["result"]["leaseId"]},
        ), tmp_path)
        assert result["status"] == "SUCCEEDED"
        assert disconnected[1].wait(5), "revocation did not close the relay"
    finally:
        relay_listener.close()
        target_listener.close()
        relay_thread.join(timeout=5)
        target_thread.join(timeout=5)


def _certificates(root: pathlib.Path) -> dict[str, pathlib.Path]:
    root.mkdir()
    paths = {
        "ca": root / "ca.pem",
        "ca_key": root / "ca.key",
        "server_cert": root / "server.pem",
        "server_key": root / "server.key",
        "client_cert": root / "client.pem",
        "client_key": root / "client.key",
    }
    _openssl("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-subj", "/CN=Relay Test CA",
             "-keyout", paths["ca_key"], "-out", paths["ca"], "-days", "1")
    _signed_certificate(root, "server", "/CN=localhost", paths, "subjectAltName=DNS:localhost\nextendedKeyUsage=serverAuth\n")
    _signed_certificate(root, "client", "/CN=session-runtime", paths, "extendedKeyUsage=clientAuth\n")
    return paths


def _signed_certificate(
        root: pathlib.Path,
        name: str,
        subject: str,
        paths: dict[str, pathlib.Path],
        extensions: str,
) -> None:
    key = paths[f"{name}_key"]
    certificate = paths[f"{name}_cert"]
    request = root / f"{name}.csr"
    extension_file = root / f"{name}.ext"
    extension_file.write_text(extensions)
    _openssl("req", "-newkey", "rsa:2048", "-nodes", "-subj", subject,
             "-keyout", key, "-out", request)
    _openssl("x509", "-req", "-in", request, "-CA", paths["ca"], "-CAkey", paths["ca_key"],
             "-CAcreateserial", "-out", certificate, "-days", "1", "-extfile", extension_file)


def _openssl(*arguments: object) -> None:
    subprocess.run(
        ["openssl", *(str(argument) for argument in arguments)],
        check=True,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )


def _receive_exact(connection: socket.socket, size: int) -> bytes:
    received = bytearray()
    while len(received) < size:
        chunk = connection.recv(size - len(received))
        if not chunk:
            raise ConnectionError("connection closed before expected bytes arrived")
        received.extend(chunk)
    return bytes(received)
