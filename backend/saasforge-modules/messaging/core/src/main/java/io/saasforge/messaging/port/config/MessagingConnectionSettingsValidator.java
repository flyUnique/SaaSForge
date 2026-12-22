package io.saasforge.messaging.port.config;

import io.saasforge.messaging.core.config.BrokerConnectionSettings;

/** Pure capability validation. Implementations must not perform SDK or network I/O. */
@FunctionalInterface
public interface MessagingConnectionSettingsValidator {
    void validate(BrokerConnectionSettings settings);
}
