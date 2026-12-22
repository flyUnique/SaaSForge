package io.saasforge.ai.adapter.asynctask;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.application.AiInvocationLifecycleCommands;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.core.Ordered;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class AiInvocationAsyncJobHookTest {

    private static final Instant NOW = Instant.parse("2026-08-31T10:00:00Z");

    private final AiInvocationLifecycleService lifecycleService = mock(AiInvocationLifecycleService.class);
    private final AiInvocationAsyncJobHook hook = new AiInvocationAsyncJobHook(lifecycleService, new tools.jackson.databind.json.JsonMapper());

    @Test
    void failurePropagationRunsAfterBusinessHooks() {
        assertThat(hook.getOrder()).isEqualTo(Ordered.LOWEST_PRECEDENCE);
    }

    @Test
    void successDoesNotTriggerAnyInvocationCleanup() {
        hook.onSucceeded(asyncJob(AiAsyncJobHandler.JOB_TYPE, AsyncJobStatus.SUCCEEDED));
        org.mockito.Mockito.verifyNoInteractions(lifecycleService);
    }

    @ParameterizedTest
    @EnumSource(value = AsyncJobStatus.class, names = {"FAILED", "TIMEOUT", "CANCELLED"})
    void platformTerminalJobsDoNotEnterAppInvocationLifecycle(AsyncJobStatus status) {
        AsyncJob job = AsyncJob.rehydrate(
                1L, null, 8002L, AsyncJobRequester.system(), "platform_maintenance", "maintenance", "platform",
                Map.of(), 3, null, AsyncJobTriggerMode.SCHEDULED, 0, NOW.plusSeconds(300), "platform-trace", NOW,
                List.of(), status, 3, 100, "terminal", Map.of(), "original maintenance failure",
                NOW, NOW, NOW, NOW, 1L, null, false, 0, 0,
                io.saasforge.security.ExecutionScope.PLATFORM);

        if (status == AsyncJobStatus.CANCELLED) {
            hook.onCancelled(job);
        } else {
            hook.onFailed(job);
        }

        verifyNoInteractions(lifecycleService);
        assertThat(job.lastError()).isEqualTo("original maintenance failure");
    }

    @Test
    void marksAiInvocationFailedWhenLinkedAsyncJobFails() {
        hook.onFailed(asyncJob(AiAsyncJobHandler.JOB_TYPE, AsyncJobStatus.FAILED));

        ArgumentCaptor<AiInvocationLifecycleCommands.AsyncTerminalFailure> captor =
                ArgumentCaptor.forClass(AiInvocationLifecycleCommands.AsyncTerminalFailure.class);
        verify(lifecycleService).asyncTerminalFailure(captor.capture());
        assertThat(captor.getValue().sourceAppId()).isEqualTo(2L);
        assertThat(captor.getValue().tenantId()).isEqualTo(10L);
        assertThat(captor.getValue().invocationId()).isEqualTo(9001L);
        assertThat(captor.getValue().asyncJobId()).isEqualTo(8001L);
        assertThat(captor.getValue().safeErrorCode()).isEqualTo("AI_ASYNC_JOB_FAILED");
    }

    @Test
    void includesAsyncJobLastErrorInFailureSummary() throws Exception {
        hook.onFailed(asyncJob(AiAsyncJobHandler.JOB_TYPE, AsyncJobStatus.TIMEOUT));

        ArgumentCaptor<AiInvocationLifecycleCommands.AsyncTerminalFailure> captor =
                ArgumentCaptor.forClass(AiInvocationLifecycleCommands.AsyncTerminalFailure.class);
        verify(lifecycleService).asyncTerminalFailure(captor.capture());
        assertThat(new tools.jackson.databind.json.JsonMapper().readTree(captor.getValue().resultSummaryPayload()).get("asyncJobLastError").asText())
                .isEqualTo("provider failed with a long detail");
    }

    @Test
    void marksAiInvocationFailedWhenLinkedAsyncJobIsCancelled() {
        hook.onCancelled(asyncJob(AiAsyncJobHandler.JOB_TYPE, AsyncJobStatus.CANCELLED));

        ArgumentCaptor<AiInvocationLifecycleCommands.AsyncTerminalFailure> captor =
                ArgumentCaptor.forClass(AiInvocationLifecycleCommands.AsyncTerminalFailure.class);
        verify(lifecycleService).asyncTerminalFailure(captor.capture());
        assertThat(captor.getValue().safeErrorCode()).isEqualTo("AI_ASYNC_JOB_CANCELLED");
    }

    @Test
    void closesInvocationLinkedToAnOuterBusinessJob() {
        hook.onFailed(outerAsyncJob(AsyncJobStatus.FAILED));

        verify(lifecycleService).asyncTerminalFailureForJob(
                org.mockito.ArgumentMatchers.eq(2L),
                org.mockito.ArgumentMatchers.eq(10L),
                org.mockito.ArgumentMatchers.eq(8001L),
                org.mockito.ArgumentMatchers.eq("AI_ASYNC_JOB_FAILED"),
                org.mockito.ArgumentMatchers.contains("\"asyncJobStatus\":\"FAILED\"")
        );
    }

    @Test
    void ignoresLifecycleMismatchWithoutFailingTheAsyncJobHook() {
        doThrow(new IllegalArgumentException("AI invocation not found"))
                .when(lifecycleService)
                .asyncTerminalFailure(org.mockito.ArgumentMatchers.any());

        assertThatCode(() -> hook.onFailed(asyncJob(AiAsyncJobHandler.JOB_TYPE, AsyncJobStatus.FAILED)))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsMissingInvocationPayloadInsteadOfUsingBusinessId() {
        assertThatThrownBy(() -> hook.onFailed(asyncJob(
                AiAsyncJobHandler.JOB_TYPE, AsyncJobStatus.FAILED, Map.of())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("AI job payload");
        verifyNoInteractions(lifecycleService);
    }

    @Test
    void rejectsNonCanonicalOrMismatchedInvocationIdsBeforeChangingLifecycle() {
        for (Object value : List.of(9001L, "0", "-1", "09001", "+9001", "9002", "9223372036854775808")) {
            assertThatThrownBy(() -> hook.onFailed(asyncJob(
                    AiAsyncJobHandler.JOB_TYPE, AsyncJobStatus.FAILED, Map.of("invocationId", value))))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("invocationId");
        }
        verifyNoInteractions(lifecycleService);
    }

    private static AsyncJob asyncJob(String jobType, AsyncJobStatus status) {
        return asyncJob(jobType, status, Map.of("invocationId", "9001"));
    }

    private static AsyncJob asyncJob(String jobType, AsyncJobStatus status, Map<String, Object> payload) {
        return AsyncJob.rehydrate(
                10L,
                2L,
                8001L,
                new AsyncJobRequester(PrincipalType.SYS_USER, 501L),
                jobType,
                "ai_invocation",
                "9001",
                payload,
                3,
                "idem-1",
                AsyncJobTriggerMode.SCHEDULED,
                0,
                NOW.plusSeconds(300),
                "trace-1",
                NOW,
                List.of(),
                status,
                3,
                100,
                "status",
                Map.of(),
                "provider failed with a long detail",
                NOW,
                NOW,
                status == AsyncJobStatus.FAILED || status == AsyncJobStatus.CANCELLED ? NOW : null,
                NOW,
                1L
        );
    }

    private static AsyncJob outerAsyncJob(AsyncJobStatus status) {
        return AsyncJob.rehydrate(
                10L,
                2L,
                8001L,
                new AsyncJobRequester(PrincipalType.SYS_USER, 501L),
                "agent_run",
                "AGENT_RUN",
                "7001",
                Map.of("runId", "7001"),
                3,
                "agent-run-1",
                AsyncJobTriggerMode.THREAD,
                0,
                NOW.plusSeconds(300),
                "trace-1",
                NOW,
                List.of(),
                status,
                3,
                100,
                "status",
                Map.of(),
                "provider failed",
                NOW,
                NOW,
                NOW,
                NOW,
                1L
        );
    }
}
