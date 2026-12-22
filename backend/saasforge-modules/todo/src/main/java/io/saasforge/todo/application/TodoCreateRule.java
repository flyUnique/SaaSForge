package io.saasforge.todo.application;

import io.saasforge.todo.domain.TodoAssigneeType;
import io.saasforge.todo.domain.TodoPriority;

import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

public record TodoCreateRule(
        String ruleCode,
        String eventType,
        String titleTemplate,
        String summaryTemplate,
        TodoPriority priority,
        TodoAssigneeType assigneeType,
        Function<Map<String, String>, Long> assigneeIdResolver,
        Function<Map<String, String>, String> assigneeCodeResolver,
        String bizType,
        Function<Map<String, String>, String> bizIdResolver,
        String actionPayloadTemplate
) {

    public TodoCreateRule {
        Objects.requireNonNull(ruleCode, "ruleCode must not be null");
        Objects.requireNonNull(eventType, "eventType must not be null");
        Objects.requireNonNull(titleTemplate, "titleTemplate must not be null");
        Objects.requireNonNull(priority, "priority must not be null");
        Objects.requireNonNull(assigneeType, "assigneeType must not be null");
        Objects.requireNonNull(bizType, "bizType must not be null");
        Objects.requireNonNull(bizIdResolver, "bizIdResolver must not be null");
        summaryTemplate = summaryTemplate == null ? "" : summaryTemplate;
        actionPayloadTemplate = actionPayloadTemplate == null || actionPayloadTemplate.isBlank()
                ? "{}"
                : actionPayloadTemplate;
        if (assigneeType == TodoAssigneeType.ROLE) {
            Objects.requireNonNull(assigneeCodeResolver, "assigneeCodeResolver must not be null for ROLE");
        } else {
            Objects.requireNonNull(assigneeIdResolver, "assigneeIdResolver must not be null for " + assigneeType);
        }
    }

    public static TodoCreateRule forUser(
            String ruleCode,
            String eventType,
            String titleTemplate,
            String summaryTemplate,
            TodoPriority priority,
            Function<Map<String, String>, Long> assigneeIdResolver,
            String bizType,
            Function<Map<String, String>, String> bizIdResolver
    ) {
        return new TodoCreateRule(
                ruleCode, eventType, titleTemplate, summaryTemplate, priority,
                TodoAssigneeType.USER, assigneeIdResolver, variables -> null,
                bizType, bizIdResolver, "{}"
        );
    }

    public static TodoCreateRule forCustomer(
            String ruleCode,
            String eventType,
            String titleTemplate,
            String summaryTemplate,
            TodoPriority priority,
            Function<Map<String, String>, Long> assigneeIdResolver,
            String bizType,
            Function<Map<String, String>, String> bizIdResolver
    ) {
        return new TodoCreateRule(
                ruleCode, eventType, titleTemplate, summaryTemplate, priority,
                TodoAssigneeType.CUSTOMER, assigneeIdResolver, variables -> null,
                bizType, bizIdResolver, "{}"
        );
    }

    public static TodoCreateRule forRole(
            String ruleCode,
            String eventType,
            String titleTemplate,
            String summaryTemplate,
            TodoPriority priority,
            Function<Map<String, String>, String> assigneeCodeResolver,
            String bizType,
            Function<Map<String, String>, String> bizIdResolver
    ) {
        return new TodoCreateRule(
                ruleCode, eventType, titleTemplate, summaryTemplate, priority,
                TodoAssigneeType.ROLE, variables -> null, assigneeCodeResolver,
                bizType, bizIdResolver, "{}"
        );
    }

    public static TodoCreateRule forOrg(
            String ruleCode,
            String eventType,
            String titleTemplate,
            String summaryTemplate,
            TodoPriority priority,
            Function<Map<String, String>, Long> assigneeIdResolver,
            String bizType,
            Function<Map<String, String>, String> bizIdResolver
    ) {
        return new TodoCreateRule(
                ruleCode, eventType, titleTemplate, summaryTemplate, priority,
                TodoAssigneeType.ORG, assigneeIdResolver, variables -> null,
                bizType, bizIdResolver, "{}"
        );
    }
}
