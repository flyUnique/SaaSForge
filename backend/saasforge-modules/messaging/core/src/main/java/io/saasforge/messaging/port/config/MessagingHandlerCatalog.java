package io.saasforge.messaging.port.config;

import io.saasforge.messaging.core.config.MessagingHandlerDefinition;

@FunctionalInterface
public interface MessagingHandlerCatalog {
    MessagingHandlerDefinition requireHandler(String consumerCode);
}
