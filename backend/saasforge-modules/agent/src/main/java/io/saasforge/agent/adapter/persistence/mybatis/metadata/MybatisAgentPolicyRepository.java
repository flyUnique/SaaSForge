package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import io.saasforge.agent.core.policy.AgentPolicy;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;

import java.util.List;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import java.util.function.Supplier;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

public final class MybatisAgentPolicyRepository implements AgentPolicyRepository {

    private final NativeMetadataContentCache cache;
    private final AgentPolicyMapper mapper;
    private final AgentMetadataEntityConverter converter;

    public MybatisAgentPolicyRepository(AgentPolicyMapper mapper, AgentMetadataEntityConverter converter) {
        this(mapper, converter, null);
    }

    public MybatisAgentPolicyRepository(AgentPolicyMapper mapper, AgentMetadataEntityConverter converter, NativeMetadataContentCache cache) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
        this.cache = cache;
    }

    @Override
    public void lockExactTarget(MetadataOwner owner, AgentPolicyTarget target, String policyCode) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("AGENT_POLICY_TRANSACTION_REQUIRED");
        }
        AgentMetadataPersistenceSupport.requireScope(owner);
        Objects.requireNonNull(target, "target");
        mapper.lockExactTarget(owner.appId(), owner.tenantId(), target.scope().name(), target.scopeRefId(),
                AgentMetadataPersistenceSupport.requireText(policyCode, "policyCode"));
    }

    @Override
    public List<AgentPolicy> pageExactHistory(MetadataOwner owner, AgentPolicyTarget target, String policyCode, int offset, int limit) {
        AgentMetadataPersistenceSupport.requireScope(owner);
        Objects.requireNonNull(target, "target");
        AgentMetadataPersistenceSupport.requireNonNegative(offset, "offset");
        return mapper.selectExactHistory(owner.appId(), owner.tenantId(), target.scope().name(), target.scopeRefId(),
                AgentMetadataPersistenceSupport.requireText(policyCode, "policyCode"), offset,
                AgentMetadataPersistenceSupport.capLimit(limit)).stream().map(converter::toPolicy).toList();
    }

    @Override
    public long countExactHistory(MetadataOwner owner, AgentPolicyTarget target, String policyCode) {
        AgentMetadataPersistenceSupport.requireScope(owner);
        Objects.requireNonNull(target, "target");
        return mapper.countExactHistory(owner.appId(), owner.tenantId(), target.scope().name(), target.scopeRefId(),
                AgentMetadataPersistenceSupport.requireText(policyCode, "policyCode"));
    }

    @Override
    public Optional<AgentPolicy> findExactHistory(MetadataOwner owner, AgentPolicyTarget target, String policyCode, Long id) {
        AgentMetadataPersistenceSupport.requireScope(owner);
        Objects.requireNonNull(target, "target");
        return Optional.ofNullable(mapper.selectExactHistoryById(owner.appId(), owner.tenantId(), target.scope().name(),
                target.scopeRefId(), AgentMetadataPersistenceSupport.requireText(policyCode, "policyCode"),
                AgentMetadataPersistenceSupport.requirePositive(id, "id"))).map(converter::toPolicy);
    }

    private AgentPolicyEntity read(AgentMetadataLookup scope, Supplier<AgentPolicyEntity> direct, Supplier<AgentPolicyEntity> descriptor) {
        return cache == null ? direct.get() : cache.read(AgentNativeMetadataDefinitions.POLICY, AgentNativeMetadataDefinitions.scope(scope),
                direct, descriptor, mapper::selectExactContent);
    }

    private List<AgentPolicyEntity> readAll(AgentMetadataLookup scope, Supplier<List<AgentPolicyEntity>> direct, Supplier<List<AgentPolicyEntity>> descriptor) {
        return cache == null ? direct.get() : cache.readAll(AgentNativeMetadataDefinitions.POLICY, AgentNativeMetadataDefinitions.scope(scope),
                direct, descriptor, mapper::selectExactContent);
    }

    private void lockReference(AgentPolicy policy) {
        if (policy.target().scopeRefId() == null) return;
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("AGENT_POLICY_TRANSACTION_REQUIRED");
        }
        var owner = policy.scope();
        var id = policy.target().scopeRefId();
        boolean valid = switch (policy.target().scope()) {
            case AGENT_RELEASE -> mapper.lockRelease(owner.appId(), owner.tenantId(), id);
            case CAPABILITY -> mapper.lockCapability(owner.appId(), owner.tenantId(), id);
            case APP, TENANT -> throw new IllegalArgumentException("Unexpected policy target");
        };
        if (!valid) {
            throw new io.saasforge.error.ApplicationException(io.saasforge.error.ErrorType.CONFLICT,
                    "AGENT_POLICY_TARGET_UNAVAILABLE", "Agent policy target is not available");
        }
    }

    @Override
    public void insert(AgentPolicy policy) {
        if (Objects.requireNonNull(policy, "policy must not be null").status() != AgentPolicyStatus.ACTIVE) {
            throw new IllegalArgumentException("A new policy must be active");
        }
        lockReference(policy);
        mapper.insert(converter.toPolicyEntity(policy));
    }

    @Override
    public Optional<AgentPolicy> findVisibleById(AgentMetadataLookup scope, Long id) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(scope);
        return Optional.ofNullable(read(requiredScope, () -> mapper.selectVisibleById(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requirePositive(id, "id")
                ), () -> mapper.selectVisibleByIdDescriptor(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requirePositive(id, "id")
                )))
                .map(converter::toPolicy);
    }

    @Override
    public Optional<AgentPolicy> findVisibleActiveByTarget(
            AgentMetadataLookup accessScope,
            AgentPolicyScope policyScope,
            Long scopeRefId,
            String policyCode
    ) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(accessScope);
        AgentPolicyScope requiredPolicyScope = Objects.requireNonNull(policyScope, "policyScope must not be null");
        if (requiredPolicyScope == AgentPolicyScope.APP || requiredPolicyScope == AgentPolicyScope.TENANT) {
            if (scopeRefId != null) {
                throw new IllegalArgumentException("scopeRefId must be null for " + requiredPolicyScope);
            }
        } else {
            AgentMetadataPersistenceSupport.requirePositive(scopeRefId, "scopeRefId");
        }
        return Optional.ofNullable(read(requiredScope, () -> mapper.selectVisibleActiveByTarget(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        requiredPolicyScope.name(),
                        scopeRefId,
                        AgentMetadataPersistenceSupport.requireText(policyCode, "policyCode")
                ), () -> mapper.selectVisibleActiveByTargetDescriptor(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        requiredPolicyScope.name(),
                        scopeRefId,
                        AgentMetadataPersistenceSupport.requireText(policyCode, "policyCode")
                )))
                .map(converter::toPolicy);
    }

    @Override
    public List<AgentPolicy> listVisible(
            AgentMetadataLookup accessScope,
            Set<AgentPolicyScope> scopeFilters,
            long afterIdExclusive,
            int limit
    ) {
        AgentMetadataLookup requiredScope = AgentMetadataPersistenceSupport.requireLookup(accessScope);
        Set<String> filterNames = scopeFilters == null ? Set.of() : scopeFilters.stream()
                .map(scope -> Objects.requireNonNull(scope, "scopeFilters must not contain null").name())
                .collect(Collectors.toUnmodifiableSet());
        return readAll(requiredScope, () -> mapper.selectVisiblePage(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        filterNames,
                        AgentMetadataPersistenceSupport.requireNonNegative(afterIdExclusive, "afterIdExclusive"),
                        AgentMetadataPersistenceSupport.capLimit(limit)
                ), () -> mapper.selectVisiblePageDescriptor(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        filterNames,
                        AgentMetadataPersistenceSupport.requireNonNegative(afterIdExclusive, "afterIdExclusive"),
                        AgentMetadataPersistenceSupport.capLimit(limit)
                ))
                .stream()
                .map(converter::toPolicy)
                .toList();
    }

    @Override
    public boolean updateStatusIfVersionMatches(AgentPolicy next, long expectedVersionNo) {
        if (Objects.requireNonNull(next, "next must not be null").status() != AgentPolicyStatus.RETIRED) return false;
        AgentPolicyEntity entity = converter.toPolicyEntity(next);
        return mapper.updateStatusIfVersionMatches(
                entity,
                AgentMetadataPersistenceSupport.requireNonNegative(expectedVersionNo, "expectedVersionNo")
        ) == 1;
    }
}
