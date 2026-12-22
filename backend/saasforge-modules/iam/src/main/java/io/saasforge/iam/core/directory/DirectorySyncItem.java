package io.saasforge.iam.core.directory;
import java.time.Instant;
import java.util.Objects;
public record DirectorySyncItem(Long itemId, Long runId, Long sourceAppId, Long tenantId, DirectorySourceKey sourceKey,
        int attempt, int pageNo, int itemPosition, String externalUuid, Long externalIdentityId, Long userId,
        DirectoryImportResult.Outcome outcome, String errorCode, String executionReference, Instant occurredAt) {
    public DirectorySyncItem {
        Objects.requireNonNull(sourceKey); Objects.requireNonNull(outcome); Objects.requireNonNull(occurredAt);
        if (itemId == null || itemId <= 0 || runId == null || runId <= 0 || sourceAppId == null || sourceAppId <= 0
                || tenantId == null || tenantId <= 0 || attempt <= 0 || pageNo <= 0 || itemPosition <= 0
                || externalUuid == null || !externalUuid.matches("0|-?[1-9][0-9]*") || externalUuid.length() > 80
                || executionReference == null || executionReference.isBlank()) { throw new IllegalArgumentException("Invalid directory item"); }
    }
}
