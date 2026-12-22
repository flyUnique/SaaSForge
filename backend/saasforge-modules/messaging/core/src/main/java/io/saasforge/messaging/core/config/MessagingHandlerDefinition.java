package io.saasforge.messaging.core.config;

public record MessagingHandlerDefinition(String consumerCode, String channelCode) {
    public MessagingHandlerDefinition {
        consumerCode = MessagingConfigValues.code(consumerCode);
        channelCode = MessagingConfigValues.code(channelCode);
    }
}
