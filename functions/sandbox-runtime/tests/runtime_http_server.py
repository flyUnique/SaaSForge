from __future__ import annotations

import asyncio
import contextlib
import pathlib
import threading
from collections.abc import Iterator

from aiohttp import web

from saasforge_sandbox_runtime.server import create_app


@contextlib.contextmanager
def runtime_server(root: pathlib.Path) -> Iterator[str]:
    loop = asyncio.new_event_loop()
    ready = threading.Event()
    started: dict[str, object] = {}

    def run() -> None:
        asyncio.set_event_loop(loop)

        async def start() -> None:
            runner = web.AppRunner(create_app(root))
            await runner.setup()
            site = web.TCPSite(runner, "127.0.0.1", 0)
            await site.start()
            assert site._server is not None
            socket = site._server.sockets[0]
            started["runner"] = runner
            started["port"] = int(socket.getsockname()[1])

        loop.run_until_complete(start())
        ready.set()
        loop.run_forever()
        loop.run_until_complete(started["runner"].cleanup())
        loop.close()

    thread = threading.Thread(target=run, name="sandbox-runtime-test-server", daemon=True)
    thread.start()
    assert ready.wait(timeout=5), "sandbox runtime server did not start"
    try:
        yield f"http://127.0.0.1:{started['port']}"
    finally:
        loop.call_soon_threadsafe(loop.stop)
        thread.join(timeout=5)
        assert not thread.is_alive(), "sandbox runtime server did not stop"
