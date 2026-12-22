package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataTypeRegistryTest {
    @Test
    void admitsRegisteredWorkflowAndRejectsUndeclaredGlobalOwnership() {
        MetadataTypeRegistry registry = new MetadataTypeRegistry(List.of(descriptor()));

        assertThat(registry.require(new ArtifactKey("WORKFLOW_TEMPLATE", "APP", "app-a", null, "approval")))
                .isEqualTo(descriptor());
        assertThatThrownBy(() -> registry.require(
                new ArtifactKey("WORKFLOW_TEMPLATE", "GLOBAL", null, null, "approval")))
                .hasMessage("RELEASE_TYPE_SCOPE_UNSUPPORTED");
    }

    @Test
    void doesNotAcceptAnArtifactMerelyBecauseItsTypeIsSyntacticallyValid() {
        assertThatThrownBy(() -> new MetadataTypeRegistry(List.of()).require(
                new ArtifactKey("WORKFLOW_TEMPLATE", "APP", "app-a", null, "approval")))
                .hasMessage("UNSUPPORTED_DEPENDENCY_TYPE");
    }

    @Test
    void rejectsTwoContributorsClaimingTheSameType() {
        assertThatThrownBy(() -> new MetadataTypeRegistry(List.of(descriptor(), descriptor())))
                .hasMessage("DUPLICATE_METADATA_CONTRIBUTOR");
    }

    private MetadataTypeDescriptor descriptor() {
        return new MetadataTypeDescriptor("WORKFLOW_TEMPLATE", "WORKFLOW_TEMPLATE", Set.of("APP", "TENANT"),
                1, "1", MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE,
                MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
    }
}
