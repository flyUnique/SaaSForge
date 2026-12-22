import base64
import json
from typing import Literal

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from pydantic import BaseModel, ConfigDict, Field, ValidationError, field_validator

from saasforge_external_automation.api.contracts import ExecutionRequest
from saasforge_external_automation.security.identifiers import require_positive_id


def require_execution_bindings(request: ExecutionRequest, *, source_app_id: str, tenant_id: str, envelope_job_id: str) -> None:
    require_positive_id(source_app_id)
    require_positive_id(tenant_id)
    if require_positive_id(envelope_job_id) != require_positive_id(request.job_id):
        raise ValueError("execution task does not match its trusted envelope")


class _LeaseMetadata(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    jobId: str
    accountId: str
    sourceAppId: str
    tenantId: str
    credentialId: str
    materialVersion: str
    accountBindingGeneration: str
    expiresAtEpochSecond: int = Field(ge=1)
    nonce: str = Field(min_length=16, max_length=128)

    @field_validator("jobId", "accountId", "sourceAppId", "tenantId", "credentialId", "materialVersion", "accountBindingGeneration")
    @classmethod
    def validate_reference(cls, value: str) -> str:
        return require_positive_id(value)


class CredentialLease(_LeaseMetadata):
    """In-memory secret material and public bindings; secret fields are omitted from repr."""

    credentialJson: str = Field(min_length=2, max_length=131_072, repr=False)
    checkpoint: str | None = Field(default=None, max_length=65_536, repr=False)
    mfaCode: str | None = Field(default=None, max_length=64, repr=False)


class _LeaseTransport(_LeaseMetadata):
    version: Literal[3]
    secretCiphertext: str = Field(min_length=32, max_length=196_608, repr=False)

    @field_validator("version", mode="before")
    @classmethod
    def validate_version(cls, value: object) -> int:
        if type(value) is not int or value != 3:
            raise ValueError("credential lease requires integer version 3")
        return value


class _LeaseSecrets(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    credentialJson: str = Field(min_length=2, max_length=131_072, repr=False)
    checkpoint: str | None = Field(default=None, max_length=65_536, repr=False)
    mfaCode: str | None = Field(default=None, max_length=64, repr=False)


def decrypt_and_validate_lease(request: ExecutionRequest, base64_key: str, now_epoch: int, *,
                               source_app_id: str, tenant_id: str, envelope_job_id: str) -> CredentialLease:
    """Read public metadata and decrypt only credentials, binding them to metadata and outer request."""
    try:
        require_execution_bindings(request, source_app_id=source_app_id, tenant_id=tenant_id, envelope_job_id=envelope_job_id)
        binding = request.credential_binding
        if binding is None:
            raise ValueError("credential lease binding is missing")
        key = base64.b64decode(base64_key, validate=True)
        if len(key) != 32:
            raise ValueError("invalid key length")
        transport = _LeaseTransport.model_validate_json(binding.credential_lease)
        metadata = transport.model_dump(exclude={"secretCiphertext"})
        aad = json.dumps(metadata, sort_keys=True, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        iv_part, encrypted_part = transport.secretCiphertext.split(".", 1)
        iv = _urlsafe_decode(iv_part)
        if len(iv) != 12:
            raise ValueError("invalid nonce length")
        plaintext = AESGCM(key).decrypt(iv, _urlsafe_decode(encrypted_part), aad)
        secrets = _LeaseSecrets.model_validate_json(plaintext)
        lease = CredentialLease.model_validate(
            {**{name: value for name, value in metadata.items() if name != "version"}, **secrets.model_dump()}
        )
    except (ValueError, ValidationError, InvalidTag):
        raise ValueError("credential lease is invalid") from None
    if lease.expiresAtEpochSecond <= now_epoch:
        raise ValueError("credential lease is expired")
    if (
        lease.jobId != request.job_id
        or lease.jobId != envelope_job_id
        or lease.sourceAppId != source_app_id
        or lease.tenantId != tenant_id
        or lease.accountId != binding.account_id
        or lease.credentialId != binding.credential_id
        or lease.materialVersion != binding.material_version
        or lease.accountBindingGeneration != binding.account_binding_generation
        or lease.nonce != request.nonce
    ):
        raise ValueError("credential lease binding is invalid")
    return lease


def _urlsafe_decode(value: str) -> bytes:
    return base64.urlsafe_b64decode(value + "=" * (-len(value) % 4))
