package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Dependency;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.OwnerType;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Revision;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.port.FileParseDebugFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** Native reference admission joins the real run/job transaction; pins are never read authority. */
public final class FileParseDebugReferenceService {
    private final FileParseDebugRepository repository;
    private final AsyncJobRepository jobs;
    private final FileParseDebugCaseService cases;
    private final FileParseDebugSourceService sources;
    private final FileParseDebugFilePort files;
    private final Clock clock;
    public FileParseDebugReferenceService(FileParseDebugRepository repository, AsyncJobRepository jobs,
            FileParseDebugCaseService cases, FileParseDebugSourceService sources, FileParseDebugFilePort files, Clock clock) {
        this.repository=Objects.requireNonNull(repository); this.jobs=Objects.requireNonNull(jobs); this.cases=Objects.requireNonNull(cases);
        this.sources=Objects.requireNonNull(sources); this.files=Objects.requireNonNull(files); this.clock=Objects.requireNonNull(clock);
    }
    /**
     * After source/expected byte preparation outside locks, insert the actual run/job/cases and call here in
     * that same transaction, before scheduling visibility. Caller must not already hold File or old Run locks.
     * Source requests -> Case owners -> new Run -> physical Files/exact bindings; no storage IO occurs here.
     */
    public void acquireAdmission(SecurityContext current, Long runId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("DEBUG_REFERENCE_TRANSACTION_REQUIRED");
        if (current.actor().actorType()!=PrincipalType.SYS_USER || current.authMethod()!=AuthenticationMethod.BEARER || current.sessionId()==null)
            throw new SecurityException("DEBUG_SYS_USER_SESSION_REQUIRED");
        var scope=new Scope(current.tenantId(),current.appId());
        var items=repository.pageRunCases(scope,runId,0,100);
        if (items.isEmpty() || items.stream().anyMatch(value -> value.state()!=CaseState.PENDING || value.attempt()!=0 || value.reusedFromRunCaseId()!=null)) throw unavailable();
        var revisions=items.stream().map(value -> repository.findRevision(scope,value.revisionId()).orElseThrow(FileParseDebugReferenceService::unavailable)).toList();
        var frozen=revisions.stream().map(cases::frozen).toList();
        repository.lockSourceRequests(scope,frozen.stream().flatMap(value -> value.pinDependencies().stream()).map(Dependency::sourceRequestId).toList());
        for (Long id:revisions.stream().map(Revision::caseId).distinct().sorted().toList()) {
            var owner=repository.lockCase(scope,id).orElseThrow(FileParseDebugReferenceService::unavailable);
            if (owner.archived()) throw unavailable();
        }
        for (var revision:revisions) if (repository.isRevisionRetired(scope,revision.revisionId())) throw unavailable();
        var run=repository.lockRun(scope,runId).orElseThrow(FileParseDebugReferenceService::unavailable);
        if (run.resumeFromRunId()!=null || run.state()!=RunState.PENDING || !run.requestedBy().equals(current.actor().actorId()) || run.caseCount()!=items.size()
                || !run.deadline().isAfter(clock.instant()) || !CanonicalJson.sha256Hex(run.frozenDefinition()).equals(run.frozenDigest())) throw unavailable();
        var job=jobs.findByIdForUpdate(scope.tenantId(),scope.sourceAppId(),run.asyncJobId()).orElseThrow(FileParseDebugReferenceService::unavailable);
        if (job.executionScope()!=ExecutionScope.APP || job.status()!=AsyncJobStatus.PENDING || job.cancellationRequestedAt()!=null
                || !scope.tenantId().equals(job.tenantId()) || !scope.sourceAppId().equals(job.sourceAppId())
                || !FileParseDebugExecutionOwner.JOB_TYPE.equals(job.jobType()) || !FileParseDebugExecutionOwner.BIZ_TYPE.equals(job.bizType())
                || !runId.toString().equals(job.bizId()) || job.requestedBy().actorType()!=PrincipalType.SYS_USER
                || !run.requestedBy().equals(job.requestedBy().actorId()) || !runId.toString().equals(job.payload().get("runId"))
                || !run.frozenDigest().equals(job.payload().get("frozenDigest"))) throw unavailable();
        var dependencies=new ArrayList<Dependency>();
        frozen.forEach(value -> dependencies.addAll(value.pinDependencies()));
        dependencies.addAll(files.lockReferences(current,frozen,revisions));
        frozen.forEach(value -> sources.requireCaseMetadataFreshInTransaction(current,value));
        record Key(Long requestId, Object kind, Long id) { }
        var distinct=new LinkedHashMap<Key,Dependency>();
        for (var dependency:dependencies) {
            var prior=distinct.putIfAbsent(new Key(dependency.sourceRequestId(),dependency.kind(),dependency.dependencyId()),dependency);
            if (prior!=null && (!prior.digest().equals(dependency.digest()) || !Objects.equals(prior.fileCode(),dependency.fileCode())))
                throw new IllegalStateException("DEBUG_REFERENCE_DIGEST_CONFLICT");
        }
        var accepted=List.copyOf(distinct.values());
        var existing=repository.pinnedDependencies(scope,OwnerType.RUN,runId);
        if (!existing.isEmpty()) {
            if (existing.size()!=accepted.size() || !existing.containsAll(accepted)) throw new IllegalStateException("DEBUG_REFERENCE_SET_CHANGED");
            return;
        }
        repository.bindPins(scope,OwnerType.RUN,runId,run.frozenDigest(),accepted,current.actor().actorId(),null,clock.instant());
    }
    private static IllegalStateException unavailable() { return new IllegalStateException("DEBUG_REFERENCE_OWNER_UNAVAILABLE"); }
}
