package io.saasforge.fileparsing.application.flow;

import io.saasforge.asynctask.core.AsyncJobExecutionResources;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitBatchResult;
import io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitFailure;
import io.saasforge.fileparsing.core.flow.FileParseUnitFailureException;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseUnitExecutor;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.List;
import java.util.ArrayList;
import java.util.Objects;

public final class FileParseUnitExecutionService {
    private final FileParseExecutionUnitRepository repository;
    private final FileParseUnitExecutor executor;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final int parallelism;

    public FileParseUnitExecutionService(FileParseExecutionUnitRepository repository, FileParseUnitExecutor executor,
            ObjectMapper mapper, Clock clock) {
        this(repository, executor, mapper, clock, 1);
    }

    public FileParseUnitExecutionService(FileParseExecutionUnitRepository repository, FileParseUnitExecutor executor,
            ObjectMapper mapper, Clock clock, int parallelism) {
        this.repository = Objects.requireNonNull(repository);
        this.executor = Objects.requireNonNull(executor);
        this.mapper = Objects.requireNonNull(mapper);
        this.clock = Objects.requireNonNull(clock);
        if (parallelism < 1 || parallelism > 32) throw new IllegalArgumentException("unit parallelism must be 1 to 32");
        this.parallelism = parallelism;
    }

    public FileParseUnitBatchResult execute(FileParseProcessorContext context, List<FileParseUnitPlan> plans) {
        Objects.requireNonNull(context);
        var scope = new FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId());
        long generation = context.requireWorkspace().request().versionNo();
        List<FileParseUnitPlan> frozenPlans = List.copyOf(plans);
        if (frozenPlans.isEmpty() || frozenPlans.stream().map(FileParseUnitPlan::unitCode).distinct().count() != frozenPlans.size()) {
            throw new IllegalArgumentException("execution requires distinct units");
        }
        var tickStop=clock.instant().plusSeconds(2);
        var snapshots = repository.freezeBatch(scope, frozenPlans, generation, clock.instant());
        if(frozenPlans.stream().anyMatch(FileParseUnitPlan::usesFlowHost))return flowBatch(context,scope,generation,snapshots,tickStop);
        if (parallelism == 1)
            return batch(snapshots.stream().map(snapshot -> executeOne(context, scope, generation, snapshot)).toList());
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(Math.min(parallelism, snapshots.size()))) {
            var futures = snapshots.stream()
                    .map(snapshot -> pool.submit(AsyncJobExecutionResources.carry(() -> executeOne(context, scope, generation, snapshot))))
                    .toList();
            List<Execution> results = new ArrayList<>();
            RuntimeException failure = null;
            for (var future : futures) {
                try { results.add(future.get()); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    pool.shutdownNow();
                    throw new FileParseStageExecutionException("FILE_PARSE_UNIT_INTERRUPTED", true);
                } catch (java.util.concurrent.ExecutionException execution) {
                    RuntimeException cause = execution.getCause() instanceof RuntimeException runtime ? runtime
                            : new IllegalStateException("file parse unit execution failed", execution.getCause());
                    if (failure == null) failure = cause;
                    else if (failure instanceof io.saasforge.fileparsing.application.scheduling.FileParseResourceWait
                            && !(cause instanceof io.saasforge.fileparsing.application.scheduling.FileParseResourceWait)) {
                        cause.addSuppressed(failure); failure = cause;
                    } else if (failure instanceof io.saasforge.fileparsing.application.scheduling.FileParseResourceWait first
                            && cause instanceof io.saasforge.fileparsing.application.scheduling.FileParseResourceWait next
                            && next.nextRunAt().isAfter(first.nextRunAt())) {
                        next.addSuppressed(first); failure = next;
                    } else failure.addSuppressed(cause);
                }
            }
            if (failure instanceof io.saasforge.fileparsing.application.scheduling.FileParseResourceWait wait)
                throw wait.withFutureRetry(clock.instant());
            if (failure != null) throw failure;
            return batch(results);
        }
    }

    private FileParseUnitBatchResult flowBatch(FileParseProcessorContext context,FileParseExecutionScope scope,long generation,List<FileParseUnitSnapshot> snapshots,java.time.Instant stop) {
        var results=new ArrayList<Execution>();
        for(int index=0;index<snapshots.size();index++) {
            var snapshot=snapshots.get(index);
            if(snapshot.state()!=FileParseUnitSnapshot.State.SUCCEEDED && !clock.instant().isBefore(stop)) {
                var flows=currentFlowAnchors(results,generation);
                if(!flows.isEmpty())return new FileParseUnitBatchResult.Frontier(results.stream().filter(value->value.nextRunAt()==null).map(Execution::unit).toList(),
                        results.stream().filter(value->value.nextRunAt()!=null).map(Execution::unit).toList(),snapshots.subList(index,snapshots.size()),flows,clock.instant().plusSeconds(1));
            }
            results.add(executeOne(context,scope,generation,snapshot,stop));
        }
        return batch(results);
    }
    private List<io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef> currentFlowAnchors(List<Execution> results,long generation) {
        var refs=new java.util.LinkedHashSet<io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef>();
        for(var result:results) {
            var unit=result.unit();if(!unit.plan().usesFlowHost() || unit.generation()!=generation)continue;
            if(unit.flowSupervision()!=null) {refs.add(unit.flowSupervision().flow());continue;}
            if(unit.result()==null || !unit.result().has(io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads.FLOW_PROOF))continue;
            var proof=io.saasforge.common.json.JsonContractSupport.readContract(unit.result().path(io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads.FLOW_PROOF),
                    io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof.class);
            if(!(proof.owner() instanceof io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.UnitOwner owner)
                    || !owner.unitId().equals(unit.unitId()) || !owner.requestId().equals(unit.scope().requestId()) || !owner.scope().tenantId().equals(unit.scope().tenantId())
                    || !owner.scope().sourceAppId().equals(unit.scope().sourceAppId()))throw new IllegalArgumentException("FLOW_UNIT_FRONTIER_ANCHOR_INVALID");
            refs.add(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(owner.scope(),proof.flowRunId()));
        }
        return List.copyOf(refs);
    }
    private record Execution(FileParseUnitSnapshot unit, java.time.Instant nextRunAt) { }

    private FileParseUnitBatchResult batch(List<Execution> results) {
        var waiting = results.stream().filter(result -> result.nextRunAt() != null).toList();
        if (waiting.isEmpty()) return new FileParseUnitBatchResult.Complete(results.stream().map(Execution::unit).toList());
        return new FileParseUnitBatchResult.Pending(results.stream().filter(result -> result.nextRunAt() == null).map(Execution::unit).toList(),
                waiting.stream().map(Execution::unit).toList(), waiting.stream().map(Execution::nextRunAt).max(java.time.Instant::compareTo).orElseThrow());
    }

    private Execution executeOne(FileParseProcessorContext context, FileParseExecutionScope scope,
            long generation, FileParseUnitSnapshot snapshot) {
        return executeOne(context,scope,generation,snapshot,null);
    }
    private Execution executeOne(FileParseProcessorContext context, FileParseExecutionScope scope,
            long generation, FileParseUnitSnapshot snapshot,java.time.Instant tickStop) {
            if (!scope.equals(snapshot.scope())) throw new IllegalArgumentException("unit execution scope mismatch");
            if (snapshot.state() == FileParseUnitSnapshot.State.SUCCEEDED) {
                if (!snapshot.resultDigest().equals(CanonicalJson.sha256Hex(snapshot.result()))) {
                    throw new IllegalStateException("file parse unit result digest mismatch");
                }
                return new Execution(snapshot, null);
            }
            if (snapshot.state() == FileParseUnitSnapshot.State.CANCELLED
                    || snapshot.state() == FileParseUnitSnapshot.State.FAILED && !snapshot.retryable()) {
                throw new FileParseStageExecutionException("FILE_PARSE_UNIT_NOT_RETRYABLE", false);
            }
            FileParseUnitSnapshot lease;
            if (snapshot.state() == FileParseUnitSnapshot.State.WAITING_NODES) {
                var proof = Objects.requireNonNull(snapshot.flowSupervision());
                String actualParent = Objects.toString(context.safeInputs().get("asyncJobId"), null);
                Object actualAttempt = context.safeInputs().get("stageAttempt");
                if (!proof.parentJobId().toString().equals(actualParent) || !(actualAttempt instanceof Number number) || number.intValue() < 1)
                    throw new FileParseStageExecutionException("FILE_PARSE_FLOW_PARENT_CONTEXT_INVALID", false);
                var authority = new FlowExecutionAuthority(generation, proof.flowGeneration(), proof.parentJobId(), proof.executionWindowNo(),
                        proof.deadline(), proof.parentJobId(), number.intValue(), proof.generation(), proof.attempt(), proof.inputDigest(), proof.planDigest(), proof.deadline());
                lease = repository.resumeFlow(new FileParseExecutionUnitRepository.UnitSupervision(snapshot), authority);
            } else {
                lease = repository.claim(scope, snapshot.plan().unitCode(), generation, clock.instant(), clock.instant().plusSeconds(600))
                        .orElseThrow(() -> new FileParseStageExecutionException("FILE_PARSE_UNIT_BUSY", true, clock.instant().plusSeconds(5)));
            }
            try {
                var fencedInputs = new java.util.LinkedHashMap<String,Object>(context.safeInputs());
                if(tickStop!=null && lease.plan().usesFlowHost())fencedInputs.put("_fileParseFlowTickDeadline",tickStop.toString());
                fencedInputs.put("_fileParseUnitId", lease.unitId().toString());
                fencedInputs.put("_fileParseUnitAttempt", lease.attempt());
                fencedInputs.put("_fileParseUnitGeneration", Long.toString(lease.generation()));
                fencedInputs.put("_fileParseUnitPlanDigest", CanonicalJson.sha256Hex(mapper.valueToTree(lease.plan())));
                var storage = context.storageProof() == null
                        || context.stageCode() != io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT
                        ? null : context.storageProof().forClaimedUnit(lease);
                var executionContext = new FileParseProcessorContext(context.tenantId(), context.sourceAppId(), context.requestId(), context.stageCode(),
                        fencedInputs, context.safeParameters(), context.workspace(), context.workspaceWriter(), context.stageReceiptId(), storage);
                var executed = Objects.requireNonNull(executor.execute(snapshot.plan(), executionContext));
                if (executed instanceof FileParseUnitExecutionResult.Failure failure) throw failure.cause();
                if (executed instanceof FileParseUnitExecutionResult.Pending pending) {
                    var suspended = repository.suspendForFlow(lease, pending.flow());
                    return new Execution(suspended.unit(), pending.nextRunAt());
                }
                var result = ((FileParseUnitExecutionResult.Complete) executed).result();
                var values = new java.util.LinkedHashMap<String, Object>(result.safePayload());
                values.put("_fileParseUnitIssues", result.issues());
                var payload = mapper.valueToTree(values);
                String digest = CanonicalJson.sha256Hex(payload);
                if (!repository.complete(lease, payload, digest, result.createdArtifactIds(), clock.instant())) {
                    if (lease.plan().parentUnitCode() != null) {
                        throw new FileParseStageExecutionException("FILE_PARSE_ATTEMPT_STALE", true);
                    }
                    throw new IllegalStateException("file parse unit completion is stale");
                }
                return new Execution(new FileParseUnitSnapshot(lease.unitId(), scope, lease.plan(),
                        FileParseUnitSnapshot.State.SUCCEEDED, generation, lease.attempt(), null,
                        payload, digest, result.createdArtifactIds(), null, false, lease.parentAttempt(), null), null);
            } catch (io.saasforge.fileparsing.application.scheduling.FileParseResourceWait wait) {
                var deferredAt = clock.instant();
                var normalized = wait.withFutureRetry(deferredAt);
                if (lease.flowSupervision() != null) {
                    if (!normalized.nextRunAt().isBefore(lease.flowSupervision().deadline()))
                        throw new FileParseStageExecutionException("FILE_PARSE_FLOW_DEADLINE_EXCEEDED",false);
                    var suspended = repository.suspendForFlow(lease,lease.flowSupervision().flow());
                    return new Execution(suspended.unit(),normalized.nextRunAt());
                }
                if (!repository.defer(lease, normalized.nextRunAt(), deferredAt)) {
                    throw new FileParseStageExecutionException("FILE_PARSE_RESOURCE_WAIT_NOT_RECORDED", true);
                }
                throw normalized;
            } catch (RuntimeException exception) {
                String code = exception instanceof FileParseStageExecutionException && exception.getMessage() != null
                        && exception.getMessage().matches("[A-Z][A-Z0-9_]{1,100}")
                        ? exception.getMessage() : "FILE_PARSE_UNIT_FAILED";
                FileParseUnitFailure failure = FileParseUnitFailure.standard(code,
                        exception instanceof FileParseStageExecutionException stageFailure && stageFailure.retryable());
                if (exception instanceof FileParseUnitFailureException bound && lease.plan().kind() == FileParseUnitKind.STRATEGY) {
                    try {
                        bound.failure().verifyDigest(mapper);
                        bound.failure().evidence().requireFor(lease, mapper);
                        failure = bound.failure();
                    } catch (IllegalArgumentException invalid) {
                        failure = FileParseUnitFailure.standard("FILE_PARSE_CONTENT_EVIDENCE_INVALID", false);
                        exception = new FileParseStageExecutionException(failure.errorCode(), false);
                    }
                }
                try {
                    var diagnostics = exception instanceof io.saasforge.fileparsing.core.flow.FileParseDiagnosticFailure diagnostic
                            && lease.unitId().equals(diagnostic.diagnosticUnitId()) ? diagnostic.diagnosticArtifactIds() : List.<Long>of();
                    boolean saved = repository.fail(lease, failure, diagnostics, clock.instant());
                    if (!saved && failure.evidence() != null)
                        throw new FileParseStageExecutionException("FILE_PARSE_CONTENT_FAILURE_NOT_RECORDED", true);
                } catch (RuntimeException storeFailure) {
                    if (failure.evidence() != null)
                        throw new FileParseStageExecutionException("FILE_PARSE_CONTENT_FAILURE_NOT_RECORDED", true);
                    exception.addSuppressed(storeFailure);
                }
                throw exception;
            }
    }
}
