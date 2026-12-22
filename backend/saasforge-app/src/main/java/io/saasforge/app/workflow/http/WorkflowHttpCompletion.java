package io.saasforge.app.workflow.http;

import io.saasforge.app.workflow.application.ScheduleWorkflowGraphExecutionCommand;
import io.saasforge.app.workflow.application.WorkflowGraphExecutionScheduler;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.runtime.WorkflowSignalService;
import io.saasforge.workflow.core.signal.WorkflowSignalMessage;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

final class WorkflowHttpCompletion implements AsyncJobHook, AsyncJobReconciliationContributor {
    private static final Logger LOG = LoggerFactory.getLogger(WorkflowHttpCompletion.class);
    private static final Set<AsyncJobStatus> TERMINAL =
            Set.of(AsyncJobStatus.SUCCEEDED, AsyncJobStatus.FAILED, AsyncJobStatus.TIMEOUT, AsyncJobStatus.CANCELLED);

    private final WorkflowHttpJobStore bindings;
    private final AsyncJobRepository jobs;
    private final WorkflowSignalService signals;
    private final WorkflowInstanceRepository instances;
    private final WorkflowGraphExecutionScheduler scheduler;
    private final Clock clock;
    private final TransactionTemplate transactions;

    WorkflowHttpCompletion(WorkflowHttpJobStore bindings, AsyncJobRepository jobs, WorkflowSignalService signals,
            WorkflowInstanceRepository instances, WorkflowGraphExecutionScheduler scheduler, Clock clock,
            PlatformTransactionManager transactionManager) {
        this.bindings = bindings;
        this.jobs = jobs;
        this.signals = signals;
        this.instances = instances;
        this.scheduler = scheduler;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override public void onSucceeded(AsyncJob job) { afterJobCommit(job); }
    @Override public void onFailed(AsyncJob job) { afterJobCommit(job); }
    @Override public void onCancelled(AsyncJob job) { afterJobCommit(job); }

    private void afterJobCommit(AsyncJob job) {
        if (!WorkflowHttpJobHandler.JOB_TYPE.equals(job.jobType()) || !TERMINAL.contains(job.status())) { return; }
        var key = WorkflowHttpExecutionAuthority.key(job);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { deliver(key); }
            });
        } else {
            deliver(key);
        }
    }

    @Override
    public void reconcile(int limit) {
        if (limit > 0) { bindings.terminalUnsettled(limit).forEach(this::deliver); }
    }

    private void deliver(WorkflowHttpJobStore.Key key) {
        try {
            transactions.executeWithoutResult(status -> {
                var owner = bindings.find(key).orElse(null);
                if (owner == null || owner.settledAt() != null) { return; }
                var instance = instances.findByIdForUpdate(key.appId(), key.tenantId(), owner.instanceId()).orElse(null);
                if (instance == null) { return; }
                // Use the Workflow lock order and serialize settlement with the header witness.
                var binding = bindings.findForUpdate(key).orElse(null);
                if (binding == null || binding.settledAt() != null) { return; }
                // The original terminal Job is immutable. Its read does not acquire a Job lock.
                var job = jobs.findById(key.tenantId(), key.appId(), key.jobId()).orElse(null);
                if (job == null || !TERMINAL.contains(job.status()) || job.finishedAt() == null) { return; }
                WorkflowHttpExecutionAuthority.requireBoundJob(binding, job);
                // A timely transport observation may still be entering its persistence transaction.
                if (instance.status() == WorkflowInstanceStatus.ACTIVE && job.status() == AsyncJobStatus.TIMEOUT
                        && job.cancellationRequestedAt() == null && binding.dispatchedAt() != null
                        && binding.headers() == null && bindings.timeoutReceiptWindowOpen(job.finishedAt())) { return; }
                var projection = project(job, binding);
                var result = projection.payload();
                String safeCode = (String) result.get("outcome");
                var outcome = switch (safeCode) {
                    case WorkflowHttpJobHandler.SUCCEEDED -> WorkflowSignalService.OwnedOutcome.SUCCEEDED;
                    case WorkflowHttpJobHandler.UNKNOWN -> WorkflowSignalService.OwnedOutcome.UNKNOWN;
                    default -> WorkflowSignalService.OwnedOutcome.FAILED;
                };
                String messageId = "workflow-http-job:" + key.jobId() + ":" + job.attempts();
                var message = new WorkflowSignalMessage(key.appId(), key.tenantId(), WorkflowHttpNode.ownedSignalType(),
                        binding.correlation(), messageId, result, projection.occurredAt());
                boolean completed = signals.completeOwned(message, binding.instanceId(), binding.subscriptionId(),
                        binding.nodeRunId(), binding.attemptId(), binding.fence(), outcome, safeCode);
                bindings.settle(key, clock.instant());
                if (completed) {
                    scheduler.schedule(new ScheduleWorkflowGraphExecutionCommand(key.tenantId(), key.appId(),
                            binding.instanceId(), "HTTP_SIGNAL_CONSUMED", messageId, PrincipalType.SYSTEM, null,
                            "async-job:" + key.jobId()));
                }
            });
        } catch (RuntimeException failure) {
            // A missed signal must not let the AsyncJob hook replace or replay the original result.
            LOG.warn("workflowHttpSignalDeferred appId={} tenantId={} jobId={} errorType={}",
                    key.appId(), key.tenantId(), key.jobId(), failure.getClass().getSimpleName());
        }
    }

    private record Projection(Map<String, Object> payload, Instant occurredAt) { }

    private static Projection project(AsyncJob job, WorkflowHttpJobStore.Binding binding) {
        var result = job.resultPayload();
        var safe = new LinkedHashMap<String, Object>();
        var outcome = WorkflowHttpJobHandler.NOT_SENT;
        var occurredAt = job.finishedAt();
        if (binding.dispatchedAt() != null) {
            var declared = result.get("outcome");
            outcome = WorkflowHttpJobHandler.UNKNOWN;
            boolean cancelled = job.status() == AsyncJobStatus.CANCELLED || job.cancellationRequestedAt() != null;
            boolean timelyJobResult = !cancelled && !job.finishedAt().isAfter(binding.deadline())
                    && ((job.status() == AsyncJobStatus.SUCCEEDED && WorkflowHttpJobHandler.SUCCEEDED.equals(declared))
                    || (job.status() == AsyncJobStatus.FAILED && WorkflowHttpJobHandler.HTTP_REJECTED.equals(declared)));
            var headers = cancelled ? null : binding.headers();
            if (headers != null) {
                occurredAt = headers.observedAt();
                outcome = WorkflowHttpJobHandler.successfulStatus(headers.statusCode())
                        ? WorkflowHttpJobHandler.SUCCEEDED : WorkflowHttpJobHandler.HTTP_REJECTED;
                safe.put("statusCode", headers.statusCode());
            } else if (timelyJobResult) {
                // Historical Jobs can have a timely terminal result without a separate header witness.
                outcome = (String) declared;
                if (result.get("statusCode") instanceof Number status && status.intValue() >= 100 && status.intValue() <= 599) {
                    safe.put("statusCode", status.intValue());
                }
            }
            if (timelyJobResult && outcome.equals(declared)
                    && (headers == null || result.get("statusCode") instanceof Number status && status.intValue() == headers.statusCode())) {
                if (result.get("durationMillis") instanceof Number duration
                        && duration.longValue() >= 0 && duration.longValue() <= Integer.MAX_VALUE) {
                    safe.put("durationMillis", duration.intValue());
                }
                if (result.get("responseDigest") instanceof String digest && digest.matches("[0-9a-f]{64}")) {
                    safe.put("responseDigest", digest);
                }
            }
        }
        safe.put("outcome", outcome);
        return new Projection(Map.copyOf(safe), occurredAt);
    }
}
