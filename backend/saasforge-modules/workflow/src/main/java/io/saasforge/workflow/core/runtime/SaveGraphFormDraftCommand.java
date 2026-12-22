package io.saasforge.workflow.core.runtime;

import java.util.Map;
import java.util.Objects;

public record SaveGraphFormDraftCommand(
        Long tenantId,
        Long workflowInstanceId,
        Long nodeRunId,
        Map<String, Object> draftPayload,
        String clientRevision,
        String savedByType,
        String savedById
) {

    public SaveGraphFormDraftCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        Objects.requireNonNull(nodeRunId, "nodeRunId must not be null");
        draftPayload = WorkflowRuntimeContracts.copyMap(draftPayload, "draftPayload");
        clientRevision = WorkflowRuntimeContracts.requireText(clientRevision, "clientRevision");
        savedByType = WorkflowRuntimeContracts.requireText(savedByType, "savedByType");
        savedById = WorkflowRuntimeContracts.requireText(savedById, "savedById");
    }
}
