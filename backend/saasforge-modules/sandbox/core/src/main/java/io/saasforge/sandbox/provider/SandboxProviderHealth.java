package io.saasforge.sandbox.provider;

public record SandboxProviderHealth(boolean healthy, String safeMessage) {

    public SandboxProviderHealth {
        if (safeMessage == null || safeMessage.isBlank()) {
            throw new IllegalArgumentException("safeMessage must not be blank");
        }
    }
}
