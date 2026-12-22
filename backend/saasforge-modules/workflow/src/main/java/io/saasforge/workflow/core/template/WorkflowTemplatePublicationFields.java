package io.saasforge.workflow.core.template;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.common.json.JsonValues;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/** Validated release data supplied by the application finalizer; no authoring or identity fields. */
public record WorkflowTemplatePublicationFields(
        Map<String, Object> compiledPayload,
        String contentHash,
        Instant publishedAt,
        MetadataMaintenanceActor actor
) {

    public WorkflowTemplatePublicationFields {
        compiledPayload = JsonValues.immutableJsonMap(compiledPayload, "compiledPayload");
        Objects.requireNonNull(publishedAt, "publishedAt must not be null");
        new WorkflowTemplateModification(actor, publishedAt);
    }

    public String publishedBy() { return actor.id().toString(); }
}
