from __future__ import annotations

from abc import ABC, abstractmethod
from typing import Any

from saasforge_external_automation.api.contracts import (
    ManagedExecutionStatus,
    ManagedInvocationEnvelope,
    ManagedResultEnvelope,
    ManagedResultError,
)


class ManagedFunctionHandler(ABC):
    """One managed-function implementation keyed by functionCode."""

    function_code: str

    @abstractmethod
    async def handle(
        self,
        envelope: ManagedInvocationEnvelope,
        runtime_request_id: str | None,
    ) -> tuple[int, dict[str, object]]:
        raise NotImplementedError


def managed_result_response(
    envelope: ManagedInvocationEnvelope,
    runtime_request_id: str | None,
    execution_status: ManagedExecutionStatus,
    *,
    output: dict[str, Any] | None = None,
    error: ManagedResultError | None = None,
) -> dict[str, object]:
    return ManagedResultEnvelope(
        function_code=envelope.function_code,
        invocation_code=envelope.invocation_code,
        execution_status=execution_status,
        runtime_request_id=runtime_request_id,
        output=output,
        error=error,
    ).model_dump(mode="json", by_alias=True)
