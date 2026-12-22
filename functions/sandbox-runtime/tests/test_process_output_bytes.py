import base64
import itertools
import sys
import threading
import time

import pytest

from saasforge_sandbox_runtime.api import handle_operation
from saasforge_sandbox_runtime.state import RuntimeStateStore
from test_runtime_operations import envelope

ATTACH_IDS = itertools.count(9300)


def _start(tmp_path, code="pass", limits=None):
    assert handle_operation(envelope('SANDBOX_CREATE'), tmp_path)['status'] == 'SUCCEEDED'
    result = handle_operation(envelope('PROCESS_START', operation_id='9200', process_id='8200', payload={
        'executable': sys.executable, 'args': ['-c', code], 'limits': limits or {},
    }), tmp_path)
    assert result['status'] == 'SUCCEEDED', result


def _wait(tmp_path):
    return handle_operation(envelope('PROCESS_WAIT', operation_id='9201', process_id='8200',
                                     payload={'timeoutSeconds': 3}), tmp_path)


def _attach(tmp_path, **payload):
    return handle_operation(envelope('PROCESS_ATTACH', operation_id=str(next(ATTACH_IDS)), process_id='8200', payload=payload), tmp_path)


def test_byte_cursor_preserves_non_utf8_and_splits_utf8_without_loss(tmp_path):
    stdout = b'\xff\x00' + '中文'.encode() + b'abcdef'
    stderr = b'\x80stderr'
    _start(tmp_path, f'import os;os.write(1,{stdout!r});os.write(2,{stderr!r})')
    _wait(tmp_path)
    cursor = '0:0'
    actual = [b'', b'']
    for _ in range(30):
        response = _attach(tmp_path, cursor=cursor, maxBytes=3)
        assert response['status'] == 'SUCCEEDED', response
        result = response['result']
        assert 'stdoutBase64' in result, result
        parts = [base64.b64decode(result['stdoutBase64']), base64.b64decode(result['stderrBase64'])]
        assert sum(map(len, parts)) <= 3
        actual = [previous + part for previous, part in zip(actual, parts)]
        assert result['nextCursor'] == f'{len(actual[0])}:{len(actual[1])}'
        assert result['truncated'] is False
        if result['eof']:
            break
        assert cursor != result['nextCursor']
        cursor = result['nextCursor']
    else:
        pytest.fail('output never reached EOF')
    assert actual == [stdout, stderr]


@pytest.mark.parametrize('payload', [
    {'cursor': '-1:0'}, {'cursor': '1'}, {'cursor': '0:0:0'}, {'cursor': ' 0:0'},
    {'cursor': '99:0'}, {'maxBytes': 0}, {'maxBytes': 65537}, {'maxBytes': True},
])
def test_output_rejects_invalid_cursor_or_byte_budget(tmp_path, payload):
    _start(tmp_path)
    _wait(tmp_path)
    assert _attach(tmp_path, **payload)['status'] == 'FAILED'


def test_output_does_not_claim_eof_until_spool_reader_finishes(tmp_path, monkeypatch):
    entered = threading.Event()
    released = threading.Event()
    original = RuntimeStateStore.append_stream

    def delayed_append(store, *args):
        entered.set()
        released.wait(5)
        return original(store, *args)

    monkeypatch.setattr(RuntimeStateStore, 'append_stream', delayed_append)
    _start(tmp_path, "print('pending')")
    assert entered.wait(3)
    try:
        assert _wait(tmp_path)['result']['status'] == 'EXITED'
        result = _attach(tmp_path, cursor='0:0')['result']
        assert result.get('eof') is False, result
    finally:
        released.set()
    deadline = time.monotonic() + 3
    while time.monotonic() < deadline:
        result = _attach(tmp_path, cursor='0:0')['result']
        if result.get('eof') is True:
            break
        time.sleep(.02)
    assert result['eof'] is True, result
    assert base64.b64decode(result['stdoutBase64']) == b'pending\n'


def test_missing_spool_is_a_gap_not_successful_eof(tmp_path):
    _start(tmp_path, "print('lost')")
    _wait(tmp_path)
    store = RuntimeStateStore(tmp_path)
    (store.spool_root / '7001/8200/stdout.log').unlink()
    result = _attach(tmp_path, cursor='0:0')['result']
    assert result['gap'] is True, result
    assert result['attached'] is False
    assert result.get('eof') is False


def test_permanent_output_limit_is_reported_as_truncated(tmp_path):
    _start(tmp_path, "import os;os.write(1,b'x'*8192)", {'outputBytes': 4096})
    _wait(tmp_path)
    result = _attach(tmp_path, cursor='0:0')['result']
    assert result.get('truncated') is True, result
    assert len(base64.b64decode(result['stdoutBase64'])) == 4096
