package io.saasforge.notification.application;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.error.ErrorType;
import io.saasforge.notification.domain.MessageChannel;
import java.util.List;
import java.util.Set;

public final class MessageTemplateConfigNormalizer {

    private static final ObjectMapper JSON = io.saasforge.common.json.JsonContractSupport.strictMapper();
    private static final Set<String> SMS_FIELDS = Set.of("providerSendMode", "providerParameterKeys", "providerRoute", "signName", "providerSmsType",
            "globalFrom", "globalRegion", "globalEndpointOverride", "globalChannelId", "globalValidityPeriod", "globalTaskId");

    private MessageTemplateConfigNormalizer() {
    }

    public static String normalize(String configPayload) {
        String source = configPayload == null || configPayload.isBlank() ? "{}" : configPayload;
        try {
            JsonNode parsed = JSON.readTree(source);
            if (!(parsed instanceof ObjectNode root)) {
                throw invalidConfig();
            }
            ObjectNode normalized = root.deepCopy();
            normalized.propertyNames().iterator().forEachRemaining(field -> { if (!Set.of("email", "actionPayload").contains(field) && !SMS_FIELDS.contains(field)) throw invalidConfig(); });
            JsonNode email = normalized.get("email");
            if (email instanceof ObjectNode emailObject) {
                if (emailObject.has("contentType")) throw invalidConfig();
            }
            JsonNode action = normalized.get("actionPayload");
            if (action != null && !action.isNull()) {
                if (!action.isObject()) throw invalidConfig();
                action.propertyNames().iterator().forEachRemaining(field -> { if (!Set.of("target", "path", "idField", "idParam").contains(field)) throw invalidConfig(); });
                for (var field : List.of("target", "path", "idField", "idParam")) {
                    var value = action.get(field);
                    if (value != null && !value.isNull() && (!value.isTextual() || value.textValue().length() > (field.equals("path") ? 2048 : 256)
                            || value.textValue().chars().anyMatch(Character::isISOControl))) throw invalidConfig();
                }
                if (action.hasNonNull("path") && (!action.get("path").textValue().startsWith("/") || action.get("path").textValue().startsWith("//"))) throw invalidConfig();
            }
            return JSON.writeValueAsString(normalized);
        } catch (JacksonException exception) {
            throw invalidConfig();
        }
    }

    public static void validateChannels(String configPayload, List<MessageChannel> channels, String providerTemplateId) {
        try {
            var root = JSON.readTree(normalize(configPayload));
            if (!channels.contains(MessageChannel.SMS) && (providerTemplateId != null || SMS_FIELDS.stream().anyMatch(root::has))) throw invalidConfig();
            if (!channels.contains(MessageChannel.EMAIL) && root.has("email")) throw invalidConfig();
            if (!channels.contains(MessageChannel.INBOX) && root.has("actionPayload")) throw invalidConfig();
        } catch (JacksonException failure) { throw invalidConfig(); }
    }

    private static NotificationException invalidConfig() {
        return new NotificationException(
                ErrorType.BAD_REQUEST,
                "NOTIFICATION_TEMPLATE_CONFIG_INVALID",
                "template config must be a JSON object"
        );
    }
}
