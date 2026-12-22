package io.saasforge.workflow.core.form;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class WorkflowFormActionPolicy {

    private static final String ACTIONS_FIELD = "actions";

    private WorkflowFormActionPolicy() {
    }

    public static Set<WorkflowFormAction> configuredActions(Map<String, Object> actionSchema) {
        return parse(actionSchema.get(ACTIONS_FIELD));
    }

    public static List<String> snapshot(Map<String, Object> actionSchema) {
        return configuredActions(actionSchema).stream()
                .map(WorkflowFormAction::name)
                .toList();
    }

    public static Set<WorkflowFormAction> fromSnapshot(Object snapshot) {
        return parse(snapshot);
    }

    private static Set<WorkflowFormAction> parse(Object configured) {
        if (configured == null) {
            return Set.of();
        }
        if (!(configured instanceof List<?> values)) {
            throw new IllegalStateException("Workflow action schema actions must be an array");
        }
        EnumSet<WorkflowFormAction> actions = EnumSet.noneOf(WorkflowFormAction.class);
        for (Object value : values) {
            if (!(value instanceof String action)) {
                throw new IllegalStateException("Workflow action schema entries must be strings");
            }
            String normalized = action.trim()
                    .replace('-', '_')
                    .toUpperCase(Locale.ROOT);
            if (WorkflowFormAction.SAVE_DRAFT.name().equals(normalized)) {
                actions.add(WorkflowFormAction.SAVE_DRAFT);
            } else if (WorkflowFormAction.SUBMIT.name().equals(normalized)) {
                actions.add(WorkflowFormAction.SUBMIT);
            }
        }
        return Collections.unmodifiableSet(actions);
    }
}
