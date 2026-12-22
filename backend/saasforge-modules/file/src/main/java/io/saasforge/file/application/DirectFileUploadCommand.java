package io.saasforge.file.application;

import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.io.InputStream;
import java.util.Objects;

public record DirectFileUploadCommand(
        SecurityContext context,
        String filename,
        String contentType,
        Long sizeBytes,
        String checksumSha256,
        String filePurpose,
        String bizType,
        String bizId,
        String bizRole,
        FileVisibility visibility,
        FileSensitivityLevel sensitivityLevel,
        String idempotencyKey,
        InputStream inputStream,
        SystemFileStorageProof storageProof
) {
    public DirectFileUploadCommand(SecurityContext context, String filename, String contentType, Long sizeBytes,
            String checksumSha256, String filePurpose, String bizType, String bizId, String bizRole,
            FileVisibility visibility, FileSensitivityLevel sensitivityLevel, String idempotencyKey, InputStream inputStream) {
        this(context, filename, contentType, sizeBytes, checksumSha256, filePurpose, bizType, bizId, bizRole,
                visibility, sensitivityLevel, idempotencyKey, inputStream, null);
    }

    public DirectFileUploadCommand {
        Objects.requireNonNull(context, "context must not be null");
        if (storageProof != null && context.actor().actorType() != PrincipalType.SYSTEM) {
            throw new IllegalArgumentException("A SYSTEM storage proof requires SYSTEM execution");
        }
        requireText(filename, "filename must not be blank");
        requireText(contentType, "contentType must not be blank");
        contentType = FileContentTypeSupport.normalizeDeclared(contentType);
        Objects.requireNonNull(sizeBytes, "sizeBytes must not be null");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
        requireText(filePurpose, "filePurpose must not be blank");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        requireText(bizRole, "bizRole must not be blank");
        Objects.requireNonNull(visibility, "visibility must not be null");
        Objects.requireNonNull(sensitivityLevel, "sensitivityLevel must not be null");
        Objects.requireNonNull(inputStream, "inputStream must not be null");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
