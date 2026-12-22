package io.saasforge.app.workflow.designer;

import io.saasforge.workflow.core.graph.WorkflowDataType;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;

import java.util.List;
import java.util.Map;

/** Authoring metadata only. Availability never grants execution authority. */
public record WorkflowDesignerAnalysisResponse(
        Long templateId, String flowCode, int version, String authoringDigest, String revisionDigest,
        boolean nativeConditionAvailable, String nativeConditionUnavailableReason,
        List<NodeContract> nodes, List<EdgeContract> edges, List<WorkflowTemplateValidationResult.Error> diagnostics
) {
    public record Field(String path, String label, WorkflowDataType type, WorkflowDataType elementType,
                        boolean required, boolean nullable, String description, List<Object> enumValues) { }

    public record PortContract(String portKey, List<Field> fields, boolean available, String unavailableReason) { }

    public record InputCandidate(String path, String referenceKey, String sourceNodeKey, String sourcePort,
                                 WorkflowDataType type, WorkflowDataType elementType, boolean required, boolean nullable,
                                 boolean available, String reason, boolean argumentReference) { }

    public record NodeContract(String nodeKey, List<Field> inputFields, List<PortContract> outputPorts,
                               List<Field> argumentFields, Map<String, Object> argumentsSchema,
                               List<InputCandidate> availableInputs, boolean inputAvailable, String unavailableReason,
                               List<String> testModes, boolean runtimeAvailable, String runtimeUnavailableReason) { }

    public record EdgeContract(String edgeKey, String sourceNodeKey, String sourcePort, String targetNodeKey,
                               List<Field> sourceFields, List<Field> targetFields, boolean available,
                               String unavailableReason, boolean runtimeAvailable, List<String> testModes) { }
}
