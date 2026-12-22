package io.saasforge.notification.application.recipient;

import io.saasforge.notification.domain.MessageChannel;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public record RecipientStrategyBinding(
        String strategyType,
        List<MessageChannel> channels,
        Boolean required,
        Map<String, Object> configPayload
) {

    private static final Pattern STRATEGY_TYPE_PATTERN = Pattern.compile("[A-Z][A-Z0-9_]*");

    public RecipientStrategyBinding {
        if (strategyType == null || !STRATEGY_TYPE_PATTERN.matcher(strategyType).matches()) {
            throw new IllegalArgumentException("strategyType is invalid");
        }
        channels = channels == null ? List.of() : List.copyOf(channels);
        configPayload = configPayload == null ? Map.of() : Map.copyOf(configPayload);
    }

    public boolean requiredOrDefault() {
        return required == null || required;
    }
}
