package io.saasforge.metadatachange.core;

import java.util.List;

/** The unified reader adds the editing head from the same transaction as this page. */
public record MetadataRevisionPage(List<MetadataRevision> items, long total, Long currentRevisionId) {
    /** Native providers and repositories return raw pages; the application reader resolves the head. */
    public MetadataRevisionPage(List<MetadataRevision> items, long total) {
        this(items, total, null);
    }

    public MetadataRevisionPage {
        items = List.copyOf(items);
        if (total < 0 || currentRevisionId != null && currentRevisionId <= 0) {
            throw new IllegalArgumentException("Invalid metadata page facts");
        }
    }
}
