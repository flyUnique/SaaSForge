package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.OwnerType;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.debug.FileParseDebugStaging;
import io.saasforge.fileparsing.core.debug.FileParseDebugStaging.State;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseDebugRetentionRepository;
import io.saasforge.fileparsing.port.FileParseDebugStagingRepository;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionHoldLookup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Actual coordinator consumer. Retains technical owner identities and all immutable Case history. */
public final class FileParseDebugRetentionService {
    public static final String RUN_TARGET="file-parse-debug-run";
    public static final String EXPECTED_TARGET="file-parse-debug-expected";
    public static final Duration RUN_RETENTION=Duration.ofDays(30);
    private static final Logger log=LoggerFactory.getLogger(FileParseDebugRetentionService.class);
    private final FileParseDebugRetentionRepository retention;
    private final FileParseDebugRepository owners;
    private final FileParseDebugStagingRepository ledger;
    private final FileParseDebugStagingService staging;
    private final FileApplicationService files;
    private final AsyncJobRepository jobs;
    private final RetentionHoldLookup holds;
    private final io.saasforge.fileparsing.port.FileParseDebugInflightCallLookup calls;
    private final Clock clock;
    public FileParseDebugRetentionService(FileParseDebugRetentionRepository retention,FileParseDebugRepository owners,
            FileParseDebugStagingRepository ledger,FileParseDebugStagingService staging,FileApplicationService files,
            AsyncJobRepository jobs,RetentionHoldLookup holds,io.saasforge.fileparsing.port.FileParseDebugInflightCallLookup calls,Clock clock) {
        this.retention=Objects.requireNonNull(retention); this.owners=Objects.requireNonNull(owners); this.ledger=Objects.requireNonNull(ledger);
        this.staging=Objects.requireNonNull(staging); this.files=Objects.requireNonNull(files); this.jobs=Objects.requireNonNull(jobs);
        this.calls=Objects.requireNonNull(calls); this.holds=Objects.requireNonNull(holds); this.clock=Objects.requireNonNull(clock);
    }
    /** Runs inside the real retention coordinator transaction. No object reads or writes occur here. */
    public long cleanupBatch(RetentionCleanupContext context,List<Long> ids,boolean expected) {
        if(!TransactionSynchronizationManager.isActualTransactionActive() || context.resourceScope()!=RetentionResourceScope.APP
                || context.currentJobId()==null || ids==null || ids.isEmpty() || ids.size()>1000) throw rejected();
        if(context.dryRun()) return 0;
        var scope=new Scope(context.tenantId(),context.sourceAppId());
        var unique=ids.stream().distinct().sorted().toList();
        var closure=retention.closure(scope,expected?List.of():unique,expected?unique:List.of());
        ledger.lockExistingSourceRequests(scope,closure.sourceIds());
        for(var id:closure.caseIds()) owners.lockCase(scope,id).orElseThrow(FileParseDebugRetentionService::rejected);
        for(var id:closure.runIds()) owners.lockRun(scope,id).orElseThrow(FileParseDebugRetentionService::rejected);
        if(!closure.equals(retention.closure(scope,expected?List.of():unique,expected?unique:List.of()))) return deferred(context,ids.size(),"CLOSURE_CHANGED");
        for(var id:closure.runIds().stream().filter(id -> !retention.released(scope,id)).map(id -> owners.findRun(scope,id).orElseThrow().asyncJobId()).distinct().sorted().toList())
            jobs.findByIdForUpdate(scope.tenantId(),scope.sourceAppId(),id).orElseThrow(FileParseDebugRetentionService::rejected);
        staging.requireCleanupJob(context);
        var values=new ArrayList<FileParseDebugStaging>();
        for(var code:closure.fileCodes()) ledger.find(scope,code,false).ifPresent(values::add);
        if(values.isEmpty() && !closure.fileCodes().isEmpty()) return deferred(context,ids.size(),"FILE_OWNER_UNAVAILABLE");
        if(!values.isEmpty()) files.lockInternalReferencesForRelease(values.getFirst().execution(),closure.fileCodes());
        values.stream().sorted(java.util.Comparator.comparing(FileParseDebugStaging::id)).forEach(v -> ledger.find(scope,v.fileCode(),true).orElseThrow(FileParseDebugRetentionService::rejected));
        long count=0;
        for(var id:unique) {
            staging.requireCleanupJob(context);
            boolean result=expected ? cleanRevision(context,scope,id,values) : cleanRun(context,scope,id,values);
            if(result) count++; else deferred(context,1,"OWNER_REFERENCED_HELD_NOT_DUE_OR_INCONSISTENT");
        }
        return count;
    }
    private boolean cleanRun(RetentionCleanupContext context,Scope scope,Long id,List<FileParseDebugStaging> values) {
        var run=owners.findRun(scope,id).orElse(null);
        if(run==null || !retention.runDue(scope,id,clock.instant())) return retain(context,"OWNER_NOT_DUE");
        if(!validTerminal(run)) return retain(context,"TERMINAL_FACTS_INVALID");
        if(owners.hasUnresolvedNativeCalls(scope,id) || calls.hasInflight(scope,id)) return retain(context,"INFLIGHT_OR_UNKNOWN_CALL");
        if(retention.hasActiveDescendants(scope,id,clock.instant())) return retain(context,"DESCENDANT_STAGING_OR_ACTIVE_RESOURCE");
        // RECONCILING is an irrevocably discarded upload attempt, never a published result.
        // Its durable tombstone and Hold-aware late-put sweep survive release of the Run's own pins.
        var owned=values.stream().filter(v -> id.equals(v.runId()) && v.state()!=State.RECONCILING).toList();
        if(held(context,RUN_TARGET,Set.of(id)) || owned.stream().anyMatch(v -> FileParseDebugStagingHolds.held(holds,v,clock.instant(),ledger))) return false;
        var dependencies=owners.pinnedDependencies(scope,OwnerType.RUN,id);
        if(held(context,"file-internal-upload",Set.copyOf(retention.fileIds(scope,dependencies.stream().map(d -> d.fileCode()).filter(Objects::nonNull).toList())))) return false;
        if(held(context,"file-parse-request",dependencies.stream().map(d -> d.sourceRequestId()).collect(java.util.stream.Collectors.toSet()))) return false;
        // Every directly-owned published result, including a typed ERROR diff, requires the same complete File ledger.
        for(var item:owners.pageRunCases(scope,id,0,100)) {
            if(item.reusedFromRunCaseId()!=null) continue;
            if(!hasPublishedResult(item)) continue;
            var output=owned.stream().filter(v -> v.fileCode().equals(item.outputFileCode()) && v.runCaseId().equals(item.runCaseId()) && v.role()==FileParseDebugStaging.Role.OUTPUT).findFirst().orElse(null);
            var diff=owned.stream().filter(v -> v.fileCode().equals(item.diffFileCode()) && v.runCaseId().equals(item.runCaseId()) && v.role()==FileParseDebugStaging.Role.DIFF).findFirst().orElse(null);
            if(output==null || diff==null || output.state()!=State.PUBLISHED || diff.state()!=State.PUBLISHED
                    || !output.revisionId().equals(item.revisionId()) || !diff.revisionId().equals(item.revisionId())
                    || !output.asyncJobId().equals(run.asyncJobId()) || !diff.asyncJobId().equals(run.asyncJobId())
                    || !output.digest().equals(item.outputDigest()) || !diff.digest().equals(item.diffDigest())
                    || output.sizeBytes()+diff.sizeBytes()+owners.technicalFiles(scope,id,item.runCaseId()).stream().mapToLong(v -> v.sizeBytes()).sum()!=item.outputBytes()) return false;
        }
        var technical=owners.pageRunCases(scope,id,0,100).stream().filter(i -> i.reusedFromRunCaseId()==null)
                .flatMap(i -> owners.technicalFiles(scope,id,i.runCaseId()).stream()).toList();
        for(var fact:technical) {
            var file=owned.stream().filter(v -> v.fileCode().equals(fact.fileCode()) && v.runCaseId().equals(fact.runCaseId())).findFirst().orElse(null);
            if(file==null || file.state()!=State.PUBLISHED || !file.fileId().equals(fact.fileId()) || !file.digest().equals(fact.digest())
                    || file.sizeBytes()!=fact.sizeBytes() || !file.role().name().equals(fact.role().name()) || !dependencies.containsAll(fact.dependencies())) return false;
        }
        for(var item:owners.pageRunCases(scope,id,0,100)) if(item.reusedFromRunCaseId()==null && !hasPublishedResult(item)
                && item.outputBytes()!=technical.stream().filter(v -> v.runCaseId().equals(item.runCaseId())).mapToLong(v -> v.sizeBytes()).sum()) return false;
        if(owned.size()!=technical.size()+2*owners.pageRunCases(scope,id,0,100).stream().filter(i -> i.reusedFromRunCaseId()==null && hasPublishedResult(i)).count()) return false;
        if(owned.stream().anyMatch(v -> v.state()!=State.PUBLISHED)) return false;
        owners.releasePins(scope,OwnerType.RUN,id,null,"retention-job:"+context.currentJobId()+":debug-run:"+id,clock.instant());
        retention.markReleased(scope,id,context.currentJobId(),clock.instant());
        for(var value:owned) staging.retirePublished(context,value);
        return true;
    }
    private static boolean hasPublishedResult(io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunCase item) {
        return item.state()==CaseState.PASS || item.state()==CaseState.FAIL
                || item.state()==CaseState.ERROR && (item.outputFileCode()!=null || item.diffFileCode()!=null);
    }
    private boolean cleanRevision(RetentionCleanupContext context,Scope scope,Long id,List<FileParseDebugStaging> values) {
        var revision=owners.findRevision(scope,id).orElse(null);
        if(revision==null || !retention.revisionDue(scope,id,clock.instant())) return false;
        var value=values.stream().filter(v -> v.role()==FileParseDebugStaging.Role.EXPECTED && v.revisionId().equals(id)).findFirst().orElse(null);
        if(value==null || value.state()!=State.PUBLISHED || !value.fileCode().equals(revision.expectedFileCode()) || !value.digest().equals(revision.expectedDigest())
                || owners.hasFilePins(scope,value.fileCode()) || held(context,EXPECTED_TARGET,Set.of(id)) || FileParseDebugStagingHolds.held(holds,value,clock.instant(),ledger)) return false;
        staging.retirePublished(context,value);
        return true;
    }
    private boolean validTerminal(Run run) {
        if(!List.of(RunState.COMPLETED,RunState.CANCELLED,RunState.ERROR).contains(run.state()) || run.completedAt()==null
                || clock.instant().isBefore(run.deadline()) || !CanonicalJson.sha256Hex(run.frozenDefinition()).equals(run.frozenDigest())) return false;
        var items=owners.pageRunCases(run.scope(),run.runId(),0,100);
        if(items.size()!=run.caseCount() || run.passCount()!=count(items,CaseState.PASS) || run.failCount()!=count(items,CaseState.FAIL)
                || run.errorCount()!=count(items,CaseState.ERROR) || run.cancelledCount()!=count(items,CaseState.CANCELLED)
                || run.outputBytes()!=items.stream().mapToLong(i -> i.outputBytes()).sum()
                || items.stream().anyMatch(i -> List.of(CaseState.PENDING,CaseState.RUNNING,CaseState.WAITING_RESOURCE).contains(i.state()) || i.leaseToken()!=null || i.leaseUntil()!=null)) return false;
        for(var item:items) {
            var revision=owners.findRevision(run.scope(),item.revisionId()).orElse(null);
            if(revision==null) return false;
            try { io.saasforge.fileparsing.core.debug.FileParseDebugPlan.frozenCase(run,item,revision); }
            catch(RuntimeException invalid) { return false; }
        }
        var job=jobs.findById(run.scope().tenantId(),run.scope().sourceAppId(),run.asyncJobId()).orElse(null);
        if(job==null || job.finishedAt()==null || job.finishedAt().isAfter(clock.instant()) || !List.of(AsyncJobStatus.SUCCEEDED,AsyncJobStatus.FAILED,AsyncJobStatus.CANCELLED,AsyncJobStatus.TIMEOUT).contains(job.status())
                || job.executionScope()!=io.saasforge.security.ExecutionScope.APP || !"file-parsing.debug".equals(job.jobType())
                || job.requestedBy().actorType()!=io.saasforge.security.PrincipalType.SYS_USER || !run.requestedBy().equals(job.requestedBy().actorId())
                || !"FILE_PARSE_DEBUG_RUN".equals(job.bizType()) || !run.runId().toString().equals(job.bizId())
                || !run.frozenDigest().equals(job.payload().get("frozenDigest")) || !run.runId().toString().equals(String.valueOf(job.payload().get("runId")))) return false;
        var visited=new java.util.HashSet<Long>(); var current=run; int depth=0;
        while(current.resumeFromRunId()!=null) {
            if(!visited.add(current.runId()) || ++depth>8) return false;
            current=owners.findRun(run.scope(),current.resumeFromRunId()).orElse(null);
            if(current==null || !current.frozenDigest().equals(run.frozenDigest())) return false;
        }
        return depth==run.reuseDepth();
    }
    private static long count(List<io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunCase> items,CaseState state) { return items.stream().filter(i -> i.state()==state).count(); }
    private boolean held(RetentionCleanupContext context,String target,Set<Long> ids) { return !ids.isEmpty() && !holds.heldResourceIds(context,target,ids,clock.instant()).isEmpty(); }
    private boolean retain(RetentionCleanupContext context,String reason) { deferred(context,1,reason); return false; }
    private long deferred(RetentionCleanupContext context,int count,String reason) {
        log.info("debugRetentionDeferred tenantId={} appId={} count={} reason={}",context.tenantId(),context.sourceAppId(),count,reason); return 0;
    }
    private static IllegalStateException rejected() { return new IllegalStateException("DEBUG_RETENTION_FENCE_REJECTED"); }
}
