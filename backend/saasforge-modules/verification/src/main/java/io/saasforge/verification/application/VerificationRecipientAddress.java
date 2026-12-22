package io.saasforge.verification.application;

import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.port.VerificationCodeHasher;
import io.saasforge.verification.port.VerificationEmailNormalizer;

import java.util.function.Function;

public record VerificationRecipientAddress(
        VerificationChannel channel,
        String address,
        String normalized,
        String hash,
        String mask
) {

    public static VerificationRecipientAddress email(
            String rawAddress,
            VerificationEmailNormalizer normalizer,
            Function<String, String> masker,
            VerificationCodeHasher hasher
    ) {
        String normalized = normalizer.normalize(rawAddress);
        if (normalized == null || normalized.isBlank()) {
            throw VerificationException.emailInvalid();
        }
        String mask = masker.apply(normalized);
        if (mask == null || mask.isBlank()) {
            throw VerificationException.emailInvalid();
        }
        return new VerificationRecipientAddress(
                VerificationChannel.EMAIL,
                normalized,
                normalized,
                hasher.hash("verification-recipient:" + normalized),
                mask.trim()
        );
    }
}
