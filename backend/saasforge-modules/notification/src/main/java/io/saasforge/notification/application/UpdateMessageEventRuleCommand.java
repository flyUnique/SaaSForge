package io.saasforge.notification.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.notification.application.context.NotificationContextEnrichmentBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.security.SecurityContext;

import java.util.List;

public record UpdateMessageEventRuleCommand(
        SecurityContext context,
        MetadataScope ownerScope,
        Long ruleId,
        String ruleName,
        MessageTriggerKey triggerKey,
        String bizType,
        String bizId,
        List<TemplateBinding> templateBindings,
        List<RecipientStrategyBinding> recipientStrategies,
        List<NotificationContextEnrichmentBinding> contextEnrichments,
        Integer priority,
        int rateLimitSeconds,
        long expectedPublicationVersion,
        String mqBindingCode
) {
    public UpdateMessageEventRuleCommand { mqBindingCode = io.saasforge.notification.domain.NotificationMqTargetCode.optional(mqBindingCode);
        java.util.Objects.requireNonNull(ownerScope, "ownerScope");
        if (expectedPublicationVersion < 1) throw new IllegalArgumentException("Positive publication version required");
    }
}
