package io.saasforge.dataexchange.application.datasource;

import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;

import java.util.List;
import java.util.Objects;

public record ExchangeDataSourcePage(
        List<ExchangeDataSource> items,
        long total,
        int pageNo,
        int pageSize
) {

    public ExchangeDataSourcePage {
        items = List.copyOf(Objects.requireNonNull(items, "items"));
        if (total < 0) {
            throw new IllegalArgumentException("total cannot be negative");
        }
        if (pageNo <= 0 || pageSize <= 0) {
            throw new IllegalArgumentException("pageNo and pageSize must be positive");
        }
    }
}
