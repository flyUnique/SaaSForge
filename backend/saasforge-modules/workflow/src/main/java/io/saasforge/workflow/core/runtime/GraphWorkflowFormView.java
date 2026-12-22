package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.graph.WorkflowNodeType;

import java.util.Map;
import java.util.Objects;

public record GraphWorkflowFormView(
        Long workflowInstanceId,
        Long nodeRunId,
        String nodeKey,
        String nodeName,
        WorkflowNodeType nodeType,
        WorkflowOwnerType ownerType,
        WorkflowNodeRunStatus status,
        String viewCode,
        int sortNo,
        boolean required,
        Map<String, Object> actionSchema,
        Map<String, Object> formConfig,
        Map<String, Object> inputRefs,
        Map<String, Object> draftPayload,
        String draftClientRevision,
        int versionNo
) {

    public GraphWorkflowFormView {
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        Objects.requireNonNull(nodeRunId, "nodeRunId must not be null");
        nodeKey = WorkflowRuntimeContracts.requireText(nodeKey, "nodeKey");
        nodeName = WorkflowRuntimeContracts.requireText(nodeName, "nodeName");
        Objects.requireNonNull(nodeType, "nodeType must not be null");
        Objects.requireNonNull(ownerType, "ownerType must not be null");
        Objects.requireNonNull(status, "status must not be null");
        viewCode = WorkflowRuntimeContracts.requireText(viewCode, "viewCode");
        sortNo = WorkflowRuntimeContracts.requireNonNegative(sortNo, "sortNo");
        actionSchema = WorkflowRuntimeContracts.copyMap(actionSchema, "actionSchema");
        formConfig = WorkflowRuntimeContracts.copyMap(formConfig, "formConfig");
        inputRefs = WorkflowRuntimeContracts.copyMap(inputRefs, "inputRefs");
        draftPayload = WorkflowRuntimeContracts.copyMap(draftPayload, "draftPayload");
        versionNo = WorkflowRuntimeContracts.requireNonNegative(versionNo, "versionNo");
    }
}
