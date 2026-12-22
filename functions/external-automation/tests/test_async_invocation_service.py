from __future__ import annotations

import asyncio
from datetime import UTC, datetime

import pytest

from saasforge_external_automation.api.contracts import ExecutionOutcome, ExecutionResult, ManagedInvocationEnvelope
from saasforge_external_automation.api.writeback import ResultEnvelope, StepResult
from saasforge_external_automation.application.invocation_service import (
    AsyncInvocationService,
    ReceiptClaim,
    ReceiptClaimKind,
    canonical_request_digest,
)
from saasforge_external_automation.infrastructure.http_writeback import (
    WritebackRetryExhausted,
    WritebackUnauthorized,
)


@pytest.mark.asyncio
async def test_first_delivery_executes_stores_pending_writes_back_and_completes() -> None:
    events: list[str] = []
    receipt_store = _ReceiptStore(ReceiptClaim.claimed(), events)
    execution_service = _ExecutionService(events)
    writeback = _Writeback(events)
    service = _service(receipt_store, execution_service, writeback)

    status, response = await service.invoke(_envelope(), runtime_request_id="runtime-1")

    assert status == 200
    assert response == {"code": "COMPLETED"}
    assert events == ["claim", "execute", "pending", "writeback", "completed"]
    assert receipt_store.pending_payload is not None
    assert writeback.results[0].executionStatus == "COMPLETED"
    assert writeback.results[0].runtimeRequestId == "runtime-1"
    assert writeback.results[0].result["outcome"] == "SUCCEEDED"
    assert [step_name for step_name, _ in writeback.step_results] == [
        "operation_started",
        "operation_completed",
        "writeback_started",
        "writeback_completed",
    ]


@pytest.mark.asyncio
async def test_writeback_pending_redelivery_resends_without_reexecution() -> None:
    envelope = _envelope()
    stored_result = ResultEnvelope(
        executionStatus="COMPLETED",
        runtimeRequestId="runtime-1",
        result={"outcome": "SUCCEEDED", "summary": "safe"},
    ).model_dump_json().encode("utf-8")
    receipt_store = _ReceiptStore(ReceiptClaim.writeback_pending(stored_result), [])
    execution_service = _ExecutionService([])
    writeback = _Writeback([])
    service = _service(receipt_store, execution_service, writeback)

    status, response = await service.invoke(envelope, runtime_request_id="runtime-2")

    assert status == 200
    assert response == {"code": "COMPLETED"}
    assert execution_service.execute_count == 0
    assert len(writeback.results) == 1
    assert writeback.results[0].runtimeRequestId == "runtime-1"
    assert receipt_store.completed == [("invocation-00001", canonical_request_digest(envelope), 3600)]


@pytest.mark.asyncio
@pytest.mark.parametrize(
    ("claim", "expected_status", "expected_code"),
    [
        (ReceiptClaim.in_progress(), 202, "IN_PROGRESS"),
        (ReceiptClaim.completed(), 200, "COMPLETED"),
        (ReceiptClaim.digest_conflict(), 409, "DIGEST_CONFLICT"),
    ],
)
async def test_duplicate_claims_do_not_execute_or_writeback(
    claim: ReceiptClaim,
    expected_status: int,
    expected_code: str,
) -> None:
    execution_service = _ExecutionService([])
    writeback = _Writeback([])
    service = _service(_ReceiptStore(claim, []), execution_service, writeback)

    status, response = await service.invoke(_envelope(), runtime_request_id="runtime-1")

    assert status == expected_status
    assert response["code"] == expected_code
    assert execution_service.execute_count == 0
    assert writeback.results == []


@pytest.mark.asyncio
async def test_retry_exhaustion_leaves_writeback_pending_for_provider_redelivery() -> None:
    receipt_store = _ReceiptStore(ReceiptClaim.claimed(), [])
    writeback = _Writeback([], error=WritebackRetryExhausted("retry exhausted"))
    service = _service(receipt_store, _ExecutionService([]), writeback)

    with pytest.raises(WritebackRetryExhausted):
        await service.invoke(_envelope(), runtime_request_id="runtime-1")

    assert receipt_store.pending_payload is not None
    assert receipt_store.completed == []


@pytest.mark.asyncio
async def test_terminal_writeback_error_marks_completed_without_token_reexecution(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    recorded_events: list[tuple[str, dict[str, object]]] = []
    receipt_store = _ReceiptStore(ReceiptClaim.claimed(), [])
    execution_service = _ExecutionService([])
    writeback = _Writeback([], error=WritebackUnauthorized("denied " + _envelope().writeback.token))
    service = _service(receipt_store, execution_service, writeback)

    def record_event(logger, event_name: str, level=None, **fields: object) -> None:
        del logger, level
        recorded_events.append((event_name, fields))

    monkeypatch.setattr(
        "saasforge_external_automation.application.invocation_service.event",
        record_event,
    )

    status, response = await service.invoke(_envelope(), runtime_request_id="runtime-1")

    assert status == 200
    assert response == {"code": "TERMINAL_WRITEBACK_REJECTED"}
    assert execution_service.execute_count == 1
    assert receipt_store.completed == [("invocation-00001", canonical_request_digest(_envelope()), 3600)]
    assert recorded_events == [
        (
            "async_invocation_writeback_terminal",
            {
                "terminal_error": "WritebackUnauthorized",
                "invocation_suffix": "on-00001",
            },
        )
    ]
    assert _envelope().writeback.token not in str(recorded_events)


@pytest.mark.asyncio
async def test_runtime_exception_is_written_back_as_retryable_failed_envelope() -> None:
    receipt_store = _ReceiptStore(ReceiptClaim.claimed(), [])
    execution_service = _ExecutionService([], error=RuntimeError("secret token must not leak"))
    writeback = _Writeback([])
    service = _service(receipt_store, execution_service, writeback)

    status, response = await service.invoke(_envelope(), runtime_request_id="runtime-1")

    assert status == 200
    assert response == {"code": "COMPLETED"}
    assert writeback.results[0].executionStatus == "FAILED"
    assert writeback.results[0].retryable is True
    assert writeback.results[0].safeErrorSummary == "runtime execution failed"
    assert "secret" not in writeback.results[0].model_dump_json()


@pytest.mark.asyncio
async def test_async_no_writeback_executes_and_marks_completed_without_result_writeback() -> None:
    events: list[str] = []
    receipt_store = _ReceiptStore(ReceiptClaim.claimed(), events)
    execution_service = _ExecutionService(events)
    writeback = _Writeback(events)
    envelope = _envelope_without_writeback()
    service = _service(receipt_store, execution_service, writeback)

    status, response = await service.invoke(envelope, runtime_request_id="runtime-1")

    assert status == 200
    assert response == {
        "code": "COMPLETED_NO_WRITEBACK",
        "executionStatus": "COMPLETED",
        "outcome": "SUCCEEDED",
        "summary": "safe",
    }
    assert events == ["claim", "execute", "completed"]
    assert execution_service.execute_count == 1
    assert writeback.results == []
    assert writeback.step_results == []
    assert receipt_store.pending_payload is None
    assert receipt_store.completed == [("invocation-00001", canonical_request_digest(envelope), 3600)]


@pytest.mark.asyncio
async def test_async_no_writeback_runtime_failure_is_returned_without_rethrowing() -> None:
    events: list[str] = []
    receipt_store = _ReceiptStore(ReceiptClaim.claimed(), events)
    execution_service = _ExecutionService(events, error=RuntimeError("secret token must not leak"))
    writeback = _Writeback(events)
    envelope = _envelope_without_writeback()
    service = _service(receipt_store, execution_service, writeback)

    status, response = await service.invoke(envelope, runtime_request_id="runtime-1")

    assert status == 200
    assert response == {
        "code": "FAILED_NO_WRITEBACK",
        "executionStatus": "FAILED",
        "retryable": True,
        "safeErrorSummary": "runtime execution failed",
    }
    assert events == ["claim", "execute", "completed"]
    assert writeback.results == []


@pytest.mark.asyncio
async def test_progress_step_reporting_is_best_effort_and_does_not_block_result_writeback() -> None:
    receipt_store = _ReceiptStore(ReceiptClaim.claimed(), [])
    execution_service = _ExecutionService([])
    writeback = _Writeback([], step_error=RuntimeError("step writeback is temporarily unavailable"))
    service = _service(receipt_store, execution_service, writeback)

    status, response = await service.invoke(_envelope(), runtime_request_id="runtime-1")

    assert status == 200
    assert response == {"code": "COMPLETED"}
    assert execution_service.execute_count == 1
    assert len(writeback.results) == 1
    assert writeback.step_attempts == [
        "operation_started",
        "operation_completed",
        "writeback_started",
        "writeback_completed",
    ]


@pytest.mark.asyncio
async def test_slow_progress_step_reporting_is_bounded_by_best_effort_timeout() -> None:
    receipt_store = _ReceiptStore(ReceiptClaim.claimed(), [])
    execution_service = _ExecutionService([])
    writeback = _Writeback([], step_delay_seconds=1.0)
    service = _service(
        receipt_store,
        execution_service,
        writeback,
        progress_report_timeout_seconds=0.01,
    )

    status, response = await asyncio.wait_for(
        service.invoke(_envelope(), runtime_request_id="runtime-1"),
        timeout=0.5,
    )

    assert status == 200
    assert response == {"code": "COMPLETED"}
    assert execution_service.execute_count == 1
    assert len(writeback.results) == 1


def test_canonical_request_digest_omits_writeback_token_and_sorts_json() -> None:
    first = _envelope(token="first-token-" + "x" * 32)
    second = _envelope(token="second-token-" + "y" * 32)

    assert canonical_request_digest(first) == canonical_request_digest(second)


def test_canonical_request_digest_includes_writeback_routing_context() -> None:
    first = _envelope()
    second = _envelope(base_url="https://api.example.test/api/v1/async-jobs/9002")
    third = _envelope(app_id="2")
    fourth = _envelope(expires_at=datetime(2026, 7, 15, 12, 5, 0, tzinfo=UTC))

    assert canonical_request_digest(first) != canonical_request_digest(second)
    assert canonical_request_digest(first) != canonical_request_digest(third)
    assert canonical_request_digest(first) != canonical_request_digest(fourth)


def test_canonical_request_digest_supports_no_writeback_mode() -> None:
    first = _envelope_without_writeback()
    second = _envelope_without_writeback()

    assert canonical_request_digest(first) == canonical_request_digest(second)


def _service(
    receipt_store: _ReceiptStore,
    execution_service: _ExecutionService,
    writeback: _Writeback,
    progress_report_timeout_seconds: float = 0.5,
) -> AsyncInvocationService:
    return AsyncInvocationService(
        execute_request=execution_service.execute,
        receipt_store=receipt_store,
        writeback=writeback,
        receipt_ttl_seconds=3600,
        progress_report_timeout_seconds=progress_report_timeout_seconds,
    )


def _envelope(
    token: str = "writeback-token-" + "t" * 32,
    base_url: str = "https://api.example.test/api/v1/async-jobs/9001",
    app_id: str = "1",
    expires_at: datetime = datetime(2026, 7, 15, 12, 0, 0, tzinfo=UTC),
) -> ManagedInvocationEnvelope:
    return ManagedInvocationEnvelope.model_validate({
        "schemaVersion": "v1",
        "functionCode": "external.site-operation",
        "invocationCode": "invocation-00001",
        "jobId": "1001",
        "tenantId": "1",
        "appId": app_id,
        "issuedAt": "2026-07-15T12:00:00Z",
        "expiresAt": "2026-07-15T12:05:00Z",
        "invocationMode": "ASYNC",
        "input": {
            "job_id": "1001",
            "site_code": "mock",
            "operation_code": "account.verify",
            "operation_version": "v1",
            "operation_type": "VERIFY_ACCOUNT",
            "nonce": "12345678-1234-1234-1234-123456789012",
            "parameters": {"b": 2, "a": 1},
        },
        "writeback": {
            "baseUrl": base_url,
            "token": token,
            "expiresAt": expires_at.isoformat(),
        },
    })


def _envelope_without_writeback() -> ManagedInvocationEnvelope:
    app_id = "1"
    return ManagedInvocationEnvelope.model_validate({
        "schemaVersion": "v1",
        "functionCode": "external.site-operation",
        "invocationCode": "invocation-00001",
        "jobId": "1001",
        "tenantId": "1",
        "appId": app_id,
        "issuedAt": "2026-07-15T12:00:00Z",
        "expiresAt": "2026-07-15T12:05:00Z",
        "invocationMode": "ASYNC",
        "input": {
            "job_id": "1001",
            "site_code": "mock",
            "operation_code": "account.verify",
            "operation_version": "v1",
            "operation_type": "VERIFY_ACCOUNT",
            "nonce": "12345678-1234-1234-1234-123456789012",
            "parameters": {"b": 2, "a": 1},
        },
    })


class _ReceiptStore:
    def __init__(self, claim: ReceiptClaim, events: list[str]) -> None:
        self.claim_result = claim
        self.events = events
        self.pending_payload: bytes | None = None
        self.completed: list[tuple[str, str, int]] = []

    async def claim(self, invocation_code: str, request_digest: str, ttl_seconds: int) -> ReceiptClaim:
        self.events.append("claim")
        return self.claim_result

    async def mark_writeback_pending(
        self,
        invocation_code: str,
        request_digest: str,
        stored_result: bytes,
        ttl_seconds: int,
    ) -> None:
        self.events.append("pending")
        self.pending_payload = stored_result

    async def mark_completed(self, invocation_code: str, request_digest: str, ttl_seconds: int) -> None:
        self.events.append("completed")
        self.completed.append((invocation_code, request_digest, ttl_seconds))


class _ExecutionService:
    def __init__(self, events: list[str], error: Exception | None = None) -> None:
        self.events = events
        self.error = error
        self.execute_count = 0

    async def execute(self, request, *, source_app_id, tenant_id, envelope_job_id) -> ExecutionResult:
        self.execution_scope = (source_app_id, tenant_id, envelope_job_id)
        self.events.append("execute")
        self.execute_count += 1
        if self.error is not None:
            raise self.error
        return ExecutionResult(
            outcome=ExecutionOutcome.SUCCEEDED,
            summary="safe",
            site_code=request.site_code,
            operation_code=request.operation_code,
            operation_version=request.operation_version,
            data={"items": []},
        )


class _Writeback:
    def __init__(
        self,
        events: list[str],
        error: Exception | None = None,
        step_error: Exception | None = None,
        step_delay_seconds: float = 0.0,
    ) -> None:
        self.events = events
        self.error = error
        self.step_error = step_error
        self.step_delay_seconds = step_delay_seconds
        self.results: list[ResultEnvelope] = []
        self.step_results: list[tuple[str, StepResult]] = []
        self.step_attempts: list[str] = []

    async def update_progress(self, context, percent: int, description: str) -> None:
        del context, percent, description

    async def update_step_result(self, context, step_name: str, result: StepResult) -> None:
        del context
        self.step_attempts.append(step_name)
        if self.step_delay_seconds > 0:
            await asyncio.sleep(self.step_delay_seconds)
        if self.step_error is not None:
            raise self.step_error
        self.step_results.append((step_name, result))

    async def write_result(self, context, result_envelope: ResultEnvelope) -> None:
        del context
        self.events.append("writeback")
        self.results.append(result_envelope)
        if self.error is not None:
            raise self.error

@pytest.mark.asyncio
@pytest.mark.parametrize("failure", [False, True])
async def test_result_identity_is_derived_from_request_even_on_runtime_failure(failure: bool) -> None:
    envelope = _envelope()
    claim = {"account_id": "9007199254740993", "credential_id": "9007199254740995",
             "material_version": "7", "account_binding_generation": "9"}
    data = envelope.model_dump(mode="json", by_alias=True)
    data["input"]["credential_binding"] = {**claim, "credential_lease": "opaque-lease-" + "x" * 32}
    envelope = ManagedInvocationEnvelope.model_validate(data)
    writeback = _Writeback([])
    service = _service(_ReceiptStore(ReceiptClaim.claimed(), []),
                       _ExecutionService([], RuntimeError("private failure") if failure else None), writeback)
    await service.invoke(envelope, runtime_request_id="identity-runtime")
    result = writeback.results[0].model_dump(mode="json")
    assert result["credential_identity"] == claim
    if not failure:
        assert result["result"]["credential_identity"] == claim

@pytest.mark.asyncio
async def test_completed_without_writeback_retains_safe_identity_echo() -> None:
    claim = {"account_id": "31", "credential_id": "41", "material_version": "1", "account_binding_generation": "2"}
    data = _envelope().model_dump(mode="json", by_alias=True)
    data["writeback"] = None
    data["input"]["credential_binding"] = {**claim, "credential_lease": "opaque-lease-" + "x" * 32}
    service = _service(_ReceiptStore(ReceiptClaim.claimed(), []), _ExecutionService([]), _Writeback([]))
    status, response = await service.invoke(ManagedInvocationEnvelope.model_validate(data), runtime_request_id="runtime")
    assert status == 200
    assert response["credential_identity"] == claim
