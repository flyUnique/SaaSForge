package io.saasforge.app.agent.stream;

import io.saasforge.agent.application.event.AgentRunEventQueryService;
import io.saasforge.agent.application.query.AgentRuntimeViews;
import io.saasforge.agent.core.run.AgentRunEventTypes;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.SecurityContext;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

public class AgentRunEventStreamService {

    private final AgentRunEventQueryService queryService;
    private final AgentEventViewerSecurityContextResolver securityContextResolver;
    private final TaskScheduler taskScheduler;
    private final AgentRunEventStreamProperties properties;
    private final Clock clock;

    public AgentRunEventStreamService(
            AgentRunEventQueryService queryService,
            AgentEventViewerSecurityContextResolver securityContextResolver,
            TaskScheduler taskScheduler,
            AgentRunEventStreamProperties properties,
            Clock clock
    ) {
        this.queryService = Objects.requireNonNull(queryService, "queryService must not be null");
        this.securityContextResolver = Objects.requireNonNull(
                securityContextResolver,
                "securityContextResolver must not be null"
        );
        this.taskScheduler = Objects.requireNonNull(taskScheduler, "taskScheduler must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.properties.validate();
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public SseEmitter open(SecurityContext context, Long runId, long afterSequence) {
        AgentEventViewerSnapshot snapshot = AgentEventViewerSnapshot.from(context);
        SseEmitter emitter = new SseEmitter(properties.getConnectionTimeout().toMillis());
        StreamSession session = createSession(snapshot, runId, afterSequence, new SseEmitterSink(emitter));
        emitter.onCompletion(session::close);
        emitter.onTimeout(session::close);
        emitter.onError(ignored -> session.close());
        session.start();
        return emitter;
    }

    StreamSession createSession(
            AgentEventViewerSnapshot snapshot,
            Long runId,
            long afterSequence,
            EventSink sink
    ) {
        return new StreamSession(
                queryService,
                securityContextResolver,
                taskScheduler,
                properties,
                clock,
                snapshot,
                runId,
                afterSequence,
                sink
        );
    }

    interface EventSink {

        void send(AgentRuntimeViews.EventView event) throws IOException;

        void heartbeat() throws IOException;

        void complete();

        void completeWithError(Throwable throwable);
    }

    static final class StreamSession {

        private final AgentRunEventQueryService queryService;
        private final AgentEventViewerSecurityContextResolver securityContextResolver;
        private final TaskScheduler taskScheduler;
        private final int batchSize;
        private final Duration pollInterval;
        private final Clock clock;
        private final AgentEventViewerSnapshot snapshot;
        private final Long runId;
        private final EventSink sink;
        private final Instant expiresAt;

        private long cursor;
        private boolean closed;
        private ScheduledFuture<?> scheduledFuture;

        private StreamSession(
                AgentRunEventQueryService queryService,
                AgentEventViewerSecurityContextResolver securityContextResolver,
                TaskScheduler taskScheduler,
                AgentRunEventStreamProperties properties,
                Clock clock,
                AgentEventViewerSnapshot snapshot,
                Long runId,
                long afterSequence,
                EventSink sink
        ) {
            this.queryService = Objects.requireNonNull(queryService, "queryService must not be null");
            this.securityContextResolver = Objects.requireNonNull(
                    securityContextResolver,
                    "securityContextResolver must not be null"
            );
            this.taskScheduler = Objects.requireNonNull(taskScheduler, "taskScheduler must not be null");
            this.batchSize = properties.getBatchSize();
            this.pollInterval = properties.getPollInterval();
            this.clock = Objects.requireNonNull(clock, "clock must not be null");
            this.snapshot = Objects.requireNonNull(snapshot, "snapshot must not be null");
            this.runId = AgentContracts.requirePositiveId(runId, "runId");
            this.cursor = AgentContracts.requireNonNegative(afterSequence, "afterSequence");
            this.sink = Objects.requireNonNull(sink, "sink must not be null");
            this.expiresAt = clock.instant().plus(properties.getConnectionTimeout());
        }

        void start() {
            schedule(Duration.ZERO);
        }

        void runBatch() {
            if (isClosed()) {
                return;
            }
            if (!clock.instant().isBefore(expiresAt)) {
                complete();
                return;
            }
            try {
                SecurityContext currentContext = securityContextResolver.resolve(snapshot);
                AgentRuntimeViews.EventPage page = queryService.findAfter(currentContext, runId, cursor, batchSize);
                boolean terminalEventSeen = false;
                for (AgentRuntimeViews.EventView event : page.items()) {
                    if (isClosed()) {
                        return;
                    }
                    // A slow connection can outlive authorization of the batch fetched above.
                    if (event.eventType().startsWith("ANSWER_")) {
                        var fresh = queryService.findAfter(securityContextResolver.resolve(snapshot), runId, event.sequence() - 1, 1);
                        if (fresh.items().isEmpty() || !fresh.items().getFirst().eventId().equals(event.eventId())) {
                            complete();
                            return;
                        }
                        sink.send(fresh.items().getFirst());
                    } else {
                        sink.send(event);
                    }
                    cursor = event.sequence();
                    terminalEventSeen = terminalEventSeen || isTerminal(event.eventType());
                }
                if (terminalEventSeen || !clock.instant().isBefore(expiresAt)) {
                    complete();
                    return;
                }
                if (page.items().isEmpty()) {
                    sink.heartbeat();
                }
                scheduleNextPollOrComplete();
            } catch (ApplicationException exception) {
                complete();
            } catch (IOException exception) {
                complete();
            } catch (RuntimeException exception) {
                completeWithError(exception);
            }
        }

        synchronized void close() {
            if (closed) {
                return;
            }
            closed = true;
            if (scheduledFuture != null) {
                scheduledFuture.cancel(false);
            }
        }

        private void scheduleNextPollOrComplete() {
            if (!clock.instant().plus(pollInterval).isBefore(expiresAt)) {
                complete();
                return;
            }
            schedule(pollInterval);
        }

        private synchronized void schedule(Duration delay) {
            if (closed) {
                return;
            }
            scheduledFuture = taskScheduler.schedule(this::runBatch, clock.instant().plus(delay));
        }

        private void complete() {
            close();
            sink.complete();
        }

        private void completeWithError(Throwable throwable) {
            close();
            sink.completeWithError(throwable);
        }

        private synchronized boolean isClosed() {
            return closed;
        }

        private static boolean isTerminal(String eventType) {
            return AgentRunEventTypes.RUN_SUCCEEDED.equals(eventType)
                    || AgentRunEventTypes.RUN_FAILED.equals(eventType)
                    || AgentRunEventTypes.RUN_CANCELLED.equals(eventType)
                    || AgentRunEventTypes.RUN_EXPIRED.equals(eventType);
        }
    }

    private static final class SseEmitterSink implements EventSink {

        private final SseEmitter emitter;

        private SseEmitterSink(SseEmitter emitter) {
            this.emitter = Objects.requireNonNull(emitter, "emitter must not be null");
        }

        @Override
        public void send(AgentRuntimeViews.EventView event) throws IOException {
            emitter.send(SseEmitter.event()
                    .id(event.sequence().toString())
                    .name(event.eventType())
                    .data(event));
        }

        @Override
        public void heartbeat() throws IOException {
            emitter.send(SseEmitter.event().comment("heartbeat"));
        }

        @Override
        public void complete() {
            emitter.complete();
        }

        @Override
        public void completeWithError(Throwable throwable) {
            emitter.completeWithError(throwable);
        }
    }
}
