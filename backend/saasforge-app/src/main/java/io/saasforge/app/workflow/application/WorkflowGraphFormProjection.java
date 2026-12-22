package io.saasforge.app.workflow.application;

import io.saasforge.workflow.core.form.WorkflowFormSchema;
import io.saasforge.workflow.core.form.WorkflowFormSchemaCodec;
import io.saasforge.workflow.core.form.WorkflowFormSensitivity;
import io.saasforge.workflow.core.runtime.GraphWorkflowFormView;

import java.util.LinkedHashMap;
import java.util.Map;

final class WorkflowGraphFormProjection {
    private WorkflowGraphFormProjection() { }

    static GraphWorkflowFormView withActions(GraphWorkflowFormView view, Map<String, Object> actionSchema) {
        return new GraphWorkflowFormView(view.workflowInstanceId(), view.nodeRunId(), view.nodeKey(), view.nodeName(),
                view.nodeType(), view.ownerType(), view.status(), view.viewCode(), view.sortNo(), view.required(),
                actionSchema, view.formConfig(), view.inputRefs(), view.draftPayload(), view.draftClientRevision(), view.versionNo());
    }

    static GraphWorkflowFormView visible(GraphWorkflowFormView view, WorkflowFormSchema schema, Map<String, Object> source) {
        Map<String, Object> data = new LinkedHashMap<>();
        for (var field : schema.fields()) {
            if (field.sensitivity() != WorkflowFormSensitivity.NORMAL) {
                throw new IllegalStateException("sensitive workflow forms require a dedicated business view");
            }
            if (source.containsKey(field.key())) { data.put(field.key(), source.get(field.key())); }
            else if (field.defaultValue() != null) { data.put(field.key(), field.defaultValue()); }
        }
        return new GraphWorkflowFormView(view.workflowInstanceId(), view.nodeRunId(), view.nodeKey(), view.nodeName(),
                view.nodeType(), view.ownerType(), view.status(), view.viewCode(), view.sortNo(), view.required(),
                view.actionSchema(), WorkflowFormSchemaCodec.encode(schema), view.inputRefs(), data,
                view.draftClientRevision(), view.versionNo());
    }
}
