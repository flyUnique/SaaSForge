package io.saasforge.reporting.application.port;

import java.util.List;
import java.util.Objects;

public record ReportCatalogPage<T>(List<T> items, long total, int offset, int limit) {
    public ReportCatalogPage {
        items = List.copyOf(Objects.requireNonNull(items, "items"));
        if (total < 0 || offset < 0 || limit < 1 || items.size() > limit) {
            throw new IllegalArgumentException("invalid catalog page");
        }
    }
}
