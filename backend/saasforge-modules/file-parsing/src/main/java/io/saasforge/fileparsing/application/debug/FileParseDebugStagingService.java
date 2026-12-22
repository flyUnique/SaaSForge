package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.file.application.DiscardFileUploadCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunState;
import io.saasforge.fileparsing.core.debug.FileParseDebugStaging;
import io.saasforge.fileparsing.core.debug.FileParseDebugStaging.Role;
import io.saasforge.fileparsing.core.debug.FileParseDebugStaging.State;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseDebugStagingRepository;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionHoldLookup;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Durable upload protocol. Object IO never runs under a database transaction or owner/File locks. */
public final class FileParseDebugStagingService {
    public static final String TARGET_CODE="file-parse-debug-staging";
    public static final Duration MAXIMUM_LIFETIME=Duration.ofMinutes(15);
    public static final Duration CLEANUP_GRACE=Duration.ofMinutes(1);
    public static final Duration RECONCILE_INTERVAL=Duration.ofHours(1);
    private final FileParseDebugStagingRepository staging;
    private final FileParseDebugRepository owners;
    private final FileApplicationService files;
    private final RetentionHoldLookup holds;
    private final TransactionTemplate transactions;
    private final TransactionTemplate outside;
    private final Clock clock;
    private final io.saasforge.asynctask.port.AsyncJobRepository jobs;
    private final io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort flowAuthority;
    public FileParseDebugStagingService(FileParseDebugStagingRepository staging,FileParseDebugRepository owners,
            FileApplicationService files,RetentionHoldLookup holds,TransactionTemplate transactions,Clock clock,io.saasforge.asynctask.port.AsyncJobRepository jobs) {
        this(staging,owners,files,holds,transactions,clock,jobs,null);
    }
    public FileParseDebugStagingService(FileParseDebugStagingRepository staging,FileParseDebugRepository owners,
            FileApplicationService files,RetentionHoldLookup holds,TransactionTemplate transactions,Clock clock,
            io.saasforge.asynctask.port.AsyncJobRepository jobs,
            io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort flowAuthority) {
        this.flowAuthority=flowAuthority;
        this.staging=Objects.requireNonNull(staging); this.owners=Objects.requireNonNull(owners); this.files=Objects.requireNonNull(files);
        this.holds=Objects.requireNonNull(holds); this.transactions=new TransactionTemplate(transactions.getTransactionManager());
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.outside=new TransactionTemplate(transactions.getTransactionManager()); this.outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        this.clock=Objects.requireNonNull(clock); this.jobs=Objects.requireNonNull(jobs);
    }
    public void reserveExpected(SecurityContext actor,SecurityContext execution,Long caseId,Long revisionId,List<Long> sourceIds,FileAsset asset) {
        var scope=scope(actor); var owner=owners.findCase(scope,caseId).orElseThrow();
        if(owner.archived() || !actor.actor().actorId().equals(owner.updatedBy()) && owner.currentRevisionId()==null) throw conflict();
        var now=clock.instant(); var deadline=now.plus(MAXIMUM_LIFETIME);
        staging.insert(new FileParseDebugStaging(MybatisPlusIdGenerator.nextId(),scope,caseId,revisionId,sourceIds,owner.versionNo(),null,null,null,null,null,null,deadline,
                Role.EXPECTED,asset.fileId(),asset.fileCode(),asset.checksumSha256(),asset.sizeBytes(),execution,actor.actor().actorId(),deadline,now,State.RESERVED,0,deadline.plus(CLEANUP_GRACE)));
    }
    public void reserveOutput(SecurityContext execution,Long runId,Long runCaseId,Role role,FileAsset asset) {
        if(role==Role.EXPECTED || role==Role.EXTRACTED_JSON || role==Role.EVIDENCE) throw conflict();
        var scope=scope(execution); var run=owners.findRun(scope,runId).orElseThrow();
        var item=owners.pageRunCases(scope,runId,0,100).stream().filter(v -> v.runCaseId().equals(runCaseId)).findFirst().orElseThrow();
        var revision=owners.findRevision(scope,item.revisionId()).orElseThrow(); var owner=owners.findCase(scope,revision.caseId()).orElseThrow();
        if(run.state()!=RunState.RUNNING || item.state()!=CaseState.RUNNING) throw conflict();
        var now=clock.instant(); var deadline=min(run.deadline(),now.plus(MAXIMUM_LIFETIME));
        if(!now.isBefore(deadline) || !now.isBefore(item.leaseUntil())) throw conflict();
        requireCapacity(run,asset.sizeBytes());
        staging.insert(new FileParseDebugStaging(MybatisPlusIdGenerator.nextId(),scope,revision.caseId(),revision.revisionId(),List.of(revision.sourceRequestId()),owner.versionNo(),
                runId,runCaseId,run.asyncJobId(),run.generation(),item.attempt(),item.leaseToken(),item.leaseUntil(),role,asset.fileId(),asset.fileCode(),asset.checksumSha256(),asset.sizeBytes(),
                execution,run.requestedBy(),deadline,now,State.RESERVED,0,min(deadline,item.leaseUntil()).plus(CLEANUP_GRACE)));
    }
    /** Current exact case accepts the same known File upload, retaining its original storage execution. */
    public FileParseDebugStaging reclaimOcrOutput(SecurityContext execution, Long runId, Long runCaseId, FileAsset asset) {
        var scope = scope(execution);
        var previous = staging.find(scope, asset.fileCode(), true).orElse(null);
        if (previous == null) {
            reserveOutput(execution, runId, runCaseId, Role.OCR_RAW, asset);
            return staging.find(scope, asset.fileCode(), true).orElseThrow(FileParseDebugStagingService::conflict);
        }
        var run = owners.lockRun(scope, runId).orElseThrow(FileParseDebugStagingService::conflict);
        var item = owners.pageRunCases(scope, runId, 0, 100).stream().filter(value -> value.runCaseId().equals(runCaseId))
                .findFirst().orElseThrow(FileParseDebugStagingService::conflict);
        if (!Objects.equals(previous.runId(), runId) || !Objects.equals(previous.runCaseId(), runCaseId)
                || !Objects.equals(previous.asyncJobId(), run.asyncJobId()) || previous.generation() != run.generation()
                || previous.role() != Role.OCR_RAW || previous.flowAttemptId() != null
                || !previous.fileId().equals(asset.fileId()) || !previous.digest().equals(asset.checksumSha256())
                || previous.sizeBytes() != asset.sizeBytes() || run.state() != RunState.RUNNING
                || item.state() != CaseState.RUNNING || !Objects.equals(previous.revisionId(), item.revisionId())
                || !Objects.equals(previous.requestedBy(), run.requestedBy()) || !clock.instant().isBefore(previous.hardDeadline())
                || previous.state() != State.RESERVED && previous.state() != State.UPLOADING && previous.state() != State.UPLOADED) throw conflict();
        if (!staging.reclaimOcrOutput(previous, item.attempt(), item.leaseToken(), item.leaseUntil())) throw conflict();
        var current = staging.find(scope, asset.fileCode(), true).orElseThrow(FileParseDebugStagingService::conflict);
        requireLive(current);
        return current;
    }

    public void uploadOcrOutput(SecurityContext execution, String code,
            java.util.function.Supplier<io.saasforge.file.application.FileApplicationService.ReservedInternalUploadState> inspect,
            Runnable write) {
        requireOutside();
        var value = required(execution, code, false);
        requireLive(value);
        if (value.role() != Role.OCR_RAW) throw conflict();
        switch (value.state()) {
            case UPLOADED -> { }
            case RESERVED -> upload(execution,code,write);
            case UPLOADING -> {
                switch (inspect.get()) {
                    case CONFIRMED -> { }
                    case NOT_STARTED -> write.run();
                    case UNCONFIRMED -> throw conflict();
                }
                acknowledgeUpload(execution,code);
            }
            default -> throw conflict();
        }
    }

    public io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner lockFlowOrigin(
            io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner supplied) {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || flowAuthority==null) throw conflict();
        return flowAuthority.requireCurrent(supplied.lease());
    }
    private void requireCapacity(io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run run,long sizeBytes) {
        var actual=owners.lockRun(run.scope(),run.runId()).orElseThrow(FileParseDebugStagingService::conflict);
        if (actual.generation()!=run.generation() || !actual.asyncJobId().equals(run.asyncJobId()) || sizeBytes<0
                || sizeBytes>io.saasforge.fileparsing.core.debug.FileParseDebugRecords.MAXIMUM_RUN_BYTES
                || staging.reservedRunBytes(run.scope(),run.runId())>io.saasforge.fileparsing.core.debug.FileParseDebugRecords.MAXIMUM_RUN_BYTES-sizeBytes)
            throw new IllegalStateException("DEBUG_RUN_OUTPUT_BUDGET_EXCEEDED");
    }
    /** Dedicated Flow origin: real parent identity plus the actual immutable child attempt, no Case token. */
    public void reserveFlowOutput(SecurityContext execution,
            io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner supplied,Role role,FileAsset asset) {
        if (flowAuthority==null || role==Role.EXPECTED || role==Role.OUTPUT || role==Role.DIFF) throw conflict();
        var current=flowAuthority.requireCurrent(supplied.lease());
        if (!current.equals(supplied) || !scope(execution).equals(current.debugRun().scope())
                || execution.actor().actorType()!=io.saasforge.security.PrincipalType.SYSTEM || execution.actor().actorId()!=null
                || !execution.executionReference().equals(current.lease().executionRef())) throw conflict();
        var run=current.debugRun(); var item=current.runCase();
        var revision=owners.findRevision(run.scope(),item.revisionId()).orElseThrow(FileParseDebugStagingService::conflict);
        var caseOwner=owners.findCase(run.scope(),revision.caseId()).orElseThrow(FileParseDebugStagingService::conflict);
        var now=clock.instant(); var deadline=min(current.lease().authority().leaseUntil(),min(run.deadline(),now.plus(MAXIMUM_LIFETIME)));
        if (!now.isBefore(deadline)) throw conflict();
        requireCapacity(run,asset.sizeBytes());
        staging.insert(new FileParseDebugStaging(MybatisPlusIdGenerator.nextId(),run.scope(),revision.caseId(),revision.revisionId(),
                List.of(revision.sourceRequestId()),caseOwner.versionNo(),run.runId(),item.runCaseId(),run.asyncJobId(),run.generation(),item.attempt(),
                null,current.lease().authority().leaseUntil(),role,asset.fileId(),asset.fileCode(),asset.checksumSha256(),asset.sizeBytes(),
                execution,run.requestedBy(),deadline,now,State.RESERVED,0,deadline.plus(CLEANUP_GRACE),current.lease().attemptId()));
    }
    /** Durable intent is committed before the remote call. A process crash is deliberately not caught here. */
    public void upload(SecurityContext execution,String code,Runnable write) {
        requireOutside();
        transactions.executeWithoutResult(status -> {
            var value=required(execution,code,true); requireLive(value);
            if(value.state()!=State.RESERVED) throw conflict();
            transition(value,State.UPLOADING,value.nextCleanupAt(),null);
        });
        write.run();
        acknowledgeUpload(execution,code);
    }

    private void acknowledgeUpload(SecurityContext execution, String code) {
        transactions.executeWithoutResult(status -> {
            var value=required(execution,code,true);
            // A known return refines only the immutable original native intent. Publication still requires current authority.
            if (value.flowAttemptId()==null || value.flowOutputSnapshot()==null) requireLive(value);
            if(value.state()!=State.UPLOADING) throw conflict();
            transition(value,State.UPLOADED,value.nextCleanupAt(),null);
        });
    }
    /** Caller holds source/owner and all File locks; joins its publication transaction. */
    public void publish(SecurityContext execution,String code) {
        var value=required(execution,code,true); requireLive(value);
        if(value.state()!=State.UPLOADED) throw conflict();
        transition(value,State.PUBLISHED,value.nextCleanupAt(),null);
    }
    /** Current child accepts its exact original native File fact, including a qualified same-node native REUSE. */
    public <T> T publishFlow(io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner owner,
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference reference,
            java.util.function.Function<FileParseDebugStaging,T> publication) {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || flowAuthority==null) throw conflict();
        return flowAuthority.transactFile(owner.lease(),reference,(current,value) -> {
            if (!clock.instant().isBefore(owner.lease().authority().leaseUntil())
                    || value.state()!=State.UPLOADED && value.state()!=State.PUBLISHED) throw conflict();
            T result=publication.apply(value);
            flowAuthority.requireCurrent(owner.lease());
            if (value.state()==State.UPLOADED) transition(value,State.PUBLISHED,value.nextCleanupAt(),null);
            return result;
        });
    }
    public void discard(SecurityContext execution,String code) {
        requireOutside();
        var value=required(execution,code,false);
        var result=transactions.execute(status -> claim(value,null,true));
        if(result!=null && !physical(result)) throw new IllegalStateException("DEBUG_STAGING_CLEANUP_PENDING");
        if(result==null && value.state()!=State.PUBLISHED) throw new IllegalStateException("DEBUG_STAGING_CLEANUP_BLOCKED");
    }
    /** Joins the coordinator transaction. A committed claim survives crash before afterCompletion. */
    public boolean cleanup(RetentionCleanupContext context,Long id) { return cleanupBatch(context,List.of(id))==1; }
    public long cleanupBatch(RetentionCleanupContext context,List<Long> ids) {
        if(context.currentJobId()==null || context.currentJobId()<1 || context.resourceScope()!=RetentionResourceScope.APP
                || ids==null || ids.isEmpty() || ids.size()>1000) throw conflict();
        if(context.dryRun()) return 0;
        requireCleanupJob(context);
        var scope=new Scope(context.tenantId(),context.sourceAppId());
        var values=ids.stream().distinct().flatMap(id -> staging.find(scope,id).stream()).toList();
        if(values.isEmpty()) return 0;
        // The coordinator owns one transaction for the WHOLE batch. Acquire the union before any File lock.
        staging.lockExistingSourceRequests(scope,values.stream().flatMap(v -> v.sourceRequestIds().stream()).toList());
        values.stream().map(FileParseDebugStaging::caseId).distinct().sorted().forEach(id -> owners.lockCase(scope,id).orElseThrow(FileParseDebugStagingService::conflict));
        values.stream().map(FileParseDebugStaging::runId).filter(Objects::nonNull).distinct().sorted().forEach(id -> owners.lockRun(scope,id).orElseThrow(FileParseDebugStagingService::conflict));
        files.lockInternalReferencesForRelease(values.getFirst().execution(),values.stream().map(FileParseDebugStaging::fileCode).toList());
        long count=0;
        for(var value:values) {
            var result=claim(value,context.currentJobId(),false);
            if(result==null) continue;
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    if(status==STATUS_COMMITTED) outside.executeWithoutResult(ignored -> physical(result));
                }
            });
            count++;
        }
        return count;
    }
    void requireCleanupJob(RetentionCleanupContext context) {
        var job=jobs.findByIdForUpdate(io.saasforge.security.TenantIds.DEFAULT_PLATFORM_TENANT_ID,context.sourceAppId(),context.currentJobId())
                .orElseGet(() -> jobs.findPlatformById(context.currentJobId())
                        .flatMap(platform -> jobs.findByIdForUpdate(platform.tenantId(),platform.jobId())).orElseThrow(FileParseDebugStagingService::conflict));
        if(!"data_retention_cleanup".equals(job.jobType()) || job.status()!=io.saasforge.asynctask.core.AsyncJobStatus.RUNNING
                || job.cancellationRequestedAt()!=null || job.timeoutAt()!=null && !job.timeoutAt().isAfter(clock.instant())
                || job.executionScope()==io.saasforge.security.ExecutionScope.APP && !context.sourceAppId().equals(job.sourceAppId())) throw conflict();
    }
    /** Package-owned terminal cleanup entry; caller already holds the entire owner/File union. */
    void retirePublished(RetentionCleanupContext context,FileParseDebugStaging before) {
        requireCleanupJob(context);
        var value=required(before.execution(),before.fileCode(),true);
        if(!context.tenantId().equals(value.scope().tenantId()) || !context.sourceAppId().equals(value.scope().sourceAppId())
                || value.state()!=State.PUBLISHED || !staging.publishedDeletionAuthorized(value,clock.instant())
                || owners.hasFilePins(value.scope(),value.fileCode()) || held(value)) throw conflict();
        var metadata=files.describeOwnedContentAccessForUpdate(new io.saasforge.file.application.ReadOwnedFileContentCommand(
                value.execution(),value.scope().tenantId(),value.fileCode(),io.saasforge.file.application.FileAccessAction.DOWNLOAD,
                new io.saasforge.file.application.ExpectedFileBinding(value.bizType(),value.bizId(),value.bizRole()),java.util.Set.of(value.contentType())));
        if(!value.fileId().equals(metadata.fileId()) || !value.digest().equals(metadata.checksumSha256()) || value.sizeBytes()!=metadata.sizeBytes()) throw conflict();
        files.discardOwnUpload(command(value));
        if(!staging.beginOwnedDeletion(value,clock.instant().plus(RECONCILE_INTERVAL),context.currentJobId(),clock.instant())) throw conflict();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if(status==STATUS_COMMITTED) outside.executeWithoutResult(ignored -> physical(value));
            }
        });
    }
    private FileParseDebugStaging claim(FileParseDebugStaging before,Long jobId,boolean explicitDiscard) {
        staging.lockExistingSourceRequests(before.scope(),before.sourceRequestIds());
        owners.lockCase(before.scope(),before.caseId()).orElseThrow(FileParseDebugStagingService::conflict);
        if(before.runId()!=null) owners.lockRun(before.scope(),before.runId()).orElseThrow(FileParseDebugStagingService::conflict);
        files.lockInternalReferencesForRelease(before.execution(),List.of(before.fileCode()));
        var value=required(before.execution(),before.fileCode(),true);
        if(value.state()==State.PUBLISHED || owners.hasFilePins(value.scope(),value.fileCode())) return null;
        if(value.state()==State.OWNED_RECONCILING && !staging.publishedDeletionAuthorized(value,clock.instant())) return null;
        // Owner facts remain authoritative even if a prior version of the protocol left inconsistent ledger state.
        if(value.state()!=State.OWNED_RECONCILING && value.role()==Role.EXPECTED && owners.findRevision(value.scope(),value.revisionId()).isPresent()) return null;
        if(value.state()!=State.OWNED_RECONCILING && value.runId()!=null) {
            var item=owners.pageRunCases(value.scope(),value.runId(),0,100).stream().filter(v -> v.runCaseId().equals(value.runCaseId())).findFirst().orElseThrow(FileParseDebugStagingService::conflict);
            if(value.fileCode().equals(item.outputFileCode()) || value.fileCode().equals(item.diffFileCode())
                    || owners.technicalFiles(value.scope(),value.runId(),value.runCaseId()).stream().anyMatch(t -> t.fileCode().equals(before.fileCode()))) return null;
        }
        var now=clock.instant();
        if(!explicitDiscard && value.nextCleanupAt().isAfter(now)) return null;
        if(!explicitDiscard && value.state()!=State.RECONCILING && value.state()!=State.OWNED_RECONCILING && now.isBefore(expiry(value).plus(CLEANUP_GRACE))) return null;
        if(held(value)) return null;
        files.discardOwnUpload(command(value));
        transition(value,value.state()==State.OWNED_RECONCILING?State.OWNED_RECONCILING:State.RECONCILING,now.plus(RECONCILE_INTERVAL),jobId);
        return value;
    }
    private Instant expiry(FileParseDebugStaging value) {
        if(value.runId()==null) return value.hardDeadline();
        if (value.flowAttemptId()!=null) {
            try { return min(value.hardDeadline(),flowCurrent(value).lease().authority().leaseUntil()); }
            catch (IllegalStateException | IllegalArgumentException stale) { return min(value.hardDeadline(),value.leaseUntil()); }
        }
        var run=owners.findRun(value.scope(),value.runId()).orElseThrow(FileParseDebugStagingService::conflict);
        var item=owners.pageRunCases(value.scope(),value.runId(),0,100).stream().filter(v -> v.runCaseId().equals(value.runCaseId())).findFirst().orElseThrow(FileParseDebugStagingService::conflict);
        if(run.generation()==value.generation() && item.attempt()==value.attempt() && Objects.equals(item.leaseToken(),value.leaseToken())
                && run.state()==RunState.RUNNING && item.state()==CaseState.RUNNING) return min(value.hardDeadline(),item.leaseUntil());
        return min(value.hardDeadline(),value.leaseUntil());
    }
    private boolean physical(FileParseDebugStaging value) {
        requireOutside();
        value=staging.find(value.scope(),value.id()).orElse(null);
        if(value==null || value.state()==State.PUBLISHED || held(value)
                || value.state()==State.OWNED_RECONCILING && !staging.publishedDeletionAuthorized(value,clock.instant())) return false;
        // Keep tombstones even after success: remote put timeout/cancellation cannot prove that no late write will arrive.
        return files.cleanupDiscardedUpload(command(value));
    }
    private boolean held(FileParseDebugStaging v) {
        return FileParseDebugStagingHolds.held(holds,v,clock.instant(),staging);
    }
    private void requireLive(FileParseDebugStaging value) {
        if(value.state()==State.RECONCILING || value.state()==State.OWNED_RECONCILING || !clock.instant().isBefore(value.hardDeadline()) || !clock.instant().isBefore(expiry(value))) throw conflict();
        if(value.role()==Role.EXPECTED) {
            var owner=owners.findCase(value.scope(),value.caseId()).orElseThrow(FileParseDebugStagingService::conflict);
            if(owner.archived() || owner.versionNo()!=value.ownerVersion()) throw conflict();
        } else if (value.flowAttemptId()!=null) {
            flowCurrent(value);
        } else {
            var run=owners.findRun(value.scope(),value.runId()).orElseThrow(FileParseDebugStagingService::conflict);
            var item=owners.pageRunCases(value.scope(),value.runId(),0,100).stream().filter(v -> v.runCaseId().equals(value.runCaseId())).findFirst().orElseThrow(FileParseDebugStagingService::conflict);
            var job=jobs.findById(value.scope().tenantId(),value.scope().sourceAppId(),value.asyncJobId()).orElseThrow(FileParseDebugStagingService::conflict);
            if(run.state()!=RunState.RUNNING || run.generation()!=value.generation() || !run.asyncJobId().equals(value.asyncJobId())
                    || !run.requestedBy().equals(value.requestedBy()) || item.state()!=CaseState.RUNNING || item.attempt()!=value.attempt()
                    || !Objects.equals(item.leaseToken(),value.leaseToken()) || !item.revisionId().equals(value.revisionId())
                    || job.status()!=io.saasforge.asynctask.core.AsyncJobStatus.RUNNING || job.cancellationRequestedAt()!=null
                    || job.timeoutAt()!=null && !job.timeoutAt().isAfter(clock.instant())) throw conflict();
        }
    }
    private io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner flowCurrent(FileParseDebugStaging value) {
        if (flowAuthority==null) throw conflict();
        var current=flowAuthority.requireAttempt(value.scope(),value.flowAttemptId());
        if (!current.debugRun().runId().equals(value.runId()) || !current.runCase().runCaseId().equals(value.runCaseId())
                || !current.debugRun().asyncJobId().equals(value.asyncJobId()) || current.debugRun().generation()!=value.generation()
                || current.runCase().attempt()!=value.attempt() || !current.runCase().revisionId().equals(value.revisionId())
                || !current.debugRun().requestedBy().equals(value.requestedBy()) || value.leaseToken()!=null
                || !current.lease().authority().leaseUntil().equals(value.leaseUntil())
                || !current.lease().executionRef().equals(value.execution().executionReference())) throw conflict();
        return current;
    }
    private FileParseDebugStaging required(SecurityContext execution,String code,boolean lock) {
        var v=staging.find(scope(execution),code,lock).orElseThrow(FileParseDebugStagingService::conflict);
        if(!v.execution().executionReference().equals(execution.executionReference()) || execution.actor().actorId()!=null
                || execution.actor().actorType()!=io.saasforge.security.PrincipalType.SYSTEM) throw conflict();
        return v;
    }
    private void transition(FileParseDebugStaging value,State state,Instant next,Long jobId) {
        if(!staging.transition(value,state,next,jobId,clock.instant())) throw conflict();
    }
    private static DiscardFileUploadCommand command(FileParseDebugStaging v) { return new DiscardFileUploadCommand(v.execution(),v.fileCode(),v.bizType(),v.bizId()); }
    private static Scope scope(SecurityContext c) { return new Scope(c.tenantId(),c.appId()); }
    private static Instant min(Instant a,Instant b) { return a.isBefore(b)?a:b; }
    private static void requireOutside() { if(TransactionSynchronizationManager.isActualTransactionActive()) throw conflict(); }
    private static IllegalStateException conflict() { return new IllegalStateException("DEBUG_STAGING_FENCE_REJECTED"); }
}
