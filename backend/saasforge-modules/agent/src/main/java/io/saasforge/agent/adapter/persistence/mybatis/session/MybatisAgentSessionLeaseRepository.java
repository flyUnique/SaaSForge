package io.saasforge.agent.adapter.persistence.mybatis.session;

import io.saasforge.agent.core.session.AgentSessionConflictException;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.session.AgentSessionLease;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import org.springframework.transaction.support.TransactionOperations;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

public final class MybatisAgentSessionLeaseRepository implements AgentSessionLeaseRepository {
    private final AgentSessionMapper mapper;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;

    public MybatisAgentSessionLeaseRepository(
            AgentSessionMapper mapper, TransactionOperations transactions, Supplier<Long> ids) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.ids = Objects.requireNonNull(ids, "ids");
    }

    @Override
    public Optional<AgentSessionLease> claim(
            AgentSessionKey key, Long runId, Long asyncJobId, Duration ttl) {
        Objects.requireNonNull(key, "key");
        AgentContracts.requirePositiveId(runId, "runId");
        AgentContracts.requirePositiveId(asyncJobId, "asyncJobId");
        long millis = ttlMillis(ttl);
        return transactions.execute(
                status ->
                        Optional.ofNullable(mapper.claim(ids.get(), key, runId, asyncJobId, millis))
                                .map(
                                        row ->
                                                new AgentSessionLease(
                                                        row.id,
                                                        key,
                                                        runId,
                                                        asyncJobId,
                                                        row.fence,
                                                        row.leaseUntil)));
    }

    @Override
    public AgentSessionLease renew(AgentSessionLease lease, Duration ttl) {
        Objects.requireNonNull(lease, "lease");
        long millis = ttlMillis(ttl);
        return transactions.execute(
                status -> {
                    AgentSessionLeaseRow row = mapper.renew(lease, millis);
                    if (row == null) throw new AgentSessionConflictException();
                    return new AgentSessionLease(
                            row.id,
                            lease.key(),
                            lease.runId(),
                            lease.asyncJobId(),
                            row.fence,
                            row.leaseUntil);
                });
    }

    @Override
    public boolean directoryBlocked(AgentSessionLease lease) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                || org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Agent admission requires a writable transaction");
        }
        return mapper.directoryBlocked(lease);
    }

    @Override
    public void requireActive(AgentSessionLease lease) {
        if (!mapper.isActive(Objects.requireNonNull(lease, "lease")))
            throw new AgentSessionConflictException();
    }

    @Override
    public void release(AgentSessionLease lease) {
        mapper.release(Objects.requireNonNull(lease, "lease"));
    }

    @Override
    public <T> T withActiveLease(AgentSessionLease lease, Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        return locked(lease, ignored -> action.get());
    }

    @Override
    public <T> T withActiveLeaseDeadline(AgentSessionLease lease, Function<Instant, T> action) {
        return locked(lease, deadline -> {
            if (directoryBlocked(lease)) throw new SecurityException("AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE");
            return action.apply(deadline);
        });
    }

    private <T> T locked(AgentSessionLease lease, Function<Instant, T> action) {
        Objects.requireNonNull(lease, "lease");
        Objects.requireNonNull(action, "action");
        return transactions.execute(
                status -> {
                    var current = mapper.lockActive(lease);
                    if (current == null) throw new AgentSessionConflictException();
                    T result = action.apply(current.leaseUntil);
                    // Reject the entire transaction if time ran out while serializing or updating
                    // content.
                    requireActive(lease);
                    return result;
                });
    }

    @Override
    public <T> T withSessionLock(AgentSessionKey key, Supplier<T> action) {
        Objects.requireNonNull(key);
        Objects.requireNonNull(action);
        return transactions.execute(
                status -> {
                    mapper.lockSession(key);
                    return action.get();
                });
    }

    @Override
    public void revoke(AgentSessionKey key, Long runId) {
        mapper.revoke(key, runId);
    }

    @Override
    public Optional<ContinuationStatus> findContinuationStatus(AgentSessionKey key) {
        return Optional.ofNullable(mapper.selectContinuationStatus(Objects.requireNonNull(key), false));
    }

    @Override
    public boolean isDirectoryUnavailable(AgentSessionKey key) {
        boolean admitting = org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                && !org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly();
        return mapper.directoryUnavailable(key, admitting);
    }

    @Override
    public boolean isInvalidated(AgentSessionKey key) {
        return mapper.invalidated(key);
    }

    @Override
    public boolean isExecutionBlocked(AgentSessionKey key) {
        return mapper.executionBlocked(key);
    }

    @Override
    public void blockExecution(AgentSessionKey key, Long runId, String safeCode) {
        mapper.blockExecution(key, runId, safeCode);
    }

    private static long ttlMillis(Duration ttl) {
        Objects.requireNonNull(ttl, "ttl");
        if (ttl.isNegative()
                || ttl.isZero()
                || ttl.compareTo(Duration.ofMinutes(15)) > 0
                || ttl.toMillis() == 0)
            throw new IllegalArgumentException("AGENT_SESSION_LEASE_TTL_INVALID");
        return ttl.toMillis();
    }
}
