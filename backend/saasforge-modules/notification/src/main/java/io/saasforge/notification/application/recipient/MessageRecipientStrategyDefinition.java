package io.saasforge.notification.application.recipient;

import io.saasforge.notification.domain.MessageChannel;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public record MessageRecipientStrategyDefinition(
        String strategyType,
        String displayName,
        String description,
        String sourceModule,
        List<MessageChannel> supportedChannels,
        List<MessageChannel> defaultChannels,
        Map<String, Object> configSchema,
        boolean requiresBizReference,
        Map<String, Object> defaultConfigPayload,
        Map<String, Object> configUiSchema,
        List<RecipientStrategyTriggerReference> applicableTriggers,
        List<RecipientStrategyExample> examples,
        List<String> warnings
) {

    private static final Pattern STRATEGY_TYPE_PATTERN = Pattern.compile("[A-Z][A-Z0-9_]*");

    public MessageRecipientStrategyDefinition(
            String strategyType,
            String displayName,
            String description,
            String sourceModule,
            List<MessageChannel> supportedChannels,
            List<MessageChannel> defaultChannels,
            Map<String, Object> configSchema,
            boolean requiresBizReference
    ) {
        this(
                strategyType,
                displayName,
                description,
                sourceModule,
                supportedChannels,
                defaultChannels,
                configSchema,
                requiresBizReference,
                Map.of(),
                Map.of(),
                List.of(),
                List.of(),
                List.of()
        );
    }

    public MessageRecipientStrategyDefinition {
        if (strategyType == null || !STRATEGY_TYPE_PATTERN.matcher(strategyType).matches()) {
            throw new IllegalArgumentException("strategyType is invalid");
        }
        supportedChannels = supportedChannels == null ? List.of() : List.copyOf(supportedChannels);
        defaultChannels = defaultChannels == null ? List.of() : List.copyOf(defaultChannels);
        configSchema = configSchema == null ? Map.of() : Map.copyOf(configSchema);
        defaultConfigPayload = defaultConfigPayload == null ? Map.of() : Map.copyOf(defaultConfigPayload);
        configUiSchema = configUiSchema == null ? Map.of() : Map.copyOf(configUiSchema);
        applicableTriggers = applicableTriggers == null ? List.of() : List.copyOf(applicableTriggers);
        examples = examples == null ? List.of() : List.copyOf(examples);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        if (!supportedChannels.containsAll(defaultChannels)) {
            throw new IllegalArgumentException("defaultChannels must be supported");
        }
    }
}
