package io.saasforge.messaging.port.config;

import io.saasforge.messaging.core.config.MessagingChannelDefinition;

@FunctionalInterface
public interface MessagingChannelCatalog {
    MessagingChannelDefinition requireChannel(String channelCode);
}
