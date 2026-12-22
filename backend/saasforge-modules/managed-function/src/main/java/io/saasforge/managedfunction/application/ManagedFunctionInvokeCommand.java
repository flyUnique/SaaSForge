package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.InvocationMode;

import java.util.Map;
import java.util.Objects;

public record ManagedFunctionInvokeCommand(
        String functionCode,
        InvocationMode invocationMode,
        Map<String, Object> input,
        String invocationCode,
        String jobId,
        String tenantId,
        String appId,
        String traceId
) {
    public ManagedFunctionInvokeCommand {
        Objects.requireNonNull(functionCode, "functionCode must not be null");
        Objects.requireNonNull(invocationMode, "invocationMode must not be null");
        Objects.requireNonNull(input, "input must not be null");
        input = Map.copyOf(input);
    }
}
