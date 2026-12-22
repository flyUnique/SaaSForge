from runtime_fixtures_mock import mock_execution_service
import base64
import json
import logging
from datetime import UTC, datetime

import pytest
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

from saasforge_external_automation.security.hmac import NONCE_HEADER, SIGNATURE_HEADER, TIMESTAMP_HEADER
from saasforge_external_automation.api.contracts import ExecutionOutcome, ExecutionResult
from saasforge_external_automation.application.invocation_service import AsyncInvocationService
from saasforge_external_automation.api.request_handler import ExternalAutomationHandler
from saasforge_external_automation.infrastructure.inmemory_receipt import InMemoryExecutionReceiptStore
from saasforge_external_automation.security.replay import InMemoryNonceReplayStore


KEY = base64.b64encode(b"x" * 32).decode()
ISSUED_AT = "2026-07-24T15:00:00Z"
EXPIRES_AT = "2026-07-24T15:02:00Z"


def request_body(nonce: str = "12345678-1234-1234-1234-123456789012") -> bytes:
    lease = {
        "jobId": "1001",
        "accountId": "2001",
        "credentialId": "4001", "materialVersion": "1", "accountBindingGeneration": "1",
        "credentialJson": '{"password":"runtime-value"}',
        "checkpoint": None,
        "mfaCode": None,
        "expiresAtEpochSecond": 1783814460,
        "nonce": nonce,
    }
    iv = b"a" * 12
    secrets = {name: lease.pop(name) for name in ("credentialJson", "checkpoint", "mfaCode")}
    lease["version"] = 3
    lease["sourceAppId"] = "1"
    lease["tenantId"] = "1"
    aad = json.dumps(lease, sort_keys=True, ensure_ascii=False, separators=(",", ":")).encode()
    encrypted = AESGCM(base64.b64decode(KEY)).encrypt(iv, json.dumps(secrets, separators=(",", ":")).encode(), aad)
    lease["secretCiphertext"] = base64.urlsafe_b64encode(iv).decode().rstrip("=") + "." + base64.urlsafe_b64encode(encrypted).decode().rstrip("=")
    envelope = json.dumps(lease, separators=(",", ":"))
    return json.dumps({
        "job_id": "1001", "site_code": "mock:mfa",
        "credential_binding": {"account_id": "2001", "credential_id": "4001", "material_version": "1", "account_binding_generation": "1", "credential_lease": envelope}, "nonce": nonce,
    }, separators=(",", ":")).encode()


def request_body_with_credential_binding(nonce: str = "12345678-1234-1234-1234-123456789012") -> bytes:
    lease = {
        "jobId": "1001",
        "accountId": "2001",
        "credentialId": "4001", "materialVersion": "1", "accountBindingGeneration": "1",
        "credentialJson": '{"password":"runtime-value"}',
        "checkpoint": None,
        "mfaCode": None,
        "expiresAtEpochSecond": 1783814460,
        "nonce": nonce,
    }
    iv = b"b" * 12
    secrets = {name: lease.pop(name) for name in ("credentialJson", "checkpoint", "mfaCode")}
    lease["version"] = 3
    lease["sourceAppId"] = "1"
    lease["tenantId"] = "1"
    aad = json.dumps(lease, sort_keys=True, ensure_ascii=False, separators=(",", ":")).encode()
    encrypted = AESGCM(base64.b64decode(KEY)).encrypt(iv, json.dumps(secrets, separators=(",", ":")).encode(), aad)
    lease["secretCiphertext"] = base64.urlsafe_b64encode(iv).decode().rstrip("=") + "." + base64.urlsafe_b64encode(encrypted).decode().rstrip("=")
    envelope = json.dumps(lease, separators=(",", ":"))
    return json.dumps({
        "job_id": "1001",
        "site_code": "mock:mfa",
        "operation_code": "account.verify",
        "operation_version": "v1",
        "operation_type": "VERIFY_ACCOUNT",
        "credential_binding": {
            "account_id": "2001",
            "credential_id": "4001", "material_version": "1", "account_binding_generation": "1",
            "credential_lease": envelope,
        },
        "nonce": nonce,
    }, separators=(",", ":")).encode()


def managed_envelope_body(
    input_body: bytes,
    *,
    function_code: str = "external.site-operation",
    invocation_code: str = "invocation-00001",
    invocation_mode: str = "SYNC",
    writeback: dict[str, object] | None = None,
) -> bytes:
    payload: dict[str, object] = {
        "schemaVersion": "v1",
        "functionCode": function_code,
        "invocationCode": invocation_code,
        "invocationMode": invocation_mode,
        "jobId": "1001",
        "appId": "1",
        "tenantId": "1",
        "issuedAt": ISSUED_AT,
        "expiresAt": EXPIRES_AT,
        "input": json.loads(input_body),
    }
    if writeback is not None:
        payload["writeback"] = writeback
    return json.dumps(payload, separators=(",", ":")).encode()


@pytest.mark.asyncio
async def test_handler_accepts_encrypted_lease_without_hmac_headers() -> None:
    nonce = "12345678-1234-1234-1234-123456789012"
    body = managed_envelope_body(request_body(nonce))
    now_epoch = lambda: 1783814400
    handler = ExternalAutomationHandler(KEY, now_epoch=now_epoch, execution_service=mock_execution_service())

    status, response = await handler.handle(body, {})

    assert status == 200
    assert response["executionStatus"] == "COMPLETED"
    assert response["output"]["outcome"] == "MFA_REQUIRED"
    assert "runtime-value" not in json.dumps(response)


@pytest.mark.asyncio
async def test_handler_passes_decrypted_credential_lease_to_execution_service() -> None:
    nonce = "12345678-1234-1234-1234-123456789012"
    body = managed_envelope_body(request_body(nonce))
    now_epoch = lambda: 1783814400
    handler = ExternalAutomationHandler(
        KEY,
        execution_service=_LeaseEchoExecutionService(),
        now_epoch=now_epoch,
    )

    status, response = await handler.handle(body, {})

    assert status == 200
    assert response["output"]["outcome"] == "SUCCEEDED"
    assert response["output"]["data"] == {"credentialReceived": True}
    assert "runtime-value" not in json.dumps(response)


@pytest.mark.asyncio
async def test_handler_accepts_credential_binding_envelope() -> None:
    nonce = "12345678-1234-1234-1234-123456789012"
    body = managed_envelope_body(request_body_with_credential_binding(nonce))
    now_epoch = lambda: 1783814400
    handler = ExternalAutomationHandler(
        KEY,
        execution_service=_LeaseEchoExecutionService(),
        now_epoch=now_epoch,
    )

    status, response = await handler.handle(body, {})

    assert status == 200
    assert response["output"]["data"] == {"credentialReceived": True}
    assert "runtime-value" not in json.dumps(response)


@pytest.mark.asyncio
async def test_handler_async_invocation_reuses_credential_lease_decryption_pipeline() -> None:
    nonce = "12345678-1234-1234-1234-123456789012"
    body = managed_envelope_body(
        request_body_with_credential_binding(nonce),
        invocation_mode="ASYNC",
    )
    execution_service = _RecordingLeaseEchoExecutionService()
    from saasforge_external_automation.application.invocation_execution import InvocationExecutionPipeline
    async_service = AsyncInvocationService(
        execute_request=InvocationExecutionPipeline(transport_encryption_key=KEY,
                                                   execution_service=execution_service, now_epoch=lambda: 1783814400).execute,
        receipt_store=InMemoryExecutionReceiptStore(now_epoch=lambda: 1783814400),
        writeback=_NoopWriteback(),
        receipt_ttl_seconds=3600,
    )
    handler = ExternalAutomationHandler(
        KEY,
        execution_service=execution_service,
        async_invocation_service=async_service,
        now_epoch=lambda: 1783814400,
    )

    status, response = await handler.handle(body, {})

    assert status == 200
    assert response["executionStatus"] == "COMPLETED"
    assert response["output"]["outcome"] == "SUCCEEDED"
    assert execution_service.credential_received is True
    assert execution_service.credential_json == '{"password":"runtime-value"}'


@pytest.mark.asyncio
async def test_handler_rejects_replayed_nonce_when_replay_store_is_enabled() -> None:
    nonce = "12345678-1234-1234-1234-123456789012"
    body = managed_envelope_body(request_body(nonce))
    now_epoch = lambda: 1783814400
    handler = ExternalAutomationHandler(KEY, InMemoryNonceReplayStore(now_epoch), now_epoch=now_epoch, execution_service=mock_execution_service())

    assert (await handler.handle(body, {}))[0] == 200
    status, response = await handler.handle(body, {})

    assert status == 409
    assert response["code"] == "REPLAYED_REQUEST"


@pytest.mark.asyncio
async def test_handler_ignores_invalid_signature_headers() -> None:
    nonce = "12345678-1234-1234-1234-123456789012"
    body = managed_envelope_body(request_body(nonce))
    now_epoch = lambda: 1783814400
    handler = ExternalAutomationHandler(KEY, now_epoch=now_epoch, execution_service=mock_execution_service())

    status, response = await handler.handle(body, {
        TIMESTAMP_HEADER: "1783814400",
        NONCE_HEADER: nonce,
        SIGNATURE_HEADER: "invalid",
    })

    assert status == 200
    assert response["output"]["outcome"] == "MFA_REQUIRED"


@pytest.mark.asyncio
async def test_handler_routes_public_request_without_credential_lease() -> None:
    body = managed_envelope_body(json.dumps({
        "job_id": "1001",
        "site_code": "sample-site",
        "operation_code": "catalog.lookup",
        "operation_version": "v1",
        "operation_type": "READ_COLLECTION",
        "nonce": "12345678-1234-1234-1234-123456789012",
        "parameters": {"searchText": "APPLE"},
    }, separators=(",", ":")).encode())
    handler = ExternalAutomationHandler(KEY, execution_service=_LeaseEchoExecutionService())

    status, response = await handler.handle(body, {})

    assert status == 200
    assert response["output"]["data"] == {"credentialReceived": False}


@pytest.mark.asyncio
async def test_handler_routes_sync_invocation_envelope_to_execution_service() -> None:
    body = managed_envelope_body(json.dumps({
        "job_id": "1001",
        "site_code": "sample-site",
        "operation_code": "catalog.lookup",
        "operation_version": "v1",
        "operation_type": "READ_COLLECTION",
        "nonce": "12345678-1234-1234-1234-123456789012",
        "parameters": {"searchText": "APPLE"},
    }, separators=(",", ":")).encode())
    service = _CountingExecutionService()
    handler = ExternalAutomationHandler(KEY, execution_service=service)

    status, response = await handler.handle_envelope(body, {}, runtime_request_id="runtime-1")

    assert status == 200
    assert response["executionStatus"] == "COMPLETED"
    assert response["runtimeRequestId"] == "runtime-1"
    assert response["output"]["data"] == {"executionCount": 1}
    assert service.execute_count == 1
    assert service.last_request.site_code == "sample-site"


@pytest.mark.asyncio
async def test_handler_initialize_does_not_execute_operation() -> None:
    service = _CountingExecutionService()
    handler = ExternalAutomationHandler(KEY, execution_service=service)

    status, response = await handler.handle_initialize()

    assert status == 200
    assert response == {"code": "INITIALIZED", "message": "function initialized"}
    assert service.execute_count == 0


@pytest.mark.asyncio
async def test_handler_routes_async_invocation_envelope_to_async_service() -> None:
    execution_service = _CountingExecutionService()
    async_service = _AsyncInvocationService()
    handler = ExternalAutomationHandler(
        KEY,
        execution_service=execution_service,
        async_invocation_service=async_service,
    )

    status, response = await handler.handle_envelope(_async_envelope_body(), {}, runtime_request_id="runtime-1")

    assert status == 202
    assert response["executionStatus"] == "ACCEPTED"
    assert response["runtimeRequestId"] == "runtime-1"
    assert async_service.runtime_request_ids == ["runtime-1"]
    assert execution_service.execute_count == 0


@pytest.mark.asyncio
async def test_handler_rejects_unrecognized_invocation_fields() -> None:
    body = json.dumps({
        "schema_version": "v1",
        "invocation_code": "invocation-00001",
        "invocation_mode": "SYNC",
        "execution_request": {
            "job_id": "1001",
            "site_code": "mock",
            "nonce": "12345678-1234-1234-1234-123456789012",
        },
    }, separators=(",", ":")).encode()
    handler = ExternalAutomationHandler(KEY, execution_service=mock_execution_service())

    status, response = await handler.handle(body, {})

    assert status == 400
    assert response["code"] == "INVALID_REQUEST"


@pytest.mark.asyncio
async def test_handler_logs_validation_and_completion_without_parameters(caplog: pytest.LogCaptureFixture) -> None:
    logger = logging.getLogger("saasforge_external_automation")
    original_handlers = list(logger.handlers)
    original_propagate = logger.propagate
    logger.handlers.clear()
    logger.propagate = True
    try:
        caplog.set_level(logging.INFO, logger="saasforge_external_automation")
        body = managed_envelope_body(json.dumps({
            "job_id": "1001",
            "site_code": "sample-site",
            "operation_code": "catalog.lookup",
            "operation_version": "v1",
            "operation_type": "READ_COLLECTION",
            "nonce": "12345678-1234-1234-1234-123456789012",
            "parameters": {"must-not-appear": "input"},
        }, separators=(",", ":")).encode())

        status, _ = await ExternalAutomationHandler(KEY, execution_service=_LeaseEchoExecutionService()).handle(body, {})

        assert status == 200
        messages = [record.getMessage() for record in caplog.records]
        assert "request_validated" in messages
        assert "request_completed" in messages
        assert "must-not-appear" not in caplog.text
    finally:
        logger.handlers.clear()
        logger.handlers.extend(original_handlers)
        logger.propagate = original_propagate


class _LeaseEchoExecutionService:
    async def execute(self, request, credential_lease=None) -> ExecutionResult:
        return ExecutionResult(
            outcome=ExecutionOutcome.SUCCEEDED,
            summary="lease echoed safely",
            site_code=request.site_code,
            operation_code=request.operation_code,
            operation_version=request.operation_version,
            data={"credentialReceived": credential_lease is not None},
        )


class _RecordingLeaseEchoExecutionService:
    def __init__(self) -> None:
        self.credential_received = False
        self.credential_json: str | None = None

    async def execute(self, request, credential_lease=None) -> ExecutionResult:
        self.credential_received = credential_lease is not None
        self.credential_json = credential_lease.credentialJson if credential_lease is not None else None
        return ExecutionResult(
            outcome=ExecutionOutcome.SUCCEEDED,
            summary="lease echoed safely",
            site_code=request.site_code,
            operation_code=request.operation_code,
            operation_version=request.operation_version,
            data={"credentialReceived": self.credential_received},
        )


class _NoopWriteback:
    async def update_progress(self, context, percent: int, description: str) -> None:
        del context, percent, description

    async def update_step_result(self, context, step_name: str, result) -> None:
        del context, step_name, result

    async def write_result(self, context, result_envelope) -> None:
        del context, result_envelope


class _CountingExecutionService:
    def __init__(self) -> None:
        self.execute_count = 0
        self.last_request = None

    async def execute(self, request, credential_lease=None) -> ExecutionResult:
        del credential_lease
        self.execute_count += 1
        self.last_request = request
        return ExecutionResult(
            outcome=ExecutionOutcome.SUCCEEDED,
            summary="executed",
            site_code=request.site_code,
            operation_code=request.operation_code,
            operation_version=request.operation_version,
            data={"executionCount": self.execute_count},
        )


class _AsyncInvocationService:
    def __init__(self) -> None:
        self.runtime_request_ids: list[str | None] = []

    async def invoke(self, envelope, runtime_request_id: str | None, execute_request=None):
        del execute_request
        self.runtime_request_ids.append(runtime_request_id)
        return 202, {"code": "ACCEPTED"}


def test_handler_main_composes_async_invocation_service_when_enabled(monkeypatch: pytest.MonkeyPatch) -> None:
    from saasforge_external_automation.infrastructure import runtime as handler_module

    captured = {}

    class FakeReceiptStore:
        def __init__(self, redis_url: str, key_prefix: str) -> None:
            captured["redis_url"] = redis_url
            captured["key_prefix"] = key_prefix

    class FakeWriteback:
        def __init__(self, **kwargs) -> None:
            captured["writeback_kwargs"] = kwargs

    def fake_serve(external_handler, host: str, port: int) -> None:
        captured["async_service_configured"] = external_handler._async_invocation_service is not None
        captured["host"] = host
        captured["port"] = port

    monkeypatch.setattr(handler_module, "load_function_environment", lambda environ: _async_environment())
    monkeypatch.setattr(handler_module, "RedisExecutionReceiptStore", FakeReceiptStore)
    monkeypatch.setattr(handler_module, "HttpAsyncJobWritebackAdapter", FakeWriteback)
    monkeypatch.setattr(handler_module, "serve", fake_serve)

    handler_module.main()

    assert captured["async_service_configured"] is True
    assert captured["redis_url"] == "redis://redis.example/0"
    assert captured["key_prefix"] == "tenant:test:"
    assert captured["writeback_kwargs"]["connect_timeout_seconds"] == 1.5
    assert captured["writeback_kwargs"]["total_timeout_seconds"] == 5.0
    assert captured["writeback_kwargs"]["max_retries"] == 2
    assert captured["host"] == "0.0.0.0"
    assert captured["port"] == 9000


def test_handler_main_composes_inmemory_receipt_store_when_explicitly_enabled(monkeypatch: pytest.MonkeyPatch) -> None:
    from saasforge_external_automation.infrastructure import runtime as handler_module

    captured = {}

    class FakeInMemoryReceiptStore:
        def __init__(self) -> None:
            captured["inmemory_store_created"] = True

    class FakeWriteback:
        def __init__(self, **kwargs) -> None:
            captured["writeback_kwargs"] = kwargs

    def fake_serve(external_handler, host: str, port: int) -> None:
        captured["async_service_configured"] = external_handler._async_invocation_service is not None
        captured["host"] = host
        captured["port"] = port

    environment = _async_environment() | {
        "EXTERNAL_AUTOMATION_RECEIPT_STORE": "inmemory",
    }
    environment.pop("EXTERNAL_AUTOMATION_RECEIPT_REDIS_URL")
    monkeypatch.setattr(handler_module, "load_function_environment", lambda environ: environment)
    monkeypatch.setattr(handler_module, "InMemoryExecutionReceiptStore", FakeInMemoryReceiptStore)
    monkeypatch.setattr(handler_module, "HttpAsyncJobWritebackAdapter", FakeWriteback)
    monkeypatch.setattr(handler_module, "serve", fake_serve)

    handler_module.main()

    assert captured["async_service_configured"] is True
    assert captured["inmemory_store_created"] is True
    assert captured["writeback_kwargs"]["connect_timeout_seconds"] == 1.5
    assert captured["host"] == "0.0.0.0"
    assert captured["port"] == 9000


def _async_envelope_body() -> bytes:
    return managed_envelope_body(
        json.dumps({
            "job_id": "1001",
            "site_code": "sample-site",
            "operation_code": "catalog.lookup",
            "operation_version": "v1",
            "operation_type": "READ_COLLECTION",
            "nonce": "12345678-1234-1234-1234-123456789012",
        }, separators=(",", ":")).encode(),
        invocation_mode="ASYNC",
        writeback={
            "baseUrl": "https://api.example.test/api/v1/async-jobs/9001",
            "token": "writeback-token-" + "t" * 32,
            "expiresAt": datetime(2026, 7, 15, 12, 0, 0, tzinfo=UTC).isoformat().replace("+00:00", "Z"),
        },
    )


def _async_environment() -> dict[str, str]:
    return {
        "EXTERNAL_AUTOMATION_FUNCTION_TRANSPORT_ENCRYPTION_KEY": KEY,
        "EXTERNAL_AUTOMATION_ASYNC_ENABLED": "true",
        "EXTERNAL_AUTOMATION_RECEIPT_REDIS_URL": "redis://redis.example/0",
        "EXTERNAL_AUTOMATION_RECEIPT_KEY_PREFIX": "tenant:test:",
        "EXTERNAL_AUTOMATION_RECEIPT_TTL_SECONDS": "120",
        "EXTERNAL_AUTOMATION_RECEIPT_IN_PROGRESS_LEASE_SECONDS": "30",
        "EXTERNAL_AUTOMATION_WRITEBACK_CONNECT_TIMEOUT_SECONDS": "1.5",
        "EXTERNAL_AUTOMATION_WRITEBACK_TOTAL_TIMEOUT_SECONDS": "5",
        "EXTERNAL_AUTOMATION_WRITEBACK_MAX_RETRIES": "2",
    }


@pytest.mark.asyncio
@pytest.mark.parametrize("mode", ["SYNC", "ASYNC"])
@pytest.mark.parametrize("field", ["appId", "tenantId"])
async def test_relocated_credential_lease_never_reaches_site_in_either_invocation_mode(mode, field):
    from types import SimpleNamespace
    from unittest.mock import AsyncMock
    from saasforge_external_automation.application.invocation_execution import InvocationExecutionPipeline
    execution = SimpleNamespace(execute=AsyncMock())
    pipeline = InvocationExecutionPipeline(transport_encryption_key=KEY, execution_service=execution,
                                          now_epoch=lambda: 1783814400)
    async_service = AsyncInvocationService(execute_request=pipeline.execute,
        receipt_store=InMemoryExecutionReceiptStore(now_epoch=lambda: 1783814400),
        writeback=_NoopWriteback(), receipt_ttl_seconds=3600)
    wire = json.loads(managed_envelope_body(request_body_with_credential_binding(), invocation_mode=mode))
    wire[field] = "12"
    handler = ExternalAutomationHandler(KEY, execution_service=execution, async_invocation_service=async_service,
                                        now_epoch=lambda: 1783814400)
    status, response = await handler.handle(json.dumps(wire).encode(), {})
    if mode == "SYNC":
        assert status == 400 and response["code"] == "INVALID_CREDENTIAL_LEASE"
    else:
        assert status == 200 and response["executionStatus"] == "FAILED"
        assert response["error"]["retryable"] is False
    execution.execute.assert_not_awaited()
