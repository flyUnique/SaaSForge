package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.expression.error.ExpressionException;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowCoordinationExpiredException;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDelta;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRuntimeRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryPort;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

/** Bounded coordination; only pure EVAL runs inline, outside every owning DB transaction. */
public final class FileParseFlowExecutionService {
    private final FileParseFlowRunRepository runs;
    private final FileParseFlowRuntimeRepository runtime;
    private final FileParseFlowPlanResolver plans;
    private final FileParseFlowExpressionAdapter expressions;
    private final FileParseFlowReducer reducer;
    private final Clock clock;
    private final FileParseFlowRecoveryPort recovery;
    public FileParseFlowExecutionService(FileParseFlowRunRepository runs,FileParseFlowRuntimeRepository runtime,FileParseFlowPlanResolver plans,
            FileParseFlowExpressionAdapter expressions,FileParseFlowReducer reducer,Clock clock,FileParseFlowRecoveryPort recovery) {
        this.runs=Objects.requireNonNull(runs);this.runtime=Objects.requireNonNull(runtime);this.plans=Objects.requireNonNull(plans);
        this.expressions=Objects.requireNonNull(expressions);this.reducer=Objects.requireNonNull(reducer);this.clock=Objects.requireNonNull(clock);
        this.recovery=Objects.requireNonNull(recovery);
    }
    public FileParseFlowRunRef open(FileParseFlowAdmission admission) {
        var run=runs.freeze(admission.owner(),admission.plan(),admission.input(),admission.window());return new FileParseFlowRunRef(admission.owner().scope(),run.id());
    }
    public FileParseFlowAdvanceResult advance(FileParseFlowRunRef ref,FlowExecutionAuthority authority) {
        return advanceUntil(ref,authority,clock.instant().plusSeconds(2));
    }
    /** Several Golden slots share one tick. Recovery and control consume this same deadline. */
    public FileParseFlowAdvanceResult advanceUntil(FileParseFlowRunRef ref,FlowExecutionAuthority authority,Instant sharedStop) {
        Instant localStop=clock.instant().plusSeconds(2);
        Instant stop=Objects.requireNonNull(sharedStop).isBefore(localStop)?sharedStop:localStop;
        if(authority.leaseUntil().isBefore(stop))stop=authority.leaseUntil();
        try {
            return coordinate(ref,authority,stop);
        } catch(FileParseFlowCoordinationExpiredException expired) {
            if(!expired.matches(ref,authority) || clock.instant().isBefore(authority.leaseUntil()))throw expired;
            return pending(ref,authority,"CONTROL");
        }
    }
    private FileParseFlowAdvanceResult coordinate(FileParseFlowRunRef ref,FlowExecutionAuthority authority,Instant stop) {
        if(!clock.instant().isBefore(stop))return yieldPending(ref,authority,"CONTROL");
        recovery.recoverUntil(ref,authority,clock,stop);
        for(int tick=0;tick<16 && clock.instant().isBefore(stop);tick++) {
            var loaded=runtime.load(ref,authority);
            if(!clock.instant().isBefore(stop))return yieldPending(ref,authority,"CONTROL");
            var resolved=plans.resolve(loaded.run());
            if(!clock.instant().isBefore(stop))return yieldPending(ref,authority,"CONTROL");
            if(!resolved.plan().digest().equals(loaded.run().planDigest()))throw new IllegalArgumentException("FLOW_PLAN_DRIFT");
            var raw=loaded.facts();
            var facts=new FileParseFlowRuntimeRecords.FlowRuntimeSnapshot(raw.versionNo(),raw.now(),raw.nodes(),raw.manifests(),raw.decisions(),raw.evaluations(),
                    resolved.emptyCollectionAllowed(),resolved.collectOutcomesAllowed(),raw.unknownNodes());
            var delta=reducer.advance(loaded.run(),resolved.plan(),facts);
            if(!clock.instant().isBefore(stop))return yieldPending(ref,authority,"CONTROL");
            if(!runtime.commit(ref,authority,facts.versionNo(),delta))continue;
            switch(delta.status()) {
                case COMPLETE: return new FileParseFlowAdvanceResult.Complete(ref,delta.output());
                case FAILED: return new FileParseFlowAdvanceResult.Failed(ref,delta.failure(),delta.failureSummary());
                case BLOCKED_UNKNOWN: return new FileParseFlowAdvanceResult.BlockedUnknown(ref);
                default: break;
            }
            for(var evaluation:delta.evaluations()) {
                if(!clock.instant().isBefore(stop))return yieldPending(ref,authority,"CONTROL");
                var reservation=runtime.reserveEvaluation(ref,authority,evaluation);if(reservation.isEmpty())continue;
                if(!clock.instant().isBefore(stop))return yieldPending(ref,authority,"CONTROL");
                try {
                    var result=expressions.evaluate(evaluation.plan(),evaluation.inputs());
                    if(!clock.instant().isBefore(stop))return yieldPending(ref,authority,"CONTROL");
                    runtime.acceptEvaluation(ref,authority,reservation.orElseThrow(),evaluation,result);
                } catch(ExpressionException invalid) {
                    if(!clock.instant().isBefore(stop))return yieldPending(ref,authority,"CONTROL");
                    String safeCode="FLOW_"+invalid.code().name();runtime.failEvaluation(ref,authority,reservation.orElseThrow(),safeCode);
                    var failure=FileParseFlowReducer.hard(safeCode);
                    return new FileParseFlowAdvanceResult.Failed(ref,failure,FileParseFlowRuntimeRecords.FailureSummary.of(failure,false));
                }
            }
            for(var manifest:delta.manifests()) {
                if(!clock.instant().isBefore(stop))return yieldPending(ref,authority,"CONTROL");
                runtime.freezeManifest(ref,authority,manifest);
            }
            if(delta.actionCount()==0)return yieldPending(ref,authority,delta.waitReason());
        }
        return yieldPending(ref,authority,"CONTROL");
    }
    private FileParseFlowAdvanceResult.Pending yieldPending(FileParseFlowRunRef ref,FlowExecutionAuthority authority,String reason) {
        // A spent local lease cannot hide a changed owner/Job/receipt/window or the true execution deadline.
        // The repository checks those durable fences before emitting the narrowly handled expiry signal.
        if(!authority.leaseUntil().isAfter(clock.instant()))runtime.load(ref,authority);
        return pending(ref,authority,reason);
    }
    private FileParseFlowAdvanceResult.Pending pending(FileParseFlowRunRef ref,FlowExecutionAuthority authority,String reason) {
        Instant next=clock.instant().plusSeconds(2);if(next.isAfter(authority.deadline()))next=authority.deadline();
        return new FileParseFlowAdvanceResult.Pending(ref,next,reason==null?"NODES":reason);
    }
}
