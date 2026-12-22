package io.saasforge.metadatachange.core;

import java.util.List;
import java.util.Objects;

/** Trusted exact owner and content revision. A projection can use a raw native fingerprint before its canonical digest exists. */
public record MetadataContentReference(MetadataIdentity identity, Long versionId, String contentRevision,
        int schemaVersion, String contentDigest, String dependencyDigest) {
    public MetadataContentReference {
        Objects.requireNonNull(identity, "identity");
        if (versionId == null || versionId <= 0 || contentRevision == null || contentRevision.isBlank()
                || contentRevision.length() > 256 || schemaVersion < 1
                || contentDigest != null && !contentDigest.matches("[a-f0-9]{64}")
                || dependencyDigest != null && !dependencyDigest.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("Invalid exact metadata content reference");
        }
    }

    public String cacheKey() {
        StringBuilder key = new StringBuilder();
        for (String part : List.of(identity.scope().name(), Objects.toString(identity.appId(), ""),
                Objects.toString(identity.tenantId(), ""), identity.resourceType(), identity.resourceKey(), versionId.toString(), contentRevision,
                Integer.toString(schemaVersion), Objects.toString(contentDigest, ""), Objects.toString(dependencyDigest, ""))) {
            key.append(part.length()).append(':').append(part);
        }
        return key.toString();
    }

    public void requireMatches(MetadataSnapshot content) {
        if (content == null || content.schemaVersion() != schemaVersion
                || contentDigest != null && !contentDigest.equals(content.digest())
                || !content.digest().equals(MetadataSnapshotCodec.digest(content.schemaVersion(), content.canonicalJson()))) {
            throw new IllegalStateException("METADATA_CONTENT_REVISION_MISMATCH");
        }
    }
}
