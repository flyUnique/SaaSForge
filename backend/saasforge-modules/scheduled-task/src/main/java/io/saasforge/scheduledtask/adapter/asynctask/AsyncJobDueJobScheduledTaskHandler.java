package io.saasforge.scheduledtask.adapter.asynctask;

import io.saasforge.security.ExecutionScope;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.asynctask.core.AsyncJobSchedulerRunSummary;
import io.saasforge.scheduledtask.autoconfigure.ScheduledTaskRuntimeProperties;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionDescriptor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDirectResult;
import io.saasforge.scheduledtask.core.service.ScheduledTaskExecutionContext;
import io.saasforge.scheduledtask.port.ScheduledTaskHandler;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class AsyncJobDueJobScheduledTaskHandler implements ScheduledTaskHandler {

    public static final String HANDLER_KEY = "async-job-due-job-scanner";
    public static final String TASK_CODE = "async-job-due-job-scanner";

    private final AsyncJobScheduler scheduler;
    private final ScheduledTaskRuntimeProperties.AsyncJobScanner properties;

    public AsyncJobDueJobScheduledTaskHandler(
            AsyncJobScheduler scheduler,
            ScheduledTaskRuntimeProperties properties
    ) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null").getAsyncJobScanner();
    }

    @Override
    public ExecutionScope executionScope() {
        return ExecutionScope.PLATFORM;
    }

    @Override
    public String handlerKey() {
        return HANDLER_KEY;
    }

    @Override
    public ScheduledTaskDefinitionDescriptor definition() {
        return new ScheduledTaskDefinitionDescriptor(
                TASK_CODE,
                "异步任务到期扫描",
                ScheduledTaskSource.CODE_REGISTERED,
                HANDLER_KEY,
                ScheduledTaskExecutionMode.DIRECT,
                ScheduledTaskScheduleType.FIXED_DELAY,
                null,
                properties.getFixedDelay(),
                properties.getTimezone(),
                Map.of(),
                Map.of("maxJobsPerRun", properties.getMaxJobsPerRun()),
                false
        );
    }

    @Override
    public Set<ScheduledTaskExecutionMode> supportedExecutionModes() {
        return Set.of(ScheduledTaskExecutionMode.DIRECT);
    }

    @Override
    public int defaultMaxAttempts() {
        return 1;
    }

    @Override
    public Duration defaultTimeout() {
        return properties.getTimeout();
    }

    @Override
    public ScheduledTaskDirectResult executeDirect(ScheduledTaskExecutionContext context) {
        int maxJobsPerRun = maxJobsPerRun(context.payload());
        AsyncJobSchedulerRunSummary summary = scheduler.runDueJobsWithSummary(maxJobsPerRun);
        Map<String, Object> resultSummary = new LinkedHashMap<>();
        resultSummary.put("maxJobsPerRun", maxJobsPerRun);
        resultSummary.put("processedJobs", summary.processedJobs());
        resultSummary.put("timedOutWaitingInputJobs", summary.timedOutWaitingInputJobs());
        resultSummary.put("timedOutWaitingCallbackJobs", summary.timedOutWaitingCallbackJobs());
        resultSummary.put("timedOutRunningJobs", summary.timedOutRunningJobs());
        resultSummary.put("timedOutQueuedJobs", summary.timedOutQueuedJobs());
        resultSummary.put("dispatchedRunnableJobs", summary.dispatchedRunnableJobs());
        resultSummary.put("executedRunnableJobs", summary.executedRunnableJobs());
        return new ScheduledTaskDirectResult(resultSummary);
    }

    private int maxJobsPerRun(Map<String, Object> payload) {
        if (!payload.containsKey("maxJobsPerRun")) {
            return properties.getMaxJobsPerRun();
        }
        Object configured = payload.get("maxJobsPerRun");
        if (configured instanceof Integer value && value > 0) {
            return value;
        }
        throw new IllegalArgumentException("maxJobsPerRun must be a positive JSON integer");
    }
}
