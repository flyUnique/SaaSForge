package io.saasforge.sandbox.core.runtime;

public class SandboxProtocolException extends SandboxException {

    public SandboxProtocolException(String safeMessage) {
        super(new SandboxError(
                "SANDBOX_PROTOCOL_ERROR",
                SandboxErrorCategory.PERMANENT,
                safeMessage,
                false
        ));
    }
}
