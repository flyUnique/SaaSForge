package io.saasforge.notification.adapter.messaging;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Objects;

@ConfigurationProperties("saasforge.notification.delivery")
public final class NotificationDeliveryProperties {

    private Duration executionTimeout = Duration.ofMinutes(5);

    public Duration getExecutionTimeout() {
        return executionTimeout;
    }

    public void setExecutionTimeout(Duration executionTimeout) {
        Duration timeout = Objects.requireNonNull(executionTimeout, "executionTimeout must not be null");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("notification delivery execution-timeout must be positive");
        }
        this.executionTimeout = timeout;
    }
}
