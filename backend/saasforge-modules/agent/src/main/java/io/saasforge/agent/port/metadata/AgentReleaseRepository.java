package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.metadata.MetadataOwner;

import java.util.List;
import java.util.Optional;
import java.time.Instant;

public interface AgentReleaseRepository {
    boolean hasActiveReferences(MetadataOwner owner, Long versionId);
    io.saasforge.metadata.installation.NativePublicationHistory findPublicationHistory(MetadataOwner owner, Long parentId);
    void lockExactHistory(MetadataOwner owner, Long parentId);
    java.util.List<AgentRelease> pageExactHistory(MetadataOwner owner, Long parentId, int offset, int limit);
    long countExactHistory(MetadataOwner owner, Long parentId);
    Optional<AgentRelease> findExactHistory(MetadataOwner owner, Long parentId, Long id);


    void insert(AgentRelease release);

    Optional<AgentRelease> findVisibleById(AgentMetadataLookup scope, Long id);

    Optional<AgentRelease> findByIdForUpdate(MetadataOwner scope, Long id);

    List<AgentStagedReleaseCandidate> listStagedBefore(
            Instant createdBefore,
            Instant afterCreatedAt,
            long afterReleaseIdExclusive,
            int limit
    );

    Optional<AgentRelease> findVisibleByDefinitionAndReleaseNo(AgentMetadataLookup scope, Long definitionId, int releaseNo);

    Optional<AgentRelease> findByDefinitionAndIdempotencyKey(MetadataOwner scope, Long definitionId, String idempotencyKey);

    List<AgentRelease> listVisibleByDefinition(
            AgentMetadataLookup accessScope,
            Long definitionId,
            Integer beforeReleaseNoExclusive,
            int limit);

    boolean updateStatusIfVersionMatches(AgentRelease next, long expectedVersionNo);
}
