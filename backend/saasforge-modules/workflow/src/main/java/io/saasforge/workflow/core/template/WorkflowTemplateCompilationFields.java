package io.saasforge.workflow.core.template;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.common.json.JsonValues;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/** Target compilation of an isolated native candidate, without publication or authoring mutations. */
public record WorkflowTemplateCompilationFields(Map<String, Object> compiledPayload, String contentHash, Instant compiledAt,
        MetadataMaintenanceActor actor) {
    public WorkflowTemplateCompilationFields {
        compiledPayload = JsonValues.immutableJsonMap(compiledPayload, "compiledPayload");
        if (compiledPayload.isEmpty() || contentHash == null || !contentHash.matches("sha256:[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid target compilation");
        Objects.requireNonNull(compiledAt);
        new WorkflowTemplateModification(actor, compiledAt);
    }
}
