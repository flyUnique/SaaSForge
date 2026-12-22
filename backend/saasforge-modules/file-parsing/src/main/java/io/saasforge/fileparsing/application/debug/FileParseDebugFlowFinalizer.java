package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.debug.FileParseDebugOutcome;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Final assertions/publication require a real current parent lease and complete independent graph proofs. */
public final class FileParseDebugFlowFinalizer implements FileParseDebugRunExecutor.FlowFinalizer {
    /** Native binding maps proven graph values and independently owned legacy sides; it cannot issue a proof. */
    @FunctionalInterface public interface Outcomes {
        Map<FileParseDebugPlan.Side,FileParseDebugOutcome> resolve(FileParseDebugExecution execution,FileParseDebugPlan.Case selected,
                Map<FileParseDebugPlan.Side,List<VerifiedFlowResult>> graphs);
    }
    private final FileParseDebugRepository repository;
    private final FileParseDebugExecutionOwner owners;
    private final FileParseFlowRunRepository flows;
    private final FileParseFlowProofVerifier proofs;
    private final FileParseDebugOutputService outputs;
    private final FileParseDebugEvaluation evaluation;
    private final Outcomes outcomes;
    private final ObjectMapper json;
    private final Clock clock;
    public FileParseDebugFlowFinalizer(FileParseDebugRepository repository,FileParseDebugExecutionOwner owners,FileParseFlowRunRepository flows,
            FileParseFlowProofVerifier proofs,FileParseDebugOutputService outputs,FileParseDebugEvaluation evaluation,Outcomes outcomes,ObjectMapper json,Clock clock) {
        this.repository=Objects.requireNonNull(repository);this.owners=Objects.requireNonNull(owners);this.flows=Objects.requireNonNull(flows);
        this.proofs=Objects.requireNonNull(proofs);this.outputs=Objects.requireNonNull(outputs);this.evaluation=Objects.requireNonNull(evaluation);
        this.outcomes=Objects.requireNonNull(outcomes);this.json=io.saasforge.common.json.JsonContractSupport.strictCopy(json);this.clock=Objects.requireNonNull(clock);
    }
    @Override public void finish(FileParseDebugRepository.CaseFinalizeLease finalized,AsyncJob actualParent) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("DEBUG_FLOW_FINALIZE_IO_IN_TRANSACTION");
        if(finalized.parentJobAttempt()!=actualParent.attempts())throw new IllegalStateException("DEBUG_FLOW_FINALIZE_PARENT_CHANGED");
        var lease=finalized.lease();var item=lease.runCase();var run=owners.requireParent(actualParent);
        var execution=new FileParseDebugExecution(item.scope(),item.runId(),item.runCaseId(),run.asyncJobId(),lease.generation(),lease.attempt(),
                item.leaseToken(),finalized.parentJobAttempt());
        if(!owners.requireActive(execution).equals(run) || !run.deadline().isAfter(clock.instant()))throw mismatch();
        var revision=repository.findRevision(run.scope(),item.revisionId()).orElseThrow(FileParseDebugFlowFinalizer::mismatch);
        var selected=FileParseDebugPlan.frozenCase(run,item,revision);
        var supervision=repository.flowSupervision(run.scope(),run.runId(),item.runCaseId()).orElseThrow(FileParseDebugFlowFinalizer::mismatch);
        if(supervision.generation()!=lease.generation() || supervision.caseAttempt()!=lease.attempt() || !repository.flowDrained(supervision))throw mismatch();
        var scope=new FileParseFlowScope(run.scope().tenantId(),run.scope().sourceAppId());
        var history=FileParseDebugFlowHistory.read(flows,scope,run.runId(),item.runCaseId());
        if(history.isEmpty() || !history.stream().map(graph -> new FileParseFlowRunRef(scope,graph.id())).toList().containsAll(supervision.flowRefs()))throw mismatch();
        var required=new HashSet<String>();
        for(var side:selected.plans())for(var root:FileParseDebugTechnicalPlan.parse(side).roots())for(var stage:side.target().definition().stages())
            if(!stage.skipped() && stage.frozenFlow()!=null && stage.stageCode().ordinal()<FileParseStageCode.BUSINESS_MATCH.ordinal())
                required.add(new FileParseFlowOwner.DebugOwner(scope,run.runId(),item.runCaseId(),FileParseFlowOwner.Side.valueOf(side.side().name()),root.rootCode(),
                        stage.stageCode(),FileParseDebugFlowHistory.purpose(run.mode(),stage.stageCode()),null,side.digest(),null).slot());
        var verified=new EnumMap<FileParseDebugPlan.Side,List<VerifiedFlowResult>>(FileParseDebugPlan.Side.class);
        var seen=new HashSet<String>();
        for(var graph:history) {
            if(!(graph.owner() instanceof FileParseFlowOwner.DebugOwner owner) || !owner.scope().equals(scope) || !owner.runId().equals(run.runId())
                    || !owner.runCaseId().equals(item.runCaseId()) || graph.ownerGeneration()!=run.generation() || !graph.parentJobId().equals(actualParent.jobId())
                    || graph.activeReceiptId()!=null || !graph.deadline().equals(run.deadline()) || !graph.definition().debugSnapshotDigest().equals(run.frozenDigest())
                    || !graph.definition().debugSnapshotRef().equals("debug-run:"+run.runId()) || !seen.add(owner.slot()))throw mismatch();
            var side=selected.plans().stream().filter(plan -> plan.side().name().equals(owner.side().name()) && plan.digest().equals(owner.sidePlanDigest()))
                    .findFirst().orElseThrow(FileParseDebugFlowFinalizer::mismatch);
            if(FileParseDebugTechnicalPlan.parse(side).roots().stream().noneMatch(root -> root.rootCode().equals(owner.rootCode())))throw mismatch();
            if(graph.state()!=FileParseFlowState.SUCCEEDED)throw new FileParseStageExecutionException("DEBUG_FLOW_EXECUTION_FAILED",false);
            required.remove(owner.slot());
            verified.computeIfAbsent(side.side(),ignored -> new ArrayList<>()).add(proofs.prove(owner,new FileParseFlowRunRef(scope,graph.id())));
        }
        if(!required.isEmpty())throw new IllegalStateException("DEBUG_FLOW_CLOSURE_INCOMPLETE");
        owners.requireActive(execution);
        var immutable=new EnumMap<FileParseDebugPlan.Side,List<VerifiedFlowResult>>(FileParseDebugPlan.Side.class);verified.forEach((side,values) -> immutable.put(side,List.copyOf(values)));
        var resolved=Map.copyOf(outcomes.resolve(execution,selected,Map.copyOf(immutable)));
        if(!resolved.keySet().equals(selected.plans().stream().map(FileParseDebugPlan::side).collect(java.util.stream.Collectors.toSet())))throw mismatch();
        var expected=json.readTree(outputs.readExpected(execution,FileParseDebugRunService.MAXIMUM_BYTES));
        var result=evaluation.evaluate(expected,revision.assertions(),resolved.get(FileParseDebugPlan.Side.BASELINE),resolved.get(FileParseDebugPlan.Side.CANDIDATE));
        int maximum=selected.plans().stream().map(FileParseDebugTechnicalPlan::parse).mapToInt(plan -> plan.limits().maximumBytes()).min().orElseThrow();
        var prepared=outputs.prepare(execution,json.writeValueAsBytes(result.output()),json.writeValueAsBytes(result.diff()),maximum);
        outputs.publish(prepared,FileParseDebugRecords.CaseState.valueOf(result.status().name()),result.errorCode(),() -> {
            // Executed by the owning OUTPUT/DIFF transaction alongside its source/File/lease/pin checks.
            for(var graph:history)if(!flows.find(new FileParseFlowRunRef(scope,graph.id())).filter(graph::equals).isPresent())throw mismatch();
        });
    }
    private static IllegalStateException mismatch(){return new IllegalStateException("DEBUG_FLOW_FINALIZE_CLOSURE_CHANGED");}
}
