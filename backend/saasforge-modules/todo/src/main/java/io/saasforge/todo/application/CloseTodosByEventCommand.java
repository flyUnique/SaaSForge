package io.saasforge.todo.application;

import io.saasforge.security.SecurityContext;

import java.util.Map;
import java.util.Objects;

public record CloseTodosByEventCommand(
        SecurityContext context,
        String eventId,
        String eventType,
        String aggregateType,
        String aggregateId,
        Map<String, String> variables
) {

    public CloseTodosByEventCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(eventType, "eventType must not be null");
        variables = variables == null ? Map.of() : Map.copyOf(variables);
    }
}
