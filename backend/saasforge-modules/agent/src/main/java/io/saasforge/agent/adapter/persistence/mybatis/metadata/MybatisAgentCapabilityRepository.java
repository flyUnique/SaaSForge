package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;

import java.util.LinkedHashSet;
import java.util.List;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import java.util.function.Supplier;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class MybatisAgentCapabilityRepository implements AgentCapabilityRepository {
    private AgentCapabilityVersion toHistoryVersion(AgentCapabilityVersionEntity row, MetadataOwner owner) {
        var query = new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<AgentCapabilityEntity>()
                .eq("app_id", owner.appId()).eq("id", row.capabilityId);
        if (owner.tenantId() == null) query.isNull("tenant_id"); else query.eq("tenant_id", owner.tenantId());
        var parent = Objects.requireNonNull(capabilityMapper.selectFresh(query).stream().findFirst().orElse(null), "Exact capability owner missing");
        row.capabilityCode = parent.capabilityCode;
        return converter.toCapabilityVersion(row);
    }

    @Override
    public boolean hasActiveReferences(MetadataOwner owner, Long versionId) {
        var required = AgentMetadataPersistenceSupport.requireScope(owner);
        return versionMapper.hasActiveReferences(required.appId(), required.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(versionId, "versionId"));
    }

    @Override public java.util.List<io.saasforge.agent.port.metadata.AgentActiveVersionReference> activeVersionReferences(MetadataOwner owner, Long versionId) {
        var required = AgentMetadataPersistenceSupport.requireScope(owner);
        return versionMapper.activeVersionReferences(required.appId(), AgentMetadataPersistenceSupport.requirePositive(versionId, "versionId"));
    }

    @Override public io.saasforge.metadata.installation.NativePublicationHistory findPublicationHistory(MetadataOwner owner, Long parentId) {
        AgentMetadataPersistenceSupport.requireScope(owner); AgentMetadataPersistenceSupport.requirePositive(parentId, "parentId");
        return Objects.requireNonNull(versionMapper.selectPublicationHistory(owner.appId(), owner.tenantId(), parentId));
    }
    @Override public void lockExactHistory(MetadataOwner owner, Long parentId) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                || org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new IllegalStateException("Capability native history lock requires a write transaction");
        AgentMetadataPersistenceSupport.requireScope(owner); AgentMetadataPersistenceSupport.requirePositive(parentId, "parentId");
        versionMapper.lockExactHistory(owner.appId(), owner.tenantId(), parentId);
    }
    @Override public java.util.List<AgentCapabilityVersion> pageExactHistory(MetadataOwner owner, Long parentId, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid history page");
        return versionMapper.selectFresh(historyQuery(owner, parentId).orderByDesc("capability_version", "id")
                .last("limit " + limit + " offset " + offset)).stream().map(row -> toHistoryVersion(row, owner)).toList();
    }
    @Override public long countExactHistory(MetadataOwner owner, Long parentId) {
        return versionMapper.countFresh(historyQuery(owner, parentId));
    }
    @Override public Optional<AgentCapabilityVersion> findExactHistory(MetadataOwner owner, Long parentId, Long id) {
        AgentMetadataPersistenceSupport.requirePositive(id, "id");
        return Optional.ofNullable(versionMapper.selectFresh(historyQuery(owner, parentId).eq("id", id)).stream().findFirst().orElse(null)).map(row -> toHistoryVersion(row, owner));
    }
    private static com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<AgentCapabilityVersionEntity> historyQuery(MetadataOwner owner, Long parentId) {
        AgentMetadataPersistenceSupport.requireScope(owner);
        AgentMetadataPersistenceSupport.requirePositive(parentId, "parentId");
        var query = new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<AgentCapabilityVersionEntity>()
                .eq("app_id", owner.appId()).eq("capability_id", parentId);
        if (owner.tenantId() == null) query.isNull("tenant_id"); else query.eq("tenant_id", owner.tenantId());
        return query;
    }


    private static final int MAX_BATCH_SIZE = 500;

    private final NativeMetadataContentCache cache;
    private final AgentCapabilityMapper capabilityMapper;
    private final AgentCapabilityVersionMapper versionMapper;
    private final AgentMetadataEntityConverter converter;

    public MybatisAgentCapabilityRepository(AgentCapabilityMapper capabilityMapper,
            AgentCapabilityVersionMapper versionMapper,
            AgentMetadataEntityConverter converter) {
        this(capabilityMapper, versionMapper, converter, null);
    }

    public MybatisAgentCapabilityRepository(AgentCapabilityMapper capabilityMapper,
            AgentCapabilityVersionMapper versionMapper,
            AgentMetadataEntityConverter converter, NativeMetadataContentCache cache) {
        this.capabilityMapper = Objects.requireNonNull(capabilityMapper, "capabilityMapper must not be null");
        this.versionMapper = Objects.requireNonNull(versionMapper, "versionMapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
        this.cache = cache;
    }

    private AgentCapabilityVersionEntity read(AgentMetadataLookup scope, Supplier<AgentCapabilityVersionEntity> direct, Supplier<AgentCapabilityVersionEntity> descriptor) {
        return cache == null ? direct.get() : cache.read(AgentNativeMetadataDefinitions.CAPABILITY, AgentNativeMetadataDefinitions.scope(scope),
                direct, descriptor, versionMapper::selectExactContent);
    }

    private List<AgentCapabilityVersionEntity> readAll(AgentMetadataLookup scope, Supplier<List<AgentCapabilityVersionEntity>> direct, Supplier<List<AgentCapabilityVersionEntity>> descriptor) {
        return cache == null ? direct.get() : cache.readAll(AgentNativeMetadataDefinitions.CAPABILITY, AgentNativeMetadataDefinitions.scope(scope),
                direct, descriptor, versionMapper::selectExactContent);
    }

    @Override
    public void insert(AgentCapability capability) {
        capabilityMapper.insert(converter.toCapabilityEntity(Objects.requireNonNull(
                capability,
                "capability must not be null"
        )));
    }

    @Override
    public Optional<AgentCapability> findExactById(MetadataOwner owner, Long id) {
        var query = AgentMetadataPersistenceSupport.<AgentCapabilityEntity>exactOwnerQuery(owner)
                .eq("id", AgentMetadataPersistenceSupport.requirePositive(id, "id"));
        return capabilityMapper.selectFresh(query).stream().map(converter::toCapability).findFirst();
    }

    @Override
    public Optional<AgentCapability> findExactByCode(MetadataOwner owner, String code) {
        var query = AgentMetadataPersistenceSupport.<AgentCapabilityEntity>exactOwnerQuery(owner)
                .eq("capability_code", AgentMetadataPersistenceSupport.requireText(code, "code"));
        return capabilityMapper.selectFresh(query).stream().map(converter::toCapability).findFirst();
    }

    @Override
    public Optional<AgentCapability> findVisibleByCode(AgentMetadataLookup scope, String code) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(scope);
        return Optional.ofNullable(capabilityMapper.selectVisibleByCode(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requireText(code, "code")
                ))
                .map(converter::toCapability);
    }

    @Override
    public boolean updateIfVersionMatches(AgentCapability capability, long expectedVersionNo) {
        AgentCapabilityEntity entity = converter.toCapabilityEntity(Objects.requireNonNull(
                capability,
                "capability must not be null"
        ));
        return capabilityMapper.updateIfVersionMatches(
                entity,
                AgentMetadataPersistenceSupport.requireNonNegative(expectedVersionNo, "expectedVersionNo")
        ) == 1;
    }

    private void lockCompensation(AgentCapabilityVersion version) {
        if (version.status() != io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.ACTIVE
                || version.compensationCapabilityVersionId() == null) return;
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                || org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Publishing a compensation requires a writable transaction");
        }
        if (!versionMapper.lockPublicationGraph(version.scope().appId(), version.scope().tenantId(),
                version.compensationCapabilityVersionId())) {
            throw new io.saasforge.error.ApplicationException(io.saasforge.error.ErrorType.CONFLICT,
                    "AGENT_CAPABILITY_COMPENSATION_UNAVAILABLE", "Compensation capability unavailable");
        }
    }

    @Override
    public void insertVersion(AgentCapabilityVersion version) {
        lockCompensation(version);
        versionMapper.insert(converter.toCapabilityVersionEntity(Objects.requireNonNull(version, "version must not be null")));
    }

    @Override
    public Optional<AgentCapabilityVersion> findVisibleVersionById(AgentMetadataLookup scope, Long id) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(scope);
        return Optional.ofNullable(read(requiredScope, () -> versionMapper.selectVisibleById(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requirePositive(id, "id")
                ), () -> versionMapper.selectVisibleByIdDescriptor(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requirePositive(id, "id")
                )))
                .map(converter::toCapabilityVersion);
    }

    @Override
    public Optional<AgentCapabilityVersion> findVisibleVersionByRef(AgentMetadataLookup scope, AgentCapabilityRef ref) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(scope);
        AgentCapabilityRef requiredRef = Objects.requireNonNull(ref, "ref must not be null");
        return Optional.ofNullable(read(requiredScope, () -> versionMapper.selectVisibleByRef(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        requiredRef.capabilityCode(),
                        requiredRef.capabilityVersion()
                ), () -> versionMapper.selectVisibleByRefDescriptor(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        requiredRef.capabilityCode(),
                        requiredRef.capabilityVersion()
                )))
                .map(converter::toCapabilityVersion);
    }

    @Override
    public List<AgentCapabilityVersion> findVisibleVersionsByIds(
            AgentMetadataLookup accessScope,
            List<Long> capabilityVersionIds
    ) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(accessScope);
        List<Long> ids = List.copyOf(Objects.requireNonNull(
                capabilityVersionIds,
                "capabilityVersionIds must not be null"
        ));
        if (ids.isEmpty()) {
            return List.of();
        }
        if (ids.size() > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException("capabilityVersionIds size must be <= " + MAX_BATCH_SIZE);
        }
        ids.forEach(id -> AgentMetadataPersistenceSupport.requirePositive(id, "capabilityVersionId"));
        if (new LinkedHashSet<>(ids).size() != ids.size()) {
            throw new IllegalArgumentException("capabilityVersionIds must not contain duplicate ids");
        }

        Map<Long, AgentCapabilityVersion> byId = readAll(requiredScope, () -> versionMapper.selectVisibleByIds(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        ids
                ), () -> versionMapper.selectVisibleByIdsDescriptor(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        ids
                ))
                .stream()
                .map(converter::toCapabilityVersion)
                .collect(Collectors.toMap(AgentCapabilityVersion::id, Function.identity()));
        if (byId.size() != ids.size()) {
            throw new AgentMetadataNotFoundException("one or more capability version ids are missing or out of scope");
        }
        return ids.stream()
                .map(byId::get)
                .toList();
    }

    @Override
    public List<AgentCapabilityVersion> listVisiblePublishedVersions(
            AgentMetadataLookup accessScope,
            long afterIdExclusive,
            int limit
    ) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(accessScope);
        return readAll(requiredScope, () -> versionMapper.selectVisiblePublishedPage(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requireNonNegative(afterIdExclusive, "afterIdExclusive"),
                        AgentMetadataPersistenceSupport.capLimit(limit)
                ), () -> versionMapper.selectVisiblePublishedPageDescriptor(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requireNonNegative(afterIdExclusive, "afterIdExclusive"),
                        AgentMetadataPersistenceSupport.capLimit(limit)
                ))
                .stream()
                .map(converter::toCapabilityVersion)
                .toList();
    }

    @Override
    public boolean updateVersionStatusIfVersionMatches(AgentCapabilityVersion next, long expectedVersionNo) {
        lockCompensation(next);
        AgentCapabilityVersionEntity entity = converter.toCapabilityVersionEntity(Objects.requireNonNull(
                next,
                "next must not be null"
        ));
        return versionMapper.updateStatusIfVersionMatches(
                entity,
                AgentMetadataPersistenceSupport.requireNonNegative(expectedVersionNo, "expectedVersionNo")
        ) == 1;
    }
}
