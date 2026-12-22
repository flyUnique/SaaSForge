package io.saasforge.dataexchange.application.job;

import java.util.List;
import java.util.Objects;

public record DataExchangeJobPage(
        List<DataExchangeJobView> items,
        long total,
        int pageNo,
        int pageSize
) {

    public DataExchangeJobPage {
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be greater than or equal to 1");
        }
        if (pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("pageSize must be between 1 and 100");
        }
    }
}
