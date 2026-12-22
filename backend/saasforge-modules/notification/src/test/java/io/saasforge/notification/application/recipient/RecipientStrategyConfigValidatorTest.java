package io.saasforge.notification.application.recipient;

import io.saasforge.notification.application.NotificationException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RecipientStrategyConfigValidatorTest {

    private final RecipientStrategyConfigValidator validator = new RecipientStrategyConfigValidator();

    @Test
    void acceptsNestedPropertiesAndSupportedScalarTypes() {
        Map<String, Object> schema = Map.of(
                "type", "object",
                "required", List.of("settings", "channels", "enabled", "retryCount"),
                "properties", Map.of(
                        "settings", Map.of(
                                "type", "object",
                                "required", List.of("name"),
                                "properties", Map.of("name", Map.of("type", "string")),
                                "additionalProperties", false
                        ),
                        "channels", Map.of("type", "array"),
                        "enabled", Map.of("type", "boolean"),
                        "retryCount", Map.of("type", "number")
                ),
                "additionalProperties", false
        );
        Map<String, Object> payload = Map.of(
                "settings", Map.of("name", "primary"),
                "channels", List.of("EMAIL"),
                "enabled", true,
                "retryCount", 3
        );

        assertThatCode(() -> validator.validate(schema, payload)).doesNotThrowAnyException();
    }

    @Test
    void rejectsMissingRequiredNestedProperty() {
        Map<String, Object> schema = Map.of(
                "type", "object",
                "properties", Map.of(
                        "settings", Map.of(
                                "type", "object",
                                "required", List.of("name"),
                                "properties", Map.of("name", Map.of("type", "string"))
                        )
                )
        );

        assertInvalid(schema, Map.of("settings", Map.of()), "settings.name is required");
    }

    @Test
    void rejectsWrongScalarType() {
        Map<String, Object> schema = Map.of(
                "type", "object",
                "properties", Map.of("enabled", Map.of("type", "boolean"))
        );

        assertInvalid(schema, Map.of("enabled", "true"), "enabled must be a boolean");
    }

    @Test
    void rejectsStringOutsideEnum() {
        Map<String, Object> schema = Map.of(
                "type", "object",
                "properties", Map.of("mode", Map.of("type", "string", "enum", List.of("EMAIL", "SMS")))
        );

        assertInvalid(schema, Map.of("mode", "INBOX"), "mode is not an allowed value");
    }

    @Test
    void validatesArrayItemsAndStringPatterns() {
        Map<String, Object> schema = Map.of(
                "type", "object",
                "properties", Map.of("hashes", Map.of(
                        "type", "array",
                        "items", Map.of("type", "string", "pattern", "^[a-f0-9]{4}$")
                ))
        );

        assertThatCode(() -> validator.validate(schema, Map.of("hashes", List.of("abcd", "1234"))))
                .doesNotThrowAnyException();
        assertInvalid(schema, Map.of("hashes", List.of("abcd", "bad")), "hashes[1] format is invalid");
    }

    @Test
    void ignoresNullOptionalValues() {
        Map<String, Object> schema = Map.of(
                "type", "object",
                "properties", Map.of("addressHash", Map.of("type", "string", "pattern", "^[a-f0-9]{64}$"))
        );

        java.util.LinkedHashMap<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("addressHash", null);
        assertThatCode(() -> validator.validate(schema, payload)).doesNotThrowAnyException();
    }

    @Test
    void rejectsAdditionalPropertyWhenDisabled() {
        Map<String, Object> schema = Map.of(
                "type", "object",
                "properties", Map.of("name", Map.of("type", "string")),
                "additionalProperties", false
        );

        assertInvalid(schema, Map.of("name", "primary", "extra", "value"), "extra is not allowed");
    }

    private void assertInvalid(Map<String, Object> schema, Map<String, Object> payload, String message) {
        assertThatThrownBy(() -> validator.validate(schema, payload))
                .isInstanceOf(NotificationException.class)
                .hasMessageContaining(message);
    }
}
