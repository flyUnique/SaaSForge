package io.saasforge.file.application;

import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.security.AppContext;

import java.util.Objects;

/** Trusted scope for a system file operation. The business requester remains on the owning execution. */
public record InternalFileExecutionContext(
        AppContext appContext,
        String executionReference,
        SystemFileStorageProof storageProof
) {

    public InternalFileExecutionContext(AppContext appContext, String executionReference) {
        this(appContext, executionReference, null);
    }

    public InternalFileExecutionContext {
        appContext = Objects.requireNonNull(appContext, "appContext must not be null");
        if (appContext.appId() < 1) {
            throw new IllegalArgumentException("appContext appId must be positive");
        }
        if (executionReference == null || executionReference.isBlank()) {
            throw new IllegalArgumentException("executionReference must not be blank");
        }
        executionReference = executionReference.trim();
        if (executionReference.length() > 128
                || !executionReference.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")) {
            throw new IllegalArgumentException("executionReference must be a code token");
        }
    }
}
