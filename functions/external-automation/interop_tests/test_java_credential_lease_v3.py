"""Explicit acceptance gate: this fixture must come from the current Java codec run."""
import json
import os
from pathlib import Path

import pytest

from saasforge_external_automation.api.contracts import ExecutionRequest
from saasforge_external_automation.security.credential_lease import decrypt_and_validate_lease


@pytest.fixture
def java_fixture():
    filename = os.environ.get("SAASFORGE_JAVA_LEASE_FIXTURE")
    assert filename, "SAASFORGE_JAVA_LEASE_FIXTURE must name the current Java output"
    path = Path(filename)
    assert path.is_file(), "current Java credential lease fixture is missing"
    return json.loads(path.read_text())


def request(fixture, wire=None):
    return ExecutionRequest(job_id=fixture["jobId"], site_code="synthetic-interop", nonce=fixture["nonce"],
                            credential_binding={"account_id": fixture["accountId"], "credential_id": fixture["credentialId"], "material_version": fixture["materialVersion"], "account_binding_generation": fixture["accountBindingGeneration"],
                                                "credential_lease": wire or fixture["lease"]})


def decrypt(fixture, execution_request=None, **overrides):
    coordinates = {"source_app_id": fixture["sourceAppId"], "tenant_id": fixture["tenantId"], "envelope_job_id": fixture["jobId"]}
    coordinates.update(overrides)
    return decrypt_and_validate_lease(execution_request or request(fixture), fixture["key"], fixture["nowEpoch"], **coordinates)


def test_python_decrypts_current_java_ciphertext_with_exact_large_string_identifiers(java_fixture):
    lease = decrypt(java_fixture)
    assert lease.sourceAppId == "9007199254740993"
    assert lease.tenantId == "9007199254740995"
    assert lease.jobId == "401" and lease.accountId == "301"
    assert lease.credentialId == "41" and lease.materialVersion == "1" and lease.accountBindingGeneration == "1"
    assert lease.credentialJson == '{"password":"synthetic-secret"}'
    assert lease.checkpoint == "synthetic-checkpoint" and lease.mfaCode == "123456"
    assert "synthetic-secret" not in repr(lease)


@pytest.mark.parametrize("field,value", [("sourceAppId", "9007199254740994"), ("tenantId", "9007199254740996"),
                                         ("jobId", "402"), ("accountId", "302"), ("credentialId", "42"), ("materialVersion", "2"), ("accountBindingGeneration", "2"),
                                         ("nonce", "different-synthetic-nonce"), ("expiresAtEpochSecond", 2000000001),
                                         ("version", 2)])
def test_java_ciphertext_rejects_each_relocated_or_old_transport_binding(java_fixture, field, value):
    transport = json.loads(java_fixture["lease"])
    transport[field] = value
    with pytest.raises(ValueError):
        decrypt(java_fixture, request(java_fixture, json.dumps(transport)))


@pytest.mark.parametrize("coordinates", [{"source_app_id": "9007199254740994"}, {"tenant_id": "9007199254740996"},
                                         {"envelope_job_id": "402"}])
def test_java_ciphertext_requires_its_trusted_execution_source(java_fixture, coordinates):
    with pytest.raises(ValueError):
        decrypt(java_fixture, **coordinates)
