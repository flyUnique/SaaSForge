package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFrozenFlowBinding;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Reads exact original immutable metadata. Readiness/current execution checks belong to admission, never a latest lookup. */
public final class FileParseFlowNativePlanResolver implements FileParseFlowPlanResolver {
    private final FileParseProfileRepository profiles;
    private final FileParseDebugRepository debug;
    public FileParseFlowNativePlanResolver(FileParseProfileRepository profiles,FileParseDebugRepository debug) {
        this.profiles=Objects.requireNonNull(profiles);this.debug=Objects.requireNonNull(debug);
    }
    @Override public Resolved resolve(FileParseFlowRuntimeRecords.FlowRunSnapshot run) {
        Objects.requireNonNull(run);var owner=run.owner();List<StageDefinition> stages;
        if(owner instanceof FileParseFlowOwner.DebugOwner selected) {
            require(run.definition().kind()==FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT);
            var scope=new FileParseDebugRecords.Scope(owner.scope().tenantId(),owner.scope().sourceAppId());
            var original=debug.findRun(scope,selected.runId()).orElseThrow(FileParseFlowNativePlanResolver::unavailable);
            require(original.scope().equals(scope) && original.runId().equals(selected.runId())
                    && ("debug-run:"+original.runId()).equals(run.definition().debugSnapshotRef())
                    && original.frozenDigest().equals(run.definition().debugSnapshotDigest()));
            var cases=debug.pageRunCases(scope,selected.runId(),0,100).stream().filter(c->c.runCaseId().equals(selected.runCaseId())).toList();
            require(cases.size()==1);var item=cases.getFirst();require(item.scope().equals(scope) && item.runId().equals(selected.runId()));
            var revision=debug.findRevision(scope,item.revisionId()).orElseThrow(FileParseFlowNativePlanResolver::unavailable);
            var sides=FileParseDebugPlan.frozenCase(original,item,revision).plans().stream()
                    .filter(side->side.side().name().equals(selected.side().name()) && side.digest().equals(selected.sidePlanDigest())).toList();
            require(sides.size()==1);var technical=FileParseDebugTechnicalPlan.parse(sides.getFirst());
            require(technical.roots().stream().anyMatch(root->root.rootCode().equals(selected.rootCode())));stages=technical.stages();
        } else {
            require(run.definition().kind()==FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE);
            var profile=profiles.findVersionById(owner.scope().sourceAppId(),run.definition().profileVersionId())
                    .orElseThrow(FileParseFlowNativePlanResolver::unavailable);
            require(owner.scope().sourceAppId().equals(profile.appId()) && run.definition().profileVersionId().equals(profile.profileVersionId())
                    && (profile.status()==FileParseProfileVersion.Status.PUBLISHED || profile.status()==FileParseProfileVersion.Status.RETIRED));
            stages=profile.stageConfig();
        }
        FileParseFrozenFlowBinding binding;Map<String,Object> parameters;
        String round=owner instanceof FileParseFlowOwner.UnitOwner unit?unit.repairRoundCode():owner instanceof FileParseFlowOwner.DebugOwner selected?selected.repairRoundCode():null;
        if(round!=null) {
            var matches=stages.stream().flatMap(stage->PostQualityConfiguration.rounds(stage).stream()).filter(value->round.equals(value.code())).toList();
            require(matches.size()==1 && matches.getFirst().usesFlowHost());binding=matches.getFirst().frozenFlow();parameters=matches.getFirst().parameters();
        } else {
            var matches=stages.stream().filter(stage->!stage.skipped() && stage.stageCode()==owner.toolStage()).toList();
            require(matches.size()==1 && FileParseFlowHosts.isHost(matches.getFirst()));binding=matches.getFirst().frozenFlow();parameters=matches.getFirst().safeParameters();
        }
        require(binding!=null && parameters.containsKey("flow"));
        var json=JsonContractSupport.strictMapper();
        require(FileParseFlowDefinition.parse(json.valueToTree(parameters.get("flow"))).digest().equals(binding.definitionDigest()));
        FileParseFlowPlan plan=binding.plan();
        if(plan.stageCode()!=owner.toolStage() || !plan.digest().equals(run.planDigest()))throw new IllegalArgumentException("FLOW_PLAN_DRIFT");
        var expected=JsonContractSupport.canonicalTree(json.valueToTree(Map.of("compilerVersion",plan.compilerVersion(),"definitionDigest",plan.definition().digest(),
                "limits",plan.limits(),"tools",plan.tools(),"inputSchema",plan.inputSchema(),"targetBindings",plan.targetReferences())));
        var header=run.planSnapshot().json();
        for(var field:expected.properties()) if(!field.getValue().equals(header.get(field.getKey())))throw new IllegalArgumentException("FLOW_PLAN_DRIFT");
        return new Resolved(plan,false,owner.toolStage()==FileParseStageCode.EXTRACT);
    }
    private static void require(boolean valid) {if(!valid)throw unavailable();}
    private static IllegalArgumentException unavailable() {return new IllegalArgumentException("FLOW_FROZEN_DEFINITION_UNAVAILABLE");}
}
