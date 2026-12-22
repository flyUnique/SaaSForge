from saasforge_external_automation.api.contracts import InvocationMode, ManagedExecutionStatus, ManagedInvocationEnvelope
from saasforge_external_automation.application.function_handler import ManagedFunctionHandler, managed_result_response


class DemoEchoFunctionHandler(ManagedFunctionHandler):
    function_code = "demo.echo"

    async def handle(
        self,
        envelope: ManagedInvocationEnvelope,
        runtime_request_id: str | None,
    ) -> tuple[int, dict[str, object]]:
        if envelope.invocation_mode is InvocationMode.ASYNC:
            return 400, {"code": "MODE_NOT_ALLOWED", "message": "demo.echo does not support ASYNC invocation"}
        return 200, managed_result_response(
            envelope,
            runtime_request_id,
            ManagedExecutionStatus.COMPLETED,
            output=dict(envelope.input),
        )
