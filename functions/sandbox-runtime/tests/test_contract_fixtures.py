from __future__ import annotations

import shutil

from saasforge_sandbox_runtime.contracts import (
    ALLOWED_ENVELOPE_FIELDS,
    contracts_dir,
    load_contract_fixture,
    operation_codes,
    validate_operation_envelope,
)


def test_process_start_fixture_matches_v1_contract() -> None:
    document = load_contract_fixture("examples/process-start.json")

    assert document["sandboxId"].isdigit()
    assert document["tenantId"].isdigit()
    assert document["sourceAppId"].isdigit()
    assert document["fencingToken"].isdigit()
    assert "traceparent" not in document
    assert set(document) <= ALLOWED_ENVELOPE_FIELDS
    assert validate_operation_envelope(document) == []


def test_operation_envelope_rejects_extra_top_level_property() -> None:
    document = load_contract_fixture("invalid/operation-envelope-extra-property.json")

    errors = validate_operation_envelope(document)

    assert errors
    assert any("traceparent" in error for error in errors)


def test_process_start_payload_rejects_removed_environment_secrets() -> None:
    document = load_contract_fixture("examples/process-start.json")
    document["payload"]["environmentSecrets"] = {"TOKEN": "tenant-token"}

    errors = validate_operation_envelope(document)

    assert errors
    assert any("environmentSecrets" in error for error in errors)


def test_process_start_payload_rejects_removed_env_alias() -> None:
    document = load_contract_fixture("examples/process-start.json")
    document["payload"].pop("environmentLiterals")
    document["payload"]["env"] = {"MODE": "legacy"}

    errors = validate_operation_envelope(document)

    assert errors
    assert any("env" in error for error in errors)


def test_contract_directory_can_be_overridden_for_container_layout(tmp_path, monkeypatch) -> None:
    copied_contracts = tmp_path / "contracts"
    shutil.copytree(contracts_dir(), copied_contracts)
    monkeypatch.setenv("SANDBOX_CONTRACTS_DIR", str(copied_contracts))

    assert contracts_dir() == copied_contracts.resolve()
    assert "SANDBOX_CREATE" in operation_codes()
