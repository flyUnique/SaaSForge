package io.saasforge.notification.port;

import io.saasforge.notification.domain.RecipientType;

import java.util.Optional;

@FunctionalInterface
public interface EmailRecipientResolverPort {

    Optional<String> resolveEmailAddress(
            Long tenantId,
            Long sourceAppId,
            RecipientType recipientType,
            String recipientId,
            String recipientAddressHash
    );
}
