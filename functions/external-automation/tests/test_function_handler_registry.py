from __future__ import annotations

import base64
import json

import pytest

from saasforge_external_automation.api.contracts import ManagedInvocationEnvelope
from saasforge_external_automation.application.execution_service import ExecutionService
from saasforge_external_automation.application.function_handler import ManagedFunctionHandler
from saasforge_external_automation.application.function_handler_registry import (
    ManagedFunctionHandlerRegistry,
    default_function_handler_registry,
)
from saasforge_external_automation.application.handlers.chat_completion import ChatCompletionFunctionHandler
from runtime_fixtures_demo import DemoEchoFunctionHandler
from saasforge_external_automation.application.handlers.site_operation import SiteOperationFunctionHandler
from saasforge_external_automation.application.invocation_execution import InvocationExecutionPipeline
from saasforge_external_automation.api.request_handler import ExternalAutomationHandler


class _ProbeHandler(ManagedFunctionHandler):
    function_code = "probe.function"

    def __init__(self) -> None:
        self.calls = 0

    async def handle(
        self,
        envelope: ManagedInvocationEnvelope,
        runtime_request_id: str | None,
    ) -> tuple[int, dict[str, object]]:
        del runtime_request_id
        self.calls += 1
        return 200, {"functionCode": envelope.function_code, "ok": True}


def test_registry_rejects_duplicate_function_code() -> None:
    with pytest.raises(ValueError, match="duplicate functionCode: demo.echo"):
        ManagedFunctionHandlerRegistry([DemoEchoFunctionHandler(), DemoEchoFunctionHandler()])


def test_default_registry_is_the_single_registration_point() -> None:
    registry = default_function_handler_registry(
        execution_pipeline=InvocationExecutionPipeline(
            transport_encryption_key="key",
            execution_service=ExecutionService(),
        ),
    )

    assert registry.function_codes() == frozenset(
        {
            SiteOperationFunctionHandler.function_code,
            ChatCompletionFunctionHandler.function_code,
        }
    )
    assert registry.find("unknown.function") is None


@pytest.mark.asyncio
async def test_request_handler_dispatches_registered_function_without_if_branch() -> None:
    probe = _ProbeHandler()
    handler = ExternalAutomationHandler(
        base64.b64encode(b"x" * 32).decode(),
        function_handlers=ManagedFunctionHandlerRegistry([probe]),
    )
    body = json.dumps(
        {
            "schemaVersion": "v1",
            "functionCode": "probe.function",
            "invocationCode": "inv-00000000000001",
            "invocationMode": "SYNC",
            "jobId": "9001",
            "issuedAt": "2026-08-20T03:00:00Z",
            "expiresAt": "2026-08-20T03:01:00Z",
            "input": {"ping": True},
        },
        separators=(",", ":"),
    ).encode()

    status, response = await handler.handle(body, {})

    assert status == 200
    assert response == {"functionCode": "probe.function", "ok": True}
    assert probe.calls == 1
