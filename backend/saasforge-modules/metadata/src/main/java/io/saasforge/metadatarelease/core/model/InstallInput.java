package io.saasforge.metadatarelease.core.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** The complete immutable subject of owned preparation, including exact dependencies and files. */
public record InstallInput(InstallationMaterial material, Optional<PreparedArtifact> previous) {
    public InstallInput {
        Objects.requireNonNull(material,"material");
        previous = Objects.requireNonNull(previous,"previous");
        if (previous.isPresent() && !previous.get().material().equals(material))
            throw new IllegalArgumentException("RELEASE_PREPARATION_SUBJECT_CHANGED");
    }

    public MetadataValidationInput nativeValidationInput() {
        Map<ArtifactRef,InstalledArtifact> dependencies = new LinkedHashMap<>();
        material.dependencies().forEach((source,reference) -> dependencies.put(source,new InstalledArtifact(reference)));
        return new MetadataValidationInput(material.artifact(),dependencies,material.bindings());
    }
}
