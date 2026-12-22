package io.saasforge.agent.core.definition;


import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.PrincipalType;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Complete native release facts, including lifecycle, immutable content and dependency identities. */
public record AgentReleaseSnapshot(
        Long id, MetadataOwner scope, Long definitionId, int releaseNo, AgentReleaseStatus status,
        AgentReleaseContent content, List<AgentReleaseCapabilityBinding> capabilityBindings,
        List<AgentReleaseSkillBinding> skillBindings, String idempotencyKey, String requestHash,
        String contentHash, Long createdBy, Instant createdAt, Long publishedBy, Instant publishedAt,
        Long retiredBy, Instant retiredAt, PrincipalType abandonedByType, Long abandonedById,
        Instant abandonedAt, String abandonmentReference, long versionNo) {
    public AgentReleaseSnapshot {
        capabilityBindings = List.copyOf(capabilityBindings);
        skillBindings = List.copyOf(skillBindings);
        Objects.requireNonNull(content);
        if (!AgentReleaseContentHasher.sha256Hex(content, capabilityBindings, skillBindings).equals(contentHash)) {
            throw new IllegalArgumentException("AGENT_RELEASE_CONTENT_HASH_MISMATCH");
        }
    }

    public static AgentReleaseSnapshot from(AgentRelease release) {
        Objects.requireNonNull(release);
        return new AgentReleaseSnapshot(release.id(), release.scope(), release.definitionId(), release.releaseNo(),
                release.status(), release.content(), release.capabilityBindings(), release.skillBindings(),
                release.idempotencyKey(), release.requestHash(), release.contentHash(), release.createdBy(),
                release.createdAt(), release.publishedBy(), release.publishedAt(), release.retiredBy(),
                release.retiredAt(), release.abandonedByType(), release.abandonedById(), release.abandonedAt(),
                release.abandonmentReference(), release.versionNo());
    }
}
