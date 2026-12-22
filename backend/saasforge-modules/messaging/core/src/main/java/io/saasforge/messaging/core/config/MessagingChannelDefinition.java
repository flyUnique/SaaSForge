package io.saasforge.messaging.core.config;

public record MessagingChannelDefinition(String code, boolean reliableRequired) {
    public MessagingChannelDefinition { code = MessagingConfigValues.code(code); }
}
