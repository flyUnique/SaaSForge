package io.saasforge.metadatarelease.core.model;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;

import java.util.Objects;

/** A verified native identity. Technical material IDs and source IDs never stand in for a native version. */
public record NativeCandidateRef(
        @JsonSerialize(using = ToStringSerializer.class) Long materialId,
        @JsonSerialize(using = ToStringSerializer.class) Long installationId,
        long planRevision,
        ArtifactRef source,
        NativeMetadataOwner owner,
        String materialDigest,
        @JsonSerialize(using = ToStringSerializer.class) Long resourceId,
        @JsonSerialize(using = ToStringSerializer.class) Long versionId,
        NativeMetadataRevision revision,
        String contentDigest
) {
    public NativeCandidateRef {
        materialId = ReleaseModelRules.positive(materialId,"materialId");
        installationId = ReleaseModelRules.positive(installationId,"installationId");
        resourceId = ReleaseModelRules.positive(resourceId,"resourceId");
        versionId = ReleaseModelRules.positive(versionId,"versionId");
        if (planRevision <= 0) throw new IllegalArgumentException("RELEASE_NATIVE_CANDIDATE_REVISION_INVALID");
        Objects.requireNonNull(revision,"revision");
        Objects.requireNonNull(source,"source");
        Objects.requireNonNull(owner,"owner");
        materialDigest = ReleaseModelRules.digest(materialDigest,"materialDigest");
        contentDigest = ReleaseModelRules.digest(contentDigest,"contentDigest");
        if (materialId.equals(resourceId) || materialId.equals(versionId))
            throw new IllegalArgumentException("RELEASE_NATIVE_CANDIDATE_MATERIAL_MISMATCH");
    }

    public boolean belongsTo(InstallationMaterial material) {
        return materialId.equals(material.id()) && installationId.equals(material.installationId())
                && planRevision == material.planRevision() && source.equals(material.artifact().ref())
                && owner.equals(material.owner()) && materialDigest.equals(material.materialDigest());
    }
}
