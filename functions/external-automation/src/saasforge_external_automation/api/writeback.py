from __future__ import annotations

from enum import StrEnum
from typing import Any, Literal, Protocol

from pydantic import BaseModel, ConfigDict, Field, model_validator

from saasforge_external_automation.api.contracts import WritebackContext, CredentialIdentityClaim


class StepStatus(StrEnum):
    SUCCEEDED = "SUCCEEDED"
    FAILED = "FAILED"


class ExecutionStatus(StrEnum):
    COMPLETED = "COMPLETED"
    FAILED = "FAILED"


class StepResult(BaseModel):
    model_config = ConfigDict(extra="forbid")

    status: StepStatus
    resultPayload: dict[str, Any] = Field(default_factory=dict)
    errorMessage: str | None = None


class ResultEnvelope(BaseModel):
    model_config = ConfigDict(extra="forbid")

    schemaVersion: Literal["v1"] = "v1"
    executionStatus: ExecutionStatus
    runtimeRequestId: str = Field(min_length=1, max_length=256)
    result: dict[str, Any] | None = None
    credential_identity: CredentialIdentityClaim | None = None
    retryable: bool | None = None
    safeErrorSummary: str | None = Field(default=None, max_length=512)

    @model_validator(mode="after")
    def validate_status_payload(self) -> "ResultEnvelope":
        if self.executionStatus is ExecutionStatus.COMPLETED and self.result is None:
            raise ValueError("completed result envelope requires result")
        if self.executionStatus is ExecutionStatus.FAILED:
            if self.retryable is None:
                raise ValueError("failed result envelope requires retryable")
            if not self.safeErrorSummary:
                raise ValueError("failed result envelope requires safeErrorSummary")
        return self


class AsyncJobWritebackPort(Protocol):
    async def update_progress(
        self,
        context: WritebackContext,
        percent: int,
        description: str,
    ) -> None:
        ...

    async def update_step_result(
        self,
        context: WritebackContext,
        step_name: str,
        result: StepResult,
    ) -> None:
        ...

    async def write_result(
        self,
        context: WritebackContext,
        result_envelope: ResultEnvelope,
    ) -> None:
        ...
