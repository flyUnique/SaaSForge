package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionEvidence;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowEvaluationIdentity;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeIdentity;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import tools.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Rebuilds only the declared lexical view from immutable accepted predecessors and manifests. */
public final class FileParseFlowToolPreparation {
    public record Prepared(FileParseFlowNodeDefinition.Tool definition,FileParseToolInput input) { }
    public Prepared resolve(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowPlan plan,
            FileParseFlowRuntimeRecords.FlowRuntimeSnapshot facts,FileParseFlowRuntimeRecords.NodeSnapshot node) {
        return resolve(run, plan, facts, node, run.generation(), node.currentAttempt()+1);
    }
    public Prepared resolveAccepted(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowPlan plan,
            FileParseFlowRuntimeRecords.FlowRuntimeSnapshot facts,FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseFlowRuntimeRecords.AttemptSnapshot attempt) {
        if (!node.id().equals(attempt.nodeId()) || !run.id().equals(attempt.flowRunId()))
            throw new IllegalArgumentException("FLOW_PROOF_ATTEMPT_IDENTITY_INVALID");
        return resolve(run, plan, facts, node, attempt.flowGeneration(), attempt.attemptNo());
    }
    private Prepared resolve(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowPlan plan,
            FileParseFlowRuntimeRecords.FlowRuntimeSnapshot facts,FileParseFlowRuntimeRecords.NodeSnapshot node,
            long evaluationGeneration,int evaluationAttempt) {
        var index=FileParseFlowDefinitionIndex.of(plan.definition().body());
        if(!(index.get(node.nodePath()) instanceof FileParseFlowNodeDefinition.Tool tool))throw new IllegalArgumentException("FLOW_NODE_NOT_A_TOOL");
        var env=environment(run,plan,facts,node);
        var values=new LinkedHashMap<String,Object>();var bindings=new FileParseFlowBindings();
        for(var input:tool.inputs().entrySet()) {
            JsonNode value=bindings.resolve(input.getValue(),node.nodePath()+"/inputs/"+input.getKey(),node.instanceKey(),env,(definition,slot,key,inputs) -> {
                var expression=plan.expressions().get(slot);if(expression==null)throw new IllegalArgumentException("FLOW_EXPRESSION_PLAN_MISSING");
                String digest=CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(inputs));
                String identity=FileParseFlowEvaluationIdentity.key(key,slot,digest,evaluationGeneration,evaluationAttempt);var result=facts.evaluations().get(identity);
                if(result==null)throw new IllegalStateException("FLOW_INPUT_EVALUATION_PENDING");return FileParseFlowExpressionEvidence.require(expression,result,digest);
            });
            values.put(input.getKey(),JsonContractSupport.strictMapper().convertValue(value,Object.class));
        }
        if (io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowCollectionProofs.CODE.equals(tool.tool().code())
                && io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowCollectionProofs.VERSION.equals(tool.tool().version()))
            io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowCollectionProofs.requireQualified(facts,
                    JsonContractSupport.strictMapper().valueToTree(values.get("pages")));
        return new Prepared(tool,new FileParseToolInput(values,tool.parameters(),List.of()));
    }
    /** A manifest keeps the root of its exact lexical reference, so bare PDF page numbers never lose their File anchor. */
    public record ManifestSource(JsonNode values,JsonNode origin,String pointer) {
        public ManifestSource {values=values.deepCopy();origin=origin.deepCopy();}
        @Override public JsonNode values() {return values.deepCopy();}
        @Override public JsonNode origin() {return origin.deepCopy();}
    }
    public ManifestSource manifestSource(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowPlan plan,
            FileParseFlowRuntimeRecords.FlowRuntimeSnapshot facts,FileParseFlowRuntimeRecords.NodeSnapshot node) {
        if(node==null || node.nodePath()==null || !run.id().equals(node.flowRunId()) || !run.owner().scope().equals(node.scope())
                || !(FileParseFlowDefinitionIndex.of(plan.definition().body()).get(node.nodePath()) instanceof FileParseFlowNodeDefinition.Foreach loop)
                || !(loop.items() instanceof io.saasforge.fileparsing.core.toolflow.definition.FileParseValueBinding.Reference reference)
                || Boolean.TRUE.equals(reference.optional()) || reference.defaultValue()!=null)
            throw new IllegalArgumentException("FLOW_MANIFEST_REFERENCE_INVALID");
        var env=environment(run,plan,facts,node);
        JsonNode origin=switch(reference.from()) {
            case STAGE_INPUT -> env.stageInput();
            case NODE_OUTPUT -> env.nodeOutput(reference.node());
            case ITEM -> env.item(reference.loop());
        };
        if(origin==null)throw new IllegalArgumentException("FLOW_MANIFEST_ORIGIN_MISSING");
        var values=origin.at(reference.pointer());
        int maximum=loop.maximumItems()==null?plan.limits().maximumItems():Math.min(loop.maximumItems(),plan.limits().maximumItems());
        if(!values.isArray() || values.size()>maximum)throw new IllegalArgumentException("FLOW_MANIFEST_VALUE_INVALID");
        return new ManifestSource(values,origin,reference.pointer());
    }
    private FileParseFlowBindings.Environment environment(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowPlan plan,
            FileParseFlowRuntimeRecords.FlowRuntimeSnapshot facts,FileParseFlowRuntimeRecords.NodeSnapshot node) {
        var index=FileParseFlowDefinitionIndex.of(plan.definition().body());
        var byId=new java.util.HashMap<Long,FileParseFlowRuntimeRecords.NodeFact>();facts.nodes().values().forEach(f -> byId.put(f.node().id(),f));
        var ancestry=new ArrayList<FileParseFlowRuntimeRecords.NodeSnapshot>();var current=node;
        while(current!=null) {
            if(ancestry.size()>8)throw new IllegalArgumentException("FLOW_NODE_ANCESTRY_INVALID");ancestry.add(current);
            var parent=current.parentNodeId()==null?null:byId.get(current.parentNodeId());
            if(current.parentNodeId()!=null && parent==null)throw new IllegalArgumentException("FLOW_NODE_ANCESTRY_MISSING");current=parent==null?null:parent.node();
        }
        java.util.Collections.reverse(ancestry);
        var env=new FileParseFlowBindings.Environment(run.inputPayload().json(),Map.of(),new LinkedHashMap<>());
        for(int i=0;i<ancestry.size()-1;i++) {
            var parent=ancestry.get(i);var child=ancestry.get(i+1);var definition=index.get(parent.nodePath());
            if(definition instanceof FileParseFlowNodeDefinition.Sequence sequence) {
                var childDefinition=index.get(child.nodePath());boolean found=false;
                for(var previous:sequence.steps()) {
                    if(previous.id().equals(childDefinition.id())) {found=true;break;}
                    String key=FileParseFlowNodeIdentity.key(plan.digest(),parent.nodePath()+"/steps/"+previous.id(),env.itemKeys());var fact=facts.nodes().get(key);
                    if(fact==null || fact.node().state()!=FileParseFlowNodeState.SUCCEEDED)throw new IllegalArgumentException("FLOW_PREDECESSOR_NOT_ACCEPTED");
                    env=env.with(previous.id(),fact);
                }
                if(!found)throw new IllegalArgumentException("FLOW_NODE_PATH_INVALID");
            } else if(definition instanceof FileParseFlowNodeDefinition.Foreach foreach) {
                var items=facts.manifests().get(parent.instanceKey());if(items==null)throw new IllegalArgumentException("FLOW_MANIFEST_MISSING");
                var selected=items.stream().filter(item -> item.itemKey().equals(child.itemKey()) && java.util.Objects.equals(item.stableOrder(),child.itemOrder())).findFirst().orElseThrow(() -> new IllegalArgumentException("FLOW_ITEM_SCOPE_INVALID"));
                env=env.item(foreach.id(),selected);
            }
        }
        if(!FileParseFlowNodeIdentity.key(plan.digest(),node.nodePath(),env.itemKeys()).equals(node.instanceKey()))throw new IllegalArgumentException("FLOW_NODE_IDENTITY_DRIFT");
        return env;
    }

}
