package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/** Ordered native-stage frontiers; roots/sides stay independent and only completed proofs feed the next stage. */
public final class FileParseDebugFlowCaseProgram implements FileParseDebugRunExecutor.FlowStarter,FileParseDebugRunExecutor.FlowFinalizer {
    /** Actual Debug source/metadata binding. Implementations never receive a production execution context. */
    @FunctionalInterface public interface Inputs {
        JsonNode prepare(FileParseDebugExecution execution,FileParseDebugPlan side,FileParseDebugTechnicalPlan.Root root,
                StageDefinition stage,List<VerifiedFlowResult> previous);
    }
    private final FileParseDebugRepository repository;
    private final FileParseDebugExecutionOwner owners;
    private final FileParseFlowRunRepository flows;
    private final FileParseFlowProofVerifier proofs;
    private final FileParseDebugFlowStarter starter;
    private final FileParseDebugFlowFinalizer finalizer;
    private final Inputs inputs;
    public FileParseDebugFlowCaseProgram(FileParseDebugRepository repository,FileParseDebugExecutionOwner owners,FileParseFlowRunRepository flows,
            FileParseFlowProofVerifier proofs,FileParseDebugFlowStarter starter,FileParseDebugFlowFinalizer finalizer,Inputs inputs) {
        this.repository=Objects.requireNonNull(repository);this.owners=Objects.requireNonNull(owners);this.flows=Objects.requireNonNull(flows);
        this.proofs=Objects.requireNonNull(proofs);this.starter=Objects.requireNonNull(starter);this.finalizer=Objects.requireNonNull(finalizer);this.inputs=Objects.requireNonNull(inputs);
    }
    @Override public Optional<FileParseDebugRepository.DebugFlowSupervision> start(FileParseDebugRecords.Lease lease,AsyncJob actualParent) {
        var selected=selected(lease,actualParent);
        if(selected.plans().stream().noneMatch(side -> !stages(side).isEmpty()))return Optional.empty();
        var frontier=next(lease,actualParent,selected);
        if(frontier.isEmpty())throw new IllegalStateException("DEBUG_FLOW_INITIAL_FRONTIER_MISSING");
        return Optional.of(starter.start(lease,actualParent,frontier));
    }
    @Override public void finish(FileParseDebugRepository.CaseFinalizeLease lease,AsyncJob actualParent) {
        if(lease.parentJobAttempt()!=actualParent.attempts())throw new IllegalStateException("DEBUG_FLOW_FINALIZE_PARENT_CHANGED");
        var frontier=next(lease.lease(),actualParent,selected(lease.lease(),actualParent));
        if(frontier.isEmpty())finalizer.finish(lease,actualParent);
        else starter.start(lease.lease(),actualParent,frontier);
    }
    private FileParseDebugPlan.Case selected(FileParseDebugRecords.Lease lease,AsyncJob parent) {
        var run=owners.requireParent(parent);var item=lease.runCase();
        var execution=execution(lease,parent,run);
        if(!owners.requireActive(execution).equals(run))throw mismatch();
        var revision=repository.findRevision(run.scope(),item.revisionId()).orElseThrow(FileParseDebugFlowCaseProgram::mismatch);
        return FileParseDebugPlan.frozenCase(run,item,revision);
    }
    private List<FileParseDebugFlowStarter.Slot> next(FileParseDebugRecords.Lease lease,AsyncJob parent,FileParseDebugPlan.Case selected) {
        var run=owners.requireParent(parent);var execution=execution(lease,parent,run);
        var scope=new FileParseFlowScope(run.scope().tenantId(),run.scope().sourceAppId());
        var history=FileParseDebugFlowHistory.read(flows,scope,run.runId(),lease.runCase().runCaseId());
        var known=new HashMap<String,VerifiedFlowResult>();
        for(var graph:history) {
            var owner=(FileParseFlowOwner.DebugOwner)graph.owner();
            if(graph.ownerGeneration()!=run.generation() || !graph.parentJobId().equals(parent.jobId()) || graph.activeReceiptId()!=null
                    || !graph.deadline().equals(run.deadline()) || !run.frozenDigest().equals(graph.definition().debugSnapshotDigest())
                    || !("debug-run:"+run.runId()).equals(graph.definition().debugSnapshotRef()))throw mismatch();
            var side=selected.plans().stream().filter(value -> value.side().name().equals(owner.side().name()) && value.digest().equals(owner.sidePlanDigest()))
                    .findFirst().orElseThrow(FileParseDebugFlowCaseProgram::mismatch);
            if(FileParseDebugTechnicalPlan.parse(side).roots().stream().noneMatch(root -> root.rootCode().equals(owner.rootCode())))throw mismatch();
            if(graph.state()!=FileParseFlowState.SUCCEEDED)throw new FileParseStageExecutionException("DEBUG_FLOW_EXECUTION_FAILED",false);
            if(known.putIfAbsent(owner.slot(),proofs.prove(owner,new FileParseFlowRunRef(scope,graph.id())))!=null)throw mismatch();
        }
        var result=new ArrayList<FileParseDebugFlowStarter.Slot>();
        for(var side:selected.plans()) {
            var technical=FileParseDebugTechnicalPlan.parse(side);var previous=new ArrayList<VerifiedFlowResult>();
            for(var stage:stages(side)) {
                var missing=new ArrayList<FileParseDebugTechnicalPlan.Root>();var current=new ArrayList<VerifiedFlowResult>();
                var purpose=FileParseDebugFlowHistory.purpose(run.mode(),stage.stageCode());
                for(var root:technical.roots()) {
                    var owner=new FileParseFlowOwner.DebugOwner(scope,run.runId(),lease.runCase().runCaseId(),FileParseFlowOwner.Side.valueOf(side.side().name()),
                            root.rootCode(),stage.stageCode(),purpose,null,side.digest(),null);
                    var completed=known.get(owner.slot());
                    if(completed==null)missing.add(root);
                    else {
                        if(!completed.plan().digest().equals(stage.frozenFlow().plan().digest()))throw mismatch();
                        current.add(completed);
                    }
                }
                if(!missing.isEmpty()) {
                    if(!current.isEmpty())throw new IllegalStateException("DEBUG_FLOW_FRONTIER_INCOMPLETE");
                    if(known.values().stream().map(value -> (FileParseFlowOwner.DebugOwner)value.proof().owner()).anyMatch(owner ->
                            owner.side().name().equals(side.side().name()) && owner.purpose()!=FileParseFlowOwner.Purpose.REPAIR
                                    && owner.owningStage().ordinal()>stage.stageCode().ordinal()))
                        throw new IllegalStateException("DEBUG_FLOW_STAGE_ORDER_CHANGED");
                    for(var root:missing)result.add(new FileParseDebugFlowStarter.Slot(side.selection(),root.rootCode(),stage.stageCode(),purpose,null,null,
                            inputs.prepare(execution,side,root,stage,List.copyOf(previous))));
                    break;
                }
                previous.addAll(current);
            }
        }
        owners.requireActive(execution);return List.copyOf(result);
    }
    private static List<StageDefinition> stages(FileParseDebugPlan side) {
        return side.target().definition().stages().stream().filter(stage -> !stage.skipped() && stage.frozenFlow()!=null
                && stage.stageCode().ordinal()<FileParseStageCode.BUSINESS_MATCH.ordinal()).sorted(java.util.Comparator.comparing(StageDefinition::stageCode)).toList();
    }
    private static FileParseDebugExecution execution(FileParseDebugRecords.Lease lease,AsyncJob parent,FileParseDebugRecords.Run run) {
        var item=lease.runCase();return new FileParseDebugExecution(item.scope(),item.runId(),item.runCaseId(),run.asyncJobId(),lease.generation(),lease.attempt(),item.leaseToken(),parent.attempts());
    }
    private static IllegalStateException mismatch(){return new IllegalStateException("DEBUG_FLOW_PROGRAM_CHANGED");}
}
