package io.saasforge.sandbox.application;

import io.saasforge.sandbox.port.SandboxInlineInputWrite;

public interface SandboxGateway {

    SandboxInstanceView create(CreateSandboxCommand command);

    default InlineExecutionCreation createForInlineExecution(CreateSandboxCommand command) {
        throw new UnsupportedOperationException("Sandbox inline execution creation is unavailable");
    }

    record InlineExecutionCreation(SandboxInstanceView sandbox, boolean created) { }

    default boolean supportsSelectedCreation() {
        return false;
    }

    default SandboxInstanceView createSelected(CreateSandboxCommand command, SandboxMetadataSelection selection) {
        throw new UnsupportedOperationException("Sandbox gateway does not support frozen metadata selection");
    }

    SandboxInstanceView inspect(InspectSandboxCommand command);

    SandboxInstanceView renew(RenewSandboxCommand command);

    SandboxInstanceView pause(PauseSandboxCommand command);

    SandboxInstanceView resume(ResumeSandboxCommand command);

    SandboxProcessView startProcess(StartSandboxProcessCommand command);

    default SandboxProcessView recoverAcceptedProcessStart(StartSandboxProcessCommand command) {
        throw new UnsupportedOperationException("Sandbox accepted process recovery is unavailable");
    }

    SandboxOperationView operate(SandboxOperationCommand command);

    default SandboxOperationView writeInlineInput(SandboxOperationCommand command, SandboxInlineInputWrite input) {
        throw new UnsupportedOperationException("Sandbox managed input write is unavailable");
    }

    SandboxOperationResultView operationResult(QuerySandboxOperationResultCommand command);

    SandboxInstanceView requestTerminate(RequestSandboxTerminateCommand command);

    SandboxOperationView reconcile(ReconcileSandboxOperationCommand command);
}
