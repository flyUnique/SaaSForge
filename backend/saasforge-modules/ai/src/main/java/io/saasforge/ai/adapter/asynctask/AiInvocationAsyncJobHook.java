package io.saasforge.ai.adapter.asynctask;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.application.AiInvocationLifecycleCommands;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.security.ExecutionScope;
import org.springframework.core.Ordered;

import java.util.Objects;

public final class AiInvocationAsyncJobHook implements AsyncJobHook, Ordered {

    private static final String AI_ASYNC_JOB_FAILED = "AI_ASYNC_JOB_FAILED";
    private static final String AI_ASYNC_JOB_CANCELLED = "AI_ASYNC_JOB_CANCELLED";

    private final AiInvocationLifecycleService lifecycleService;
    private final ObjectMapper objectMapper;

    public AiInvocationAsyncJobHook(AiInvocationLifecycleService lifecycleService, ObjectMapper objectMapper) {
        this.lifecycleService = Objects.requireNonNull(lifecycleService, "lifecycleService must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public void onFailed(AsyncJob job) {
        if (job.status() != AsyncJobStatus.FAILED && job.status() != AsyncJobStatus.TIMEOUT) {
            return;
        }
        markFailed(job, AI_ASYNC_JOB_FAILED);
    }

    @Override
    public void onCancelled(AsyncJob job) {
        if (job.status() != AsyncJobStatus.CANCELLED) {
            return;
        }
        markFailed(job, AI_ASYNC_JOB_CANCELLED);
    }

    private void markFailed(AsyncJob job, String errorCode) {
        if (job.executionScope() != ExecutionScope.APP) {
            return;
        }
        Long invocationId = AiAsyncJobHandler.JOB_TYPE.equals(job.jobType())
                ? AiInvocationJobPayload.invocationId(job) : null;
        try {
            if (invocationId != null) {
                lifecycleService.asyncTerminalFailure(new AiInvocationLifecycleCommands.AsyncTerminalFailure(
                        job.sourceAppId(),
                        job.tenantId(),
                        invocationId,
                        job.jobId(),
                        errorCode,
                        failureSummary(job, errorCode)
                ));
            } else {
                lifecycleService.asyncTerminalFailureForJob(
                        job.sourceAppId(),
                        job.tenantId(),
                        job.jobId(),
                        errorCode,
                        failureSummary(job, errorCode)
                );
            }
        } catch (IllegalArgumentException ignored) {
            // Stale or mismatched hooks should not change the already-terminal async job.
        }
    }

    private String failureSummary(AsyncJob job, String errorCode) {
        tools.jackson.databind.node.ObjectNode summary = objectMapper.createObjectNode();
        summary.put("status", "FAILED");
        summary.put("errorCode", errorCode);
        summary.put("asyncJobId", job.jobId().toString());
        summary.put("asyncJobStatus", job.status().name());
        if (job.lastError() != null && !job.lastError().isBlank()) {
            summary.put("asyncJobLastError", job.lastError());
        }
        return writeJson(summary);
    }

    private String writeJson(JsonNode value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalStateException("AI invocation async job summary cannot be serialized", ex);
        }
    }
}
