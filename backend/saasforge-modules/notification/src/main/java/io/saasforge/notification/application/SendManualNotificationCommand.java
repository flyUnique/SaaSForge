package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Map;

public record SendManualNotificationCommand(
        SecurityContext context,
        MessageType messageType,
        String bizType,
        String bizId,
        Map<String, String> variables,
        List<TemplateBinding> templateBindings,
        List<RecipientStrategyBinding> recipientStrategies,
        String idempotencyKey,
        int rateLimitSeconds,
        String mqBindingCode
) {

    public SendManualNotificationCommand(SecurityContext context,MessageType messageType,String bizType,String bizId,Map<String,String> variables,
            List<TemplateBinding> templateBindings,List<RecipientStrategyBinding> recipientStrategies,String idempotencyKey,int rateLimitSeconds) {
        this(context,messageType,bizType,bizId,variables,templateBindings,recipientStrategies,idempotencyKey,rateLimitSeconds,null);
    }
    public SendManualNotificationCommand withMqBindingCode(String code) {
        return new SendManualNotificationCommand(context,messageType,bizType,bizId,variables,templateBindings,recipientStrategies,idempotencyKey,rateLimitSeconds,code);
    }

    public SendManualNotificationCommand withIdempotencyKey(String nextIdempotencyKey) {
        return new SendManualNotificationCommand(
                context,
                messageType,
                bizType,
                bizId,
                variables,
                templateBindings,
                recipientStrategies,
                nextIdempotencyKey,
                rateLimitSeconds,
                mqBindingCode
        );
    }
}
