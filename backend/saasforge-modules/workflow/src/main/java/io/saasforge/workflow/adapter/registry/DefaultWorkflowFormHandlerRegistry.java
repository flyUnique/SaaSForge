package io.saasforge.workflow.adapter.registry;

import io.saasforge.workflow.core.form.WorkflowFormContract;
import io.saasforge.workflow.core.form.WorkflowFormException;
import io.saasforge.workflow.port.form.WorkflowFormHandler;
import io.saasforge.workflow.port.form.WorkflowFormHandlerRegistry;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class DefaultWorkflowFormHandlerRegistry implements WorkflowFormHandlerRegistry {

    private final Map<String, WorkflowFormHandler> handlers;

    public DefaultWorkflowFormHandlerRegistry(List<WorkflowFormHandler> handlers) {
        Objects.requireNonNull(handlers, "handlers must not be null");
        Map<String, WorkflowFormHandler> registered = new LinkedHashMap<>();
        for (WorkflowFormHandler handler : handlers) {
            Objects.requireNonNull(handler, "handler must not be null");
            String formCode = requireText(handler.formCode());
            WorkflowFormContract contract = Objects.requireNonNull(
                    handler.contract(),
                    "handler contract must not be null"
            );
            if (!formCode.equals(contract.formCode())) {
                throw new IllegalStateException(
                        "Workflow form handler " + formCode
                                + " declares mismatched contract " + contract.formCode()
                );
            }
            if (registered.putIfAbsent(formCode, handler) != null) {
                throw new IllegalStateException("Duplicate workflow form handler: " + formCode);
            }
        }
        this.handlers = Map.copyOf(registered);
    }

    @Override
    public Optional<WorkflowFormHandler> find(String formCode) {
        return Optional.ofNullable(handlers.get(requireText(formCode)));
    }

    @Override
    public WorkflowFormHandler require(String formCode) {
        String normalizedFormCode = requireText(formCode);
        WorkflowFormHandler handler = handlers.get(normalizedFormCode);
        if (handler == null) {
            throw WorkflowFormException.handlerNotFound(normalizedFormCode);
        }
        return handler;
    }

    private static String requireText(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("formCode must not be blank");
        }
        return value;
    }
}
