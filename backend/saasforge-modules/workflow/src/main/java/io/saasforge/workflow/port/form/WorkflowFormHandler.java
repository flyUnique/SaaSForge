package io.saasforge.workflow.port.form;

import io.saasforge.workflow.core.BizRef;
import io.saasforge.workflow.core.form.WorkflowFormAction;
import io.saasforge.workflow.core.form.WorkflowFormContext;
import io.saasforge.workflow.core.form.WorkflowFormContract;
import io.saasforge.workflow.core.form.WorkflowFormSaveResult;
import io.saasforge.workflow.core.form.WorkflowFormSchema;

import java.util.Map;

public interface WorkflowFormHandler {

    String formCode();

    WorkflowFormContract contract();

    void authorize(WorkflowFormContext context, WorkflowFormAction action);

    WorkflowFormSchema schemaFor(WorkflowFormContext context, WorkflowFormAction action);

    Map<String, Object> initialData(WorkflowFormContext context);

    Map<String, Object> load(WorkflowFormContext context, BizRef bizRef);

    WorkflowFormSaveResult validateAndSave(WorkflowFormContext context, Map<String, Object> data);
}
