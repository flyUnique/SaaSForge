package io.saasforge.app.workflow.application;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.common.crypto.Sha256Digests;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public class AsyncTaskWorkflowGraphExecutionScheduler implements WorkflowGraphExecutionScheduler {

    public static final String JOB_TYPE = "workflow_graph_execute_ready";
    public static final String BIZ_TYPE = "workflow_run";
    public static final int DEFAULT_MAX_EXECUTIONS = 50;
    public static final int MAX_ATTEMPTS = 3;

    private final AsyncJobService jobService;

    public AsyncTaskWorkflowGraphExecutionScheduler(AsyncJobService jobService) {
        this.jobService = Objects.requireNonNull(jobService, "jobService must not be null");
    }

    @Override
    public void schedule(ScheduleWorkflowGraphExecutionCommand command) {
        ScheduleWorkflowGraphExecutionCommand requiredCommand = Objects.requireNonNull(
                command,
                "command must not be null"
        );
        Map<String, Object> payload = new LinkedHashMap<>(Map.of(
                "workflowInstanceId", String.valueOf(requiredCommand.workflowInstanceId()),
                "maxExecutions", DEFAULT_MAX_EXECUTIONS,
                "triggerReason", requiredCommand.triggerReason(),
                "triggerKey", requiredCommand.triggerKey()));
        if (requiredCommand.executionReference() != null) {
            payload.put("executionReference", requiredCommand.executionReference());
        }
        jobService.submitOrGet(
                new SubmitAsyncJobCommand(
                        requiredCommand.tenantId(),
                        requiredCommand.sourceAppId(),
                        JOB_TYPE,
                        BIZ_TYPE,
                        String.valueOf(requiredCommand.workflowInstanceId()),
                        payload,
                        MAX_ATTEMPTS,
                        idempotencyKey(requiredCommand),
                        AsyncJobTriggerMode.THREAD,
                        0,
                        Duration.ofMinutes(10),
                        requiredCommand.nextRunAt(),
                        true
                ),
                new AsyncJobRequester(requiredCommand.requestedByType(), requiredCommand.requestedById())
        );
    }

    private String idempotencyKey(ScheduleWorkflowGraphExecutionCommand command) {
        String trigger = command.triggerReason() + ":" + command.triggerKey();
        return "workflow-graph-exec:"
                + command.tenantId() + ":"
                + command.sourceAppId() + ":"
                + command.workflowInstanceId() + ":"
                + Sha256Digests.bytes(trigger.getBytes(StandardCharsets.UTF_8));
    }
}
