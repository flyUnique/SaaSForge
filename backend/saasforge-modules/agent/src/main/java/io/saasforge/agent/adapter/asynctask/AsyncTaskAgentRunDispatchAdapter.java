package io.saasforge.agent.adapter.asynctask;

import io.saasforge.agent.port.execution.AgentRunDispatchPort;
import io.saasforge.agent.port.execution.AgentRunDispatchRequest;
import io.saasforge.agent.port.execution.AgentRunDispatchResult;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;

import java.util.Objects;

public class AsyncTaskAgentRunDispatchAdapter implements AgentRunDispatchPort {

    private final AsyncJobService jobs;
    private final int maxAttempts;
    private final int priority;

    public AsyncTaskAgentRunDispatchAdapter(
            AsyncJobService jobs,
            int maxAttempts,
            int priority
    ) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        if (priority < 0) {
            throw new IllegalArgumentException("priority must not be negative");
        }
        this.jobs = Objects.requireNonNull(jobs, "jobs must not be null");
        this.maxAttempts = maxAttempts;
        this.priority = priority;
    }

    @Override
    public AgentRunDispatchResult dispatch(AgentRunDispatchRequest request) {
        AgentRunDispatchRequest requiredRequest = Objects.requireNonNull(request, "request must not be null");
        AsyncJob job = jobs.submitOrGet(
                new SubmitAsyncJobCommand(
                        requiredRequest.scope().tenantId(),
                        requiredRequest.scope().sourceAppId(),
                        AgentRunAsyncJobSubmission.JOB_TYPE,
                        AgentRunAsyncJobSubmission.BIZ_TYPE,
                        requiredRequest.runId().toString(),
                        AgentRunAsyncJobSubmission.payloadFor(
                                requiredRequest.runId(),
                                requiredRequest.asyncJobMetadata()
                        ),
                        maxAttempts,
                        AgentRunAsyncJobSubmission.idempotencyKeyFor(requiredRequest.runId()),
                        AsyncJobTriggerMode.THREAD,
                        priority,
                        requiredRequest.timeout()
                ),
                new AsyncJobRequester(
                        requiredRequest.requesterPrincipalType(),
                        requiredRequest.requesterPrincipalId()
                )
        );
        if (job.timeoutAt() == null) {
            throw new IllegalStateException("agent async job must have timeoutAt");
        }
        return new AgentRunDispatchResult(job.jobId(), job.timeoutAt());
    }
}
