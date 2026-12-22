package io.saasforge.fileparsing.adapter.file;

import io.saasforge.file.application.DiscardFileUploadCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.fileparsing.application.tooldebug.ToolDebugRetentionService;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.FileState;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Staging;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.State;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRepository;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.port.RetentionPhysicalCleanupGuard;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.util.List;

/** Persistent tombstones remain eligible for late-write sweeps; a timed out put is never proof of absence. */
public final class ToolDebugStagingCleanup {
    private final ToolDebugRepository repository;private final FileApplicationService files;private final ToolDebugRetentionService retention;private final TransactionTemplate tx;private final TransactionTemplate outside;private final RetentionPhysicalCleanupGuard physical;private final Clock clock;
    public ToolDebugStagingCleanup(ToolDebugRepository repository,FileApplicationService files,ToolDebugRetentionService retention,TransactionTemplate tx,RetentionPhysicalCleanupGuard physical,Clock clock){this.repository=repository;this.files=files;this.retention=retention;this.tx=tx;this.physical=physical;this.clock=clock;outside=new TransactionTemplate(tx.getTransactionManager());outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);}
    public boolean cleanup(RetentionCleanupContext context,Staging candidate){
        retention.requireCleanup(context);
        var value=tx.execute(status->{repository.session(candidate.scope(),candidate.sessionId(),true).orElseThrow();var run=candidate.runId()==null?null:repository.run(candidate.scope(),candidate.runId(),true).orElseThrow();
            var execution=execution(candidate);files.lockInternalReferencesForRelease(execution,List.of(candidate.fileCode()));var current=repository.staging(candidate.scope(),candidate.id(),true).orElseThrow();
            if(current.nextCleanupAt().isAfter(clock.instant())||retention.held(current))return null;
            if(run!=null&&(run.state()==State.UNKNOWN||repository.hasUnresolvedNative(run.scope(),run.id())||run.referencesReleasedAt()==null&&current.state()==FileState.PUBLISHED||!run.terminal()&&run.deadline().plusSeconds(60).isAfter(clock.instant())))return null;
            var session=repository.session(current.scope(),current.sessionId(),false).orElseThrow();
            if(current.runId()==null&&(session.expiresAt().isAfter(clock.instant())||repository.hasArtifactConsumers(current.scope(),current.id())))return null;
            if(current.state()!=FileState.DELETING&&current.state()!=FileState.PUBLISHED&&current.hardDeadline().plusSeconds(60).isAfter(clock.instant()))return null;
            var deleting=next(current,context.currentJobId());if(!repository.updateStaging(current,deleting))throw new IllegalStateException("TOOL_DEBUG_CLEANUP_CONFLICT");
            files.discardOwnUpload(new DiscardFileUploadCommand(execution,current.fileCode(),ToolDebugFileAdapter.binding(current).bizType(),ToolDebugFileAdapter.binding(current).bizId()));return deleting;
        });
        if(value==null)return false;
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive())
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){@Override public void afterCompletion(int status){if(status==STATUS_COMMITTED)outside.executeWithoutResult(ignored->physical(context,value));}});
        else outside.executeWithoutResult(ignored->physical(context,value));
        return true;
    }
    private void physical(RetentionCleanupContext context,Staging file){if(retention.held(file))return;physical.executeIfNotHeld(context,"file-internal-upload",file.fileId(),()->{
        var current=repository.staging(file.scope(),file.id(),false).orElseThrow();if(current.state()!=FileState.DELETING||retention.held(current))return false;
        return files.cleanupDiscardedUpload(new DiscardFileUploadCommand(execution(current),current.fileCode(),ToolDebugFileAdapter.binding(current).bizType(),ToolDebugFileAdapter.binding(current).bizId()));
    });}
    private Staging next(Staging s,Long job){return new Staging(s.id(),s.scope(),s.sessionId(),s.runId(),s.asyncJobId(),s.jobAttempt(),s.role(),s.parentArtifactId(),s.fileId(),s.fileCode(),s.filename(),s.contentType(),s.sizeBytes(),s.digest(),s.executionReference(),FileState.DELETING,s.createdAt(),s.hardDeadline(),clock.instant().plusSeconds(3600),job,s.versionNo()+1,s.tenantContext(),s.appContext());}
    private static SecurityContext execution(Staging s){return SecurityContext.systemExecution(s.tenantContext(),s.appContext(),null,s.executionReference());}
}
