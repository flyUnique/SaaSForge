package io.saasforge.document.domain;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.time.Instant;
import java.util.Objects;

/** Row evidence is independent from immutable content, publication and installation action facts. */
public record DocumentTemplateAudit(MetadataMaintenanceActor createdBy, Instant createdAt,
        MetadataMaintenanceActor updatedBy, Instant updatedAt) {
    public DocumentTemplateAudit {
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedBy, "updatedBy");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (updatedAt.isBefore(createdAt)) throw new IllegalArgumentException("Invalid document audit chronology");
    }
    public static DocumentTemplateAudit created(MetadataMaintenanceActor actor, Instant at) {
        Objects.requireNonNull(actor, "actor");
        return new DocumentTemplateAudit(actor, at, actor, at);
    }
    public DocumentTemplateAudit changed(MetadataMaintenanceActor actor, Instant at) {
        Objects.requireNonNull(actor, "actor");
        if (Objects.requireNonNull(at, "updatedAt").isBefore(updatedAt))
            throw new IllegalArgumentException("Document modification time cannot precede the stored revision");
        return new DocumentTemplateAudit(createdBy, createdAt, actor, at);
    }
    public void requireInitial(long versionNo) {
        Objects.requireNonNull(createdBy, "createdBy");
        if (versionNo != 0 || !createdBy.equals(updatedBy) || !createdAt.equals(updatedAt))
            throw new IllegalArgumentException("Initial document row requires matching creation and modification evidence");
    }
}
