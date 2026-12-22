package io.saasforge.agent.adapter.agentscope.state;

import io.saasforge.agent.adapter.persistence.mybatis.session.AgentScopeStateMapper;
import io.saasforge.agent.core.run.AgentTurnCompletion;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentTurnCompletionRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

public final class AgentScopeTurnCompletionRepository
        implements AgentTurnCompletionRepository,
                io.saasforge.agent.port.runtime.AgentTurnSuspensionRepository {
    private final AgentScopeStateMapper states;
    private final AgentSessionLeaseRepository leases;
    private final AgentScopeStateCodec codec;
    private final AgentSessionSourcePolicy sources;
    private final AgentCurrentSecurityContextResolver identities;
    private final Clock clock;
    private final Supplier<Long> ids;

    public AgentScopeTurnCompletionRepository(
            AgentScopeStateMapper states,
            AgentSessionLeaseRepository leases,
            AgentScopeStateCodec codec,
            AgentSessionSourcePolicy sources,
            AgentCurrentSecurityContextResolver identities,
            Clock clock,
            Supplier<Long> ids) {
        this.states = states;
        this.leases = leases;
        this.codec = codec;
        this.sources = sources;
        this.identities = identities;
        this.clock = clock;
        this.ids = ids;
    }

    @Override
    public Optional<AgentTurnCompletion> findCompleted(AgentScopeInvocation invocation) {
        return authorized(invocation, store -> store.completed());
    }

    @Override
    public <T> T withCompleted(
            AgentScopeInvocation invocation, Function<AgentTurnCompletion, T> accept) {
        return authorized(
                invocation,
                store ->
                        leases.withActiveLease(
                                invocation.lease(),
                                () ->
                                        accept.apply(
                                                store.completed()
                                                        .orElseThrow(
                                                                () ->
                                                                        new IllegalStateException(
                                                                                "AGENT_TURN_NOT_COMPLETED")))));
    }

    @Override
    public Optional<io.saasforge.agent.core.run.AgentTurnSuspension> findSuspended(
            AgentScopeInvocation invocation) {
        return authorized(invocation, ScopedAgentStateStore::suspended);
    }

    @Override
    public <T> T withSuspended(
            AgentScopeInvocation invocation,
            Function<io.saasforge.agent.core.run.AgentTurnSuspension, T> action) {
        return authorized(
                invocation,
                store ->
                        leases.withActiveLease(
                                invocation.lease(),
                                () ->
                                        action.apply(
                                                store.suspended()
                                                        .orElseThrow(
                                                                () ->
                                                                        new IllegalStateException(
                                                                                "AGENT_TURN_NOT_SUSPENDED")))));
    }

    private <T> T authorized(
            AgentScopeInvocation invocation, Function<ScopedAgentStateStore, T> action) {
        var current = identities.resolve(invocation.run().identitySnapshot());
        invocation.requireCurrentIdentity(current);
        return sources.withAccessible(
                current,
                invocation.lease().key(),
                () -> {
                    invocation.requireCurrentIdentity(
                            identities.resolve(invocation.run().identitySnapshot()));
                    // The outer source policy owns the root lock and validates all dependencies in
                    // this transaction.
                    var store =
                            new ScopedAgentStateStore(
                                    invocation.lease(),
                                    states,
                                    codec,
                                    leases,
                                    new AgentScopeStoreOptions(
                                            clock,
                                            ids,
                                            clock.instant().plus(Duration.ofDays(1)),
                                            AgentScopeStateCodec.MAX_STATE_BYTES,
                                            16777216,
                                            1000));
                    return action.apply(store);
                });
    }
}
