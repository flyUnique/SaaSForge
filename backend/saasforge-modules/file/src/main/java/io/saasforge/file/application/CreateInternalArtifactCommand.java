package io.saasforge.file.application;

import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.security.AppContext;

import java.io.InputStream;
import java.util.Objects;

public record CreateInternalArtifactCommand(
        Long tenantId,
        ExpectedFileBinding targetBinding,
        String contentType,
        long sizeBytes,
        String checksumSha256,
        InputStream content,
        String idempotencyKey,
        AppContext appContext,
        String executionReference,
        SystemFileStorageProof storageProof,
        String storagePurpose
) {
    public CreateInternalArtifactCommand(Long tenantId, ExpectedFileBinding targetBinding, String contentType, long sizeBytes,
            String checksumSha256, InputStream content, String idempotencyKey, AppContext appContext, String executionReference) {
        this(tenantId, targetBinding, contentType, sizeBytes, checksumSha256, content, idempotencyKey, appContext,
                executionReference, null, null);
    }

    public CreateInternalArtifactCommand {
        Objects.requireNonNull(appContext, "appContext must not be null");
        if (storageProof == null ? storagePurpose != null : storagePurpose == null || storagePurpose.isBlank()) {
            throw new IllegalArgumentException("storage proof and purpose must be supplied together");
        }
        if (executionReference == null || executionReference.isBlank()) {
            throw new IllegalArgumentException("executionReference must not be blank");
        }
    }
}
