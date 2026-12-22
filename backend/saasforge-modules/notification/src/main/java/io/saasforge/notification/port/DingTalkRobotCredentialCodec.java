package io.saasforge.notification.port;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;

public final class DingTalkRobotCredentialCodec {

    private static final ObjectMapper JSON = tools.jackson.databind.json.JsonMapper.builder()
            .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    private DingTalkRobotCredentialCodec() {
    }

    public static String serialize(DingTalkRobotCredential credential) {
        ObjectNode root = JSON.createObjectNode();
        root.put("webhookUrl", credential.webhookUrl().toString());
        if (credential.signingSecret() != null) {
            root.put("signingSecret", credential.signingSecret());
        }
        try {
            return JSON.writeValueAsString(root);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("DingTalk robot credential is invalid", exception);
        }
    }

    public static DingTalkRobotCredential deserialize(String payload) {
        try {
            JsonNode root = JSON.readTree(payload == null || payload.isBlank() ? "{}" : payload);
            if (root == null || !root.isObject() || root.properties().stream()
                    .anyMatch(field -> !"webhookUrl".equals(field.getKey()) && !"signingSecret".equals(field.getKey()))
                    || root.has("signingSecret") && !root.get("signingSecret").isTextual()) {
                throw invalid();
            }
            URI webhookUrl = URI.create(requiredText(root.get("webhookUrl")));
            if (!"https".equalsIgnoreCase(webhookUrl.getScheme()) || webhookUrl.getHost() == null
                    || webhookUrl.getHost().isBlank()) {
                throw invalid();
            }
            return new DingTalkRobotCredential(webhookUrl, optionalText(root.get("signingSecret")));
        } catch (JacksonException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private static String requiredText(JsonNode node) {
        String value = optionalText(node);
        if (value == null) {
            throw invalid();
        }
        return value;
    }

    private static String optionalText(JsonNode node) {
        if (node == null || !node.isTextual() || node.asText().isBlank()) {
            return null;
        }
        return node.asText().trim();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("DingTalk robot credential payload is invalid");
    }
}
