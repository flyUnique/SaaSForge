package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.agent.core.idempotency.AgentIdempotencyConflictException;
import io.saasforge.agent.core.scope.AgentMetadataLookup;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.port.metadata.AgentActiveVersionReference;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataOwner;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

public final class MybatisAgentSkillReleaseRepository implements AgentSkillReleaseRepository {
    @Override
    public void lockPublicationDependencies(MetadataOwner owner, List<Long> capabilityIds, List<Long> skillIds) {
        assertActiveTransaction();
        var scope = AgentMetadataPersistenceSupport.requireScope(owner);
        // The native activation fence checks direct dependencies, capability first. Take
        // that same order for the full closure so indirect revocations cannot slip in.
        var capabilities = capabilityIds.stream().distinct().sorted().toList();
        if (!capabilities.isEmpty() && !capabilities.equals(
                releaseMapper.lockActiveCapabilities(scope.appId(), scope.tenantId(), capabilities))) {
            throw new ApplicationException(ErrorType.CONFLICT, "AGENT_CAPABILITY_NOT_ACTIVE",
                    "agent capability dependency is unavailable");
        }
        if (!activeDependencies(scope, skillIds.stream().distinct().sorted().toList(), true)) {
            throw unavailableDependency();
        }
    }

    private static ApplicationException unavailableDependency() {
        return new ApplicationException(ErrorType.CONFLICT, "AGENT_SKILL_DEPENDENCY_NOT_ACTIVE",
                "agent skill dependency is unavailable");
    }

    @Override
    public void lockRunDependencies(MetadataOwner owner, Long agentReleaseId) {
        assertActiveTransaction();
        if (!runDependenciesAvailable(owner, agentReleaseId, true)) {
            var skillIds = releaseMapper.runDependencies(owner.appId(), owner.tenantId(), agentReleaseId);
            if (!activeDependencies(owner, skillIds, false)) throw unavailableDependency();
            throw new ApplicationException(ErrorType.CONFLICT, "AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE",
                    "agent directory or dependency is unavailable");
        }
    }

    @Override
    public boolean runDependenciesAvailable(MetadataOwner owner, Long agentReleaseId) {
        return runDependenciesAvailable(owner, agentReleaseId, false);
    }

    private boolean runDependenciesAvailable(MetadataOwner owner, Long agentReleaseId, boolean lockRows) {
        var scope = AgentMetadataPersistenceSupport.requireScope(owner);
        var tenantId = scope.tenantId();
        AgentMetadataPersistenceSupport.requirePositive(agentReleaseId, "agentReleaseId");
        if (!releaseMapper.directoryAdmitted(scope.appId(), tenantId, agentReleaseId, lockRows)) return false;
        var ids = releaseMapper.runDependencies(scope.appId(), tenantId, agentReleaseId);
        return activeDependencies(scope, ids, lockRows);
    }

    private boolean activeDependencies(MetadataOwner scope, List<Long> ids, boolean lockRows) {
        // Both SQL queries return distinct, sorted IDs. A missing lock means the frozen
        // version or its directory is no longer active in the caller's scope.
        return ids.isEmpty() || (ids.size() <= io.saasforge.agent.core.skill.AgentSkillDependencyTraversal.MAX_SKILLS
                && ids.equals(releaseMapper.activeDependencies(scope.appId(), scope.tenantId(), ids, lockRows)));
    }

    @Override
    public boolean hasOtherBlockingReferences(MetadataOwner owner, Long versionId) {
        var scope = AgentMetadataPersistenceSupport.requireScope(owner);
        return releaseMapper.hasOtherBlockingReferences(scope.appId(), scope.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(versionId, "versionId"));
    }

    @Override
    public boolean hasBlockingReferences(MetadataOwner owner, Long definitionId, Long versionId) {
        return releaseMapper.hasBlockingReferences(
                new io.saasforge.agent.port.metadata.AgentSkillImpactRepository.Target(owner, definitionId, versionId, false));
    }

    @Override
    public List<AgentActiveVersionReference> activeVersionReferences(MetadataOwner owner, Long versionId) {
        var required = AgentMetadataPersistenceSupport.requireScope(owner);
        return releaseMapper.activeVersionReferences(required.appId(), required.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(versionId, "versionId"));
    }

    @Override public io.saasforge.metadata.installation.NativePublicationHistory findPublicationHistory(MetadataOwner owner, Long parentId) {
        AgentMetadataPersistenceSupport.requireScope(owner); AgentMetadataPersistenceSupport.requirePositive(parentId, "parentId");
        return Objects.requireNonNull(releaseMapper.selectPublicationHistory(owner.appId(), owner.tenantId(), parentId));
    }
    @Override public void lockExactHistory(MetadataOwner owner, Long parentId) {
        assertActiveTransaction(); AgentMetadataPersistenceSupport.requireScope(owner); AgentMetadataPersistenceSupport.requirePositive(parentId, "parentId");
        releaseMapper.lockExactHistory(owner.appId(), owner.tenantId(), parentId);
    }
    @Override public java.util.List<AgentSkillRelease> pageExactHistory(MetadataOwner owner, Long parentId, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid history page");
        return releaseMapper.selectFresh(historyQuery(owner, parentId).orderByDesc("release_no", "id")
                .last("limit " + limit + " offset " + offset)).stream().map(row -> toRelease(Optional.of(row)).orElseThrow()).toList();
    }
    @Override public long countExactHistory(MetadataOwner owner, Long parentId) {
        return releaseMapper.countFresh(historyQuery(owner, parentId));
    }
    @Override public Optional<AgentSkillRelease> findExactHistory(MetadataOwner owner, Long parentId, Long id) {
        AgentMetadataPersistenceSupport.requirePositive(id, "id");
        return Optional.ofNullable(releaseMapper.selectFresh(historyQuery(owner, parentId).eq("id", id)).stream().findFirst().orElse(null)).map(row -> toRelease(Optional.of(row)).orElseThrow());
    }
    private static com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<AgentSkillReleaseEntity> historyQuery(MetadataOwner owner, Long parentId) {
        AgentMetadataPersistenceSupport.requireScope(owner);
        AgentMetadataPersistenceSupport.requirePositive(parentId, "parentId");
        var query = new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<AgentSkillReleaseEntity>()
                .eq("app_id", owner.appId()).eq("definition_id", parentId);
        if (owner.tenantId() == null) query.isNull("tenant_id"); else query.eq("tenant_id", owner.tenantId());
        return query;
    }


    private final NativeMetadataContentCache cache;
    private final AgentSkillDefinitionMapper definitionMapper;
    private final AgentSkillReleaseMapper releaseMapper;
    private final AgentSkillReleaseSkillMapper skillDependencyMapper;
    private final AgentSkillReleaseCapabilityMapper capabilityDependencyMapper;
    private final AgentSkillEntityConverter converter;

    public MybatisAgentSkillReleaseRepository(AgentSkillDefinitionMapper definitionMapper,
            AgentSkillReleaseMapper releaseMapper,
            AgentSkillReleaseSkillMapper skillDependencyMapper,
            AgentSkillReleaseCapabilityMapper capabilityDependencyMapper,
            AgentSkillEntityConverter converter) {
        this(definitionMapper, releaseMapper, skillDependencyMapper, capabilityDependencyMapper, converter, null);
    }

    public MybatisAgentSkillReleaseRepository(AgentSkillDefinitionMapper definitionMapper,
            AgentSkillReleaseMapper releaseMapper,
            AgentSkillReleaseSkillMapper skillDependencyMapper,
            AgentSkillReleaseCapabilityMapper capabilityDependencyMapper,
            AgentSkillEntityConverter converter, NativeMetadataContentCache cache) {
        this.definitionMapper = Objects.requireNonNull(definitionMapper, "definitionMapper must not be null");
        this.releaseMapper = Objects.requireNonNull(releaseMapper, "releaseMapper must not be null");
        this.skillDependencyMapper = Objects.requireNonNull(
                skillDependencyMapper,
                "skillDependencyMapper must not be null"
        );
        this.capabilityDependencyMapper = Objects.requireNonNull(
                capabilityDependencyMapper,
                "capabilityDependencyMapper must not be null"
        );
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
        this.cache = cache;
    }

    private AgentSkillReleaseEntity read(AgentMetadataLookup scope, Supplier<AgentSkillReleaseEntity> direct, Supplier<AgentSkillReleaseEntity> descriptor) {
        return cache == null ? direct.get() : cache.read(AgentNativeMetadataDefinitions.SKILL_RELEASE, AgentNativeMetadataDefinitions.scope(scope),
                direct, descriptor, releaseMapper::selectExactContent);
    }

    private List<AgentSkillReleaseEntity> readAll(AgentMetadataLookup scope, Supplier<List<AgentSkillReleaseEntity>> direct, Supplier<List<AgentSkillReleaseEntity>> descriptor) {
        return cache == null ? direct.get() : cache.readAll(AgentNativeMetadataDefinitions.SKILL_RELEASE, AgentNativeMetadataDefinitions.scope(scope),
                direct, descriptor, releaseMapper::selectExactContent);
    }

    @Override
    public void insert(AgentSkillRelease release) {
        AgentSkillRelease aggregate = Objects.requireNonNull(release, "release must not be null");
        assertActiveTransaction();
        Optional<AgentSkillRelease> existing = findByDefinitionAndIdempotencyKey(
                aggregate.scope(),
                aggregate.definitionId(),
                aggregate.idempotencyKey()
        );
        if (existing.isPresent()) {
            ensureSameRequestHash(aggregate, existing.get());
            return;
        }
        try {
            releaseMapper.insert(converter.toReleaseEntity(aggregate));
            for (int i = 0; i < aggregate.skillDependencies().size(); i++) {
                skillDependencyMapper.insert(converter.toReleaseSkillDependencyEntity(
                        MybatisPlusIdGenerator.nextId(),
                        aggregate.scope(),
                        aggregate.id(),
                        aggregate.skillDependencies().get(i),
                        i,
                        aggregate.createdAt()
                ));
            }
            for (int i = 0; i < aggregate.capabilityDependencies().size(); i++) {
                capabilityDependencyMapper.insert(converter.toReleaseCapabilityDependencyEntity(
                        MybatisPlusIdGenerator.nextId(),
                        aggregate.scope(),
                        aggregate.id(),
                        aggregate.capabilityDependencies().get(i),
                        i,
                        aggregate.createdAt()
                ));
            }
        } catch (DuplicateKeyException ex) {
            AgentSkillRelease duplicate = findByDefinitionAndIdempotencyKey(
                    aggregate.scope(),
                    aggregate.definitionId(),
                    aggregate.idempotencyKey()
            ).orElseThrow(() -> ex);
            ensureSameRequestHash(aggregate, duplicate);
        }
    }

    @Override
    public Optional<AgentSkillRelease> findVisibleById(AgentMetadataLookup scope, Long releaseId) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(scope);
        return toRelease(Optional.ofNullable(read(requiredScope, () -> releaseMapper.selectVisibleById(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(releaseId, "releaseId")
        ), () -> releaseMapper.selectVisibleByIdDescriptor(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(releaseId, "releaseId")
        ))));
    }

    @Override
    public Optional<AgentSkillRelease> findVisibleByDefinitionAndReleaseNo(
            AgentMetadataLookup scope,
            Long definitionId,
            int releaseNo
    ) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(scope);
        return toRelease(Optional.ofNullable(read(requiredScope, () -> releaseMapper.selectVisibleByDefinitionAndReleaseNo(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(definitionId, "definitionId"),
                AgentMetadataPersistenceSupport.requirePositive(releaseNo, "releaseNo")
        ), () -> releaseMapper.selectVisibleByDefinitionAndReleaseNoDescriptor(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(definitionId, "definitionId"),
                AgentMetadataPersistenceSupport.requirePositive(releaseNo, "releaseNo")
        ))));
    }

    @Override
    public Optional<AgentSkillRelease> findVisibleByDefinitionCodeAndReleaseNo(
            AgentMetadataLookup scope,
            String skillCode,
            int releaseNo
    ) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(scope);
        AgentSkillDefinitionEntity definition = definitionMapper.selectVisibleByCode(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentMetadataPersistenceSupport.requireText(skillCode, "skillCode")
        );
        if (definition == null) {
            return Optional.empty();
        }
        return findVisibleByDefinitionAndReleaseNo(requiredScope, definition.id, releaseNo);
    }

    @Override
    public Optional<AgentSkillRelease> findByDefinitionAndIdempotencyKey(
            MetadataOwner scope,
            Long definitionId,
            String idempotencyKey
    ) {
        MetadataOwner requiredScope = AgentMetadataPersistenceSupport.requireScope(scope);
        return toRelease(Optional.ofNullable(releaseMapper.selectExactByDefinitionAndIdempotencyKey(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(definitionId, "definitionId"),
                AgentMetadataPersistenceSupport.requireText(idempotencyKey, "idempotencyKey")
        )));
    }

    @Override
    public List<AgentSkillRelease> listVisibleByDefinition(
            AgentMetadataLookup scope,
            Long definitionId,
            Integer beforeReleaseNoExclusive,
            int limit
    ) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(scope);
        if (beforeReleaseNoExclusive != null) {
            AgentMetadataPersistenceSupport.requirePositive(beforeReleaseNoExclusive, "beforeReleaseNoExclusive");
        }
        return readAll(requiredScope, () -> releaseMapper.selectVisiblePageByDefinition(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requirePositive(definitionId, "definitionId"),
                        beforeReleaseNoExclusive,
                        AgentMetadataPersistenceSupport.capLimit(limit)
                ), () -> releaseMapper.selectVisiblePageByDefinitionDescriptor(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requirePositive(definitionId, "definitionId"),
                        beforeReleaseNoExclusive,
                        AgentMetadataPersistenceSupport.capLimit(limit)
                ))
                .stream()
                .map(entity -> toRelease(Optional.of(entity)).orElseThrow())
                .toList();
    }

    @Override
    public boolean updateStatusIfVersionMatches(AgentSkillRelease next, long expectedVersionNo) {
        if (next.status() == io.saasforge.agent.core.skill.AgentSkillReleaseStatus.ACTIVE) {
            assertActiveTransaction();
            if (!releaseMapper.lockPublicationGraph(next.scope().appId(), next.scope().tenantId(), next.id())) {
                throw new io.saasforge.error.ApplicationException(io.saasforge.error.ErrorType.CONFLICT,
                        "AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE", "Agent publication dependency unavailable");
            }
        }
        AgentSkillReleaseEntity entity = converter.toReleaseEntity(Objects.requireNonNull(next, "next must not be null"));
        return releaseMapper.updateStatusIfVersionMatches(
                entity,
                AgentMetadataPersistenceSupport.requireNonNegative(expectedVersionNo, "expectedVersionNo")
        ) == 1;
    }

    private Optional<AgentSkillRelease> toRelease(Optional<AgentSkillReleaseEntity> maybeEntity) {
        return maybeEntity.map(entity -> entity.capabilityBindingsJson != null ? converter.toNativeRelease(entity) : converter.toRelease(
                entity,
                skillDependencyMapper.selectByRelease(entity.appId, entity.tenantId, entity.id),
                capabilityDependencyMapper.selectByRelease(entity.appId, entity.tenantId, entity.id)
        ));
    }

    private static void ensureSameRequestHash(AgentSkillRelease requested, AgentSkillRelease existing) {
        if (!requested.requestHash().equals(existing.requestHash())) {
            throw new AgentIdempotencyConflictException(
                    requested.idempotencyKey(),
                    "agent skill release idempotency key has already been used with a different request hash"
            );
        }
    }

    private static void assertActiveTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("agent skill release insert requires an active transaction");
        }
    }
}
