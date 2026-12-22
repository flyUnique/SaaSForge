from __future__ import annotations

import asyncio
import hmac
import os
import threading
from collections.abc import Callable

from aiohttp import ClientError, ClientSession, ClientTimeout, WSMsgType, web

from .ports import port_is_current
from .state import RuntimeStateStore


HOP_BY_HOP_HEADERS = {
    "connection",
    "keep-alive",
    "proxy-authenticate",
    "proxy-authorization",
    "proxy-connection",
    "te",
    "trailer",
    "transfer-encoding",
    "upgrade",
}
CONTROL_HEADERS = {"authorization", "x-saasforge-sandbox-fence"}
WEBSOCKET_HANDSHAKE_HEADERS = {
    "sec-websocket-accept",
    "sec-websocket-extensions",
    "sec-websocket-key",
    "sec-websocket-protocol",
    "sec-websocket-version",
}
_ACTIVE_LOCK = threading.Lock()
_ACTIVE: dict[str, set[tuple[asyncio.AbstractEventLoop, Callable[[], object]]]] = {}
CARRIER_DIRECTORY_KEY = web.AppKey("carrier_directory", object)


async def proxy_port(request: web.Request) -> web.StreamResponse:
    token = os.environ.get("SANDBOX_RUNTIME_TOKEN", "")
    authorization = request.headers.get("Authorization", "")
    if not token or not hmac.compare_digest(authorization, "Bearer " + token):
        return _error(401, "SANDBOX_RUNTIME_UNAUTHORIZED", "valid runtime bearer token is required")
    lease_id = request.match_info["lease_id"]
    store = RuntimeStateStore(request.app[CARRIER_DIRECTORY_KEY])
    port = store.port(lease_id)
    if port is None or port["status"] != "ACTIVE":
        return _error(410, "SANDBOX_PORT_GONE", "sandbox port lease is no longer active")
    session = store.session(str(port["sandbox_id"]))
    if session is None or not port_is_current(port, session):
        store.update_port_status(lease_id, "EXPIRED")
        close_lease_connections(lease_id)
        return _error(410, "SANDBOX_PORT_GONE", "sandbox port lease is no longer active")
    if session["status"] != "RUNNING":
        return _error(410, "SANDBOX_PORT_GONE", "sandbox port lease is not currently available")
    try:
        fence = int(request.headers.get("X-SaaSForge-Sandbox-Fence", ""))
    except ValueError:
        fence = -1
    if fence != int(session["fence"]):
        return _error(410, "SANDBOX_PORT_FENCE_LOST", "sandbox port fencing token is stale")
    if port["protocol"] == "tcp":
        return _error(400, "SANDBOX_PORT_PROTOCOL_INVALID", "TCP leases use the reverse relay")
    if request.headers.get("Upgrade", "").lower() == "websocket":
        return await _proxy_websocket(request, store, port, fence)
    if port["protocol"] in {"ws", "wss"}:
        return _error(400, "SANDBOX_PORT_PROTOCOL_INVALID", "WebSocket lease requires an upgrade request")
    return await _proxy_http(request, store, port)


async def _proxy_http(
        request: web.Request,
        store: RuntimeStateStore,
        port: dict[str, object],
) -> web.StreamResponse:
    lease_id = str(port["lease_id"])
    body_in = 0
    body_out = 0
    response = None
    registration = None

    async def request_body():
        nonlocal body_in
        async for chunk in request.content.iter_chunked(64 * 1024):
            body_in += len(chunk)
            yield chunk

    timeout = ClientTimeout(total=None, connect=5, sock_connect=5)
    async with ClientSession(timeout=timeout, auto_decompress=False) as client:
        try:
            async with client.request(
                    request.method,
                    _target_url(request, port),
                    headers=_forward_headers(request.headers),
                    data=request_body(),
                    allow_redirects=False,
                    ssl=False if port["protocol"] == "https" else True,
            ) as upstream:
                registration = (asyncio.get_running_loop(), upstream.close)
                _register(lease_id, registration)
                response = web.StreamResponse(
                    status=upstream.status,
                    reason=upstream.reason,
                    headers=_forward_headers(upstream.headers, strip_control=False),
                )
                await response.prepare(request)
                async for chunk in upstream.content.iter_chunked(64 * 1024):
                    body_out += len(chunk)
                    await response.write(chunk)
                await response.write_eof()
                return response
        except (ClientError, OSError, asyncio.TimeoutError):
            if response is not None:
                response.force_close()
                return response
            return _error(502, "SANDBOX_PORT_TARGET_UNAVAILABLE", "sandbox port target is unavailable")
        finally:
            if registration is not None:
                _unregister(lease_id, registration)
            store.add_port_bytes(lease_id, body_in, body_out)


async def _proxy_websocket(
        request: web.Request,
        store: RuntimeStateStore,
        port: dict[str, object],
        fence: int,
) -> web.WebSocketResponse:
    lease_id = str(port["lease_id"])
    requested_protocols = tuple(
        protocol.strip()
        for protocol in request.headers.get("Sec-WebSocket-Protocol", "").split(",")
        if protocol.strip()
    )
    client_socket = web.WebSocketResponse(protocols=requested_protocols)
    await client_socket.prepare(request)
    loop = asyncio.get_running_loop()
    registration = (loop, client_socket.close)
    _register(lease_id, registration)
    bytes_in = 0
    bytes_out = 0
    timeout = ClientTimeout(total=None, connect=5, sock_connect=5)
    upstream_registration = None
    try:
        async with ClientSession(timeout=timeout, auto_decompress=False) as client:
            target_url = _target_url(request, port).replace("http://", "ws://", 1).replace("https://", "wss://", 1)
            async with client.ws_connect(
                    target_url,
                    headers=_forward_headers(request.headers, websocket=True),
                    protocols=requested_protocols,
                    ssl=False if port["protocol"] in {"https", "wss"} else True,
            ) as upstream:
                upstream_registration = (loop, upstream.close)
                _register(lease_id, upstream_registration)

                async def client_to_upstream() -> None:
                    nonlocal bytes_in
                    async for message in client_socket:
                        bytes_in += _message_size(message)
                        await _send(upstream, message)

                async def upstream_to_client() -> None:
                    nonlocal bytes_out
                    async for message in upstream:
                        bytes_out += _message_size(message)
                        await _send(client_socket, message)

                async def monitor_lease() -> None:
                    while True:
                        await asyncio.sleep(0.25)
                        current_port = store.port(lease_id)
                        current_session = store.session(str(port["sandbox_id"]))
                        if (
                                current_port is None
                                or current_session is None
                                or current_port["status"] != "ACTIVE"
                                or current_session["status"] != "RUNNING"
                                or not port_is_current(current_port, current_session)
                                or int(current_session["fence"]) != fence
                        ):
                            await client_socket.close(code=1008, message=b"lease ended")
                            await upstream.close()
                            return

                tasks = [
                    asyncio.create_task(client_to_upstream()),
                    asyncio.create_task(upstream_to_client()),
                    asyncio.create_task(monitor_lease()),
                ]
                _done, pending = await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
                for task in pending:
                    task.cancel()
                await asyncio.gather(*pending, return_exceptions=True)
    except (OSError, asyncio.TimeoutError):
        await client_socket.close(code=1011, message=b"target unavailable")
    finally:
        if upstream_registration is not None:
            _unregister(lease_id, upstream_registration)
        _unregister(lease_id, registration)
        store.add_port_bytes(lease_id, bytes_in, bytes_out)
    return client_socket


async def _send(connection, message) -> None:
    if message.type == WSMsgType.TEXT:
        await connection.send_str(message.data)
    elif message.type == WSMsgType.BINARY:
        await connection.send_bytes(message.data)
    elif message.type == WSMsgType.PING:
        await connection.ping(message.data)
    elif message.type == WSMsgType.PONG:
        await connection.pong(message.data)
    elif message.type == WSMsgType.CLOSE:
        await connection.close(code=message.data or 1000)


def close_lease_connections(lease_id: str) -> None:
    with _ACTIVE_LOCK:
        active = tuple(_ACTIVE.pop(lease_id, set()))
    for loop, closer in active:
        try:
            result = closer()
            if asyncio.iscoroutine(result):
                asyncio.run_coroutine_threadsafe(result, loop)
        except (RuntimeError, OSError):
            continue


def _register(lease_id: str, connection: tuple[asyncio.AbstractEventLoop, Callable[[], object]]) -> None:
    with _ACTIVE_LOCK:
        _ACTIVE.setdefault(lease_id, set()).add(connection)


def _unregister(lease_id: str, connection: tuple[asyncio.AbstractEventLoop, Callable[[], object]]) -> None:
    with _ACTIVE_LOCK:
        active = _ACTIVE.get(lease_id)
        if active is not None:
            active.discard(connection)
            if not active:
                _ACTIVE.pop(lease_id, None)


def _target_url(request: web.Request, port: dict[str, object]) -> str:
    path = "/" + request.match_info.get("tail", "")
    query = "?" + request.query_string if request.query_string else ""
    return f"{port['protocol']}://127.0.0.1:{int(port['port'])}{path}{query}"


def _forward_headers(
        headers,
        *,
        strip_control: bool = True,
        websocket: bool = False,
) -> dict[str, str]:
    connection_tokens = {
        token.strip().lower()
        for token in headers.get("Connection", "").split(",")
        if token.strip()
    }
    stripped = HOP_BY_HOP_HEADERS | connection_tokens
    if strip_control:
        stripped |= CONTROL_HEADERS
    if websocket:
        stripped |= WEBSOCKET_HANDSHAKE_HEADERS
    return {name: value for name, value in headers.items() if name.lower() not in stripped and name.lower() != "host"}


def _message_size(message) -> int:
    if isinstance(message.data, bytes):
        return len(message.data)
    if isinstance(message.data, str):
        return len(message.data.encode("utf-8"))
    return 0


def _error(status: int, code: str, message: str) -> web.Response:
    return web.json_response({"error": {"code": code, "message": message}}, status=status)
