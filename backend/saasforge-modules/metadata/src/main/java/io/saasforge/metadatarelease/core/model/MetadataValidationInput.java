package io.saasforge.metadatarelease.core.model;

import java.util.Map;
import java.util.Objects;

public record MetadataValidationInput(
        PortableArtifact artifact,
        Map<ArtifactRef, InstalledArtifact> dependencies,
        Map<String, BindingSnapshot> bindings
) {
    public MetadataValidationInput {
        Objects.requireNonNull(artifact, "artifact must not be null");
        dependencies = ReleaseModelRules.immutableMap(dependencies, "dependencies");
        dependencies.forEach((source, installed) -> {
            if (!source.equals(installed.source())) {
                throw new IllegalArgumentException("dependency source does not match installed artifact");
            }
        });
        bindings = ReleaseModelRules.immutableMap(bindings, "bindings");
        bindings.forEach((logicalKey, snapshot) -> {
            if (!logicalKey.equals(snapshot.logicalKey())) {
                throw new IllegalArgumentException("binding logical key does not match snapshot");
            }
        });
    }
}
