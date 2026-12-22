package io.saasforge.bi.application.dataset;

import java.util.List;
import java.util.Objects;

public record PublishedBiCatalogPage<T>(List<T> items, long total, int offset, int limit) {
    public PublishedBiCatalogPage {
        items = List.copyOf(Objects.requireNonNull(items, "items"));
        if (total < 0 || offset < 0 || limit < 1 || items.size() > limit) {
            throw new IllegalArgumentException("invalid catalog page");
        }
    }
}
