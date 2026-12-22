package io.saasforge.sandbox.core.runtime;

public class SandboxProviderUnavailableException extends SandboxException {

    public SandboxProviderUnavailableException(String providerCode) {
        super(new SandboxError(
                "SANDBOX_PROVIDER_UNAVAILABLE",
                SandboxErrorCategory.PERMANENT,
                "sandbox provider is unavailable: " + providerCode,
                false
        ));
    }
}
