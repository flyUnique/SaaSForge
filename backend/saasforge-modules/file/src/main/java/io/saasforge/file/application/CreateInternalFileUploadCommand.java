package io.saasforge.file.application;

public record CreateInternalFileUploadCommand(Long tenantId, Long sourceAppId, ExpectedFileBinding targetBinding, long maximumBytes, java.time.Duration ttl, String idempotencyKey, String executionReference) {
    public CreateInternalFileUploadCommand {
        if (tenantId == null || tenantId < 1 || sourceAppId == null || sourceAppId < 1 || targetBinding == null
                || maximumBytes < 1 || ttl == null || ttl.isNegative() || ttl.isZero() || idempotencyKey == null || idempotencyKey.isBlank()
                || executionReference == null || executionReference.isBlank()) throw new IllegalArgumentException("Complete upload identity required");
    }
}
