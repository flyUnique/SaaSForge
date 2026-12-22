package io.saasforge.todo.application;

import io.saasforge.security.SecurityContext;
import io.saasforge.todo.domain.TodoStatus;

import java.util.Objects;

public record TodoPageQuery(SecurityContext context, TodoStatus status, int pageNo, int pageSize) {
    public TodoPageQuery {
        Objects.requireNonNull(context, "context must not be null");
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("todo page requires pageNo >= 1 and pageSize between 1 and 100");
        }
    }
}
