from __future__ import annotations

import base64
import binascii
import http.client
import socket
import threading
from datetime import UTC, datetime
from urllib.parse import unquote, urlsplit

from .ports import port_is_current, resolve_port
from .security import RuntimeFailure
from .state import RuntimeStateStore

_REQUEST_HEADERS = {'accept', 'content-type', 'accept-language'}
_RESPONSE_HEADERS = {'content-type', 'content-language', 'content-encoding'}
_METHODS = {'GET', 'HEAD', 'POST', 'PUT', 'PATCH', 'DELETE', 'OPTIONS'}


def request_port(store: RuntimeStateStore, session: dict, payload: dict, deadline: str) -> dict:
    method, path, headers, body, limit = _validate(payload)
    view = resolve_port(store, session, payload)
    lease_id = view['leaseId']
    port = store.port(lease_id)
    if port['protocol'] not in {'http', 'https'}:
        raise RuntimeFailure('SANDBOX_PORT_PROTOCOL_INVALID', 'HTTP requests require an HTTP or HTTPS lease')
    remaining = (datetime.fromisoformat(deadline.replace('Z', '+00:00')) - datetime.now(UTC)).total_seconds()
    if remaining <= 0:
        raise RuntimeFailure('SANDBOX_DEADLINE_EXPIRED', 'sandbox operation deadline has expired')
    remaining = min(remaining, 10)
    connection_type = http.client.HTTPSConnection if port['protocol'] == 'https' else http.client.HTTPConnection
    connection = connection_type('127.0.0.1', int(port['port']), timeout=min(remaining, 5))
    expired = threading.Event()
    connected_socket = [None]

    def expire():
        expired.set()
        # HTTP/1.0 transfers socket ownership to HTTPResponse and clears connection.sock.
        current = connected_socket[0] or connection.sock
        if current is not None:
            try:
                current.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
        connection.close()

    timer = threading.Timer(remaining, expire)
    timer.daemon = True
    output = b''
    try:
        timer.start()
        # The target is derived only from an active scoped lease; no redirects or control headers.
        connection.request(method, path, body=body, headers=headers)
        connected_socket[0] = connection.sock
        if expired.is_set():
            expire()
            raise TimeoutError('sandbox port deadline expired')
        response = connection.getresponse()
        if 300 <= response.status < 400:
            raise RuntimeFailure('SANDBOX_PORT_REDIRECT_FORBIDDEN', 'sandbox port redirects are forbidden')
        if response.status < 200 or response.status > 599:
            raise RuntimeFailure('SANDBOX_PORT_RESPONSE_INVALID', 'sandbox port status is invalid')
        output = response.read(limit + 1)
        if expired.is_set():
            raise TimeoutError('sandbox port deadline expired')
        if len(output) > limit:
            raise RuntimeFailure('SANDBOX_PORT_RESPONSE_TOO_LARGE', 'sandbox port response exceeds the requested limit')
        current_port = store.port(lease_id)
        current_session = store.session(str(session['sandbox_id']))
        if (current_port is None or current_session is None or current_port['status'] != 'ACTIVE'
                or current_session['status'] != 'RUNNING' or not port_is_current(current_port, current_session)
                or current_session['fence'] != session['fence']):
            raise RuntimeFailure('SANDBOX_LEASE_LOST', 'sandbox port lease changed during the request')
        safe_headers = {key.lower(): value for key, value in response.getheaders()
                        if key.lower() in _RESPONSE_HEADERS and len(value) <= 1024
                        and all(32 <= ord(character) <= 126 for character in value)}
        return {'statusCode': response.status, 'headers': safe_headers,
                'bodyBase64': base64.b64encode(output).decode('ascii')}
    except RuntimeFailure as error:
        # Response validation happens after dispatch: even a rejected response
        # cannot prove that an upstream POST had no effect.
        raise RuntimeFailure(error.code, error.safe_message, 'ACCEPTANCE_UNKNOWN', False) from error
    except (OSError, http.client.HTTPException) as error:
        # A timed-out upstream POST may have executed; never replay it automatically.
        raise RuntimeFailure('SANDBOX_PORT_REQUEST_UNKNOWN', 'sandbox port request outcome is unknown',
                             'ACCEPTANCE_UNKNOWN', False) from error
    finally:
        timer.cancel()
        connection.close()
        store.add_port_bytes(lease_id, len(body), len(output))


def _validate(payload):
    def invalid():
        return RuntimeFailure('SANDBOX_PORT_HTTP_INVALID', 'sandbox port HTTP request is invalid')

    method = payload.get('method')
    path = payload.get('pathWithQuery')
    headers = payload.get('headers', {})
    limit = payload.get('maxResponseBytes')
    if method not in _METHODS or not isinstance(path, str) or len(path) > 4096:
        raise invalid()
    if not path.startswith('/') or path.startswith('//') or '\\' in path or any(not 32 <= ord(c) <= 126 for c in path):
        raise invalid()
    parsed = urlsplit(path)
    if parsed.scheme or parsed.netloc or parsed.fragment:
        raise invalid()
    decoded = parsed.path
    for _pass in range(5):
        if '\\' in decoded or decoded.startswith('//') or any(ord(c) < 32 for c in decoded) \
                or any(part in {'.', '..'} for part in decoded.split('/')):
            raise invalid()
        if '%' not in decoded:
            break
        try:
            next_path = unquote(decoded, errors='strict')
        except UnicodeError as error:
            raise invalid() from error
        if next_path == decoded:
            raise invalid()
        decoded = next_path
    else:
        raise invalid()
    if not isinstance(headers, dict) or len(headers) > 3:
        raise invalid()
    normalized = {}
    for key, value in headers.items():
        if not isinstance(key, str) or key.lower() not in _REQUEST_HEADERS or key.lower() in normalized \
                or not isinstance(value, str) or len(value) > 1024 or any(not 32 <= ord(c) <= 126 for c in value):
            raise invalid()
        normalized[key.lower()] = value
    encoded = payload.get('bodyBase64', '')
    if not isinstance(encoded, str) or len(encoded) > 87384 or type(limit) is not int or not 1 <= limit <= 1048576:
        raise invalid()
    try:
        body = base64.b64decode(encoded, validate=True)
    except (ValueError, binascii.Error) as error:
        raise invalid() from error
    if len(body) > 65536 or method in {'GET', 'HEAD'} and body:
        raise invalid()
    return method, path, normalized, body, limit
