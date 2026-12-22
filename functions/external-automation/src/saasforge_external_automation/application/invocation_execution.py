from __future__ import annotations

import logging
import time
from collections.abc import Callable
from typing import Protocol

from saasforge_external_automation.api.contracts import ExecutionRequest, ExecutionResult, CredentialIdentityClaim
from saasforge_external_automation.application.execution_service import ExecutionService
from saasforge_external_automation.infrastructure.observability import InvocationLogContext, event, exception_event
from saasforge_external_automation.security.credential_lease import decrypt_and_validate_lease, require_execution_bindings
from saasforge_external_automation.security.replay import NonceReplayStore


LOGGER = logging.getLogger("saasforge_external_automation.application.invocation_execution")


class InvalidCredentialLeaseError(ValueError):
    pass


class ReplayedRequestError(ValueError):
    pass


class ScopedExecutionRunner(Protocol):
    async def __call__(self, request: ExecutionRequest, *, source_app_id: str, tenant_id: str,
                       envelope_job_id: str) -> ExecutionResult: ...


class InvocationExecutionPipeline:
    """Shared business execution pipeline for sync and async invocation modes."""

    def __init__(
        self,
        *,
        transport_encryption_key: str,
        execution_service: ExecutionService,
        replay_store: NonceReplayStore | None = None,
        now_epoch: Callable[[], int] | None = None,
        replay_ttl_seconds: int = 300,
    ) -> None:
        self._transport_encryption_key = transport_encryption_key
        self._execution_service = execution_service
        self._replay_store = replay_store
        self._now_epoch = now_epoch or (lambda: int(time.time()))
        self._replay_ttl_seconds = replay_ttl_seconds

    async def execute(self, request: ExecutionRequest, *, source_app_id: str, tenant_id: str,
                      envelope_job_id: str) -> ExecutionResult:
        try:
            require_execution_bindings(request, source_app_id=source_app_id, tenant_id=tenant_id, envelope_job_id=envelope_job_id)
        except ValueError as exc:
            raise InvalidCredentialLeaseError("execution scope is invalid") from exc
        context = InvocationLogContext.from_request(request).fields()
        event(
            LOGGER,
            "request_validated",
            **context,
            has_credential=request.credential_binding is not None,
            parameter_count=len(request.parameters),
            verification_mode=request.execution_options.captchaMode.value,
            timeout_seconds=request.execution_options.timeoutSeconds,
        )
        lease = None
        if request.credential_binding is not None:
            try:
                lease = decrypt_and_validate_lease(request, self._transport_encryption_key, self._now_epoch(),
                                                 source_app_id=source_app_id, tenant_id=tenant_id, envelope_job_id=envelope_job_id)
            except ValueError as exc:
                event(LOGGER, "credential_lease_rejected", logging.WARNING, **context, error_code="INVALID_CREDENTIAL_LEASE")
                raise InvalidCredentialLeaseError("credential lease is invalid or expired") from exc
            event(LOGGER, "credential_lease_validated", **context, has_credential=True)
        if self._replay_store is not None:
            ttl_seconds = self._replay_ttl_seconds
            if lease is not None:
                ttl_seconds = lease.expiresAtEpochSecond - self._now_epoch()
            if not self._replay_store.consume(request.nonce, ttl_seconds):
                event(LOGGER, "nonce_replayed", logging.WARNING, **context, error_code="REPLAYED_REQUEST")
                raise ReplayedRequestError("request nonce has already been consumed")
            event(LOGGER, "nonce_accepted", **context, ttl_seconds=ttl_seconds)

        try:
            result = await self._execution_service.execute(request, credential_lease=lease)
        except Exception:
            exception_event(LOGGER, "request_execution_failed", **context)
            raise
        claim = None
        if request.credential_binding is not None:
            claim = CredentialIdentityClaim.model_validate(request.credential_binding.model_dump(exclude={"credential_lease"}))
        # The saasforge echoes validated request identity; a site implementation cannot choose another identity.
        result = result.model_copy(update={"credential_identity": claim})
        event(LOGGER, "request_completed", **context, outcome=result.outcome.value)
        return result
