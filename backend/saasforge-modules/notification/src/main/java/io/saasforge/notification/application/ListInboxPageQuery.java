package io.saasforge.notification.application;

import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record ListInboxPageQuery(SecurityContext context, int pageNo, int pageSize) {
    public ListInboxPageQuery {
        Objects.requireNonNull(context, "context must not be null");
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be greater than or equal to 1");
        }
        if (pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("pageSize must be between 1 and 100");
        }
    }
}
