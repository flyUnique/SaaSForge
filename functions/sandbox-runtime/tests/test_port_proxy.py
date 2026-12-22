from __future__ import annotations

import asyncio
import pathlib

from aiohttp import ClientSession, WSMsgType, web
from aiohttp.test_utils import TestServer

from saasforge_sandbox_runtime.api import handle_operation
from saasforge_sandbox_runtime.server import create_app
from saasforge_sandbox_runtime.state import RuntimeStateStore
from test_runtime_operations import envelope


def test_http_and_websocket_traffic_stops_after_revoke(tmp_path: pathlib.Path):
    asyncio.run(_http_and_websocket_scenario(tmp_path))


async def _http_and_websocket_scenario(root: pathlib.Path) -> None:
    async def ping(request: web.Request) -> web.Response:
        return web.json_response({
            "method": request.method,
            "query": request.query.get("value"),
            "authorization": request.headers.get("Authorization"),
            "body": await request.text(),
        })

    async def websocket(request: web.Request) -> web.WebSocketResponse:
        connection = web.WebSocketResponse()
        await connection.prepare(request)
        async for message in connection:
            if message.type == WSMsgType.TEXT:
                await connection.send_str(message.data)
            elif message.type == WSMsgType.BINARY:
                await connection.send_bytes(message.data)
        return connection

    target_app = web.Application()
    target_app.router.add_route("*", "/ping", ping)
    target_app.router.add_get("/ws", websocket)
    target_server = TestServer(target_app)
    runtime_server = TestServer(create_app(root))
    await target_server.start_server()
    await runtime_server.start_server()
    try:
        assert handle_operation(envelope("SANDBOX_CREATE"), root)["status"] == "SUCCEEDED"
        exposed = handle_operation(
            envelope(
                "PORT_EXPOSE",
                operation_id="9100",
                payload={
                    "target": {
                        "instance": "cf-session-7001",
                        "port": target_server.port,
                        "protocol": "http",
                    },
                    "policy": {
                        "publicAccess": False,
                        "ttlSeconds": 300,
                        "allowedCidrs": [],
                    },
                },
            ),
            root,
        )
        assert exposed["status"] == "SUCCEEDED", exposed
        lease_id = exposed["result"]["leaseId"]
        headers = {
            "Authorization": "Bearer test-control-token",
            "X-SaaSForge-Sandbox-Fence": "7",
        }
        async with ClientSession() as client:
            async with client.post(
                    runtime_server.make_url(f"/sandbox-ports/{lease_id}/ping?value=round-trip"),
                    headers=headers,
                    data=b"post-bytes",
            ) as response:
                assert response.status == 200
                body = await response.json()
                assert body == {
                    "method": "POST",
                    "query": "round-trip",
                    "authorization": None,
                    "body": "post-bytes",
                }

            connection = await client.ws_connect(
                runtime_server.make_url(f"/sandbox-ports/{lease_id}/ws"),
                headers=headers,
            )
            try:
                await connection.send_bytes(b"hello")
                message = await connection.receive(timeout=3)
                assert message.type == WSMsgType.BINARY
                assert message.data == b"hello"

                revoked = handle_operation(
                    envelope(
                        "PORT_REVOKE",
                        operation_id="9101",
                        payload={"lease": lease_id},
                    ),
                    root,
                )
                assert revoked["status"] == "SUCCEEDED", revoked
                closed = await connection.receive(timeout=3)
                assert closed.type in {WSMsgType.CLOSE, WSMsgType.CLOSED, WSMsgType.CLOSING}
            finally:
                await connection.close()
            async with client.get(
                    runtime_server.make_url(f"/sandbox-ports/{lease_id}/ping"),
                    headers=headers,
            ) as response:
                assert response.status == 410
        record = RuntimeStateStore(root).port(lease_id)
        assert record["bytes_in"] >= len(b"hello") + len(b"post-bytes")
        assert record["bytes_out"] >= len(b"hello")
    finally:
        await runtime_server.close()
        await target_server.close()


def test_proxy_requires_runtime_authorization_and_current_fence(tmp_path: pathlib.Path):
    asyncio.run(_authorization_scenario(tmp_path))


async def _authorization_scenario(root: pathlib.Path) -> None:
    async def ok(_request: web.Request) -> web.Response:
        return web.Response(text="ok")

    target_app = web.Application()
    target_app.router.add_get("/", ok)
    target_server = TestServer(target_app)
    runtime_server = TestServer(create_app(root))
    await target_server.start_server()
    await runtime_server.start_server()
    try:
        handle_operation(envelope("SANDBOX_CREATE"), root)
        exposed = handle_operation(
            envelope(
                "PORT_EXPOSE",
                operation_id="9200",
                payload={
                    "target": {"instance": "cf-session-7001", "port": target_server.port, "protocol": "http"},
                    "policy": {"publicAccess": False, "ttlSeconds": 300, "allowedCidrs": []},
                },
            ),
            root,
        )["result"]
        url = runtime_server.make_url(f"/sandbox-ports/{exposed['leaseId']}/")
        async with ClientSession() as client:
            assert (await client.get(url)).status == 401
            assert (await client.get(url, headers={
                "Authorization": "Bearer test-control-token",
                "X-SaaSForge-Sandbox-Fence": "6",
            })).status == 410
            assert (await client.get(url, headers={
                "Authorization": "Bearer test-control-token",
                "X-SaaSForge-Sandbox-Fence": "7",
            })).status == 200
            paused = handle_operation(envelope("SANDBOX_PAUSE", operation_id="9201"), root)
            assert paused["status"] == "SUCCEEDED"
            assert (await client.get(url, headers={
                "Authorization": "Bearer test-control-token",
                "X-SaaSForge-Sandbox-Fence": "7",
            })).status == 410
            resumed = handle_operation(envelope("SANDBOX_RESUME", operation_id="9202"), root)
            assert resumed["status"] == "SUCCEEDED"
            assert (await client.get(url, headers={
                "Authorization": "Bearer test-control-token",
                "X-SaaSForge-Sandbox-Fence": "7",
            })).status == 200
    finally:
        await runtime_server.close()
        await target_server.close()
