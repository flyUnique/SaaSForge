from __future__ import annotations

import os
import pathlib
import stat
import sys
import hashlib
import json

import pytest


def test_session_instance_is_the_only_production_default(monkeypatch):
    monkeypatch.delenv("SANDBOX_EXECUTION_BACKEND", raising=False)
    monkeypatch.delenv("SANDBOX_ALLOW_TRUSTED_LOCAL_TEST_BACKEND", raising=False)

    from saasforge_sandbox_runtime.session_instance import backend

    assert backend() == "session-instance"


def test_trusted_local_requires_an_explicit_test_gate(monkeypatch):
    monkeypatch.setenv("SANDBOX_EXECUTION_BACKEND", "trusted-local")
    monkeypatch.delenv("SANDBOX_ALLOW_TRUSTED_LOCAL_TEST_BACKEND", raising=False)

    from saasforge_sandbox_runtime.security import RuntimeFailure
    from saasforge_sandbox_runtime.session_instance import backend

    with pytest.raises(RuntimeFailure) as error:
        backend()

    assert error.value.code == "SANDBOX_EXECUTION_CONFIGURATION_INVALID"


def test_launcher_uses_setpriv_prlimit_and_a_fresh_environment(tmp_path, monkeypatch):
    monkeypatch.setenv("ALIYUN_ACCESS_KEY_ID", "host-credential")
    monkeypatch.setenv("TENCENTCLOUD_SECRET_KEY", "host-credential")
    monkeypatch.setenv("SANDBOX_RUNTIME_TOKEN", "host-control-token")

    from saasforge_sandbox_runtime.launcher import ProcessLaunchSpec, ProcessLauncher, ProcessLimits

    workspace = tmp_path / "workspace"
    workspace.mkdir()
    spec = ProcessLaunchSpec(
        executable="/usr/bin/env",
        args=(),
        cwd=workspace,
        environment_literals={"VISIBLE_VALUE": "child-only"},
        limits=ProcessLimits(
            memory_bytes=128 * 1024 * 1024,
            output_bytes=1024 * 1024,
            wall_clock_seconds=30,
            process_count=32,
            open_files=128,
        ),
        network_allowed=False,
        background_process_allowed=False,
    )

    command, environment = ProcessLauncher(user_uid=60000, user_gid=60000).prepare(spec)

    assert command[:2] == ["/usr/bin/prlimit", "--as=134217728:134217728"]
    assert "--nproc=32:32" in command
    assert "/usr/bin/setpriv" in command
    assert "--reuid=60000" in command
    assert "--regid=60000" in command
    assert "--clear-groups" in command
    assert "--no-new-privs" in command
    assert "--inh-caps=-all" in command
    assert "--ambient-caps=-all" in command
    assert "--bounding-set=-all" in command
    assert "/usr/bin/env" in command
    assert "-I" in command
    assert "-S" in command
    assert "/usr/local/libexec/saasforge-sandbox-guard.py" in command
    assert "--deny-network" in command
    assert "--deny-background" in command
    child_environment = json.loads(command[command.index('--environment-json') + 1])
    assert child_environment['VISIBLE_VALUE'] == 'child-only'
    assert child_environment['HOME'] == str(workspace)
    assert command[-1] == "/usr/bin/env"
    assert environment == {"PATH": "/usr/bin:/bin", "LANG": "C.UTF-8"}
    assert "ALIYUN_ACCESS_KEY_ID" not in environment
    assert "TENCENTCLOUD_SECRET_KEY" not in environment
    assert "SANDBOX_RUNTIME_TOKEN" not in environment


def test_session_instance_requires_an_explicit_durable_runtime_binding(monkeypatch):
    monkeypatch.setenv("SANDBOX_EXECUTION_BACKEND", "session-instance")
    monkeypatch.delenv("SANDBOX_RUNTIME_DIR", raising=False)
    monkeypatch.delenv("SANDBOX_WORKSPACE_BINDING", raising=False)

    from saasforge_sandbox_runtime.security import RuntimeFailure
    from saasforge_sandbox_runtime.session_instance import configured_runtime_directory

    with pytest.raises(RuntimeFailure) as error:
        configured_runtime_directory()

    assert error.value.code == "SANDBOX_EXECUTION_CONFIGURATION_INVALID"


def test_session_instance_rejects_ephemeral_runtime_directory(tmp_path, monkeypatch):
    monkeypatch.setenv("SANDBOX_EXECUTION_BACKEND", "session-instance")
    monkeypatch.setenv("SANDBOX_RUNTIME_DIR", "/tmp/saasforge-runtime")
    monkeypatch.setenv("SANDBOX_WORKSPACE_BINDING", "durable-workspace-v1")

    from saasforge_sandbox_runtime.security import RuntimeFailure
    from saasforge_sandbox_runtime.session_instance import configured_runtime_directory

    with pytest.raises(RuntimeFailure) as error:
        configured_runtime_directory()

    assert error.value.code == "SANDBOX_EXECUTION_CONFIGURATION_INVALID"


def test_runtime_uses_provider_injected_instance_identity_not_caller_routing_value(monkeypatch):
    from saasforge_sandbox_runtime.security import RuntimeFailure
    from saasforge_sandbox_runtime.session_instance import trusted_physical_session_binding

    monkeypatch.delenv("SANDBOX_PHYSICAL_SESSION_BINDING", raising=False)
    monkeypatch.setenv("FC_INSTANCE_ID", "container-1")
    monkeypatch.setenv("SANDBOX_SESSION_ROUTING_TYPE", "HEADER")
    monkeypatch.setenv("SANDBOX_SESSION_ROUTING_KEY_NAME", "X-Sandbox-Session")
    expected = "sha256:" + hashlib.sha256(b"container-1").hexdigest()

    assert trusted_physical_session_binding({"x-sandbox-session": "physical-one"}) == expected
    assert trusted_physical_session_binding({"x-sandbox-session": "caller-changed-it"}) == expected
    with pytest.raises(RuntimeFailure) as missing:
        trusted_physical_session_binding({})
    assert missing.value.code == "SANDBOX_PHYSICAL_SESSION_MISMATCH"

    monkeypatch.setenv("SANDBOX_SESSION_ROUTING_TYPE", "COOKIE")
    monkeypatch.setenv("SANDBOX_SESSION_ROUTING_KEY_NAME", "sandbox_session")
    assert trusted_physical_session_binding({"Cookie": "other=x; sandbox_session=physical-one"}) == expected


def test_runtime_allocates_a_distinct_identity_for_each_sandbox(tmp_path):
    from saasforge_sandbox_runtime.session_instance import allocate_runtime_identity
    from saasforge_sandbox_runtime.state import RuntimeStateStore

    store = RuntimeStateStore(tmp_path)

    first = allocate_runtime_identity(store, "7001")
    second = allocate_runtime_identity(store, "7002", reserved={first})

    assert first != second
    assert first[0] == first[1]
    assert second[0] == second[1]


def test_launcher_reuses_only_the_isolated_user_temporary_directory(tmp_path):
    from saasforge_sandbox_runtime.launcher import ProcessLaunchSpec, ProcessLauncher, ProcessLimits
    from saasforge_sandbox_runtime.security import RuntimeFailure

    workspace = tmp_path / "workspace"
    workspace.mkdir()
    temporary = workspace / ".tmp"
    temporary.symlink_to(tmp_path)
    spec = ProcessLaunchSpec(
        executable="/usr/bin/env",
        args=(),
        cwd=workspace,
        environment_literals={},
        limits=ProcessLimits(128 * 1024 * 1024, 1024 * 1024, 30),
    )

    with pytest.raises(RuntimeFailure) as error:
        ProcessLauncher(user_uid=60000, user_gid=60000).prepare(spec)

    assert error.value.code == "SANDBOX_PROCESS_START_FAILED"


def test_runtime_state_is_private_by_default(tmp_path):
    from saasforge_sandbox_runtime.state import RuntimeStateStore

    store = RuntimeStateStore(tmp_path / "runtime")

    assert stat.S_IMODE(store.root.stat().st_mode) == 0o711
    assert stat.S_IMODE(store.database_path.stat().st_mode) == 0o600
    assert stat.S_IMODE(store.snapshot_root.stat().st_mode) == 0o700
    assert stat.S_IMODE(store.spool_root.stat().st_mode) == 0o700


@pytest.mark.skipif(
    sys.platform != "linux" or os.geteuid() != 0
    or not pathlib.Path("/usr/bin/setpriv").is_file()
    or not pathlib.Path("/usr/bin/prlimit").is_file(),
    reason="real identity and capability isolation requires a root Linux runtime image",
)
def test_user_process_has_distinct_identity_no_privileges_and_no_provider_credentials(tmp_path, monkeypatch):
    monkeypatch.setenv("ALIYUN_ACCESS_KEY_ID", "host-credential")
    monkeypatch.setenv("TENCENTCLOUD_SECRET_KEY", "host-credential")
    monkeypatch.setenv("SANDBOX_RUNTIME_TOKEN", "host-control-token")

    from saasforge_sandbox_runtime.launcher import ProcessLaunchSpec, ProcessLauncher, ProcessLimits

    workspace = tmp_path / "workspace"
    workspace.mkdir()
    os.chown(workspace, 60000, 60000)
    script = (
        "import json,os,pathlib;"
        "print(json.dumps({'uid':os.getuid(),'gid':os.getgid(),"
        "'nnp':pathlib.Path('/proc/self/status').read_text().split('NoNewPrivs:\\t')[1].splitlines()[0],"
        "'capeff':pathlib.Path('/proc/self/status').read_text().split('CapEff:\\t')[1].splitlines()[0],"
        "'capbnd':pathlib.Path('/proc/self/status').read_text().split('CapBnd:\\t')[1].splitlines()[0],"
        "'ali':os.getenv('ALIYUN_ACCESS_KEY_ID'),'tx':os.getenv('TENCENTCLOUD_SECRET_KEY'),"
        "'token':os.getenv('SANDBOX_RUNTIME_TOKEN')}))"
    )
    spec = ProcessLaunchSpec(
        executable=sys.executable,
        args=("-c", script),
        cwd=workspace,
        environment_literals={},
        limits=ProcessLimits(128 * 1024 * 1024, 1024 * 1024, 10, 16, 64),
    )

    process = ProcessLauncher(60000, 60000).launch(spec)
    stdout, _ = process.communicate(timeout=10)

    import json
    result = json.loads(stdout)
    assert result == {
        "uid": 60000,
        "gid": 60000,
        "nnp": "1",
        "capeff": "0000000000000000",
        "capbnd": "0000000000000000",
        "ali": None,
        "tx": None,
        "token": None,
    }
