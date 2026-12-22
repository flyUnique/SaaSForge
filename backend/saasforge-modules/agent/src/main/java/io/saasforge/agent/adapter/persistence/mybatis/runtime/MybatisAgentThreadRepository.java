package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import io.saasforge.agent.core.idempotency.AgentIdempotencyConflictException;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.thread.AgentMessageSequenceAllocation;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.security.PrincipalType;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.List;

public final class MybatisAgentThreadRepository implements AgentThreadRepository {

    private final AgentThreadMapper mapper;
    private final AgentRuntimeEntityConverter converter;

    public MybatisAgentThreadRepository(
            AgentThreadMapper mapper,
            AgentRuntimeEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public List<AgentThread> listByCreator(AgentRuntimeScope scope, PrincipalType creatorType,
            Long creatorId, long beforeIdExclusive, int limit) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return mapper.selectByCreatorPage(requiredScope.tenantId(), requiredScope.sourceAppId(),
                Objects.requireNonNull(creatorType, "creatorType must not be null").name(),
                AgentRuntimePersistenceSupport.requirePositive(creatorId, "creatorId"),
                AgentContracts.requireNonNegative(beforeIdExclusive, "beforeIdExclusive"),
                AgentContracts.capCursorFetchLimit(limit)).stream().map(converter::toThread).toList();
    }

    @Override
    public AgentThread insert(AgentThread thread) {
        AgentThread aggregate = Objects.requireNonNull(thread, "thread must not be null");
        if (mapper.insertIfAbsent(converter.toThreadEntity(aggregate)) == 1) return aggregate;
        AgentThread existing = findByCreatorAndIdempotencyKey(
                aggregate.scope(), aggregate.creatorPrincipalType(), aggregate.creatorPrincipalId(),
                aggregate.idempotencyKey()).orElseThrow(
                        () -> new DuplicateKeyException("conflicting agent thread is unavailable"));
        assertSameRequest(aggregate, existing);
        return existing;
    }

    @Override
    public Optional<Long> findLatestRunId(AgentRuntimeScope scope, Long threadId) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(mapper.selectLatestRunId(requiredScope.tenantId(), requiredScope.sourceAppId(),
                AgentRuntimePersistenceSupport.requirePositive(threadId, "threadId")));
    }

    @Override
    public Optional<AgentThread> findById(AgentRuntimeScope scope, Long threadId) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(mapper.selectByIdScope(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(threadId, "threadId")
                ))
                .map(converter::toThread);
    }

    @Override
    public Optional<AgentThread> findByIdForUpdate(AgentRuntimeScope scope, Long threadId) {
        AgentRuntimePersistenceSupport.requireActiveTransaction("find thread for update");
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(mapper.selectByIdScopeForUpdate(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(threadId, "threadId")
                ))
                .map(converter::toThread);
    }

    @Override
    public Optional<AgentThread> findByCreatorAndIdempotencyKey(
            AgentRuntimeScope scope,
            PrincipalType creatorType,
            Long creatorId,
            String idempotencyKey
    ) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(mapper.selectByCreatorAndIdempotencyKey(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        Objects.requireNonNull(creatorType, "creatorType must not be null").name(),
                        AgentRuntimePersistenceSupport.requirePositive(creatorId, "creatorId"),
                        AgentRuntimePersistenceSupport.requireText(idempotencyKey, "idempotencyKey")
                ))
                .map(converter::toThread);
    }

    @Override
    public Optional<AgentMessageSequenceAllocation> advanceMessageSequence(
            AgentRuntimeScope scope,
            Long threadId,
            long expectedVersionNo,
            long expectedLastSequence,
            Instant now
    ) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(mapper.advanceMessageSequence(
                requiredScope.tenantId(),
                requiredScope.sourceAppId(),
                AgentRuntimePersistenceSupport.requirePositive(threadId, "threadId"),
                AgentRuntimePersistenceSupport.requireNonNegative(expectedVersionNo, "expectedVersionNo"),
                AgentRuntimePersistenceSupport.requireNonNegative(expectedLastSequence, "expectedLastSequence"),
                Objects.requireNonNull(now, "now must not be null")
        ));
    }

    private static void assertSameRequest(AgentThread requested, AgentThread existing) {
        if (!existing.requestHash().equals(requested.requestHash())) {
            throw new AgentIdempotencyConflictException(
                    requested.idempotencyKey(),
                    "agent thread idempotency key was already used with a different request hash"
            );
        }
    }
}
