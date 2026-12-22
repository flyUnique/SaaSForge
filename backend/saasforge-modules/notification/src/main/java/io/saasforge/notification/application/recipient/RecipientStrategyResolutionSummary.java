package io.saasforge.notification.application.recipient;

import io.saasforge.notification.domain.MessageChannel;

import java.util.List;
import java.util.regex.Pattern;

public record RecipientStrategyResolutionSummary(
        String strategyType,
        List<MessageChannel> requestedChannels,
        int resolvedCount,
        RecipientStrategyResolutionStatus status,
        String errorCode,
        String errorMessage
) {

    private static final Pattern STRATEGY_TYPE_PATTERN = Pattern.compile("[A-Z][A-Z0-9_]*");
    private static final String GENERIC_ERROR_MESSAGE = "recipient strategy resolution failed";

    public RecipientStrategyResolutionSummary {
        if (strategyType == null || !STRATEGY_TYPE_PATTERN.matcher(strategyType).matches()) {
            throw new IllegalArgumentException("strategyType is invalid");
        }
        requestedChannels = requestedChannels == null ? List.of() : List.copyOf(requestedChannels);
        errorMessage = normalizeErrorMessage(errorMessage);
    }

    private static String normalizeErrorMessage(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return GENERIC_ERROR_MESSAGE;
    }
}
