package io.saasforge.notification.application.recipient;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record RecipientResolutionSnapshot(
        List<ResolvedMessageRecipient> recipients,
        List<RecipientStrategyResolutionSummary> strategies
) {

    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();

    public RecipientResolutionSnapshot {
        recipients = recipients == null ? List.of() : List.copyOf(recipients);
        strategies = strategies == null ? List.of() : List.copyOf(strategies);
    }

    public String toJson() {
        try {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("recipients", recipients.stream().map(RecipientResolutionSnapshot::recipient).toList());
            value.put("strategies", strategies.stream().map(RecipientResolutionSnapshot::strategy).toList());
            return JSON.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalStateException("failed to serialize recipient resolution snapshot", exception);
        }
    }

    private static Map<String, Object> recipient(ResolvedMessageRecipient recipient) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("recipientType", recipient.recipientType().name());
        result.put("recipientId", recipient.recipientId());
        result.put("addressHash", recipient.addressHash());
        result.put("addressMask", recipient.addressMask());
        result.put("channels", recipient.channels().stream().map(channel -> channel.name()).toList());
        result.put("sourceStrategyType", recipient.sourceStrategyType());
        result.put("directAddressAllowed", recipient.directAddressAllowed());
        return result;
    }

    private static Map<String, Object> strategy(RecipientStrategyResolutionSummary strategy) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("strategyType", strategy.strategyType());
        result.put("requestedChannels", strategy.requestedChannels().stream().map(channel -> channel.name()).toList());
        result.put("resolvedCount", strategy.resolvedCount());
        result.put("status", strategy.status().name());
        result.put("errorCode", strategy.errorCode());
        result.put("errorMessage", strategy.errorMessage());
        return result;
    }
}
