package io.saasforge.bi.domain.version;

import java.time.Instant;
import java.util.Objects;

public record BiVersionAudit(
        Long createdBy,
        Long publishedBy,
        Instant createdAt,
        Instant updatedAt,
        Instant publishedAt,
        BiMaintenanceActorType updatedByType,
        Long updatedBy
) {

    public BiVersionAudit {
        BiContractSupport.requirePositive(createdBy, "createdBy");
        Objects.requireNonNull(updatedByType, "updatedByType");
        BiContractSupport.requirePositive(updatedBy, "updatedBy");
        if (publishedBy != null) {
            BiContractSupport.requirePositive(publishedBy, "publishedBy");
        }
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (updatedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("updatedAt must not precede createdAt");
        }
        if ((publishedBy == null) != (publishedAt == null)) {
            throw new IllegalArgumentException("publication audit must be complete or absent");
        }
        if (publishedAt != null && publishedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("publishedAt must not precede createdAt");
        }
        if (publishedAt != null && updatedAt.isBefore(publishedAt)) {
            throw new IllegalArgumentException("updatedAt must not precede publishedAt");
        }
    }

    public static BiVersionAudit created(Long actorId, Instant now) {
        requireActorId(actorId);
        return new BiVersionAudit(actorId, null, now, now, null, BiMaintenanceActorType.SYS_USER, actorId);
    }

    public BiVersionAudit maintainedBy(Long actorId, Instant now) {
        requireActorId(actorId);
        requireMonotonic(now);
        return new BiVersionAudit(createdBy, publishedBy, createdAt, now, publishedAt,
                BiMaintenanceActorType.SYS_USER, actorId);
    }

    public BiVersionAudit publishedBy(Long actorId, Instant now) {
        requireActorId(actorId);
        requireMonotonic(now);
        if (publishedAt != null) {
            throw new IllegalStateException("original publication audit is immutable");
        }
        return new BiVersionAudit(createdBy, actorId, createdAt, now, now,
                BiMaintenanceActorType.SYS_USER, actorId);
    }

    private void requireMonotonic(Instant now) {
        Objects.requireNonNull(now, "updatedAt");
        if (now.isBefore(updatedAt)) {
            throw new IllegalArgumentException("updatedAt must not precede previous updatedAt");
        }
    }

    private static void requireActorId(Long actorId) {
        if (actorId == null) {
            throw new IllegalArgumentException("actorId must be positive");
        }
        BiContractSupport.requirePositive(actorId, "actorId");
    }

    public void validateFor(BiVersionStatus status, BiValidationResult validation) {
        Objects.requireNonNull(status, "status");
        if (status == BiVersionStatus.DRAFT && publishedAt != null) {
            throw new IllegalArgumentException(
                    "draft version must not have publication audit");
        }
        if (status == BiVersionStatus.SEALED && publishedAt != null) {
            throw new IllegalArgumentException(
                    "sealed version must not have publication audit");
        }
        if (status != BiVersionStatus.DRAFT
                && status != BiVersionStatus.SEALED
                && publishedAt == null) {
            throw new IllegalArgumentException(
                    "published or archived version requires publication audit");
        }
        if (validation != null && validation.validatedAt().isBefore(createdAt)) {
            throw new IllegalArgumentException("validatedAt must not precede createdAt");
        }
        if (publishedAt != null && validation != null
                && publishedAt.isBefore(validation.validatedAt())) {
            throw new IllegalArgumentException("publishedAt must not precede validatedAt");
        }
    }

}
