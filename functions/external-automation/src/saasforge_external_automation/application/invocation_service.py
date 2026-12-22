from __future__ import annotations

import hashlib
import json
import logging
from dataclasses import dataclass
from enum import StrEnum
from typing import Any, Protocol

from saasforge_external_automation.api.contracts import ExecutionRequest, ExecutionResult, ManagedInvocationEnvelope, CredentialIdentityClaim
from saasforge_external_automation.api.writeback import ResultEnvelope
from saasforge_external_automation.application.progress_reporter import (
    AsyncJobWritebackProgressReporter,
    InvocationProgressReporter,
    NoopInvocationProgressReporter,
)
from saasforge_external_automation.infrastructure.http_writeback import (
    WritebackConflict,
    WritebackGone,
    WritebackUnauthorized,
)
from saasforge_external_automation.infrastructure.observability import event
from saasforge_external_automation.application.invocation_execution import InvalidCredentialLeaseError, ScopedExecutionRunner
from saasforge_external_automation.security.credential_lease import require_execution_bindings


LOGGER = logging.getLogger("saasforge_external_automation.application.invocation_service")


class ReceiptState(StrEnum):
    IN_PROGRESS = "IN_PROGRESS"
    WRITEBACK_PENDING = "WRITEBACK_PENDING"
    COMPLETED = "COMPLETED"


class ReceiptClaimKind(StrEnum):
    CLAIMED = "CLAIMED"
    IN_PROGRESS = "IN_PROGRESS"
    WRITEBACK_PENDING = "WRITEBACK_PENDING"
    COMPLETED = "COMPLETED"
    DIGEST_CONFLICT = "DIGEST_CONFLICT"


@dataclass(frozen=True)
class ReceiptClaim:
    kind: ReceiptClaimKind
    stored_result: bytes | None = None

    @classmethod
    def claimed(cls) -> "ReceiptClaim":
        return cls(ReceiptClaimKind.CLAIMED)

    @classmethod
    def in_progress(cls) -> "ReceiptClaim":
        return cls(ReceiptClaimKind.IN_PROGRESS)

    @classmethod
    def writeback_pending(cls, stored_result: bytes) -> "ReceiptClaim":
        return cls(ReceiptClaimKind.WRITEBACK_PENDING, stored_result)

    @classmethod
    def completed(cls) -> "ReceiptClaim":
        return cls(ReceiptClaimKind.COMPLETED)

    @classmethod
    def digest_conflict(cls) -> "ReceiptClaim":
        return cls(ReceiptClaimKind.DIGEST_CONFLICT)


class ExecutionReceiptStore(Protocol):
    async def claim(self, invocation_code: str, request_digest: str, ttl_seconds: int) -> ReceiptClaim:
        ...

    async def mark_writeback_pending(
        self,
        invocation_code: str,
        request_digest: str,
        stored_result: bytes,
        ttl_seconds: int,
    ) -> None:
        ...

    async def mark_completed(self, invocation_code: str, request_digest: str, ttl_seconds: int) -> None:
        ...


def normalize_receipt_ttl(ttl_seconds: int) -> int:
    return max(int(ttl_seconds), 1)


class AsyncInvocationService:
    def __init__(
        self,
        *,
        execute_request: ScopedExecutionRunner,
        receipt_store: ExecutionReceiptStore,
        writeback: Any,
        receipt_ttl_seconds: int,
        in_progress_lease_seconds: int | None = None,
        progress_report_timeout_seconds: float = 0.5,
    ) -> None:
        self._execute_request = execute_request
        self._receipt_store = receipt_store
        self._writeback = writeback
        self._receipt_ttl_seconds = max(receipt_ttl_seconds, 1)
        self._in_progress_lease_seconds = max(in_progress_lease_seconds or receipt_ttl_seconds, 1)
        self._progress_report_timeout_seconds = max(progress_report_timeout_seconds, 0.001)

    async def invoke(
        self,
        envelope: ManagedInvocationEnvelope,
        runtime_request_id: str | None,
        execute_request: ScopedExecutionRunner | None = None,
    ) -> tuple[int, dict[str, object]]:
        try:
            require_execution_bindings(ExecutionRequest.model_validate(envelope.input), source_app_id=envelope.app_id,
                                       tenant_id=envelope.tenant_id, envelope_job_id=envelope.job_id)
        except ValueError:
            return 400, {"code": "INVALID_INPUT", "message": "input is invalid"}
        request_digest = canonical_request_digest(envelope)
        claim = await self._receipt_store.claim(
            envelope.invocation_code,
            request_digest,
            self._in_progress_lease_seconds,
        )

        if claim.kind is ReceiptClaimKind.IN_PROGRESS:
            return 202, {"code": "IN_PROGRESS"}
        if claim.kind is ReceiptClaimKind.COMPLETED:
            return 200, {"code": "COMPLETED"}
        if claim.kind is ReceiptClaimKind.DIGEST_CONFLICT:
            return 409, {"code": "DIGEST_CONFLICT"}
        if claim.kind is ReceiptClaimKind.WRITEBACK_PENDING:
            return await self._resend_writeback(envelope, request_digest, claim.stored_result)

        reporter = self._progress_reporter(envelope)
        await reporter.step_succeeded(
            "operation_started",
            {"runtimeRequestId": runtime_request_id or "unknown"},
        )
        result_envelope = await self._execute_to_result_envelope(envelope, runtime_request_id, execute_request)
        await reporter.step_succeeded(
            "operation_completed",
            {
                "runtimeRequestId": result_envelope.runtimeRequestId,
                "executionStatus": result_envelope.executionStatus.value,
            },
        )
        if envelope.writeback is None:
            return await self._complete_without_writeback(envelope, request_digest, result_envelope)

        stored_result = result_envelope.model_dump_json().encode("utf-8")
        await self._receipt_store.mark_writeback_pending(
            envelope.invocation_code,
            request_digest,
            stored_result,
            self._receipt_ttl_seconds,
        )
        await reporter.step_succeeded("writeback_started", {"runtimeRequestId": result_envelope.runtimeRequestId})
        return await self._writeback_and_complete(envelope, request_digest, result_envelope)

    def _progress_reporter(self, envelope: ManagedInvocationEnvelope) -> InvocationProgressReporter:
        if envelope.writeback is None:
            return NoopInvocationProgressReporter()
        return AsyncJobWritebackProgressReporter(
            self._writeback,
            envelope.writeback.to_writeback_context(),
            best_effort_timeout_seconds=self._progress_report_timeout_seconds,
        )

    async def _execute_to_result_envelope(
        self,
        envelope: ManagedInvocationEnvelope,
        runtime_request_id: str | None,
        execute_request: ScopedExecutionRunner | None = None,
    ) -> ResultEnvelope:
        request = ExecutionRequest.model_validate(envelope.input)
        identity = (CredentialIdentityClaim.model_validate(
            request.credential_binding.model_dump(exclude={"credential_lease"}))
            if request.credential_binding is not None else None)
        try:
            runner = execute_request or self._execute_request
            result = await runner(request, source_app_id=envelope.app_id,
                                  tenant_id=envelope.tenant_id, envelope_job_id=envelope.job_id)
            result = result.model_copy(update={"credential_identity": identity})
            return ResultEnvelope(
                credential_identity=identity,
                executionStatus="COMPLETED",
                runtimeRequestId=runtime_request_id or "unknown",
                result=result.model_dump(mode="json"),
            )
        except InvalidCredentialLeaseError:
            return ResultEnvelope(
                credential_identity=identity,
                executionStatus="FAILED", runtimeRequestId=runtime_request_id or "unknown",
                retryable=False, safeErrorSummary="credential lease is invalid or expired",
            )
        except Exception:
            return ResultEnvelope(
                credential_identity=identity,
                executionStatus="FAILED",
                runtimeRequestId=runtime_request_id or "unknown",
                retryable=True,
                safeErrorSummary="runtime execution failed",
            )

    async def _resend_writeback(
        self,
        envelope: ManagedInvocationEnvelope,
        request_digest: str,
        stored_result: bytes | None,
    ) -> tuple[int, dict[str, object]]:
        if stored_result is None:
            return 409, {"code": "WRITEBACK_PENDING_MISSING_RESULT"}
        result_envelope = ResultEnvelope.model_validate_json(stored_result)
        return await self._writeback_and_complete(envelope, request_digest, result_envelope)

    async def _writeback_and_complete(
        self,
        envelope: ManagedInvocationEnvelope,
        request_digest: str,
        result_envelope: ResultEnvelope,
    ) -> tuple[int, dict[str, object]]:
        assert envelope.writeback is not None
        try:
            await self._writeback.write_result(envelope.writeback.to_writeback_context(), result_envelope)
        except (WritebackUnauthorized, WritebackConflict, WritebackGone) as exc:
            event(
                LOGGER,
                "async_invocation_writeback_terminal",
                logging.WARNING,
                terminal_error=exc.__class__.__name__,
                invocation_suffix=envelope.invocation_code[-8:],
            )
            await self._receipt_store.mark_completed(
                envelope.invocation_code,
                request_digest,
                self._receipt_ttl_seconds,
            )
            return 200, {"code": "TERMINAL_WRITEBACK_REJECTED"}
        await self._receipt_store.mark_completed(
            envelope.invocation_code,
            request_digest,
            self._receipt_ttl_seconds,
        )
        await self._progress_reporter(envelope).step_succeeded(
            "writeback_completed",
            {"runtimeRequestId": result_envelope.runtimeRequestId},
        )
        return 200, {"code": "COMPLETED"}

    async def _complete_without_writeback(
        self,
        envelope: ManagedInvocationEnvelope,
        request_digest: str,
        result_envelope: ResultEnvelope,
    ) -> tuple[int, dict[str, object]]:
        await self._receipt_store.mark_completed(
            envelope.invocation_code,
            request_digest,
            self._receipt_ttl_seconds,
        )
        if result_envelope.executionStatus == "COMPLETED":
            response: dict[str, object] = {
                "code": "COMPLETED_NO_WRITEBACK",
                "executionStatus": "COMPLETED",
            }
            if result_envelope.result is not None:
                outcome = result_envelope.result.get("outcome")
                summary = result_envelope.result.get("summary")
                if outcome is not None:
                    response["outcome"] = outcome
                if summary is not None:
                    response["summary"] = summary
            if result_envelope.credential_identity is not None:
                response["credential_identity"] = result_envelope.credential_identity.model_dump(mode="json")
            return 200, response
        return 200, {
            "code": "FAILED_NO_WRITEBACK",
            "executionStatus": "FAILED",
            "retryable": result_envelope.retryable,
            "safeErrorSummary": result_envelope.safeErrorSummary,
        }


def canonical_request_digest(envelope: ManagedInvocationEnvelope) -> str:
    payload = {
        "schema_version": envelope.schema_version,
        "invocation_code": envelope.invocation_code,
        "invocation_mode": envelope.invocation_mode.value,
        "function_code": envelope.function_code,
        "tenant_id": envelope.tenant_id,
        "app_id": envelope.app_id,
        "job_id": envelope.job_id,
        "input": envelope.input,
        "writeback": None if envelope.writeback is None else {
            "base_url": envelope.writeback.base_url,
            "expires_at": envelope.writeback.expires_at.isoformat(),
        },
    }
    canonical = json.dumps(payload, ensure_ascii=False, separators=(",", ":"), sort_keys=True)
    return "sha256:" + hashlib.sha256(canonical.encode("utf-8")).hexdigest()
