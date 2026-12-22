package io.saasforge.ai.application;

import java.util.List;

public record AiModelCatalogPage<T>(List<T> items, long total, int pageNo, int pageSize) {
    public AiModelCatalogPage {
        items = List.copyOf(items);
        if (total < 0 || pageNo < 1 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("invalid model catalog page");
        }
    }
}
