package io.saasforge.agent.core.skill;


import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.PrincipalType;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Complete immutable native skill content and lifecycle facts. */
public record AgentSkillReleaseSnapshot(Long id, MetadataOwner scope, Long definitionId, int releaseNo,
        AgentSkillReleaseStatus status, AgentSkillContent content, List<AgentSkillDependency> skillDependencies,
        List<AgentSkillCapabilityDependency> capabilityDependencies, String idempotencyKey, String requestHash,
        String contentHash, PrincipalType createdByType, Long createdById, Instant createdAt,
        PrincipalType publishedByType, Long publishedById, Instant publishedAt,
        PrincipalType retiredByType, Long retiredById, Instant retiredAt, long versionNo) {
    public AgentSkillReleaseSnapshot {
        skillDependencies = List.copyOf(skillDependencies); capabilityDependencies = List.copyOf(capabilityDependencies);
        Objects.requireNonNull(content);
        if (!contentHash.equals(AgentSkillContentHasher.sha256Hex(content, skillDependencies, capabilityDependencies)))
            throw new IllegalArgumentException("AGENT_SKILL_CONTENT_HASH_MISMATCH");
    }
    public static AgentSkillReleaseSnapshot from(AgentSkillRelease release) {
        return new AgentSkillReleaseSnapshot(release.id(), release.scope(), release.definitionId(), release.releaseNo(), release.status(),
                release.content(), release.skillDependencies(), release.capabilityDependencies(), release.idempotencyKey(), release.requestHash(),
                release.contentHash(), release.createdByType(), release.createdById(), release.createdAt(), release.publishedByType(),
                release.publishedById(), release.publishedAt(), release.retiredByType(), release.retiredById(), release.retiredAt(), release.versionNo());
    }
}
