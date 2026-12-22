from __future__ import annotations

import asyncio
import logging
from collections.abc import Awaitable
from typing import Protocol

from saasforge_external_automation.api.contracts import WritebackContext
from saasforge_external_automation.api.writeback import AsyncJobWritebackPort, StepResult, StepStatus
from saasforge_external_automation.infrastructure.observability import event


LOGGER = logging.getLogger("saasforge_external_automation.application.progress_reporter")
DEFAULT_BEST_EFFORT_TIMEOUT_SECONDS = 0.5


class InvocationProgressReporter(Protocol):
    async def progress(self, percent: int, description: str) -> None:
        ...

    async def step_succeeded(self, step_name: str, payload: dict[str, object] | None = None) -> None:
        ...

    async def step_failed(self, step_name: str, error_message: str, payload: dict[str, object] | None = None) -> None:
        ...


class NoopInvocationProgressReporter:
    async def progress(self, percent: int, description: str) -> None:
        del percent, description

    async def step_succeeded(self, step_name: str, payload: dict[str, object] | None = None) -> None:
        del step_name, payload

    async def step_failed(self, step_name: str, error_message: str, payload: dict[str, object] | None = None) -> None:
        del step_name, error_message, payload


class AsyncJobWritebackProgressReporter:
    def __init__(
        self,
        writeback: AsyncJobWritebackPort,
        context: WritebackContext,
        best_effort_timeout_seconds: float = DEFAULT_BEST_EFFORT_TIMEOUT_SECONDS,
    ) -> None:
        self._writeback = writeback
        self._context = context
        self._best_effort_timeout_seconds = max(best_effort_timeout_seconds, 0.001)

    async def progress(self, percent: int, description: str) -> None:
        await self._best_effort(
            self._writeback.update_progress(self._context, percent, description),
            "progress",
        )

    async def step_succeeded(self, step_name: str, payload: dict[str, object] | None = None) -> None:
        result = StepResult(status=StepStatus.SUCCEEDED, resultPayload=payload or {})
        await self._write_step(step_name, result)

    async def step_failed(self, step_name: str, error_message: str, payload: dict[str, object] | None = None) -> None:
        result = StepResult(status=StepStatus.FAILED, resultPayload=payload or {}, errorMessage=error_message)
        await self._write_step(step_name, result)

    async def _write_step(self, step_name: str, result: StepResult) -> None:
        await self._best_effort(
            self._writeback.update_step_result(self._context, step_name, result),
            "step_result",
            step_name=step_name,
        )

    async def _best_effort(self, call: Awaitable[None], operation: str, **details: object) -> None:
        try:
            await asyncio.wait_for(call, timeout=self._best_effort_timeout_seconds)
        except Exception as exc:
            self._log_best_effort_failure(operation, exc, **details)

    def _log_best_effort_failure(self, operation: str, exc: Exception, **details: object) -> None:
        event(
            LOGGER,
            "async_invocation_progress_report_failed",
            logging.WARNING,
            operation=operation,
            error_type=exc.__class__.__name__,
            **details,
        )
