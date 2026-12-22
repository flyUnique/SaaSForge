package io.saasforge.agent.core.skill;

import io.saasforge.metadata.MetadataScope;

/** A visible skill release summary without the instruction body or dependency graph. */
public record AgentSkillCatalogEntry(
        Long definitionId, Long releaseId, String skillCode, String skillName, int releaseNo,
        String contentHash, MetadataScope metadataScope, boolean available
) {
}
