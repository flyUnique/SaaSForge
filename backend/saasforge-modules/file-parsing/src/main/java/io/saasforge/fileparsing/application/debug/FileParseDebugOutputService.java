package io.saasforge.fileparsing.application.debug;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Dependency;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Lease;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.OwnerType;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Revision;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunCase;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.port.FileParseDebugFilePort;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Staged;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Real Run result publication. The owned transaction commits File/pins/result/budget/extra facts together. */
public final class FileParseDebugOutputService {
    private final FileParseDebugRepository repository;
    private final FileParseDebugExecutionOwner owners;
    private final FileParseDebugCaseService cases;
    private final FileParseDebugSourceService sources;
    private final FileParseDebugAuthorization authorization;
    private final FileParseDebugFilePort references;
    private final FileParseDebugOutputFilePort files;
    private final TransactionTemplate transactions;
    private final Clock clock;
    public FileParseDebugOutputService(FileParseDebugRepository repository,FileParseDebugExecutionOwner owners,
            FileParseDebugCaseService cases,FileParseDebugSourceService sources,FileParseDebugAuthorization authorization,
            FileParseDebugFilePort references,FileParseDebugOutputFilePort files,TransactionTemplate transactions,Clock clock) {
        this.repository=Objects.requireNonNull(repository); this.owners=Objects.requireNonNull(owners); this.cases=Objects.requireNonNull(cases);
        this.sources=Objects.requireNonNull(sources); this.authorization=Objects.requireNonNull(authorization); this.references=Objects.requireNonNull(references);
        this.files=Objects.requireNonNull(files); this.transactions=Objects.requireNonNull(transactions); this.clock=Objects.requireNonNull(clock);
    }
    /** Opaque prepared upload: callers cannot claim arbitrary file codes, digests, sources or owners. */
    public static final class Prepared {
        private final FileParseDebugExecution execution;
        private final Material material;
        private final SecurityContext current;
        private final List<Staged> files;
        private Prepared(FileParseDebugExecution execution,Material material,SecurityContext current,List<Staged> files) {
            this.execution=execution; this.material=material; this.current=current; this.files=List.copyOf(files);
        }
    }
    /** Scoped frozen metadata only; obtaining this material does not grant HTTP access or a live execution lease. */
    public record Material(Run run,RunCase item,Revision revision,FileParseVerifiedDebugSource source,List<FileParseDebugTarget> targets) {
        public Material { targets=List.copyOf(targets); }
    }

    /** Bytes and all source/expected reads stay outside locks. Returned files are still PENDING_UPLOAD. */
    public Prepared prepare(FileParseDebugExecution execution,byte[] output,byte[] diff,int maximumBytes) {
        outsideTransaction(); requireBytes(output,maximumBytes); requireBytes(diff,maximumBytes);
        var run=owners.requireActive(execution); var material=material(run,execution.runCaseId());
        var current=authorization.forExecutionTargets(run.scope(),run.requestedBy(),execution.executionReference(),material.revision().sourceRequestId(),material.targets());
        sources.revalidateExecution(run.scope(),run.requestedBy(),execution.executionReference(),material.source(),material.targets());
        references.readExpected(current,material.revision(),maximumBytes);
        var staged=transactions.execute(status -> {
            lockOwners(material); requireSameRun(material,owners.lockActive(execution));
            return List.of(files.reserve(system(current,execution,Role.OUTPUT),run.runId(),execution.runCaseId(),Role.OUTPUT,output,maximumBytes),
                    files.reserve(system(current,execution,Role.DIFF),run.runId(),execution.runCaseId(),Role.DIFF,diff,maximumBytes));
        });
        var prepared=new Prepared(execution,material,current,staged);
        try { files.upload(staged.get(0),output); files.upload(staged.get(1),diff); return prepared; }
        catch (RuntimeException failure) { compensate(prepared,failure); throw failure; }
    }
    /**
     * Owns the complete application transaction; must not be nested in another transaction. The callback is
     * local durable technical facts only, never storage/provider IO. A callback failure rolls back result,
     * native publication, pins and the 200 MiB counter, then compensates only these pending uploads.
     */
    public void publish(Prepared prepared,CaseState outcome,Runnable additionalFacts) {
        publish(prepared,outcome,null,additionalFacts);
    }
    public void publish(Prepared prepared,CaseState outcome,String errorCode,Runnable additionalFacts) {
        outsideTransaction(); Objects.requireNonNull(prepared); Objects.requireNonNull(additionalFacts);
        if (outcome!=CaseState.PASS && outcome!=CaseState.FAIL && outcome!=CaseState.ERROR) throw new IllegalArgumentException("DEBUG_COMPARISON_OUTCOME_REQUIRED");
        try {
            transactions.executeWithoutResult(status -> {
                var material=prepared.material; var execution=prepared.execution;
                lockOwners(material); var run=owners.lockActive(execution); requireSameRun(material,run);
                var codes=new ArrayList<String>();
                material.source.artifacts().forEach(value -> codes.add(value.fileCode()));
                codes.add(material.revision.expectedFileCode()); prepared.files.forEach(value -> codes.add(value.fileCode()));
                references.lockForRelease(prepared.current,codes);
                var expectedPins=references.lockReferences(prepared.current,List.of(material.source),List.of(material.revision));
                sources.requireMetadataFreshExecutionInTransaction(run.scope(),run.requestedBy(),execution.executionReference(),material.source,material.targets);
                owners.requireActive(execution); // fresh clock, cancellation/lease fence after File waits
                var existing=repository.pinnedDependencies(run.scope(),OwnerType.RUN,run.runId());
                if (!existing.containsAll(material.source.pinDependencies()) || !existing.containsAll(expectedPins))
                    throw new IllegalStateException("DEBUG_OUTPUT_SOURCE_PINS_MISSING");
                var pins=files.complete(prepared.files,material.revision.sourceRequestId());
                var output=prepared.files.get(0); var diff=prepared.files.get(1);
                if (!repository.completeCase(new Lease(material.item,execution.generation()),outcome,output.fileCode(),output.digest(),
                        diff.fileCode(),diff.digest(),output.sizeBytes()+diff.sizeBytes(),errorCode,clock.instant()))
                    throw new IllegalStateException("DEBUG_OUTPUT_COMPLETION_CONFLICT");
                repository.bindPins(run.scope(),OwnerType.RUN,run.runId(),run.frozenDigest(),pins,null,execution.executionReference(),clock.instant());
                additionalFacts.run();
            });
        } catch (RuntimeException failure) { compensate(prepared,failure); throw failure; }
    }
    /** Internal owned Golden read uses current requester authority and the persisted exact Case binding, never a fake session. */
    public byte[] readExpected(FileParseDebugExecution execution, int maximumBytes) {
        outsideTransaction(); var run=owners.requireActive(execution); var material=material(run,execution.runCaseId());
        var current=authorization.forExecutionTargets(run.scope(),run.requestedBy(),execution.executionReference(),material.revision().sourceRequestId(),material.targets());
        var pins=repository.pinnedDependencies(run.scope(),OwnerType.RUN,run.runId());
        if (pins.stream().noneMatch(pin -> pin.kind()==FileParseDebugRecords.DependencyKind.FILE
                && material.revision().expectedFileCode().equals(pin.fileCode()) && material.revision().expectedDigest().equals(pin.digest()))) throw unavailable();
        return references.readExpected(current,material.revision(),maximumBytes);
    }
    public void discard(Prepared prepared) {
        outsideTransaction();
        RuntimeException failure=null;
        for (var file:prepared.files) try { files.discard(file); } catch (RuntimeException e) { if (failure==null) failure=e; else failure.addSuppressed(e); }
        if (failure!=null) throw failure;
    }
    /** Each reader is freshly authorized; a pin is never permission and no signed URL is retained. */
    public byte[] read(SecurityContext current,Long runId,Long runCaseId,boolean diff,int maximumBytes) {
        outsideTransaction();
        var run=repository.findRun(new Scope(current.tenantId(),current.appId()),runId).orElseThrow(FileParseDebugOutputService::unavailable);
        var material=material(run,runCaseId);
        if (!List.of(CaseState.PASS,CaseState.FAIL,CaseState.ERROR).contains(material.item.state())
                || material.item.state() == CaseState.ERROR && material.item.outputFileCode() == null
                && material.item.outputDigest() == null && material.item.diffFileCode() == null
                && material.item.diffDigest() == null) {
            throw new ApplicationException(ErrorType.CONFLICT, "DEBUG_RESULT_NOT_AVAILABLE",
                    "此执行项尚未生成评估结果，请查看运行状态与错误原因。");
        }
        if (material.item.outputFileCode() == null || material.item.outputDigest() == null
                || material.item.diffFileCode() == null || material.item.diffDigest() == null) throw unavailable();
        sources.revalidateHistoricalHttp(current,material.source,material.targets);
        var owner=material.item.state()==CaseState.ERROR ? material.item : FileParseDebugReuseService.resultOwner(repository,run,material.item);
        if (material.item.reusedFromRunCaseId()!=null) FileParseDebugReuseService.requirePins(repository,material);
        return files.read(current,owner.runId(),owner.runCaseId(),diff?Role.DIFF:Role.OUTPUT,diff?material.item.diffFileCode():material.item.outputFileCode(),
                diff?material.item.diffDigest():material.item.outputDigest(),maximumBytes);
    }
    public Material material(Run run,Long caseId) {
        if (!CanonicalJson.sha256Hex(run.frozenDefinition()).equals(run.frozenDigest())) throw unavailable();
        var item=repository.pageRunCases(run.scope(),run.runId(),0,100).stream().filter(value -> value.runCaseId().equals(caseId)).findFirst().orElseThrow(FileParseDebugOutputService::unavailable);
        var revision=repository.findRevision(run.scope(),item.revisionId()).orElseThrow(FileParseDebugOutputService::unavailable);
        var selected=FileParseDebugPlan.frozenCase(run,item,revision);
        var source=cases.frozen(revision);
        for (var plan:selected.plans()) for (Long artifactId:plan.artifactIds())
            if (source.pinDependencies().stream().noneMatch(pin -> pin.kind()==FileParseDebugRecords.DependencyKind.ARTIFACT
                    && pin.sourceRequestId().equals(plan.sourceRequestId()) && pin.dependencyId().equals(artifactId))) throw unavailable();
        return new Material(run,item,revision,source,selected.plans().stream().map(FileParseDebugPlan::target).distinct().toList());
    }
    private static void requireSameRun(Material material,Run current) {
        if (!material.run.frozenDigest().equals(current.frozenDigest()) || material.run.mode()!=current.mode()
                || !material.run.requestedBy().equals(current.requestedBy()) || !material.run.asyncJobId().equals(current.asyncJobId()))
            throw new IllegalStateException("DEBUG_OUTPUT_FROZEN_IDENTITY_CHANGED");
    }
    private void lockOwners(Material material) {
        repository.lockSourceRequests(material.run.scope(),material.source.pinDependencies().stream().map(Dependency::sourceRequestId).toList());
        repository.lockCase(material.run.scope(),material.revision.caseId()).orElseThrow(FileParseDebugOutputService::unavailable);
        repository.lockRun(material.run.scope(),material.run.runId()).orElseThrow(FileParseDebugOutputService::unavailable);
    }
    private void compensate(Prepared prepared,RuntimeException failure) {
        try { discard(prepared); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
    }
    private static SecurityContext system(SecurityContext current,FileParseDebugExecution execution,Role role) {
        return SecurityContext.systemExecution(current.tenantContext(),current.appContext(),current.traceId(),execution.executionReference()
                +":generation:"+execution.generation()+":attempt:"+execution.attempt()+":lease:"+execution.leaseToken()+":result:"+role.name());
    }
    private static void requireBytes(byte[] bytes,int maximumBytes) {
        if (maximumBytes<1 || maximumBytes>FileParseDebugRecords.MAXIMUM_OUTPUT_BYTES || bytes==null || bytes.length>maximumBytes)
            throw new IllegalArgumentException("DEBUG_FILE_BUDGET_EXCEEDED");
    }
    private static void outsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("DEBUG_OUTPUT_REQUIRES_TRANSACTION_BOUNDARY");
    }
    private static IllegalStateException unavailable() { return new IllegalStateException("DEBUG_OUTPUT_UNAVAILABLE"); }
}
