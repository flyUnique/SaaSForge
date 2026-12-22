package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentDefinitionCodeConflictException;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentRuntimePersistenceSupport;
import io.saasforge.agent.core.definition.AgentReleaseNumberAllocation;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisAgentDefinitionRepository implements AgentDefinitionRepository {

    private final AgentDefinitionMapper mapper;
    private final AgentMetadataEntityConverter converter;

    public MybatisAgentDefinitionRepository(
            AgentDefinitionMapper mapper,
            AgentMetadataEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(AgentDefinition definition) {
        try {
            mapper.insert(converter.toDefinitionEntity(Objects.requireNonNull(definition, "definition must not be null")));
        } catch (DuplicateKeyException failure) {
            if (AgentRuntimePersistenceSupport.isConstraint(failure, "uk_agent_definition_app_shared_code")
                    || AgentRuntimePersistenceSupport.isConstraint(failure, "uk_agent_definition_app_tenant_code")) {
                throw new AgentDefinitionCodeConflictException();
            }
            throw failure;
        }
    }

    @Override
    public Optional<AgentDefinition> findVisibleById(AgentMetadataLookup scope, Long id) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(scope);
        return Optional.ofNullable(mapper.selectVisibleById(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requirePositive(id, "id")
                ))
                .map(converter::toDefinition);
    }

    @Override
    public Optional<AgentDefinition> findOwnedById(Long appId, Long id) {
        var query = new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<AgentDefinitionEntity>()
                .eq("app_id", AgentMetadataPersistenceSupport.requirePositive(appId, "appId"))
                .eq("id", AgentMetadataPersistenceSupport.requirePositive(id, "id"));
        return mapper.selectFresh(query).stream().map(converter::toDefinition).findFirst();
    }

    @Override
    public Optional<AgentDefinition> findExactById(MetadataOwner owner, Long id) {
        var query = AgentMetadataPersistenceSupport.<AgentDefinitionEntity>exactOwnerQuery(owner)
                .eq("id", AgentMetadataPersistenceSupport.requirePositive(id, "id"));
        return mapper.selectFresh(query).stream().map(converter::toDefinition).findFirst();
    }

    @Override
    public Optional<AgentDefinition> findExactByCode(MetadataOwner owner, String code) {
        var query = AgentMetadataPersistenceSupport.<AgentDefinitionEntity>exactOwnerQuery(owner)
                .eq("agent_code", AgentMetadataPersistenceSupport.requireText(code, "code"));
        return mapper.selectFresh(query).stream().map(converter::toDefinition).findFirst();
    }

    @Override
    public Optional<AgentDefinition> findVisibleByCode(AgentMetadataLookup scope, String code) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(scope);
        return Optional.ofNullable(mapper.selectVisibleByCode(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requireText(code, "code")
                ))
                .map(converter::toDefinition);
    }

    @Override
    public List<AgentDefinition> listVisible(AgentMetadataLookup accessScope, long afterIdExclusive, int limit) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(accessScope);
        return mapper.selectVisiblePage(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requireNonNegative(afterIdExclusive, "afterIdExclusive"),
                        AgentContracts.capCursorFetchLimit(limit)
                )
                .stream()
                .map(converter::toDefinition)
                .toList();
    }

    @Override
    public Optional<AgentReleaseNumberAllocation> advanceReleaseSequence(
            MetadataOwner rowScope,
            Long definitionId,
            long expectedVersionNo,
            int expectedLastReleaseNo,
            Instant now
    ) {
        MetadataOwner requiredScope = AgentMetadataPersistenceSupport.requireScope(rowScope);
        return Optional.ofNullable(mapper.advanceReleaseSequence(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(definitionId, "definitionId"),
                AgentMetadataPersistenceSupport.requireNonNegative(expectedVersionNo, "expectedVersionNo"),
                AgentMetadataPersistenceSupport.requireNonNegative(expectedLastReleaseNo, "expectedLastReleaseNo"),
                Objects.requireNonNull(now, "now must not be null")
        ));
    }

    @Override
    public boolean updateIfVersionMatches(AgentDefinition next, long expectedVersionNo) {
        AgentDefinitionEntity entity = converter.toDefinitionEntity(Objects.requireNonNull(next, "next must not be null"));
        return mapper.updateIfVersionMatches(
                entity,
                AgentMetadataPersistenceSupport.requireNonNegative(expectedVersionNo, "expectedVersionNo")
        ) == 1;
    }
}
