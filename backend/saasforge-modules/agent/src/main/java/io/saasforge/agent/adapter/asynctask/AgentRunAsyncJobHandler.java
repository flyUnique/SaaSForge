package io.saasforge.agent.adapter.asynctask;

import io.saasforge.agent.core.run.AgentRunJobConstants;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.execution.AgentExecutionCommand;
import io.saasforge.agent.port.execution.AgentExecutionPort;
import io.saasforge.agent.port.execution.AgentExecutionResult;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.port.AsyncJobHandler;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public class AgentRunAsyncJobHandler implements AsyncJobHandler {

    private static final Logger log = LoggerFactory.getLogger(AgentRunAsyncJobHandler.class);

    public static final String JOB_TYPE = AgentRunJobConstants.JOB_TYPE;

    private static final String AGENT_RUNTIME_OUTCOME_UNKNOWN = "AGENT_RUNTIME_OUTCOME_UNKNOWN";

    private final AgentExecutionPort runner;
    private final AgentRunRepository runs;

    public AgentRunAsyncJobHandler(AgentExecutionPort runner, AgentRunRepository runs) {
        this.runner = Objects.requireNonNull(runner, "runner must not be null");
        this.runs = Objects.requireNonNull(runs, "runs must not be null");
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        AsyncJob requiredJob = Objects.requireNonNull(job, "job must not be null");
        if (!JOB_TYPE.equals(requiredJob.jobType())) {
            return AsyncJobResult.permanentFailure("AGENT_RUN_JOB_TYPE_MISMATCH");
        }
        Long runId;
        try {
            runId = AgentRunAsyncJobSubmission.parseRunId(requiredJob.payload());
        } catch (IllegalArgumentException exception) {
            return AsyncJobResult.permanentFailure("AGENT_RUN_JOB_PAYLOAD_INVALID");
        }
        if (!AgentRunJobConstants.BIZ_TYPE.equals(requiredJob.bizType())
                || !runId.toString().equals(requiredJob.bizId())) {
            return AsyncJobResult.permanentFailure("AGENT_RUN_JOB_BIZ_SCOPE_MISMATCH");
        }
        AgentRuntimeScope scope =
                new AgentRuntimeScope(requiredJob.tenantId(), requiredJob.sourceAppId());
        boolean associated =
                runs.findById(scope, runId)
                        .map(run -> run.asyncJobId().equals(requiredJob.jobId()))
                        .orElse(false);
        if (!associated) {
            return AsyncJobResult.permanentFailure("AGENT_RUN_JOB_SCOPE_MISMATCH");
        }
        try {
            AgentExecutionResult outcome =
                    runner.execute(
                            new AgentExecutionCommand(
                                    scope,
                                    runId,
                                    requiredJob.jobId(),
                                    Math.max(1, requiredJob.attempts())));
            return resultFor(outcome);
        } catch (IllegalArgumentException exception) {
            return AsyncJobResult.permanentFailure("AGENT_RUN_JOB_INVALID");
        } catch (RuntimeException exception) {
            log.warn(
                    "agentRunJobRuntimeFailure tenantId={} sourceAppId={} jobId={} runId={}"
                            + " safeCode={} exceptionType={}",
                    requiredJob.tenantId(),
                    requiredJob.sourceAppId(),
                    requiredJob.jobId(),
                    runId,
                    AGENT_RUNTIME_OUTCOME_UNKNOWN,
                    exception.getClass().getName());
            return AsyncJobResult.permanentFailure(AGENT_RUNTIME_OUTCOME_UNKNOWN);
        }
    }

    private static AsyncJobResult resultFor(AgentExecutionResult outcome) {
        Objects.requireNonNull(outcome, "outcome must not be null");
        if (outcome instanceof AgentExecutionResult.Completed completed) {
            Map<String, Object> payload =
                    payloadFor(completed.runId(), AgentRunStatus.SUCCEEDED, null);
            if (completed.finalMessageId() != null) {
                payload.put("finalMessageId", completed.finalMessageId().toString());
            }
            payload.put("eventSequence", Long.toString(completed.eventSequence()));
            return AsyncJobResult.success(payload);
        }
        if (outcome instanceof AgentExecutionResult.Waiting waiting) {
            Map<String, Object> payload =
                    payloadFor(waiting.runId(), waiting.status(), waiting.safeCode());
            if (waiting.approvalId() != null) {
                payload.put("approvalId", waiting.approvalId().toString());
            }
            return AsyncJobResult.waitingForInput(waiting.safeCode(), payload);
        }
        if (outcome instanceof AgentExecutionResult.RetryableFailure retryableFailure) {
            return new AsyncJobResult(AsyncJobResultOutcome.FAILED,
                true,
                payloadFor(
                            retryableFailure.runId(),
                            AgentRunStatus.RUNNING,
                            retryableFailure.safeCode()),
                retryableFailure.safeCode(),
                null,
                null);
        }
        if (outcome instanceof AgentExecutionResult.PermanentFailure permanentFailure) {
            return AsyncJobResult.permanentFailure(
                    permanentFailure.safeCode(),
                    payloadFor(
                            permanentFailure.runId(),
                            AgentRunStatus.FAILED,
                            permanentFailure.safeCode()));
        }
        if (outcome instanceof AgentExecutionResult.Cancelled cancelled) {
            return new AsyncJobResult(AsyncJobResultOutcome.CANCELLED,
                false,
                payloadFor(cancelled.runId(), AgentRunStatus.CANCELLED, cancelled.safeCode()),
                cancelled.safeCode(),
                null,
                null);
        }
        if (outcome instanceof AgentExecutionResult.Expired expired) {
            return AsyncJobResult.permanentFailure(
                    expired.safeCode(),
                    payloadFor(expired.runId(), AgentRunStatus.EXPIRED, expired.safeCode()));
        }
        throw new IllegalArgumentException("unsupported agent runner outcome");
    }

    private static Map<String, Object> payloadFor(
            Long runId, AgentRunStatus status, String safeCode) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("runId", runId.toString());
        payload.put("runStatus", status.name());
        if (safeCode != null) {
            payload.put("safeCode", safeCode);
        }
        return payload;
    }
}
