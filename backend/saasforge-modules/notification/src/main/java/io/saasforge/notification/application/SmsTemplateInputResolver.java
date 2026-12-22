package io.saasforge.notification.application;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.port.SmsProviderSendMode;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public final class SmsTemplateInputResolver {

    private static final ObjectMapper JSON = io.saasforge.common.json.JsonContractSupport.strictMapper();
    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {
    };
    private static final List<String> PROVIDER_OPTION_KEYS = List.of(
            "providerSmsType",
            "globalFrom",
            "globalRegion",
            "globalEndpointOverride",
            "globalChannelId",
            "globalValidityPeriod",
            "globalTaskId"
    );

    private SmsTemplateInputResolver() {
    }

    public static Optional<SmsTemplateInputs> resolve(
            MessageTemplate template,
            Map<String, ?> variables
    ) {
        if (template == null) {
            return Optional.empty();
        }
        Map<String, ?> variableSnapshot = variables == null ? Map.of() : variables;
        try {
            Map<String, Object> configPayload = JSON.readValue(MessageTemplateConfigNormalizer.normalize(template.configPayload()), JSON_OBJECT);
            SmsProviderSendMode sendMode = sendMode(configPayload);
            String signName = optionalText(configPayload, "signName");
            String providerRoute = optionalText(configPayload, "providerRoute");
            Map<String, String> providerOptions = providerOptions(configPayload);
            if (sendMode == SmsProviderSendMode.DIRECT_CONTENT) {
                return Optional.of(new SmsTemplateInputs(
                        sendMode,
                        null,
                        signName,
                        Map.of(),
                        providerRoute,
                        providerOptions
                ));
            }
            if (template.providerTemplateId() == null || template.providerTemplateId().isBlank()) {
                return Optional.empty();
            }
            if (configPayload == null
                    || !(configPayload.get("providerParameterKeys") instanceof List<?> parameterKeys)) {
                return Optional.empty();
            }
            if (parameterKeys.isEmpty() && !variableSnapshot.isEmpty()) {
                return Optional.empty();
            }
            Set<String> declaredParameterKeys = new HashSet<>();
            for (Object parameterKey : parameterKeys) {
                if (!(parameterKey instanceof String key) || key.isBlank() || !declaredParameterKeys.add(key)) {
                    return Optional.empty();
                }
            }
            Map<String, String> orderedVariables = new LinkedHashMap<>();
            for (Object parameterKey : parameterKeys) {
                String key = (String) parameterKey;
                Object variableValue = variableSnapshot.get(key);
                if (!(variableValue instanceof String value) || value.isBlank()) {
                    return Optional.empty();
                }
                orderedVariables.put(key, value);
            }
            return Optional.of(new SmsTemplateInputs(
                    sendMode,
                    template.providerTemplateId(),
                    signName,
                    orderedVariables,
                    providerRoute,
                    providerOptions
            ));
        } catch (JacksonException | IllegalArgumentException | NotificationException ex) {
            return Optional.empty();
        }
    }

    private static SmsProviderSendMode sendMode(Map<String, Object> configPayload) {
        if (configPayload == null || configPayload.get("providerSendMode") == null) {
            return SmsProviderSendMode.TEMPLATE_CODE;
        }
        Object raw = configPayload.get("providerSendMode");
        if (!(raw instanceof String value) || value.isBlank()) {
            throw new IllegalArgumentException("providerSendMode must be text");
        }
        return SmsProviderSendMode.valueOf(value.trim());
    }

    private static Map<String, String> providerOptions(Map<String, Object> configPayload) {
        if (configPayload == null) {
            return Map.of();
        }
        Map<String, String> options = new LinkedHashMap<>();
        for (String key : PROVIDER_OPTION_KEYS) {
            Object raw = configPayload.get(key);
            if (raw instanceof String value && !value.isBlank()) {
                options.put(key, value.trim());
            } else if (raw instanceof Number number) {
                options.put(key, number.toString());
            } else if (raw != null) throw new IllegalArgumentException("Invalid SMS provider option: " + key);
        }
        return options;
    }

    private static String optionalText(Map<String, Object> configPayload, String key) {
        Object raw = configPayload.get(key);
        if (raw == null) return null;
        if (!(raw instanceof String value) || value.isBlank()) throw new IllegalArgumentException("Invalid SMS provider field: " + key);
        return value.trim();
    }
}
