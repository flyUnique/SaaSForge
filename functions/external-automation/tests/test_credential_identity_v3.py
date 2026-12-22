import base64
import json

import pytest
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

from saasforge_external_automation.api.contracts import ExecutionRequest
from saasforge_external_automation.security.credential_lease import decrypt_and_validate_lease

KEY = base64.b64encode(b"i" * 32).decode()
NONCE = "identity-v3-controlled-nonce"


def wire(**changes: object) -> str:
    metadata = dict(version=3, sourceAppId="9007199254740993", tenantId="22", jobId="11", accountId="33",
                    credentialId="9007199254740995", materialVersion="1", accountBindingGeneration="2",
                    expiresAtEpochSecond=200, nonce=NONCE)
    metadata.update(changes)
    aad = json.dumps(metadata, sort_keys=True, ensure_ascii=False, separators=(",", ":")).encode()
    iv = b"identityiv12"
    body = AESGCM(base64.b64decode(KEY)).encrypt(iv, b'{"credentialJson":"{\\"password\\":\\"synthetic-only\\"}","checkpoint":null,"mfaCode":null}', aad)
    metadata["secretCiphertext"] = base64.urlsafe_b64encode(iv).decode().rstrip("=") + "." + base64.urlsafe_b64encode(body).decode().rstrip("=")
    return json.dumps(metadata, separators=(",", ":"))


def request(value: str, **changes: object) -> ExecutionRequest:
    binding = dict(account_id="33", credential_id="9007199254740995", material_version="1", account_binding_generation="2", credential_lease=value)
    binding.update(changes)
    return ExecutionRequest(job_id="11", site_code="registered-test-site", nonce=NONCE, credential_binding=binding)


def decode(value: ExecutionRequest):
    return decrypt_and_validate_lease(value, KEY, 100, source_app_id="9007199254740993", tenant_id="22", envelope_job_id="11")


def test_version_three_preserves_large_identity_strings_and_every_credential_coordinate():
    lease = decode(request(wire()))
    assert lease.credentialId == "9007199254740995"
    assert lease.materialVersion == "1"
    assert lease.accountBindingGeneration == "2"
    assert "synthetic-only" not in repr(lease)


@pytest.mark.parametrize("field,value", [("credential_id", "9007199254740996"), ("material_version", "2"), ("account_binding_generation", "3")])
def test_valid_ciphertext_cannot_move_to_another_credential_version_or_binding(field, value):
    with pytest.raises(ValueError):
        decode(request(wire(), **{field: value}))


@pytest.mark.parametrize("field,value", [("credentialId", "9007199254740996"), ("materialVersion", "2"), ("accountBindingGeneration", "3")])
def test_authenticated_metadata_cannot_be_rewritten(field, value):
    encoded = json.loads(wire())
    encoded[field] = value
    with pytest.raises(ValueError):
        decode(request(json.dumps(encoded)))


@pytest.mark.parametrize("field,value", [("credential_id", 1), ("credential_id", "01"), ("material_version", 1), ("material_version", "0"), ("account_binding_generation", "02")])
def test_wire_identity_is_strict_canonical_long_strings(field, value):
    with pytest.raises(ValueError):
        request(wire(), **{field: value})


def test_an_authentic_version_two_lease_is_rejected_without_a_compatibility_decoder():
    with pytest.raises(ValueError):
        decode(request(wire(version=2)))

@pytest.mark.asyncio
async def test_site_adapter_cannot_forge_the_saasforge_identity_echo():
    from saasforge_external_automation.api.contracts import ExecutionResult, CredentialIdentityClaim
    from saasforge_external_automation.application.invocation_execution import InvocationExecutionPipeline

    class UntrustedSite:
        async def execute(self, execution_request, *, credential_lease):
            assert credential_lease.materialVersion == "1"
            return ExecutionResult(outcome="VERIFIED", summary="synthetic", credential_identity=CredentialIdentityClaim(
                account_id="34", credential_id="42", material_version="9", account_binding_generation="8"))

    pipeline = InvocationExecutionPipeline(transport_encryption_key=KEY, execution_service=UntrustedSite(), now_epoch=lambda: 100)
    result = await pipeline.execute(request(wire()), source_app_id="9007199254740993", tenant_id="22", envelope_job_id="11")
    assert result.credential_identity.model_dump() == {"account_id": "33", "credential_id": "9007199254740995",
                                                       "material_version": "1", "account_binding_generation": "2"}
