package io.saasforge.usage;

import io.saasforge.common.persistence.DatabaseTimestampPrecision;
import io.saasforge.security.PrincipalType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Technical usage fact. Request identity and execution reference have independent semantics. */
public record UsageRecord(Long id, Long sourceAppId, Long tenantId, String sourceType,
        String resourceType, String resourceId, String executionReferenceType, String executionReferenceId,
        String purpose, String fingerprint, PrincipalType requestedByType, Long requestedById,
        Long sessionId, Instant occurredAt, Instant completedAt, UsageStatus status, String safeCode,
        List<UsageMeasurement> measurements, Map<String, String> dimensions) {
    public UsageRecord {
        id = UsageContracts.positive(id, "id");
        sourceAppId = UsageContracts.positive(sourceAppId, "sourceAppId");
        tenantId = UsageContracts.positive(tenantId, "tenantId");
        sourceType = UsageContracts.text(sourceType, "sourceType");
        resourceType = UsageContracts.text(resourceType, "resourceType");
        resourceId = UsageContracts.text(resourceId, "resourceId");
        executionReferenceType = UsageContracts.text(executionReferenceType, "executionReferenceType");
        executionReferenceId = UsageContracts.text(executionReferenceId, "executionReferenceId");
        purpose = UsageContracts.text(purpose, "purpose");
        Objects.requireNonNull(requestedByType, "requestedByType");
        if (requestedByType != PrincipalType.SYSTEM && requestedByType != PrincipalType.SYS_USER && requestedByType != PrincipalType.CUSTOMER) throw new IllegalArgumentException("unsupported usage requester type");
        if (requestedByType == PrincipalType.SYSTEM && requestedById == null) {
            if (sessionId != null) throw new IllegalArgumentException("unregistered SYSTEM must not claim a session");
        } else {
            UsageContracts.positive(requestedById, "requestedById");
            if (sessionId != null) UsageContracts.positive(sessionId, "sessionId");
        }
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(status, "status");
        if ((status == UsageStatus.STARTED) != (completedAt == null)) throw new IllegalArgumentException("terminal usage requires completion time");
        if (completedAt != null && DatabaseTimestampPrecision.microseconds(completedAt)
                .isBefore(DatabaseTimestampPrecision.microseconds(occurredAt))) {
            throw new IllegalArgumentException("completion precedes occurrence");
        }
        safeCode = UsageContracts.safeCode(safeCode);
        if (status == UsageStatus.STARTED && safeCode != null) throw new IllegalArgumentException("STARTED usage must not have a result code");
        measurements = UsageContracts.measurements(measurements);
        dimensions = UsageContracts.dimensions(dimensions);
    }
}
