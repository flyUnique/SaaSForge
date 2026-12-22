package io.saasforge.app.metadatarelease.adapter;


import io.saasforge.agent.core.capability.AgentCapabilityContentHasher;
import io.saasforge.agent.core.capability.AgentCapabilitySpecification;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillReleaseSnapshot;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import java.util.Objects;

/** Only actual active owning-module rows may replace portable dependency identities. */
final class AgentPortableReferences {
    private AgentPortableReferences() { }
    static void requireType(ArtifactRef reference, String type) {
        if (reference == null || !reference.key().resourceType().equals(type) || reference.key().metadataScope().equals("GLOBAL")) throw invalid();
    }
    static void requireScope(NativeMetadataOwner owner, MetadataOwner actual) {
        if (owner == null || actual == null || !Objects.equals(owner.appId(), actual.appId())
                || actual.tenantId() != null && !Objects.equals(owner.tenantId(), actual.tenantId())) throw invalid();
    }
    static AgentCapabilityVersion capability(NativeMetadataOwner owner, ArtifactRef reference, AgentCapabilityVersion actual) {
        requireType(reference, "AGENT_CAPABILITY"); Objects.requireNonNull(actual); requireScope(owner, actual.scope());
        if (actual.status() != AgentCapabilityVersionStatus.ACTIVE || !actual.ref().capabilityCode().equals(reference.key().resourceCode())
                || !actual.contentHash().equals(AgentCapabilityContentHasher.sha256Hex(AgentCapabilitySpecification.from(actual)))) throw invalid();
        return actual;
    }
    static AgentSkillReleaseSnapshot skill(NativeMetadataOwner owner, ArtifactRef reference, AgentSkillReleaseSnapshot actual) {
        requireType(reference, "AGENT_SKILL_RELEASE"); Objects.requireNonNull(actual); requireScope(owner, actual.scope());
        if (actual.status() != AgentSkillReleaseStatus.ACTIVE) throw invalid(); return actual;
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("AGENT_PORTABLE_REFERENCE_INVALID"); }
}
