package io.saasforge.dataexchange.application.template;

import io.saasforge.dataexchange.domain.template.ExchangeTemplate;

import java.util.List;
import java.util.Objects;

public record ExchangeTemplatePage(
        List<ExchangeTemplate> items,
        long total,
        int pageNo,
        int pageSize
) {

    public ExchangeTemplatePage {
        items = List.copyOf(Objects.requireNonNull(items, "items"));
        if (total < 0) {
            throw new IllegalArgumentException("total cannot be negative");
        }
        if (pageNo <= 0 || pageSize <= 0) {
            throw new IllegalArgumentException("pageNo and pageSize must be positive");
        }
    }
}
