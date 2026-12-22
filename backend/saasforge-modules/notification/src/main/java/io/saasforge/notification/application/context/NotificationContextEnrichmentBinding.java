package io.saasforge.notification.application.context;

import java.util.List;
import java.util.Map;

public record NotificationContextEnrichmentBinding(
        String enricherType,
        String idField,
        List<String> variables,
        Map<String, Object> configPayload
) {

    public NotificationContextEnrichmentBinding {
        variables = variables == null ? List.of() : List.copyOf(variables);
        configPayload = configPayload == null ? Map.of() : Map.copyOf(configPayload);
    }
}
