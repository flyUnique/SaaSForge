package io.saasforge.agent.adapter.persistence.mybatis.runtime;


import io.saasforge.agent.core.idempotency.AgentIdempotencyConflictException;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentThreadBusyException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.runtime.AgentRunDeliveryCandidate;
import io.saasforge.agent.port.runtime.AgentRunPageQuery;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunWakeCandidate;

import org.springframework.dao.DuplicateKeyException;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisAgentRunRepository implements AgentRunRepository {

    private final AgentRunMapper mapper;
    private final AgentRuntimeEntityConverter converter;

    public MybatisAgentRunRepository(AgentRunMapper mapper, AgentRuntimeEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(AgentRun run) {
        AgentRun aggregate = Objects.requireNonNull(run, "run must not be null");
        if (mapper.insertIfAbsent(converter.toRunEntity(aggregate)) == 1) return;
        // A failed INSERT must not abort the transaction before the conflict can be classified.
        var scope = aggregate.scope();
        var threadId = aggregate.threadId();
        var existing = findByThreadAndIdempotencyKey(scope, threadId, aggregate.idempotencyKey());
        if (existing.isPresent()) {
            assertSameRequest(aggregate, existing.get());
            return;
        }
        if (aggregate.terminalAt() == null && findActiveByThreadId(scope, threadId).isPresent()) {
            throw AgentThreadBusyException.forThread(threadId);
        }
        throw new DuplicateKeyException("agent run insert conflicts with an unrelated unique key");
    }

    @Override
    public Optional<AgentRuntimeScope> findScopeByTenantAndId(Long tenantId, Long runId) {
        AgentRunEntity row =
                mapper.selectScopeByTenantAndId(
                        AgentRuntimePersistenceSupport.requirePositive(tenantId, "tenantId"),
                        AgentRuntimePersistenceSupport.requirePositive(runId, "runId"));
        if (row == null) {
            return Optional.empty();
        }
        return Optional.of(new AgentRuntimeScope(row.tenantId, row.sourceAppId));
    }

    @Override
    public boolean approvalResumeReady(AgentRuntimeScope scope, Long runId) {
        return mapper.approvalResumeReady(scope, runId);
    }

    @Override
    public List<AgentRunWakeCandidate> listApprovalResumeCandidates(
            long afterRunIdExclusive, int limit) {
        return mapper
                .selectApprovalResumeCandidates(
                        AgentRuntimePersistenceSupport.requireNonNegative(
                                afterRunIdExclusive, "afterRunIdExclusive"),
                        AgentRuntimePersistenceSupport.capLimit(limit))
                .stream()
                .map(
                        row ->
                                new AgentRunWakeCandidate(
                                        new AgentRuntimeScope(row.tenantId, row.sourceAppId),
                                        row.runId,
                                        row.asyncJobId,
                                        row.runVersion))
                .toList();
    }

    @Override
    public List<AgentRunDeliveryCandidate> listDeliveryReconciliationCandidates(
            long afterRunIdExclusive, int limit) {
        return mapper
                .selectDeliveryReconciliationCandidates(
                        AgentRuntimePersistenceSupport.requireNonNegative(
                                afterRunIdExclusive, "afterRunIdExclusive"),
                        AgentRuntimePersistenceSupport.capLimit(limit))
                .stream()
                .map(
                        row ->
                                new AgentRunDeliveryCandidate(
                                        new AgentRuntimeScope(row.tenantId, row.sourceAppId),
                                        row.runId,
                                        row.asyncJobId,
                                        row.runVersion,
                                        row.deadlineAt))
                .toList();
    }

    @Override
    public Optional<AgentRun> findByThreadAndIdempotencyKey(
            AgentRuntimeScope scope, Long threadId, String idempotencyKey) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(
                        mapper.selectByThreadAndIdempotencyKey(
                                requiredScope.tenantId(),
                                requiredScope.sourceAppId(),
                                AgentRuntimePersistenceSupport.requirePositive(
                                        threadId, "threadId"),
                                AgentRuntimePersistenceSupport.requireText(
                                        idempotencyKey, "idempotencyKey")))
                .map(converter::toRun);
    }

    @Override
    public Optional<AgentRun> findById(AgentRuntimeScope scope, Long runId) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(
                        mapper.selectByIdScope(
                                requiredScope.tenantId(),
                                requiredScope.sourceAppId(),
                                AgentRuntimePersistenceSupport.requirePositive(runId, "runId")))
                .map(converter::toRun);
    }

    @Override
    public Optional<AgentRun> findByIdForUpdate(AgentRuntimeScope scope, Long runId) {
        AgentRuntimePersistenceSupport.requireActiveTransaction("find run for update");
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(
                        mapper.selectByIdScopeForUpdate(
                                requiredScope.tenantId(),
                                requiredScope.sourceAppId(),
                                AgentRuntimePersistenceSupport.requirePositive(runId, "runId")))
                .map(converter::toRun);
    }

    @Override
    public Optional<AgentRun> findActiveByThreadId(AgentRuntimeScope scope, Long threadId) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(
                        mapper.selectActiveByThreadId(
                                requiredScope.tenantId(),
                                requiredScope.sourceAppId(),
                                AgentRuntimePersistenceSupport.requirePositive(
                                        threadId, "threadId")))
                .map(converter::toRun);
    }

    @Override
    public List<Summary> listSummaries(AgentRuntimeScope scope, AgentRunPageQuery query) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        AgentRunPageQuery requiredQuery = Objects.requireNonNull(query, "query must not be null");
        return mapper
                .selectPage(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        requiredQuery.creatorType().name(),
                        requiredQuery.creatorId(),
                        requiredQuery.statuses().stream().map(Enum::name).toList(),
                        requiredQuery.createdFromInclusive(),
                        requiredQuery.createdToExclusive(),
                        requiredQuery.beforeRunIdExclusive(),
                        requiredQuery.fetchLimit());
    }

    @Override
    public boolean updateIfVersionMatches(AgentRun next, long expectedVersionNo) {
        AgentRunEntity entity =
                converter.toRunEntity(Objects.requireNonNull(next, "next must not be null"));
        return mapper.updateIfVersionMatches(
                        entity,
                        AgentRuntimePersistenceSupport.requireNonNegative(
                                expectedVersionNo, "expectedVersionNo"))
                == 1;
    }

    @Override
    public boolean existsByRelease(MetadataOwner releaseScope, Long releaseId) {
        MetadataOwner requiredScope =
                Objects.requireNonNull(releaseScope, "releaseScope must not be null");
        return mapper.existsByRelease(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentRuntimePersistenceSupport.requirePositive(releaseId, "releaseId"));
    }

    private static void assertSameRequest(AgentRun requested, AgentRun existing) {
        if (!existing.requestHash().equals(requested.requestHash())) {
            throw new AgentIdempotencyConflictException(
                    requested.idempotencyKey(),
                    "agent run idempotency key was already used with a different request hash");
        }
    }
}
