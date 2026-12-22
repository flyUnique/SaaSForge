package io.saasforge.notification.application;

import java.util.List;
import java.util.Objects;

public record MessageEventRuleValidationResult(
        boolean valid,
        List<Issue> issues,
        List<Issue> warnings
) {
    public MessageEventRuleValidationResult {
        issues = issues == null ? List.of() : List.copyOf(issues);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    public static MessageEventRuleValidationResult ok() {
        return new MessageEventRuleValidationResult(true, List.of(), List.of());
    }

    public static MessageEventRuleValidationResult invalid(Issue issue) {
        return new MessageEventRuleValidationResult(false, List.of(issue), List.of());
    }

    public record Issue(
            String field,
            String errorCode,
            String message
    ) {
        public Issue {
            Objects.requireNonNull(errorCode, "errorCode must not be null");
            Objects.requireNonNull(message, "message must not be null");
        }
    }
}
