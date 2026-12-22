package io.saasforge.notification.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.notification.application.context.NotificationContextEnrichmentBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Objects;

public record ValidateMessageEventRuleCommand(
        SecurityContext context,
        MetadataScope ownerScope,
        MessageTriggerKey triggerKey,
        String bizType,
        String bizId,
        List<TemplateBinding> templateBindings,
        List<RecipientStrategyBinding> recipientStrategies,
        List<NotificationContextEnrichmentBinding> contextEnrichments,
        String mqBindingCode
) {
    public ValidateMessageEventRuleCommand {
        java.util.Objects.requireNonNull(ownerScope, "ownerScope");
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(triggerKey, "triggerKey must not be null");
        templateBindings = templateBindings == null ? List.of() : List.copyOf(templateBindings);
        recipientStrategies = recipientStrategies == null ? List.of() : List.copyOf(recipientStrategies);
        contextEnrichments = contextEnrichments == null ? List.of() : List.copyOf(contextEnrichments);
    }
}
