package io.saasforge.agent.adapter.persistence.mybatis.session;

import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.core.context.AgentSourceReference;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.context.AgentSessionSourceValidator;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.security.SecurityContext;

import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * A conservative session union survives native compaction, state replacement and workspace
 * eviction.
 */
public final class MybatisAgentSessionSourcePolicy implements AgentSessionSourcePolicy {
    private final AgentSessionSourceMapper mapper;
    private final AgentSessionLeaseRepository leases;
    private final List<AgentSessionSourceValidator> validators;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;

    public MybatisAgentSessionSourcePolicy(
            AgentSessionSourceMapper mapper,
            AgentSessionLeaseRepository leases,
            List<AgentSessionSourceValidator> validators,
            TransactionOperations transactions,
            Supplier<Long> ids,
            Clock clock) {
        this.mapper = Objects.requireNonNull(mapper);
        this.leases = Objects.requireNonNull(leases);
        this.validators = List.copyOf(validators);
        this.transactions = Objects.requireNonNull(transactions);
        this.ids = Objects.requireNonNull(ids);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public Instant requireRegistered(AgentScopeInvocation invocation, AgentSourceReference source) {
        var key = invocation.lease().key();
        leases.requireActive(invocation.lease());
        return mapper.find(key).stream().filter(entry -> entry.kind().equals(source.kind())
                && entry.id().equals(source.id()) && entry.version().equals(source.version())
                && entry.expiresAt().isAfter(clock.instant()))
                .map(AgentSourceReference::expiresAt).min(Instant::compareTo)
                .orElseThrow(MybatisAgentSessionSourcePolicy::unavailable);
    }

    @Override
    public void register(AgentScopeInvocation invocation, List<AgentSourceReference> sources) {
        requireOutsideTransaction();
        requireIdentity(invocation.securityContext(), invocation.lease().key());
        List<AgentSourceReference> batch = List.copyOf(sources);
        if (batch.size() > AgentContracts.MAX_SESSION_SOURCES) throw unavailable();
        // Do not erase a prior revoked dependency by registering a fresh version.
        requireAccessible(invocation.securityContext(), invocation.lease().key());
        leases.withActiveLease(
                invocation.lease(),
                () -> {
                    validateAll(invocation.securityContext(), invocation.lease().key(), batch);
                    for (var source : batch) {
                        mapper.append(ids.get(), invocation.lease(), source);
                    }
                    if (mapper.find(invocation.lease().key()).size() > AgentContracts.MAX_SESSION_SOURCES) throw unavailable();
                    mapper.boundStateExpiry(invocation.lease().key());
                    mapper.boundWorkspaceExpiry(invocation.lease().key());
                    return null;
                });
    }

    @Override
    public void requireAccessible(SecurityContext context, AgentSessionKey key) {
        withAccessible(context, key, () -> null);
    }

    @Override
    public <T> T withAccessible(SecurityContext context, AgentSessionKey key, Supplier<T> action) {
        requireOutsideTransaction();
        requireIdentity(context, key);
        Objects.requireNonNull(action);
        var result =
                transactions.execute(
                        status -> {
                            if (mapper.lock(key) == null) return new Access<T>(false, null);
                            try {
                                if (mapper.directoryUnavailable(key, true)) throw unavailable();
                                validateAll(context, key, mapper.find(key));
                            } catch (AgentRuntimePolicyException | SecurityException denied) {
                                invalidateAll(key);
                                return new Access<T>(false, null);
                            }
                            // Action errors roll back its writes; they are not source-revocation
                            // evidence.
                            return new Access<T>(true, action.get());
                        });
        if (result == null || !result.allowed()) throw unavailable();
        return result.value();
    }

    @Override
    public void requireReadable(SecurityContext context, AgentSessionKey key) {
        requireIdentity(context, key);
        if (!mapper.readable(key) || mapper.directoryUnavailable(key, false)) throw unavailable();
        validateAll(context, key, mapper.find(key));
        if (!mapper.readable(key) || mapper.directoryUnavailable(key, false)) throw unavailable();
    }

    private record Access<T>(boolean allowed, T value) {}

    @Override
    public void invalidate(
            AgentSessionKey key, String sourceKind, Long sourceId, String sourceVersion) {
        requireOutsideTransaction();
        transactions.executeWithoutResult(
                status -> {
                    if (mapper.lock(key) == null) return;
                    if (mapper.find(key).stream()
                            .anyMatch(
                                    s ->
                                            s.kind().equals(sourceKind)
                                                    && s.id().equals(sourceId)
                                                    && s.version().equals(sourceVersion)))
                        invalidateAll(key);
                });
    }

    private void invalidateAll(AgentSessionKey key) {
        mapper.invalidate(key);
    }

    private void validateAll(
            SecurityContext context, AgentSessionKey key, List<AgentSourceReference> sources) {
        if (sources.isEmpty()) return;
        if (sources.size() > AgentContracts.MAX_SESSION_SOURCES) throw unavailable();
        var expiry = sources.stream().map(AgentSourceReference::expiresAt).min(Instant::compareTo).orElseThrow();
        if (!expiry.isAfter(clock.instant())) throw unavailable();
        var groups = sources.stream().collect(Collectors.groupingBy(
                AgentSourceReference::kind, LinkedHashMap::new, Collectors.toList()));
        for (var group : groups.entrySet()) {
            var matching = validators.stream().filter(v -> v.supports(group.getKey())).toList();
            if (matching.size() != 1) throw unavailable();
            matching.getFirst().requireAllAccessible(context, key, List.copyOf(group.getValue()));
        }
        if (!expiry.isAfter(clock.instant())) throw unavailable();
    }

    private static void requireIdentity(SecurityContext context, AgentSessionKey key) {
        if (!key.scope().tenantId().equals(context.tenantId())
                || !key.scope().sourceAppId().equals(context.appId())
                || key.principalType() != context.actor().actorType()
                || !key.principalId().equals(context.actor().actorId()))
            throw new SecurityException("AGENT_SCOPE_SESSION_MISMATCH");
    }

    private static void requireOutsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("AGENT_SOURCE_CHECK_REQUIRES_INDEPENDENT_TRANSACTION");
    }

    private static AgentRuntimePolicyException unavailable() {
        return new AgentRuntimePolicyException("AGENT_SESSION_SOURCE_UNAVAILABLE");
    }
}
