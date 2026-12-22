package io.saasforge.workflow.core.template;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.PrincipalType;
import java.time.Instant;
import java.util.Objects;

/** Trusted actor and time for a narrow lifecycle CAS; it cannot replace creation facts. */
public record WorkflowTemplateModification(MetadataMaintenanceActor actor, Instant updatedAt) {
    public WorkflowTemplateModification {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (actor.type() != PrincipalType.SYS_USER) {
            throw new IllegalArgumentException("Workflow lifecycle maintenance requires a trusted SYS_USER");
        }
    }
}
