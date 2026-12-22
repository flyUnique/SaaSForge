package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ArtifactBindingKeysTest {
    @Test void localSlotsAreIndependentAcrossArtifactsVersionsOwnersAndOrigins() {
        var app = new ArtifactKey("AGENT_CAPABILITY", "APP", "source", null, "tool-a");
        var tenant = new ArtifactKey("AGENT_CAPABILITY", "TENANT", "source", "tenant-a", "tool-a");
        String first = ArtifactBindingKeys.logicalKey(app, "origin", "1", "agent.capability.executor");
        assertThat(first).isEqualTo(ArtifactBindingKeys.logicalKey(app, "origin", "1", "agent.capability.executor"));
        assertThat(first).isNotEqualTo(ArtifactBindingKeys.logicalKey(app, "origin", "2", "agent.capability.executor"));
        assertThat(first).isNotEqualTo(ArtifactBindingKeys.logicalKey(tenant, "origin", "1", "agent.capability.executor"));
        assertThat(first).isNotEqualTo(ArtifactBindingKeys.logicalKey(app, "other-origin", "1", "agent.capability.executor"));
        assertThat(first).isNotEqualTo(ArtifactBindingKeys.logicalKey(new ArtifactKey("AGENT_CAPABILITY", "APP", "source", null, "tool-b"), "origin", "1", "agent.capability.executor"));
    }
    @Test void tenantOwnerSelectionStaysExplicitlySharedWhileExecutableSlotsAreQualified() {
        var key = new ArtifactKey("AGENT_SKILL_RELEASE", "TENANT", "source", "tenant-a", "skill-a");
        var tenant = InstallationOwnerResolver.tenantRequirement(key);
        var local = new EnvironmentRequirement("agent.skill.mcp.0", "MCP_PROMPT", "{}", "a".repeat(64));
        var selected = ArtifactBindingKeys.qualifyRequirements(key, "origin", "1", List.of(local, tenant));
        assertThat(selected.get(1)).isEqualTo(tenant);
        assertThat(selected.getFirst().logicalKey()).isEqualTo(ArtifactBindingKeys.logicalKey(key, "origin", "1", local.logicalKey()));
        assertThat(selected.getFirst().contractJson()).isEqualTo(local.contractJson());
    }
    @Test void localValuesUsePersistedEvidenceForTheExactPortableIdentity() {
        var key = new ArtifactKey("AGENT_RELEASE", "APP", "source", null, "agent-a");
        var requirements = ArtifactBindingKeys.qualifyRequirements(key, "origin", "1", List.of(
                new EnvironmentRequirement("agent.release.model", "MODEL_PROFILE", "{}", "a".repeat(64))));
        var json = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var digest = json.artifactDigest(key, "origin", "1", 1, "{}", List.of(), requirements, List.of(), List.of());
        var artifact = new io.saasforge.metadatarelease.core.model.PortableArtifact(
                new io.saasforge.metadatarelease.core.model.ArtifactRef(key, "origin", "1", digest), 1, "{}", List.of(), requirements, List.of(), List.of());
        var target = new io.saasforge.metadatarelease.core.model.BindingValue.CodeReference(
                io.saasforge.metadatarelease.core.model.BindingValue.Kind.MODEL_PROFILE,
                new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.GLOBAL, null, null), "target-profile", "b".repeat(64));
        var qualified = requirements.getFirst().logicalKey();
        var evidence = new io.saasforge.metadatarelease.core.model.BindingSnapshot(12L, 1, qualified,
                new io.saasforge.metadatarelease.core.model.ResolvedBinding(target, "c".repeat(64), "d".repeat(64)), "e".repeat(64));
        assertThat(ArtifactBindingKeys.values(artifact, java.util.Map.of(qualified, evidence), java.util.Set.of("agent.release.model")))
                .containsEntry("agent.release.model", target);
        assertThatThrownBy(() -> ArtifactBindingKeys.values(artifact, java.util.Map.of("agent.release.model", evidence), java.util.Set.of("agent.release.model")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ArtifactBindingKeys.values(artifact, java.util.Map.of(qualified, evidence), java.util.Set.of("agent.release.knowledge")))
                .isInstanceOf(IllegalArgumentException.class);
    }

}
