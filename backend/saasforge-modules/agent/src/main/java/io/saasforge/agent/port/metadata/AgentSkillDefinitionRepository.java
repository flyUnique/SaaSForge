package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillCatalogEntry;
import io.saasforge.agent.core.skill.AgentSkillDefinition;
import io.saasforge.agent.core.skill.AgentSkillReleaseNumberAllocation;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface AgentSkillDefinitionRepository {

    void insert(AgentSkillDefinition definition);

    Optional<AgentSkillDefinition> findVisibleById(AgentMetadataLookup scope, Long definitionId);

    Optional<AgentSkillDefinition> findExactByCode(MetadataOwner owner, String code);

    Optional<AgentSkillDefinition> findVisibleByCode(AgentMetadataLookup scope, String code);

    List<AgentSkillDefinition> listVisible(AgentMetadataLookup accessScope, long afterIdExclusive, int limit);

    /** Browse latest active versions, or look up an explicit set of already bound releases. */
    List<AgentSkillCatalogEntry> catalog(AgentMetadataLookup accessScope, long afterIdExclusive, int limit,
            String keyword, List<Long> releaseIds);

    Optional<AgentSkillReleaseNumberAllocation> advanceReleaseSequence(
            MetadataOwner scope,
            Long definitionId,
            long expectedVersionNo,
            int expectedLastReleaseNo,
            Instant now
    );

    boolean updateIfVersionMatches(AgentSkillDefinition definition, long expectedVersionNo);
}
