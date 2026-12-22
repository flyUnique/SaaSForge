package io.saasforge.sandbox.sessionruntime;

import java.util.Locale;
import java.util.Set;

public final class SandboxFunctionRuntimeHeader {

    private static final Set<String> RESERVED = Set.of(
            "host",
            "content-length",
            "transfer-encoding",
            "connection"
    );

    public enum Purpose {
        AUTHORIZATION,
        SESSION_AFFINITY,
        SIGNED_ACCESS
    }

    private final String name;
    private final String value;
    private final Purpose purpose;

    private SandboxFunctionRuntimeHeader(String name, String value, Purpose purpose) {
        if (name == null || !name.matches("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")) {
            throw new IllegalArgumentException("runtime header name is invalid");
        }
        String lowerName = name.toLowerCase(Locale.ROOT);
        if (RESERVED.contains(lowerName)) {
            throw new IllegalArgumentException("runtime header is reserved: " + name);
        }
        if (value == null || value.isBlank() || value.length() > 8192
                || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("runtime header value is invalid");
        }
        if (purpose == Purpose.AUTHORIZATION && !"authorization".equals(lowerName)) {
            throw new IllegalArgumentException("authorization purpose requires Authorization header");
        }
        if (purpose != Purpose.AUTHORIZATION && "authorization".equals(lowerName)) {
            throw new IllegalArgumentException("Authorization header requires authorization purpose");
        }
        this.name = name;
        this.value = value;
        this.purpose = java.util.Objects.requireNonNull(purpose, "purpose must not be null");
    }

    public static SandboxFunctionRuntimeHeader authorization(String value) {
        return new SandboxFunctionRuntimeHeader("Authorization", value, Purpose.AUTHORIZATION);
    }

    public static SandboxFunctionRuntimeHeader sessionAffinity(String name, String value) {
        return new SandboxFunctionRuntimeHeader(name, value, Purpose.SESSION_AFFINITY);
    }

    public static SandboxFunctionRuntimeHeader signedAccess(String name, String value) {
        return new SandboxFunctionRuntimeHeader(name, value, Purpose.SIGNED_ACCESS);
    }

    public String name() {
        return name;
    }

    public Purpose purpose() {
        return purpose;
    }

    String sensitiveValue() {
        return value;
    }

    @Override
    public String toString() {
        return "SandboxFunctionRuntimeHeader[name=" + name + ", value=[REDACTED], purpose=" + purpose + "]";
    }
}
