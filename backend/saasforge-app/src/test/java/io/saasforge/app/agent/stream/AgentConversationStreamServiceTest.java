package io.saasforge.app.agent.stream;

import io.saasforge.agent.application.security.AgentIdentityUnavailableException;
import io.saasforge.agent.application.thread.AgentConversationQueryService;
import io.saasforge.agent.application.thread.AgentConversationViews;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentConversationStreamServiceTest {
    private static final Long THREAD_ID = 6001L;
    private static final String PREVIOUS = "a".repeat(64);
    private static final String CURRENT = "b".repeat(64);
    private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");
    private static final SecurityContext CONNECTING = securityContext("connecting");
    private static final SecurityContext FRESH = securityContext("fresh");
    private static final AgentEventViewerSnapshot VIEWER = AgentEventViewerSnapshot.from(CONNECTING);

    private final AgentConversationQueryService query = mock(AgentConversationQueryService.class);
    private final AgentEventViewerSecurityContextResolver resolver = mock(AgentEventViewerSecurityContextResolver.class);
    private final TaskScheduler scheduler = mock(TaskScheduler.class);
    private final Clock clock = mock(Clock.class);
    private final AgentConversationStreamService service = new AgentConversationStreamService(
            query, resolver, scheduler, clock);
    private final ArrayDeque<ScheduledPoll> scheduled = new ArrayDeque<>();

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(NOW);
        when(scheduler.schedule(any(Runnable.class), any(Instant.class))).thenAnswer(call -> {
            var poll = new ScheduledPoll(call.getArgument(0), call.getArgument(1), mock(ScheduledFuture.class));
            scheduled.add(poll);
            return poll.future();
        });
        when(query.head(CONNECTING, THREAD_ID)).thenReturn(head(PREVIOUS, AgentRunStatus.RUNNING));
        when(resolver.resolve(VIEWER)).thenReturn(FRESH);
    }

    @Test
    void refreshesAuthorityForEachPollAndEmitsOnlyChangedHeads() throws Exception {
        var changed = head(CURRENT, AgentRunStatus.SUCCEEDED);
        when(query.head(FRESH, THREAD_ID)).thenReturn(head(PREVIOUS, AgentRunStatus.RUNNING), changed);
        SseEmitter emitter = mock(SseEmitter.class);
        service.open(CONNECTING, THREAD_ID, PREVIOUS, emitter);

        assertThat(scheduled.getFirst().time()).isEqualTo(NOW);
        scheduled.removeFirst().task().run();
        assertThat(scheduled.getFirst().time()).isEqualTo(NOW.plusSeconds(1));
        scheduled.removeFirst().task().run();

        assertThat(emitted(emitter, 2)).satisfiesExactly(
                frame -> assertThat(frame).containsExactly(":heartbeat\n\n"),
                frame -> assertThat(frame).containsExactly(
                        "id:" + CURRENT + "\nevent:conversation\ndata:", changed, "\n\n"));
        verify(query).head(CONNECTING, THREAD_ID);
        verify(query, times(2)).head(FRESH, THREAD_ID);
        verify(resolver, times(2)).resolve(VIEWER);
        assertThat(scheduled).hasSize(1);
    }

    @Test
    void sendsUnavailableAndStopsOnRevocation() throws Exception {
        when(resolver.resolve(VIEWER)).thenReturn(FRESH).thenThrow(new AgentIdentityUnavailableException());
        var initial = head(PREVIOUS, AgentRunStatus.RUNNING);
        when(query.head(FRESH, THREAD_ID)).thenReturn(initial);
        SseEmitter emitter = mock(SseEmitter.class);
        service.open(CONNECTING, THREAD_ID, null, emitter);

        scheduled.removeFirst().task().run();
        scheduled.removeFirst().task().run();

        assertThat(emitted(emitter, 2)).satisfiesExactly(
                frame -> assertThat(frame).contains(initial),
                frame -> assertThat(frame.getFirst()).asString().startsWith("event:unavailable\ndata:"));
        verify(query).head(FRESH, THREAD_ID);
        verify(emitter).complete();
        assertThat(scheduled).isEmpty();
    }

    @Test
    void authorizesOwnershipBeforeOpeningTheStream() {
        when(query.head(CONNECTING, THREAD_ID)).thenThrow(
                new ApplicationException(ErrorType.NOT_FOUND, "AGENT_THREAD_NOT_FOUND", "thread not found"));
        SseEmitter emitter = mock(SseEmitter.class);
        assertThatThrownBy(() -> service.open(CONNECTING, THREAD_ID, null, emitter))
                .isInstanceOf(ApplicationException.class);
        verifyNoInteractions(emitter, scheduler, resolver);
    }

    @Test
    void stopsAtConnectionDeadlineBeforeDoingAnotherRead() throws Exception {
        SseEmitter emitter = mock(SseEmitter.class);
        service.open(CONNECTING, THREAD_ID, null, emitter);
        when(clock.instant()).thenReturn(NOW.plusSeconds(30));

        scheduled.removeFirst().task().run();

        verifyNoInteractions(resolver);
        verify(emitter).complete();
        assertThat(scheduled).isEmpty();
    }

    @Test
    void boundsOpenStreamsAndReleasesAdmissionWhenAClientDisconnects() {
        SseEmitter first = mock(SseEmitter.class);
        service.open(CONNECTING, THREAD_ID, null, first);
        for (int connection = 1; connection < 64; connection++) {
            service.open(CONNECTING, THREAD_ID, null, mock(SseEmitter.class));
        }
        assertThatThrownBy(() -> service.open(CONNECTING, THREAD_ID, null, mock(SseEmitter.class)))
                .isInstanceOfSatisfying(ApplicationException.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo("AGENT_CONVERSATION_STREAM_LIMIT"));

        var callback = ArgumentCaptor.forClass(Runnable.class);
        verify(first).onCompletion(callback.capture());
        callback.getValue().run();
        verify(scheduled.getFirst().future()).cancel(false);
        service.open(CONNECTING, THREAD_ID, null, mock(SseEmitter.class));
        assertThat(scheduled).hasSize(65);
    }

    private static List<List<Object>> emitted(SseEmitter emitter, int count) throws Exception {
        var frames = ArgumentCaptor.forClass(SseEmitter.SseEventBuilder.class);
        verify(emitter, times(count)).send(frames.capture());
        return frames.getAllValues().stream()
                .map(frame -> frame.build().stream().map(ResponseBodyEmitter.DataWithMediaType::getData).toList())
                .toList();
    }

    private static AgentConversationViews.Head head(String cursor, AgentRunStatus status) {
        return new AgentConversationViews.Head(THREAD_ID, AgentExecutionPurpose.PRODUCTION, 3L, cursor, null, false, false,
                new AgentConversationViews.Turn(
                7001L, 8001L, null, status, null, null, List.of()));
    }

    private static SecurityContext securityContext(String trace) {
        return new SecurityContext(
                new TenantContext(11L, "admin-11", "ADMIN", "Admin 11", 0L),
                new AppContext(22L, "platform", "Platform Console", 0L),
                Set.of(11L),
                new SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of(),
                Set.of("agent:run:read"),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                trace,
                AuthenticationMethod.BEARER,
                8501L
        );
    }

    private record ScheduledPoll(Runnable task, Instant time, ScheduledFuture<?> future) {}
}
