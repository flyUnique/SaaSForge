package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

public record FunctionDefinition(
        String functionCode,
        Set<InvocationMode> allowedModes,
        Set<ManagedFunctionTransport> allowedTransports,
        Duration timeout,
        int maxInputBytes,
        int maxOutputBytes,
        Predicate<Map<String, Object>> inputValidator,
        Predicate<Map<String, Object>> outputValidator,
        boolean requiresBoundBearerGrant
) {
    public FunctionDefinition(String functionCode, Set<InvocationMode> allowedModes, Set<ManagedFunctionTransport> allowedTransports,
            Duration timeout, int maxInputBytes, int maxOutputBytes, Predicate<Map<String, Object>> inputValidator,
            Predicate<Map<String, Object>> outputValidator) {
        this(functionCode, allowedModes, allowedTransports, timeout, maxInputBytes, maxOutputBytes, inputValidator, outputValidator, false);
    }

    public FunctionDefinition {
        Objects.requireNonNull(functionCode, "functionCode must not be null");
        if (functionCode.isBlank()) {
            throw new IllegalArgumentException("functionCode must not be blank");
        }
        Objects.requireNonNull(allowedModes, "allowedModes must not be null");
        if (allowedModes.isEmpty()) {
            throw new IllegalArgumentException("allowedModes must not be empty");
        }
        Objects.requireNonNull(allowedTransports, "allowedTransports must not be null");
        if (allowedTransports.isEmpty()) {
            throw new IllegalArgumentException("allowedTransports must not be empty");
        }
        Objects.requireNonNull(timeout, "timeout must not be null");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        if (maxInputBytes < 1) {
            throw new IllegalArgumentException("maxInputBytes must be at least 1");
        }
        if (maxOutputBytes < 1) {
            throw new IllegalArgumentException("maxOutputBytes must be at least 1");
        }
        if (requiresBoundBearerGrant && (!allowedModes.equals(Set.of(InvocationMode.SYNC))
                || !allowedTransports.equals(Set.of(ManagedFunctionTransport.DIRECT_HTTP)))) {
            throw new IllegalArgumentException("bound Bearer functions require synchronous Direct HTTP");
        }
        Objects.requireNonNull(inputValidator, "inputValidator must not be null");
        Objects.requireNonNull(outputValidator, "outputValidator must not be null");
        allowedModes = Set.copyOf(allowedModes);
        allowedTransports = Set.copyOf(allowedTransports);
    }
}
