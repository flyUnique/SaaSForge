package io.saasforge.verification.port;

import io.saasforge.verification.domain.VerificationPurpose;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class VerificationSmsChallengeLockKeys {

    private VerificationSmsChallengeLockKeys() {
    }

    public static List<String> forChallengeDecision(
            Long tenantId,
            Long grantId,
            VerificationPurpose purpose,
            String recipientHash,
            String clientIpHash,
            String deviceHash
    ) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(purpose, "purpose must not be null");
        Objects.requireNonNull(recipientHash, "recipientHash must not be null");

        String prefix = "verification:sms:" + tenantId + ":" + purpose.value() + ":";
        List<String> lockKeys = new ArrayList<>();
        lockKeys.add(prefix + (grantId == null ? "subject:pre-auth" : "grant:" + grantId));
        lockKeys.add(prefix + "recipient:" + recipientHash);
        addIfPresent(lockKeys, prefix + "client-ip:", clientIpHash);
        addIfPresent(lockKeys, prefix + "device:", deviceHash);
        return lockKeys.stream().sorted().toList();
    }

    private static void addIfPresent(List<String> lockKeys, String prefix, String hash) {
        if (hash != null && !hash.isBlank()) {
            lockKeys.add(prefix + hash.trim());
        }
    }
}
