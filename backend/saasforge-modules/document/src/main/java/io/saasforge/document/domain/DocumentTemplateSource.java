package io.saasforge.document.domain;

import java.util.Objects;

public record DocumentTemplateSource(
        DocumentTemplateSourceType type,
        Long fileTenantId,
        String fileCode,
        String localPath
) {

    public DocumentTemplateSource {
        type = Objects.requireNonNull(type, "type must not be null");
        switch (type) {
            case FILE_ASSET -> {
                Objects.requireNonNull(fileTenantId, "fileTenantId must not be null");
                requireText(fileCode, "fileCode must not be blank");
                if (localPath != null) {
                    throw new IllegalArgumentException("localPath must be null for FILE_ASSET source");
                }
            }
            case LOCAL_PATH -> {
                if (fileTenantId != null || fileCode != null) {
                    throw new IllegalArgumentException("file asset fields must be null for LOCAL_PATH source");
                }
                requireText(localPath, "localPath must not be blank");
            }
        }
    }

    public static DocumentTemplateSource fileAsset(Long fileTenantId, String fileCode) {
        return new DocumentTemplateSource(DocumentTemplateSourceType.FILE_ASSET, fileTenantId, fileCode, null);
    }

    public static DocumentTemplateSource localPath(String localPath) {
        return new DocumentTemplateSource(DocumentTemplateSourceType.LOCAL_PATH, null, null, localPath);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
