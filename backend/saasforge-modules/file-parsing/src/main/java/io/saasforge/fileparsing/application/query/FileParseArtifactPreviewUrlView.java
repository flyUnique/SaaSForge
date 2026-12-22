package io.saasforge.fileparsing.application.query;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;

public record FileParseArtifactPreviewUrlView(
        Long requestId,
        Long artifactId,
        String fileCode,
        URI url,
        String filename,
        String contentType,
        Instant expiresAt
) {

    public FileParseArtifactPreviewUrlView {
        requestId = Objects.requireNonNull(requestId, "requestId must not be null");
        artifactId = Objects.requireNonNull(artifactId, "artifactId must not be null");
        fileCode = requireText(fileCode, "fileCode");
        url = Objects.requireNonNull(url, "url must not be null");
        filename = requireText(filename, "filename");
        contentType = requireText(contentType, "contentType");
        expiresAt = Objects.requireNonNull(expiresAt, "expiresAt must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
