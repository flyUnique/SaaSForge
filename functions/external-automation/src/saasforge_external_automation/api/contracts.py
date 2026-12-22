from datetime import datetime
from enum import StrEnum
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator
from saasforge_external_automation.security.identifiers import require_positive_id


class ExecutionOutcome(StrEnum):
    VERIFIED = "VERIFIED"
    SUCCEEDED = "SUCCEEDED"
    PARTIAL_SUCCEEDED = "PARTIAL_SUCCEEDED"
    MFA_REQUIRED = "MFA_REQUIRED"
    CAPTCHA_REQUIRED = "CAPTCHA_REQUIRED"
    AUTHENTICATION_FAILED = "AUTHENTICATION_FAILED"
    RETRYABLE_FAILURE = "RETRYABLE_FAILURE"
    PERMANENT_FAILURE = "PERMANENT_FAILURE"
    MANUAL_REQUIRED = "MANUAL_REQUIRED"


class OperationType(StrEnum):
    READ_COLLECTION = "READ_COLLECTION"
    READ_DETAIL = "READ_DETAIL"
    WRITE_SUBMIT = "WRITE_SUBMIT"
    VERIFY_ACCOUNT = "VERIFY_ACCOUNT"


class CaptchaMode(StrEnum):
    MANUAL_REQUIRED = "MANUAL_REQUIRED"
    AUTO_SOLVE = "AUTO_SOLVE"
    FAIL_FAST = "FAIL_FAST"


class ReturnMode(StrEnum):
    INLINE = "INLINE"
    ARTIFACT = "ARTIFACT"
    INLINE_AND_ARTIFACT = "INLINE_AND_ARTIFACT"


class InvocationMode(StrEnum):
    SYNC = "SYNC"
    ASYNC = "ASYNC"


class CredentialIdentityClaim(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    account_id: str
    credential_id: str
    material_version: str
    account_binding_generation: str

    @field_validator("account_id", "credential_id", "material_version", "account_binding_generation")
    @classmethod
    def validate_identity(cls, value: str) -> str:
        return require_positive_id(value)


class CredentialBinding(CredentialIdentityClaim):
    credential_lease: str = Field(min_length=32, max_length=196_608, repr=False)


class ExecutionOptions(BaseModel):
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)

    captchaMode: CaptchaMode = CaptchaMode.AUTO_SOLVE
    timeoutSeconds: int = Field(default=60, ge=1, le=180)
    returnMode: ReturnMode = ReturnMode.INLINE


class ExecutionRequest(BaseModel):
    """Signed transport model for one controlled site operation."""

    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)

    job_id: str = Field(min_length=1, max_length=64)
    site_code: str = Field(min_length=1, max_length=64)
    operation_code: str = Field(default="account.verify", min_length=1, max_length=96)
    operation_version: str = Field(default="v1", min_length=1, max_length=16)
    operation_type: OperationType = OperationType.VERIFY_ACCOUNT
    credential_binding: CredentialBinding | None = None
    nonce: str = Field(min_length=16, max_length=128)
    parameters: dict[str, Any] = Field(default_factory=dict)
    execution_options: ExecutionOptions = Field(default_factory=ExecutionOptions)

    @field_validator("parameters")
    @classmethod
    def validate_parameters(cls, value: dict[str, Any]) -> dict[str, Any]:
        if not isinstance(value, dict):
            raise ValueError("parameters must be an object")
        if len(str(value)) > 32_768:
            raise ValueError("parameters is too large")
        return value

class WritebackContext(BaseModel):
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)

    base_url: str = Field(min_length=1, max_length=2048)
    token: str = Field(min_length=32, max_length=8192, repr=False)
    expires_at: datetime


class ManagedWriteback(BaseModel):
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)

    base_url: str = Field(alias="baseUrl", min_length=1, max_length=512)
    token: str = Field(min_length=1, max_length=4096, repr=False)
    expires_at: datetime = Field(alias="expiresAt")

    def to_writeback_context(self) -> WritebackContext:
        return WritebackContext(
            base_url=self.base_url,
            token=self.token,
            expires_at=self.expires_at,
        )


class ManagedExecutionStatus(StrEnum):
    COMPLETED = "COMPLETED"
    FAILED = "FAILED"
    ACCEPTED = "ACCEPTED"


class ManagedResultError(BaseModel):
    model_config = ConfigDict(extra="forbid")

    code: str = Field(min_length=1, max_length=96)
    message: str = Field(min_length=1, max_length=1024)
    retryable: bool


class ManagedInvocationEnvelope(BaseModel):
    """Managed-function invocation envelope (camelCase on the wire)."""

    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)

    schema_version: Literal["v1"] = Field(alias="schemaVersion")
    function_code: str = Field(alias="functionCode", min_length=1, max_length=128)
    invocation_code: str = Field(alias="invocationCode", min_length=16, max_length=128)
    invocation_mode: InvocationMode = Field(alias="invocationMode")
    job_id: str = Field(alias="jobId", min_length=1, max_length=64)
    tenant_id: str | None = Field(default=None, alias="tenantId", max_length=64)
    app_id: str | None = Field(default=None, alias="appId", max_length=64)
    trace_id: str | None = Field(default=None, alias="traceId", max_length=128)
    issued_at: datetime = Field(alias="issuedAt")
    expires_at: datetime = Field(alias="expiresAt")
    input: dict[str, Any]
    writeback: ManagedWriteback | None = None

    @model_validator(mode="after")
    def validate_writeback_requirement(self) -> "ManagedInvocationEnvelope":
        if self.invocation_mode is InvocationMode.SYNC and self.writeback is not None:
            raise ValueError("writeback is only allowed for async invocation")
        return self

class ManagedResultEnvelope(BaseModel):
    """Managed-function result envelope (camelCase on the wire)."""

    model_config = ConfigDict(extra="forbid", populate_by_name=True)

    schema_version: Literal["v1"] = Field(default="v1", alias="schemaVersion")
    function_code: str = Field(alias="functionCode", min_length=1, max_length=128)
    invocation_code: str = Field(alias="invocationCode", min_length=16, max_length=128)
    execution_status: ManagedExecutionStatus = Field(alias="executionStatus")
    runtime_request_id: str | None = Field(default=None, alias="runtimeRequestId", max_length=128)
    output: dict[str, Any] | None = None
    error: ManagedResultError | None = None


class ExecutionArtifact(BaseModel):
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)

    artifactType: str = Field(min_length=1, max_length=64)
    artifactRef: str = Field(min_length=1, max_length=512)
    mediaType: str | None = Field(default=None, max_length=128)
    itemCount: int | None = Field(default=None, ge=0)


class ExecutionResult(BaseModel):
    """Only safe state summaries and raw public structured data are returned."""

    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)

    outcome: ExecutionOutcome
    summary: str = Field(min_length=1, max_length=512)
    site_code: str | None = Field(default=None, max_length=64)
    operation_code: str | None = Field(default=None, max_length=96)
    operation_version: str | None = Field(default=None, max_length=16)
    schema_version: str | None = Field(default=None, max_length=128)
    data: dict[str, Any] = Field(default_factory=dict)
    artifacts: list[ExecutionArtifact] = Field(default_factory=list)
    warnings: list[str] = Field(default_factory=list, max_length=20)
    checkpoint: str | None = Field(default=None, max_length=65_536)
    message: str | None = Field(default=None, max_length=512)
    credential_identity: CredentialIdentityClaim | None = None
