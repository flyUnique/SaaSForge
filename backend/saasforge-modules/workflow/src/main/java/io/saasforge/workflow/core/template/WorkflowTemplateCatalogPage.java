package io.saasforge.workflow.core.template;

import java.util.List;
import java.util.Objects;

public record WorkflowTemplateCatalogPage(
        List<WorkflowTemplateCatalogItem> items,
        long total,
        int pageNo,
        int pageSize
) {

    public WorkflowTemplateCatalogPage {
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
    }
}
