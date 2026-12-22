package io.saasforge.notification.port;

import io.saasforge.notification.domain.RecipientType;

import java.util.Optional;

@FunctionalInterface
public interface SmsRecipientResolverPort {

    Optional<String> resolvePhoneNumber(
            Long tenantId,
            Long sourceAppId,
            RecipientType recipientType,
            String recipientId,
            String recipientAddressHash
    );
}
