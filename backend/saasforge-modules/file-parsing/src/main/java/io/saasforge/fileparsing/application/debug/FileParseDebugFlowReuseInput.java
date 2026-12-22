package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Exact input equivalence across a qualified resume. Only a closed runtime target tuple is rebound. */
public final class FileParseDebugFlowReuseInput {
    private FileParseDebugFlowReuseInput() { }
    public static void requireEquivalent(FileParseFlowOwner.DebugOwner original,FileParseFlowOwner.DebugOwner current,
            FileParseFlowRuntimeRecords.NodeSnapshot oldNode,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseToolInput oldInput,FileParseToolInput input) {
        require(original.scope().equals(current.scope()) && !original.runId().equals(current.runId()) && !original.runCaseId().equals(current.runCaseId())
                && original.side()==current.side() && original.rootCode().equals(current.rootCode()) && original.owningStage()==current.owningStage()
                && original.purpose()==current.purpose() && Objects.equals(original.repairRoundCode(),current.repairRoundCode())
                && Objects.equals(original.repairSourceDigest(),current.repairSourceDigest()) && original.sidePlanDigest().equals(current.sidePlanDigest())
                && oldNode.scope().equals(original.scope()) && node.scope().equals(current.scope()) && !oldNode.flowRunId().equals(node.flowRunId())
                && oldNode.nodePath().equals(node.nodePath()) && oldNode.instanceKey().equals(node.instanceKey()) && oldNode.kind()==node.kind());
        ObjectNode before=JsonContractSupport.strictMapper().valueToTree(oldInput);
        ObjectNode after=JsonContractSupport.strictMapper().valueToTree(input);
        var oldTarget=before.path("values").path("page").path("target");var target=after.path("values").path("page").path("target");
        if(!oldTarget.isMissingNode() || !target.isMissingNode()) {
            requireTarget(oldTarget,original);requireTarget(target,current);
            ((ObjectNode)oldTarget).put("debugRunId",current.runId().toString()).put("runCaseId",current.runCaseId().toString());
        }
        require(JsonContractSupport.canonicalTree(before).equals(JsonContractSupport.canonicalTree(after)));
    }
    private static void requireTarget(JsonNode target,FileParseFlowOwner.DebugOwner owner) {
        require(target.isObject());var names=new HashSet<String>();target.propertyNames().forEach(names::add);
        require(names.equals(Set.of("debugRunId","runCaseId","side","rootCode","targetDigest"))
                && target.path("debugRunId").isString() && target.path("runCaseId").isString()
                && target.path("debugRunId").asString().equals(owner.runId().toString()) && target.path("runCaseId").asString().equals(owner.runCaseId().toString())
                && target.path("side").isString() && target.path("side").asString().equals(owner.side().name())
                && target.path("rootCode").isString() && target.path("rootCode").asString().equals(owner.rootCode())
                && target.path("targetDigest").isString() && target.path("targetDigest").asString().matches("[a-f0-9]{64}"));
    }
    private static void require(boolean valid){if(!valid)throw new IllegalStateException("DEBUG_FLOW_REUSE_INPUT_CHANGED");}
}
