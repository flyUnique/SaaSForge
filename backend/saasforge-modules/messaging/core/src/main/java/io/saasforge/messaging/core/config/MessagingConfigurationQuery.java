package io.saasforge.messaging.core.config;

public record MessagingConfigurationQuery(String keyword, MessagingConfigurationStatus status, int pageNo, int pageSize) {
    public MessagingConfigurationQuery {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100 || (keyword != null && keyword.length() > 200)) {
            throw new IllegalArgumentException("invalid messaging configuration query");
        }
    }
}
