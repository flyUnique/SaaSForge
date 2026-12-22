package io.saasforge.scheduledtask.core.service;

import io.saasforge.scheduledtask.port.ScheduledTaskHandler;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class ScheduledTaskHandlerRegistry {

    private final Map<String, ScheduledTaskHandler> handlers;

    public ScheduledTaskHandlerRegistry(List<ScheduledTaskHandler> handlers) {
        this.handlers = handlers.stream()
                .collect(Collectors.toUnmodifiableMap(ScheduledTaskHandler::handlerKey, Function.identity()));
    }

    public List<ScheduledTaskHandler> handlers() {
        return handlers.values().stream()
                .sorted(java.util.Comparator.comparing(ScheduledTaskHandler::handlerKey))
                .toList();
    }

    public Optional<ScheduledTaskHandler> find(String handlerKey) {
        return Optional.ofNullable(handlers.get(handlerKey));
    }
}
