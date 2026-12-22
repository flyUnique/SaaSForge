package io.saasforge.dataexchange.application.job;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record DataExchangeJobPageQuery(
        SecurityContext context,
        String jobType,
        AsyncJobStatus status,
        int pageNo,
        int pageSize
) {

    public DataExchangeJobPageQuery {
        Objects.requireNonNull(context, "context must not be null");
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be greater than or equal to 1");
        }
        if (pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("pageSize must be between 1 and 100");
        }
    }
}
