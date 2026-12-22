package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Dependency;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.DependencyKind;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.OwnerType;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunCase;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.port.FileParseDebugFilePort;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/** Explicit terminal resume. Source preparation is outside locks; admission joins the actual new Run/Job transaction. */
public final class FileParseDebugReuseService {
    private final FileParseDebugRepository repository;
    private final AsyncJobRepository jobs;
    private final FileParseDebugOutputService outputs;
    private final FileParseDebugSourceService sources;
    private final FileParseDebugFilePort references;
    private final FileParseDebugOutputFilePort files;
    private final Clock clock;
    private final io.saasforge.fileparsing.port.FileParseDebugInflightCallLookup calls;
    public FileParseDebugReuseService(FileParseDebugRepository repository,AsyncJobRepository jobs,FileParseDebugOutputService outputs,
            FileParseDebugSourceService sources,FileParseDebugFilePort references,FileParseDebugOutputFilePort files,Clock clock,
            io.saasforge.fileparsing.port.FileParseDebugInflightCallLookup calls) {
        this.repository=Objects.requireNonNull(repository); this.jobs=Objects.requireNonNull(jobs); this.outputs=Objects.requireNonNull(outputs);
        this.sources=Objects.requireNonNull(sources); this.references=Objects.requireNonNull(references); this.files=Objects.requireNonNull(files);
        this.clock=Objects.requireNonNull(clock);this.calls=Objects.requireNonNull(calls);
    }
    /** Opaque verified facts, never client file codes or claimed authorities. Not a durable admission receipt. */
    public static final class Prepared {
        private final Run old;
        private final List<Run> chain;
        private final List<FileParseDebugOutputService.Material> materials;
        private final List<List<FileParseDebugResumeFiles.Retained>> retained;
        private Prepared(Run old,List<Run> chain,List<FileParseDebugOutputService.Material> materials,List<List<FileParseDebugResumeFiles.Retained>> retained) {
            this.old=old; this.chain=List.copyOf(chain); this.materials=List.copyOf(materials); this.retained=retained.stream().map(List::copyOf).toList();
        }
    }
    public Prepared prepare(SecurityContext current,Long oldRunId,int maximumBytes) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("DEBUG_REUSE_PREPARE_OUTSIDE_TRANSACTION");
        requireUser(current);
        var old=repository.findRun(new Scope(current.tenantId(),current.appId()),oldRunId).orElseThrow(FileParseDebugReuseService::unavailable);
        if (!terminal(old) || old.reuseDepth()>=8) throw unavailable();
        var chain=chain(repository,old);
        requireNoUnresolved(chain);
        var items=repository.pageRunCases(old.scope(),oldRunId,0,100);
        if (items.size()!=old.caseCount() || old.passCount()!=count(items,CaseState.PASS) || old.failCount()!=count(items,CaseState.FAIL)
                || old.errorCount()!=count(items,CaseState.ERROR) || old.cancelledCount()!=count(items,CaseState.CANCELLED)
                || old.outputBytes()!=items.stream().mapToLong(RunCase::outputBytes).sum()) throw unavailable();
        var materials=new ArrayList<FileParseDebugOutputService.Material>();
        var retained=new ArrayList<List<FileParseDebugResumeFiles.Retained>>();
        for (var item:items) {
            var material=outputs.material(old,item.runCaseId());
            sources.revalidateHttp(current,material.source(),material.targets());
            references.readExpected(current,material.revision(),maximumBytes);
            requirePins(repository,material);
            var technical=FileParseDebugResumeFiles.read(repository,old,item);retained.add(technical);
            long bytes=FileParseDebugResumeFiles.bytes(technical);
            for(var value:technical) {
                var file=value.file();
                if(files.read(current,file.runId(),file.runCaseId(),file.role(),file.fileCode(),file.digest(),maximumBytes).length!=file.sizeBytes())throw unavailable();
            }
            if (successful(item)) {
                bytes+=(long)outputs.read(current,oldRunId,item.runCaseId(),false,maximumBytes).length
                        +outputs.read(current,oldRunId,item.runCaseId(),true,maximumBytes).length;
            } else if (item.reusedFromRunCaseId()!=null) throw unavailable();
            if (bytes!=item.outputBytes()) throw new IllegalStateException("DEBUG_REUSE_BYTE_COUNT_CHANGED");
            materials.add(material);
        }
        return new Prepared(old,chain,materials,retained);
    }
    /**
     * Caller inserts actual scoped PENDING Run and Job in this transaction, then calls once before commit/scheduling.
     * This method inserts every new RunCase, copies only verified PASS/FAIL, and binds the complete closure atomically.
     * IDs are fresh runtime identities; no old attempts/leases or production request identities are rewritten.
     * Caller must roll back on any failure and must not hold File/Run/Job locks before entering this method.
     */
    public void admit(SecurityContext current,Prepared prepared,Long newRunId,List<Long> newRunCaseIds) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("DEBUG_REUSE_ADMISSION_TRANSACTION_REQUIRED");
        requireUser(current); Objects.requireNonNull(prepared); Objects.requireNonNull(newRunCaseIds);
        var scope=new Scope(current.tenantId(),current.appId());
        if (!scope.equals(prepared.old.scope()) || newRunCaseIds.size()!=prepared.materials.size()
                || newRunCaseIds.stream().anyMatch(id -> id==null || id<1) || new HashSet<>(newRunCaseIds).size()!=newRunCaseIds.size()) throw unavailable();
        var frozen=prepared.materials.stream().map(FileParseDebugOutputService.Material::source).toList();
        var revisions=prepared.materials.stream().map(FileParseDebugOutputService.Material::revision).toList();
        repository.lockSourceRequests(scope,frozen.stream().flatMap(value -> value.pinDependencies().stream()).map(Dependency::sourceRequestId).toList());
        for (Long id:revisions.stream().map(value -> value.caseId()).distinct().sorted().toList())
            repository.lockCase(scope,id).orElseThrow(FileParseDebugReuseService::unavailable);
        // Explicit resume permits archived/retired historical revisions while their actual source and File bindings remain available.
        for (Long id:Stream.concat(prepared.chain.stream().map(Run::runId),Stream.of(newRunId)).distinct().sorted().toList())
            repository.lockRun(scope,id).orElseThrow(FileParseDebugReuseService::unavailable);
        var old=repository.findRun(scope,prepared.old.runId()).orElseThrow(FileParseDebugReuseService::unavailable);
        var run=repository.findRun(scope,newRunId).orElseThrow(FileParseDebugReuseService::unavailable);
        if (!old.equals(prepared.old) || !chain(repository,old).equals(prepared.chain)
                || !Objects.equals(run.resumeFromRunId(),old.runId()) || !sameSnapshot(run,old) || run.reuseDepth()!=old.reuseDepth()+1
                || run.state()!=RunState.PENDING || run.generation()!=0 || run.outputBytes()!=0 || run.passCount()!=0 || run.failCount()!=0
                || run.errorCount()!=0 || run.cancelledCount()!=0 || run.completedAt()!=null || run.cancelledAt()!=null
                || !run.requestedBy().equals(current.actor().actorId()) || !run.deadline().isAfter(clock.instant())
                || !repository.pageRunCases(scope,newRunId,0,100).isEmpty() || !repository.pinnedDependencies(scope,OwnerType.RUN,newRunId).isEmpty()) throw unavailable();
        chain(repository,run);
        requireNoUnresolved(prepared.chain);
        var job=jobs.findByIdForUpdate(scope.tenantId(),scope.sourceAppId(),run.asyncJobId()).orElseThrow(FileParseDebugReuseService::unavailable);
        if (job.executionScope()!=ExecutionScope.APP || job.status()!=AsyncJobStatus.PENDING || job.cancellationRequestedAt()!=null
                || (job.timeoutAt()!=null && !job.timeoutAt().isAfter(clock.instant()))
                || !scope.tenantId().equals(job.tenantId()) || !scope.sourceAppId().equals(job.sourceAppId())
                || !FileParseDebugExecutionOwner.JOB_TYPE.equals(job.jobType()) || !FileParseDebugExecutionOwner.BIZ_TYPE.equals(job.bizType())
                || !newRunId.toString().equals(job.bizId()) || job.requestedBy().actorType()!=PrincipalType.SYS_USER
                || !run.requestedBy().equals(job.requestedBy().actorId()) || !newRunId.toString().equals(job.payload().get("runId"))
                || !run.frozenDigest().equals(job.payload().get("frozenDigest"))
                || !Integer.toString(FileParseMediaIdentityAcceptance.VERSION).equals(String.valueOf(job.payload().get(FileParseMediaIdentityAcceptance.PAYLOAD_KEY)))) throw unavailable();
        var codes=new ArrayList<String>();
        frozen.forEach(value -> value.artifacts().forEach(artifact -> codes.add(artifact.fileCode())));
        revisions.forEach(value -> codes.add(value.expectedFileCode()));
        prepared.materials.stream().filter(value -> successful(value.item())).forEach(value -> { codes.add(value.item().outputFileCode()); codes.add(value.item().diffFileCode()); });
        prepared.retained.forEach(values -> values.forEach(value -> codes.add(value.file().fileCode())));
        references.lockForRelease(current,codes);
        var dependencies=new ArrayList<Dependency>();
        frozen.forEach(value -> dependencies.addAll(value.pinDependencies()));
        dependencies.addAll(references.lockReferences(current,frozen,revisions));
        requireNoUnresolved(prepared.chain);
        var freshItems=repository.pageRunCases(scope,old.runId(),0,100);
        if (!freshItems.equals(prepared.materials.stream().map(FileParseDebugOutputService.Material::item).toList())) throw unavailable();
        var newCases=new ArrayList<RunCase>();
        for (int index=0;index<prepared.materials.size();index++) {
            var material=prepared.materials.get(index); var item=material.item();
            if (!repository.findRevision(scope,item.revisionId()).orElseThrow(FileParseDebugReuseService::unavailable).equals(material.revision())) throw unavailable();
            sources.requireMetadataFreshInTransaction(current,material.source(),material.targets());
            requirePins(repository,material);
            var technical=FileParseDebugResumeFiles.read(repository,old,item);
            if(!technical.equals(prepared.retained.get(index)))throw unavailable();
            for(var value:technical) files.lockTechnical(current,value.file());
            dependencies.addAll(FileParseDebugResumeFiles.dependencies(technical,item));
            boolean reuse=successful(item);
            if (reuse) {
                var owner=resultOwner(repository,old,item);
                dependencies.addAll(files.lockResults(current,owner,material.revision().sourceRequestId()));
            }
            // Even without a published RAW File, the authorized lineage may own a known native return.
            // Retention must preserve that real source Case; this pin does not copy its result or authorize replay.
            dependencies.add(reusedDependency(material.revision().sourceRequestId(),item));
            newCases.add(new RunCase(newRunCaseIds.get(index),scope,newRunId,item.caseOrder(),item.revisionId(),
                    reuse?item.state():CaseState.PENDING,0,null,null,null,reuse?item.runCaseId():null,
                    reuse?item.outputFileCode():null,reuse?item.outputDigest():null,reuse?item.diffFileCode():null,
                    reuse?item.outputBytes():FileParseDebugResumeFiles.bytes(technical),reuse?item.diffDigest():null,null));
        }
        if (!run.deadline().isAfter(clock.instant()) || (job.timeoutAt()!=null && !job.timeoutAt().isAfter(clock.instant()))) throw unavailable();
        repository.bindPins(scope,OwnerType.RUN,newRunId,run.frozenDigest(),distinct(dependencies),current.actor().actorId(),null,clock.instant());
        for(var item:newCases)repository.insertRunCase(item);
    }
    /** Resolve only persisted, scoped, equal case facts through <=8 real ancestor IDs. */
    static RunCase resultOwner(FileParseDebugRepository repository,Run run,RunCase item) {
        var chain=chain(repository,run);
        int index=0;
        while (item.reusedFromRunCaseId()!=null) {
            if (++index>=chain.size() || !successful(item) || item.attempt()!=0) throw unavailable();
            var parent=chain.get(index);
            Long reference=item.reusedFromRunCaseId();
            var previous=repository.pageRunCases(run.scope(),parent.runId(),0,100).stream()
                    .filter(value -> value.runCaseId().equals(reference)).findFirst().orElseThrow(FileParseDebugReuseService::unavailable);
            if (!sameResult(item,previous)) throw unavailable();
            item=previous;
        }
        if (!successful(item)) throw unavailable();
        return item;
    }
    static void requirePins(FileParseDebugRepository repository,FileParseDebugOutputService.Material material) {
        var pins=repository.pinnedDependencies(material.run().scope(),OwnerType.RUN,material.run().runId());
        if (!pins.containsAll(material.source().pinDependencies()) || !hasFile(pins,material.revision().expectedFileCode(),material.revision().expectedDigest())) throw unavailable();
        var item=material.item();
        if (successful(item) && (!hasFile(pins,item.outputFileCode(),item.outputDigest()) || !hasFile(pins,item.diffFileCode(),item.diffDigest()))) throw unavailable();
        if(successful(item)) {
            var owner=resultOwner(repository,material.run(),item);
            for(var technical:repository.technicalFiles(material.run().scope(),owner.runId(),owner.runCaseId()))
                if(!pins.containsAll(technical.dependencies())) throw unavailable();
        }
        if (item.reusedFromRunCaseId()!=null) {
            var parent=repository.findRun(material.run().scope(),material.run().resumeFromRunId()).orElseThrow(FileParseDebugReuseService::unavailable);
            var previous=repository.pageRunCases(parent.scope(),parent.runId(),0,100).stream().filter(value -> value.runCaseId().equals(item.reusedFromRunCaseId())).findFirst().orElseThrow(FileParseDebugReuseService::unavailable);
            if (!pins.contains(reusedDependency(material.revision().sourceRequestId(),previous))) throw unavailable();
        }
    }
    private void requireNoUnresolved(List<Run> chain) {
        for(var run:chain)if(repository.hasUnresolvedNativeCalls(run.scope(),run.runId()) || calls.hasInflight(run.scope(),run.runId()))
            throw new IllegalStateException("DEBUG_REUSE_NATIVE_OUTCOME_UNCONFIRMED");
    }
    private static boolean hasFile(List<Dependency> pins,String code,String digest) {
        return pins.stream().anyMatch(value -> value.kind()==DependencyKind.FILE && Objects.equals(value.fileCode(),code) && value.digest().equals(digest));
    }
    private static Dependency reusedDependency(Long requestId,RunCase item) {
        return FileParseDebugResumeChain.caseDependency(requestId,item);
    }
    private static List<Run> chain(FileParseDebugRepository repository,Run start) {
        var result=FileParseDebugResumeChain.read(repository,start.scope(),start.runId());
        if(!result.getFirst().equals(start))throw unavailable();
        return result;
    }
    private static boolean sameSnapshot(Run a,Run b) {
        return FileParseDebugResumeChain.sameSnapshot(a,b);
    }
    private static boolean sameResult(RunCase a,RunCase b) {
        return successful(b) && a.state()==b.state() && a.caseOrder()==b.caseOrder() && a.revisionId().equals(b.revisionId())
                && Objects.equals(a.outputFileCode(),b.outputFileCode()) && Objects.equals(a.outputDigest(),b.outputDigest())
                && Objects.equals(a.diffFileCode(),b.diffFileCode()) && Objects.equals(a.diffDigest(),b.diffDigest()) && a.outputBytes()==b.outputBytes()
                && a.leaseToken()==null && a.leaseUntil()==null && a.nextRunAt()==null && a.errorCode()==null;
    }
    private static List<Dependency> distinct(List<Dependency> dependencies) {
        record Key(Long request,DependencyKind kind,Long id) { }
        var values=new LinkedHashMap<Key,Dependency>();
        for (var dependency:dependencies) {
            var prior=values.putIfAbsent(new Key(dependency.sourceRequestId(),dependency.kind(),dependency.dependencyId()),dependency);
            if (prior!=null && !prior.equals(dependency)) throw new IllegalStateException("DEBUG_REUSE_DEPENDENCY_CONFLICT");
        }
        return List.copyOf(values.values());
    }
    private static long count(List<RunCase> items,CaseState state) { return items.stream().filter(item -> item.state()==state).count(); }
    private static boolean terminal(Run run) { return List.of(RunState.COMPLETED,RunState.CANCELLED,RunState.ERROR).contains(run.state()); }
    private static boolean successful(RunCase item) { return item.state()==CaseState.PASS || item.state()==CaseState.FAIL; }
    private static void requireUser(SecurityContext current) {
        if (current.actor().actorType()!=PrincipalType.SYS_USER || current.authMethod()!=AuthenticationMethod.BEARER || current.sessionId()==null)
            throw new SecurityException("DEBUG_SYS_USER_SESSION_REQUIRED");
    }
    private static IllegalStateException unavailable() { return new IllegalStateException("DEBUG_REUSE_OWNER_UNAVAILABLE"); }
}
