package io.saasforge.app.web.page;

import java.util.List;
import java.util.Objects;

public record PageResult<T>(
        List<T> items,
        long total,
        int pageNo,
        int pageSize,
        long totalPages,
        boolean hasNext
) {

    public PageResult {
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be greater than or equal to 1");
        }
        if (pageSize < 1) {
            throw new IllegalArgumentException("pageSize must be greater than or equal to 1");
        }
        if (totalPages < 0) {
            throw new IllegalArgumentException("totalPages must not be negative");
        }
    }

    public static <T> PageResult<T> of(List<T> items, long total, PageRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        long totalPages = total == 0 ? 0 : (total - 1) / request.pageSize() + 1;
        boolean hasNext = request.pageNo() < totalPages;
        return new PageResult<>(
                items,
                total,
                request.pageNo(),
                request.pageSize(),
                totalPages,
                hasNext
        );
    }
}
