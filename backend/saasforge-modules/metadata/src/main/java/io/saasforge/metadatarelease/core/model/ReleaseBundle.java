package io.saasforge.metadatarelease.core.model;

import java.util.Comparator;
import java.util.List;

public record ReleaseBundle(
        int schemaVersion,
        String originBundleKey,
        List<ArtifactRef> roots,
        List<PortableArtifact> artifacts,
        String bundleDigest
) {
    public ReleaseBundle {
        if (schemaVersion <= 0) {
            throw new IllegalArgumentException("schemaVersion must be positive");
        }
        originBundleKey = ReleaseModelRules.required(originBundleKey, "originBundleKey");
        roots = ReleaseModelRules.immutableList(roots, "roots").stream()
                .sorted(ArtifactRef.IDENTITY_COMPARATOR)
                .distinct()
                .toList();
        if (roots.isEmpty()) {
            throw new IllegalArgumentException("roots must not be empty");
        }
        artifacts = ReleaseModelRules.immutableList(artifacts, "artifacts").stream()
                .sorted(Comparator.comparing(PortableArtifact::ref, ArtifactRef.IDENTITY_COMPARATOR))
                .toList();
        bundleDigest = ReleaseModelRules.digest(bundleDigest, "bundleDigest");
    }
}
