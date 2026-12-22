package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.security.SecurityContext;

public record ListMessageChannelAccountsQuery(
        SecurityContext context,
        MessageChannel channel,
        String keyword,
        MessageChannelAccountStatus status,
        int pageNo,
        int pageSize
) {
}
