package io.saasforge.fileparsing.core.toolflow.runtime;

import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowExpressionPlan;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import tools.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Pure proposed changes. Only the scoped runtime repository may atomically accept them. */
public record FlowDelta(List<Activation> activations,List<Decision> decisions,List<Completion> completions,
        List<Evaluation> evaluations,List<ManifestRequest> manifests,Status status,FileParseFlowRuntimeRecords.Payload output,
        FileParseToolResult.Failure failure,boolean qualityRejected,FileParseFlowRuntimeRecords.FailureSummary failureSummary,String waitReason) {
    public FlowDelta {
        activations=List.copyOf(activations);decisions=List.copyOf(decisions);completions=List.copyOf(completions);
        evaluations=List.copyOf(evaluations);manifests=List.copyOf(manifests);Objects.requireNonNull(status);
        if(status==Status.COMPLETE && output==null || qualityRejected && (failure!=null || status!=Status.FAILED)) throw new IllegalArgumentException("invalid control termination");
    }
    public enum Status { ADVANCE, WAITING, COMPLETE, FAILED, BLOCKED_UNKNOWN }
    public int actionCount() { return activations.size()+decisions.size()+completions.size()+evaluations.size()+manifests.size(); }
    public record Activation(String instanceKey,String nodePath,String staticNodeId,String parentInstanceKey,String itemKey,
            Integer itemOrder,FileParseFlowNodeDefinition.Kind kind,boolean executable) {
        public Activation {
            instanceKey=FileParseFlowContracts.digest(instanceKey);nodePath=FileParseFlowContracts.text(nodePath,"node path");staticNodeId=FileParseFlowContracts.id(staticNodeId);
            if(parentInstanceKey!=null)parentInstanceKey=FileParseFlowContracts.digest(parentInstanceKey);Objects.requireNonNull(kind);
            if(executable && kind!=FileParseFlowNodeDefinition.Kind.TOOL) throw new IllegalArgumentException("only a Tool is executable work");
        }
    }
    public record Decision(String nodeInstanceKey,FileParseFlowRuntimeRecords.DecisionType type,String slot,String selectedCode,
            String inputDigest,String ruleDigest,JsonNode evidence) {
        public Decision {
            nodeInstanceKey=FileParseFlowContracts.digest(nodeInstanceKey);Objects.requireNonNull(type);slot=FileParseFlowContracts.text(slot,"decision slot");
            inputDigest=FileParseFlowContracts.digest(inputDigest);ruleDigest=FileParseFlowContracts.digest(ruleDigest);evidence=FileParseFlowContracts.json(evidence,262144);
        }
        @Override public JsonNode evidence() { return evidence.deepCopy(); }
    }
    public record Completion(String nodeInstanceKey,FileParseFlowNodeState state,FileParseFlowRuntimeRecords.Payload output,
            FileParseToolResult.Failure failure,boolean qualityRejected,FileParseFlowRuntimeRecords.FailureSummary failureSummary,FileParseFlowRuntimeRecords.QualityEvidence quality) {
        public Completion { nodeInstanceKey=FileParseFlowContracts.digest(nodeInstanceKey);Objects.requireNonNull(state); }
    }
    public record Evaluation(String key,String nodeInstanceKey,String slot,String inputDigest,FileParseFlowExpressionPlan plan,Map<String,Object> inputs) {
        public Evaluation {
            key=FileParseFlowContracts.digest(key);nodeInstanceKey=FileParseFlowContracts.digest(nodeInstanceKey);inputDigest=FileParseFlowContracts.digest(inputDigest);
            Objects.requireNonNull(plan);inputs=FileParseFlowContracts.values(inputs,65536);
        }
    }
    public record ManifestRequest(String nodeInstanceKey,JsonNode value) {
        public ManifestRequest { nodeInstanceKey=FileParseFlowContracts.digest(nodeInstanceKey);value=FileParseFlowContracts.json(value,20971520); }
        @Override public JsonNode value() { return value.deepCopy(); }
    }
}
