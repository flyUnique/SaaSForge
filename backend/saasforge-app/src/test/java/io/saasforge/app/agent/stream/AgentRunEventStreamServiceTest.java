package io.saasforge.app.agent.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.event.AgentRunEventQueryService;
import io.saasforge.agent.application.query.AgentRuntimeViews;
import io.saasforge.agent.application.security.AgentIdentityUnavailableException;
import io.saasforge.agent.core.run.AgentRunEventTypes;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Delayed;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.Trigger;

class AgentRunEventStreamServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-08-27T12:20:00Z");

    @Test
    void batchUsesFreshSecurityContextAndEmitsDurableSseIdsUntilTerminalEvent() throws Exception {
        AgentRunEventQueryService queryService = mock(AgentRunEventQueryService.class);
        AgentEventViewerSecurityContextResolver resolver = mock(AgentEventViewerSecurityContextResolver.class);
        RecordingTaskScheduler scheduler = new RecordingTaskScheduler();
        MutableClock clock = new MutableClock(NOW);
        AgentRunEventStreamService service = service(queryService, resolver, scheduler, clock, 2);
        AgentEventViewerSnapshot snapshot = snapshot();
        SecurityContext freshContext = securityContext(Set.of("agent:run:read"), "fresh-trace");
        when(resolver.resolve(snapshot)).thenReturn(freshContext);
        when(queryService.findAfter(freshContext, 6001L, 0L, 2))
                .thenReturn(new AgentRuntimeViews.EventPage(List.of(
                        event(7001L, 6001L, 1L, AgentRunEventTypes.RUN_STARTED),
                        event(7002L, 6001L, 2L, AgentRunEventTypes.RUN_SUCCEEDED)
                ), null));
        RecordingSink sink = new RecordingSink();

        AgentRunEventStreamService.StreamSession session = service.createSession(snapshot, 6001L, 0L, sink);
        session.runBatch();

        assertThat(sink.sent).extracting(SentEvent::id).containsExactly("1", "2");
        assertThat(sink.sent).extracting(SentEvent::name)
                .containsExactly(AgentRunEventTypes.RUN_STARTED, AgentRunEventTypes.RUN_SUCCEEDED);
        assertThat(sink.completed).isTrue();
        assertThat(sink.heartbeats).isZero();
        assertThat(scheduler.tasks).isEmpty();
        verify(queryService).findAfter(freshContext, 6001L, 0L, 2);
        verifyNoMoreInteractions(queryService);
    }

    @Test
    void emptyBatchSendsHeartbeatWithoutChangingCursorAndSchedulesNextPoll() throws Exception {
        AgentRunEventQueryService queryService = mock(AgentRunEventQueryService.class);
        AgentEventViewerSecurityContextResolver resolver = mock(AgentEventViewerSecurityContextResolver.class);
        RecordingTaskScheduler scheduler = new RecordingTaskScheduler();
        MutableClock clock = new MutableClock(NOW);
        AgentRunEventStreamService service = service(queryService, resolver, scheduler, clock, 3);
        AgentEventViewerSnapshot snapshot = snapshot();
        SecurityContext freshContext = securityContext(Set.of("agent:run:read"), "fresh-trace");
        when(resolver.resolve(snapshot)).thenReturn(freshContext);
        when(queryService.findAfter(freshContext, 6001L, 5L, 3))
                .thenReturn(new AgentRuntimeViews.EventPage(List.of(), null));
        RecordingSink sink = new RecordingSink();

        AgentRunEventStreamService.StreamSession session = service.createSession(snapshot, 6001L, 5L, sink);
        session.runBatch();

        assertThat(sink.heartbeats).isEqualTo(1);
        assertThat(sink.sent).isEmpty();
        assertThat(sink.completed).isFalse();
        assertThat(scheduler.tasks).hasSize(1);
        assertThat(scheduler.tasks.getFirst().startTime).isEqualTo(NOW.plusSeconds(5));
    }

    @Test
    void secondBatchRebuildsAuthorityAndClosesBeforeEmittingWhenIdentityOrPolicyFails() throws Exception {
        AgentRunEventQueryService queryService = mock(AgentRunEventQueryService.class);
        AgentEventViewerSecurityContextResolver resolver = mock(AgentEventViewerSecurityContextResolver.class);
        RecordingTaskScheduler scheduler = new RecordingTaskScheduler();
        MutableClock clock = new MutableClock(NOW);
        AgentRunEventStreamService service = service(queryService, resolver, scheduler, clock, 2);
        AgentEventViewerSnapshot snapshot = snapshot();
        SecurityContext firstContext = securityContext(Set.of("agent:run:read"), "first-trace");
        when(resolver.resolve(snapshot))
                .thenReturn(firstContext)
                .thenThrow(new AgentIdentityUnavailableException());
        when(queryService.findAfter(firstContext, 6001L, 0L, 2))
                .thenReturn(new AgentRuntimeViews.EventPage(List.of(), null));
        RecordingSink sink = new RecordingSink();

        AgentRunEventStreamService.StreamSession session = service.createSession(snapshot, 6001L, 0L, sink);
        session.runBatch();
        scheduler.tasks.getFirst().task.run();

        assertThat(sink.heartbeats).isEqualTo(1);
        assertThat(sink.sent).isEmpty();
        assertThat(sink.completed).isTrue();
        verify(queryService).findAfter(firstContext, 6001L, 0L, 2);
        verifyNoMoreInteractions(queryService);
    }

    @Test
    void policyFailureFromQueryClosesNormallyWithoutLeakingAsSseError() throws Exception {
        AgentRunEventQueryService queryService = mock(AgentRunEventQueryService.class);
        AgentEventViewerSecurityContextResolver resolver = mock(AgentEventViewerSecurityContextResolver.class);
        RecordingTaskScheduler scheduler = new RecordingTaskScheduler();
        MutableClock clock = new MutableClock(NOW);
        AgentRunEventStreamService service = service(queryService, resolver, scheduler, clock, 2);
        AgentEventViewerSnapshot snapshot = snapshot();
        SecurityContext freshContext = securityContext(Set.of("agent:run:read"), "fresh-trace");
        when(resolver.resolve(snapshot)).thenReturn(freshContext);
        when(queryService.findAfter(freshContext, 6001L, 0L, 2))
                .thenThrow(new ApplicationException(
                        ErrorType.FORBIDDEN,
                        "AGENT_RUNTIME_POLICY_DENIED",
                        "agent runtime policy denies event streaming"
                ));
        RecordingSink sink = new RecordingSink();

        service.createSession(snapshot, 6001L, 0L, sink).runBatch();

        assertThat(sink.completed).isTrue();
        assertThat(sink.error).isNull();
        assertThat(sink.sent).isEmpty();
    }

    @Test
    void clientDisconnectCancelsScheduledPoll() throws Exception {
        AgentRunEventQueryService queryService = mock(AgentRunEventQueryService.class);
        AgentEventViewerSecurityContextResolver resolver = mock(AgentEventViewerSecurityContextResolver.class);
        RecordingTaskScheduler scheduler = new RecordingTaskScheduler();
        MutableClock clock = new MutableClock(NOW);
        AgentRunEventStreamService service = service(queryService, resolver, scheduler, clock, 2);
        AgentEventViewerSnapshot snapshot = snapshot();
        SecurityContext freshContext = securityContext(Set.of("agent:run:read"), "fresh-trace");
        when(resolver.resolve(snapshot)).thenReturn(freshContext);
        when(queryService.findAfter(freshContext, 6001L, 0L, 2))
                .thenReturn(new AgentRuntimeViews.EventPage(List.of(), null));
        RecordingSink sink = new RecordingSink();
        AgentRunEventStreamService.StreamSession session = service.createSession(snapshot, 6001L, 0L, sink);

        session.runBatch();
        session.close();

        assertThat(scheduler.tasks).hasSize(1);
        assertThat(scheduler.tasks.getFirst().cancelled).isTrue();
    }

    @Test
    void rechecksAnswerAuthorityAfterBatchFetchBeforeSendingToSlowClient() {
        var query = mock(AgentRunEventQueryService.class);
        var resolver = mock(AgentEventViewerSecurityContextResolver.class);
        var scheduler = new RecordingTaskScheduler();
        var current = securityContext(Set.of("agent:run:read"), "viewer");
        when(resolver.resolve(snapshot())).thenReturn(current);
        when(query.findAfter(current, 6001L, 0, 2)).thenReturn(new AgentRuntimeViews.EventPage(
                List.of(event(7001L,6001L,1L,"ANSWER_DELTA")), null));
        when(query.findAfter(current, 6001L, 0, 1)).thenThrow(new ApplicationException(
                ErrorType.FORBIDDEN,"AGENT_SESSION_SOURCE_UNAVAILABLE","source revoked"));
        var sink = new RecordingSink();
        service(query,resolver,scheduler,new MutableClock(NOW),2).createSession(snapshot(),6001L,0,sink).runBatch();
        assertThat(sink.sent).isEmpty();
        assertThat(sink.completed).isTrue();
    }

    @Test
    void reconnectUsesOriginalCursorAndOnlyFreshlyProjectedAnswer() {
        var query = mock(AgentRunEventQueryService.class);
        var resolver = mock(AgentEventViewerSecurityContextResolver.class);
        var scheduler = new RecordingTaskScheduler();
        var current = securityContext(Set.of("agent:run:read"), "reconnected");
        when(resolver.resolve(snapshot())).thenReturn(current);
        var old = new AgentRuntimeViews.EventView(7006L,6001L,6L,"ANSWER_DELTA",
                OBJECT_MAPPER.createObjectNode().put("text","old-projection"),NOW);
        var fresh = new AgentRuntimeViews.EventView(7006L,6001L,6L,"ANSWER_DELTA",
                OBJECT_MAPPER.createObjectNode().put("available",false),NOW);
        when(query.findAfter(current,6001L,5,2)).thenReturn(new AgentRuntimeViews.EventPage(List.of(old),null));
        when(query.findAfter(current,6001L,5,1)).thenReturn(new AgentRuntimeViews.EventPage(List.of(fresh),null));
        var sink = new RecordingSink();
        var session = service(query,resolver,scheduler,new MutableClock(NOW),2).createSession(snapshot(),6001L,5,sink);
        session.runBatch();
        assertThat(sink.sent).hasSize(1);
        assertThat(sink.sent.getFirst().data().safePayload().toString()).doesNotContain("old-projection");
        assertThat(sink.sent.getFirst().id()).isEqualTo("6");
        session.close();
        assertThat(scheduler.tasks.getFirst().cancelled).isTrue();
    }

    private static AgentRunEventStreamService service(
            AgentRunEventQueryService queryService,
            AgentEventViewerSecurityContextResolver resolver,
            RecordingTaskScheduler scheduler,
            Clock clock,
            int batchSize
    ) {
        AgentRunEventStreamProperties properties = new AgentRunEventStreamProperties();
        properties.setBatchSize(batchSize);
        properties.setConnectionTimeout(Duration.ofSeconds(30));
        properties.setPollInterval(Duration.ofSeconds(5));
        return new AgentRunEventStreamService(queryService, resolver, scheduler, properties, clock);
    }

    private static AgentEventViewerSnapshot snapshot() {
        return new AgentEventViewerSnapshot(22L, 11L, PrincipalType.SYS_USER, 501L, 8501L);
    }

    private static AgentRuntimeViews.EventView event(Long eventId, Long runId, Long sequence, String eventType) {
        return new AgentRuntimeViews.EventView(
                eventId,
                runId,
                sequence,
                eventType,
                OBJECT_MAPPER.createObjectNode().put("phase", eventType),
                NOW.plusSeconds(sequence)
        );
    }

    private static SecurityContext securityContext(Set<String> permissions, String traceId) {
        return new SecurityContext(
                new TenantContext(11L, "tenant-11", "INTERNAL", "Tenant 11", 1L),
                new AppContext(22L, "platform", "Platform Console", 1L),
                Set.of(11L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin 501", "INTERNAL"),
                Set.of(),
                permissions,
                List.of(new SecurityDataScope("agent:run", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                traceId,
                AuthenticationMethod.BEARER,
                8501L
        );
    }

    private record SentEvent(String id, String name, AgentRuntimeViews.EventView data) {
    }

    private static final class RecordingSink implements AgentRunEventStreamService.EventSink {

        private final List<SentEvent> sent = new ArrayList<>();
        private int heartbeats;
        private boolean completed;
        private Throwable error;

        @Override
        public void send(AgentRuntimeViews.EventView event) throws IOException {
            sent.add(new SentEvent(event.sequence().toString(), event.eventType(), event));
        }

        @Override
        public void heartbeat() throws IOException {
            heartbeats += 1;
        }

        @Override
        public void complete() {
            completed = true;
        }

        @Override
        public void completeWithError(Throwable throwable) {
            error = throwable;
            completed = true;
        }
    }

    private static final class RecordingTaskScheduler implements TaskScheduler {

        private final List<ScheduledTask> tasks = new ArrayList<>();

        @Override
        public ScheduledFuture<?> schedule(Runnable task, Trigger trigger) {
            throw new UnsupportedOperationException("trigger scheduling is not used by agent event streams");
        }

        @Override
        public ScheduledFuture<?> schedule(Runnable task, Instant startTime) {
            ScheduledTask scheduled = new ScheduledTask(task, startTime);
            tasks.add(scheduled);
            return scheduled;
        }

        @Override
        public ScheduledFuture<?> scheduleAtFixedRate(Runnable task, Instant startTime, Duration period) {
            throw new UnsupportedOperationException("fixed-rate scheduling is not used by agent event streams");
        }

        @Override
        public ScheduledFuture<?> scheduleAtFixedRate(Runnable task, Duration period) {
            throw new UnsupportedOperationException("fixed-rate scheduling is not used by agent event streams");
        }

        @Override
        public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, Instant startTime, Duration delay) {
            throw new UnsupportedOperationException("fixed-delay scheduling is not used by agent event streams");
        }

        @Override
        public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, Duration delay) {
            throw new UnsupportedOperationException("fixed-delay scheduling is not used by agent event streams");
        }
    }

    private static final class ScheduledTask implements ScheduledFuture<Object> {

        private final Runnable task;
        private final Instant startTime;
        private boolean cancelled;

        private ScheduledTask(Runnable task, Instant startTime) {
            this.task = task;
            this.startTime = startTime;
        }

        @Override
        public long getDelay(TimeUnit unit) {
            return 0L;
        }

        @Override
        public int compareTo(Delayed other) {
            return 0;
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            cancelled = true;
            return true;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        @Override
        public boolean isDone() {
            return cancelled;
        }

        @Override
        public Object get() {
            return null;
        }

        @Override
        public Object get(long timeout, TimeUnit unit) {
            return null;
        }
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
