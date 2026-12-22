package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.adapter.payload.AgentOutputPayloadCodec;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunEvent;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.runtime.AgentOutputEventProjection;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

public final class MybatisAgentOutputEventProjection implements AgentOutputEventProjection {
    private final AgentSessionSourcePolicy sources;
    private final AgentPayloadCodec payloadCodec;
    private final Clock clock;

    public MybatisAgentOutputEventProjection(
            AgentSessionSourcePolicy sources,
            AgentPayloadCodec payloadCodec,
            Clock clock) {
        this.sources = Objects.requireNonNull(sources);
        this.payloadCodec = Objects.requireNonNull(payloadCodec);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public AgentRunEvent project(SecurityContext viewer, AgentRun run, AgentRunEvent event) {
        if (!event.eventType().startsWith("ANSWER_")) return event;
        if (!event.scope().equals(run.scope()) || !event.runId().equals(run.id()))
            throw new SecurityException("AGENT_SCOPE_SESSION_MISMATCH");
        sources.requireAccessible(
                viewer,
                new AgentSessionKey(
                        run.scope(),
                        run.identitySnapshot().principalType(),
                        run.identitySnapshot().principalId(),
                        run.threadId(),
                        run.agentReleaseId()));
        ObjectNode safe = (ObjectNode) event.safePayload();
        if (safe.hasNonNull("body")
                && Instant.parse(safe.path("expiresAt").asText()).isAfter(clock.instant()))
            safe.put(
                    "text",
                    AgentOutputPayloadCodec.decode(
                            payloadCodec, run.scope(), event.id(), safe));
        else safe.put("available", false);
        safe.remove("body");
        safe.remove("bodyDigest");
        return new AgentRunEvent(
                event.id(),
                event.scope(),
                event.runId(),
                event.sequence(),
                event.eventType(),
                safe,
                event.createdAt());
    }
}
