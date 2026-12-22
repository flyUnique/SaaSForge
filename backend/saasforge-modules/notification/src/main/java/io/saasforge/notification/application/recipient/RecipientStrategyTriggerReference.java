package io.saasforge.notification.application.recipient;

import io.saasforge.notification.domain.MessageTriggerKind;

public record RecipientStrategyTriggerReference(
        MessageTriggerKind kind,
        String code,
        Integer schemaVersion,
        String outcome
) {
}
