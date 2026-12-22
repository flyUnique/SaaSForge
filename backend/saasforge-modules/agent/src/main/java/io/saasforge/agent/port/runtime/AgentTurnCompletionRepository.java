package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.run.AgentTurnCompletion;
import io.saasforge.agent.core.session.AgentScopeInvocation;

import java.util.Optional;
import java.util.function.Function;

public interface AgentTurnCompletionRepository {
    Optional<AgentTurnCompletion> findCompleted(AgentScopeInvocation invocation);

    /**
     * Validates saved state and executes acceptance in the same short, source-authorized fenced
     * transaction.
     */
    <T> T withCompleted(AgentScopeInvocation invocation, Function<AgentTurnCompletion, T> accept);
}
