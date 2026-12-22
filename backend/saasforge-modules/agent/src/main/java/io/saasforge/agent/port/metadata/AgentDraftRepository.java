package io.saasforge.agent.port.metadata;


import io.saasforge.agent.core.definition.AgentDraft;
import io.saasforge.metadata.MetadataOwner;

import java.util.Optional;
import java.time.Instant;

public interface AgentDraftRepository {

    record SafeSummary(
            Long draftId,
            Long definitionId,
            Long baseReleaseId,
            String safeSummary,
            Long materializedReleaseId,
            Long materializedDraftVersionNo,
            String materializedContentHash,
            long versionNo,
            Instant updatedAt
    ) {
    }

    Optional<AgentDraft> find(MetadataOwner scope, Long definitionId);

    default Optional<SafeSummary> findSafeSummary(MetadataOwner scope, Long definitionId) {
        return find(scope, definitionId).map(draft -> new SafeSummary(
                draft.id(), draft.definitionId(), draft.baseReleaseId(), "{}",
                draft.materializedReleaseId(), draft.materializedDraftVersionNo(),
                draft.materializedContentHash(), draft.versionNo(), draft.updatedAt()
        ));
    }

    /** Revision of the empty slot. Zero only when the definition has never lost a draft. */
    long emptyVersion(MetadataOwner scope, Long definitionId);

    void insert(AgentDraft draft);

    boolean updateIfVersionMatches(AgentDraft draft, long expectedVersionNo);

    AgentDraft lock(MetadataOwner scope, Long definitionId);

    boolean existsByMaterializedReleaseId(MetadataOwner scope, Long releaseId);
}
