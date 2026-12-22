package io.saasforge.metadatarelease.core.publication;

import io.saasforge.metadatachange.core.MetadataIdentity;
import java.util.Objects;

/** Technical pointers into immutable stored metadata history; contains no duplicate content or audit actor. */
public record MetadataPublicationHead(Long id, MetadataIdentity identity, Long draftRevisionId,
        Long publishedRevisionId, long versionNo) {
    public MetadataPublicationHead {
        Objects.requireNonNull(identity, "identity");
        if (id == null || id <= 0 || versionNo <= 0
                || (draftRevisionId != null && draftRevisionId <= 0)
                || (publishedRevisionId != null && publishedRevisionId <= 0)) {
            throw new IllegalArgumentException("Positive publication head, version and stored revision IDs required");
        }
    }

    public Long latestRevisionId() {
        return draftRevisionId != null ? draftRevisionId : publishedRevisionId;
    }

    /** An empty selection after installation restoration retains the real head and immutable action history. */
    public boolean empty() {
        return draftRevisionId == null && publishedRevisionId == null;
    }
}
