package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.DingTalkRobotCredentialPort.Selection;
import io.saasforge.security.SecurityContext;

public record CreateMessageChannelAccountCommand(
        SecurityContext context,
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
        Selection dingTalkSelection
) {
    public CreateMessageChannelAccountCommand(SecurityContext context, MessageChannel channel, String providerCode,
            String accountName, String senderName, String senderAddress, Integer priority, String configPayload,
            String robotName, Boolean atAll, String webhookUrl, String signingSecret) {
        this(context, channel, providerCode, accountName, senderName, senderAddress, priority,
                configPayload, robotName, atAll, webhookUrl, signingSecret, null, null, null);
    }
    public CreateMessageChannelAccountCommand(SecurityContext context, MessageChannel channel,
            String providerCode, String accountName, String senderName, String senderAddress, Integer priority,
            String configPayload, String robotName, Boolean atAll, String webhookUrl, String signingSecret,
            Long httpEndpointProfileId, String callbackPath) {
        this(context, channel, providerCode, accountName, senderName, senderAddress, priority,
                configPayload, robotName, atAll, webhookUrl, signingSecret, httpEndpointProfileId, callbackPath, null);
    }

}
