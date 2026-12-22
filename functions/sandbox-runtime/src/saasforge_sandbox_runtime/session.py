from __future__ import annotations

import base64
import json
from datetime import UTC, datetime, timedelta
from typing import Any

from . import filesystem, ports, processes, snapshots, watchers
from .security import RuntimeFailure, b64encode, canonical_json_bytes, operation_digest, public_session_descriptor, sha256_bytes
from .state import RuntimeStateStore, now_iso
from .usage import usage_read
from .durations import duration_seconds
from .session_instance import (
    allocate_runtime_identity,
    backend,
    health,
    prepare_workspace,
    runtime_affinity,
    session_runtime_identity,
)


class ReferenceSandboxRuntime:
    def __init__(self, store: RuntimeStateStore, trusted_physical_session_binding: str | None = None) -> None:
        self.store = store
        self.trusted_physical_session_binding = trusted_physical_session_binding

    def recover(self, envelope):
        """Confirm claimed operations from durable instance evidence without replaying writes."""
        session = self._require_session(envelope)
        operation = envelope['operation']
        payload = envelope.get('payload') or {}
        process_id = str(envelope.get('processId') or payload.get('logicalProcessId') or payload.get('processId') or '')
        if operation == 'SANDBOX_CREATE':
            config = json.loads(session['execution_json'])
            if config.get('creationDigest') != operation_digest(envelope):
                return None
            return self._instance_view(session, include_session_update=True)
        if operation == 'PROCESS_START':
            process = self.store.process(session['sandbox_id'], process_id)
            if (
                    process is not None
                    and process.get('start_operation_id') == str(envelope['operationId'])
                    and process.get('start_request_digest') == operation_digest(envelope)
            ):
                return processes.inspect_process(self.store, session, process_id)
            return None
        if operation == 'SNAPSHOT_RESTORE':
            if json.loads(session.get('resource_attempt_json') or 'null') == _restore_attempt(envelope):
                return self._instance_view(session)
            return None
        if operation in {'SANDBOX_PAUSE', 'SANDBOX_RESUME'}:
            expected = 'PAUSED' if operation == 'SANDBOX_PAUSE' else 'RUNNING'
            if session['status'] == expected:
                return self._instance_view(session)
            return None
        if operation == 'SANDBOX_KILL':
            if session['status'] == 'KILLED':
                return self._instance_view(session, include_session_update=True)
            return None
        if operation == 'SANDBOX_RENEW':
            stage = payload.get('sessionReplacementStage')
            if stage == 'PREPARE':
                config = json.loads(session['execution_json'])
                pending = config.get('pendingSessionReplacement') or {}
                if session['status'] == 'ROTATING' and pending == _replacement_plan(payload):
                    return self._instance_view(session)
                return None
            if stage == 'ACTIVATE':
                if json.loads(session.get('resource_attempt_json') or 'null') == _replacement_attempt(envelope):
                    return self._instance_view(session, include_session_update=True)
                return None
            expected = payload.get('expiresAt')
            if expected and session['expires_at'] == expected:
                return self._instance_view(session)
            return None
        if operation in {'SANDBOX_INSPECT', 'SANDBOX_CONNECT'}:
            return self._instance_view(session)
        if operation in {'PROCESS_INSPECT', 'PROCESS_WAIT'}:
            return processes.inspect_process(self.store, session, process_id)
        if operation == 'PROCESS_ATTACH':
            return processes.attach_process(self.store, session, payload, process_id)
        if operation == 'PROCESS_LIST':
            return processes.list_processes(self.store, session, payload)
        return None

    def validate_access(self, envelope: dict[str, Any]) -> None:
        if datetime.fromisoformat(str(envelope['deadline']).replace('Z', '+00:00')) <= datetime.now(UTC):
            raise RuntimeFailure('SANDBOX_DEADLINE_EXPIRED', 'sandbox operation deadline has expired')
        session = self.store.session(str(envelope['sandboxId']))
        if session is None:
            return
        session = self._require_session(envelope)
        self._check_fence(session, envelope)
        session['fence'] = int(envelope['fencingToken'])
        self.store.save_session(session)
        if session['status'] in {'RUNNING', 'PAUSED', 'ROTATING'} and datetime.fromisoformat(session['expires_at'].replace('Z', '+00:00')) <= datetime.now(UTC):
            self._expire(session)
        operation = envelope['operation']
        allowed = {'SANDBOX_INSPECT', 'SANDBOX_LIST', 'SANDBOX_KILL', 'PROCESS_INSPECT', 'PROCESS_LIST', 'PROCESS_ATTACH'}
        if session['status'] == 'PAUSED':
            allowed |= {'SANDBOX_RESUME', 'SANDBOX_RENEW', 'SANDBOX_PAUSE'}
        if session['status'] == 'ROTATING':
            allowed.add('SANDBOX_RENEW')
        if session['status'] != 'RUNNING' and operation not in allowed:
            raise RuntimeFailure('SANDBOX_STATE_CONFLICT', 'sandbox is not running')

    def handle(self, envelope: dict[str, Any]) -> dict[str, Any]:
        operation = str(envelope["operation"])
        if operation == "SANDBOX_CREATE":
            return self._create(envelope)
        session = self._require_session(envelope)
        self._check_fence(session, envelope)
        payload = dict(envelope.get("payload") or {})
        process_id = str(envelope.get("processId") or payload.get("logicalProcessId") or payload.get("processId") or "")
        snapshot_id = str(envelope.get("snapshotId") or payload.get("snapshotId") or envelope.get("operationId"))
        if operation == 'PROCESS_START':
            payload = payload | {
                '_operationId': str(envelope['operationId']),
                '_requestDigest': operation_digest(envelope),
            }
        match operation:
            case "SANDBOX_INSPECT" | "SANDBOX_CONNECT":
                return self._instance_view(session)
            case "SANDBOX_RENEW":
                return self._renew(session, payload, envelope)
            case "SANDBOX_PAUSE":
                processes.pause_all_processes(self.store, session)
                return self._set_status(session, "PAUSED")
            case "SANDBOX_RESUME":
                processes.resume_all_processes(self.store, session)
                return self._set_status(session, "RUNNING")
            case "SANDBOX_KILL":
                self._terminate(session)
                return self._set_status(session, "KILLED", clear_session=True)
            case "SANDBOX_LIST":
                return self._list(payload, session)
            case "PROCESS_START":
                return processes.start_process(self.store, session, payload, self._require_process_id(process_id))
            case "PROCESS_LIST":
                return processes.list_processes(self.store, session, payload)
            case "PROCESS_INSPECT":
                return processes.inspect_process(self.store, session, self._require_process_id(process_id))
            case "PROCESS_ATTACH":
                return processes.attach_process(self.store, session, payload, self._require_process_id(process_id))
            case "PROCESS_INPUT":
                return processes.input_process(self.store, session, payload, self._require_process_id(process_id))
            case "PROCESS_CLOSE_INPUT":
                return processes.close_input(self.store, session, self._require_process_id(process_id))
            case "PROCESS_SIGNAL":
                return processes.signal_process(self.store, session, payload, self._require_process_id(process_id))
            case "PROCESS_RESIZE":
                return processes.resize_process(self.store, session, payload, self._require_process_id(process_id))
            case "PROCESS_WAIT":
                return processes.wait_process(self.store, session, payload, self._require_process_id(process_id))
            case "PROCESS_KILL":
                return processes.kill_process(self.store, session, self._require_process_id(process_id))
            case "FILE_STAT":
                return filesystem.file_stat(self.store, session, payload)
            case "FILE_READ":
                return filesystem.file_read(self.store, session, payload)
            case "FILE_WRITE":
                return filesystem.file_write(self.store, session, payload)
            case "FILE_LIST":
                return filesystem.file_list(self.store, session, payload)
            case "FILE_MKDIR":
                return filesystem.file_mkdir(self.store, session, payload)
            case "FILE_MOVE":
                return filesystem.file_move(self.store, session, payload)
            case "FILE_REMOVE":
                return filesystem.file_remove(self.store, session, payload)
            case "FILE_WATCH":
                return filesystem.file_watch(self.store, session, payload)
            case "PORT_EXPOSE":
                return ports.expose_port(self.store, session, payload)
            case "PORT_RESOLVE":
                return ports.resolve_port(self.store, session, payload)
            case "PORT_REQUEST":
                from .port_http import request_port
                return request_port(self.store, session, payload, str(envelope['deadline']))
            case "PORT_REVOKE":
                return ports.revoke_port(self.store, session, payload)
            case "SNAPSHOT_CREATE":
                return snapshots.create_snapshot(self.store, session, payload, snapshot_id)
            case "SNAPSHOT_RESTORE":
                restored = snapshots.restore_snapshot(self.store, session, payload)
                attempt = _restore_attempt(envelope)
                # Publish completion only after the file worker acknowledged the
                # entire restore. An interrupted restore must never be replayed.
                session['resource_attempt_json'] = json.dumps(attempt, sort_keys=True)
                self.store.save_session(session)
                return restored | {'resourceAttempt': attempt}
            case "USAGE_READ":
                return usage_read(self.store, session)
            case _:
                raise RuntimeFailure("SANDBOX_OPERATION_UNSUPPORTED", "sandbox operation is unsupported", "PERMANENT")

    def _create(self, envelope: dict[str, Any]) -> dict[str, Any]:
        existing = self.store.session(str(envelope["sandboxId"]))
        if existing is not None:
            return self._instance_view(existing, include_session_update=True)
        sandbox_id = str(envelope["sandboxId"])
        mode = backend()
        health()
        policy = (envelope.get('payload') or {}).get('executionPolicy', {})
        if not isinstance(policy, dict) or any(not isinstance(value, bool) for value in policy.values()) or set(policy) - {'networkAllowed', 'backgroundProcessAllowed'}:
            raise RuntimeFailure('SANDBOX_POLICY_INVALID', 'execution policy must contain boolean network and background flags')
        policy = {'networkAllowed': False, 'backgroundProcessAllowed': False} | policy
        workspace_binding, physical_session_binding = runtime_affinity(
            envelope,
            self.trusted_physical_session_binding,
        )
        if mode == 'session-instance' and physical_session_binding is not None:
            for current in self.store.sessions():
                current_config = json.loads(current.get('execution_json') or '{}')
                if (current['sandbox_id'] != sandbox_id
                        and current['status'] in {'RUNNING', 'PAUSED', 'ROTATING'}
                        and current_config.get('physicalSessionBinding') == physical_session_binding):
                    raise RuntimeFailure(
                        'SANDBOX_INSTANCE_OCCUPIED',
                        'physical session is already bound to another sandbox',
                        'PERMANENT',
                    )
        carrier_agent_id = f"carrier-{sandbox_id}"
        descriptor = public_session_descriptor(carrier_agent_id, 1)
        workspace_path = self.store.workspace_root / sandbox_id / "workspace"
        workspace_path.mkdir(parents=True, exist_ok=True)
        workspace_path.parent.chmod(0o711)
        runtime_uid, runtime_gid = allocate_runtime_identity(self.store, sandbox_id)
        prepare_workspace(workspace_path, runtime_uid, runtime_gid)
        now = now_iso()
        execution = {
            'backend': mode,
            'policy': policy,
            'creationDigest': operation_digest(envelope),
            'runtimeUid': runtime_uid,
            'runtimeGid': runtime_gid,
        }
        if workspace_binding is not None:
            execution['workspaceBinding'] = workspace_binding
        if physical_session_binding is not None:
            execution['physicalSessionBinding'] = physical_session_binding
        session = {
            "sandbox_id": sandbox_id,
            "tenant_id": str(envelope["tenantId"]),
            "source_app_id": str(envelope["sourceAppId"]),
            "provider_scope_tag": str(envelope["providerScopeTag"]),
            "reference": f"cf-session-{sandbox_id}",
            "status": "RUNNING",
            "fence": int(envelope["fencingToken"]),
            "profile_digest": str(envelope["profileDigest"]),
            "template_digest": str(envelope["templateDigest"]),
            "route_binding_digest": str(envelope["routeBindingDigest"]),
            "workspace_path": str(workspace_path),
            "carrier_agent_id": carrier_agent_id,
            "epoch": 1,
            "descriptor_json": json.dumps(descriptor, sort_keys=True),
            "resource_attempt_json": json.dumps(_resource_attempt(envelope), sort_keys=True) if _resource_attempt(envelope) else None,
            "expires_at": _expires_at(envelope),
            "created_at": now,
            "updated_at": now,
            'execution_json': json.dumps(execution, sort_keys=True),
        }
        self.store.save_session(session)
        from .reaper import ensure_reaper
        ensure_reaper(self.store, physical_session_binding)
        return self._instance_view(session, include_session_update=True)

    def _instance_view(self, session: dict[str, Any], include_session_update: bool = False) -> dict[str, Any]:
        result: dict[str, Any] = {
            "logicalSandboxId": str(session["sandbox_id"]),
            "reference": session["reference"],
            "providerSandboxId": session["reference"],
            "providerScopeTag": session["provider_scope_tag"],
            "status": session["status"],
            "expiresAt": session["expires_at"],
        }
        if session.get("resource_attempt_json"):
            result["resourceAttempt"] = json.loads(session["resource_attempt_json"])
        if include_session_update and session["status"] != "KILLED":
            descriptor_bytes = canonical_json_bytes(json.loads(session["descriptor_json"]))
            result["sessionUpdate"] = {
                "action": "REPLACE",
                "format": "sandbox-function-v1-session",
                "canonicalPayloadBase64": b64encode(descriptor_bytes),
                "digest": sha256_bytes(descriptor_bytes),
            }
        elif include_session_update:
            result["sessionUpdate"] = {"action": "CLEAR"}
        return result

    def _renew(
            self,
            session: dict[str, Any],
            payload: dict[str, Any],
            envelope: dict[str, Any],
    ) -> dict[str, Any]:
        stage = payload.get('sessionReplacementStage')
        if stage == 'PREPARE':
            return self._prepare_replacement(session, payload)
        if stage == 'ACTIVATE':
            return self._activate_replacement(session, payload, envelope)
        if stage is not None:
            raise RuntimeFailure(
                'SANDBOX_SESSION_REPLACEMENT_INVALID',
                'sandbox session replacement stage is invalid',
                'PERMANENT',
            )
        session["expires_at"] = str(payload.get("expiresAt") or _future_iso())
        expires = datetime.fromisoformat(session['expires_at'].replace('Z', '+00:00'))
        if expires <= datetime.now(UTC):
            raise RuntimeFailure('SANDBOX_DURATION_INVALID', 'renewed expiry must be in the future')
        session["updated_at"] = now_iso()
        self.store.save_session(session)
        return self._instance_view(session)

    def _prepare_replacement(
            self,
            session: dict[str, Any],
            payload: dict[str, Any],
    ) -> dict[str, Any]:
        plan = _replacement_plan(payload)
        if int(plan['generation']) != int(session['epoch']) + 1:
            raise RuntimeFailure(
                'SANDBOX_SESSION_REPLACEMENT_INVALID',
                'sandbox session replacement generation is invalid',
                'PERMANENT',
            )
        if session['status'] not in {'RUNNING', 'PAUSED'}:
            raise RuntimeFailure(
                'SANDBOX_STATE_CONFLICT',
                'sandbox session cannot begin physical replacement',
                'PERMANENT',
            )
        if plan['returnStatus'] != session['status']:
            raise RuntimeFailure(
                'SANDBOX_SESSION_REPLACEMENT_INVALID',
                'sandbox session replacement return status is invalid',
                'PERMANENT',
            )
        self._terminate(session)
        ports.close_all_ports(self.store, session)
        config = json.loads(session['execution_json'])
        current_binding = config.get('workspaceBinding')
        if current_binding is not None and plan['workspaceBinding'] != current_binding:
            raise RuntimeFailure(
                'SANDBOX_WORKSPACE_BINDING_MISMATCH',
                'session replacement workspace binding does not match the current sandbox',
                'LEASE_LOST',
            )
        config['pendingSessionReplacement'] = plan
        session['execution_json'] = json.dumps(config, sort_keys=True)
        session['status'] = 'ROTATING'
        session['updated_at'] = now_iso()
        self.store.save_session(session)
        return self._instance_view(session)

    def _activate_replacement(
            self,
            session: dict[str, Any],
            payload: dict[str, Any],
            envelope: dict[str, Any],
    ) -> dict[str, Any]:
        plan = _replacement_plan(payload)
        config = json.loads(session['execution_json'])
        if session['status'] != 'ROTATING' or config.get('pendingSessionReplacement') != plan:
            raise RuntimeFailure(
                'SANDBOX_SESSION_REPLACEMENT_INVALID',
                'sandbox session replacement was not prepared',
                'PERMANENT',
            )
        expires = datetime.fromisoformat(plan['expiresAt'].replace('Z', '+00:00'))
        if expires <= datetime.now(UTC):
            raise RuntimeFailure('SANDBOX_DURATION_INVALID', 'renewed expiry must be in the future')
        generation = int(plan['generation'])
        carrier_agent_id = f"carrier-{session['sandbox_id']}-g{generation}"
        session['carrier_agent_id'] = carrier_agent_id
        session['epoch'] = generation
        session['descriptor_json'] = json.dumps(
            public_session_descriptor(carrier_agent_id, generation),
            sort_keys=True,
        )
        session['resource_attempt_json'] = json.dumps(_replacement_attempt(envelope), sort_keys=True)
        session['expires_at'] = plan['expiresAt']
        session['status'] = plan['returnStatus']
        session['updated_at'] = now_iso()
        config.pop('pendingSessionReplacement', None)
        config['workspaceBinding'] = plan['workspaceBinding']
        _workspace_binding, physical_session_binding = runtime_affinity(
            envelope,
            self.trusted_physical_session_binding,
        )
        if physical_session_binding is not None:
            config['physicalSessionBinding'] = physical_session_binding
        config['physicalGeneration'] = generation
        session['execution_json'] = json.dumps(config, sort_keys=True)
        runtime_uid, runtime_gid = session_runtime_identity(session)
        prepare_workspace(
            self.store.workspace_root / session['sandbox_id'] / 'workspace',
            runtime_uid,
            runtime_gid,
        )
        self.store.save_session(session)
        from .reaper import ensure_reaper
        ensure_reaper(self.store, physical_session_binding)
        return self._instance_view(session, include_session_update=True)

    def _set_status(self, session: dict[str, Any], status: str, clear_session: bool = False) -> dict[str, Any]:
        if status == "PAUSED":
            ports.close_all_ports(self.store, session, status=None)
        elif status in {"KILLED", "EXPIRED"}:
            ports.close_all_ports(self.store, session, status=status)
        session["status"] = status
        session["updated_at"] = now_iso()
        self.store.save_session(session)
        if status == "RUNNING":
            ports.resume_all_ports(self.store, session)
        return self._instance_view(session, include_session_update=clear_session)

    def _list(self, payload: dict[str, Any], requester: dict[str, Any]) -> list[dict[str, Any]]:
        selectors = payload.get("selectors", [])
        if not isinstance(selectors, list):
            raise RuntimeFailure("SANDBOX_LIST_INVALID", "sandbox list selectors are invalid", "PERMANENT")
        views = []
        for selector in selectors[:int(payload.get("limit", len(selectors) or 1))]:
            sandbox_id = str(selector.get("logicalSandboxId", ""))
            session = self.store.session(sandbox_id)
            if session is None:
                continue
            if session['tenant_id'] != requester['tenant_id'] or session['source_app_id'] != requester['source_app_id']:
                continue
            if selector.get("providerScopeTag") != session["provider_scope_tag"]:
                continue
            expected = selector.get("expectedReference") or selector.get("providerInstanceReference")
            if isinstance(expected, dict):
                expected_value = expected.get("value")
            else:
                expected_value = expected
            if expected_value and expected_value != session["reference"]:
                continue
            views.append(self._instance_view(session))
        return views

    def _require_session(self, envelope: dict[str, Any]) -> dict[str, Any]:
        session = self.store.session(str(envelope["sandboxId"]))
        if session is None:
            raise RuntimeFailure("SANDBOX_NOT_FOUND", "sandbox session does not exist", "ACCEPTANCE_UNKNOWN", False)
        if str(envelope["tenantId"]) != session["tenant_id"] or str(envelope["sourceAppId"]) != session["source_app_id"]:
            raise RuntimeFailure("SANDBOX_LEASE_LOST", "sandbox scope does not match the session", "LEASE_LOST")
        if str(envelope["providerScopeTag"]) != session["provider_scope_tag"]:
            raise RuntimeFailure("SANDBOX_LEASE_LOST", "sandbox provider scope tag does not match the session", "LEASE_LOST")
        if str(envelope['routeBindingDigest']) != session['route_binding_digest']:
            raise RuntimeFailure('SANDBOX_LEASE_LOST', 'sandbox binding does not match the session', 'LEASE_LOST')
        workspace_binding, physical_session_binding = runtime_affinity(
            envelope,
            self.trusted_physical_session_binding,
        )
        config = json.loads(session['execution_json'])
        persisted_workspace = config.get('workspaceBinding')
        if persisted_workspace is not None and workspace_binding is not None and workspace_binding != persisted_workspace:
            raise RuntimeFailure(
                'SANDBOX_WORKSPACE_BINDING_MISMATCH',
                'runtime workspace binding does not match the sandbox',
                'LEASE_LOST',
            )
        persisted_physical = config.get('physicalSessionBinding')
        payload = envelope.get('payload') or {}
        activating = (
                envelope.get('operation') == 'SANDBOX_RENEW'
                and isinstance(payload, dict)
                and payload.get('sessionReplacementStage') == 'ACTIVATE'
        )
        if (persisted_physical is not None
                and physical_session_binding is not None
                and physical_session_binding != persisted_physical
                and not activating):
            raise RuntimeFailure(
                'SANDBOX_PHYSICAL_SESSION_MISMATCH',
                'runtime request reached a different physical session',
                'LEASE_LOST',
            )
        return session

    @staticmethod
    def _check_fence(session: dict[str, Any], envelope: dict[str, Any]) -> None:
        if int(envelope["fencingToken"]) < int(session["fence"]):
            raise RuntimeFailure("SANDBOX_LEASE_LOST", "sandbox fencing token is stale", "LEASE_LOST")

    def _terminate(self, session):
        processes.kill_all_processes(self.store, session)
        watchers.close_all(self.store, session)

    def reap_expired(self, physical_session_binding: str | None = None):
        for session in self.store.sessions():
            config = json.loads(session.get('execution_json') or '{}')
            if (physical_session_binding is not None
                    and config.get('physicalSessionBinding') != physical_session_binding):
                continue
            if session['status'] in {'RUNNING', 'PAUSED', 'ROTATING'} and datetime.fromisoformat(session['expires_at'].replace('Z', '+00:00')) <= datetime.now(UTC):
                self._expire(session)

    def _expire(self, session):
        self._terminate(session)
        self._set_status(session, 'EXPIRED')

    @staticmethod
    def _require_process_id(process_id: str) -> str:
        if not process_id:
            raise RuntimeFailure("SANDBOX_PROCESS_REQUEST_INVALID", "sandbox process id is required", "PERMANENT")
        return process_id


def _restore_attempt(envelope: dict[str, Any]) -> dict[str, Any]:
    return {
        'kind': 'SNAPSHOT_REPLACEMENT',
        'operationId': str(envelope['operationId']),
        'operationType': 'SNAPSHOT_RESTORE',
        'canonicalRequestDigest': str(envelope['canonicalRequestDigest']),
    }


def _resource_attempt(envelope: dict[str, Any]) -> dict[str, Any] | None:
    if "providerResourceAttemptTag" not in envelope:
        return None
    kind = 'SESSION_REPLACEMENT' if str(envelope['providerResourceAttemptTag']).startswith(
        'session_replacement-'
    ) else 'INITIAL_CREATE'
    return {
        "kind": kind,
        "operationId": str(envelope["operationId"]),
        "operationType": str(envelope["operation"]),
        "canonicalRequestDigest": str(envelope["canonicalRequestDigest"]),
    }


def _replacement_attempt(envelope: dict[str, Any]) -> dict[str, Any]:
    attempt = _resource_attempt(envelope)
    if attempt is None or attempt['kind'] != 'SESSION_REPLACEMENT':
        raise RuntimeFailure(
            'SANDBOX_SESSION_REPLACEMENT_INVALID',
            'sandbox session replacement attempt is missing',
            'PERMANENT',
        )
    return attempt


def _replacement_plan(payload: dict[str, Any]) -> dict[str, Any]:
    generation = payload.get('generation')
    workspace_binding = payload.get('workspaceBinding')
    expires_at = payload.get('expiresAt')
    return_status = payload.get('returnStatus')
    if (
            not isinstance(generation, int)
            or isinstance(generation, bool)
            or generation <= 1
            or not isinstance(workspace_binding, str)
            or not workspace_binding.strip()
            or workspace_binding != workspace_binding.strip()
            or not isinstance(expires_at, str)
            or return_status not in {'RUNNING', 'PAUSED'}
    ):
        raise RuntimeFailure(
            'SANDBOX_SESSION_REPLACEMENT_INVALID',
            'sandbox session replacement payload is invalid',
            'PERMANENT',
        )
    try:
        datetime.fromisoformat(expires_at.replace('Z', '+00:00'))
    except ValueError as exc:
        raise RuntimeFailure(
            'SANDBOX_SESSION_REPLACEMENT_INVALID',
            'sandbox session replacement expiry is invalid',
            'PERMANENT',
        ) from exc
    return {
        'generation': generation,
        'workspaceBinding': workspace_binding,
        'expiresAt': expires_at,
        'returnStatus': return_status,
    }


def _expires_at(envelope: dict[str, Any]) -> str:
    payload = envelope.get('payload') or {}
    ttl_seconds = duration_seconds(payload.get('ttlSeconds', payload.get('ttl', 3600)))
    return (datetime.now(UTC) + timedelta(seconds=ttl_seconds)).isoformat().replace("+00:00", "Z")


def _future_iso() -> str:
    return (datetime.now(UTC) + timedelta(hours=1)).replace(microsecond=0).isoformat().replace("+00:00", "Z")
