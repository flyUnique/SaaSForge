package io.saasforge.fileparsing.application.tooldebug;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.FileState;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Staging;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.State;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRepository;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionHoldLookup;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.util.List;
import java.util.Set;

/** Releases owner references only; immutable execution and native outcome history remain available to reconciliation. */
public final class ToolDebugRetentionService {
    public static final String RUN_TARGET="file-parse-tool-debug-run";
    public static final String SESSION_TARGET="file-parse-tool-debug-session";
    public static final String FILE_TARGET="file-parse-tool-debug-staging";
    private final ToolDebugRepository repository;
    private final AsyncJobRepository jobs;
    private final RetentionHoldLookup holds;
    private final TransactionTemplate tx;
    private final Clock clock;
    public ToolDebugRetentionService(ToolDebugRepository repository,AsyncJobRepository jobs,RetentionHoldLookup holds,TransactionTemplate tx,Clock clock){this.repository=repository;this.jobs=jobs;this.holds=holds;this.tx=tx;this.clock=clock;}
    public boolean release(RetentionCleanupContext context,Long id){
        requireCleanup(context);
        var candidate=repository.retentionRun(context.tenantId(),context.sourceAppId(),id).orElse(null);
        if(candidate==null)return false;
        return Boolean.TRUE.equals(tx.execute(status->{repository.session(candidate.scope(),candidate.sessionId(),true).orElseThrow();var run=repository.run(candidate.scope(),id,true).orElseThrow();var job=jobs.findByIdForUpdate(run.scope().tenantId(),run.scope().sourceAppId(),run.asyncJobId()).orElseThrow();
            if(!run.terminal()||run.state()==State.UNKNOWN||run.referencesReleasedAt()!=null||run.retentionExpiresAt()==null||run.retentionExpiresAt().isAfter(clock.instant())||repository.hasUnresolvedNative(run.scope(),id)||!Set.of(AsyncJobStatus.SUCCEEDED,AsyncJobStatus.FAILED,AsyncJobStatus.CANCELLED,AsyncJobStatus.TIMEOUT).contains(job.status()))return false;
            if(repository.artifacts(run.scope(),run.id(),0,1000).stream().anyMatch(a->repository.hasArtifactConsumers(run.scope(),a.id())))return false;
            var owned=repository.stagedFiles(run.scope(),run.sessionId(),run.id());
            if(held(context,RUN_TARGET,id)||held(context,SESSION_TARGET,run.sessionId())||owned.stream().anyMatch(this::held)||run.inputArtifactId()!=null&&repository.staging(run.scope(),run.inputArtifactId(),false).map(this::held).orElse(true))return false;
            return repository.updateRun(run,ToolDebugService.change(run,run.state(),run.startedAt(),run.finishedAt(),run.errorCode(),run.outputArtifactId(),run.jobAttempt(),run.retentionExpiresAt(),clock.instant(),context.currentJobId()));
        }));
    }
    public boolean held(Staging file){var context=new RetentionCleanupContext(file.scope().tenantId(),file.scope().sourceAppId(),null,clock.instant(),clock.instant(),false,RetentionResourceScope.APP);return held(context,FILE_TARGET,file.id())||held(context,SESSION_TARGET,file.sessionId())||file.runId()!=null&&held(context,RUN_TARGET,file.runId())||held(context,"file-internal-upload",file.fileId());}
    private boolean held(RetentionCleanupContext context,String target,Long id){return !holds.heldResourceIds(context,target,Set.of(id),clock.instant()).isEmpty();}
    public void requireCleanup(RetentionCleanupContext context){
        if(context.currentJobId()==null||context.resourceScope()!=RetentionResourceScope.APP||context.dryRun())throw new IllegalArgumentException("TOOL_DEBUG_CLEANUP_CONTEXT_REQUIRED");
        var candidate=jobs.findById(context.currentJobId()).orElseThrow();
        var job=candidate.executionScope()==io.saasforge.security.ExecutionScope.PLATFORM?jobs.findPlatformById(candidate.jobId()).orElseThrow():jobs.findById(candidate.tenantId(),context.sourceAppId(),candidate.jobId()).orElseThrow();
        if(!"data_retention_cleanup".equals(job.jobType())||job.status()!=AsyncJobStatus.RUNNING||job.cancellationRequestedAt()!=null||job.timeoutAt()==null||!job.timeoutAt().isAfter(clock.instant()))throw new IllegalStateException("TOOL_DEBUG_CLEANUP_JOB_INACTIVE");
    }
}
