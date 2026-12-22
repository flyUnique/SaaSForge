package io.saasforge.retention.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.retention.adapter.asynctask.DataRetentionAsyncJobHandler;
import io.saasforge.retention.core.RetentionRunRequest;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.ExecutionScope;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class RetentionRunService {

    private static final Duration JOB_TIMEOUT = Duration.ofMinutes(30);

    private final AsyncJobService jobs;
    private final RetentionPolicyRegistry policies;

    public RetentionRunService(AsyncJobService jobs, RetentionPolicyRegistry policies) {
        this.jobs = Objects.requireNonNull(jobs, "jobs must not be null");
        this.policies = Objects.requireNonNull(policies, "policies must not be null");
    }

    public Long submit(SecurityContext context, RetentionRunRequest request) {
        SecurityContext trusted = Objects.requireNonNull(context, "context must not be null");
        DataRetentionAccess.requireExecute(trusted);
        Objects.requireNonNull(request, "request must not be null");
        policies.selected(request.targetCodes());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("dryRun", request.dryRun());
        if (!request.targetCodes().isEmpty()) {
            payload.put("targetCodes", request.targetCodes().stream().sorted().toList());
        }
        AsyncJob job = jobs.submit(
                new SubmitAsyncJobCommand(
                        trusted.tenantId(),
                        null,
                        DataRetentionAsyncJobHandler.JOB_TYPE,
                        "data_retention",
                        "platform",
                        Map.copyOf(payload),
                        3,
                        null,
                        AsyncJobTriggerMode.SCHEDULED,
                        0,
                        JOB_TIMEOUT,
                        null,
                        false,
                        ExecutionScope.PLATFORM
                ),
                new AsyncJobRequester(trusted.actor().actorType(), trusted.actor().actorId())
        );
        return job.jobId();
    }
}
