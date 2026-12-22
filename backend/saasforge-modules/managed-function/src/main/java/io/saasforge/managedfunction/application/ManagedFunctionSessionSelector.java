package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.port.ManagedFunctionSessionAuthority;

import java.time.Instant;

public record ManagedFunctionSessionSelector(
        ManagedFunctionTargetSnapshot target,
        String bindingDigest,
        String providerSessionId,
        Instant deadline,
        long generation,
        long fencingToken,
        ManagedFunctionSessionAuthority authority
) {

    public ManagedFunctionSessionSelector(ManagedFunctionTargetSnapshot target, String bindingDigest, String providerSessionId,
            Instant deadline, long generation, long fencingToken) {
        this(target, bindingDigest, providerSessionId, deadline, generation, fencingToken, null);
    }

    public ManagedFunctionSessionSelector {
        if (target == null) {
            throw new IllegalArgumentException("target is required");
        }
        bindingDigest = required(bindingDigest, "bindingDigest");
        providerSessionId = optionalSessionId(providerSessionId);
        if (deadline == null) {
            throw new IllegalArgumentException("deadline is required");
        }
        if (generation <= 0 || fencingToken <= 0) {
            throw new IllegalArgumentException("generation and fencingToken must be positive");
        }
    }

    public String requireProviderSessionId() {
        if (providerSessionId == null) {
            throw new IllegalArgumentException("providerSessionId is required for this operation");
        }
        return providerSessionId;
    }

    private static String optionalSessionId(String value) {
        if (value == null) {
            return null;
        }
        value = required(value, "providerSessionId");
        if (value.length() > 256 || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("providerSessionId is invalid");
        }
        return value;
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(field + " is required and must not be padded");
        }
        return value;
    }

    @Override
    public String toString() {
        return "ManagedFunctionSessionSelector[target=" + target.code()
                + ", providerSessionId=" + (providerSessionId == null ? "absent" : "[REDACTED]")
                + ", generation=" + generation + ", fencingToken=" + fencingToken + "]";
    }
}
