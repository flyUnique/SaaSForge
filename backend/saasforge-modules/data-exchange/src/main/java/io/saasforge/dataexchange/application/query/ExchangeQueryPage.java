package io.saasforge.dataexchange.application.query;

import io.saasforge.dataexchange.domain.query.ExchangeQuery;

import java.util.List;
import java.util.Objects;

public record ExchangeQueryPage(
        List<ExchangeQuery> items,
        long total,
        int pageNo,
        int pageSize
) {

    public ExchangeQueryPage {
        items = List.copyOf(Objects.requireNonNull(items, "items"));
        if (total < 0) {
            throw new IllegalArgumentException("total cannot be negative");
        }
        if (pageNo <= 0 || pageSize <= 0) {
            throw new IllegalArgumentException("pageNo and pageSize must be positive");
        }
    }
}
