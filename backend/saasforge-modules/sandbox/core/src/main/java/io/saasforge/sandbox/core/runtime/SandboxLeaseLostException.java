package io.saasforge.sandbox.core.runtime;

public class SandboxLeaseLostException extends SandboxException {

    public SandboxLeaseLostException(String safeMessage) {
        super(new SandboxError(
                "SANDBOX_LEASE_LOST",
                SandboxErrorCategory.LEASE_LOST,
                safeMessage,
                false
        ));
    }
}
