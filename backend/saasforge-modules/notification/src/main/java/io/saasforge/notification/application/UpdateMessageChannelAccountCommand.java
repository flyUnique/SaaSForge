package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.DingTalkRobotCredentialPort.Selection;
import io.saasforge.security.SecurityContext;

public record UpdateMessageChannelAccountCommand(
        SecurityContext context,
        Long accountId,
        MessageChannel channel,
        String providerCode,
        String accountName,
        String senderName,
        String senderAddress,
        Integer priority,
        String configPayload,
        String robotName,
        Boolean atAll,
        String webhookUrl,
        String signingSecret,
        Long httpEndpointProfileId,
        String callbackPath,
        Selection dingTalkSelection,
        Long expectedVersion
) {
    public UpdateMessageChannelAccountCommand(SecurityContext context, Long accountId, MessageChannel channel, String providerCode,
            String accountName, String senderName, String senderAddress, Integer priority, String configPayload,
            String robotName, Boolean atAll, String webhookUrl, String signingSecret) {
        this(context, accountId, channel, providerCode, accountName, senderName, senderAddress, priority,
                configPayload, robotName, atAll, webhookUrl, signingSecret, null, null, null, null);
    }
    public UpdateMessageChannelAccountCommand(SecurityContext context, Long accountId, MessageChannel channel,
            String providerCode, String accountName, String senderName, String senderAddress, Integer priority,
            String configPayload, String robotName, Boolean atAll, String webhookUrl, String signingSecret,
            Long httpEndpointProfileId, String callbackPath) {
        this(context, accountId, channel, providerCode, accountName, senderName, senderAddress, priority,
                configPayload, robotName, atAll, webhookUrl, signingSecret, httpEndpointProfileId, callbackPath, null, null);
    }

}
