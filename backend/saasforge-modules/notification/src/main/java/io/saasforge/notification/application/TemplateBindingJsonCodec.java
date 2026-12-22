package io.saasforge.notification.application;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class TemplateBindingJsonCodec {

    private static final ObjectMapper JSON = io.saasforge.common.json.JsonContractSupport.strictMapper();
    private static final TypeReference<List<TemplateBinding>> BINDINGS = new TypeReference<>() { };

    public List<TemplateBinding> parse(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Template bindings must be a JSON array");
        try {
            return List.copyOf(JSON.readValue(value, BINDINGS));
        } catch (JacksonException | NullPointerException failure) {
            throw new IllegalArgumentException("Template bindings do not match their declared contract", failure);
        }
    }

    public String serialize(List<TemplateBinding> bindings) {
        if (bindings == null || bindings.isEmpty()) {
            return "[]";
        }
        try {
            return JSON.writeValueAsString(bindings.stream()
                    .map(this::serializeBinding)
                    .toList());
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("template bindings JSON is invalid", exception);
        }
    }

    private Map<String, Object> serializeBinding(TemplateBinding binding) {
        LinkedHashMap<String, Object> value = new LinkedHashMap<>();
        value.put("channel", binding.channel().name());
        value.put("templateCode", binding.templateCode());
        value.put("required", binding.required());
        if (binding.routeStrategy() != null) {
            value.put("routeStrategy", serializeRouteStrategy(binding.routeStrategy()));
            value.put("templateRoutes", binding.templateRoutes().stream()
                    .map(route -> {
                        LinkedHashMap<String, Object> routeValue = new LinkedHashMap<>();
                        routeValue.put("routeKey", route.routeKey());
                        routeValue.put("templateCode", route.templateCode());
                        return routeValue;
                    })
                    .toList());
            value.put("fallbackPolicy", binding.fallbackPolicy().name());
        }
        return value;
    }

    private Map<String, Object> serializeRouteStrategy(TemplateRouteStrategyBinding binding) {
        LinkedHashMap<String, Object> value = new LinkedHashMap<>();
        value.put("strategyType", binding.strategyType());
        value.put("required", binding.required());
        value.put("configPayload", binding.configPayload());
        return value;
    }

}
