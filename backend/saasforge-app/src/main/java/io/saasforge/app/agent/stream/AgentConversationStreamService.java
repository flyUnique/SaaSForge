package io.saasforge.app.agent.stream;

import io.saasforge.agent.application.security.AgentIdentityUnavailableException;
import io.saasforge.agent.application.thread.AgentConversationQueryService;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import org.springframework.http.MediaType;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;

public final class AgentConversationStreamService {

    private static final Duration CONNECTION_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration POLL_INTERVAL = Duration.ofSeconds(1);
    private static final int CONNECTION_LIMIT = 64;

    private final AgentConversationQueryService query;
    private final AgentEventViewerSecurityContextResolver resolver;
    private final TaskScheduler scheduler;
    private final Clock clock;
    private final Semaphore connections = new Semaphore(CONNECTION_LIMIT);

    public AgentConversationStreamService(
            AgentConversationQueryService query, AgentEventViewerSecurityContextResolver resolver,
            TaskScheduler scheduler, Clock clock) {
        this.query = query;
        this.resolver = resolver;
        this.scheduler = scheduler;
        this.clock = clock;
    }

    public SseEmitter open(SecurityContext context, Long threadId, String cursor) {
        var emitter = new SseEmitter(CONNECTION_TIMEOUT.toMillis());
        open(context, threadId, cursor, emitter);
        return emitter;
    }

    void open(SecurityContext context, Long threadId, String cursor, SseEmitter emitter) {
        query.head(context, threadId);
        var session = new Session(AgentEventViewerSnapshot.from(context), threadId, cursor, emitter);
        if (!connections.tryAcquire()) {
            throw new ApplicationException(ErrorType.BUSINESS, "AGENT_CONVERSATION_STREAM_LIMIT",
                    "agent conversation stream capacity is exhausted");
        }
        try {
            emitter.onCompletion(session::close);
            emitter.onTimeout(session::complete);
            emitter.onError(ignored -> session.close());
            session.start();
        } catch (RuntimeException exception) {
            session.close();
            throw exception;
        }
    }

    private final class Session {

        private final AgentEventViewerSnapshot viewer;
        private final Long threadId;
        private final SseEmitter emitter;
        private final Instant expiresAt;
        private String cursor;
        private ScheduledFuture<?> pendingPoll;
        private boolean polling;
        private boolean closed;

        private Session(AgentEventViewerSnapshot viewer, Long threadId, String cursor, SseEmitter emitter) {
            this.viewer = viewer;
            this.threadId = threadId;
            this.cursor = cursor;
            this.emitter = emitter;
            this.expiresAt = clock.instant().plus(CONNECTION_TIMEOUT);
        }

        private synchronized void start() {
            if (!closed) {
                pendingPoll = scheduler.schedule(this::poll, clock.instant());
            }
        }

        private void poll() {
            if (!beginPoll()) {
                return;
            }
            try {
                if (!canSend()) {
                    complete();
                    return;
                }
                SecurityContext current = resolver.resolve(viewer);
                if (!"ADMIN".equals(current.tenantContext().tenantType())) {
                    throw new AgentIdentityUnavailableException();
                }
                var head = query.head(current, threadId);
                if (!canSend()) {
                    complete();
                    return;
                }
                if (head.cursor().equals(cursor)) {
                    emitter.send(SseEmitter.event().comment("heartbeat"));
                } else {
                    emitter.send(SseEmitter.event().id(head.cursor()).name("conversation")
                            .data(head, MediaType.APPLICATION_JSON));
                    cursor = head.cursor();
                }
            } catch (ApplicationException exception) {
                switch (exception.errorType()) {
                    case UNAUTHORIZED, FORBIDDEN, NOT_FOUND -> unavailable();
                    default -> fail(exception);
                }
            } catch (IOException disconnected) {
                complete();
            } catch (RuntimeException exception) {
                fail(exception);
            } finally {
                try {
                    finishPoll();
                } catch (RuntimeException exception) {
                    fail(exception);
                }
            }
        }

        private void unavailable() {
            try {
                if (canSend()) {
                    emitter.send(SseEmitter.event().name("unavailable").data(Map.of(), MediaType.APPLICATION_JSON));
                }
            } catch (IOException disconnected) {
                // The response may already have been closed by the subscriber.
            } finally {
                complete();
            }
        }

        private synchronized boolean beginPoll() {
            if (closed) {
                return false;
            }
            polling = true;
            pendingPoll = null;
            return true;
        }

        private synchronized void finishPoll() {
            polling = false;
            if (closed) {
                connections.release();
            } else {
                Instant next = clock.instant().plus(POLL_INTERVAL);
                pendingPoll = scheduler.schedule(this::poll, next.isBefore(expiresAt) ? next : expiresAt);
            }
        }

        private synchronized boolean canSend() {
            return !closed && clock.instant().isBefore(expiresAt);
        }

        private synchronized boolean close() {
            if (closed) {
                return false;
            }
            closed = true;
            if (pendingPoll != null) {
                pendingPoll.cancel(false);
            }
            // Keep the slot occupied until an in-flight query or socket write has returned.
            if (!polling) {
                connections.release();
            }
            return true;
        }

        private void complete() {
            if (close()) {
                emitter.complete();
            }
        }

        private void fail(RuntimeException exception) {
            if (close()) {
                emitter.completeWithError(exception);
            }
        }
    }
}
