package io.saasforge.todo.application;

import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record CancelTodoCommand(
        SecurityContext context,
        Long todoId
) {

    public CancelTodoCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(todoId, "todoId must not be null");
    }
}
