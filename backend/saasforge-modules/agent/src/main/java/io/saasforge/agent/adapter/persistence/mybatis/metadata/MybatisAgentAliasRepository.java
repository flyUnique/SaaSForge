package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentAliasRepository;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisAgentAliasRepository implements AgentAliasRepository {

    private final AgentAliasMapper mapper;
    private final AgentMetadataEntityConverter converter;

    public MybatisAgentAliasRepository(AgentAliasMapper mapper, AgentMetadataEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public boolean lockActiveRoute(MetadataOwner consumer, AgentAlias alias) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                || org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Agent routing requires a writable transaction");
        }
        return Boolean.TRUE.equals(mapper.lockActiveRoute(consumer.appId(), consumer.tenantId(), alias.id(),
                alias.releaseId(), alias.versionNo()));
    }

    @Override
    public void insert(AgentAlias alias) {
        mapper.insert(converter.toAliasEntity(Objects.requireNonNull(alias, "alias must not be null")));
    }

    @Override
    public Optional<AgentAlias> findVisibleById(AgentMetadataLookup scope, Long id) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(scope);
        return Optional.ofNullable(mapper.selectVisibleById(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requirePositive(id, "id")
                ))
                .map(converter::toAlias);
    }

    @Override
    public Optional<AgentAlias> findVisibleByCode(AgentMetadataLookup scope, Long definitionId, String code) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(scope);
        return Optional.ofNullable(mapper.selectVisibleByCode(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requirePositive(definitionId, "definitionId"),
                        AgentMetadataPersistenceSupport.requireText(code, "code")
                ))
                .map(converter::toAlias);
    }

    @Override
    public List<AgentAlias> listVisibleByDefinition(
            AgentMetadataLookup accessScope,
            Long definitionId,
            long afterIdExclusive,
            int limit
    ) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(accessScope);
        return mapper.selectVisiblePageByDefinition(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requirePositive(definitionId, "definitionId"),
                        AgentMetadataPersistenceSupport.requireNonNegative(afterIdExclusive, "afterIdExclusive"),
                        AgentMetadataPersistenceSupport.capLimit(limit)
                )
                .stream()
                .map(converter::toAlias)
                .toList();
    }

    @Override
    public boolean compareAndSetRelease(
            MetadataOwner rowScope,
            Long aliasId,
            long expectedVersionNo,
            Long releaseId,
            Long updatedBy,
            Instant now
    ) {
        MetadataOwner requiredScope = AgentMetadataPersistenceSupport.requireScope(rowScope);
        return mapper.compareAndSetRelease(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(aliasId, "aliasId"),
                AgentMetadataPersistenceSupport.requireNonNegative(expectedVersionNo, "expectedVersionNo"),
                AgentMetadataPersistenceSupport.requirePositive(releaseId, "releaseId"),
                AgentMetadataPersistenceSupport.requirePositive(updatedBy, "updatedBy"),
                Objects.requireNonNull(now, "now must not be null")
        ) == 1;
    }
}
