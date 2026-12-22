package io.saasforge.todo.application;

import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record CompleteTodoCommand(
        SecurityContext context,
        Long todoId
) {

    public CompleteTodoCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(todoId, "todoId must not be null");
    }
}
