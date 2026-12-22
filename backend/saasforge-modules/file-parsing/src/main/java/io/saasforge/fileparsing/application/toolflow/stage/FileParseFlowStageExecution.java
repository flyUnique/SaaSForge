package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowAdvanceResult;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowFailureException;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowStageInvocation;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageExecutionPort;
import io.saasforge.security.ExecutionScope;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Coordinates only with the captured physical parent claim; all graph effects remain in child Jobs. */
public final class FileParseFlowStageExecution implements FileParseFlowStageExecutionPort {
    private final FileParseFlowExecutionService execution;
    private final FileParseFlowRunRepository runs;
    private final AsyncJobRepository jobs;
    private final FileParseFlowProofVerifier proofs;
    private final Clock clock;
    public FileParseFlowStageExecution(FileParseFlowExecutionService execution,FileParseFlowRunRepository runs,AsyncJobRepository jobs,
            FileParseFlowProofVerifier proofs,Clock clock) {
        this.execution=Objects.requireNonNull(execution);this.runs=Objects.requireNonNull(runs);this.jobs=Objects.requireNonNull(jobs);
        this.proofs=Objects.requireNonNull(proofs);this.clock=Objects.requireNonNull(clock);
    }
    @Override public Completion execute(FileParseFlowStageInvocation invocation) {
        var admission=invocation.admission();
        currentParent(admission,invocation.parentJobAttempt());
        var ref=execution.open(admission);var run=runs.find(ref).orElseThrow(()->new IllegalStateException("FLOW_RUN_UNAVAILABLE"));
        currentWindow(admission,run);
        var window=admission.window();Instant stop=clock.instant().plusSeconds(2);if(stop.isAfter(window.deadline()))stop=window.deadline();
        if(invocation.coordinationStop()!=null && invocation.coordinationStop().isBefore(stop))stop=invocation.coordinationStop();
        var authority=new FlowExecutionAuthority(window.ownerGeneration(),run.generation(),window.parentJobId(),window.number(),window.deadline(),
                window.parentJobId(),invocation.parentJobAttempt(),window.supervisionGeneration(),window.supervisionAttempt(),run.inputDigest(),run.planDigest(),stop);
        var result=invocation.coordinationStop()==null?execution.advance(ref,authority):execution.advanceUntil(ref,authority,stop);
        return switch(result) {
            case FileParseFlowAdvanceResult.Complete complete -> {
                currentParent(admission,invocation.parentJobAttempt());
                var verified=proofs.prove(admission.owner(),ref);
                if(!CanonicalJson.sha256Hex(verified.result().value()).equals(CanonicalJson.sha256Hex(complete.output().json())))
                    throw new IllegalArgumentException("FLOW_STAGE_COMPLETION_MISMATCH");
                currentParent(admission,invocation.parentJobAttempt());
                yield new Completion(verified.proof(),verified.result());
            }
            case FileParseFlowAdvanceResult.Pending pending -> throw new FileParseFlowPending(pending.nextRunAt(),pending.reason(),List.of(ref));
            case FileParseFlowAdvanceResult.BlockedUnknown blocked -> throw new FileParseFlowPending(clock.instant().plusSeconds(2),"NATIVE_UNKNOWN",List.of(ref));
            case FileParseFlowAdvanceResult.Failed failed -> throw new FileParseFlowFailureException(failed);
        };
    }
    private void currentParent(FileParseFlowAdmission admission,int capturedAttempt) {
        var scope=admission.owner().scope();var window=admission.window();
        var job=jobs.findById(scope.tenantId(),scope.sourceAppId(),window.parentJobId())
                .orElseThrow(()->new IllegalStateException("FLOW_PARENT_EXECUTION_STALE"));
        if(job.executionScope()!=ExecutionScope.APP || !scope.tenantId().equals(job.tenantId()) || !scope.sourceAppId().equals(job.sourceAppId())
                || !window.parentJobId().equals(job.jobId()) || job.status()!=AsyncJobStatus.RUNNING || job.attempts()!=capturedAttempt
                || !window.deadline().isAfter(clock.instant()))throw new IllegalStateException("FLOW_PARENT_EXECUTION_STALE");
    }
    private static void currentWindow(FileParseFlowAdmission admission,FileParseFlowRuntimeRecords.FlowRunSnapshot run) {
        var window=admission.window();
        if(!run.owner().equals(admission.owner()) || run.ownerGeneration()!=window.ownerGeneration() || !run.parentJobId().equals(window.parentJobId())
                || !Objects.equals(run.activeReceiptId(),window.activeReceiptId()) || run.executionWindowNo()!=window.number()
                || !run.deadline().equals(window.deadline()) || !run.planDigest().equals(admission.plan().digest()) || !run.inputDigest().equals(admission.input().digest()))
            throw new IllegalStateException("FLOW_STAGE_WINDOW_STALE");
    }
}
