from collections.abc import Callable
from dataclasses import dataclass
from typing import Any

from saasforge_external_automation.adapters.base import SiteOperationAdapter
from saasforge_external_automation.api.contracts import OperationType


@dataclass(frozen=True)
class OperationDefinition:
    site_code: str
    operation_code: str
    operation_version: str
    operation_type: OperationType
    adapter_factory: Callable[[], SiteOperationAdapter]
    credential_required: bool
    captcha_auto_solve_allowed: bool = False
    max_page_size: int = 100
    max_pages: int = 1
    # Generic receipts cannot undo a crash after an external side effect; write operations must expose
    # an external idempotency key or reconciliation strategy before the adapter is allowed to submit.
    external_idempotency_strategy: Callable[[str], dict[str, Any]] | None = None

    def __post_init__(self) -> None:
        if self.operation_type is OperationType.WRITE_SUBMIT and self.external_idempotency_strategy is None:
            raise ValueError("WRITE_SUBMIT operation requires external idempotency strategy")

    def external_idempotency_payload(self, invocation_code: str) -> dict[str, Any]:
        if self.external_idempotency_strategy is None:
            return {}
        return dict(self.external_idempotency_strategy(invocation_code))


class OperationRegistry:
    def __init__(self, definitions: list[OperationDefinition]) -> None:
        self._definitions = {
            (definition.site_code, definition.operation_code, definition.operation_version): definition
            for definition in definitions
        }

    def find(self, site_code: str, operation_code: str, operation_version: str) -> OperationDefinition | None:
        return self._definitions.get((site_code, operation_code, operation_version))


def default_operation_registry() -> OperationRegistry:
    return OperationRegistry([])
