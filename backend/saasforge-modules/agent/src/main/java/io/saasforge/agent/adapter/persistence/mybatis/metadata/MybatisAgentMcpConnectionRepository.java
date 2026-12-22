package io.saasforge.agent.adapter.persistence.mybatis.metadata;


import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisAgentMcpConnectionRepository implements AgentMcpConnectionRepository {

    private final AgentMcpConnectionMapper connectionMapper;
    private final AgentMcpDiscoverySnapshotMapper snapshotMapper;
    private final AgentMcpEntityConverter converter;

    public MybatisAgentMcpConnectionRepository(
            AgentMcpConnectionMapper connectionMapper,
            AgentMcpDiscoverySnapshotMapper snapshotMapper,
            AgentMcpEntityConverter converter
    ) {
        this.connectionMapper = Objects.requireNonNull(connectionMapper, "connectionMapper must not be null");
        this.snapshotMapper = Objects.requireNonNull(snapshotMapper, "snapshotMapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(AgentMcpConnection connection) {
        connectionMapper.insert(converter.toConnectionEntity(Objects.requireNonNull(
                connection,
                "connection must not be null"
        )));
    }

    @Override
    public Optional<AgentMcpConnection> findById(MetadataOwner scope, Long connectionId) {
        MetadataOwner requiredScope = requireTenantScope(scope);
        return Optional.ofNullable(connectionMapper.selectByIdScoped(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requirePositive(connectionId, "connectionId")
                ))
                .map(converter::toConnection);
    }

    @Override
    public Optional<AgentMcpConnection> findByCode(MetadataOwner scope, String code) {
        MetadataOwner requiredScope = requireTenantScope(scope);
        return Optional.ofNullable(connectionMapper.selectByCodeScoped(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requireText(code, "code")
                ))
                .map(converter::toConnection);
    }

    @Override
    public List<AgentMcpConnection> list(MetadataOwner scope, long afterIdExclusive, int limit) {
        MetadataOwner requiredScope = requireTenantScope(scope);
        return connectionMapper.selectPageScoped(
                        requiredScope.appId(),
                        requiredScope.tenantId(),
                        AgentMetadataPersistenceSupport.requireNonNegative(afterIdExclusive, "afterIdExclusive"),
                        AgentContracts.capCursorFetchLimit(limit)
                )
                .stream()
                .map(converter::toConnection)
                .toList();
    }

    @Override
    public boolean updateIfVersionMatches(AgentMcpConnection connection, long expectedVersionNo) {
        AgentMcpConnectionEntity entity = converter.toConnectionEntity(Objects.requireNonNull(
                connection,
                "connection must not be null"
        ));
        return connectionMapper.updateIfVersionMatches(
                entity,
                AgentMetadataPersistenceSupport.requireNonNegative(expectedVersionNo, "expectedVersionNo")
        ) == 1;
    }

    @Override
    public int nextDiscoverySnapshotNo(MetadataOwner scope, Long connectionId) {
        MetadataOwner requiredScope = requireTenantScope(scope);
        return snapshotMapper.selectNextSnapshotNo(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(connectionId, "connectionId")
        );
    }

    @Override
    public void insertDiscoverySnapshot(AgentMcpDiscoverySnapshot snapshot) {
        snapshotMapper.insert(converter.toDiscoverySnapshotEntity(Objects.requireNonNull(
                snapshot,
                "snapshot must not be null"
        )));
    }

    @Override
    public Optional<AgentMcpConnection> lockById(MetadataOwner scope, Long connectionId) {
        var checked = requireTenantScope(scope);
        return Optional.ofNullable(connectionMapper.lockByIdScoped(checked.appId(), checked.tenantId(), connectionId))
                .map(converter::toConnection);
    }

    @Override
    public Optional<AgentMcpDiscoverySnapshot> findLatestDiscovery(MetadataOwner scope, Long connectionId) {
        var checked = requireTenantScope(scope);
        return Optional.ofNullable(snapshotMapper.selectLatest(checked.appId(), checked.tenantId(), connectionId))
                .map(converter::toDiscoverySnapshot);
    }

    @Override
    public Optional<AgentMcpDiscoverySnapshot> findDiscoveryById(MetadataOwner scope, Long connectionId, Long snapshotId) {
        var checked = requireTenantScope(scope);
        return Optional.ofNullable(snapshotMapper.selectExact(checked.appId(), checked.tenantId(), connectionId, snapshotId))
                .map(converter::toDiscoverySnapshot);
    }

    private static MetadataOwner requireTenantScope(MetadataOwner scope) {
        MetadataOwner requiredScope = AgentMetadataPersistenceSupport.requireScope(scope);
        if (!(requiredScope.scope() == io.saasforge.metadata.MetadataScope.TENANT)) {
            throw new IllegalArgumentException("MCP connection repository requires tenant scope");
        }
        return requiredScope;
    }
}
