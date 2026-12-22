package io.saasforge.agent.application.runtime;

import io.saasforge.agent.core.context.AgentSourceReference;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.port.context.AgentSessionSourceValidator;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/** User input retained in SDK history remains bound to its original authorization and TTL. */
public final class AgentMessageSourceValidator implements AgentSessionSourceValidator {
    private final AgentMessageRepository messages;
    private final Clock clock;

    public AgentMessageSourceValidator(AgentMessageRepository messages, Clock clock) {
        this.messages = messages;
        this.clock = clock;
    }

    @Override
    public boolean supports(String kind) {
        return "AGENT_MESSAGE".equals(kind);
    }

    @Override
    public void requireAccessible(
            SecurityContext context, AgentSessionKey key, AgentSourceReference reference) {
        requireAllAccessible(context, key, List.of(reference));
    }

    @Override
    public void requireAllAccessible(
            SecurityContext context, AgentSessionKey key, List<AgentSourceReference> sources) {
        if (!key.scope().sourceAppId().equals(context.appId())
                || !key.scope().tenantId().equals(context.tenantId())
                || context.actor().actorType() != key.principalType()
                || !key.principalId().equals(context.actor().actorId())
                || sources.stream().anyMatch(source -> !supports(source.kind()))) {
            throw unavailable();
        }
        var ids = sources.stream().map(AgentSourceReference::id).distinct().toList();
        var inputs = messages.findInputSources(key, ids).stream().collect(Collectors.toMap(
                AgentMessageRepository.InputSource::messageId, Function.identity()));
        var now = clock.instant();
        // A session may retain two versions of one input. Each version must still match.
        for (var source : sources) {
            var input = inputs.get(source.id());
            if (input == null || !source.version().equals(input.digest())
                    || !input.retentionExpiresAt().isAfter(now) || !source.expiresAt().isAfter(now)) {
                throw unavailable();
            }
        }
    }

    private static AgentRuntimePolicyException unavailable() {
        return new AgentRuntimePolicyException("AGENT_SESSION_SOURCE_UNAVAILABLE");
    }
}
