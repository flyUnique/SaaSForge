package io.saasforge.workflow.core.template;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.time.Instant;
import java.util.Objects;

/** Creation facts stay fixed; the counter identifies the exact stored authoring/lifecycle revision. */
public record WorkflowTemplateAudit(MetadataMaintenanceActor createdBy, Instant createdAt,
        MetadataMaintenanceActor updatedBy, Instant updatedAt, long versionNo) {
    public WorkflowTemplateAudit {
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedBy, "updatedBy");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (updatedAt.isBefore(createdAt) || versionNo < 0) {
            throw new IllegalArgumentException("Invalid workflow audit chronology or counter");
        }
    }

    public static WorkflowTemplateAudit created(MetadataMaintenanceActor actor, Instant timestamp) {
        Objects.requireNonNull(actor, "actor");
        return new WorkflowTemplateAudit(actor, timestamp, actor, timestamp, 0);
    }

    public WorkflowTemplateAudit changed(MetadataMaintenanceActor actor, Instant timestamp) {
        Objects.requireNonNull(actor, "actor");
        if (timestamp == null || timestamp.isBefore(updatedAt)) {
            throw new IllegalArgumentException("Workflow modification time cannot precede the stored revision");
        }
        return new WorkflowTemplateAudit(createdBy, createdAt, actor, timestamp, Math.incrementExact(versionNo));
    }

}
