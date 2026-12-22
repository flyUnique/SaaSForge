package io.saasforge.sandbox.provider;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.Function;

public final class SandboxProviderSessionMaterial implements AutoCloseable {

    private final String format;
    private final String digest;
    private final java.util.Set<String> credentialFields;
    private byte[] canonicalPayload;

    public SandboxProviderSessionMaterial(String format, byte[] canonicalPayload, String digest, java.util.Set<String> credentialFields) {
        if (Objects.requireNonNull(format, "format must not be null").isBlank()) {
            throw new IllegalArgumentException("format is blank");
        }
        if (!Objects.requireNonNull(digest, "digest must not be null").matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException("invalid digest");
        }
        byte[] source = Objects.requireNonNull(canonicalPayload, "canonicalPayload must not be null");
        if (source.length == 0) {
            throw new IllegalArgumentException("session material is empty");
        }
        this.credentialFields = java.util.Set.copyOf(Objects.requireNonNull(credentialFields, "credentialFields"));
        this.credentialFields.forEach(field -> {
            if (field.isBlank()) throw new IllegalArgumentException("credentialField is blank");
        });
        this.format = format;
        this.digest = digest;
        this.canonicalPayload = source.clone();
    }

    public String format() {
        return format;
    }

    public java.util.Set<String> credentialFields() {
        return credentialFields;
    }

    public String digest() {
        return digest;
    }

    public synchronized <T> T use(Function<byte[], T> action) {
        Objects.requireNonNull(action, "action must not be null");
        if (canonicalPayload == null) {
            throw new IllegalStateException("session material is closed");
        }
        byte[] copy = canonicalPayload.clone();
        try {
            return action.apply(copy);
        } finally {
            Arrays.fill(copy, (byte) 0);
        }
    }

    @Override
    public synchronized void close() {
        if (canonicalPayload != null) {
            Arrays.fill(canonicalPayload, (byte) 0);
        }
        canonicalPayload = null;
    }

    @Override
    public String toString() {
        return "SandboxProviderSessionMaterial[REDACTED]";
    }
}
