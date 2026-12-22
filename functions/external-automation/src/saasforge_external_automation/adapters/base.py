from abc import ABC, abstractmethod

from saasforge_external_automation.api.contracts import ExecutionResult
from saasforge_external_automation.application.context import OperationExecutionContext


class SiteOperationAdapter(ABC):
    """A provider operation adapter; implementations must not log credentials."""

    @abstractmethod
    async def execute(self, context: OperationExecutionContext) -> ExecutionResult:
        raise NotImplementedError


SiteAdapter = SiteOperationAdapter
