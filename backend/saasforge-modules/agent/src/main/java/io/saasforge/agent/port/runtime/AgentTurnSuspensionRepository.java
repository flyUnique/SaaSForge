package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.run.AgentTurnSuspension;
import io.saasforge.agent.core.session.AgentScopeInvocation;

import java.util.Optional;
import java.util.function.Function;

public interface AgentTurnSuspensionRepository {
    Optional<AgentTurnSuspension> findSuspended(AgentScopeInvocation invocation);

    <T> T withSuspended(AgentScopeInvocation invocation, Function<AgentTurnSuspension, T> action);
}
