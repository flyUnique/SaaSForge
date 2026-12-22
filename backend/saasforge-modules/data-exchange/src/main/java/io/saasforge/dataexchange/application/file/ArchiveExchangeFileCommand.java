package io.saasforge.dataexchange.application.file;

import io.saasforge.dataexchange.application.export.ExportFileAttempt;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;

import java.nio.file.Path;
import java.util.Objects;

public record ArchiveExchangeFileCommand(
        Long sourceAppId,
        Long tenantId,
        String bizType,
        String bizId,
        ExchangeFileRole role,
        String filename,
        String contentType,
        long sizeBytes,
        String checksumSha256,
        Path path,
        FileVisibility visibility,
        FileSensitivityLevel sensitivityLevel,
        ExportFileAttempt exportAttempt
) {
    public ArchiveExchangeFileCommand(Long sourceAppId, Long tenantId, String bizType, String bizId, ExchangeFileRole role,
            String filename, String contentType, long sizeBytes, String checksumSha256, Path path,
            FileVisibility visibility, FileSensitivityLevel sensitivityLevel) {
        this(sourceAppId, tenantId, bizType, bizId, role, filename, contentType, sizeBytes, checksumSha256, path,
                visibility, sensitivityLevel, null);
    }

    public ArchiveExchangeFileCommand {
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        if (sourceAppId <= 0) {
            throw new IllegalArgumentException("sourceAppId must be positive");
        }
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        Objects.requireNonNull(role, "role must not be null");
        requireText(filename, "filename must not be blank");
        requireText(contentType, "contentType must not be blank");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
        requireText(checksumSha256, "checksumSha256 must not be blank");
        Objects.requireNonNull(path, "path must not be null");
        Objects.requireNonNull(visibility, "visibility must not be null");
        Objects.requireNonNull(sensitivityLevel, "sensitivityLevel must not be null");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
