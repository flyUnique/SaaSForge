package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccountStatus;

import java.time.Instant;

public record MessageChannelAccountView(
        Long id,
        MessageChannel channel,
        String providerCode,
        String accountName,
        String senderName,
        String senderAddress,
        Integer priority,
        MessageChannelAccountStatus status,
        String configPayload,
        String robotName,
        Boolean atAll,
        boolean credentialConfigured,
        Integer dailyQuota,
        Integer monthlyQuota,
        Instant createdAt,
        Instant updatedAt,
        Long versionNo,
        Long httpEndpointProfileId,
        String callbackPath,
        io.saasforge.notification.port.DingTalkRobotCredentialPort.Configuration dingTalkConfiguration
) {
    public MessageChannelAccountView(Long id,MessageChannel channel,String providerCode,String accountName,
            String senderName,String senderAddress,Integer priority,MessageChannelAccountStatus status,String configPayload,
            String robotName,Boolean atAll,boolean credentialConfigured,Integer dailyQuota,Integer monthlyQuota,
            Instant createdAt,Instant updatedAt,Long versionNo) {
        this(id,channel,providerCode,accountName,senderName,senderAddress,priority,status,configPayload,robotName,atAll,
                credentialConfigured,dailyQuota,monthlyQuota,createdAt,updatedAt,versionNo,null,null,null);
    }
}
