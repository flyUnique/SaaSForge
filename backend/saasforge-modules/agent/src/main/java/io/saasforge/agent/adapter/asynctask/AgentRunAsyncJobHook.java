package io.saasforge.agent.adapter.asynctask;

import io.saasforge.agent.application.runtime.AgentRunDeliveryReconciliationService;
import io.saasforge.agent.application.runtime.AgentRunResumeCoordinator;
import io.saasforge.agent.core.run.AgentRunJobConstants;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobHook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.Optional;

public final class AgentRunAsyncJobHook implements AsyncJobHook {

    private static final Logger log = LoggerFactory.getLogger(AgentRunAsyncJobHook.class);

    private final AgentRunResumeCoordinator resumeCoordinator;
    private final AgentRunDeliveryReconciliationService deliveryService;
    private final Optional<AiInvocationLifecycleService> aiInvocationLifecycleService;

    public AgentRunAsyncJobHook(
            AgentRunResumeCoordinator resumeCoordinator,
            AgentRunDeliveryReconciliationService deliveryService
    ) {
        this.resumeCoordinator = Objects.requireNonNull(resumeCoordinator, "resumeCoordinator must not be null");
        this.deliveryService = Objects.requireNonNull(deliveryService, "deliveryService must not be null");
        this.aiInvocationLifecycleService = Optional.empty();
    }

    public AgentRunAsyncJobHook(
            AgentRunResumeCoordinator resumeCoordinator,
            AgentRunDeliveryReconciliationService deliveryService,
            AiInvocationLifecycleService aiInvocationLifecycleService
    ) {
        this.resumeCoordinator = Objects.requireNonNull(resumeCoordinator, "resumeCoordinator must not be null");
        this.deliveryService = Objects.requireNonNull(deliveryService, "deliveryService must not be null");
        this.aiInvocationLifecycleService = Optional.of(Objects.requireNonNull(
                aiInvocationLifecycleService,
                "aiInvocationLifecycleService must not be null"
        ));
    }

    @Override
    public void onWaitingInput(AsyncJob job) {
        parseAgentJob(job, "WAITING_INPUT").ifPresent(command -> {
            try {
                resumeCoordinator.resumeIfReady(command.scope(), command.runId(), command.asyncJobId());
            } catch (RuntimeException exception) {
                log.warn(
                        "agentRunAsyncJobHook action=WAITING_INPUT_RESUME_FAILED tenantId={} sourceAppId={} runId={} asyncJobId={}",
                        command.scope().tenantId(),
                        command.scope().sourceAppId(),
                        command.runId(),
                        command.asyncJobId()
                );
            }
        });
    }

    @Override
    public void onFailed(AsyncJob job) {
        if (job == null || (job.status() != AsyncJobStatus.FAILED && job.status() != AsyncJobStatus.TIMEOUT)) {
            return;
        }
        parseAgentJob(job, "FAILED").ifPresent(command -> {
            convergeModelTurns(command, job, "AI_AGENT_RUN_JOB_FAILED");
            try {
                deliveryService.reconcile(command.scope(), command.runId());
            } catch (RuntimeException exception) {
                log.warn(
                        "agentRunAsyncJobHook action=DELIVERY_RECONCILE_FAILED tenantId={} sourceAppId={} runId={} asyncJobId={} status={}",
                        command.scope().tenantId(),
                        command.scope().sourceAppId(),
                        command.runId(),
                        command.asyncJobId(),
                        job.status()
                );
            }
        });
    }

    @Override
    public void onCancelled(AsyncJob job) {
        if (job == null || job.status() != AsyncJobStatus.CANCELLED) {
            return;
        }
        parseAgentJob(job, "CANCELLED").ifPresent(command -> {
            convergeModelTurns(command, job, "AI_AGENT_RUN_JOB_CANCELLED");
            try {
                deliveryService.reconcile(command.scope(), command.runId());
            } catch (RuntimeException exception) {
                log.warn(
                        "agentRunAsyncJobHook action=CANCELLED_RECONCILE_FAILED tenantId={} sourceAppId={} runId={} asyncJobId={}",
                        command.scope().tenantId(),
                        command.scope().sourceAppId(),
                        command.runId(),
                        command.asyncJobId()
                );
            }
        });
    }

    private void convergeModelTurns(HookCommand command, AsyncJob job, String errorCode) {
        if (aiInvocationLifecycleService.isEmpty()) {
            return;
        }
        try {
            var summary = tools.jackson.databind.node.JsonNodeFactory.instance.objectNode();
            summary.put("status", "FAILED");
            summary.put("errorCode", errorCode);
            summary.put("asyncJobId", command.asyncJobId().toString());
            summary.put("asyncJobStatus", job.status().name());
            aiInvocationLifecycleService.orElseThrow().terminalFailureForBusinessReference(
                    command.scope().sourceAppId(),
                    command.scope().tenantId(),
                    AiInvocationType.AGENT_MODEL_TURN,
                    AgentRunJobConstants.BIZ_TYPE,
                    command.runId().toString(),
                    errorCode,
                    summary.toString()
            );
        } catch (RuntimeException exception) {
            log.warn(
                    "agentRunAsyncJobHook action=MODEL_TURN_RECONCILE_FAILED tenantId={} sourceAppId={} runId={} asyncJobId={} status={}",
                    command.scope().tenantId(),
                    command.scope().sourceAppId(),
                    command.runId(),
                    command.asyncJobId(),
                    job.status()
            );
        }
    }

    private java.util.Optional<HookCommand> parseAgentJob(AsyncJob job, String callback) {
        if (job == null || !AgentRunJobConstants.JOB_TYPE.equals(job.jobType())) {
            return java.util.Optional.empty();
        }
        try {
            Long runId = AgentRunAsyncJobSubmission.parseRunId(job.payload());
            if (!AgentRunJobConstants.BIZ_TYPE.equals(job.bizType()) || !runId.toString().equals(job.bizId())) {
                return java.util.Optional.empty();
            }
            return java.util.Optional.of(new HookCommand(
                    new AgentRuntimeScope(job.tenantId(), job.sourceAppId()),
                    runId,
                    job.jobId()
            ));
        } catch (RuntimeException exception) {
            log.warn(
                    "agentRunAsyncJobHook action=INVALID_JOB callback={} tenantId={} sourceAppId={} asyncJobId={}",
                    callback,
                    job.tenantId(),
                    job.sourceAppId(),
                    job.jobId()
            );
            return java.util.Optional.empty();
        }
    }

    private record HookCommand(AgentRuntimeScope scope, Long runId, Long asyncJobId) {
    }
}
