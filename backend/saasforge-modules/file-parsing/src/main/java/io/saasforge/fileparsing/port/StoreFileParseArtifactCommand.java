package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseStorageProof.OwnedOutput;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;

import java.util.Arrays;
import java.util.Objects;

public record StoreFileParseArtifactCommand(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        FileParseArtifactRole artifactRole,
        String contentType,
        byte[] bytes,
        String idempotencyKey,
        OwnedOutput storageProof
) {
    public StoreFileParseArtifactCommand(Long tenantId, Long sourceAppId, Long requestId,
            FileParseArtifactRole artifactRole, String contentType, byte[] bytes, String idempotencyKey) {
        this(tenantId, sourceAppId, requestId, artifactRole, contentType, bytes, idempotencyKey, null);
    }

    public StoreFileParseArtifactCommand {
        requireId(tenantId, "tenantId");
        requireId(sourceAppId, "sourceAppId");
        requireId(requestId, "requestId");
        artifactRole = Objects.requireNonNull(artifactRole, "artifactRole must not be null");
        contentType = requireText(contentType, "contentType");
        bytes = Arrays.copyOf(requireBytes(bytes), bytes.length);
        idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
        if (storageProof != null && (artifactRole != storageProof.role()
                || !storageProof.execution().tenantId().equals(tenantId) || !storageProof.execution().sourceAppId().equals(sourceAppId)
                || !storageProof.execution().requestId().equals(requestId) || !storageProof.idempotencyKey().equals(idempotencyKey)
                || storageProof.sizeBytes() != bytes.length))
            throw new IllegalArgumentException("FileParse output scope differs");
    }

    @Override
    public byte[] bytes() {
        return Arrays.copyOf(bytes, bytes.length);
    }

    private static void requireId(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static byte[] requireBytes(byte[] value) {
        if (value == null) {
            throw new IllegalArgumentException("bytes must not be null");
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
