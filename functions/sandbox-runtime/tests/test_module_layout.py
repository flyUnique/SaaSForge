from __future__ import annotations

import importlib
import pathlib


def test_reference_runtime_exposes_contract_and_operation_handlers() -> None:
    package = importlib.import_module("saasforge_sandbox_runtime")
    root = pathlib.Path(package.__file__).resolve().parents[2]

    package_root = root / "src" / "saasforge_sandbox_runtime"
    assert (package_root / "contracts.py").is_file()
    assert (package_root / "api.py").is_file()
    assert (package_root / "session.py").is_file()
    assert (package_root / "server.py").is_file()
    assert not (package_root / "provider.py").exists()


def test_publishable_runtime_has_no_nested_docker_backend() -> None:
    root = pathlib.Path(__file__).resolve().parents[1]
    source = "\n".join(path.read_text() for path in (root / "src").rglob("*.py"))

    assert "DockerExecution" not in source
    assert "SANDBOX_WORKER_IMAGE" not in source
    assert not (root / "Worker.Dockerfile").exists()
    assert not (root / "src/saasforge_sandbox_runtime/worker_files.py").exists()
    assert not (root / "src/saasforge_sandbox_runtime/supervisor.py").exists()
    assert not (root / "tests/test_docker_runtime.py").exists()
    assert (root / "tests/test_session_instance_container.py").is_file()
