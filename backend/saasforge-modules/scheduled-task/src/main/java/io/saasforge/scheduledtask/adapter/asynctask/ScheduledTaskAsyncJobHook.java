package io.saasforge.scheduledtask.adapter.asynctask;

import io.saasforge.security.ExecutionScope;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public final class ScheduledTaskAsyncJobHook implements AsyncJobHook {

    public static final String SCHEDULED_TASK_BIZ_TYPE = "scheduled_task";

    private final ScheduledTaskTriggerRecordRepository triggerRecords;
    private final Clock clock;

    public ScheduledTaskAsyncJobHook(ScheduledTaskTriggerRecordRepository triggerRecords, Clock clock) {
        this.triggerRecords = Objects.requireNonNull(triggerRecords, "triggerRecords must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public void onSucceeded(AsyncJob job) {
        complete(job, true);
    }

    @Override
    public void onFailed(AsyncJob job) {
        complete(job, false);
    }

    private void complete(AsyncJob job, boolean succeeded) {
        Objects.requireNonNull(job, "job must not be null");
        if (!SCHEDULED_TASK_BIZ_TYPE.equals(job.bizType())) {
            return;
        }
        java.util.List<ScheduledTaskTriggerRecord> records = job.executionScope() == ExecutionScope.PLATFORM
                ? triggerRecords.findRunningPlatformByAsyncJobId(job.tenantId(), job.jobId())
                : triggerRecords.findRunningByAsyncJobId(job.tenantId(), job.sourceAppId(), job.jobId());
        for (ScheduledTaskTriggerRecord record : records) {
            long expectedVersionNo = record.versionNo();
            if (succeeded) {
                record.markSucceeded(job.resultPayload(), finishTime(job));
            } else {
                record.markFailed(
                        "SCHEDULED_TASK_ASYNC_JOB_FAILED",
                        job.lastError(),
                        resultSummary(job),
                        finishTime(job)
                );
            }
            triggerRecords.updateIfVersionMatches(record, expectedVersionNo);
        }
    }

    private Map<String, Object> resultSummary(AsyncJob job) {
        return job.resultPayload().isEmpty()
                ? Map.of("asyncJobId", job.jobId())
                : job.resultPayload();
    }

    private Instant finishTime(AsyncJob job) {
        return job.finishedAt() == null ? clock.instant() : job.finishedAt();
    }
}
