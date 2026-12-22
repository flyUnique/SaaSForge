package io.saasforge.agent.adapter.agentscope.stream;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.adapter.payload.AgentOutputPayloadCodec;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentNativeOutputMapper;
import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.core.run.AgentOutputEvent;
import io.saasforge.agent.core.run.AgentRunEvent;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.runtime.AgentOutputEventSink;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** Durable cursor projection owned by execution. SSE subscriptions cannot cancel this writer. */
public final class ScopedAgentOutputEventSink implements AgentOutputEventSink {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private final AgentScopeInvocation invocation;
    private final Runnable sourceGuard;
    private final AgentSessionLeaseRepository leases;
    private final AgentNativeOutputMapper mapper;
    private final AgentRunRepository runs;
    private final AgentRunEventRepository events;
    private final AgentPayloadCodec payloadCodec;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final List<io.saasforge.agent.port.runtime.AgentProvisionalOutputObserver> observers;

    public ScopedAgentOutputEventSink(
            AgentScopeInvocation invocation,
            Runnable sourceGuard,
            AgentSessionLeaseRepository leases,
            AgentNativeOutputMapper mapper,
            AgentRunRepository runs,
            AgentRunEventRepository events,
            AgentPayloadCodec payloadCodec,
            Supplier<Long> ids,
            Clock clock) {
        this(
                invocation,
                sourceGuard,
                leases,
                mapper,
                runs,
                events,
                payloadCodec,
                ids,
                clock,
                List.of());
    }

    public ScopedAgentOutputEventSink(
            AgentScopeInvocation invocation,
            Runnable sourceGuard,
            AgentSessionLeaseRepository leases,
            AgentNativeOutputMapper mapper,
            AgentRunRepository runs,
            AgentRunEventRepository events,
            AgentPayloadCodec payloadCodec,
            Supplier<Long> ids,
            Clock clock,
            List<io.saasforge.agent.port.runtime.AgentProvisionalOutputObserver> observers) {
        this.observers = List.copyOf(observers);
        this.invocation = Objects.requireNonNull(invocation);
        this.sourceGuard = Objects.requireNonNull(sourceGuard);
        this.leases = Objects.requireNonNull(leases);
        this.mapper = Objects.requireNonNull(mapper);
        this.runs = Objects.requireNonNull(runs);
        this.events = Objects.requireNonNull(events);
        this.payloadCodec = Objects.requireNonNull(payloadCodec);
        this.ids = Objects.requireNonNull(ids);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public void append(AgentRuntimeScope scope, AgentOutputEvent event) {
        if (!scope.equals(invocation.run().scope()) || !event.runId().equals(invocation.run().id()))
            throw stale();
        // Completion is created only by the canonical-result acceptance transaction, never this
        // provisional writer.
        if (event.kind() != AgentOutputEvent.Kind.ANSWER_DELTA)
            throw new IllegalArgumentException("AGENT_OUTPUT_NOT_PROVISIONAL");
        sourceGuard.run();
        leases.withActiveLease(
                invocation.lease(),
                () -> {
                    var run =
                            runs.findByIdForUpdate(scope, event.runId())
                                    .orElseThrow(ScopedAgentOutputEventSink::stale);
                    String[] attempt = event.attemptId().split(":");
                    if (run.status() != AgentRunStatus.RUNNING
                            || !run.deadlineAt().isAfter(clock.instant())
                            || !mapper.current(
                                    scope,
                                    run.id(),
                                    event.observationId(),
                                    Long.valueOf(attempt[0]),
                                    Integer.parseInt(attempt[1]))) throw stale();
                    var prior =
                            mapper.find(
                                    scope,
                                    run.id(),
                                    event.kind().name(),
                                    event.observationId().toString(),
                                    event.attemptId(),
                                    Long.toString(event.sequence()));
                    if (prior != null) return null;
                    Long id = ids.get();
                    var expiry =
                            mapper.expiry(
                                    invocation.lease(), clock.instant().plus(Duration.ofDays(1)));
                    if (!expiry.isAfter(clock.instant())) throw stale();
                    var body = JSON.createObjectNode();
                    body.put("observationId", event.observationId().toString());
                    body.put("attemptId", event.attemptId());
                    body.put("outputSequence", Long.toString(event.sequence()));
                    body.put("expiresAt", expiry.toString());
                    body.put("sessionId", invocation.lease().sessionId().toString());
                    body.put("leaseFence", Long.toString(invocation.lease().fence()));
                    AgentOutputPayloadCodec.encode(payloadCodec, scope, id, event.text(), body);
                    var next = run.withLastEventSequence(run.lastEventSequence() + 1);
                    if (!runs.updateIfVersionMatches(next, run.versionNo())) throw stale();
                    events.appendAll(
                            List.of(
                                    new AgentRunEvent(
                                            id,
                                            scope,
                                            run.id(),
                                            next.lastEventSequence(),
                                            event.kind().name(),
                                            body,
                                            clock.instant())));
                    for (var observer : observers) observer.persisted(invocation, event, expiry);
                    return null;
                });
    }

    private static AgentRuntimePolicyException stale() {
        return new AgentRuntimePolicyException("AGENT_OUTPUT_ATTEMPT_STALE");
    }
}
