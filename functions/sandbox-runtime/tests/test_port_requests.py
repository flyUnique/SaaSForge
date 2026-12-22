from __future__ import annotations

import base64
import threading
import time
from contextlib import contextmanager
from datetime import UTC, datetime, timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import pytest

from saasforge_sandbox_runtime.api import handle_operation
from test_runtime_operations import envelope


@contextmanager
def target():
    calls = []

    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            body = self.rfile.read(int(self.headers.get('Content-Length', '0')))
            calls.append((self.path, dict(self.headers), body))
            self.send_response(302 if self.path == '/redirect' else 200)
            self.send_header('Set-Cookie', 'provider-secret=hidden')
            self.send_header('Location', 'http://other.invalid/')
            self.send_header('Content-Type', 'application/octet-stream')
            self.end_headers()
            if self.path == '/slow':
                for _ in range(30):
                    try:
                        self.wfile.write(b'x')
                        self.wfile.flush()
                        time.sleep(.05)
                    except OSError:
                        break
            else:
                self.wfile.write(body)

        def log_message(self, *_args):
            pass

    server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
    worker = threading.Thread(target=server.serve_forever, daemon=True)
    worker.start()
    try:
        yield server.server_port, calls
    finally:
        server.shutdown()
        server.server_close()
        worker.join(timeout=2)


def lease(tmp_path, port):
    assert handle_operation(envelope('SANDBOX_CREATE'), tmp_path)['status'] == 'SUCCEEDED'
    result = handle_operation(envelope('PORT_EXPOSE', operation_id='9100', payload={
        'target': {'instance': 'cf-session-7001', 'port': port, 'protocol': 'http'},
        'policy': {'publicAccess': False, 'ttlSeconds': 300, 'allowedCidrs': []},
    }), tmp_path)
    return result['result']['leaseId']


def request(lease_id, **changes):
    return {'lease': lease_id, 'method': 'POST', 'pathWithQuery': '/echo?q=1',
            'headers': {'content-type': 'application/octet-stream'},
            'bodyBase64': base64.b64encode(b'\x00\xffbinary').decode(), 'maxResponseBytes': 1024} | changes


def test_scoped_port_request_returns_binary_without_credentials_or_response_cookies(tmp_path):
    with target() as (port, calls):
        lease_id = lease(tmp_path, port)
        result = handle_operation(envelope('PORT_REQUEST', operation_id='9101', payload=request(lease_id)), tmp_path)
        assert result['status'] == 'SUCCEEDED', result
        assert base64.b64decode(result['result']['bodyBase64']) == b'\x00\xffbinary'
        assert result['result']['headers'] == {'content-type': 'application/octet-stream'}
        assert len(calls) == 1
        assert all(name.lower() not in {'authorization', 'cookie', 'x-api-key'} for name in calls[0][1])
        # Replay the same operation reads the saved result and never repeats the upstream POST.
        assert handle_operation(envelope('PORT_REQUEST', operation_id='9101', payload=request(lease_id)), tmp_path) == result
        assert len(calls) == 1


@pytest.mark.parametrize('changes', [
    {'headers': {'Authorization': 'secret'}}, {'pathWithQuery': '//other.invalid/'},
    {'pathWithQuery': '/%252e%252e/'}, {'maxResponseBytes': 1048577},
    {'pathWithQuery': '/%ff'},
])
def test_rejects_invalid_port_request_before_any_upstream_call(tmp_path, changes):
    with target() as (port, calls):
        lease_id = lease(tmp_path, port)
        result = handle_operation(envelope('PORT_REQUEST', operation_id='9102', payload=request(lease_id, **changes)), tmp_path)
        assert result['status'] == 'FAILED'
        assert result['error']['code'] == 'SANDBOX_PORT_HTTP_INVALID'
        assert calls == []


@pytest.mark.parametrize('changes,code', [
    ({'pathWithQuery': '/redirect'}, 'SANDBOX_PORT_REDIRECT_FORBIDDEN'),
    ({'maxResponseBytes': 1}, 'SANDBOX_PORT_RESPONSE_TOO_LARGE'),
])
def test_post_dispatch_response_rejection_is_unknown_and_never_replays(tmp_path, changes, code):
    with target() as (port, calls):
        lease_id = lease(tmp_path, port)
        command = envelope('PORT_REQUEST', operation_id='9103', payload=request(lease_id, **changes))
        result = handle_operation(command, tmp_path)
        assert result['status'] == 'UNKNOWN', result
        assert result['error']['code'] == code
        assert result['error']['retryableBeforeAccept'] is False
        assert calls[0][2] == b'\x00\xffbinary'
        assert handle_operation(command, tmp_path) == result
        assert len(calls) == 1
        handle_operation(envelope('PORT_REVOKE', operation_id='9104', payload={'lease': lease_id}), tmp_path)
        result = handle_operation(envelope('PORT_REQUEST', operation_id='9105', payload=request(lease_id)), tmp_path)
        assert result['status'] == 'FAILED'
        assert len(calls) == 1


def test_total_deadline_cuts_off_http10_trickle_response_without_replaying_post(tmp_path):
    with target() as (port, calls):
        lease_id = lease(tmp_path, port)
        command = envelope('PORT_REQUEST', operation_id='9106', payload=request(lease_id, pathWithQuery='/slow'))
        command['deadline'] = (datetime.now(UTC) + timedelta(seconds=.3)).isoformat()
        started = time.monotonic()
        result = handle_operation(command, tmp_path)
        assert time.monotonic() - started < .9
        assert result['status'] == 'UNKNOWN', result
        assert result['error']['retryableBeforeAccept'] is False
        assert len(calls) == 1
