package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.idempotency.AgentIdempotencyConflictException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentStagedReleaseCandidate;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import java.util.function.Supplier;
import java.util.Objects;
import java.util.Optional;
import java.time.Instant;

public final class MybatisAgentReleaseRepository implements AgentReleaseRepository {
    @Override
    public boolean hasActiveReferences(MetadataOwner owner, Long versionId) {
        var required = AgentMetadataPersistenceSupport.requireScope(owner);
        return releaseMapper.hasActiveReferences(required.appId(), required.tenantId(),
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
    @Override public java.util.List<AgentRelease> pageExactHistory(MetadataOwner owner, Long parentId, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid history page");
        return releaseMapper.selectFresh(historyQuery(owner, parentId).orderByDesc("release_no", "id")
                .last("limit " + limit + " offset " + offset)).stream().map(row -> toRelease(Optional.of(row)).orElseThrow()).toList();
    }
    @Override public long countExactHistory(MetadataOwner owner, Long parentId) {
        return releaseMapper.countFresh(historyQuery(owner, parentId));
    }
    @Override public Optional<AgentRelease> findExactHistory(MetadataOwner owner, Long parentId, Long id) {
        AgentMetadataPersistenceSupport.requirePositive(id, "id");
        return Optional.ofNullable(releaseMapper.selectFresh(historyQuery(owner, parentId).eq("id", id)).stream().findFirst().orElse(null)).map(row -> toRelease(Optional.of(row)).orElseThrow());
    }
    private static com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<AgentReleaseEntity> historyQuery(MetadataOwner owner, Long parentId) {
        AgentMetadataPersistenceSupport.requireScope(owner);
        AgentMetadataPersistenceSupport.requirePositive(parentId, "parentId");
        var query = new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<AgentReleaseEntity>()
                .eq("app_id", owner.appId()).eq("definition_id", parentId);
        if (owner.tenantId() == null) query.isNull("tenant_id"); else query.eq("tenant_id", owner.tenantId());
        return query;
    }


    private final NativeMetadataContentCache cache;
    private final AgentReleaseMapper releaseMapper;
    private final AgentReleaseCapabilityMapper releaseCapabilityMapper;
    private final AgentReleaseSkillMapper releaseSkillMapper;
    private final AgentMetadataEntityConverter converter;

    public MybatisAgentReleaseRepository(AgentReleaseMapper releaseMapper,
            AgentReleaseCapabilityMapper releaseCapabilityMapper,
            AgentReleaseSkillMapper releaseSkillMapper,
            AgentMetadataEntityConverter converter) {
        this(releaseMapper, releaseCapabilityMapper, releaseSkillMapper, converter, null);
    }

    public MybatisAgentReleaseRepository(AgentReleaseMapper releaseMapper,
            AgentReleaseCapabilityMapper releaseCapabilityMapper,
            AgentReleaseSkillMapper releaseSkillMapper,
            AgentMetadataEntityConverter converter, NativeMetadataContentCache cache) {
        this.releaseMapper = Objects.requireNonNull(releaseMapper, "releaseMapper must not be null");
        this.releaseCapabilityMapper = Objects.requireNonNull(
                releaseCapabilityMapper,
                "releaseCapabilityMapper must not be null"
        );
        this.releaseSkillMapper = Objects.requireNonNull(releaseSkillMapper, "releaseSkillMapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
        this.cache = cache;
    }

    private AgentReleaseEntity read(AgentMetadataLookup scope, Supplier<AgentReleaseEntity> direct, Supplier<AgentReleaseEntity> descriptor) {
        return cache == null ? direct.get() : cache.read(AgentNativeMetadataDefinitions.RELEASE, AgentNativeMetadataDefinitions.scope(scope),
                direct, descriptor, releaseMapper::selectExactContent);
    }

    private List<AgentReleaseEntity> readAll(AgentMetadataLookup scope, Supplier<List<AgentReleaseEntity>> direct, Supplier<List<AgentReleaseEntity>> descriptor) {
        return cache == null ? direct.get() : cache.readAll(AgentNativeMetadataDefinitions.RELEASE, AgentNativeMetadataDefinitions.scope(scope),
                direct, descriptor, releaseMapper::selectExactContent);
    }

    @Override
    public void insert(AgentRelease release) {
        AgentRelease aggregate = Objects.requireNonNull(release, "release must not be null");
        assertActiveTransaction();
        Optional<AgentRelease> existing = findByDefinitionAndIdempotencyKey(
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
            for (int i = 0; i < aggregate.capabilityBindings().size(); i++) {
                releaseCapabilityMapper.insert(converter.toReleaseCapabilityEntity(
                        MybatisPlusIdGenerator.nextId(),
                        aggregate.scope(),
                        aggregate.id(),
                        aggregate.capabilityBindings().get(i),
                        i,
                        aggregate.createdAt()
                ));
            }
            for (int i = 0; i < aggregate.skillBindings().size(); i++) {
                releaseSkillMapper.insert(converter.toReleaseSkillEntity(
                        MybatisPlusIdGenerator.nextId(),
                        aggregate.scope(),
                        aggregate.id(),
                        aggregate.skillBindings().get(i),
                        i,
                        aggregate.createdAt()
                ));
            }
        } catch (DuplicateKeyException ex) {
            AgentRelease duplicate = findByDefinitionAndIdempotencyKey(
                    aggregate.scope(),
                    aggregate.definitionId(),
                    aggregate.idempotencyKey()
            ).orElseThrow(() -> ex);
            ensureSameRequestHash(aggregate, duplicate);
        }
    }

    @Override
    public Optional<AgentRelease> findVisibleById(AgentMetadataLookup scope, Long id) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(scope);
        return toRelease(Optional.ofNullable(read(requiredScope, () -> releaseMapper.selectVisibleById(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(id, "id")
        ), () -> releaseMapper.selectVisibleByIdDescriptor(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(id, "id")
        ))));
    }

    @Override
    public Optional<AgentRelease> findByIdForUpdate(MetadataOwner scope, Long id) {
        assertActiveTransaction();
        MetadataOwner requiredScope = AgentMetadataPersistenceSupport.requireScope(scope);
        return toRelease(Optional.ofNullable(releaseMapper.selectExactByIdForUpdate(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(id, "id")
        )));
    }

    @Override
    public List<AgentStagedReleaseCandidate> listStagedBefore(
            Instant createdBefore,
            Instant afterCreatedAt,
            long afterReleaseIdExclusive,
            int limit
    ) {
        Objects.requireNonNull(createdBefore, "createdBefore must not be null");
        Objects.requireNonNull(afterCreatedAt, "afterCreatedAt must not be null");
        AgentMetadataPersistenceSupport.requireNonNegative(afterReleaseIdExclusive, "afterReleaseIdExclusive");
        return releaseMapper.selectStagedCandidates(
                        createdBefore,
                        afterCreatedAt,
                        afterReleaseIdExclusive,
                        AgentMetadataPersistenceSupport.capLimit(limit)
                ).stream()
                .map(row -> new AgentStagedReleaseCandidate(
                        io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(row.appId, row.tenantId), row.id, row.createdAt
                ))
                .toList();
    }

    @Override
    public Optional<AgentRelease> findVisibleByDefinitionAndReleaseNo(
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
    public Optional<AgentRelease> findByDefinitionAndIdempotencyKey(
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
    public List<AgentRelease> listVisibleByDefinition(
            AgentMetadataLookup accessScope,
            Long definitionId,
            Integer beforeReleaseNoExclusive,
            int limit
    ) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(accessScope);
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
    public boolean updateStatusIfVersionMatches(AgentRelease next, long expectedVersionNo) {
        if (next.status() == io.saasforge.agent.core.definition.AgentReleaseStatus.ACTIVE) {
            assertActiveTransaction();
            if (!releaseMapper.lockPublicationGraph(next.scope().appId(), next.scope().tenantId(), next.id())) {
                throw new io.saasforge.error.ApplicationException(io.saasforge.error.ErrorType.CONFLICT,
                        "AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE", "Agent publication dependency unavailable");
            }
        }
        AgentReleaseEntity entity = converter.toReleaseEntity(Objects.requireNonNull(next, "next must not be null"));
        return releaseMapper.updateStatusIfVersionMatches(
                entity,
                AgentMetadataPersistenceSupport.requireNonNegative(expectedVersionNo, "expectedVersionNo")
        ) == 1;
    }

    private Optional<AgentRelease> toRelease(Optional<AgentReleaseEntity> maybeEntity) {
        return maybeEntity.map(entity -> entity.capabilityBindingsJson != null ? converter.toNativeRelease(entity) : converter.toRelease(
                entity,
                releaseCapabilityMapper.selectByRelease(entity.appId, entity.tenantId, entity.id),
                releaseSkillMapper.selectByRelease(entity.appId, entity.tenantId, entity.id)
        ));
    }

    private static void ensureSameRequestHash(AgentRelease requested, AgentRelease existing) {
        if (!requested.requestHash().equals(existing.requestHash())) {
            throw new AgentIdempotencyConflictException(
                    requested.idempotencyKey(),
                    "agent release idempotency key has already been used with a different request hash"
            );
        }
    }

    private static void assertActiveTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("agent release insert requires an active transaction");
        }
    }
}
