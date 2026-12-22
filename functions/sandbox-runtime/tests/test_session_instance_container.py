from __future__ import annotations

import base64
import hashlib
import json
import os
import time
import urllib.error
import urllib.request

import pytest

from test_runtime_operations import envelope


GATE_URL = os.environ.get("SANDBOX_RUNTIME_GATE_URL")
GATE_TOKEN = os.environ.get("SANDBOX_RUNTIME_GATE_TOKEN")
SESSION_ROUTING_TYPE = os.environ.get("SANDBOX_SESSION_ROUTING_TYPE", "HEADER")
SESSION_ROUTING_KEY_NAME = os.environ.get("SANDBOX_SESSION_ROUTING_KEY_NAME")
SESSION_ROUTING_VALUE = os.environ.get("SANDBOX_SESSION_ROUTING_VALUE")
WORKSPACE_BINDING = os.environ.get("SANDBOX_WORKSPACE_BINDING", "container-gate-workspace")
PHYSICAL_SESSION_ID = os.environ.get(
    "SANDBOX_PHYSICAL_SESSION_ID",
    SESSION_ROUTING_VALUE or "container-gate-session",
)
pytestmark = pytest.mark.skipif(
    not GATE_URL or not GATE_TOKEN,
    reason="session-instance container gate URL and token are required",
)


def test_session_instance_container_exec_watch_and_http_proxy() -> None:
    health = _operation("HEALTH", "10000")
    assert health["ok"] is True, health
    assert health["isolated"] is True
    created = _operation("SANDBOX_CREATE", "10001", payload={
        "ttlSeconds": 600,
        "executionPolicy": {"networkAllowed": True, "backgroundProcessAllowed": False},
    })
    assert created["status"] == "SUCCEEDED", created

    probe = (
        "import json,os,pathlib;"
        "status=pathlib.Path('/proc/self/status').read_text();"
        "print(json.dumps({'uid':os.getuid(),'gid':os.getgid(),"
        "'nnp':status.split('NoNewPrivs:\\t')[1].splitlines()[0],"
        "'capeff':status.split('CapEff:\\t')[1].splitlines()[0],"
        "'capbnd':status.split('CapBnd:\\t')[1].splitlines()[0],"
        "'token':os.getenv('SANDBOX_RUNTIME_TOKEN'),"
        "'runtimeReadable':os.access('/runtime/runtime.sqlite3',os.R_OK),"
        "'dockerSocket':pathlib.Path('/var/run/docker.sock').exists()}))"
    )
    assert _operation("PROCESS_START", "10002", process_id="8100", payload={
        "executable": "/usr/local/bin/python3",
        "args": ["-c", probe],
        "limits": {"timeoutSeconds": 10, "maxOutputBytes": 1024 * 1024},
    })["status"] == "SUCCEEDED"
    assert _operation("PROCESS_WAIT", "10003", process_id="8100", payload={"timeoutSeconds": 5})["status"] == "SUCCEEDED"
    attached = _operation("PROCESS_ATTACH", "10004", process_id="8100", payload={"afterSequence": 0})
    output = "".join(frame["text"] for frame in attached["result"]["streams"])
    security = json.loads(output.strip())
    assert security == {
        "uid": security["uid"],
        "gid": security["gid"],
        "nnp": "1",
        "capeff": "0000000000000000",
        "capbnd": "0000000000000000",
        "token": None,
        "runtimeReadable": False,
        "dockerSocket": False,
    }
    assert security["uid"] > 0
    assert security["uid"] == security["gid"]

    assert _operation("FILE_MKDIR", "10005", payload={"path": "project", "createParents": True})["status"] == "SUCCEEDED"
    watched = _operation("FILE_WATCH", "10006", payload={
        "path": "project",
        "recursive": True,
        "action": "CREATE",
        "afterSequence": 0,
        "waitTimeout": "PT0S",
    })
    assert watched["status"] == "SUCCEEDED", watched
    assert _operation("FILE_WRITE", "10007", payload={
        "path": "project/data.txt",
        "bytesBase64": base64.b64encode(b"container-data").decode("ascii"),
        "offset": 0,
        "finalChunk": True,
    })["status"] == "SUCCEEDED"
    events = _operation("FILE_WATCH", "10008", payload={
        "path": "project",
        "recursive": True,
        "action": "POLL",
        "watchId": watched["result"]["watchId"],
        "afterSequence": 0,
        "waitTimeout": "PT2S",
    })
    assert any(event["path"] == "project/data.txt" for event in events["result"]["events"])

    server = _operation("PROCESS_START", "10009", process_id="8200", payload={
        "executable": "/usr/local/bin/python3",
        "args": ["-m", "http.server", "8765", "--bind", "127.0.0.1"],
        "limits": {"timeoutSeconds": 30, "maxOutputBytes": 1024 * 1024},
    })
    assert server["status"] == "SUCCEEDED", server
    exposed = _operation("PORT_EXPOSE", "10010", payload={
        "target": {"instance": "cf-session-7001", "port": 8765, "protocol": "http"},
        "policy": {"publicAccess": False, "ttlSeconds": 300, "allowedCidrs": []},
    })
    assert exposed["status"] == "SUCCEEDED", exposed
    lease_id = exposed["result"]["leaseId"]
    body = _eventually_proxy(lease_id)
    assert b"data.txt" in body

    revoked = _operation("PORT_REVOKE", "10011", payload={"lease": lease_id})
    assert revoked["status"] == "SUCCEEDED"
    with pytest.raises(urllib.error.HTTPError) as error:
        _proxy(lease_id)
    assert error.value.code == 410

    assert _operation("PROCESS_KILL", "10012", process_id="8200")["status"] == "SUCCEEDED"
    assert _operation("SANDBOX_KILL", "10013")["status"] == "SUCCEEDED"


def test_session_instance_container_enforces_network_and_background_policy() -> None:
    sandbox_id = "7002"
    created = _operation("SANDBOX_CREATE", "11001", sandbox_id=sandbox_id, payload={
        "ttlSeconds": 600,
        "executionPolicy": {"networkAllowed": False, "backgroundProcessAllowed": False},
    })
    assert created["status"] == "SUCCEEDED", created
    network = _operation("PROCESS_START", "11002", sandbox_id=sandbox_id, process_id="9100", payload={
        "executable": "/usr/local/bin/python3",
        "args": ["-c", "import socket; socket.socket()"],
        "limits": {"timeoutSeconds": 10, "maxOutputBytes": 1024 * 1024},
    })
    assert network["status"] == "SUCCEEDED", network
    waited = _operation("PROCESS_WAIT", "11003", sandbox_id=sandbox_id, process_id="9100", payload={"timeoutSeconds": 5})
    assert waited["result"]["exitCode"] != 0

    background = (
        "import subprocess,sys;"
        "subprocess.Popen([sys.executable,'-c',"
        "\"import pathlib,time;time.sleep(.4);pathlib.Path('escaped.txt').write_text('escaped')\"]);"
        "print('parent-exit')"
    )
    started = _operation("PROCESS_START", "11004", sandbox_id=sandbox_id, process_id="9101", payload={
        "executable": "/usr/local/bin/python3",
        "args": ["-c", background],
        "limits": {"timeoutSeconds": 10, "maxOutputBytes": 1024 * 1024},
    })
    assert started["status"] == "SUCCEEDED", started
    waited = _operation("PROCESS_WAIT", "11005", sandbox_id=sandbox_id, process_id="9101", payload={"timeoutSeconds": 5})
    assert waited["result"]["exitCode"] == 0
    time.sleep(0.7)
    missing = _operation("FILE_STAT", "11006", sandbox_id=sandbox_id, payload={"path": "escaped.txt"})
    assert missing["status"] == "FAILED"
    assert missing["error"]["code"] == "SANDBOX_FILE_NOT_FOUND"
    assert _operation("SANDBOX_KILL", "11007", sandbox_id=sandbox_id)["status"] == "SUCCEEDED"


def test_session_instance_container_prevents_cross_sandbox_workspace_reads() -> None:
    first = "7003"
    second = "7004"
    assert _operation("SANDBOX_CREATE", "12001", sandbox_id=first)["status"] == "SUCCEEDED"
    assert _operation("FILE_WRITE", "12002", sandbox_id=first, payload={
        "path": "secret.txt",
        "bytesBase64": base64.b64encode(b"sandbox-one-secret").decode("ascii"),
        "offset": 0,
        "finalChunk": True,
    })["status"] == "SUCCEEDED"
    assert _operation("SANDBOX_KILL", "12003", sandbox_id=first)["status"] == "SUCCEEDED"

    assert _operation("SANDBOX_CREATE", "12004", sandbox_id=second)["status"] == "SUCCEEDED"
    escaped = _operation("PROCESS_START", "12005", sandbox_id=second, process_id="9200", payload={
        "executable": "/usr/local/bin/python3",
        "args": ["-c", "import pathlib;print(pathlib.Path('/runtime/workspaces/7003/workspace/secret.txt').read_text())"],
        "limits": {"timeoutSeconds": 10, "maxOutputBytes": 1024 * 1024},
    })
    assert escaped["status"] == "SUCCEEDED", escaped
    waited = _operation(
        "PROCESS_WAIT", "12006", sandbox_id=second, process_id="9200", payload={"timeoutSeconds": 5})
    assert waited["result"]["exitCode"] != 0
    assert _operation("SANDBOX_KILL", "12007", sandbox_id=second)["status"] == "SUCCEEDED"


def test_session_instance_container_byte_output_cursor_is_lossless() -> None:
    sandbox_id = "7005"
    assert _operation("SANDBOX_CREATE", "14001", sandbox_id=sandbox_id)["status"] == "SUCCEEDED"
    stdout = b"\xff\x00" + "中文".encode("utf-8")
    stderr = b"\x80stderr"
    started = _operation("PROCESS_START", "14002", sandbox_id=sandbox_id, process_id="9400", payload={
        "executable": "/usr/local/bin/python3",
        "args": ["-c", f"import os;os.write(1,{stdout!r});os.write(2,{stderr!r})"],
    })
    assert started["status"] == "SUCCEEDED", started
    assert _operation("PROCESS_WAIT", "14003", sandbox_id=sandbox_id, process_id="9400",
                      payload={"timeoutSeconds": 5})["result"]["exitCode"] == 0
    output = [b"", b""]
    cursor = "0:0"
    for index in range(20):
        response = _operation("PROCESS_ATTACH", str(14004 + index), sandbox_id=sandbox_id,
                              process_id="9400", payload={"cursor": cursor, "maxBytes": 3})
        assert response["status"] == "SUCCEEDED", response
        result = response["result"]
        chunks = [base64.b64decode(result["stdoutBase64"]), base64.b64decode(result["stderrBase64"])]
        assert sum(map(len, chunks)) <= 3
        output = [previous + chunk for previous, chunk in zip(output, chunks)]
        cursor = result["nextCursor"]
        assert cursor == f"{len(output[0])}:{len(output[1])}"
        assert result["attached"] is True and result["gap"] is False
        assert result["truncated"] is False
        if result["eof"]:
            break
    assert result["eof"] is True
    assert output == [stdout, stderr]
    assert _operation("SANDBOX_KILL", "14030", sandbox_id=sandbox_id)["status"] == "SUCCEEDED"


def _operation(
        operation: str,
        operation_id: str,
        *,
        sandbox_id: str = "7001",
        process_id: str | None = None,
        payload=None,
):
    operation_payload = {
        "workspaceBinding": WORKSPACE_BINDING,
        "physicalSessionBinding": "sha256:" + hashlib.sha256(PHYSICAL_SESSION_ID.encode()).hexdigest(),
        **(payload or {}),
    }
    document = envelope(
        operation,
        operation_id=operation_id,
        sandbox_id=sandbox_id,
        process_id=process_id,
        payload=operation_payload,
    )
    request = urllib.request.Request(
        GATE_URL + "/operations",
        data=json.dumps(document).encode("utf-8"),
        headers=_headers({"Content-Type": "application/json"}),
        method="POST",
    )
    with urllib.request.urlopen(request, timeout=10) as response:
        return json.load(response)


def _eventually_proxy(lease_id: str) -> bytes:
    deadline = time.monotonic() + 5
    while True:
        try:
            return _proxy(lease_id)
        except urllib.error.HTTPError as error:
            if error.code != 502 or time.monotonic() >= deadline:
                raise
            time.sleep(0.05)


def _proxy(lease_id: str) -> bytes:
    request = urllib.request.Request(
        GATE_URL + f"/sandbox-ports/{lease_id}/project/",
        headers=_headers({"X-SaaSForge-Sandbox-Fence": "7"}),
    )
    with urllib.request.urlopen(request, timeout=5) as response:
        return response.read()


def _headers(extra: dict[str, str]) -> dict[str, str]:
    headers = {"Authorization": "Bearer " + GATE_TOKEN, **extra}
    if SESSION_ROUTING_KEY_NAME and SESSION_ROUTING_VALUE:
        if SESSION_ROUTING_TYPE == "HEADER":
            headers[SESSION_ROUTING_KEY_NAME] = SESSION_ROUTING_VALUE
        elif SESSION_ROUTING_TYPE == "COOKIE":
            headers["Cookie"] = f"{SESSION_ROUTING_KEY_NAME}={SESSION_ROUTING_VALUE}"
        else:
            raise ValueError("SANDBOX_SESSION_ROUTING_TYPE must be HEADER or COOKIE")
    return headers
