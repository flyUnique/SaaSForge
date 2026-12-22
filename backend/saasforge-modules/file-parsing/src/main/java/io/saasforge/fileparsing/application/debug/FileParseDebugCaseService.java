package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseRecord;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Dependency;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.DependencyKind;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.OwnerType;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Revision;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.debug.FileParseGoldenComparator;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.port.FileParseDebugFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** Source preparation and storage IO are outside locks; publication is one native application transaction. */
public final class FileParseDebugCaseService {
    private final FileParseDebugRepository repository;
    private final FileParseDebugSourceService sources;
    private final FileParseDebugFilePort files;
    private final FileParseGoldenComparator comparator;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final Clock clock;
    private final Supplier<Long> ids;
    public FileParseDebugCaseService(FileParseDebugRepository repository, FileParseDebugSourceService sources,
            FileParseDebugFilePort files, FileParseGoldenComparator comparator, TransactionTemplate transactions,
            ObjectMapper json, Clock clock, Supplier<Long> ids) {
        this.repository=Objects.requireNonNull(repository); this.sources=Objects.requireNonNull(sources); this.files=Objects.requireNonNull(files);
        this.comparator=Objects.requireNonNull(comparator); this.transactions=Objects.requireNonNull(transactions);
        this.json=io.saasforge.common.json.JsonContractSupport.strictCopy(json); this.clock=Objects.requireNonNull(clock); this.ids=Objects.requireNonNull(ids);
    }
    public CaseRecord create(SecurityContext current, FileParseDebugCaseCommands.Create command) {
        var scope=requireUser(current); var now=clock.instant();
        var value=new CaseRecord(ids.get(),scope,command.code(),command.description(),command.tags(),null,false,current.actor().actorId(),current.actor().actorId(),0,now,now);
        transactions.executeWithoutResult(status -> repository.insertCase(value)); return value;
    }
    /** A bounded database page is filtered by current source authority; the cursor is the database offset. */
    public List<CaseRecord> page(SecurityContext current,int offset,int limit) {
        var scope=requireUser(current);
        var read=sources.metadataRead(current);
        return repository.pageCases(scope,offset,limit).stream().filter(value -> {
            try { authorizeHistorical(current,value,read,null); return true; } catch (SecurityException denied) { return false; }
        }).toList();
    }
    public CaseRecord get(SecurityContext current,Long caseId) {
        var owner=repository.findCase(requireUser(current),caseId).orElseThrow(); authorizeHistorical(current,owner); return owner;
    }
    public CaseRecord update(SecurityContext current,Long caseId,FileParseDebugCaseCommands.Update command) {
        var owner=get(current,caseId); requireVersion(owner,command.expectedVersion());
        return transactions.execute(status -> {
            if (owner.currentRevisionId()!=null) {
                var revision=repository.findRevision(owner.scope(),owner.currentRevisionId()).orElseThrow();
                repository.lockSourceRequests(owner.scope(),List.of(revision.sourceRequestId()));
            }
            var locked=repository.lockCase(owner.scope(),caseId).orElseThrow(); requireVersion(locked,command.expectedVersion()); authorize(current,locked);
            var updated=new CaseRecord(caseId,locked.scope(),command.code(),command.description(),command.tags(),locked.currentRevisionId(),false,
                    locked.createdBy(),current.actor().actorId(),locked.versionNo()+1,locked.createdAt(),clock.instant());
            if (!repository.updateCaseMetadata(updated,command.expectedVersion())) throw new IllegalStateException("DEBUG_CASE_VERSION_CONFLICT");
            return updated;
        });
    }
    /** Archive preserves immutable history/current pointer, but prevents ordinary admission and editing; explicit resume validates retained historical facts. */
    public CaseRecord archive(SecurityContext current, Long caseId, long expectedVersion) {
        var owner=lifecycleOwner(current,caseId); requireVersion(owner,expectedVersion);
        var revisions=repository.caseRevisions(owner.scope(),caseId).stream()
                .filter(value -> !repository.pinnedDependencies(owner.scope(),OwnerType.REVISION,value.revisionId()).isEmpty()).toList();
        var sourceIds=new ArrayList<>(revisions.stream().map(this::frozen).flatMap(value -> value.pinDependencies().stream()).map(Dependency::sourceRequestId).toList());
        if (owner.currentRevisionId()!=null) sourceIds.add(repository.findRevision(owner.scope(),owner.currentRevisionId()).orElseThrow().sourceRequestId());
        return transactions.execute(status -> {
            repository.lockSourceRequests(owner.scope(),sourceIds);
            var locked=repository.lockCase(owner.scope(),caseId).orElseThrow(); requireVersion(locked,expectedVersion);
            files.lockForRelease(current,revisions.stream().flatMap(value -> repository.pinnedDependencies(owner.scope(),OwnerType.REVISION,value.revisionId()).stream())
                    .map(Dependency::fileCode).filter(Objects::nonNull).distinct().toList());
            authorizeLifecycle(current,locked);
            revisions.forEach(value -> sources.authorizeCaseLifecycleHttp(current,frozen(value)));
            if (!repository.archiveCase(owner.scope(),caseId,expectedVersion,current.actor().actorId(),clock.instant()))
                throw new IllegalStateException("DEBUG_CASE_VERSION_CONFLICT");
            revisions.forEach(value -> repository.releasePins(owner.scope(),OwnerType.REVISION,value.revisionId(),current.actor().actorId(),null,clock.instant()));
            return repository.findCase(owner.scope(),caseId).orElseThrow();
        });
    }
    /** A current revision is retired by archiving the case; an older revision can be retired independently. */
    public void retire(SecurityContext current, Long revisionId, long expectedVersion) {
        var revision=repository.findRevision(requireUser(current),revisionId).orElseThrow();
        var owner=lifecycleOwner(current,revision.caseId()); requireVersion(owner,expectedVersion);
        var requestIds=new ArrayList<>(frozen(revision).pinDependencies().stream().map(Dependency::sourceRequestId).toList());
        if (owner.currentRevisionId()!=null) requestIds.addAll(frozen(repository.findRevision(owner.scope(),owner.currentRevisionId()).orElseThrow())
                .pinDependencies().stream().map(Dependency::sourceRequestId).toList());
        transactions.executeWithoutResult(status -> {
            repository.lockSourceRequests(owner.scope(),requestIds);
            var locked=repository.lockCase(owner.scope(),owner.caseId()).orElseThrow(); requireVersion(locked,expectedVersion);
            if (revisionId.equals(locked.currentRevisionId())) throw new ApplicationException(ErrorType.CONFLICT,
                    "DEBUG_CURRENT_REVISION_REQUIRES_ARCHIVE", "当前版本不能单独退役，请归档所属样本。");
            files.lockForRelease(current,repository.pinnedDependencies(owner.scope(),OwnerType.REVISION,revisionId).stream()
                    .map(Dependency::fileCode).filter(Objects::nonNull).distinct().toList());
            authorizeLifecycle(current,locked); sources.authorizeCaseLifecycleHttp(current,frozen(revision));
            if (!repository.retireRevision(owner.scope(),owner.caseId(),revisionId,expectedVersion,current.actor().actorId(),clock.instant()))
                throw new IllegalStateException("DEBUG_CASE_VERSION_CONFLICT");
            repository.releasePins(owner.scope(),OwnerType.REVISION,revisionId,current.actor().actorId(),null,clock.instant());
        });
    }
    private CaseRecord lifecycleOwner(SecurityContext current,Long caseId) {
        var value=repository.findCase(requireUser(current),caseId).orElseThrow(); authorizeLifecycle(current,value); return value;
    }
    private void authorizeLifecycle(SecurityContext current,CaseRecord owner) {
        if (owner.currentRevisionId()!=null) sources.authorizeCaseLifecycleHttp(current,frozen(repository.findRevision(owner.scope(),owner.currentRevisionId()).orElseThrow()));
        else if (!owner.createdBy().equals(current.actor().actorId())) throw new SecurityException("DEBUG_EMPTY_CASE_OWNER_REQUIRED");
    }
    public record RevisionDetail(Revision revision, FileParseDebugSourceSelection source) { }
    public List<Revision> revisions(SecurityContext current,Long caseId) {
        return revisionDetails(current,caseId).stream().map(RevisionDetail::revision).toList();
    }
    public List<RevisionDetail> revisionDetails(SecurityContext current,Long caseId) {
        var owner=repository.findCase(requireUser(current),caseId).orElseThrow();
        var values=repository.caseRevisions(owner.scope(),caseId);
        var read=sources.metadataRead(current);
        var latest=values.stream().filter(value -> value.revisionId().equals(owner.currentRevisionId())).findFirst().orElse(null);
        var latestSource=authorizeHistorical(current,owner,read,latest);
        var result=new ArrayList<RevisionDetail>();
        for (var value:values) {
            try {
                var source=value==latest?latestSource:read.source(value,this::frozen);
                read.authorize(source,List.of(),false);
                result.add(new RevisionDetail(value,source.selection()));
            } catch (SecurityException denied) { /* Exclude revisions no longer visible to this caller. */ }
        }
        return List.copyOf(result);
    }
    public RevisionDetail revisionDetail(SecurityContext current,Long revisionId) {
        var value=repository.findRevision(requireUser(current),revisionId).orElseThrow();
        var read=sources.metadataRead(current); var source=read.source(value,this::frozen);
        read.authorize(source,List.of(),false);
        return new RevisionDetail(value,source.selection());
    }
    public Revision revision(SecurityContext current,Long revisionId) {
        var value=repository.findRevision(requireUser(current),revisionId).orElseThrow();
        sources.authorizeCaseHistoricalHttp(current,frozen(value)); return value;
    }
    public FileParseDebugRecords.RevisionLifecycle lifecycle(SecurityContext current, Long revisionId) {
        var scope=requireUser(current);
        var revision=repository.findRevision(scope,revisionId).orElseThrow();
        var owner=lifecycleOwner(current,revision.caseId());
        sources.authorizeCaseLifecycleHttp(current,frozen(revision));
        var fact=repository.revisionLifecycle(scope,revisionId).orElseThrow();
        if (!fact.caseId().equals(owner.caseId())) throw new IllegalStateException("DEBUG_REVISION_OWNER_CHANGED");
        // Authorize the revision observed by this snapshot, even if the current pointer moves again.
        if (fact.currentRevisionId()!=null && !Objects.equals(fact.currentRevisionId(),owner.currentRevisionId())) {
            var observed=repository.findRevision(scope,fact.currentRevisionId()).orElseThrow();
            if (!observed.caseId().equals(fact.caseId())) throw new IllegalStateException("DEBUG_REVISION_OWNER_CHANGED");
            sources.authorizeCaseLifecycleHttp(current,frozen(observed));
        }
        return fact;
    }
    public Revision append(SecurityContext current,Long caseId,FileParseDebugCaseCommands.Append command) {
        requireOutsideTransaction(); var scope=requireUser(current);
        var owner=get(current,caseId); requireVersion(owner,command.expectedVersion());
        comparator.validateExpected(command.expected(),command.assertions());
        byte[] bytes=CanonicalJson.toCanonicalString(command.expected()).getBytes(StandardCharsets.UTF_8);
        if (bytes.length>FileParseDebugRecords.MAXIMUM_OUTPUT_BYTES) throw new IllegalArgumentException("DEBUG_FILE_BUDGET_EXCEEDED");
        var source=sources.prepareCaseHttp(current,command.selection(),command.captureMode());
        var requestIds=new ArrayList<>(source.pinDependencies().stream().map(Dependency::sourceRequestId).toList());
        if (owner.currentRevisionId()!=null) {
            var previous=repository.findRevision(scope,owner.currentRevisionId()).orElseThrow();
            requestIds.addAll(frozen(previous).pinDependencies().stream().map(Dependency::sourceRequestId).toList());
        }
        Long revisionId=ids.get();
        var staged=transactions.execute(status -> {
            requireVersion(repository.lockCase(scope,caseId).orElseThrow(),command.expectedVersion());
            return files.reserveExpected(current,caseId,revisionId,requestIds,bytes,(int)FileParseDebugRecords.MAXIMUM_OUTPUT_BYTES);
        });
        try {
            files.uploadExpected(current,staged,bytes);
            return transactions.execute(status -> {
                repository.lockSourceRequests(scope,requestIds);
                var locked=repository.lockCase(scope,caseId).orElseThrow(); requireVersion(locked,command.expectedVersion());
                files.lockAndComplete(current,source,staged);
                authorize(current,locked);
                sources.requireCaseMetadataFreshInTransaction(current,source);
                int number=locked.currentRevisionId()==null ? 1 : repository.findRevision(scope,locked.currentRevisionId()).orElseThrow().revisionNo()+1;
                var revision=new Revision(revisionId,scope,caseId,number,locked.currentRevisionId(),command.selection().sourceRequestId(),
                        json.valueToTree(source),source.sourceDigest(),staged.fileCode(),staged.digest(),command.assertions(),current.actor().actorId(),clock.instant());
                repository.appendRevision(revision,command.expectedVersion());
                var pins=new ArrayList<>(source.pinDependencies());
                pins.add(new Dependency(revision.sourceRequestId(),null,null,DependencyKind.FILE,staged.fileId(),staged.digest(),staged.fileCode(),null));
                repository.bindPins(scope,OwnerType.REVISION,revisionId,source.sourceDigest(),pins,current.actor().actorId(),null,clock.instant());
                return revision;
            });
        } catch (RuntimeException failed) {
            try { files.discardExpected(current,staged); } catch (RuntimeException cleanup) { failed.addSuppressed(cleanup); }
            throw failed;
        }
    }
    public JsonNode readExpected(SecurityContext current,Long revisionId) {
        requireOutsideTransaction(); var value=revision(current,revisionId);
        sources.revalidateCaseHistoricalHttp(current,frozen(value));
        var result=json.readTree(files.readExpected(current,value,(int)FileParseDebugRecords.MAXIMUM_OUTPUT_BYTES));
        comparator.validateExpected(result,value.assertions()); return result;
    }
    public FileParseVerifiedDebugSource frozen(Revision value) {
        var source=json.treeToValue(value.sourceSelection(),FileParseVerifiedDebugSource.class);
        if (!source.scope().equals(value.scope()) || !source.sourceDigest().equals(value.sourceDigest())
                || !source.selection().sourceRequestId().equals(value.sourceRequestId())) throw new IllegalArgumentException("DEBUG_REVISION_SOURCE_CHANGED");
        return source;
    }
    private FileParseVerifiedDebugSource authorizeHistorical(SecurityContext current,CaseRecord owner,FileParseDebugMetadataRead read,Revision loaded) {
        if (owner.currentRevisionId()!=null) {
            var revision=loaded!=null?loaded:repository.findRevision(owner.scope(),owner.currentRevisionId()).orElseThrow();
            if (!owner.caseId().equals(revision.caseId())) throw new IllegalArgumentException("DEBUG_REVISION_OWNER_CHANGED");
            var source=read.source(revision,this::frozen);
            read.authorize(source,List.of(),false);
            return source;
        } else if (!owner.createdBy().equals(current.actor().actorId())) throw new SecurityException("DEBUG_EMPTY_CASE_OWNER_REQUIRED");
        return null;
    }
    private void authorizeHistorical(SecurityContext current,CaseRecord owner) {
        if (owner.currentRevisionId()!=null) sources.authorizeCaseHistoricalHttp(current,frozen(repository.findRevision(owner.scope(),owner.currentRevisionId()).orElseThrow()));
        else if (!owner.createdBy().equals(current.actor().actorId())) throw new SecurityException("DEBUG_EMPTY_CASE_OWNER_REQUIRED");
    }
    private void authorize(SecurityContext current,CaseRecord owner) {
        if (owner.currentRevisionId()!=null) sources.authorizeCaseHttp(current,frozen(repository.findRevision(owner.scope(),owner.currentRevisionId()).orElseThrow()));
        else if (!owner.createdBy().equals(current.actor().actorId())) throw new SecurityException("DEBUG_EMPTY_CASE_OWNER_REQUIRED");
    }
    private static Scope requireUser(SecurityContext current) {
        if (current==null || current.actor().actorType()!=PrincipalType.SYS_USER || current.actor().actorId()==null
                || current.authMethod()!=AuthenticationMethod.BEARER || current.sessionId()==null) throw new SecurityException("DEBUG_SYS_USER_SESSION_REQUIRED");
        return new Scope(current.tenantId(),current.appId());
    }
    private static void requireVersion(CaseRecord owner,long version) {
        if (owner.archived() || owner.versionNo()!=version) throw new IllegalStateException("DEBUG_CASE_VERSION_CONFLICT");
    }
    private static void requireOutsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("debug preparation must run outside a transaction");
    }
}
