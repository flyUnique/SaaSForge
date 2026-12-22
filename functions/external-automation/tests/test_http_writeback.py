from __future__ import annotations

import json
import logging
from datetime import UTC, datetime, timedelta

import httpx
import pytest

from saasforge_external_automation.api.contracts import WritebackContext
from saasforge_external_automation.api.writeback import ResultEnvelope, StepResult
from saasforge_external_automation.infrastructure.http_writeback import (
    HttpAsyncJobWritebackAdapter,
    WritebackConflict,
    WritebackGone,
    WritebackRetryExhausted,
    WritebackUnauthorized,
)


TOKEN = "scoped-token-" + "x" * 32


@pytest.mark.asyncio
async def test_update_progress_calls_exact_url_with_bearer_json_and_timeout() -> None:
    seen_requests: list[httpx.Request] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen_requests.append(request)
        return httpx.Response(200, json={"ok": True})

    adapter = HttpAsyncJobWritebackAdapter(
        transport=httpx.MockTransport(handler),
        connect_timeout_seconds=1.5,
        read_timeout_seconds=2.5,
        total_timeout_seconds=4.5,
    )

    await adapter.update_progress(_context(), 70, "uploading archive")

    assert len(seen_requests) == 1
    request = seen_requests[0]
    assert request.method == "PATCH"
    assert str(request.url) == "https://api.example.test/api/v1/async-jobs/9001/progress"
    assert request.headers["Authorization"] == f"Bearer {TOKEN}"
    assert request.headers["Content-Type"] == "application/json"
    assert json.loads(request.content) == {
        "progressPercent": 70,
        "progressDescription": "uploading archive",
    }
    assert request.extensions["timeout"]["connect"] == 1.5
    assert request.extensions["timeout"]["read"] == 2.5
    assert request.extensions["timeout"]["write"] == 4.5
    assert request.extensions["timeout"]["pool"] == 4.5


@pytest.mark.asyncio
async def test_update_step_result_url_encodes_step_name() -> None:
    seen_urls: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen_urls.append(str(request.url))
        assert json.loads(request.content) == {
            "status": "SUCCEEDED",
            "resultPayload": {"safe": True},
            "errorMessage": None,
        }
        return httpx.Response(200, json={"ok": True})

    adapter = HttpAsyncJobWritebackAdapter(transport=httpx.MockTransport(handler))

    await adapter.update_step_result(
        _context(),
        "runtime 1/finished",
        StepResult(status="SUCCEEDED", resultPayload={"safe": True}),
    )

    assert seen_urls == [
        "https://api.example.test/api/v1/async-jobs/9001/steps/runtime%201%2Ffinished/result"
    ]


@pytest.mark.asyncio
async def test_write_result_sends_result_payload_wrapper() -> None:
    seen_payloads: list[dict[str, object]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen_payloads.append(json.loads(request.content))
        return httpx.Response(200, json={"ok": True})

    adapter = HttpAsyncJobWritebackAdapter(transport=httpx.MockTransport(handler))

    await adapter.write_result(
        _context(),
        ResultEnvelope(
            executionStatus="COMPLETED",
            runtimeRequestId="runtime-1",
            result={"outcome": "SUCCEEDED", "summary": "safe", "data": {}},
        ),
    )

    assert seen_payloads == [{
        "resultPayload": {
            "schemaVersion": "v1",
            "executionStatus": "COMPLETED",
            "runtimeRequestId": "runtime-1",
            "result": {"outcome": "SUCCEEDED", "summary": "safe", "data": {}},
            "credential_identity": None,
            "retryable": None,
            "safeErrorSummary": None,
        }
    }]


@pytest.mark.asyncio
@pytest.mark.parametrize(
    ("status", "expected_error"),
    [
        (401, WritebackUnauthorized),
        (403, WritebackUnauthorized),
        (409, WritebackConflict),
        (410, WritebackGone),
    ],
)
async def test_terminal_statuses_do_not_retry_or_expose_token(status: int, expected_error: type[Exception]) -> None:
    call_count = 0

    def handler(request: httpx.Request) -> httpx.Response:
        nonlocal call_count
        call_count += 1
        return httpx.Response(status, json={"message": TOKEN})

    adapter = HttpAsyncJobWritebackAdapter(transport=httpx.MockTransport(handler), max_retries=5)

    with pytest.raises(expected_error) as exc:
        await adapter.update_progress(_context(), 1, "started")

    assert call_count == 1
    assert TOKEN not in str(exc.value)


@pytest.mark.asyncio
async def test_early_callback_status_retries_with_bounded_backoff_without_token_logs(
    caplog: pytest.LogCaptureFixture,
) -> None:
    statuses = [425, 200]
    sleeps: list[float] = []

    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(statuses.pop(0), json={"ok": True})

    caplog.set_level(logging.INFO, logger="saasforge_external_automation.infrastructure.http_writeback")
    adapter = HttpAsyncJobWritebackAdapter(
        transport=httpx.MockTransport(handler),
        base_delay_seconds=0.5,
        sleep=sleeps.append,
    )

    await adapter.update_progress(_context(), 10, "waiting")

    assert sleeps == [0.5]
    assert TOKEN not in caplog.text
    assert "/api/v1/async-jobs/9001" not in caplog.text


@pytest.mark.asyncio
async def test_retry_after_is_honored_but_capped() -> None:
    responses = [
        httpx.Response(429, headers={"Retry-After": "7"}, json={"slow": True}),
        httpx.Response(200, json={"ok": True}),
    ]
    sleeps: list[float] = []

    def handler(request: httpx.Request) -> httpx.Response:
        return responses.pop(0)

    adapter = HttpAsyncJobWritebackAdapter(
        transport=httpx.MockTransport(handler),
        max_delay_seconds=2.0,
        sleep=sleeps.append,
    )

    await adapter.update_progress(_context(), 10, "throttled")

    assert sleeps == [2.0]


@pytest.mark.asyncio
async def test_retry_exhaustion_for_5xx_does_not_expose_token() -> None:
    call_count = 0

    def handler(request: httpx.Request) -> httpx.Response:
        nonlocal call_count
        call_count += 1
        return httpx.Response(503, json={"message": TOKEN})

    adapter = HttpAsyncJobWritebackAdapter(
        transport=httpx.MockTransport(handler),
        max_retries=1,
        sleep=lambda delay: None,
    )

    with pytest.raises(WritebackRetryExhausted) as exc:
        await adapter.update_progress(_context(), 10, "retrying")

    assert call_count == 2
    assert TOKEN not in str(exc.value)


@pytest.mark.asyncio
async def test_retry_stops_when_delay_would_pass_writeback_expiry() -> None:
    call_count = 0

    def handler(request: httpx.Request) -> httpx.Response:
        nonlocal call_count
        call_count += 1
        return httpx.Response(503, json={"retry": True})

    fixed_now = datetime(2026, 7, 15, 12, 0, 0, tzinfo=UTC)
    adapter = HttpAsyncJobWritebackAdapter(
        transport=httpx.MockTransport(handler),
        base_delay_seconds=5.0,
        now=lambda: fixed_now,
        sleep=lambda delay: None,
    )

    with pytest.raises(WritebackRetryExhausted):
        await adapter.update_progress(_context(expires_at=fixed_now + timedelta(seconds=1)), 10, "retrying")

    assert call_count == 1


@pytest.mark.asyncio
async def test_network_errors_retry_bounded() -> None:
    call_count = 0

    def handler(request: httpx.Request) -> httpx.Response:
        nonlocal call_count
        call_count += 1
        if call_count == 1:
            raise httpx.ConnectError("connection failed", request=request)
        return httpx.Response(200, json={"ok": True})

    adapter = HttpAsyncJobWritebackAdapter(
        transport=httpx.MockTransport(handler),
        sleep=lambda delay: None,
    )

    await adapter.update_progress(_context(), 10, "retrying")

    assert call_count == 2


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "writeback_base_url",
    [
        "https://api.example.test/api/v1/async-jobs/9001?token=bad",
        "https://api.example.test/api/v1/async-jobs/9001#fragment",
        "https://api.example.test/api/v1/other/9001",
    ],
)
async def test_base_url_must_be_exact_async_job_endpoint(writeback_base_url: str) -> None:
    adapter = HttpAsyncJobWritebackAdapter(transport=httpx.MockTransport(lambda request: httpx.Response(200)))

    with pytest.raises(ValueError):
        await adapter.update_progress(_context(base_url=writeback_base_url), 10, "bad endpoint")


def _context(
    base_url: str = "https://api.example.test/api/v1/async-jobs/9001",
    expires_at: datetime | None = None,
) -> WritebackContext:
    return WritebackContext(
        base_url=base_url,
        token=TOKEN,
        expires_at=expires_at or datetime.now(UTC) + timedelta(minutes=5),
    )
