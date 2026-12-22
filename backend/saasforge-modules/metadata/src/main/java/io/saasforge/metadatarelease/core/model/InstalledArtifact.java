package io.saasforge.metadatarelease.core.model;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import java.util.Objects;

/** A target preparation reference. Portable materials have no native identifiers. */
public record InstalledArtifact(PreparedArtifact.Reference preparation) {
    private static final PortableArtifactJson JSON = new PortableArtifactJson();
    public InstalledArtifact {
        Objects.requireNonNull(preparation,"preparation");
        if (preparation.mode() == MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE && preparation.candidate() == null)
            throw new IllegalArgumentException("RELEASE_NATIVE_CANDIDATE_REQUIRED");
    }
    public ArtifactRef source() { return preparation.source(); }
    public Long localResourceId() { return preparation.candidate() == null ? null : preparation.candidate().resourceId(); }
    public Long localVersionId() { return preparation.candidate() == null ? null : preparation.candidate().versionId(); }
    public String installedDigest() { return JSON.digestValue(preparation); }
}
