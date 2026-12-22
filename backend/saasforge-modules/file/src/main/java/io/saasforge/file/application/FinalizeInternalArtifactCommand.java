package io.saasforge.file.application;

/** Current validated execution is separate from the original reservation binding. */
public record FinalizeInternalArtifactCommand(Long tenantId, Long sourceAppId, String fileCode, String contentType,
        long sizeBytes, String checksumSha256, String executionReference) {
    public FinalizeInternalArtifactCommand(Long tenantId, Long sourceAppId, String fileCode, String contentType,
            long sizeBytes, String checksumSha256) {
        this(tenantId, sourceAppId, fileCode, contentType, sizeBytes, checksumSha256, null);
    }
}
