package io.saasforge.notification.application;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.notification.domain.MessageChannelAccount;

public record DingTalkChannelPayloadSnapshot(
        int version,
        Long channelAccountId,
        String groupCode,
        String groupName,
        String robotName,
        boolean atAll
) {

    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();

    public static DingTalkChannelPayloadSnapshot fromAccount(MessageChannelAccount account) {
        JsonNode config = readConfig(account.configPayload());
        return new DingTalkChannelPayloadSnapshot(
                1,
                account.id(),
                account.providerCode(),
                account.accountName(),
                optionalText(config.get("robotName")),
                optionalBoolean(config.get("atAll"), false)
        );
    }

    public String toJson() {
        try {
            return JSON.writeValueAsString(this);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("dingtalk channel payload snapshot is invalid", exception);
        }
    }

    private static JsonNode readConfig(String configPayload) {
        try {
            JsonNode root = JSON.readTree(configPayload == null || configPayload.isBlank() ? "{}" : configPayload);
            return root != null && root.isObject() ? root : JSON.createObjectNode();
        } catch (JacksonException exception) {
            return JSON.createObjectNode();
        }
    }

    private static String optionalText(JsonNode node) {
        return node != null && node.isTextual() && !node.asText().isBlank() ? node.asText() : null;
    }

    private static boolean optionalBoolean(JsonNode node, boolean defaultValue) {
        return node != null && node.isBoolean() ? node.asBoolean() : defaultValue;
    }
}
