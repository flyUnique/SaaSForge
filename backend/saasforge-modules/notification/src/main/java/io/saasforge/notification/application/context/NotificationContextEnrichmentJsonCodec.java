package io.saasforge.notification.application.context;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.NotificationException;

import java.util.List;

public final class NotificationContextEnrichmentJsonCodec {

    private static final ObjectMapper JSON = io.saasforge.common.json.JsonContractSupport.strictMapper();
    private static final TypeReference<List<NotificationContextEnrichmentBinding>> BINDINGS = new TypeReference<>() {
    };

    public String serialize(List<NotificationContextEnrichmentBinding> bindings) {
        if (bindings == null || bindings.isEmpty()) {
            return "[]";
        }
        try {
            return JSON.writeValueAsString(bindings);
        } catch (JacksonException exception) {
            throw invalid("context enrichments are invalid", exception);
        }
    }

    public List<NotificationContextEnrichmentBinding> parse(String payload) {
        if (payload == null || payload.isBlank()) {
            return List.of();
        }
        try {
            return List.copyOf(JSON.readValue(payload, BINDINGS));
        } catch (JacksonException | IllegalArgumentException | NullPointerException exception) {
            throw invalid("context enrichments are invalid", exception);
        }
    }

    private static NotificationException invalid(String message, Exception exception) {
        return new NotificationException(
                ErrorType.BAD_REQUEST,
                "NOTIFICATION_CONTEXT_ENRICHMENT_INVALID",
                message
        );
    }
}
