package io.saasforge.sandbox.provider;

import java.util.Arrays;
import java.util.Objects;

public record SandboxPreparedProviderBinding(
        String providerCode,
        String protocolVersion,
        String format,
        byte[] canonicalPayload,
        String digest,
        String providerScopeTag,
        java.util.Set<String> credentialFields
) {

    public SandboxPreparedProviderBinding {
        providerCode = requireText(providerCode, "providerCode");
        protocolVersion = requireText(protocolVersion, "protocolVersion");
        format = requireText(format, "format");
        byte[] payload = Objects.requireNonNull(canonicalPayload, "canonicalPayload must not be null");
        if (payload.length == 0) {
            throw new IllegalArgumentException("canonicalPayload must not be empty");
        }
        canonicalPayload = payload.clone();
        digest = requireDigest(digest, "digest");
        providerScopeTag = requireText(providerScopeTag, "providerScopeTag");
        credentialFields = java.util.Set.copyOf(Objects.requireNonNull(credentialFields, "credentialFields"));
        credentialFields.forEach(field -> requireText(field, "credentialField"));
    }

    @Override
    public byte[] canonicalPayload() {
        return canonicalPayload.clone();
    }

    @Override
    public boolean equals(Object candidate) {
        if (this == candidate) {
            return true;
        }
        if (!(candidate instanceof SandboxPreparedProviderBinding that)) {
            return false;
        }
        return providerCode.equals(that.providerCode)
                && protocolVersion.equals(that.protocolVersion)
                && format.equals(that.format)
                && Arrays.equals(canonicalPayload, that.canonicalPayload)
                && digest.equals(that.digest)
                && providerScopeTag.equals(that.providerScopeTag)
                && credentialFields.equals(that.credentialFields);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(providerCode, protocolVersion, format, digest, providerScopeTag, credentialFields);
        result = 31 * result + Arrays.hashCode(canonicalPayload);
        return result;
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
