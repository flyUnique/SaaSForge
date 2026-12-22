package io.saasforge.metadatarelease.core.model;

import java.util.List;
import java.util.Objects;

public record PortableArtifact(
        ArtifactRef ref,
        int schemaVersion,
        String payloadJson,
        List<ArtifactRef> dependencies,
        List<EnvironmentRequirement> environmentRequirements,
        List<CapabilityRequirement> capabilities,
        List<PortableAttachment> attachments
) {
    public PortableArtifact {
        Objects.requireNonNull(ref, "ref must not be null");
        if (schemaVersion <= 0) {
            throw new IllegalArgumentException("schemaVersion must be positive");
        }
        payloadJson = ReleaseModelRules.required(payloadJson, "payloadJson");
        dependencies = PortableArtifactCollections.dependencies(dependencies);
        environmentRequirements = PortableArtifactCollections.requirements(environmentRequirements);
        capabilities = PortableArtifactCollections.capabilities(capabilities);
        attachments = PortableArtifactCollections.attachments(attachments);
    }
}
