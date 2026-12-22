package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceWait;
import io.saasforge.fileparsing.application.scheduling.FileParseNativeOcrRecoveryAttempt;
import io.saasforge.fileparsing.core.debug.FileParseDebugOutcome;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Lease;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.debug.FileParseGoldenComparator;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Application worker. Native Job attempt and Case lease are both required at every call and publication. */
public final class FileParseDebugRunExecutor {
    private final FileParseDebugRepository repository;
    private final AsyncJobRepository jobs;
    private final FileParseDebugExecutionOwner owners;
    private final FileParseRuleReplayService replay;
    private final FileParseDebugCompareService compare;
    private final FileParseDebugOutputService outputs;
    private final FileParseDebugEvaluation evaluation;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final Clock clock;
    @FunctionalInterface public interface FlowFinalizer {
        void finish(FileParseDebugRepository.CaseFinalizeLease lease,AsyncJob actualParent);
    }
    @FunctionalInterface public interface FlowStarter {
        java.util.Optional<FileParseDebugRepository.DebugFlowSupervision> start(Lease lease,AsyncJob actualParent);
    }
    public record FlowExecution(FileParseDebugFlowCoordinator coordinator,FlowStarter starter,FlowFinalizer finalizer) {
        public FlowExecution {java.util.Objects.requireNonNull(coordinator);java.util.Objects.requireNonNull(finalizer);}
    }
    private java.util.function.Supplier<FlowExecution> flowExecution=()->null;
    /** Native assembly resolves the complete runtime after all owning configurations have been registered. */
    public FileParseDebugRunExecutor withFlowExecutionSupplier(java.util.function.Supplier<FlowExecution> value) {
        flowExecution=java.util.Objects.requireNonNull(value);return this;
    }
    public FileParseDebugRunExecutor withFlowExecution(FileParseDebugFlowCoordinator coordinator,FlowFinalizer finalizer) {
        return withFlowExecution(coordinator,null,finalizer);
    }
    public FileParseDebugRunExecutor withFlowExecution(FileParseDebugFlowCoordinator coordinator,FlowStarter starter,FlowFinalizer finalizer) {
        var runtime=new FlowExecution(coordinator,starter,finalizer);return withFlowExecutionSupplier(()->runtime);
    }
    public FileParseDebugRunExecutor(FileParseDebugRepository repository, AsyncJobRepository jobs, FileParseDebugExecutionOwner owners,
            FileParseRuleReplayService replay, FileParseDebugCompareService compare, FileParseDebugOutputService outputs,
            FileParseDebugEvaluation evaluation, TransactionTemplate transactions, ObjectMapper json, Clock clock) {
        this.repository=repository; this.jobs=jobs; this.owners=owners; this.replay=replay; this.compare=compare;
        this.outputs=outputs; this.evaluation=evaluation; this.transactions=transactions; this.json=io.saasforge.common.json.JsonContractSupport.strictCopy(json); this.clock=clock;
    }
    public AsyncJobResult execute(AsyncJob claimed) {
        if (claimed.status()!=AsyncJobStatus.RUNNING) throw new IllegalStateException("DEBUG_NATIVE_RUNNING_JOB_REQUIRED");
        var run=requireJob(claimed); var scope=run.scope();
        if (terminal(run)) return AsyncJobResult.success(summary(run));
        if (!run.deadline().isAfter(clock.instant())) {
            fail(run,claimed,"DEBUG_RUN_TIMEOUT"); return AsyncJobResult.permanentFailure("DEBUG_RUN_TIMEOUT");
        }
        var cases=repository.pageRunCases(scope,run.runId(),0,100);
        var nativeFlow=flowExecution.get();
        var flowStarter=nativeFlow==null?null:nativeFlow.starter();
        var flowCoordinator=nativeFlow==null?null:nativeFlow.coordinator();
        var flowFinalizer=nativeFlow==null?null:nativeFlow.finalizer();
        var supervisions=new java.util.LinkedHashMap<Long,FileParseDebugRepository.DebugFlowSupervision>();
        for(var item:cases)if(!List.of(CaseState.PASS,CaseState.FAIL,CaseState.ERROR,CaseState.CANCELLED).contains(item.state()))
            repository.flowSupervision(scope,run.runId(),item.runCaseId()).ifPresent(value -> supervisions.put(item.runCaseId(),value));
        int offset=!supervisions.isEmpty() && !cases.isEmpty()?(int)((claimed.attempts()-1L)%cases.size()):0;
        for (int index=0;index<cases.size();index++) {
            var item=cases.get((offset+index)%cases.size());
            if (List.of(CaseState.PASS,CaseState.FAIL,CaseState.ERROR,CaseState.CANCELLED).contains(item.state())) continue;
            var current=repository.findRun(scope,run.runId()).orElseThrow();
            if (terminal(current)) return AsyncJobResult.success(summary(current));
            requireJob(claimed);
            var supervision=supervisions.get(item.runCaseId());
            if(supervision!=null || item.state()==CaseState.WAITING_NODES || item.state()==CaseState.BLOCKED_UNKNOWN) {
                if(flowCoordinator==null || flowFinalizer==null)throw new IllegalStateException("DEBUG_FLOW_EXECUTION_UNAVAILABLE");
                if(supervision==null)throw new IllegalStateException("DEBUG_FLOW_SUPERVISION_MISSING");
                if(item.state()==CaseState.WAITING_RESOURCE && item.nextRunAt().isAfter(clock.instant()))
                    return AsyncJobResult.rescheduleAtPreservingRetryBudget(item.nextRunAt(),Map.of("runId",run.runId().toString(),"reason","FLOW_FINALIZE_RESOURCE_WAIT"));
                var advanced=flowCoordinator.advance(supervision,claimed);
                if(advanced instanceof FileParseDebugFlowCoordinator.Waiting waiting)
                    return AsyncJobResult.rescheduleAtPreservingRetryBudget(waiting.nextRunAt(),Map.of("runId",run.runId().toString(),
                            "reason","UNKNOWN".equals(waiting.reason())?"FLOW_UNKNOWN":"FLOW_NODES"));
                var finalized=((FileParseDebugFlowCoordinator.Ready)advanced).finalizeLease();
                var finalizeLease=finalized.lease();
                var finalizeExecution=new FileParseDebugExecution(scope,run.runId(),item.runCaseId(),run.asyncJobId(),run.generation(),
                        finalizeLease.attempt(),finalizeLease.runCase().leaseToken(),finalized.parentJobAttempt());
                try { flowFinalizer.finish(finalized,claimed); }
                catch(FileParseResourceWait waiting) {
                    var retry=waiting.withFutureRetry(clock.instant()).nextRunAt();
                    if(!retry.isBefore(run.deadline()))completeError(finalizeExecution,finalizeLease,"DEBUG_RESOURCE_WAIT_EXPIRED");
                    else {
                        transactions.executeWithoutResult(status -> {
                            owners.lockActive(finalizeExecution);
                            if(!repository.deferCase(finalizeLease,retry,clock.instant()))throw new IllegalStateException("DEBUG_DEFER_FENCE_CHANGED");
                        });
                        return AsyncJobResult.rescheduleAtPreservingRetryBudget(retry,Map.of("runId",run.runId().toString(),"reason","FLOW_FINALIZE_RESOURCE_WAIT"));
                    }
                } catch(RuntimeException failed) { completeError(finalizeExecution,finalizeLease,safeCode(failed)); }
                var nextFrontier=repository.flowSupervision(scope,run.runId(),item.runCaseId());
                if(nextFrontier.isPresent() && nextFrontier.orElseThrow().executionWindowNo()>supervision.executionWindowNo())
                    return AsyncJobResult.rescheduleAtPreservingRetryBudget(clock.instant().plusSeconds(2),
                            Map.of("runId",run.runId().toString(),"reason","FLOW_NODES"));
                continue;
            }
            var acquired=repository.claimCase(scope,run.runId(),item.runCaseId(),run.generation(),clock.instant(),run.deadline(),claimed.attempts());
            if (acquired.isEmpty()) continue;
            var lease=acquired.get();
            var execution=new FileParseDebugExecution(scope,run.runId(),item.runCaseId(),run.asyncJobId(),run.generation(),lease.attempt(),lease.runCase().leaseToken(),claimed.attempts());
            try {
                if(flowStarter!=null) {
                    var opened=flowStarter.start(lease,claimed);
                    if(opened.isPresent())return AsyncJobResult.rescheduleAtPreservingRetryBudget(clock.instant().plusSeconds(1),
                            Map.of("runId",run.runId().toString(),"reason","FLOW_NODES"));
                }
                evaluate(run,execution,lease);
            }
            catch (FileParseResourceWait waiting) {
                var retry=waiting.withFutureRetry(clock.instant()).nextRunAt();
                if (!retry.isBefore(run.deadline())) {
                    completeError(execution,lease,"DEBUG_RESOURCE_WAIT_EXPIRED");
                } else transactions.executeWithoutResult(status -> {
                    owners.lockActive(execution);
                    if (!repository.deferCase(lease,retry,clock.instant())) throw new IllegalStateException("DEBUG_DEFER_FENCE_CHANGED");
                });
            } catch (RuntimeException failed) {
                if (failed instanceof FileParseStageExecutionException writeback && writeback.retryable()
                        && FileParseNativeOcrRecoveryAttempt.WRITEBACK_FAILED.equals(writeback.getMessage())) {
                    var retry = clock.instant().plusSeconds(1);
                    if (retry.isBefore(run.deadline())) {
                        transactions.executeWithoutResult(status -> {
                            owners.lockActive(execution);
                            if (!repository.deferCase(lease,retry,clock.instant())) throw new IllegalStateException("DEBUG_DEFER_FENCE_CHANGED");
                        });
                        continue;
                    }
                }
                try { completeError(execution,lease,safeCode(failed)); }
                catch (FileParseStageExecutionException stale) {
                    var latest=repository.findRun(scope,run.runId()).orElseThrow();
                    if (terminal(latest)) return AsyncJobResult.success(summary(latest));
                    if (!latest.deadline().isAfter(clock.instant())) { fail(latest,claimed,"DEBUG_RUN_TIMEOUT"); return AsyncJobResult.permanentFailure("DEBUG_RUN_TIMEOUT"); }
                    throw stale;
                }
            }
        }
        var current=repository.findRun(scope,run.runId()).orElseThrow();
        if (terminal(current)) return AsyncJobResult.success(summary(current));
        requireJob(claimed);
        if (repository.finish(scope,run.runId(),run.generation(),clock.instant()))
            return AsyncJobResult.success(summary(repository.findRun(scope,run.runId()).orElseThrow()));
        repository.markWaiting(scope,run.runId(),run.generation(),clock.instant());
        var remaining=repository.pageRunCases(scope,run.runId(),0,100);
        Instant next=remaining.stream().filter(item -> item.state()==CaseState.WAITING_RESOURCE).map(item -> item.nextRunAt()).min(Instant::compareTo)
                .orElseGet(() -> remaining.stream().filter(item -> item.state()==CaseState.RUNNING).map(item -> item.leaseUntil()).min(Instant::compareTo).orElse(clock.instant().plusSeconds(1)));
        if (!next.isBefore(run.deadline())) { fail(run,claimed,"DEBUG_RUN_TIMEOUT"); return AsyncJobResult.permanentFailure("DEBUG_RUN_TIMEOUT"); }
        if (!next.isAfter(clock.instant())) next=clock.instant().plusSeconds(1);
        return AsyncJobResult.rescheduleAtPreservingRetryBudget(next,Map.of("runId",run.runId().toString(),"reason","RESOURCE_WAIT"));
    }
    private void evaluate(Run run,FileParseDebugExecution execution,Lease lease) {
        owners.requireActive(execution);
        var revision=repository.findRevision(run.scope(),lease.runCase().revisionId()).orElseThrow();
        var selected=FileParseDebugPlan.frozenCase(run,lease.runCase(),revision);
        if(selected.plans().stream().flatMap(plan -> plan.target().definition().stages().stream()).anyMatch(stage -> !stage.skipped() && stage.frozenFlow()!=null))
            throw new FileParseStageExecutionException("DEBUG_FLOW_EXECUTION_UNAVAILABLE",false);
        var expected=json.readTree(outputs.readExpected(execution,FileParseDebugRunService.MAXIMUM_BYTES));
        var outcomes=new EnumMap<FileParseDebugPlan.Side,FileParseDebugOutcome>(FileParseDebugPlan.Side.class);
        FileParseResourceWait waiting=null; RuntimeException error=null;
        for (var plan:selected.plans()) {
            try { outcomes.put(plan.side(),run.mode()==Mode.RULE_REPLAY ? replay.execute(execution,plan.selection()) : compare.execute(execution,plan.selection())); }
            catch (FileParseResourceWait deferred) { waiting=deferred; }
            catch (RuntimeException failure) { if(error==null || !"DEBUG_OCR_OUTCOME_UNKNOWN".equals(safeCode(error))) error=failure; }
        }
        if (error!=null) throw error;
        if (waiting!=null) {
            if (outcomes.values().stream().anyMatch(outcome -> outcome.issues().stream().anyMatch(FileParseDebugOutcome.Issue::blocking))) {
                completeError(execution,lease,outcomes.values().stream().flatMap(outcome -> outcome.issues().stream()).filter(FileParseDebugOutcome.Issue::blocking).findFirst().orElseThrow().code()); return;
            }
            throw waiting;
        }
        var result=evaluation.evaluate(expected,revision.assertions(),outcomes.get(FileParseDebugPlan.Side.BASELINE),outcomes.get(FileParseDebugPlan.Side.CANDIDATE));
        int maximum=selected.plans().stream().map(io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan::parse)
                .mapToInt(plan -> plan.limits().maximumBytes()).min().orElseThrow();
        var prepared=outputs.prepare(execution,json.writeValueAsBytes(result.output()),json.writeValueAsBytes(result.diff()),maximum);
        outputs.publish(prepared,CaseState.valueOf(result.status().name()),result.errorCode(),() -> { });
    }
    private void completeError(FileParseDebugExecution execution,Lease lease,String code) {
        transactions.executeWithoutResult(status -> {
            owners.lockActive(execution);
            if (!repository.completeCase(lease,CaseState.ERROR,null,null,null,null,0,code,clock.instant()))
                throw new IllegalStateException("DEBUG_ERROR_FENCE_CHANGED");
        });
    }
    /** Native scheduler reconciliation repairs a lost terminal hook, without source IO or provider replay. */
    public long reconcile(long after,int limit) {
        var batch=repository.pendingConvergence(after,Math.min(500,limit));
        if (batch.isEmpty()) return 0;
        for (var reference:batch) {
            var job=jobs.findById(reference.scope().tenantId(),reference.scope().sourceAppId(),reference.asyncJobId()).orElse(null);
            if (job!=null && List.of(AsyncJobStatus.FAILED,AsyncJobStatus.TIMEOUT,AsyncJobStatus.CANCELLED).contains(job.status())) converge(job);
        }
        return batch.getLast().runId();
    }
    /** Called by native persisted Job terminal hooks. SYSTEM origin is the actual Job, never requestedBy as executor. */
    public void converge(AsyncJob job) {
        if (!FileParseDebugExecutionOwner.JOB_TYPE.equals(job.jobType())) return;
        var run=requireJob(job);
        if (terminal(run)) return;
        if (!List.of(AsyncJobStatus.FAILED,AsyncJobStatus.TIMEOUT,AsyncJobStatus.CANCELLED).contains(job.status())) return;
        fail(run,job,job.status()==AsyncJobStatus.TIMEOUT ? "DEBUG_RUN_TIMEOUT" : "DEBUG_JOB_"+job.status().name());
    }
    private void fail(Run run,AsyncJob expected,String code) {
        transactions.executeWithoutResult(status -> {
            repository.lockRun(run.scope(),run.runId()).orElseThrow();
            var actual=jobs.findByIdForUpdate(run.scope().tenantId(),run.scope().sourceAppId(),run.asyncJobId()).orElseThrow();
            if (actual.attempts()!=expected.attempts() || actual.status()!=expected.status()) throw new IllegalStateException("DEBUG_NATIVE_JOB_FENCE_CHANGED");
            repository.failRun(run.scope(),run.runId(),run.generation(),actual.jobId(),code,clock.instant());
        });
    }
    private Run requireJob(AsyncJob claimed) { return owners.requireParent(claimed); }
    private static String safeCode(RuntimeException error) {
        String value=error.getMessage();
        if (error instanceof FileParseStageExecutionException && value!=null && value.matches("[A-Z][A-Z0-9_]{0,127}")) return value;
        return error instanceof SecurityException ? "DEBUG_ACCESS_DENIED" : "DEBUG_EXECUTION_FAILED";
    }
    private static boolean terminal(Run run) { return List.of(RunState.COMPLETED,RunState.ERROR,RunState.CANCELLED).contains(run.state()); }
    private static Map<String,Object> summary(Run run) { return Map.of("runId",run.runId().toString(),"state",run.state().name(),"passCount",run.passCount(),"failCount",run.failCount(),"errorCount",run.errorCount(),"cancelledCount",run.cancelledCount()); }
}
