package io.saasforge.metadatarelease.core.model;

import java.util.Comparator;
import java.util.List;

/** The immutable manifest and its digest share these collection identity rules. */
public final class PortableArtifactCollections {
    private PortableArtifactCollections() { }

    public static List<ArtifactRef> dependencies(List<ArtifactRef> values) {
        return ReleaseModelRules.immutableList(values, "dependencies").stream()
                .sorted(ArtifactRef.IDENTITY_COMPARATOR).distinct().toList();
    }

    public static List<EnvironmentRequirement> requirements(List<EnvironmentRequirement> values) {
        return ReleaseModelRules.immutableList(values, "environmentRequirements").stream()
                .sorted(Comparator.comparing(EnvironmentRequirement::logicalKey)
                        .thenComparing(EnvironmentRequirement::kind)
                        .thenComparing(EnvironmentRequirement::contractDigest)).distinct().toList();
    }

    public static List<CapabilityRequirement> capabilities(List<CapabilityRequirement> values) {
        return ReleaseModelRules.immutableList(values, "capabilities").stream()
                .sorted(Comparator.comparing(CapabilityRequirement::kind)
                        .thenComparing(CapabilityRequirement::code)
                        .thenComparing(CapabilityRequirement::contractVersion)
                        .thenComparing(CapabilityRequirement::contractDigest)).distinct().toList();
    }

    public static List<PortableAttachment> attachments(List<PortableAttachment> values) {
        var result = ReleaseModelRules.immutableList(values, "attachments").stream()
                .sorted(Comparator.comparing(PortableAttachment::logicalKey)).toList();
        if (result.stream().map(PortableAttachment::logicalKey).distinct().count() != result.size()) {
            throw new IllegalArgumentException("RELEASE_ATTACHMENT_LOGICAL_KEY_DUPLICATE");
        }
        return result;
    }
}
