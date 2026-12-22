package io.saasforge.metadatachange.core;

import java.util.Objects;

/** Selected content and editing head are read inside one application transaction. */
public record MetadataRevisionDetail(MetadataRevision revision, Long currentRevisionId) {
    public MetadataRevisionDetail {
        Objects.requireNonNull(revision, "revision");
        if (currentRevisionId == null || currentRevisionId <= 0) {
            throw new IllegalArgumentException("Positive metadata history head required");
        }
    }
}
