package io.saasforge.notification.application;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import io.saasforge.error.ErrorType;
import java.util.Objects;
import java.util.Set;

/** The rule runtime contract: exact business-reference conditions, integer throttling and trigger idempotency. */
public final class MessageRulePolicyCodec {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private MessageRulePolicyCodec() { }

    public static void validate(String conditions, String throttle, String idempotency, String bizType, String bizId) {
        var fields = object(conditions, "CONDITION", Set.of("bizType", "bizId"));
        requireCondition(fields, "bizType", bizType);
        requireCondition(fields, "bizId", bizId);
        rateLimitSeconds(throttle);
        object(idempotency, "IDEMPOTENCY", Set.of());
    }

    public static int rateLimitSeconds(String throttle) {
        var value = object(throttle, "THROTTLE", Set.of("rateLimitSeconds")).get("rateLimitSeconds");
        if (value == null) return 0;
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0) throw invalid("THROTTLE");
        return value.intValue();
    }

    private static void requireCondition(JsonNode fields, String field, String actual) {
        var value = fields.get(field);
        if (value == null) return;
        if (!value.isNull() && !value.isTextual() || !Objects.equals(value.isNull() ? null : value.textValue(), actual)) {
            throw invalid("CONDITION");
        }
    }

    private static JsonNode object(String content, String policy, Set<String> allowed) {
        if (content == null || content.isBlank() || content.length() > 65536) throw invalid(policy);
        try {
            var value = JSON.readTree(content);
            if (value == null || !value.isObject()) throw invalid(policy);
            var names = value.propertyNames().iterator();
            while (names.hasNext()) if (!allowed.contains(names.next())) throw invalid(policy);
            return value;
        } catch (JacksonException failure) { throw invalid(policy); }
    }

    private static NotificationException invalid(String policy) {
        return new NotificationException(ErrorType.BAD_REQUEST, "NOTIFICATION_RULE_" + policy + "_INVALID",
                "Rule " + policy.toLowerCase(java.util.Locale.ROOT) + " policy does not match the runtime contract");
    }
}
