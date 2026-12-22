from dataclasses import dataclass
from typing import Any

from saasforge_external_automation.api.contracts import ExecutionRequest
from saasforge_external_automation.security.credential_lease import CredentialLease


@dataclass(frozen=True)
class OperationExecutionContext:
    request: ExecutionRequest
    parameters: dict[str, Any]
    credential_lease: CredentialLease | None = None
