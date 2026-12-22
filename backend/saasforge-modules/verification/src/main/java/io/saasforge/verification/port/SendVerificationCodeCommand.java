package io.saasforge.verification.port;

import io.saasforge.security.SecurityContext;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationPurpose;

import java.util.Map;
import java.util.Objects;

public record SendVerificationCodeCommand(
        SecurityContext context,
        Long challengeId,
        VerificationChannel channel,
        VerificationPurpose purpose,
        String recipientAddress,
        String recipientNormalized,
        String recipientHash,
        String recipientMask,
        String code,
        int sendSequence,
        Map<String, String> variables,
        String bizType,
        String bizId,
        java.time.Instant expiresAt
) {
    public SendVerificationCodeCommand {
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(challengeId, "challengeId must not be null");
        Objects.requireNonNull(channel, "channel must not be null");
        Objects.requireNonNull(purpose, "purpose must not be null");
        recipientAddress = requireText(recipientAddress, "recipientAddress must not be blank");
        recipientNormalized = requireText(recipientNormalized, "recipientNormalized must not be blank");
        recipientHash = requireText(recipientHash, "recipientHash must not be blank");
        recipientMask = requireText(recipientMask, "recipientMask must not be blank");
        code = requireText(code, "code must not be blank");
        if (sendSequence < 1) {
            throw new IllegalArgumentException("sendSequence must be positive");
        }
        variables = Map.copyOf(Objects.requireNonNull(variables, "variables must not be null"));
    }

    private static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }
}
