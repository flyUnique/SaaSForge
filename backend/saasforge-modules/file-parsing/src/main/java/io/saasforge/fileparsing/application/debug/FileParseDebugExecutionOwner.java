package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.DependencyKind;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.OwnerType;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunCase;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunState;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.port.ExecuteFileParseMultimodalAiCommand;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import tools.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** Re-reads real run/job/case/side fences. Run-wide retention pins never grant another case's source authority. */
public final class FileParseDebugExecutionOwner {
    public static final String JOB_TYPE = "file-parsing.debug";
    public static final String BIZ_TYPE = "FILE_PARSE_DEBUG_RUN";
    private final FileParseDebugRepository runs;
    private final AsyncJobRepository jobs;
    private final Clock clock;
    private final Supplier<FileParseDebugAuthorization> authorization;
    public FileParseDebugExecutionOwner(FileParseDebugRepository runs, AsyncJobRepository jobs, Clock clock) {
        this(runs, jobs, clock, () -> { throw new IllegalStateException("DEBUG_RUN current authorization is required"); });
    }
    public FileParseDebugExecutionOwner(FileParseDebugRepository runs, AsyncJobRepository jobs, Clock clock,
            Supplier<FileParseDebugAuthorization> authorization) {
        this.authorization = Objects.requireNonNull(authorization);
        this.runs = Objects.requireNonNull(runs); this.jobs = Objects.requireNonNull(jobs); this.clock = Objects.requireNonNull(clock);
    }
    /** Captured native worker identity, including terminal reconciliation; never reread a newer attempt as the caller. */
    public Run requireParent(io.saasforge.asynctask.core.AsyncJob claimed) {
        var scope=new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(claimed.tenantId(),claimed.sourceAppId());
        Long runId;
        try { runId=Long.valueOf((String)claimed.payload().get("runId")); }
        catch (RuntimeException invalid) { throw new IllegalStateException("DEBUG_JOB_IDENTITY_INVALID"); }
        var run=runs.findRun(scope,runId).orElseThrow();
        var actual=jobs.findById(scope.tenantId(),scope.sourceAppId(),claimed.jobId()).orElseThrow();
        if (!parentIdentity(run,claimed) || !parentIdentity(run,actual) || actual.attempts()!=claimed.attempts()
                || actual.status()!=claimed.status() || !run.frozenDigest().equals(CanonicalJson.sha256Hex(run.frozenDefinition())))
            throw new IllegalStateException("DEBUG_NATIVE_JOB_FENCE_CHANGED");
        return run;
    }
    private static boolean parentIdentity(Run run,io.saasforge.asynctask.core.AsyncJob job) {
        return job.executionScope()==ExecutionScope.APP && run.scope().tenantId().equals(job.tenantId())
                && run.scope().sourceAppId().equals(job.sourceAppId()) && JOB_TYPE.equals(job.jobType()) && BIZ_TYPE.equals(job.bizType())
                && run.runId().toString().equals(job.bizId()) && run.asyncJobId().equals(job.jobId())
                && run.runId().toString().equals(job.payload().get("runId")) && run.frozenDigest().equals(job.payload().get("frozenDigest"))
                && job.requestedBy().actorType()==PrincipalType.SYS_USER && run.requestedBy().equals(job.requestedBy().actorId());
    }
    /** Caller has acquired source and Case owner locks; freeze the actual Run and AsyncJob until publication commits. */
    public Run lockActive(FileParseDebugExecution execution) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("DEBUG_OWNER_TRANSACTION_REQUIRED");
        runs.lockRun(execution.scope(),execution.runId()).orElseThrow(FileParseDebugExecutionOwner::inactive);
        jobs.findByIdForUpdate(execution.scope().tenantId(),execution.scope().sourceAppId(),execution.asyncJobId())
                .orElseThrow(FileParseDebugExecutionOwner::inactive);
        return requireActive(execution);
    }
    public Run requireActive(FileParseDebugExecution execution) {
        var scope = execution.scope();
        var run = runs.findRun(scope, execution.runId()).orElseThrow(FileParseDebugExecutionOwner::inactive);
        if (!run.scope().equals(scope) || run.state() != RunState.RUNNING || !run.asyncJobId().equals(execution.asyncJobId())
                || run.generation() != execution.generation() || !run.deadline().isAfter(clock.instant())
                || !run.frozenDigest().equals(CanonicalJson.sha256Hex(run.frozenDefinition()))) throw inactive();
        var item = currentCase(execution);
        if (!item.scope().equals(scope) || !item.runId().equals(run.runId()) || item.state() != CaseState.RUNNING
                || item.attempt() != execution.attempt() || !Objects.equals(item.leaseToken(), execution.leaseToken())
                || !item.leaseUntil().isAfter(clock.instant())) throw inactive();
        var job = jobs.findById(scope.tenantId(), scope.sourceAppId(), run.asyncJobId()).orElseThrow(FileParseDebugExecutionOwner::inactive);
        if (!scope.tenantId().equals(job.tenantId()) || !scope.sourceAppId().equals(job.sourceAppId())
                || job.status() != AsyncJobStatus.RUNNING || job.attempts() != execution.jobAttempt()
                || job.timeoutAt() != null && !job.timeoutAt().isAfter(clock.instant()) || job.cancellationRequestedAt() != null
                || job.executionScope() != ExecutionScope.APP || !JOB_TYPE.equals(job.jobType())
                || !BIZ_TYPE.equals(job.bizType()) || !run.runId().toString().equals(job.bizId())
                || job.requestedBy().actorType() != PrincipalType.SYS_USER || !run.requestedBy().equals(job.requestedBy().actorId())
                || !run.runId().toString().equals(job.payload().get("runId"))
                || !run.frozenDigest().equals(job.payload().get("frozenDigest"))) throw inactive();
        if (!Integer.toString(FileParseMediaIdentityAcceptance.VERSION).equals(String.valueOf(job.payload().get(FileParseMediaIdentityAcceptance.PAYLOAD_KEY))))
            throw new FileParseStageExecutionException("MEDIA_IDENTITY_RECONCILIATION_REQUIRED", false);
        return run;
    }
    public record AcceptedPlan(Run run, FileParseDebugPlan plan) { }
    public AcceptedPlan requireProvider(FileParseDebugExecution execution, FileParseDebugPlan.Selection selection,
            FileParseDebugPlan.Route route) {
        var accepted = requireProvider(execution, selection);
        if (!accepted.plan().routes().contains(route)) throw planMismatch();
        return accepted;
    }
    public AcceptedPlan requireProvider(FileParseDebugExecution execution, FileParseDebugPlan.Selection selection) {
        var run = requireActive(execution);
        if (run.mode() != Mode.PARSE_COMPARE) throw new IllegalStateException("RULE_REPLAY forbids provider calls");
        var selected = requirePlan(execution, run, selection);
        var pins = runs.pinnedDependencies(run.scope(), OwnerType.RUN, run.runId());
        if (pins.stream().noneMatch(pin -> pin.sourceRequestId().equals(selected.plan().sourceRequestId()))) throw planMismatch();
        authorization.get().forExecutionTargets(run.scope(), run.requestedBy(), execution.executionReference(), selected.plan().sourceRequestId(),
                selected.targets());
        return new AcceptedPlan(run, selected.plan());
    }
    public record AcceptedReplay(Run run, FileParseDebugPlan plan,
            io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource source) { }
    public AcceptedReplay requireReplay(FileParseDebugExecution execution, FileParseDebugPlan.Selection selection) {
        var run = requireActive(execution);
        if (run.mode() != Mode.RULE_REPLAY) throw planMismatch();
        var selected = requirePlan(execution,run,selection);
        if (!selected.plan().routes().isEmpty()) throw planMismatch();
        var revision = runs.findRevision(run.scope(),currentCase(execution).revisionId()).orElseThrow(FileParseDebugExecutionOwner::planMismatch);
        var source = new JsonMapper().treeToValue(revision.sourceSelection(),io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.class);
        if (!source.scope().equals(run.scope()) || !source.sourceDigest().equals(selected.plan().sourceDigest())
                || !source.selection().sourceRequestId().equals(selected.plan().sourceRequestId())
                || !runs.pinnedDependencies(run.scope(),OwnerType.RUN,run.runId()).containsAll(source.pinDependencies())) throw planMismatch();
        authorization.get().forExecutionTargets(run.scope(),run.requestedBy(),execution.executionReference(),selected.plan().sourceRequestId(),selected.targets());
        return new AcceptedReplay(run,selected.plan(),source);
    }
    public AcceptedReplay requireCompare(FileParseDebugExecution execution,FileParseDebugPlan.Selection selection) {
        var accepted=requireProvider(execution,selection);
        var revision=runs.findRevision(execution.scope(),currentCase(execution).revisionId()).orElseThrow(FileParseDebugExecutionOwner::planMismatch);
        var source=new JsonMapper().treeToValue(revision.sourceSelection(),io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.class);
        if(!source.scope().equals(execution.scope()) || !source.sourceDigest().equals(accepted.plan().sourceDigest())
                || !runs.pinnedDependencies(execution.scope(),OwnerType.RUN,execution.runId()).containsAll(source.pinDependencies())) throw planMismatch();
        return new AcceptedReplay(accepted.run(),accepted.plan(),source);
    }
    /** Future provider consumers must select one persisted call, never an arbitrary subset of the side union. */
    public io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.Call requireSourceCall(
            FileParseDebugExecution execution, io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.CallSelection selection,
            Long sourceRequestId, List<Long> exactInputIds, FileParseDebugPlan.Route route) {
        var accepted = requireProvider(execution,selection.side(),route);
        var technical = io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.parse(accepted.plan());
        if (technical.mode() != Mode.PARSE_COMPARE) throw planMismatch();
        var call = technical.require(selection);
        if (!accepted.plan().sourceRequestId().equals(sourceRequestId) || !call.inputArtifactIds().equals(exactInputIds)
                || !call.routes().contains(route)) throw planMismatch();
        var pins = runs.pinnedDependencies(execution.scope(),OwnerType.RUN,execution.runId());
        for (Long id : exactInputIds) if (pins.stream().noneMatch(pin -> pin.kind()==DependencyKind.ARTIFACT
                && pin.sourceRequestId().equals(sourceRequestId) && pin.dependencyId().equals(id))) throw planMismatch();
        return call;
    }
    private record Selected(FileParseDebugPlan plan, List<io.saasforge.fileparsing.core.debug.FileParseDebugTarget> targets) { }
    private Selected requirePlan(FileParseDebugExecution execution, Run run, FileParseDebugPlan.Selection selection) {
        var envelope = run.frozenDefinition().path("cases");
        if (!envelope.isArray() || envelope.size() != run.caseCount()) throw planMismatch();
        var cases = new ArrayList<FileParseDebugPlan.Case>();
        for (var node : envelope) cases.add(new JsonMapper().treeToValue(node, FileParseDebugPlan.Case.class));
        if (cases.stream().map(FileParseDebugPlan.Case::caseOrder).distinct().count() != cases.size()
                || cases.stream().anyMatch(value -> value.caseOrder() >= run.caseCount())) throw planMismatch();
        var current = currentCase(execution);
        var frozen = cases.stream().filter(value -> value.caseOrder() == current.caseOrder()).findFirst().orElseThrow(FileParseDebugExecutionOwner::planMismatch);
        if (!current.revisionId().equals(frozen.revisionId())) throw planMismatch();
        var revision = runs.findRevision(run.scope(), frozen.revisionId()).orElseThrow(FileParseDebugExecutionOwner::planMismatch);
        for (var plan : frozen.plans()) {
            if (!run.scope().equals(revision.scope()) || !revision.sourceRequestId().equals(plan.sourceRequestId())
                    || !revision.sourceDigest().equals(plan.sourceDigest()) || !run.scope().sourceAppId().equals(plan.target().appId())) throw planMismatch();
        }
        var plan = frozen.plans().stream().filter(value -> value.side() == selection.side()).findFirst().orElseThrow(FileParseDebugExecutionOwner::planMismatch);
        if (!plan.digest().equals(selection.planDigest())) throw planMismatch();
        return new Selected(plan, frozen.plans().stream().map(FileParseDebugPlan::target).distinct().toList());
    }
    public void requireSourceArtifacts(FileParseDebugExecution execution, FileParseDebugPlan.Selection selection,
            Long sourceRequestId, List<Long> artifactIds) {
        var accepted = requireProvider(execution, selection);
        if (!accepted.plan().sourceRequestId().equals(sourceRequestId) || !accepted.plan().artifactIds().equals(artifactIds)) throw planMismatch();
        var pins = runs.pinnedDependencies(accepted.run().scope(), OwnerType.RUN, accepted.run().runId());
        for (Long id : artifactIds) if (pins.stream().noneMatch(pin -> pin.kind() == DependencyKind.ARTIFACT
                && pin.sourceRequestId().equals(sourceRequestId) && pin.dependencyId().equals(id))) throw planMismatch();
    }
    public void requireMediaSource(FileParseDebugExecution execution, FileParseDebugPlan.Selection selection, ExecuteFileParseMultimodalAiCommand source) {
        var accepted = requireProvider(execution, selection);
        var run = accepted.run();
        if (!run.scope().tenantId().equals(source.tenantId()) || !run.scope().sourceAppId().equals(source.sourceAppId())
                || source.context().actor().actorType() != PrincipalType.SYS_USER
                || !run.requestedBy().equals(source.context().actor().actorId())) throw inactive();
        requireSourceArtifacts(execution, selection, source.requestId(), source.orderedArtifacts().stream().map(value -> value.artifactId()).toList());
        var pins = runs.pinnedDependencies(run.scope(), OwnerType.RUN, run.runId());
        for (var artifact : source.orderedArtifacts()) {
            if (pins.stream().noneMatch(pin -> pin.kind() == DependencyKind.ARTIFACT && pin.sourceRequestId().equals(source.requestId())
                    && pin.dependencyId().equals(artifact.artifactId()) && Objects.equals(pin.fileCode(), artifact.fileCode())
                    && pin.digest().equals(artifact.checksumSha256()))) throw planMismatch();
        }
    }
    private RunCase currentCase(FileParseDebugExecution execution) {
        return runs.pageRunCases(execution.scope(), execution.runId(), 0, 100).stream().filter(value -> value.runCaseId().equals(execution.runCaseId()))
                .findFirst().orElseThrow(FileParseDebugExecutionOwner::inactive);
    }
    private static FileParseStageExecutionException inactive() { return new FileParseStageExecutionException("FILE_PARSE_DEBUG_OWNER_INACTIVE", false); }
    private static FileParseStageExecutionException planMismatch() { return new FileParseStageExecutionException("FILE_PARSE_DEBUG_PLAN_MISMATCH", false); }
}
