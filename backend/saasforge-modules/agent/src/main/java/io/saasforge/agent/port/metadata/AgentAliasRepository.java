package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.metadata.MetadataOwner;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface AgentAliasRepository {

    void insert(AgentAlias alias);

    /** Fence alias resolution and its pinned dependencies in the new-thread transaction. */
    boolean lockActiveRoute(MetadataOwner consumer, AgentAlias alias);

    Optional<AgentAlias> findVisibleById(AgentMetadataLookup scope, Long id);

    Optional<AgentAlias> findVisibleByCode(AgentMetadataLookup scope, Long definitionId, String code);

    List<AgentAlias> listVisibleByDefinition(
            AgentMetadataLookup accessScope,
            Long definitionId,
            long afterIdExclusive,
            int limit);

    boolean compareAndSetRelease(
            MetadataOwner rowScope,
            Long aliasId,
            long expectedVersionNo,
            Long releaseId,
            Long updatedBy,
            Instant now
    );
}
