package io.saasforge.messaging.port.config;

import io.saasforge.messaging.core.config.MessagingConfigurationAction;

@FunctionalInterface
public interface MessagingConfigurationActionWriter {
    void append(MessagingConfigurationAction action);
}
