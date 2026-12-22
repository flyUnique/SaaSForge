package io.saasforge.sandbox.core.runtime;

public class SandboxOperationNotFoundException extends SandboxException {

    public SandboxOperationNotFoundException(Long operationId) {
        super(new SandboxError(
                "SANDBOX_OPERATION_NOT_FOUND",
                SandboxErrorCategory.PERMANENT,
                "sandbox operation is not found: " + operationId,
                false
        ));
    }
}
