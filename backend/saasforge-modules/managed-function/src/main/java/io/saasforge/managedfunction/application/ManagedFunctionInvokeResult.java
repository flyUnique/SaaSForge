package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.ExecutionStatus;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ManagedFunctionInvokeResult(
        ExecutionStatus executionStatus,
        Map<String, Object> output,
        ManagedFunctionError error,
        String runtimeRequestId
) {
    public ManagedFunctionInvokeResult {
        Objects.requireNonNull(executionStatus, "executionStatus must not be null");
        if (executionStatus == ExecutionStatus.COMPLETED) {
            Objects.requireNonNull(output, "output must not be null when completed");
            output = copyAllowingNullValues(output);
        } else if (output != null) {
            output = copyAllowingNullValues(output);
        }
        if (executionStatus == ExecutionStatus.FAILED) {
            Objects.requireNonNull(error, "error must not be null when failed");
        }
    }

    public static ManagedFunctionInvokeResult completed(Map<String, Object> output, String runtimeRequestId) {
        return new ManagedFunctionInvokeResult(ExecutionStatus.COMPLETED, output, null, runtimeRequestId);
    }

    public static ManagedFunctionInvokeResult failed(ManagedFunctionError error, String runtimeRequestId) {
        return new ManagedFunctionInvokeResult(ExecutionStatus.FAILED, null, error, runtimeRequestId);
    }

    public static ManagedFunctionInvokeResult accepted(String runtimeRequestId) {
        return new ManagedFunctionInvokeResult(ExecutionStatus.ACCEPTED, null, null, runtimeRequestId);
    }

    /**
     * JSON objects may contain explicit nulls (e.g. Python {@code model_dump}).
     * {@link Map#copyOf} rejects null values, so use an unmodifiable LinkedHashMap instead.
     */
    private static Map<String, Object> copyAllowingNullValues(Map<String, Object> source) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }

    public record ManagedFunctionError(String code, String message, boolean retryable) {
        public ManagedFunctionError {
            Objects.requireNonNull(code, "code must not be null");
            Objects.requireNonNull(message, "message must not be null");
        }
    }
}
