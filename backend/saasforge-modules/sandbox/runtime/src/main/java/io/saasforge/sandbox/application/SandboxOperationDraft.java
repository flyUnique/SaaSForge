package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxOperation;

import java.util.Objects;

record SandboxOperationDraft(SandboxOperation operation, String requestJson) {

    SandboxOperationDraft {
        Objects.requireNonNull(operation, "operation must not be null");
        if (requestJson == null || requestJson.isBlank()) {
            throw new IllegalArgumentException("requestJson must not be blank");
        }
    }
}
