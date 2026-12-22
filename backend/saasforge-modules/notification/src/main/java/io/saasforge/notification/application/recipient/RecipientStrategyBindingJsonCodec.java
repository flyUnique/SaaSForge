package io.saasforge.notification.application.recipient;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.domain.MessageChannel;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class RecipientStrategyBindingJsonCodec {

    private static final TypeReference<List<RecipientStrategyBinding>> BINDINGS = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;

    public RecipientStrategyBindingJsonCodec() {
        this(io.saasforge.common.json.JsonContractSupport.strictMapper());
    }

    public RecipientStrategyBindingJsonCodec(ObjectMapper objectMapper) {
        this.objectMapper = io.saasforge.common.json.JsonContractSupport.strictCopy(objectMapper);
    }

    public String serialize(List<RecipientStrategyBinding> bindings) {
        List<RecipientStrategyBinding> source = bindings == null ? List.of() : List.copyOf(bindings);
        List<Map<String, Object>> values = source.stream()
                .map(this::toMap)
                .toList();
        try {
            return objectMapper.writeValueAsString(values);
        } catch (JacksonException exception) {
            throw invalid("recipient strategy serialization is invalid");
        }
    }

    public List<RecipientStrategyBinding> parse(String value) {
        if (value == null) {
            throw invalid("recipient strategy must be a JSON array");
        }
        try {
            List<RecipientStrategyBinding> entries = objectMapper.readValue(value, BINDINGS);
            if (entries == null) {
                throw invalid("recipient strategy must be a JSON array");
            }
            return List.copyOf(entries);
        } catch (JacksonException | NullPointerException exception) {
            throw invalid("recipient strategy must be a JSON array");
        }
    }

    private Map<String, Object> toMap(RecipientStrategyBinding binding) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("strategyType", binding.strategyType());
        value.put("channels", binding.channels().stream().map(MessageChannel::name).toList());
        value.put("required", binding.required());
        value.put("configPayload", binding.configPayload());
        return value;
    }

    private static NotificationException invalid(String message) {
        return new NotificationException(
                ErrorType.BAD_REQUEST,
                "NOTIFICATION_RECIPIENT_STRATEGY_INVALID",
                message
        );
    }
}
