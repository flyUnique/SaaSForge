from __future__ import annotations

from datetime import UTC, datetime
import re
from typing import Any

from .contracts import validate_operation_envelope
from .security import operation_digest, sha256_json
from .security import RuntimeFailure
from .session import ReferenceSandboxRuntime
from .session_instance import health, runtime_affinity
from .state import RuntimeStateStore, now_iso


def handle_operation(
        envelope: dict[str, Any],
        carrier_directory: str | object,
        *,
        trusted_physical_session_binding: str | None = None,
) -> dict[str, Any]:
    if envelope.get("operation") == "HEALTH":
        return _health(envelope)
    if envelope.get("operation") == "RECEIPT_READ":
        return _read_receipt(envelope, carrier_directory, trusted_physical_session_binding)
    store = RuntimeStateStore(carrier_directory)
    errors = validate_operation_envelope(envelope)
    if errors:
        return _failed(
            envelope,
            RuntimeFailure("SANDBOX_CONTRACT_INVALID", "; ".join(errors)[:512], "PERMANENT"),
        )
    try:
        workspace_binding, _physical_session_binding = runtime_affinity(
            envelope,
            trusted_physical_session_binding,
        )
        if workspace_binding is not None:
            store.bind_workspace(workspace_binding)
    except RuntimeFailure as exc:
        return _failed(envelope, exc)
    with store.operation_lock() as lock:
        return _handle_locked(envelope, store, lock, trusted_physical_session_binding)


def managed_result(
        invocation: dict[str, Any],
        command: dict[str, Any],
        output: dict[str, Any],
) -> dict[str, Any]:
    receipt = output.get("receipt")
    runtime_request_id = receipt.get("providerRequestId") if isinstance(receipt, dict) else None
    return {
        "schemaVersion": "v1",
        "functionCode": _text(invocation.get("functionCode"), "sandbox.runtime-operation"),
        "invocationCode": _text(
            invocation.get("invocationCode"),
            _text(command.get("operationId"), "sandbox-runtime"),
        ),
        "executionStatus": "COMPLETED",
        "runtimeRequestId": runtime_request_id if isinstance(runtime_request_id, str) else None,
        "output": output,
        "error": None,
    }


def _text(value: object, fallback: str) -> str:
    return value if isinstance(value, str) and value.strip() else fallback


def _read_receipt(query, carrier_directory, trusted_physical_session_binding):
    original = query.get("original")
    if set(query) != {"operation", "original"} or not isinstance(original, dict) or validate_operation_envelope(original):
        return _failed(original if isinstance(original, dict) else {}, RuntimeFailure(
            "SANDBOX_RECEIPT_QUERY_INVALID", "sandbox receipt query is invalid", "ACCEPTANCE_UNKNOWN"))
    unknown = _failed(original, RuntimeFailure(
        "SANDBOX_RECEIPT_UNCONFIRMED", "the original operation receipt is unavailable", "ACCEPTANCE_UNKNOWN"))
    store = RuntimeStateStore(carrier_directory)
    runtime = ReferenceSandboxRuntime(store, trusted_physical_session_binding)
    with store.operation_lock():
        try:
            if datetime.fromisoformat(original["deadline"].replace("Z", "+00:00")) <= datetime.now(UTC):
                return unknown
            session = runtime._require_session(original)
            runtime._check_fence(session, original)
            existing = store.receipt(_receipt_key(original))
            if existing is None or existing["request_digest"] != operation_digest(original):
                return unknown
            response = existing["response"]
            if (response.get("operationId"), response.get("requestId")) != (original["operationId"], original["requestId"]):
                return unknown
            return response if response.get("status") == "SUCCEEDED" else unknown
        except RuntimeFailure:
            return unknown


def _receipt_key(envelope):
    return sha256_json([envelope[key] for key in (
        "tenantId", "sourceAppId", "sandboxId", "providerScopeTag", "idempotencyKey")])


def _health(envelope: dict[str, Any]) -> dict[str, Any]:
    decimal_ids = (envelope.get("tenantId"), envelope.get("sourceAppId"))
    digest = envelope.get("routeBindingDigest")
    scope_tag = envelope.get("providerScopeTag")
    valid = (
        envelope.get("schemaVersion") == "sandbox-function-v1"
        and all(isinstance(value, str) and value.isdecimal() and int(value) > 0 for value in decimal_ids)
        and isinstance(digest, str)
        and re.fullmatch(r"sha256:[0-9a-f]{64}", digest) is not None
        and isinstance(scope_tag, str)
        and bool(scope_tag.strip())
    )
    if not valid:
        return {"ok": False, "protocolVersion": "sandbox-function-v1"}
    try:
        return health()
    except RuntimeFailure:
        return {"ok": False, "protocolVersion": "sandbox-function-v1"}


def _handle_locked(
        envelope: dict[str, Any],
        store: RuntimeStateStore,
        lock,
        trusted_physical_session_binding: str | None,
) -> dict[str, Any]:
    runtime = ReferenceSandboxRuntime(store, trusted_physical_session_binding)
    try:
        runtime.validate_access(envelope)
    except RuntimeFailure as exc:
        return _failed(envelope, exc)
    receipt_key = _receipt_key(envelope)
    # Bind the actual semantic input as well as the upstream canonical digest.
    request_digest = operation_digest(envelope)
    existing = store.receipt(receipt_key)
    if existing is not None:
        if existing["request_digest"] == request_digest:
            if existing['response'].get('status') == 'UNKNOWN':
                try:
                    payload = runtime.recover(envelope)
                    if payload is not None:
                        response = _succeeded(envelope, payload)
                        store.complete_receipt(receipt_key, response)
                        return response
                except RuntimeFailure:
                    pass
            return existing["response"]
        return _failed(
            envelope,
            RuntimeFailure("SANDBOX_IDEMPOTENCY_CONFLICT", "sandbox idempotency key was reused with a different digest", "PERMANENT"),
        )
    pending = _failed(envelope, RuntimeFailure('SANDBOX_OPERATION_ACCEPTANCE_UNKNOWN', 'operation was claimed; reconcile before retrying its side effect', 'ACCEPTANCE_UNKNOWN'))
    store.save_receipt(receipt_key, request_digest, pending)
    try:
        if envelope['operation'] == 'PROCESS_WAIT':
            # Waiting must not prevent another ingress from providing stdin or killing work.
            with store.release_while_waiting(lock):
                payload = runtime.handle(envelope)
            runtime.validate_access(envelope)
        else:
            payload = runtime.handle(envelope)
        response = _succeeded(envelope, payload)
        store.complete_receipt(receipt_key, response)
        return response
    except RuntimeFailure as exc:
        response = _failed(envelope, exc)
        if exc.category != "LEASE_LOST":
            store.complete_receipt(receipt_key, response)
        return response
    except (ValueError, TypeError, KeyError, OSError, OverflowError):
        response = _failed(envelope, RuntimeFailure('SANDBOX_REQUEST_INVALID', 'sandbox request or resource is invalid'))
        store.complete_receipt(receipt_key, response)
        return response


def _succeeded(envelope, payload):
    session_update = payload.pop('sessionUpdate', None) if isinstance(payload, dict) else None
    response = {'schemaVersion': 'sandbox-function-v1', 'operationId': str(envelope['operationId']), 'requestId': str(envelope['requestId']), 'status': 'SUCCEEDED', 'receipt': {'providerRequestId': f"runtime-{envelope['operationId']}", 'acceptedAt': now_iso()}, 'result': payload}
    if session_update is not None:
        response['sessionUpdate'] = session_update
        response['sessionUpdateDigest'] = session_update.get('digest')
    return response


def _failed(envelope: dict[str, Any], exc: RuntimeFailure) -> dict[str, Any]:
    return {
        "schemaVersion": "sandbox-function-v1",
        "operationId": str(envelope.get("operationId", "1")),
        "requestId": str(envelope.get("requestId", "sandbox-request-error")),
        "status": "UNKNOWN" if exc.category == "ACCEPTANCE_UNKNOWN" else "FAILED",
        "error": exc.error(),
    }
