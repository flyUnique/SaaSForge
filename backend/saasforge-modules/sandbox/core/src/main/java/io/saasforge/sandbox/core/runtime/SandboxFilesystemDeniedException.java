package io.saasforge.sandbox.core.runtime;

public class SandboxFilesystemDeniedException extends SandboxException {

    public SandboxFilesystemDeniedException(String safeMessage) {
        super(new SandboxError(
                "SANDBOX_FILESYSTEM_DENIED",
                SandboxErrorCategory.PERMANENT,
                safeMessage,
                false
        ));
    }
}
