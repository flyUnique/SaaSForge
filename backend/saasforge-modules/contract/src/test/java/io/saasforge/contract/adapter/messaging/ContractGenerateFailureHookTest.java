package io.saasforge.contract.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.contract.application.ContractGenerationApplicationService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ContractGenerateFailureHookTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");

    private final ContractGenerationApplicationService generation =
            mock(ContractGenerationApplicationService.class);
    private final ContractGenerateFailureHook hook = new ContractGenerateFailureHook(generation);

    @Test
    void terminalFailedAndTimeoutJobsMarkOnlyTheTrustedTenantAppAndInstance() {
        hook.onFailed(job(AsyncJobStatus.FAILED, 101L, 1L, 9001L,
                ContractGenerateJobHandler.JOB_TYPE, "CONTRACT_INSTANCE", "5001",
                Map.of("contractInstanceId", "5001")));
        hook.onFailed(job(AsyncJobStatus.TIMEOUT, 102L, 2L, 9002L,
                ContractGenerateJobHandler.JOB_TYPE, "CONTRACT_INSTANCE", "5002",
                Map.of("contractInstanceId", "5002")));

        verify(generation).markFailed(101L, 1L, 5001L);
        verify(generation).markFailed(102L, 2L, 5002L);
    }

    @Test
    void ignoresNonTerminalJobEvenWhenAllOtherIdentityFieldsMatch() {
        hook.onFailed(job(AsyncJobStatus.RUNNING, 101L, 1L, 9001L,
                ContractGenerateJobHandler.JOB_TYPE, "CONTRACT_INSTANCE", "5001",
                Map.of("contractInstanceId", "5001")));

        verifyNoInteractions(generation);
    }

    @Test
    void ignoresWrongBizTypeOrDisagreeingBizAndPayloadIdentity() {
        hook.onFailed(job(AsyncJobStatus.FAILED, 101L, 1L, 9001L,
                ContractGenerateJobHandler.JOB_TYPE, "ORDER", "5001",
                Map.of("contractInstanceId", "5001")));
        hook.onFailed(job(AsyncJobStatus.FAILED, 101L, 1L, 9001L,
                ContractGenerateJobHandler.JOB_TYPE, "CONTRACT_INSTANCE", "5002",
                Map.of("contractInstanceId", "5001")));
        hook.onFailed(job(AsyncJobStatus.FAILED, 101L, 1L, 9001L,
                ContractGenerateJobHandler.JOB_TYPE, "CONTRACT_INSTANCE", "5001",
                Map.of("contractInstanceId", 5001L)));

        verifyNoInteractions(generation);
    }

    @Test
    void ignoresWrongJobTypeOrNonPositiveTrustedIds() {
        hook.onFailed(job(AsyncJobStatus.FAILED, 101L, 1L, 9001L,
                "other_job", "CONTRACT_INSTANCE", "5001",
                Map.of("contractInstanceId", "5001")));
        hook.onFailed(invalidScopeJob(0L, 1L));
        hook.onFailed(invalidScopeJob(101L, 0L));
        hook.onFailed(job(AsyncJobStatus.FAILED, 101L, 1L, 0L,
                ContractGenerateJobHandler.JOB_TYPE, "CONTRACT_INSTANCE", "5001",
                Map.of("contractInstanceId", "5001")));
        hook.onFailed(job(AsyncJobStatus.FAILED, 101L, 1L, 9001L,
                ContractGenerateJobHandler.JOB_TYPE, "CONTRACT_INSTANCE", "0",
                Map.of("contractInstanceId", "0")));
        hook.onFailed(job(AsyncJobStatus.FAILED, 101L, 1L, 9001L,
                ContractGenerateJobHandler.JOB_TYPE, "CONTRACT_INSTANCE", "-1",
                Map.of("contractInstanceId", "-1")));

        verifyNoInteractions(generation);
    }

    @Test
    void bestEffortFailureTransitionCannotBreakAsyncTerminalHandling() {
        doThrow(new IllegalStateException("database unavailable"))
                .when(generation).markFailed(101L, 1L, 5001L);

        assertThatCode(() -> hook.onFailed(job(
                AsyncJobStatus.FAILED, 101L, 1L, 9001L,
                ContractGenerateJobHandler.JOB_TYPE, "CONTRACT_INSTANCE", "5001",
                Map.of("contractInstanceId", "5001")
        ))).doesNotThrowAnyException();

        verify(generation).markFailed(101L, 1L, 5001L);
        verify(generation, never()).markFailed(101L, 2L, 5001L);
    }

    private static AsyncJob job(
            AsyncJobStatus status,
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            String jobType,
            String bizType,
            String bizId,
            Map<String, Object> payload
    ) {
        Instant finishedAt = status == AsyncJobStatus.FAILED || status == AsyncJobStatus.TIMEOUT
                ? NOW : null;
        return AsyncJob.rehydrate(
                tenantId, sourceAppId, jobId, AsyncJobRequester.system(),
                jobType, bizType, bizId, payload, 3,
                "contract-generate:" + bizId, AsyncJobTriggerMode.SCHEDULED, 0,
                null, "trace-contract", NOW.minusSeconds(10), List.of(), status, 3,
                0, "", Map.of(), "failed", NOW, NOW.minusSeconds(5), finishedAt,
                NOW, 0
        );
    }

    private static AsyncJob invalidScopeJob(Long tenantId, Long sourceAppId) {
        // The domain now rejects invalid scopes before hooks run; simulate a corrupt adapter here.
        AsyncJob job = spy(job(AsyncJobStatus.FAILED, 101L, 1L, 9001L,
                ContractGenerateJobHandler.JOB_TYPE, "CONTRACT_INSTANCE", "5001",
                Map.of("contractInstanceId", "5001")));
        doReturn(tenantId).when(job).tenantId();
        doReturn(sourceAppId).when(job).sourceAppId();
        return job;
    }
}
