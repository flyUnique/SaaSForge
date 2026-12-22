package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillRelease;

import java.util.List;
import java.util.Optional;

public interface AgentSkillReleaseRepository {
    /** Locks the validated immutable closure in the same order as native publication. */
    void lockPublicationDependencies(MetadataOwner owner, List<Long> capabilityIds, List<Long> skillIds);

    /** Run admission has no publication transition, so it takes the shared skill locks explicitly. */
    void lockRunDependencies(MetadataOwner owner, Long agentReleaseId);
    boolean runDependenciesAvailable(MetadataOwner owner, Long agentReleaseId);
    boolean hasOtherBlockingReferences(MetadataOwner owner, Long versionId);
    boolean hasBlockingReferences(MetadataOwner owner, Long definitionId, Long versionId);
    List<AgentActiveVersionReference> activeVersionReferences(MetadataOwner owner, Long versionId);
    io.saasforge.metadata.installation.NativePublicationHistory findPublicationHistory(MetadataOwner owner, Long parentId);
    void lockExactHistory(MetadataOwner owner, Long parentId);
    java.util.List<AgentSkillRelease> pageExactHistory(MetadataOwner owner, Long parentId, int offset, int limit);
    long countExactHistory(MetadataOwner owner, Long parentId);
    Optional<AgentSkillRelease> findExactHistory(MetadataOwner owner, Long parentId, Long id);


    void insert(AgentSkillRelease release);

    Optional<AgentSkillRelease> findVisibleById(AgentMetadataLookup scope, Long releaseId);

    Optional<AgentSkillRelease> findVisibleByDefinitionAndReleaseNo(
            AgentMetadataLookup scope,
            Long definitionId,
            int releaseNo
    );

    Optional<AgentSkillRelease> findVisibleByDefinitionCodeAndReleaseNo(
            AgentMetadataLookup scope,
            String skillCode,
            int releaseNo
    );

    Optional<AgentSkillRelease> findByDefinitionAndIdempotencyKey(
            MetadataOwner scope,
            Long definitionId,
            String idempotencyKey
    );

    List<AgentSkillRelease> listVisibleByDefinition(
            AgentMetadataLookup scope,
            Long definitionId,
            Integer beforeReleaseNoExclusive,
            int limit
    );

    boolean updateStatusIfVersionMatches(AgentSkillRelease next, long expectedVersionNo);
}
