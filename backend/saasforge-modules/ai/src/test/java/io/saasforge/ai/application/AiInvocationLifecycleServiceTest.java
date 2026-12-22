package io.saasforge.ai.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.core.AiInvocation;
import io.saasforge.ai.core.AiInvocationStatus;
import io.saasforge.ai.core.AiInvocationAttemptStatus;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.core.AiPayloadDigest;
import io.saasforge.ai.core.AiStoredPayload;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiInvocationDebugRepository;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiInvocationPayloadCodec;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiInvocationLifecycleServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-11T00:00:00Z");

    private final AiInvocationRepository repository = mock(AiInvocationRepository.class);
    private final AiInvocationPayloadCodec payloadCodec = mock(AiInvocationPayloadCodec.class);
    private final AiInvocationRetentionPolicy retentionPolicy = new AiInvocationRetentionPolicy(Duration.ofDays(30));
    private final AiInvocationLifecycleService service = new AiInvocationLifecycleService(
            repository,
            payloadCodec,
            retentionPolicy,
            Clock.fixed(NOW, ZoneOffset.UTC)
    , mock(AiInvocationDebugRepository.class), null);

    @Test
    void claimAsyncAttemptMovesPendingInvocationBackToRunningForRetry() {
        AiInvocation pending = invocation(AiInvocationStatus.PENDING, 1, null, NOW.plusSeconds(30));
        when(repository.findByIdForUpdate(1L, 10L, 9001L)).thenReturn(Optional.of(pending));
        when(repository.updateIfVersionMatches(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(true);

        AiInvocationClaimResult result = service.claimAsyncAttempt(new AiInvocationLifecycleCommands.ClaimAsyncAttempt(
                1L,
                10L,
                9001L,
                7001L,
                Duration.ofSeconds(90)
        ));

        assertThat(result).isInstanceOf(AiInvocationClaimResult.Claimed.class);
        assertThat(((AiInvocationClaimResult.Claimed) result).attemptNo()).isEqualTo(2);
        ArgumentCaptor<AiInvocation> captor = ArgumentCaptor.forClass(AiInvocation.class);
        verify(repository).updateIfVersionMatches(captor.capture(), org.mockito.ArgumentMatchers.eq(0L));
        assertThat(captor.getValue().status()).isEqualTo(AiInvocationStatus.RUNNING);
        assertThat(captor.getValue().attemptCount()).isEqualTo(2);
    }

    @Test
    void retryableFailureReturnsThePersistedNextAttemptTime() {
        AiInvocation running = invocation(AiInvocationStatus.RUNNING, 2, NOW.plusSeconds(90), null);
        when(repository.findByIdForUpdate(1L, 10L, 9001L)).thenReturn(Optional.of(running));
        when(repository.updateIfVersionMatches(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(true);

        Instant retryAt = service.retryableFailure(new AiInvocationLifecycleCommands.Fail(
                1L,
                10L,
                9001L,
                2,
                "AI_PROVIDER_TIMEOUT",
                "{\"status\":\"FAILED\"}",
                Duration.ofSeconds(30)
        ));

        assertThat(retryAt).isEqualTo(NOW.plusSeconds(30));
        ArgumentCaptor<AiInvocation> captor = ArgumentCaptor.forClass(AiInvocation.class);
        verify(repository).updateIfVersionMatches(captor.capture(), org.mockito.ArgumentMatchers.eq(0L));
        assertThat(captor.getValue().status()).isEqualTo(AiInvocationStatus.PENDING);
        assertThat(captor.getValue().nextAttemptAt()).isEqualTo(retryAt);
    }

    @Test
    void claimAndTerminalFailurePersistAttemptTimelineInTheSameLifecycle() {
        AiInvocationDebugRepository debugRepository = mock(AiInvocationDebugRepository.class);
        AiInvocationLifecycleService debugService = new AiInvocationLifecycleService(
                repository, payloadCodec, retentionPolicy, Clock.fixed(NOW, ZoneOffset.UTC),
                debugRepository, null
        );
        AiInvocation pending = invocation(AiInvocationStatus.PENDING, 1, null, NOW.plusSeconds(30));
        AiInvocation running = invocation(AiInvocationStatus.RUNNING, 2, NOW.plusSeconds(90), null);
        when(repository.findByIdForUpdate(1L, 10L, 9001L)).thenReturn(Optional.of(pending), Optional.of(running));
        when(repository.updateIfVersionMatches(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(true);

        debugService.claimAsyncAttempt(new AiInvocationLifecycleCommands.ClaimAsyncAttempt(
                1L, 10L, 9001L, 7001L, Duration.ofSeconds(90)
        ));
        debugService.asyncTerminalFailure(new AiInvocationLifecycleCommands.AsyncTerminalFailure(
                1L, 10L, 9001L, 7001L, "AI_ASYNC_JOB_FAILED", "{\"status\":\"FAILED\"}"
        ));

        ArgumentCaptor<io.saasforge.ai.core.AiInvocationAttempt> attemptCaptor =
                ArgumentCaptor.forClass(io.saasforge.ai.core.AiInvocationAttempt.class);
        verify(debugRepository).startAttempt(attemptCaptor.capture());
        assertThat(attemptCaptor.getValue().attemptNo()).isEqualTo(2);
        assertThat(attemptCaptor.getValue().status()).isEqualTo(AiInvocationAttemptStatus.RUNNING);
        verify(debugRepository).finishAttempt(
                1L, 10L, 9001L, 2, AiInvocationAttemptStatus.FAILED, null,
                "AI_ASYNC_JOB_FAILED", "{\"status\":\"FAILED\"}", NOW
        );
    }

    @Test
    void reclaimClosesTheExpiredAttemptBeforeStartingTheNextAttempt() {
        AiInvocationDebugRepository debugRepository = mock(AiInvocationDebugRepository.class);
        AiInvocationLifecycleService debugService = new AiInvocationLifecycleService(
                repository, payloadCodec, retentionPolicy, Clock.fixed(NOW, ZoneOffset.UTC),
                debugRepository, null
        );
        AiInvocation expired = invocation(AiInvocationStatus.RUNNING, 1, NOW.minusSeconds(1), null);
        when(repository.findByIdForUpdate(1L, 10L, 9001L)).thenReturn(Optional.of(expired));
        when(repository.updateIfVersionMatches(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(true);

        debugService.claimAsyncAttempt(new AiInvocationLifecycleCommands.ClaimAsyncAttempt(
                1L, 10L, 9001L, 7001L, Duration.ofSeconds(90)
        ));

        verify(debugRepository).finishAttempt(
                1L, 10L, 9001L, 1, AiInvocationAttemptStatus.OUTCOME_UNKNOWN, null,
                "AI_ATTEMPT_LEASE_EXPIRED_RECLAIMED", "{}", NOW
        );
        ArgumentCaptor<io.saasforge.ai.core.AiInvocationAttempt> attemptCaptor =
                ArgumentCaptor.forClass(io.saasforge.ai.core.AiInvocationAttempt.class);
        verify(debugRepository).startAttempt(attemptCaptor.capture());
        assertThat(attemptCaptor.getValue().attemptNo()).isEqualTo(2);
    }

    @Test
    void asyncTerminalFailureRetainsRequestEvenWithoutALegacyDeadline() {
        AiInvocation running = invocation(AiInvocationStatus.RUNNING, 2, NOW.plusSeconds(90), null);
        when(repository.findByIdForUpdate(1L, 10L, 9001L)).thenReturn(Optional.of(running));
        when(repository.updateIfVersionMatches(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(true);

        service.asyncTerminalFailure(new AiInvocationLifecycleCommands.AsyncTerminalFailure(
                1L,
                10L,
                9001L,
                7001L,
                "AI_ASYNC_JOB_FAILED",
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("status", "FAILED").toString()
        ));

        ArgumentCaptor<AiInvocation> captor = ArgumentCaptor.forClass(AiInvocation.class);
        verify(repository).updateIfVersionMatches(captor.capture(), org.mockito.ArgumentMatchers.eq(0L));
        assertThat(captor.getValue().status()).isEqualTo(AiInvocationStatus.FAILED);
        assertThat(captor.getValue().leaseExpiresAt()).isNull();
        assertThat(captor.getValue().requestPayload()).isEqualTo(running.requestPayload());
        assertThat(captor.getValue().requestRedactedAt()).isNull();
        assertThat(captor.getValue().retentionExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
    }

    @Test
    void asyncTerminalFailureByJobClosesInvocationOwnedByAnOuterAsyncJob() {
        AiInvocation pending = invocation(AiInvocationStatus.PENDING, 2, null, NOW.plusSeconds(30));
        when(repository.findByAsyncJobId(1L, 10L, 7001L)).thenReturn(Optional.of(pending));
        when(repository.findByIdForUpdate(1L, 10L, 9001L)).thenReturn(Optional.of(pending));
        when(repository.updateIfVersionMatches(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(true);

        service.asyncTerminalFailureForJob(
                1L,
                10L,
                7001L,
                "AI_ASYNC_JOB_FAILED",
                "{\"status\":\"FAILED\"}"
        );

        ArgumentCaptor<AiInvocation> captor = ArgumentCaptor.forClass(AiInvocation.class);
        verify(repository).updateIfVersionMatches(captor.capture(), org.mockito.ArgumentMatchers.eq(0L));
        assertThat(captor.getValue().status()).isEqualTo(AiInvocationStatus.FAILED);
        assertThat(captor.getValue().providerErrorCode()).isEqualTo("AI_ASYNC_JOB_FAILED");
        assertThat(captor.getValue().hasRetainedRequest()).isTrue();
        assertThat(captor.getValue().retentionExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
    }

    @Test
    void terminalFailureByBusinessReferenceClosesUnboundAgentModelTurn() {
        AiInvocation pending = agentInvocation(AiInvocationStatus.PENDING);
        when(repository.findByBusinessReference(
                1L,
                10L,
                AiInvocationType.AGENT_MODEL_TURN,
                "AGENT_RUN",
                "3001",
                List.of(AiInvocationStatus.PENDING, AiInvocationStatus.RUNNING),
                1000
        )).thenReturn(List.of(pending));
        when(repository.findByIdForUpdate(1L, 10L, 9001L)).thenReturn(Optional.of(pending));
        when(repository.updateIfVersionMatches(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(true);

        service.terminalFailureForBusinessReference(
                1L,
                10L,
                AiInvocationType.AGENT_MODEL_TURN,
                "AGENT_RUN",
                "3001",
                "AI_AGENT_RUN_JOB_FAILED",
                "{\"status\":\"FAILED\"}"
        );

        ArgumentCaptor<AiInvocation> captor = ArgumentCaptor.forClass(AiInvocation.class);
        verify(repository).updateIfVersionMatches(captor.capture(), org.mockito.ArgumentMatchers.eq(0L));
        assertThat(captor.getValue().status()).isEqualTo(AiInvocationStatus.FAILED);
        assertThat(captor.getValue().asyncJobId()).isNull();
        assertThat(captor.getValue().providerErrorCode()).isEqualTo("AI_AGENT_RUN_JOB_FAILED");
        assertThat(captor.getValue().hasRetainedRequest()).isTrue();
        assertThat(captor.getValue().retentionExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
    }

    @Test
    void asyncTerminalFailureRetriesWhenVersionChangesConcurrently() {
        AiInvocation firstRead = invocation(AiInvocationStatus.RUNNING, 2, NOW.plusSeconds(90), null, 0L);
        AiInvocation secondRead = invocation(AiInvocationStatus.RUNNING, 2, NOW.plusSeconds(90), null, 1L);
        when(repository.findByIdForUpdate(1L, 10L, 9001L)).thenReturn(Optional.of(firstRead), Optional.of(secondRead));
        when(repository.updateIfVersionMatches(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(false, true);

        service.asyncTerminalFailure(new AiInvocationLifecycleCommands.AsyncTerminalFailure(
                1L,
                10L,
                9001L,
                7001L,
                "AI_ASYNC_JOB_FAILED",
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("status", "FAILED").toString()
        ));

        ArgumentCaptor<AiInvocation> captor = ArgumentCaptor.forClass(AiInvocation.class);
        verify(repository, times(2)).updateIfVersionMatches(captor.capture(), org.mockito.ArgumentMatchers.anyLong());
        assertThat(captor.getAllValues().get(1).status()).isEqualTo(AiInvocationStatus.FAILED);
    }

    @Test
    void completionRetainsRequestAlongsideResponseUntilTheSameDeadline() {
        AiInvocation running = invocation(AiInvocationStatus.RUNNING, 1, NOW.plusSeconds(90), null);
        when(repository.findByIdForUpdate(1L, 10L, 9001L)).thenReturn(Optional.of(running));
        when(repository.updateIfVersionMatches(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(true);
        service.complete(new AiInvocationLifecycleCommands.Complete(
                1L, 10L, 9001L, 1, new tools.jackson.databind.json.JsonMapper().createObjectNode().put("ok", true), "{}", "provider-1"));
        ArgumentCaptor<AiInvocation> captor = ArgumentCaptor.forClass(AiInvocation.class);
        verify(repository).updateIfVersionMatches(captor.capture(), org.mockito.ArgumentMatchers.eq(0L));
        assertThat(captor.getValue().requestPayload()).isEqualTo(running.requestPayload());
        assertThat(captor.getValue().requestRedactedAt()).isNull();
        assertThat(captor.getValue().retentionExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
    }

    @Test
    void newRequestsAlwaysRecordTheGovernedDeadline() {
        when(repository.updateIfVersionMatches(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(true);
        when(payloadCodec.encode(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(invocation(AiInvocationStatus.PENDING, 0, null, NOW).requestPayload());
        for (String requestKey : List.of("request-a", "request-b")) {
            service.claimOrReplay(new AiInvocationLifecycleCommands.CreateOrClaim(
                    1L, 10L, AiInvocationType.STRUCTURED_USE_CASE, "summary", "test", "1", 1,
                    "test-provider", "test-model", requestKey,
                    new tools.jackson.databind.json.JsonMapper().createObjectNode().put("question", requestKey), Duration.ofSeconds(90)));
        }
        ArgumentCaptor<AiInvocation> captor = ArgumentCaptor.forClass(AiInvocation.class);
        verify(repository, times(2)).insert(captor.capture());
        assertThat(captor.getAllValues().get(0).retentionExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
        assertThat(captor.getAllValues().get(1).retentionExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
    }

    @Test
    void permanentFailureRecordsTheGovernedRetentionDeadline() {
        AiInvocation running = invocation(AiInvocationStatus.RUNNING, 1, NOW.plusSeconds(90), null);
        when(repository.findByIdForUpdate(1L, 10L, 9001L)).thenReturn(Optional.of(running));
        when(repository.updateIfVersionMatches(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(true);
        service.permanentFailure(new AiInvocationLifecycleCommands.Fail(
                1L, 10L, 9001L, 1, "AI_PROVIDER_HTTP_400", "{}", Duration.ofSeconds(30)));
        ArgumentCaptor<AiInvocation> captor = ArgumentCaptor.forClass(AiInvocation.class);
        verify(repository).updateIfVersionMatches(captor.capture(), org.mockito.ArgumentMatchers.eq(0L));
        assertThat(captor.getValue().requestPayload()).isEqualTo(running.requestPayload());
        assertThat(captor.getValue().responsePayload()).isNull();
        assertThat(captor.getValue().retentionExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
    }

    @Test
    void completionWithoutAPreviousDeadlineKeepsRequestAndResponse() {
        AiInvocation running = invocation(AiInvocationStatus.RUNNING, 1, NOW.plusSeconds(90), null);
        when(repository.findByIdForUpdate(1L, 10L, 9001L)).thenReturn(Optional.of(running));
        when(repository.updateIfVersionMatches(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(true);
        when(payloadCodec.fingerprint(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(new AiPayloadDigest("a".repeat(64)));
        when(payloadCodec.encode(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(running.requestPayload());
        service.complete(new AiInvocationLifecycleCommands.Complete(
                1L, 10L, 9001L, 1, new tools.jackson.databind.json.JsonMapper().createObjectNode(), "{}", null));
        ArgumentCaptor<AiInvocation> captor = ArgumentCaptor.forClass(AiInvocation.class);
        verify(repository).updateIfVersionMatches(captor.capture(), org.mockito.ArgumentMatchers.eq(0L));
        assertThat(captor.getValue().hasRetainedRequest()).isTrue();
        assertThat(captor.getValue().hasRetainedResult()).isTrue();
        assertThat(captor.getValue().retentionExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
        assertThat(captor.getValue().requestPayload().fingerprint()).isEqualTo(running.requestPayload().fingerprint());
    }

    @Test
    void asyncSuccessHookLeavesCompletedPayloadsAndDeadlineIntact() {
        AiInvocation running = invocation(AiInvocationStatus.RUNNING, 1, NOW.plusSeconds(90), null);
        var current = new java.util.concurrent.atomic.AtomicReference<>(running);
        when(repository.findByIdForUpdate(1L, 10L, 9001L)).thenAnswer(ignored -> Optional.of(current.get()));
        when(repository.updateIfVersionMatches(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenAnswer(call -> { current.set(call.getArgument(0)); return true; });
        when(payloadCodec.encode(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(running.requestPayload());
        when(payloadCodec.fingerprint(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(running.requestPayload().fingerprint());
        service.complete(new AiInvocationLifecycleCommands.Complete(
                1L, 10L, 9001L, 1, new tools.jackson.databind.json.JsonMapper().createObjectNode(), "{}", null));
        var hook = new io.saasforge.ai.adapter.asynctask.AiInvocationAsyncJobHook(service, new tools.jackson.databind.json.JsonMapper());
        var job = mock(io.saasforge.asynctask.core.AsyncJob.class);
        when(job.status()).thenReturn(io.saasforge.asynctask.core.AsyncJobStatus.SUCCEEDED);
        when(job.jobType()).thenReturn(io.saasforge.ai.adapter.asynctask.AiAsyncJobHandler.JOB_TYPE);
        when(job.bizType()).thenReturn("ai_invocation");
        when(job.bizId()).thenReturn("9001");
        when(job.payload()).thenReturn(java.util.Map.of("invocationId", "9001"));
        when(job.sourceAppId()).thenReturn(1L);
        when(job.tenantId()).thenReturn(10L);
        hook.onSucceeded(job);
        assertThat(current.get().hasRetainedRequest()).isTrue();
        assertThat(current.get().hasRetainedResult()).isTrue();
        assertThat(current.get().retentionExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
    }

    @Test
    void expiredNonReplayableStreamRetainsItsRequestUntilTheDeadline() {
        AiInvocation expired = invocation(AiInvocationStatus.RUNNING, 1, NOW.minusSeconds(1), null)
                .withExpiredReclaimAllowed(false, NOW.minusSeconds(30));
        when(repository.findByIdempotencyKey(1L, 10L, AiInvocationType.STRUCTURED_USE_CASE,
                "document-summary", "kyc", "100", "idem-1")).thenReturn(Optional.of(expired));
        when(payloadCodec.fingerprint(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(expired.requestPayload().fingerprint());
        when(repository.updateIfVersionMatches(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(true);

        AiInvocationClaimResult result = service.claimOrReplay(new AiInvocationLifecycleCommands.CreateOrClaim(
                1L, 10L, AiInvocationType.STRUCTURED_USE_CASE, "document-summary", "kyc", "100", 3,
                "openai-compatible", "gpt-test", "idem-1", new tools.jackson.databind.json.JsonMapper().createObjectNode(), Duration.ofSeconds(90), false));

        assertThat(result).isInstanceOf(AiInvocationClaimResult.TerminalFailure.class);
        ArgumentCaptor<AiInvocation> captor = ArgumentCaptor.forClass(AiInvocation.class);
        verify(repository).updateIfVersionMatches(captor.capture(), org.mockito.ArgumentMatchers.eq(0L));
        assertThat(captor.getValue().providerErrorCode()).isEqualTo("AI_STREAM_OUTCOME_UNKNOWN");
        assertThat(captor.getValue().requestPayload()).isEqualTo(expired.requestPayload());
        assertThat(captor.getValue().requestRedactedAt()).isNull();
        assertThat(captor.getValue().retentionExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
    }

    @Test
    void expiredTerminalRequestCannotBeReusedBeforeCleanupButActiveExecutionCanContinue() {
        AiInvocation running = invocation(AiInvocationStatus.RUNNING, 1, NOW.plusSeconds(90), null)
                .withRetentionExpiresAt(NOW, NOW);
        AiInvocation terminal = running.failed("AI_PROVIDER_HTTP_400", "{}", NOW);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.revealRequest(terminal))
                .isInstanceOf(IllegalStateException.class).hasMessage("AI invocation request retention has expired");
        service.revealRequest(running);
        verify(payloadCodec).decode(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(running.requestPayload()));
    }

    private static AiInvocation invocation(
            AiInvocationStatus status,
            int attemptCount,
            Instant leaseExpiresAt,
            Instant nextAttemptAt
    ) {
        return invocation(status, attemptCount, leaseExpiresAt, nextAttemptAt, 0L);
    }

    private static AiInvocation invocation(
            AiInvocationStatus status,
            int attemptCount,
            Instant leaseExpiresAt,
            Instant nextAttemptAt,
            Long versionNo
    ) {
        return new AiInvocation(9001L, 1L, 10L, 7001L, AiInvocationType.STRUCTURED_USE_CASE, "document-summary", "kyc", "100", 3, "openai-compatible", "gpt-test", "idem-1", status, attemptCount, leaseExpiresAt, nextAttemptAt, NOW.minusSeconds(30), new AiStoredPayload("request-payload", new AiPayloadDigest("a".repeat(64))
                ), null, null, null, "{}", null, null, (NOW.minusSeconds(60)).plusSeconds(2592000), NOW.minusSeconds(60), null, NOW.minusSeconds(30), versionNo, true);
    }

    private static AiInvocation agentInvocation(AiInvocationStatus status) {
        return new AiInvocation(9001L, 1L, 10L, null, AiInvocationType.AGENT_MODEL_TURN, null, "AGENT_RUN", "3001", null, "openai-compatible", "gpt-test", "agent-run:3001:model:1", status, 1, null, NOW.plusSeconds(30), NOW.minusSeconds(30), new AiStoredPayload("request-payload", new AiPayloadDigest("a".repeat(64))
                ), null, null, null, "{}", null, null, (NOW.minusSeconds(60)).plusSeconds(2592000), NOW.minusSeconds(60), null, NOW.minusSeconds(30), 0L, true);
    }
}
