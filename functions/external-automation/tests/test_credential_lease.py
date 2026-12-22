import base64
import json

import pytest
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

from saasforge_external_automation.api.contracts import ExecutionRequest
from saasforge_external_automation.security.credential_lease import decrypt_and_validate_lease

KEY = base64.b64encode(b"x" * 32).decode()
APP_ID = "9007199254740993"
TENANT_ID = "9007199254740995"
NONCE = "12345678-1234-1234-1234-123456789012"


def lease_wire(version: int = 3) -> str:
    metadata = {"version": version, "sourceAppId": APP_ID, "tenantId": TENANT_ID, "jobId": "1001", "accountId": "2001", "credentialId": "4001", "materialVersion": "3", "accountBindingGeneration": "1",
                "expiresAtEpochSecond": 300, "nonce": NONCE}
    if version == 2:
        metadata.pop("credentialId"); metadata.pop("materialVersion"); metadata.pop("accountBindingGeneration")
        metadata["credentialVersion"] = 3
    if version == 1:
        metadata.pop("sourceAppId")
        metadata.pop("tenantId")
    aad = json.dumps(metadata, sort_keys=True, ensure_ascii=False, separators=(",", ":")).encode()
    secrets = b'{"credentialJson":"{\\"password\\":\\"private-marker\\"}","checkpoint":"auth-cookie","mfaCode":"123456"}'
    iv = b"a" * 12
    ciphertext = AESGCM(base64.b64decode(KEY)).encrypt(iv, secrets, aad)
    metadata["secretCiphertext"] = base64.urlsafe_b64encode(iv).decode().rstrip("=") + "." + base64.urlsafe_b64encode(ciphertext).decode().rstrip("=")
    return json.dumps(metadata, separators=(",", ":"))


def request(wire: str) -> ExecutionRequest:
    return ExecutionRequest(job_id="1001", site_code="mock:mfa", nonce=NONCE,
                            credential_binding={"account_id": "2001", "credential_id": "4001", "material_version": "3", "account_binding_generation": "1", "credential_lease": wire})


def test_metadata_is_plain_and_secret_fields_roundtrip_with_authenticated_binding() -> None:
    wire = lease_wire()
    assert '"accountId":"2001"' in wire
    assert "private-marker" not in wire
    lease = decrypt_and_validate_lease(request(wire), KEY, 100, source_app_id=APP_ID, tenant_id=TENANT_ID, envelope_job_id="1001")
    assert lease.credentialJson == '{"password":"private-marker"}'
    assert lease.checkpoint == "auth-cookie"
    assert lease.mfaCode == "123456"
    assert lease.jobId == "1001"


@pytest.mark.parametrize("field,value", [("jobId", "other"), ("accountId", "other"), ("materialVersion", "4"),
                                         ("expiresAtEpochSecond", 900), ("nonce", "other-123456789012"), ("version", 1), ("sourceAppId", "9007199254740994"), ("tenantId", "9007199254740996")])
def test_changed_plain_metadata_is_rejected_by_authenticated_secret_payload(field, value) -> None:
    tampered = json.loads(lease_wire())
    tampered[field] = value
    with pytest.raises(ValueError):
        decrypt_and_validate_lease(request(json.dumps(tampered)), KEY, 100, source_app_id=APP_ID, tenant_id=TENANT_ID, envelope_job_id="1001")


def test_expiry_and_legacy_whole_lease_ciphertext_are_rejected() -> None:
    with pytest.raises(ValueError):
        decrypt_and_validate_lease(request(lease_wire()), KEY, 301, source_app_id=APP_ID, tenant_id=TENANT_ID, envelope_job_id="1001")
    with pytest.raises(ValueError):
        decrypt_and_validate_lease(request("a" * 32 + "." + "b" * 64), KEY, 100, source_app_id=APP_ID, tenant_id=TENANT_ID, envelope_job_id="1001")


@pytest.mark.parametrize("app_id,tenant_id,job_id", [
    ("9007199254740994", TENANT_ID, "1001"),
    (APP_ID, "9007199254740996", "1001"),
    (APP_ID, TENANT_ID, "1002"),
    (1, TENANT_ID, "1001"),
    ("01", TENANT_ID, "1001"),
    (APP_ID, None, "1001"),
])
def test_trusted_execution_coordinates_must_match_the_lease_and_request(app_id, tenant_id, job_id) -> None:
    with pytest.raises(ValueError):
        decrypt_and_validate_lease(request(lease_wire()), KEY, 100,
                                   source_app_id=app_id, tenant_id=tenant_id, envelope_job_id=job_id)


@pytest.mark.parametrize("change", [
    lambda transport: transport.pop("sourceAppId"),
    lambda transport: transport.pop("tenantId"),
    lambda transport: transport.update(extra="unsupported"),
    lambda transport: transport.update(version="2"),
    lambda transport: transport.update(version=2.0),
    lambda transport: transport.update(sourceAppId=9007199254740993),
])
def test_missing_extra_or_coerced_transport_fields_are_rejected(change) -> None:
    transport = json.loads(lease_wire())
    change(transport)
    with pytest.raises(ValueError):
        decrypt_and_validate_lease(request(json.dumps(transport)), KEY, 100,
                                   source_app_id=APP_ID, tenant_id=TENANT_ID, envelope_job_id="1001")


def test_authentic_old_version_ciphertext_has_no_compatibility_decryption() -> None:
    with pytest.raises(ValueError):
        decrypt_and_validate_lease(request(lease_wire(2)), KEY, 100,
                                   source_app_id=APP_ID, tenant_id=TENANT_ID, envelope_job_id="1001")


def test_lease_is_expired_at_its_exact_deadline() -> None:
    with pytest.raises(ValueError, match="expired"):
        decrypt_and_validate_lease(request(lease_wire()), KEY, 300,
                                   source_app_id=APP_ID, tenant_id=TENANT_ID, envelope_job_id="1001")
