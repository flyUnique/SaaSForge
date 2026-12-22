package io.saasforge.workflow.core.template;

import io.saasforge.common.json.JsonValues;
import io.saasforge.workflow.core.WorkflowTemplate;

import java.util.Objects;

/** Complete persisted template snapshot and its storage CAS version, not its release version. */
public record LockedWorkflowTemplateRevision(WorkflowTemplate template, long versionNo) {

    public LockedWorkflowTemplateRevision {
        Objects.requireNonNull(template, "template must not be null");
        if (template.id() == null || template.id() <= 0) {
            throw new IllegalArgumentException("template must have a positive persisted id");
        }
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must be nonnegative");
        }
        // Domain containers are already deeply copied. Reject non-JSON mutable leaf objects.
        JsonValues.immutableJsonMap(template.templateConfig(), "templateConfig");
        JsonValues.immutableJsonMap(template.compiledPayload(), "compiledPayload");
        JsonValues.immutableJsonMap(template.graphDefinition().limits(), "limits");
        JsonValues.immutableJsonMap(template.graphDefinition().designerPayload(), "designerPayload");
        template.graphDefinition().edges().forEach(edge ->
                JsonValues.immutableJsonMap(edge.inputMapping(), "inputMapping"));
        template.nodes().forEach(node -> {
            JsonValues.immutableJsonMap(node.nextRules(), "nextRules");
            JsonValues.immutableJsonMap(node.actionSchema(), "actionSchema");
            JsonValues.immutableJsonMap(node.config(), "config");
            JsonValues.immutableJsonMap(node.extension(), "extension");
        });
    }
}
