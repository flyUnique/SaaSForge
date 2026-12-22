package io.saasforge.agent.adapter.asynctask;

import io.saasforge.agent.application.runtime.AgentRunDeliveryReconciliationService;
import io.saasforge.agent.application.runtime.AgentRunResumeCoordinator;
import io.saasforge.agent.core.run.AgentRunJobConstants;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class AgentRunAsyncJobHookTest {

    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(11L, 22L);
    private static final Instant NOW = Instant.parse("2026-08-26T11:00:00Z");

    @Test
    void waitingInputCallbackResumesSameAgentRunJobIfApprovalCommittedEarly() {
        AgentRunResumeCoordinator resumeCoordinator = mock(AgentRunResumeCoordinator.class);
        AgentRunDeliveryReconciliationService deliveryService = mock(AgentRunDeliveryReconciliationService.class);
        AgentRunAsyncJobHook hook = new AgentRunAsyncJobHook(
                resumeCoordinator,
                deliveryService,
                mock(AiInvocationLifecycleService.class)
        );
        AsyncJob job = asyncJob(AsyncJobStatus.WAITING_INPUT);

        hook.onWaitingInput(job);

        verify(resumeCoordinator).resumeIfReady(SCOPE, 3001L, 7001L);
        verifyNoInteractions(deliveryService);
    }

    @Test
    void failedCallbackDelegatesTerminalDeliveryReconciliationForAgentRunJobs() {
        AgentRunResumeCoordinator resumeCoordinator = mock(AgentRunResumeCoordinator.class);
        AgentRunDeliveryReconciliationService deliveryService = mock(AgentRunDeliveryReconciliationService.class);
        AiInvocationLifecycleService lifecycleService = mock(AiInvocationLifecycleService.class);
        AgentRunAsyncJobHook hook = new AgentRunAsyncJobHook(resumeCoordinator, deliveryService, lifecycleService);

        hook.onFailed(asyncJob(AsyncJobStatus.FAILED));
        hook.onFailed(asyncJob(AsyncJobStatus.TIMEOUT));

        verify(deliveryService, org.mockito.Mockito.times(2)).reconcile(SCOPE, 3001L);
        verify(lifecycleService).terminalFailureForBusinessReference(
                SCOPE.sourceAppId(),
                SCOPE.tenantId(),
                AiInvocationType.AGENT_MODEL_TURN,
                AgentRunJobConstants.BIZ_TYPE,
                "3001",
                "AI_AGENT_RUN_JOB_FAILED",
                "{\"status\":\"FAILED\",\"errorCode\":\"AI_AGENT_RUN_JOB_FAILED\",\"asyncJobId\":\"7001\",\"asyncJobStatus\":\"FAILED\"}"
        );
        verify(lifecycleService).terminalFailureForBusinessReference(
                SCOPE.sourceAppId(),
                SCOPE.tenantId(),
                AiInvocationType.AGENT_MODEL_TURN,
                AgentRunJobConstants.BIZ_TYPE,
                "3001",
                "AI_AGENT_RUN_JOB_FAILED",
                "{\"status\":\"FAILED\",\"errorCode\":\"AI_AGENT_RUN_JOB_FAILED\",\"asyncJobId\":\"7001\",\"asyncJobStatus\":\"TIMEOUT\"}"
        );
        verifyNoInteractions(resumeCoordinator);
    }

    @Test
    void cancelledCallbackConvergesAgentRunAndModelTurn() {
        AgentRunResumeCoordinator resumeCoordinator = mock(AgentRunResumeCoordinator.class);
        AgentRunDeliveryReconciliationService deliveryService = mock(AgentRunDeliveryReconciliationService.class);
        AiInvocationLifecycleService lifecycleService = mock(AiInvocationLifecycleService.class);
        AgentRunAsyncJobHook hook = new AgentRunAsyncJobHook(resumeCoordinator, deliveryService, lifecycleService);

        hook.onCancelled(asyncJob(AsyncJobStatus.CANCELLED));

        verify(deliveryService).reconcile(SCOPE, 3001L);
        verify(lifecycleService).terminalFailureForBusinessReference(
                SCOPE.sourceAppId(),
                SCOPE.tenantId(),
                AiInvocationType.AGENT_MODEL_TURN,
                AgentRunJobConstants.BIZ_TYPE,
                "3001",
                "AI_AGENT_RUN_JOB_CANCELLED",
                "{\"status\":\"FAILED\",\"errorCode\":\"AI_AGENT_RUN_JOB_CANCELLED\",\"asyncJobId\":\"7001\",\"asyncJobStatus\":\"CANCELLED\"}"
        );
    }

    @Test
    void unrelatedOrInvalidJobsAreIgnoredWithoutThrowing() {
        AgentRunResumeCoordinator resumeCoordinator = mock(AgentRunResumeCoordinator.class);
        AgentRunDeliveryReconciliationService deliveryService = mock(AgentRunDeliveryReconciliationService.class);
        AgentRunAsyncJobHook hook = new AgentRunAsyncJobHook(
                resumeCoordinator,
                deliveryService,
                mock(AiInvocationLifecycleService.class)
        );
        AsyncJob unrelated = AsyncJob.create(
                SCOPE.tenantId(),
                SCOPE.sourceAppId(),
                7002L,
                new AsyncJobRequester(PrincipalType.SYS_USER, 501L),
                "other_job",
                AgentRunJobConstants.BIZ_TYPE,
                "3001",
                Map.of("runId", "3001"),
                3,
                "other:3001",
                AsyncJobTriggerMode.THREAD,
                0,
                Duration.ofMinutes(5),
                "trace-1",
                NOW
        );
        AsyncJob invalid = AsyncJob.rehydrate(
                SCOPE.tenantId(),
                SCOPE.sourceAppId(),
                7001L,
                new AsyncJobRequester(PrincipalType.SYS_USER, 501L),
                AgentRunJobConstants.JOB_TYPE,
                AgentRunJobConstants.BIZ_TYPE,
                "3001",
                Map.of("run", "3001"),
                3,
                "agent-run:3001",
                AsyncJobTriggerMode.THREAD,
                0,
                NOW.plus(Duration.ofMinutes(5)),
                "trace-1",
                NOW,
                List.of(),
                AsyncJobStatus.WAITING_INPUT,
                1,
                0,
                "waiting",
                Map.of(),
                null,
                NOW,
                NOW,
                null,
                NOW,
                1L
        );

        hook.onWaitingInput(unrelated);
        hook.onWaitingInput(invalid);
        hook.onFailed(unrelated);
        hook.onFailed(invalid);

        verifyNoInteractions(resumeCoordinator, deliveryService);
    }

    private static AsyncJob asyncJob(AsyncJobStatus status) {
        return AsyncJob.rehydrate(
                SCOPE.tenantId(),
                SCOPE.sourceAppId(),
                7001L,
                new AsyncJobRequester(PrincipalType.SYS_USER, 501L),
                AgentRunJobConstants.JOB_TYPE,
                AgentRunJobConstants.BIZ_TYPE,
                "3001",
                Map.of("runId", "3001"),
                3,
                "agent-run:3001",
                AsyncJobTriggerMode.THREAD,
                0,
                NOW.plus(Duration.ofMinutes(5)),
                "trace-1",
                NOW,
                List.of(),
                status,
                1,
                0,
                "status",
                Map.of(),
                null,
                NOW,
                NOW,
                status == AsyncJobStatus.FAILED || status == AsyncJobStatus.TIMEOUT ? NOW : null,
                NOW,
                1L
        );
    }
}
