package io.saasforge.agent.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.query.AgentRuntimeQueryService;
import io.saasforge.agent.application.query.AgentRuntimeViews;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.core.idempotency.AgentIdempotencyConflictException;
import io.saasforge.agent.core.run.AgentRunReplay;
import io.saasforge.agent.core.run.AgentRunReplayMode;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.agent.port.runtime.AgentRunReplayRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentRunReplayServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-17T00:00:00Z");
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    @Mock
    private AgentRuntimeQueryService queries;
    @Mock
    private AgentThreadService threads;
    @Mock
    private AgentRunSubmissionService submissions;
    @Mock
    private AgentRunReplayRepository replays;

    private AgentRunReplayService service;

    @BeforeEach
    void setUp() {
        service = new AgentRunReplayService(
                queries, threads, submissions, replays, new ImmediateTransactions(),
                () -> 91L, Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void replayCreatesIndependentRunPinnedToTheOriginalReleaseAndRecordsLineage() {
        SecurityContext context = context();
        AgentRuntimeViews.RunSummary source = runSummary(AgentRunStatus.SUCCEEDED);
        when(replays.findBySourceAndIdempotencyKey(any(), any(), any())).thenReturn(Optional.empty());
        when(queries.getRunSummary(context, 60L)).thenReturn(source);
        when(threads.get(context, 30L)).thenReturn(thread());
        when(threads.getMessage(context, 30L, 50L)).thenReturn(message());
        when(submissions.submit(any())).thenReturn(new SubmitAgentRunResult(
                31L, 51L, 61L, 71L, 1, AgentRunStatus.QUEUED, true, false
        ));

        AgentRunReplayResult result = service.replay(context, 60L, new AgentRunReplayCommand("replay-1", null));

        ArgumentCaptor<SubmitAgentRunCommand> commandCaptor = ArgumentCaptor.forClass(SubmitAgentRunCommand.class);
        verify(submissions).submit(commandCaptor.capture());
        SubmitAgentRunCommand submitted = commandCaptor.getValue();
        assertThat(submitted.threadId()).isNull();
        assertThat(submitted.agentReleaseId()).isEqualTo(40L);
        assertThat(submitted.userMessageContent()).isEqualTo(OBJECT_MAPPER.createObjectNode().put("text", "retry this"));
        assertThat(submitted.asyncJobMetadata()).containsEntry("source", "AGENT_DEBUG_REPLAY")
                .containsEntry("sourceRunId", "60");
        assertThat(result.replay().mode()).isEqualTo(AgentRunReplayMode.REPLAY);
        assertThat(result.replay().replayRunId()).isEqualTo(61L);
        ArgumentCaptor<AgentRunReplay> replayCaptor = ArgumentCaptor.forClass(AgentRunReplay.class);
        verify(replays).insert(replayCaptor.capture());
        assertThat(replayCaptor.getValue().requestedById()).isEqualTo(7L);
    }

    @Test
    void replayRejectsANonTerminalSourceBeforeReadingSensitiveInput() {
        SecurityContext context = context();
        when(replays.findBySourceAndIdempotencyKey(any(), any(), any())).thenReturn(Optional.empty());
        when(queries.getRunSummary(context, 60L)).thenReturn(runSummary(AgentRunStatus.RUNNING));

        assertThatThrownBy(() -> service.replay(context, 60L, new AgentRunReplayCommand("replay-1", null)))
                .isInstanceOf(ApplicationException.class)
                .extracting(error -> ((ApplicationException) error).errorCode())
                .isEqualTo("AGENT_REPLAY_SOURCE_NOT_TERMINAL");

        verify(threads, never()).getMessage(any(), any(), any());
        verify(submissions, never()).submit(any());
        verify(replays, never()).insert(any());
    }

    @Test
    void receiptIsReadOnlyAndRequiresAVisibleSourceAndTheExactCaller() {
        var context = context();
        var scope = new AgentRuntimeScope(11L, 22L);
        var accepted = new AgentRunReplay(91L, scope, 60L, 61L, AgentRunReplayMode.FORK,
                "fork", PrincipalType.SYS_USER, 7L, NOW);
        when(queries.getRunSummary(context, 60L)).thenReturn(runSummary(AgentRunStatus.SUCCEEDED));
        when(replays.findBySourceAndIdempotencyKey(scope, 60L, "fork")).thenReturn(Optional.of(accepted));
        when(replays.findBySourceAndIdempotencyKey(scope, 60L, "other"))
                .thenReturn(Optional.of(new AgentRunReplay(92L, scope, 60L, 62L, AgentRunReplayMode.REPLAY,
                        "other", PrincipalType.SYS_USER, 8L, NOW)));
        when(replays.findBySourceAndIdempotencyKey(scope, 60L, "other-type"))
                .thenReturn(Optional.of(new AgentRunReplay(93L, scope, 60L, 63L, AgentRunReplayMode.REPLAY,
                        "other-type", PrincipalType.CUSTOMER, 7L, NOW)));
        assertThat(service.findReceipt(context, 60L, "fork")).contains(accepted);
        assertThat(service.findReceipt(context, 60L, "other")).isEmpty();
        assertThat(service.findReceipt(context, 60L, "other-type")).isEmpty();
        assertThat(service.findReceipt(context, 60L, "missing")).isEmpty();
        when(queries.getRunSummary(context, 99L)).thenThrow(new IllegalStateException("unavailable"));
        assertThatThrownBy(() -> service.findReceipt(context, 99L, "fork"))
                .isInstanceOf(IllegalStateException.class);
        verify(replays, never()).findBySourceAndIdempotencyKey(scope, 99L, "fork");
        verify(threads, never()).getMessage(any(), any(), any());
        verify(submissions, never()).submit(any());
        verify(replays, never()).insert(any());
    }

    @Test
    void forkRetryRequiresTheOriginalContentAndDoesNotCreateASecondRun() {
        var context = context();
        var scope = new AgentRuntimeScope(11L, 22L);
        var fork = new AgentRunReplay(91L, scope, 60L, 61L, AgentRunReplayMode.FORK,
                "fork", PrincipalType.SYS_USER, 7L, NOW);
        when(queries.getRunSummary(context, 60L)).thenReturn(runSummary(AgentRunStatus.SUCCEEDED));
        when(replays.findBySourceAndIdempotencyKey(scope, 60L, "fork")).thenReturn(Optional.empty());
        when(threads.get(context, 30L)).thenReturn(thread());
        when(submissions.submit(any())).thenReturn(new SubmitAgentRunResult(
                31L, 51L, 61L, 71L, 1, AgentRunStatus.QUEUED, true, false));
        var request = new AgentRunReplayCommand("fork", OBJECT_MAPPER.createObjectNode().put("text", "original"));
        service.replay(context, 60L, request);
        var sent = ArgumentCaptor.forClass(SubmitAgentRunCommand.class);
        verify(submissions).submit(sent.capture());
        when(replays.findBySourceAndIdempotencyKey(scope, 60L, "fork")).thenReturn(Optional.of(fork));
        when(submissions.matchesRequest(eq(scope), eq(61L), eq("fork"), any()))
                .thenAnswer(call -> sent.getValue().requestHash().equals(call.getArgument(3)));
        assertThat(service.replay(context, 60L, request).replay()).isEqualTo(fork);
        assertThatThrownBy(() -> service.replay(context, 60L, new AgentRunReplayCommand(
                "fork", OBJECT_MAPPER.createObjectNode().put("text", "changed"))))
                .isInstanceOf(AgentIdempotencyConflictException.class);
        verify(submissions).submit(any());
        verify(replays).insert(any());
    }

    @Test
    void replayCannotReinterpretTheSameKeyAsAForkOrAcceptAnotherActorsReceipt() {
        var context = context();
        var scope = new AgentRuntimeScope(11L, 22L);
        when(queries.getRunSummary(context, 60L)).thenReturn(runSummary(AgentRunStatus.SUCCEEDED));
        when(replays.findBySourceAndIdempotencyKey(scope, 60L, "same-key"))
                .thenReturn(Optional.of(new AgentRunReplay(91L, scope, 60L, 61L, AgentRunReplayMode.REPLAY,
                        "same-key", PrincipalType.SYS_USER, 7L, NOW)));
        when(replays.findBySourceAndIdempotencyKey(scope, 60L, "other-key"))
                .thenReturn(Optional.of(new AgentRunReplay(92L, scope, 60L, 62L, AgentRunReplayMode.REPLAY,
                        "other-key", PrincipalType.SYS_USER, 8L, NOW)));
        assertThatThrownBy(() -> service.replay(context, 60L,
                new AgentRunReplayCommand("same-key", OBJECT_MAPPER.createObjectNode().put("text", "fork"))))
                .isInstanceOf(AgentIdempotencyConflictException.class);
        assertThatThrownBy(() -> service.replay(context, 60L, new AgentRunReplayCommand("other-key", null)))
                .isInstanceOf(AgentIdempotencyConflictException.class);
        verify(submissions, never()).submit(any());
        verify(replays, never()).insert(any());
    }

    @Test
    void idempotentReplayChecksSourceVisibilityWithoutReadingTheRetainedInputAgain() {
        SecurityContext context = context();
        AgentRunReplay existing = new AgentRunReplay(
                91L, new AgentRuntimeScope(11L, 22L),
                60L, 61L, AgentRunReplayMode.REPLAY, "replay-1", PrincipalType.SYS_USER, 7L, NOW
        );
        when(queries.getRunSummary(context, 60L)).thenReturn(runSummary(AgentRunStatus.SUCCEEDED));
        when(replays.findBySourceAndIdempotencyKey(any(), any(), any())).thenReturn(Optional.of(existing));

        AgentRunReplayResult result = service.replay(
                context, 60L, new AgentRunReplayCommand("replay-1", null)
        );

        assertThat(result.replay()).isEqualTo(existing);
        assertThat(result.submission()).isNull();
        verify(queries).getRunSummary(context, 60L);
        verify(threads, never()).getMessage(any(), any(), any());
        verify(submissions, never()).submit(any());
    }

    private static AgentRuntimeViews.RunSummary runSummary(AgentRunStatus status) {
        return new AgentRuntimeViews.RunSummary(
                60L, 30L, 40L, 50L, 70L, status, null, false, 3L, null,
                null, NOW.minusSeconds(30), NOW.plusSeconds(900), NOW.minusSeconds(20),
                status == AgentRunStatus.RUNNING ? null : NOW.minusSeconds(5), "trace-run", 1L
        );
    }

    private static AgentRuntimeViews.ThreadView thread() {
        return new AgentRuntimeViews.ThreadView(
                30L, 20L, 40L, PrincipalType.SYS_USER, 7L, AuthenticationMethod.BEARER,
                1, NOW.minusSeconds(60), 1L, false, AgentDataClassification.CONFIDENTIAL,
                Duration.ofDays(7), Duration.ofMinutes(15)
        );
    }

    private static AgentRuntimeViews.MessageDetail message() {
        return new AgentRuntimeViews.MessageDetail(
                50L, 30L, null, 1, AgentMessageRole.USER, AgentDataClassification.CONFIDENTIAL,
                "retry this", OBJECT_MAPPER.createObjectNode().put("text", "retry this"),
                NOW.plus(Duration.ofDays(7)), PrincipalType.SYS_USER, 7L, NOW.minusSeconds(30)
        );
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(11L, "tenant", "COMPANY", "Tenant", 1L),
                new AppContext(22L, "platform", "Platform Console", 1L),
                Set.of(11L), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7L, "Admin", "INTERNAL"),
                Set.of("OPS"), Set.of("agent:run:replay"),
                List.of(new SecurityDataScope("agent:run", DataScopeType.ALL, null)),
                null, Set.of(), Set.of(), "trace-replay", AuthenticationMethod.BEARER, 17L
        );
    }

    private static final class ImmediateTransactions implements TransactionOperations {
        @Override
        public <T> T execute(TransactionCallback<T> action) throws TransactionException {
            return action.doInTransaction(new SimpleTransactionStatus());
        }
    }
}
