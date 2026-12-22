package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentDefinitionStatus;
import io.saasforge.agent.core.definition.AgentReleaseNumberAllocation;
import io.saasforge.metadata.MetadataOwner;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface AgentDefinitionRepository {

    void insert(AgentDefinition definition);

    Optional<AgentDefinition> findVisibleById(AgentMetadataLookup scope, Long id);

    Optional<AgentDefinition> findExactById(MetadataOwner owner, Long id);

    /** Resolves an explicit App-owned identity for subsequent native owner authorization; grants no access itself. */
    Optional<AgentDefinition> findOwnedById(Long appId, Long id);

    Optional<AgentDefinition> findExactByCode(MetadataOwner owner, String code);

    Optional<AgentDefinition> findVisibleByCode(AgentMetadataLookup scope, String code);

    List<AgentDefinition> listVisible(AgentMetadataLookup accessScope, long afterIdExclusive, int limit);

    Optional<AgentReleaseNumberAllocation> advanceReleaseSequence(
            MetadataOwner rowScope,
            Long definitionId,
            long expectedVersionNo,
            int expectedLastReleaseNo,
            Instant now);

    boolean updateIfVersionMatches(AgentDefinition next, long expectedVersionNo);
}
