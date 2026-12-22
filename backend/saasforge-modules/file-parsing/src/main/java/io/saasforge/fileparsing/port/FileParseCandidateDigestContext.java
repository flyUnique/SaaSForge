package io.saasforge.fileparsing.port;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

public record FileParseCandidateDigestContext(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long profileVersionId,
        String schemaVersion
) {

    public FileParseCandidateDigestContext {
        tenantId = requireId(tenantId, "tenantId");
        sourceAppId = requireId(sourceAppId, "sourceAppId");
        requestId = requireId(requestId, "requestId");
        profileVersionId = requireId(profileVersionId, "profileVersionId");
        schemaVersion = requireText(schemaVersion, "schemaVersion");
    }

    public byte[] authenticatedData() {
        String value = "file-parse-candidate-digest/v1"
                + "|tenantId=" + tenantId
                + "|sourceAppId=" + sourceAppId
                + "|requestId=" + requestId
                + "|profileVersionId=" + profileVersionId
                + "|schemaVersion=" + schemaVersion;
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static Long requireId(Long value, String fieldName) {
        return Objects.requireNonNull(value, fieldName + " must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
