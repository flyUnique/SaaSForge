package io.saasforge.verification.adapter.notification;

import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.EmailRecipientResolverPort;
import io.saasforge.verification.domain.VerificationChallenge;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.port.VerificationRepository;

import java.util.Objects;
import java.util.Optional;

public class VerificationEmailRecipientResolver implements EmailRecipientResolverPort {

    private final VerificationRepository repository;

    public VerificationEmailRecipientResolver(VerificationRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    @Override
    public Optional<String> resolveEmailAddress(
            Long tenantId,
            Long sourceAppId,
            RecipientType recipientType,
            String recipientId,
            String recipientAddressHash
    ) {
        if (tenantId == null || sourceAppId == null || recipientType != RecipientType.EMAIL_ADDRESS
                || recipientId == null || recipientId.isBlank()
                || recipientAddressHash == null || recipientAddressHash.isBlank()) {
            return Optional.empty();
        }
        Long challengeId = parseLong(recipientId);
        if (challengeId == null) {
            return Optional.empty();
        }
        return repository.findChallengeById(tenantId, challengeId)
                .filter(challenge -> Objects.equals(challenge.sourceAppId(), sourceAppId))
                .filter(challenge -> challenge.channel() == VerificationChannel.EMAIL)
                .filter(challenge -> Objects.equals(challenge.recipientHash(), recipientAddressHash))
                .map(VerificationChallenge::recipientAddress);
    }

    private static Long parseLong(String value) {
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException exception) {
            return null;
        }
    }
}
