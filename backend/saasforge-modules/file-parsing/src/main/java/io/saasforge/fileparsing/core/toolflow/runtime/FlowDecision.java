package io.saasforge.fileparsing.core.toolflow.runtime;

public record FlowDecision(FlowNodeRef node, long flowGeneration, FileParseFlowRuntimeRecords.DecisionType type, String slot,
        Long attemptId, String selectedCode, String inputDigest, String ruleDigest, tools.jackson.databind.JsonNode evidence,
        Long originalAttemptId, Long reuseSourceDecisionId, String recognitionPathDigest, String executionRef) {
    public FlowDecision {
        java.util.Objects.requireNonNull(node); java.util.Objects.requireNonNull(type);
        if(flowGeneration<1) throw new IllegalArgumentException("invalid decision generation");
        slot=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.text(slot,"decision slot");
        inputDigest=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.digest(inputDigest);
        ruleDigest=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.digest(ruleDigest);
        evidence=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.json(evidence,262144);
        if(!evidence.isObject() || slot.length()>1024) throw new IllegalArgumentException("invalid decision evidence");
        executionRef=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.text(executionRef,"decision origin");
    }
    @Override public tools.jackson.databind.JsonNode evidence() { return evidence.deepCopy(); }
}
