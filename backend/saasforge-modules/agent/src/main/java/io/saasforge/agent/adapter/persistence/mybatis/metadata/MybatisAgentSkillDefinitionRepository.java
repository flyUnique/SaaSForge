package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillCatalogEntry;
import io.saasforge.agent.core.skill.AgentSkillDefinition;
import io.saasforge.agent.core.skill.AgentSkillReleaseNumberAllocation;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisAgentSkillDefinitionRepository implements AgentSkillDefinitionRepository {

    private final AgentSkillDefinitionMapper mapper;
    private final AgentSkillEntityConverter converter;

    public MybatisAgentSkillDefinitionRepository(
            AgentSkillDefinitionMapper mapper,
            AgentSkillEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(AgentSkillDefinition definition) {
        mapper.insert(converter.toDefinitionEntity(Objects.requireNonNull(definition, "definition must not be null")));
    }

    @Override
    public Optional<AgentSkillDefinition> findVisibleById(AgentMetadataLookup scope, Long definitionId) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(scope);
        return Optional.ofNullable(mapper.selectVisibleById(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requirePositive(definitionId, "definitionId")
                ))
                .map(converter::toDefinition);
    }

    @Override
    public Optional<AgentSkillDefinition> findExactByCode(MetadataOwner owner, String code) {
        var required = AgentMetadataPersistenceSupport.requireScope(owner);
        var query = new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<AgentSkillDefinitionEntity>()
                .eq("app_id", required.appId()).eq("skill_code", AgentMetadataPersistenceSupport.requireText(code, "code"));
        if (required.tenantId() == null) query.isNull("tenant_id"); else query.eq("tenant_id", required.tenantId());
        return mapper.selectFresh(query).stream().map(converter::toDefinition).findFirst();
    }

    @Override
    public Optional<AgentSkillDefinition> findVisibleByCode(AgentMetadataLookup scope, String code) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(scope);
        return Optional.ofNullable(mapper.selectVisibleByCode(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requireText(code, "code")
                ))
                .map(converter::toDefinition);
    }

    @Override
    public List<AgentSkillCatalogEntry> catalog(AgentMetadataLookup accessScope, long afterIdExclusive, int limit,
            String keyword, List<Long> releaseIds) {
        var required = AgentMetadataPersistenceSupport.requireLookup(accessScope);
        return mapper.selectCatalog(required.appId(), required.tenantId(),
                AgentMetadataPersistenceSupport.requireNonNegative(afterIdExclusive, "afterIdExclusive"),
                AgentContracts.capCursorFetchLimit(limit), keyword, List.copyOf(releaseIds));
    }

    @Override
    public List<AgentSkillDefinition> listVisible(
            AgentMetadataLookup accessScope,
            long afterIdExclusive,
            int limit
    ) {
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
    public Optional<AgentSkillReleaseNumberAllocation> advanceReleaseSequence(
            MetadataOwner scope,
            Long definitionId,
            long expectedVersionNo,
            int expectedLastReleaseNo,
            Instant now
    ) {
        MetadataOwner requiredScope = AgentMetadataPersistenceSupport.requireScope(scope);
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
    public boolean updateIfVersionMatches(AgentSkillDefinition definition, long expectedVersionNo) {
        AgentSkillDefinitionEntity entity = converter.toDefinitionEntity(
                Objects.requireNonNull(definition, "definition must not be null")
        );
        return mapper.updateIfVersionMatches(
                entity,
                AgentMetadataPersistenceSupport.requireNonNegative(expectedVersionNo, "expectedVersionNo")
        ) == 1;
    }
}
