from __future__ import annotations

import json
import secrets
from datetime import UTC, datetime, timedelta
from typing import Any

from .durations import duration_seconds
from .security import RuntimeFailure
from .state import RuntimeStateStore, now_iso


SUPPORTED_PROTOCOLS = {"http", "https", "ws", "wss", "tcp"}


def expose_port(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any]) -> dict[str, Any]:
    target = payload.get("target")
    if not isinstance(target, dict) or str(target.get("instance", "")) != session["reference"]:
        raise RuntimeFailure("SANDBOX_PORT_TARGET_INVALID", "sandbox port target does not match the active instance", "PERMANENT")
    port = int(target.get("port", 0))
    if port <= 0 or port > 65535:
        raise RuntimeFailure("SANDBOX_PORT_INVALID", "sandbox port is invalid", "PERMANENT")
    protocol = str(target.get("protocol", "")).lower()
    if protocol not in SUPPORTED_PROTOCOLS:
        raise RuntimeFailure("SANDBOX_PORT_PROTOCOL_INVALID", "sandbox port protocol is unsupported", "PERMANENT")
    policy = payload.get("policy")
    if not isinstance(policy, dict):
        raise RuntimeFailure("SANDBOX_PORT_POLICY_INVALID", "sandbox port policy is required", "PERMANENT")
    relay_settings = None
    if protocol == "tcp":
        from .tcp_relay import TcpRelaySettings
        relay_settings = TcpRelaySettings.from_environment()
    ttl_seconds = duration_seconds(policy.get("ttlSeconds"))
    requested_expiry = datetime.now(UTC) + timedelta(seconds=ttl_seconds)
    session_expiry = datetime.fromisoformat(str(session["expires_at"]).replace("Z", "+00:00"))
    expires_at = min(requested_expiry, session_expiry).replace(microsecond=0).isoformat().replace("+00:00", "Z")
    lease_id = "sandbox-port-" + secrets.token_urlsafe(24)
    timestamp = now_iso()
    store.save_port({
        "lease_id": lease_id,
        "sandbox_id": session["sandbox_id"],
        "port": port,
        "protocol": protocol,
        "status": "ACTIVE",
        "epoch": int(session["epoch"]),
        "route_binding_digest": session["route_binding_digest"],
        "policy_json": json.dumps(policy, sort_keys=True, separators=(",", ":")),
        "bytes_in": 0,
        "bytes_out": 0,
        "expires_at": expires_at,
        "created_at": timestamp,
        "updated_at": timestamp,
    })
    if relay_settings is not None:
        from .tcp_relay import start_tcp_relay
        start_tcp_relay(store, lease_id, relay_settings)
    return {"leaseId": lease_id, "opaqueLeaseId": lease_id, "port": port, "expiresAt": expires_at}


def resolve_port(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any]) -> dict[str, Any]:
    lease_id = _lease_id(payload)
    port = store.port(lease_id)
    if port is None or port["sandbox_id"] != session["sandbox_id"] or port["status"] != "ACTIVE":
        raise RuntimeFailure("SANDBOX_PORT_NOT_FOUND", "sandbox port lease does not exist", "PERMANENT")
    if not port_is_current(port, session):
        store.update_port_status(lease_id, "EXPIRED")
        raise RuntimeFailure("SANDBOX_PORT_NOT_FOUND", "sandbox port lease does not exist", "PERMANENT")
    return {
        "leaseId": lease_id,
        "opaqueLeaseId": lease_id,
        "port": int(port["port"]),
        "expiresAt": port["expires_at"],
    }


def revoke_port(store: RuntimeStateStore, session: dict[str, Any], payload: dict[str, Any]) -> dict[str, Any]:
    lease_id = _lease_id(payload)
    port = store.port(lease_id)
    if port is not None and port["sandbox_id"] == session["sandbox_id"]:
        store.update_port_status(lease_id, "REVOKED")
        _close_lease_connections(lease_id)
    return {}


def close_all_ports(
        store: RuntimeStateStore,
        session: dict[str, Any],
        status: str | None = "REVOKED",
) -> None:
    for port in store.list_ports(session["sandbox_id"]):
        if port["status"] == "ACTIVE":
            if status is not None:
                store.update_port_status(str(port["lease_id"]), status)
            _close_lease_connections(str(port["lease_id"]))


def resume_all_ports(store: RuntimeStateStore, session: dict[str, Any]) -> None:
    from .tcp_relay import TcpRelaySettings, start_tcp_relay

    settings = None
    for port in store.list_ports(session["sandbox_id"]):
        if port["status"] == "ACTIVE" and port["protocol"] == "tcp" and port_is_current(port, session):
            settings = settings or TcpRelaySettings.from_environment()
            start_tcp_relay(store, str(port["lease_id"]), settings)


def port_is_current(port: dict[str, Any], session: dict[str, Any]) -> bool:
    return (
        int(port["epoch"]) == int(session["epoch"])
        and port["route_binding_digest"] == session["route_binding_digest"]
        and datetime.fromisoformat(str(port["expires_at"]).replace("Z", "+00:00")) > datetime.now(UTC)
    )


def _lease_id(payload: dict[str, Any]) -> str:
    lease = payload.get("lease")
    if isinstance(lease, dict):
        lease = lease.get("value")
    lease_id = payload.get("leaseId") or lease
    if not isinstance(lease_id, str) or not lease_id:
        raise RuntimeFailure("SANDBOX_PORT_INVALID", "sandbox port lease is required", "PERMANENT")
    return lease_id


def _close_lease_connections(lease_id: str) -> None:
    from .port_proxy import close_lease_connections
    from .tcp_relay import stop_tcp_relay

    close_lease_connections(lease_id)
    stop_tcp_relay(lease_id)
