package io.saasforge.workflow.core;

import io.saasforge.common.json.JsonValues;

import io.saasforge.workflow.core.graph.WorkflowNodeType;

import java.util.Map;
import java.util.Objects;

public record WorkflowNodeTemplate(
        String nodeKey,
        String nodeName,
        WorkflowNodeType nodeType,
        WorkflowOwnerType ownerType,
        String viewCode,
        int sortNo,
        boolean required,
        Map<String, Object> nextRules,
        Map<String, Object> actionSchema,
        Map<String, Object> config,
        Map<String, Object> extension
) {

    public WorkflowNodeTemplate {
        Objects.requireNonNull(nodeKey, "nodeKey must not be null");
        Objects.requireNonNull(nodeName, "nodeName must not be null");
        nextRules = JsonValues.immutableMap(nextRules, "nextRules");
        actionSchema = JsonValues.immutableMap(actionSchema, "actionSchema");
        config = JsonValues.immutableMap(config, "config");
        extension = JsonValues.immutableMap(extension, "extension");
        Objects.requireNonNull(nodeType, "nodeType must not be null");
        config = JsonValues.immutableMap(
                WorkflowNodeExecutionConfigSanitizer.sanitize(nodeType, config),
                "config"
        );
        Objects.requireNonNull(ownerType, "ownerType must not be null");
        Objects.requireNonNull(viewCode, "viewCode must not be null");
    }

}
