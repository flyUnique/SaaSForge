package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowAdvanceResult;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Golden parent ticks coordinate real child slots; only the repository grants a fresh Case finalize lease. */
public final class FileParseDebugFlowCoordinator {
    public sealed interface Result permits Waiting,Ready { }
    public record Waiting(FileParseDebugRepository.DebugFlowSupervision supervision,Instant nextRunAt,String reason) implements Result { }
    public record Ready(FileParseDebugRepository.CaseFinalizeLease finalizeLease) implements Result { }
    private final FileParseDebugRepository repository;
    private final FileParseDebugExecutionOwner owners;
    private final FileParseFlowRunRepository runs;
    private final FileParseFlowExecutionService engine;
    private final Clock clock;
    public FileParseDebugFlowCoordinator(FileParseDebugRepository repository,FileParseDebugExecutionOwner owners,
            FileParseFlowRunRepository runs,FileParseFlowExecutionService engine,Clock clock) {
        this.repository=Objects.requireNonNull(repository); this.owners=Objects.requireNonNull(owners);
        this.runs=Objects.requireNonNull(runs); this.engine=Objects.requireNonNull(engine); this.clock=Objects.requireNonNull(clock);
    }
    public Result advance(FileParseDebugRepository.DebugFlowSupervision supervision,AsyncJob claimed) {
        Instant stop=clock.instant().plusSeconds(2);
        var run=owners.requireParent(claimed);
        if (claimed.status()!=AsyncJobStatus.RUNNING || claimed.cancellationRequestedAt()!=null
                || !List.of(FileParseDebugRecords.RunState.RUNNING,FileParseDebugRecords.RunState.WAITING_RESOURCE,
                        FileParseDebugRecords.RunState.WAITING_NODES,FileParseDebugRecords.RunState.BLOCKED_UNKNOWN).contains(run.state())
                || !run.scope().equals(supervision.scope()) || !run.runId().equals(supervision.runId())
                || run.generation()!=supervision.generation() || !run.deadline().equals(supervision.deadline())
                || !run.deadline().isAfter(clock.instant()) || !run.deadline().equals(claimed.timeoutAt())
                || repository.flowSupervision(run.scope(),run.runId(),supervision.runCaseId()).filter(supervision::equals).isEmpty())
            throw new IllegalStateException("DEBUG_FLOW_SUPERVISION_CHANGED");
        if(repository.flowDrained(supervision))return finalizeCase(supervision,claimed);
        var refs=supervision.flowRefs();
        // Physical ticks rotate the bounded batch, retaining the original logical Case supervision.
        int offset=(int)((claimed.attempts()-1L)%refs.size()); boolean unknown=false;
        for(int n=0;n<Math.min(64,refs.size()) && clock.instant().isBefore(stop);n++) {
            var ref=refs.get((offset+n)%refs.size());
            var flow=runs.find(ref).orElseThrow(); requireFlow(run,supervision,flow);
            if(flow.state().terminal())continue;
            Instant leaseUntil=clock.instant().plusSeconds(30);
            if(leaseUntil.isAfter(run.deadline()))leaseUntil=run.deadline();
            var authority=new FlowExecutionAuthority(run.generation(),flow.generation(),claimed.jobId(),supervision.executionWindowNo(),run.deadline(),
                    claimed.jobId(),claimed.attempts(),supervision.generation(),supervision.caseAttempt(),flow.inputDigest(),flow.planDigest(),leaseUntil);
            var result=engine.advanceUntil(ref,authority,stop);
            unknown|=result instanceof FileParseFlowAdvanceResult.BlockedUnknown;
        }
        owners.requireParent(claimed);
        if(repository.flowDrained(supervision))return finalizeCase(supervision,claimed);
        Instant next=clock.instant().plusSeconds(2);
        if(next.isAfter(run.deadline()))next=run.deadline();
        return new Waiting(supervision,next,unknown?"UNKNOWN":"NODES");
    }
    private Ready finalizeCase(FileParseDebugRepository.DebugFlowSupervision supervision,AsyncJob claimed) {
        owners.requireParent(claimed);
        return new Ready(repository.resumeCaseFlow(supervision,claimed,clock.instant()));
    }
    private static void requireFlow(FileParseDebugRecords.Run run,FileParseDebugRepository.DebugFlowSupervision supervision,
            FileParseFlowRuntimeRecords.FlowRunSnapshot flow) {
        if (!(flow.owner() instanceof FileParseFlowOwner.DebugOwner owner) || !owner.scope().tenantId().equals(run.scope().tenantId())
                || !owner.scope().sourceAppId().equals(run.scope().sourceAppId()) || !owner.runId().equals(run.runId())
                || !owner.runCaseId().equals(supervision.runCaseId()) || flow.ownerGeneration()!=supervision.generation()
                || flow.executionWindowNo()!=supervision.executionWindowNo() || !flow.parentJobId().equals(run.asyncJobId())
                || flow.activeReceiptId()!=null || !flow.deadline().equals(run.deadline())
                || !run.frozenDigest().equals(flow.definition().debugSnapshotDigest()))
            throw new IllegalStateException("DEBUG_FLOW_SLOT_CHANGED");
    }
}
