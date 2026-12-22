package io.saasforge.app.agent.workflow;

import io.saasforge.agent.adapter.asynctask.AgentRunAsyncJobSubmission;
import io.saasforge.agent.core.run.AgentRunJobConstants;
import io.saasforge.app.workflow.application.ScheduleWorkflowGraphExecutionCommand;
import io.saasforge.app.workflow.application.WorkflowGraphExecutionScheduler;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.runtime.WorkflowSignalService;
import io.saasforge.workflow.core.signal.WorkflowSignalMessage;
import io.saasforge.workflow.port.WorkflowRuntimeTransactions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class AgentWorkflowRunSignalHook implements AsyncJobHook {

    private static final Logger log = LoggerFactory.getLogger(AgentWorkflowRunSignalHook.class);

    private final WorkflowSignalService signals;
    private final WorkflowGraphExecutionScheduler scheduler;
    private final WorkflowRuntimeTransactions transactions;

    public AgentWorkflowRunSignalHook(
            WorkflowSignalService signals,
            WorkflowGraphExecutionScheduler scheduler
    ) {
        this(signals, scheduler, WorkflowRuntimeTransactions.direct());
    }

    public AgentWorkflowRunSignalHook(
            WorkflowSignalService signals,
            WorkflowGraphExecutionScheduler scheduler,
            WorkflowRuntimeTransactions transactions
    ) {
        this.signals = Objects.requireNonNull(signals, "signals must not be null");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
    }

    @Override
    public void onSucceeded(AsyncJob job) {
        publishIfAgentTerminalJob(job, AsyncJobStatus.SUCCEEDED);
    }

    @Override
    public void onFailed(AsyncJob job) {
        if (job == null || (job.status() != AsyncJobStatus.FAILED && job.status() != AsyncJobStatus.TIMEOUT)) {
            return;
        }
        publishIfAgentTerminalJob(job, job.status());
    }

    @Override
    public void onCancelled(AsyncJob job) {
        if (job == null || job.status() != AsyncJobStatus.CANCELLED) {
            return;
        }
        publishIfAgentTerminalJob(job, AsyncJobStatus.CANCELLED);
    }

    private void publishIfAgentTerminalJob(AsyncJob job, AsyncJobStatus expectedStatus) {
        workflowAgentJob(job, expectedStatus).ifPresent(agentJob -> {
            String messageId = messageId(agentJob.runId(), job);
            WorkflowSignalMessage message = new WorkflowSignalMessage(
                    job.sourceAppId(),
                    job.tenantId(),
                    AgentWorkflowNodeExecutorResolver.AGENT_RUN_COMPLETED_SIGNAL,
                    agentJob.runId().toString(),
                    messageId,
                    signalPayload(agentJob.runId(), job),
                    occurredAt(job)
            );
            try {
                transactions.required(() -> {
                    signals.receiveSignal(message);
                    WorkflowInstance instance = signals.consumeSignal(
                            job.tenantId(),
                            agentJob.workflowInstanceId(),
                            message.signalType(),
                            message.correlationKey(),
                            message.messageId()
                    );
                    scheduleNextGraphExecution(job, agentJob, instance, messageId);
                    return null;
                });
            } catch (RuntimeException exception) {
                log.warn(
                        "agentWorkflowRunSignalHook action=PUBLISH_FAILED tenantId={} sourceAppId={} runId={} asyncJobId={}",
                        job.tenantId(),
                        job.sourceAppId(),
                        agentJob.runId(),
                        job.jobId(),
                        exception
                );
                throw exception;
            }
        });
    }

    private Optional<WorkflowAgentJob> workflowAgentJob(AsyncJob job, AsyncJobStatus expectedStatus) {
        if (job == null || job.status() != expectedStatus) {
            return Optional.empty();
        }
        if (!AgentRunJobConstants.JOB_TYPE.equals(job.jobType())
                || !AgentRunJobConstants.BIZ_TYPE.equals(job.bizType())) {
            return Optional.empty();
        }
        Map<String, Object> metadata;
        try {
            metadata = AgentRunAsyncJobSubmission.metadata(job.payload());
        } catch (RuntimeException exception) {
            log.warn(
                    "agentWorkflowRunSignalHook action=INVALID_AGENT_JOB_METADATA tenantId={} sourceAppId={} asyncJobId={}",
                    job.tenantId(),
                    job.sourceAppId(),
                    job.jobId(),
                    exception
            );
            return Optional.empty();
        }
        if (!isWorkflowOrigin(metadata)) {
            return Optional.empty();
        }
        try {
            Long runId = AgentRunAsyncJobSubmission.parseRunId(job.payload());
            if (!runId.toString().equals(job.bizId())) {
                throw new IllegalArgumentException("workflow agent job bizId must match runId");
            }
            return Optional.of(new WorkflowAgentJob(
                    runId,
                    positiveLongMetadata(metadata, "workflowInstanceId"),
                    positiveLongMetadata(metadata, "workflowNodeRunId"),
                    textMetadata(metadata, "workflowNodeKey"),
                    positiveIntMetadata(metadata, "workflowAttemptNo")
            ));
        } catch (RuntimeException exception) {
            log.warn(
                    "agentWorkflowRunSignalHook action=INVALID_AGENT_JOB tenantId={} sourceAppId={} asyncJobId={}",
                    job.tenantId(),
                    job.sourceAppId(),
                    job.jobId(),
                    exception
            );
            throw exception;
        }
    }

    private static Map<String, Object> signalPayload(Long runId, AsyncJob job) {
        if (job.resultPayload().containsKey("runId")
                && !runId.equals(LongValueContract.positiveString(job.resultPayload().get("runId"),
                        "workflow agent result runId"))) {
            throw new IllegalArgumentException("workflow agent result runId must match the accepted runId");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("runId", runId.toString());
        payload.put("runStatus", terminalRunStatus(job));
        payload.putAll(job.resultPayload());
        payload.put("asyncJobId", job.jobId().toString());
        payload.put("asyncJobStatus", job.status().name());
        return Map.copyOf(payload);
    }

    private static String terminalRunStatus(AsyncJob job) {
        Object status = job.resultPayload().get("runStatus");
        if (status instanceof String text && !text.isBlank()) {
            return text;
        }
        if (job.status() == AsyncJobStatus.TIMEOUT) {
            return "EXPIRED";
        }
        if (job.status() == AsyncJobStatus.CANCELLED) {
            return "CANCELLED";
        }
        return "FAILED";
    }

    private static boolean isWorkflowOrigin(Map<String, Object> metadata) {
        Object origin = metadata.get("origin");
        return origin instanceof String text && "WORKFLOW".equals(text);
    }

    private static Long positiveLongMetadata(Map<String, Object> metadata, String field) {
        return LongValueContract.positiveString(metadata.get(field), "workflow agent metadata " + field);
    }

    private static int positiveIntMetadata(Map<String, Object> metadata, String field) {
        long value = positiveLongMetadata(metadata, field);
        if (value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("workflow agent metadata " + field + " must fit int");
        }
        return Math.toIntExact(value);
    }

    private static String textMetadata(Map<String, Object> metadata, String field) {
        Object value = metadata.get(field);
        if (value instanceof String text && !text.isBlank()) {
            return text;
        }
        throw new IllegalArgumentException("workflow agent metadata " + field + " must be text");
    }

    private static Instant occurredAt(AsyncJob job) {
        if (job.finishedAt() != null) {
            return job.finishedAt();
        }
        return job.updatedAt();
    }

    private static String messageId(Long runId, AsyncJob job) {
        return "agent-run:%d:async-job:%d:%s".formatted(runId, job.jobId(), job.status().name());
    }

    private void scheduleNextGraphExecution(
            AsyncJob job,
            WorkflowAgentJob agentJob,
            WorkflowInstance instance,
            String messageId
    ) {
        if (instance == null
                || !job.tenantId().equals(instance.tenantId())
                || !job.sourceAppId().equals(instance.sourceAppId())
                || !agentJob.workflowInstanceId().equals(instance.instanceId())) {
            throw new IllegalStateException("workflow instance identity must match the accepted agent job");
        }
        if (instance.status() != WorkflowInstanceStatus.ACTIVE) {
            return;
        }
        scheduler.schedule(new ScheduleWorkflowGraphExecutionCommand(
                instance.tenantId(),
                instance.sourceAppId(),
                instance.instanceId(),
                "AGENT_RUN_SIGNAL_CONSUMED",
                messageId,
                job.requestedBy().actorType(),
                job.requestedBy().actorId(),
                job.requestedBy().actorId() == null ? "async-job:" + job.jobId() : null
        ));
    }

    private record WorkflowAgentJob(
            Long runId,
            Long workflowInstanceId,
            Long workflowNodeRunId,
            String workflowNodeKey,
            int workflowAttemptNo
    ) {
    }
}
