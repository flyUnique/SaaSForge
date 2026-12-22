package io.saasforge.sandbox.port;

public record SandboxProviderCredentialReference(String code) {

    public SandboxProviderCredentialReference {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("code must not be blank");
        }
        code = code.trim();
    }
}
