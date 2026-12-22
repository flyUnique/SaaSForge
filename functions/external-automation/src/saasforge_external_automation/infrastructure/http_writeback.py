from __future__ import annotations

import inspect
import logging
from collections.abc import Awaitable, Callable
from datetime import UTC, datetime
from email.utils import parsedate_to_datetime
from typing import Any
from urllib.parse import quote, urlsplit

import httpx

from saasforge_external_automation.api.contracts import WritebackContext
from saasforge_external_automation.api.writeback import ResultEnvelope, StepResult
from saasforge_external_automation.infrastructure.observability import event


LOGGER = logging.getLogger("saasforge_external_automation.infrastructure.http_writeback")


class WritebackUnauthorized(Exception):
    pass


class WritebackConflict(Exception):
    pass


class WritebackGone(Exception):
    pass


class WritebackRetryExhausted(Exception):
    pass


SleepFunction = Callable[[float], Awaitable[None] | None]
NowFunction = Callable[[], datetime]
JitterFunction = Callable[[float, int], float]


class HttpAsyncJobWritebackAdapter:
    def __init__(
        self,
        *,
        transport: httpx.AsyncBaseTransport | None = None,
        connect_timeout_seconds: float = 3.0,
        read_timeout_seconds: float = 10.0,
        total_timeout_seconds: float = 15.0,
        max_retries: int = 3,
        base_delay_seconds: float = 0.2,
        max_delay_seconds: float = 2.0,
        sleep: SleepFunction | None = None,
        now: NowFunction | None = None,
        jitter: JitterFunction | None = None,
    ) -> None:
        if max_retries < 0:
            raise ValueError("max_retries must not be negative")
        if base_delay_seconds <= 0 or max_delay_seconds <= 0:
            raise ValueError("retry delays must be positive")
        self._transport = transport
        self._timeout = httpx.Timeout(
            total_timeout_seconds,
            connect=connect_timeout_seconds,
            read=read_timeout_seconds,
            write=total_timeout_seconds,
            pool=total_timeout_seconds,
        )
        self._max_retries = max_retries
        self._base_delay_seconds = base_delay_seconds
        self._max_delay_seconds = max_delay_seconds
        self._sleep = sleep or _default_sleep
        self._now = now or (lambda: datetime.now(UTC))
        self._jitter = jitter or (lambda delay, retry_count: delay)

    async def update_progress(self, context: WritebackContext, percent: int, description: str) -> None:
        await self._send(
            context,
            "progress",
            "PATCH",
            f"{_validated_base_url(context.base_url)}/progress",
            {
                "progressPercent": percent,
                "progressDescription": description,
            },
        )

    async def update_step_result(self, context: WritebackContext, step_name: str, result: StepResult) -> None:
        encoded_step_name = quote(step_name, safe="")
        await self._send(
            context,
            "step_result",
            "PUT",
            f"{_validated_base_url(context.base_url)}/steps/{encoded_step_name}/result",
            result.model_dump(mode="json"),
        )

    async def write_result(self, context: WritebackContext, result_envelope: ResultEnvelope) -> None:
        await self._send(
            context,
            "result",
            "PUT",
            f"{_validated_base_url(context.base_url)}/result",
            {"resultPayload": result_envelope.model_dump(mode="json")},
        )

    async def _send(
        self,
        context: WritebackContext,
        operation: str,
        method: str,
        url: str,
        payload: dict[str, Any],
    ) -> None:
        retry_count = 0
        async with httpx.AsyncClient(transport=self._transport, timeout=self._timeout) as client:
            while True:
                try:
                    response = await client.request(
                        method,
                        url,
                        json=payload,
                        headers={"Authorization": f"Bearer {context.token}"},
                    )
                except httpx.HTTPError:
                    await self._retry_or_raise(context, operation, "network", retry_count, None)
                    retry_count += 1
                    continue

                if response.status_code == 200:
                    return
                if response.status_code in {401, 403}:
                    raise WritebackUnauthorized("async job writeback was rejected by authorization")
                if response.status_code == 409:
                    raise WritebackConflict("async job writeback digest conflict")
                if response.status_code == 410:
                    raise WritebackGone("async job writeback is no longer available")
                if response.status_code in {425, 429} or response.status_code >= 500:
                    retry_after = _retry_after_seconds(response)
                    await self._retry_or_raise(context, operation, response.status_code, retry_count, retry_after)
                    retry_count += 1
                    continue
                raise WritebackRetryExhausted("async job writeback failed with non-retryable response")

    async def _retry_or_raise(
        self,
        context: WritebackContext,
        operation: str,
        status: int | str,
        retry_count: int,
        retry_after_seconds: float | None,
    ) -> None:
        if retry_count >= self._max_retries:
            raise WritebackRetryExhausted("async job writeback retry budget exhausted")
        delay = self._retry_delay_seconds(retry_count, retry_after_seconds)
        if self._now_utc().timestamp() + delay >= _as_utc(context.expires_at).timestamp():
            raise WritebackRetryExhausted("async job writeback would exceed expiry")
        event(
            LOGGER,
            "async_job_writeback_retry",
            operation=operation,
            status=status,
            retry_count=retry_count + 1,
        )
        await _maybe_await(self._sleep(delay))

    def _retry_delay_seconds(self, retry_count: int, retry_after_seconds: float | None) -> float:
        if retry_after_seconds is not None:
            return min(max(retry_after_seconds, 0.0), self._max_delay_seconds)
        raw_delay = min(self._base_delay_seconds * (2 ** retry_count), self._max_delay_seconds)
        jittered = self._jitter(raw_delay, retry_count)
        return min(max(jittered, 0.0), self._max_delay_seconds)

    def _now_utc(self) -> datetime:
        return _as_utc(self._now())


async def _default_sleep(delay: float) -> None:
    import asyncio

    await asyncio.sleep(delay)


async def _maybe_await(value: Awaitable[None] | None) -> None:
    if inspect.isawaitable(value):
        await value


def _validated_base_url(base_url: str) -> str:
    parsed = urlsplit(base_url)
    if parsed.scheme not in {"http", "https"} or not parsed.netloc:
        raise ValueError("writeback base URL must be absolute")
    if parsed.query or parsed.fragment:
        raise ValueError("writeback base URL must not contain query or fragment")
    path_parts = [part for part in parsed.path.split("/") if part]
    if len(path_parts) < 4 or path_parts[-4:-1] != ["api", "v1", "async-jobs"] or not path_parts[-1]:
        raise ValueError("writeback base URL must be async job endpoint")
    return base_url.rstrip("/")


def _retry_after_seconds(response: httpx.Response) -> float | None:
    value = response.headers.get("Retry-After")
    if value is None:
        return None
    try:
        return float(value)
    except ValueError:
        try:
            retry_at = parsedate_to_datetime(value)
        except (TypeError, ValueError):
            return None
        return max((_as_utc(retry_at) - datetime.now(UTC)).total_seconds(), 0.0)


def _as_utc(value: datetime) -> datetime:
    if value.tzinfo is None:
        return value.replace(tzinfo=UTC)
    return value.astimezone(UTC)
