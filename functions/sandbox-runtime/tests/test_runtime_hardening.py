import copy
from concurrent.futures import ThreadPoolExecutor
from datetime import UTC, datetime, timedelta
import hashlib
import json
import os
import pathlib
import subprocess
import sys
import time
import urllib.error
import urllib.request

import pytest

from saasforge_sandbox_runtime.api import handle_operation
from runtime_http_server import runtime_server
from test_runtime_operations import envelope


@pytest.mark.parametrize('operation', ['PROCESS_INPUT', 'PROCESS_CLOSE_INPUT'])
def test_lost_process_ownership_never_authorizes_automatic_replay(tmp_path, operation):
    assert handle_operation(envelope('SANDBOX_CREATE'), tmp_path)['status'] == 'SUCCEEDED'
    result = handle_operation(envelope(operation, operation_id='9881', process_id='8100',
                                      payload={'bytesBase64': 'eA=='}), tmp_path)
    assert result['status'] == 'UNKNOWN', result
    assert result['error']['retryableBeforeAccept'] is False


@pytest.mark.parametrize('cpu', [.25, 4])
def test_process_cpu_count_is_preserved_for_kernel_enforcement(cpu):
    from saasforge_sandbox_runtime.processes import _process_limits

    assert getattr(_process_limits({'limits': {'cpuCount': cpu}}), 'cpu_count', None) == cpu


@pytest.mark.parametrize('cpu', [float('nan'), float('inf'), '-Infinity', True, 0, -1])
def test_nonfinite_or_invalid_cpu_limit_is_rejected(cpu):
    from saasforge_sandbox_runtime.processes import _process_limits
    from saasforge_sandbox_runtime.security import RuntimeFailure

    with pytest.raises(RuntimeFailure) as error:
        _process_limits({'limits': {'cpuCount': cpu}})
    assert error.value.code == 'SANDBOX_LIMIT_INVALID'


def test_new_fence_rejects_old_fence_even_for_cached_receipt(tmp_path):
    created = envelope('SANDBOX_CREATE')
    assert handle_operation(created, tmp_path)['status'] == 'SUCCEEDED'
    assert handle_operation(envelope('SANDBOX_INSPECT', operation_id='9002', fence='8'), tmp_path)['status'] == 'SUCCEEDED'
    result = handle_operation(created, tmp_path)
    assert result['error']['code'] == 'SANDBOX_LEASE_LOST'


@pytest.mark.parametrize('field', ['tenantId', 'sourceAppId', 'providerScopeTag', 'routeBindingDigest'])
def test_duplicate_create_cannot_read_other_scope(tmp_path, field):
    created = envelope('SANDBOX_CREATE')
    assert handle_operation(created, tmp_path)['status'] == 'SUCCEEDED'
    changed = copy.deepcopy(created)
    changed[field] = '99' if field.endswith('Id') else ('sha256:' + 'f' * 64 if field.endswith('Digest') else 'other-scope')
    result = handle_operation(changed, tmp_path)
    assert result['status'] == 'FAILED'
    assert result['error']['category'] == 'LEASE_LOST'


@pytest.mark.parametrize('status_operation', ['SANDBOX_PAUSE', 'SANDBOX_KILL'])
def test_inactive_session_cannot_start_work(tmp_path, status_operation):
    handle_operation(envelope('SANDBOX_CREATE'), tmp_path)
    handle_operation(envelope(status_operation, operation_id='9002'), tmp_path)
    result = handle_operation(envelope('PROCESS_START', operation_id='9003', process_id='8100', payload={'executable': 'true'}), tmp_path)
    assert result['error']['code'] == 'SANDBOX_STATE_CONFLICT'


def test_pause_and_resume_stop_and_continue_the_real_process_group(tmp_path):
    handle_operation(envelope('SANDBOX_CREATE'), tmp_path)
    script = "import pathlib,time; p=pathlib.Path('ticks'); [(p.write_text(str(i)),time.sleep(.05)) for i in range(100)]"
    started = handle_operation(envelope(
        'PROCESS_START',
        operation_id='9002',
        process_id='8100',
        payload={'executable': sys.executable, 'args': ['-c', script], 'limits': {'timeoutSeconds': 10}},
    ), tmp_path)
    assert started['status'] == 'SUCCEEDED'
    ticks = tmp_path / 'workspaces/7001/workspace/ticks'
    deadline = time.monotonic() + 3
    while not ticks.exists() and time.monotonic() < deadline:
        time.sleep(.02)
    assert ticks.exists()
    assert handle_operation(envelope('SANDBOX_PAUSE', operation_id='9003'), tmp_path)['status'] == 'SUCCEEDED'
    time.sleep(.05)
    paused_value = ticks.read_text()
    time.sleep(.2)
    assert ticks.read_text() == paused_value
    assert handle_operation(envelope('SANDBOX_RESUME', operation_id='9004'), tmp_path)['status'] == 'SUCCEEDED'
    deadline = time.monotonic() + 3
    while ticks.read_text() == paused_value and time.monotonic() < deadline:
        time.sleep(.02)
    assert ticks.read_text() != paused_value
    handle_operation(envelope('PROCESS_KILL', operation_id='9005', process_id='8100'), tmp_path)


def test_process_id_cannot_be_rebound_to_another_start_operation(tmp_path):
    handle_operation(envelope('SANDBOX_CREATE'), tmp_path)
    first = handle_operation(envelope(
        'PROCESS_START',
        operation_id='9010',
        process_id='8100',
        payload={'executable': sys.executable, 'args': ['-c', 'print(1)']},
    ), tmp_path)
    changed = handle_operation(envelope(
        'PROCESS_START',
        operation_id='9011',
        process_id='8100',
        payload={'executable': sys.executable, 'args': ['-c', 'print(2)']},
    ), tmp_path)
    assert first['status'] == 'SUCCEEDED'
    assert changed['status'] == 'FAILED'
    assert changed['error']['code'] == 'SANDBOX_PROCESS_ID_CONFLICT'


def test_expired_session_cannot_be_renewed(tmp_path):
    handle_operation(envelope('SANDBOX_CREATE'), tmp_path)
    from saasforge_sandbox_runtime.state import RuntimeStateStore
    store = RuntimeStateStore(tmp_path)
    session = store.session('7001')
    session['expires_at'] = (datetime.now(UTC) - timedelta(seconds=1)).isoformat()
    store.save_session(session)
    result = handle_operation(envelope('SANDBOX_RENEW', operation_id='9002'), tmp_path)
    assert result['error']['code'] == 'SANDBOX_STATE_CONFLICT'
    assert store.session('7001')['status'] == 'EXPIRED'


def test_instance_reaper_expires_session_without_another_request(tmp_path):
    from saasforge_sandbox_runtime.state import RuntimeStateStore

    created = handle_operation(envelope('SANDBOX_CREATE', payload={'ttlSeconds': 0.5}), tmp_path)
    started = handle_operation(envelope(
        'PROCESS_START',
        operation_id='9060',
        process_id='8160',
        payload={'executable': sys.executable, 'args': ['-c', 'import time; time.sleep(10)']},
    ), tmp_path)
    assert created['status'] == 'SUCCEEDED'
    assert started['status'] == 'SUCCEEDED'
    store = RuntimeStateStore(tmp_path)
    deadline = time.monotonic() + 3
    while store.session('7001')['status'] != 'EXPIRED' and time.monotonic() < deadline:
        time.sleep(.05)

    assert store.session('7001')['status'] == 'EXPIRED'
    assert store.process('7001', '8160')['status'] == 'EXITED'


def test_concurrent_duplicate_create_has_one_receipt(tmp_path):
    from saasforge_sandbox_runtime.state import RuntimeStateStore
    RuntimeStateStore(tmp_path)
    command = envelope('SANDBOX_CREATE')
    with ThreadPoolExecutor(max_workers=8) as pool:
        responses = list(pool.map(lambda _: handle_operation(command, tmp_path), range(16)))
    assert all(response == responses[0] for response in responses)
    assert responses[0]['status'] == 'SUCCEEDED'


def test_http_mutations_require_configured_bearer_before_reading_payload(tmp_path, monkeypatch):
    monkeypatch.setenv('SANDBOX_RUNTIME_TOKEN', 'test-control-token')
    with runtime_server(tmp_path) as url:
        for path in ['/operations', '/invoke', '/events']:
            request = urllib.request.Request(url + path, data=b'{}', method='POST')
            with pytest.raises(urllib.error.HTTPError) as error:
                urllib.request.urlopen(request)
            assert error.value.code == 401
        request = urllib.request.Request(url + '/operations', data=json.dumps(envelope('SANDBOX_CREATE')).encode(), headers={'Authorization': 'Bearer test-control-token'}, method='POST')
        with urllib.request.urlopen(request) as response:
            assert json.load(response)['status'] == 'SUCCEEDED'


def test_health_command_is_read_only_and_reports_actual_protocol(tmp_path):
    result = handle_operation(envelope('HEALTH'), tmp_path)
    assert result['protocolVersion'] == 'sandbox-function-v1'
    assert result['ok'] is True
    assert {'PORT_PROXY', 'TCP_RELAY'} <= set(result['capabilities'])
    assert not (tmp_path / 'runtime.sqlite3').exists()


def test_same_digest_cannot_hide_changed_payload(tmp_path):
    first = envelope('SANDBOX_CREATE', payload={'ttlSeconds': 600})
    assert handle_operation(first, tmp_path)['status'] == 'SUCCEEDED'
    changed = copy.deepcopy(first)
    changed['payload']['ttlSeconds'] = 800
    assert handle_operation(changed, tmp_path)['error']['code'] == 'SANDBOX_IDEMPOTENCY_CONFLICT'


def test_control_crash_after_side_effect_does_not_repeat_unreceipted_operation(tmp_path):
    handle_operation(envelope('SANDBOX_CREATE'), tmp_path)
    write = envelope('FILE_WRITE', operation_id='9800', payload={'path': 'once', 'bytesBase64': 'b25jZQ==', 'finalChunk': True})
    # Crash exactly after the real operation side effect but before returning its receipt.
    script = '''import json,os,sys
from saasforge_sandbox_runtime.api import handle_operation
from saasforge_sandbox_runtime.session import ReferenceSandboxRuntime
original=ReferenceSandboxRuntime.handle
def crash(self,envelope):
 original(self,envelope)
 os._exit(42)
ReferenceSandboxRuntime.handle=crash
handle_operation(json.load(sys.stdin),sys.argv[1])
'''
    environment = os.environ | {'PYTHONPATH': str(pathlib.Path(__file__).resolve().parents[1] / 'src')}
    result = subprocess.run([sys.executable, '-c', script, str(tmp_path)], input=json.dumps(write), text=True, env=environment)
    assert result.returncode == 42
    assert (tmp_path / 'workspaces/7001/workspace/once').read_text() == 'once'
    replay = handle_operation(write, tmp_path)
    assert replay['status'] == 'UNKNOWN'


def test_process_start_crash_recovers_from_bound_persisted_evidence(tmp_path):
    handle_operation(envelope('SANDBOX_CREATE'), tmp_path)
    start = envelope(
        'PROCESS_START',
        operation_id='9810',
        process_id='8110',
        payload={'executable': '/usr/bin/true'},
    )
    script = '''import json,os,sys
from saasforge_sandbox_runtime import api
def crash(*_args,**_kwargs):
 os._exit(42)
api._succeeded=crash
api.handle_operation(json.load(sys.stdin),sys.argv[1])
'''
    environment = os.environ | {'PYTHONPATH': str(pathlib.Path(__file__).resolve().parents[1] / 'src')}
    crashed = subprocess.run(
        [sys.executable, '-c', script, str(tmp_path)],
        input=json.dumps(start),
        text=True,
        env=environment,
    )
    assert crashed.returncode == 42

    recovered = handle_operation(start, tmp_path)

    assert recovered['status'] == 'SUCCEEDED'
    assert recovered['result']['providerProcessId'] == 'proc-8110'
    assert recovered['result']['status'] == 'UNKNOWN'


def test_host_credentials_are_not_inherited_even_in_trusted_local_mode(tmp_path, monkeypatch):
    monkeypatch.setenv('HOST_CONTROL_SECRET', 'control-only')
    handle_operation(envelope('SANDBOX_CREATE'), tmp_path)
    handle_operation(envelope('PROCESS_START', operation_id='9700', process_id='8100', payload={'executable': sys.executable, 'args': ['-c', "import os; print(os.environ.get('HOST_CONTROL_SECRET','absent'))"]}), tmp_path)
    handle_operation(envelope('PROCESS_WAIT', operation_id='9701', process_id='8100', payload={'timeoutSeconds': 5}), tmp_path)
    result = handle_operation(envelope('PROCESS_ATTACH', operation_id='9702', process_id='8100'), tmp_path)
    assert 'control-only' not in json.dumps(result)


def test_removed_docker_backend_is_rejected_without_fallback(tmp_path, monkeypatch):
    monkeypatch.setenv('SANDBOX_EXECUTION_BACKEND', 'docker')
    result = handle_operation(envelope('SANDBOX_CREATE'), tmp_path)
    assert result['status'] != 'SUCCEEDED'
    assert result['error']['code'] == 'SANDBOX_EXECUTION_CONFIGURATION_INVALID'
    from saasforge_sandbox_runtime.state import RuntimeStateStore
    assert RuntimeStateStore(tmp_path).session('7001') is None


def test_missing_bearer_configuration_denies_http_mutations(tmp_path, monkeypatch):
    monkeypatch.delenv('SANDBOX_RUNTIME_TOKEN')
    with runtime_server(tmp_path) as url:
        request = urllib.request.Request(url + '/operations', data=json.dumps(envelope('SANDBOX_CREATE')).encode(), headers={'Authorization': 'Bearer test-control-token'}, method='POST')
        with pytest.raises(urllib.error.HTTPError) as error:
            urllib.request.urlopen(request)
        assert error.value.code == 401


def test_file_read_rejects_symlink_substitution_during_final_open(tmp_path, monkeypatch):
    from saasforge_sandbox_runtime import filesystem

    handle_operation(envelope('SANDBOX_CREATE'), tmp_path)
    workspace = tmp_path / 'workspaces/7001/workspace'
    victim = workspace / 'victim.txt'
    outside = tmp_path / 'outside.txt'
    victim.write_text('inside')
    outside.write_text('outside-secret')
    real_open = filesystem.os.open
    substituted = False

    def racing_open(path, flags, mode=0o777, *, dir_fd=None):
        nonlocal substituted
        if path == 'victim.txt' and dir_fd is not None and not substituted:
            substituted = True
            victim.unlink()
            victim.symlink_to(outside)
        return real_open(path, flags, mode, dir_fd=dir_fd)

    monkeypatch.setattr(filesystem.os, 'open', racing_open)
    result = handle_operation(
        envelope('FILE_READ', operation_id='9900', payload={
            'path': 'victim.txt', 'offset': 0, 'maximumBytes': 64,
        }),
        tmp_path,
    )

    assert substituted is True
    assert result['status'] == 'FAILED'
    assert result['error']['code'] == 'SANDBOX_FILE_PATH_DENIED'
    assert 'outside-secret' not in json.dumps(result)


def test_file_write_rejects_symlink_substitution_during_final_open(tmp_path, monkeypatch):
    from saasforge_sandbox_runtime import filesystem

    handle_operation(envelope('SANDBOX_CREATE'), tmp_path)
    workspace = tmp_path / 'workspaces/7001/workspace'
    victim = workspace / 'victim.txt'
    outside = tmp_path / 'outside.txt'
    victim.write_text('inside')
    outside.write_text('outside')
    real_open = filesystem.os.open
    substituted = False

    def racing_open(path, flags, mode=0o777, *, dir_fd=None):
        nonlocal substituted
        if path == 'victim.txt' and dir_fd is not None and not substituted:
            substituted = True
            victim.unlink()
            victim.symlink_to(outside)
        return real_open(path, flags, mode, dir_fd=dir_fd)

    monkeypatch.setattr(filesystem.os, 'open', racing_open)
    result = handle_operation(
        envelope('FILE_WRITE', operation_id='9901', payload={
            'path': 'victim.txt',
            'bytesBase64': 'Y2hhbmdlZA==',
            'offset': 0,
            'finalChunk': True,
        }),
        tmp_path,
    )

    assert substituted is True
    assert result['status'] == 'FAILED'
    assert result['error']['code'] == 'SANDBOX_FILE_PATH_DENIED'
    assert outside.read_text() == 'outside'


def test_physical_session_affinity_rejects_wrong_routing_and_scopes_reaping(tmp_path, monkeypatch):
    from saasforge_sandbox_runtime.session import ReferenceSandboxRuntime
    from saasforge_sandbox_runtime.state import RuntimeStateStore

    monkeypatch.setenv('SANDBOX_WORKSPACE_BINDING', 'durable-workspace-v1')
    monkeypatch.setattr('saasforge_sandbox_runtime.reaper.ensure_reaper', lambda *_args: None)

    def bound(document, physical_session_id):
        copy = dict(document)
        copy['payload'] = {
            **dict(document.get('payload') or {}),
            'workspaceBinding': 'durable-workspace-v1',
            'physicalSessionBinding': 'sha256:' + hashlib.sha256(physical_session_id.encode()).hexdigest(),
        }
        return copy

    first = bound(envelope('SANDBOX_CREATE', operation_id='9950', sandbox_id='7001'), 'physical-one')
    second = bound(envelope('SANDBOX_CREATE', operation_id='9951', sandbox_id='7002'), 'physical-two')
    first_binding = 'sha256:' + hashlib.sha256(b'physical-one').hexdigest()
    second_binding = 'sha256:' + hashlib.sha256(b'physical-two').hexdigest()
    assert handle_operation(first, tmp_path, trusted_physical_session_binding=first_binding)['status'] == 'SUCCEEDED'
    assert handle_operation(second, tmp_path, trusted_physical_session_binding=second_binding)['status'] == 'SUCCEEDED'
    wrong_route = handle_operation(
        bound(envelope('SANDBOX_INSPECT', operation_id='9952', sandbox_id='7001'), 'physical-two'),
        tmp_path,
        trusted_physical_session_binding=second_binding,
    )
    store = RuntimeStateStore(tmp_path)
    for sandbox_id in ('7001', '7002'):
        session = store.session(sandbox_id)
        session['expires_at'] = (datetime.now(UTC) - timedelta(seconds=1)).isoformat()
        store.save_session(session)

    ReferenceSandboxRuntime(store).reap_expired(
        'sha256:' + hashlib.sha256(b'physical-one').hexdigest()
    )

    assert wrong_route['status'] == 'FAILED'
    assert wrong_route['error']['code'] == 'SANDBOX_PHYSICAL_SESSION_MISMATCH'
    assert store.session('7001')['status'] == 'EXPIRED'
    assert store.session('7002')['status'] == 'RUNNING'


def test_rotating_session_is_reaped_when_its_old_physical_lease_expires(tmp_path, monkeypatch):
    from saasforge_sandbox_runtime.session import ReferenceSandboxRuntime
    from saasforge_sandbox_runtime.state import RuntimeStateStore

    monkeypatch.setenv('SANDBOX_WORKSPACE_BINDING', 'durable-workspace-v1')
    monkeypatch.setattr('saasforge_sandbox_runtime.reaper.ensure_reaper', lambda *_args: None)
    physical = 'sha256:' + hashlib.sha256(b'physical-one').hexdigest()
    create = envelope('SANDBOX_CREATE', operation_id='9960', sandbox_id='7001', payload={
        'workspaceBinding': 'durable-workspace-v1',
        'physicalSessionBinding': physical,
    })
    assert handle_operation(create, tmp_path, trusted_physical_session_binding=physical)['status'] == 'SUCCEEDED'
    store = RuntimeStateStore(tmp_path)
    session = store.session('7001')
    session['status'] = 'ROTATING'
    session['expires_at'] = (datetime.now(UTC) - timedelta(seconds=1)).isoformat()
    store.save_session(session)

    ReferenceSandboxRuntime(store).reap_expired(physical)

    assert store.session('7001')['status'] == 'EXPIRED'


def test_receipt_read_never_creates_a_missing_operation_and_returns_only_exact_result(tmp_path):
    original = envelope('SANDBOX_CREATE')
    readback = {'operation': 'RECEIPT_READ', 'original': original}
    assert handle_operation(readback, tmp_path)['status'] == 'UNKNOWN'
    from saasforge_sandbox_runtime.state import RuntimeStateStore

    assert RuntimeStateStore(tmp_path).session('7001') is None
    result = handle_operation(original, tmp_path)
    assert result['status'] == 'SUCCEEDED'
    assert handle_operation(readback, tmp_path) == result
    changed = copy.deepcopy(readback)
    changed['original']['payload']['ttlSeconds'] = 500
    assert handle_operation(changed, tmp_path)['status'] == 'UNKNOWN'


def test_receipt_read_does_not_recover_a_pending_mutation_or_advance_fence(tmp_path, monkeypatch):
    from saasforge_sandbox_runtime.session import ReferenceSandboxRuntime
    from saasforge_sandbox_runtime.state import RuntimeStateStore

    assert handle_operation(envelope('SANDBOX_CREATE'), tmp_path)['status'] == 'SUCCEEDED'
    original = envelope('SANDBOX_PAUSE', operation_id='9990')

    def crash_after_effect(*args):
        raise RuntimeError('controlled carrier crash')

    with monkeypatch.context() as patch:
        patch.setattr(ReferenceSandboxRuntime, 'handle', crash_after_effect)
        with pytest.raises(RuntimeError):
            handle_operation(original, tmp_path)

    readback = copy.deepcopy(original)
    readback['fencingToken'] = '12'
    result = handle_operation({'operation': 'RECEIPT_READ', 'original': readback}, tmp_path)
    assert result['status'] == 'UNKNOWN'
    session = RuntimeStateStore(tmp_path).session('7001')
    assert session['status'] == 'RUNNING'
    assert session['fence'] == 7


@pytest.mark.parametrize('changed_field', [
    None, 'sourceAppId', 'tenantId', 'routeBindingDigest', 'canonicalRequestDigest', 'fencingToken', 'snapshot',
])
def test_snapshot_restore_receipt_read_preserves_original_effect_and_owner(tmp_path, monkeypatch, changed_field):
    from saasforge_sandbox_runtime.session import ReferenceSandboxRuntime
    from saasforge_sandbox_runtime.state import RuntimeStateStore
    from test_runtime_operations import write_file

    assert handle_operation(envelope('SANDBOX_CREATE'), tmp_path)['status'] == 'SUCCEEDED'
    write_file(tmp_path, 'before')
    snapshot = handle_operation(envelope('SNAPSHOT_CREATE', operation_id='9300', snapshot_id='8300',
                                        payload={'label': 'baseline'}), tmp_path)
    write_file(tmp_path, 'after', operation_id='9301')
    original = envelope('SNAPSHOT_RESTORE', operation_id='9302', snapshot_id='8300',
                        payload={'snapshot': snapshot['result']['providerSnapshotId'], 'replaceInstance': False})
    query = {'operation': 'RECEIPT_READ', 'original': original}
    assert handle_operation(query, tmp_path)['status'] == 'UNKNOWN'
    assert (tmp_path / 'workspaces/7001/workspace/state.txt').read_text() == 'after'
    restored = handle_operation(original, tmp_path)
    assert restored['status'] == 'SUCCEEDED'
    write_file(tmp_path, 'new-work', operation_id='9303')
    session_before = RuntimeStateStore(tmp_path).session('7001')
    query = copy.deepcopy(query)
    if changed_field == 'snapshot':
        query['original']['payload']['snapshot'] = 'different-snapshot'
    elif changed_field is not None:
        query['original'][changed_field] = ('sha256:' + 'f' * 64 if changed_field in {'routeBindingDigest', 'canonicalRequestDigest'}
                                             else '6' if changed_field == 'fencingToken' else '99')

    def no_operation_dispatch(*args):
        raise AssertionError('receipt lookup must not dispatch any runtime operation')

    monkeypatch.setattr(ReferenceSandboxRuntime, 'handle', no_operation_dispatch)
    result = handle_operation(query, tmp_path)
    assert result == restored if changed_field is None else result['status'] == 'UNKNOWN'
    assert (tmp_path / 'workspaces/7001/workspace/state.txt').read_text() == 'new-work'
    assert RuntimeStateStore(tmp_path).session('7001') == session_before
