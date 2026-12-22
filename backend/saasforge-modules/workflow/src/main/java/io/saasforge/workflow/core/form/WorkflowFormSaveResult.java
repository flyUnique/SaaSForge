package io.saasforge.workflow.core.form;

import io.saasforge.workflow.core.BizRef;

import java.util.Map;
import java.util.Objects;

public record WorkflowFormSaveResult(
        BizRef bizRef,
        Map<String, Object> responseSummary,
        boolean completeWorkflow
) {

    public WorkflowFormSaveResult(BizRef bizRef, Map<String, Object> responseSummary) {
        this(bizRef, responseSummary, false);
    }

    public WorkflowFormSaveResult {
        Objects.requireNonNull(bizRef, "bizRef must not be null");
        responseSummary = copyResponseSummary(responseSummary);
    }

    public static WorkflowFormSaveResult completeWorkflow(BizRef bizRef, Map<String, ?> responseSummary) {
        return new WorkflowFormSaveResult(bizRef, copyResponseSummary(responseSummary), true);
    }

    private static Map<String, Object> copyResponseSummary(Map<String, ?> responseSummary) {
        Objects.requireNonNull(responseSummary, "responseSummary must not be null");
        return Map.copyOf(responseSummary);
    }
}
