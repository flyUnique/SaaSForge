package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.metadata.MetadataOwner;

import java.util.List;
import java.util.Optional;

public interface AgentCapabilityRepository {
    boolean hasActiveReferences(MetadataOwner owner, Long versionId);
    List<AgentActiveVersionReference> activeVersionReferences(MetadataOwner owner, Long versionId);
    io.saasforge.metadata.installation.NativePublicationHistory findPublicationHistory(MetadataOwner owner, Long parentId);
    void lockExactHistory(MetadataOwner owner, Long parentId);
    java.util.List<AgentCapabilityVersion> pageExactHistory(MetadataOwner owner, Long parentId, int offset, int limit);
    long countExactHistory(MetadataOwner owner, Long parentId);
    Optional<AgentCapabilityVersion> findExactHistory(MetadataOwner owner, Long parentId, Long id);


    void insert(AgentCapability capability);

    Optional<AgentCapability> findExactById(MetadataOwner owner, Long id);

    Optional<AgentCapability> findExactByCode(MetadataOwner owner, String code);

    Optional<AgentCapability> findVisibleByCode(AgentMetadataLookup scope, String code);

    boolean updateIfVersionMatches(AgentCapability capability, long expectedVersionNo);

    void insertVersion(AgentCapabilityVersion version);

    Optional<AgentCapabilityVersion> findVisibleVersionById(AgentMetadataLookup scope, Long id);

    Optional<AgentCapabilityVersion> findVisibleVersionByRef(AgentMetadataLookup scope, AgentCapabilityRef ref);

    List<AgentCapabilityVersion> findVisibleVersionsByIds(AgentMetadataLookup accessScope, List<Long> capabilityVersionIds);

    List<AgentCapabilityVersion> listVisiblePublishedVersions(AgentMetadataLookup accessScope, long afterIdExclusive, int limit);

    boolean updateVersionStatusIfVersionMatches(AgentCapabilityVersion next, long expectedVersionNo);
}
