package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDefinitionIndex;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFrozenFlowBinding;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowPreclaim;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.util.Map;
import java.util.Objects;

/** Shared metadata qualification for actual Golden child factories; no claim, File bytes or provider execution. */
public final class DebugFlowInvocationBindings {
    public record Context(DebugFlowOwnerAdapter.Selected selected,DebugFlowSourceAccess.Preflight source,FileParseFlowPlan plan,
            FileParseFlowNodeDefinition.Tool call,Map<String,Object> contractParameters) {
        public Context {contractParameters=io.saasforge.common.json.JsonValues.immutableJsonMap(contractParameters,"Golden native contract");}
    }
    public record FrozenDefinition(FileParseFrozenFlowBinding binding,Map<String,Object> parameters) {
        public FrozenDefinition {parameters=io.saasforge.common.json.JsonValues.immutableJsonMap(parameters,"Golden frozen stage parameters");}
    }
    private final DebugFlowOwnerAdapter owners;
    private final DebugFlowSourceAccess access;
    private final FileParseFlowPlanResolver plans;
    private final FileParseFlowTargetBindingPort targets;
    public DebugFlowInvocationBindings(DebugFlowOwnerAdapter owners,DebugFlowSourceAccess access,FileParseFlowPlanResolver plans,FileParseFlowTargetBindingPort targets) {
        this.owners=Objects.requireNonNull(owners);this.access=Objects.requireNonNull(access);this.plans=Objects.requireNonNull(plans);this.targets=Objects.requireNonNull(targets);
    }
    public Context prepare(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseTool tool,FileParseToolInput input,AsyncJob job) {
        require(run.owner() instanceof FileParseFlowOwner.DebugOwner && node.scope().equals(run.owner().scope()) && node.flowRunId().equals(run.id()) && input.artifacts().isEmpty());
        var owner=(FileParseFlowOwner.DebugOwner)run.owner();var ref=new FlowNodeRef(new FileParseFlowRunRef(owner.scope(),run.id()),node.id());
        var selected=owners.prepare(ref,job);current(selected.current(),run,node,job);
        if(!tool.descriptor().debugSupport().contains(selected.current().debugRun().mode()))
            throw new IllegalArgumentException("DEBUG_FLOW_TOOL_MODE_UNSUPPORTED");
        var source=access.preparePreclaim(ref,job);current(source.current(),run,node,job);
        require(selected.current().executionRef().equals(source.current().executionRef()));
        var side=selected.selected();var target=side.plan().target();
        require(target.appId().equals(owner.scope().sourceAppId()) && side.plan().digest().equals(owner.sidePlanDigest())
                && side.plan().side().name().equals(owner.side().name()) && side.root().rootCode().equals(owner.rootCode()));
        var plan=plans.resolve(run).plan();require(plan.digest().equals(run.planDigest()) && plan.stageCode()==owner.toolStage());
        var definition=frozen(side,owner);require(definition.binding()!=null && definition.binding().plan().digest().equals(plan.digest()));
        var nodeDefinition=FileParseFlowDefinitionIndex.of(plan.definition().body()).get(node.nodePath());require(nodeDefinition instanceof FileParseFlowNodeDefinition.Tool);
        var call=(FileParseFlowNodeDefinition.Tool)nodeDefinition;
        require(call.tool().code().equals(tool.descriptor().code()) && call.tool().version().equals(tool.descriptor().version())
                && digest(call.parameters()).equals(digest(input.parameters())) && tool.descriptor().allowedStages().contains(owner.toolStage())
                && plan.tools().stream().anyMatch(pin->pin.code().equals(tool.descriptor().code()) && pin.version().equals(tool.descriptor().version())
                        && pin.implementationDigest().equals(tool.descriptor().implementationDigest()) && pin.descriptorDigest().equals(FileParseFlowCompiler.descriptorDigest(tool.descriptor()))));
        var qualification=new FileParseFlowCompileRequest(plan.definition(),plan.stageCode(),plan.inputSchema(),ExpressionScopeKey.app(owner.scope().sourceAppId()),
                target.definition().profileCode(),target.definition().versionNo(),plan.limits(),FileParseFlowCompileRequest.Mode.VALIDATE);
        require(targets.matchesPinned(qualification,plan));
        var configured=definition.parameters().get("contract");require(configured==null || configured instanceof Map<?,?>);
        Map<String,Object> contract=configured==null?Map.of():JsonContractSupport.strictMapper().convertValue(configured,new tools.jackson.core.type.TypeReference<Map<String,Object>>(){});
        return new Context(side,source,plan,call,contract);
    }
    private static void current(VerifiedDebugFlowPreclaim current,FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,AsyncJob job) {
        var actual=current.flowRun();require(current.owner().equals(run.owner()) && current.node().id().equals(node.id()) && current.node().scope().equals(node.scope())
                && actual.id().equals(run.id()) && actual.generation()==run.generation() && actual.ownerGeneration()==run.ownerGeneration()
                && actual.parentJobId().equals(run.parentJobId()) && actual.executionWindowNo()==run.executionWindowNo() && actual.deadline().equals(run.deadline())
                && actual.planDigest().equals(run.planDigest()) && current.jobId().equals(job.jobId()) && current.jobAttempt()==job.attempts());
    }
    public static FrozenDefinition frozen(DebugFlowOwnerAdapter.Selected side,FileParseFlowOwner.DebugOwner owner) {
        if(owner.purpose()==FileParseFlowOwner.Purpose.REPAIR) {
            var rounds=side.plan().target().definition().stages().stream().flatMap(stage->PostQualityConfiguration.rounds(stage).stream())
                    .filter(round->round.code().equals(owner.repairRoundCode()) && round.usesFlowHost()).toList();require(rounds.size()==1);
            return new FrozenDefinition(rounds.getFirst().frozenFlow(),rounds.getFirst().parameters());
        }
        var stages=side.plan().target().definition().stages().stream().filter(stage->!stage.skipped() && stage.stageCode()==owner.owningStage()).toList();require(stages.size()==1);
        return new FrozenDefinition(stages.getFirst().frozenFlow(),stages.getFirst().safeParameters());
    }
    private static String digest(Object value) {return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(value));}
    private static void require(boolean valid) {if(!valid)throw new IllegalArgumentException("DEBUG_FLOW_BINDING_INVALID");}
}
