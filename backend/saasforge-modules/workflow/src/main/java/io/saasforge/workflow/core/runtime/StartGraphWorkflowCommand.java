package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.WorkflowTemplate;

import java.util.Map;
import java.util.Objects;

public record StartGraphWorkflowCommand(
        Long sourceAppId,
        Long tenantId,
        String flowCode,
        Map<String, Object> inputRefs,
        Publication expectedPublication
) {

    public StartGraphWorkflowCommand(Long sourceAppId, Long tenantId, String flowCode, Map<String, Object> inputRefs) {
        this(sourceAppId, tenantId, flowCode, inputRefs, null);
    }

    public record Publication(Long templateId, int version, String contentHash) {
        public Publication {
            Objects.requireNonNull(templateId);
            Objects.requireNonNull(contentHash);
        }

        void requireMatch(WorkflowTemplate template) {
            if (!templateId.equals(template.id()) || version != template.version() || !contentHash.equals(template.contentHash())) {
                throw WorkflowRuntimeException.templateBindingInvalid();
            }
        }
    }

    public StartGraphWorkflowCommand {
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        if (flowCode == null || flowCode.isBlank()) {
            throw new IllegalArgumentException("flowCode must not be blank");
        }
        inputRefs = WorkflowRuntimeContracts.copyMap(inputRefs, "inputRefs");
    }
}
