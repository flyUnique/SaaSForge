package io.saasforge.messaging.core.config;

import io.saasforge.messaging.core.MessageBrokerType;
import java.time.Duration;
import java.util.List;

public record RabbitConnectionSettings(List<String> endpoints, String virtualHost, boolean tls,
                                       Duration timeout, String managementEndpoint) implements BrokerConnectionSettings {
    public RabbitConnectionSettings {
        endpoints = MessagingConfigValues.endpoints(endpoints);
        virtualHost = MessagingConfigValues.text(virtualHost, 255, "virtualHost");
        timeout = MessagingConfigValues.timeout(timeout);
        if (managementEndpoint != null) {
            java.net.URI uri;
            try { uri = java.net.URI.create(managementEndpoint); }
            catch (RuntimeException invalid) { throw new IllegalArgumentException("invalid RabbitMQ management endpoint"); }
            if (!("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) || uri.getHost() == null
                    || uri.getPort() == 0 || uri.getPort() > 65535
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                    || !(uri.getPath().isEmpty() || "/".equals(uri.getPath())) || (tls && !"https".equals(uri.getScheme()))) {
                throw new IllegalArgumentException("invalid RabbitMQ management endpoint");
            }
            managementEndpoint = managementEndpoint.replaceAll("/+$", "");
        }
    }
    public RabbitConnectionSettings(List<String> endpoints, String virtualHost, boolean tls, Duration timeout) {
        this(endpoints, virtualHost, tls, timeout, null);
    }
    public void requireSubscriptionVerification() {
        if (managementEndpoint==null) throw new IllegalArgumentException("RabbitMQ subscription requires an explicit management endpoint for read-only Binding verification");
    }
    @Override public MessageBrokerType brokerType() { return MessageBrokerType.RABBITMQ; }
    @Override public MessagingCredentialKind credentialKind() { return MessagingCredentialKind.USERNAME_PASSWORD; }
}
