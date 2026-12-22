package io.saasforge.sandbox.port;

public record SandboxProtectedProviderSession(
        String payload,
        String bindingDigest,
        String materialFormat,
        String sessionDigest,
        long fencingToken
) {

    public SandboxProtectedProviderSession {
        payload = requireText(payload, "payload");
        bindingDigest = requireDigest(bindingDigest, "bindingDigest");
        materialFormat = requireText(materialFormat, "materialFormat");
        sessionDigest = requireDigest(sessionDigest, "sessionDigest");
        if (fencingToken < 0) {
            throw new IllegalArgumentException("fencingToken must be non-negative");
        }
    }

    @Override
    public String toString() {
        return "SandboxProtectedProviderSession[payload=[REDACTED]]";
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String requireDigest(String value, String name) {
        String text = requireText(value, name);
        if (!text.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return text;
    }
}
