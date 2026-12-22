package io.saasforge.reporting.domain.definition;

import java.time.Instant;
import java.util.Objects;

public record ReportVersionAudit(Long createdBy, Instant createdAt, Long updatedBy, Instant updatedAt,
                                 Long publishedBy, Instant publishedAt, Long archivedBy, Instant archivedAt,
                                 Long sealedBy, Instant sealedAt) {

    public ReportVersionAudit(
            Long createdBy,
            Instant createdAt,
            Long updatedBy,
            Instant updatedAt,
            Long publishedBy,
            Instant publishedAt,
            Long archivedBy,
            Instant archivedAt
    ) {
        this(createdBy, createdAt, updatedBy, updatedAt, publishedBy, publishedAt,
                archivedBy, archivedAt, null, null);
    }

    public ReportVersionAudit {
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedBy, "updatedBy");
        Objects.requireNonNull(updatedAt, "updatedAt");
        requireMonotonic(createdAt, updatedAt);
        if (publishedAt != null) {
            Objects.requireNonNull(publishedBy, "publishedBy");
            requireMonotonic(createdAt, publishedAt);
        }
        if (archivedAt != null) {
            Objects.requireNonNull(archivedBy, "archivedBy");
            requireMonotonic(createdAt, archivedAt);
            if (publishedAt != null) requireMonotonic(publishedAt, archivedAt);
        }
        if ((sealedBy == null) != (sealedAt == null)) {
            throw new IllegalArgumentException("sealedBy and sealedAt must be set together");
        }
        if (sealedAt != null) {
            requireMonotonic(createdAt, sealedAt);
            if (publishedAt != null || archivedAt != null) {
                throw new IllegalArgumentException("sealed report version cannot be published or archived");
            }
        }
    }

    public static ReportVersionAudit created(Long actorId, Instant now) {
        return new ReportVersionAudit(actorId, now, actorId, now, null, null, null, null, null, null);
    }

    public static ReportVersionAudit sealed(Long actorId, Instant now) {
        return new ReportVersionAudit(actorId, now, actorId, now,
                null, null, null, null, actorId, now);
    }

    public ReportVersionAudit published(Long actorId, Instant now) {
        requireMonotonic(updatedAt, now);
        return new ReportVersionAudit(createdBy, createdAt, actorId, now, actorId, now,
                archivedBy, archivedAt, sealedBy, sealedAt);
    }

    public ReportVersionAudit archived(Long actorId, Instant now) {
        requireMonotonic(updatedAt, now);
        return new ReportVersionAudit(createdBy, createdAt, actorId, now, publishedBy, publishedAt,
                actorId, now, sealedBy, sealedAt);
    }

    public ReportVersionAudit updated(Long actorId, Instant now) {
        requireMonotonic(updatedAt, now);
        return new ReportVersionAudit(createdBy, createdAt, actorId, now, publishedBy, publishedAt,
                archivedBy, archivedAt, sealedBy, sealedAt);
    }

    static void requireMonotonic(Instant before, Instant now) {
        Objects.requireNonNull(now, "now");
        if (now.isBefore(before)) {
            throw new IllegalArgumentException("timestamps must be monotonic");
        }
    }
}
