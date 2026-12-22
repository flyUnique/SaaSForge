package io.saasforge.notification.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.application.context.NotificationContextEnrichmentBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.security.SecurityContext;

import java.util.List;

public record CreateMessageEventRuleCommand(
        SecurityContext context,
        MetadataScope ownerScope,
        String ruleCode,
        String ruleName,
        MessageTriggerKey triggerKey,
        String bizType,
        String bizId,
        List<TemplateBinding> templateBindings,
        List<RecipientStrategyBinding> recipientStrategies,
        List<NotificationContextEnrichmentBinding> contextEnrichments,
        Integer priority,
        int rateLimitSeconds,
        String mqBindingCode
) {
    public CreateMessageEventRuleCommand { mqBindingCode = io.saasforge.notification.domain.NotificationMqTargetCode.optional(mqBindingCode); java.util.Objects.requireNonNull(ownerScope, "ownerScope"); }


    public CreateMessageEventRuleCommand(
            SecurityContext context,
            MetadataScope ownerScope,
            String ruleCode,
            String ruleName,
            MessageTriggerKey triggerKey,
            String bizType,
            String bizId,
            List<TemplateBinding> templateBindings,
            List<RecipientStrategyBinding> recipientStrategies,
            List<NotificationContextEnrichmentBinding> contextEnrichments,
            int rateLimitSeconds
    ) {
        this(
                context, ownerScope,
                ruleCode,
                ruleName,
                triggerKey,
                bizType,
                bizId,
                templateBindings,
                recipientStrategies,
                contextEnrichments,
                null,
                rateLimitSeconds, null
        );
    }

    public CreateMessageEventRuleCommand(
            SecurityContext context,
            MetadataScope ownerScope,
            String ruleCode,
            String ruleName,
            MessageTriggerKey triggerKey,
            String bizType,
            String bizId,
            List<TemplateBinding> templateBindings,
            List<RecipientStrategyBinding> recipientStrategies,
            int rateLimitSeconds
    ) {
        this(
                context, ownerScope,
                ruleCode,
                ruleName,
                triggerKey,
                bizType,
                bizId,
                templateBindings,
                recipientStrategies,
                List.of(),
                null,
                rateLimitSeconds, null
        );
    }
}
