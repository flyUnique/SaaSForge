package io.saasforge.agent.port.metadata;


import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot;
import io.saasforge.metadata.MetadataOwner;

import java.util.List;
import java.util.Optional;

public interface AgentMcpConnectionRepository {

    void insert(AgentMcpConnection connection);

    Optional<AgentMcpConnection> findById(MetadataOwner scope, Long connectionId);

    Optional<AgentMcpConnection> findByCode(MetadataOwner scope, String code);

    List<AgentMcpConnection> list(MetadataOwner scope, long afterIdExclusive, int limit);

    boolean updateIfVersionMatches(AgentMcpConnection connection, long expectedVersionNo);

    int nextDiscoverySnapshotNo(MetadataOwner scope, Long connectionId);

    Optional<AgentMcpConnection> lockById(MetadataOwner scope, Long connectionId);

    Optional<AgentMcpDiscoverySnapshot> findLatestDiscovery(MetadataOwner scope, Long connectionId);

    Optional<AgentMcpDiscoverySnapshot> findDiscoveryById(MetadataOwner scope, Long connectionId, Long snapshotId);

    void insertDiscoverySnapshot(AgentMcpDiscoverySnapshot snapshot);
}
