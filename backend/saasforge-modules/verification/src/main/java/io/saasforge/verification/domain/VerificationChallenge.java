package io.saasforge.verification.domain;

import java.time.Instant;
import java.util.Objects;

public record VerificationChallenge(
        Long id,
        Long tenantId,
        Long sourceAppId,
        Long grantId,
        VerificationChannel channel,
        VerificationPurpose purpose,
        VerificationSubjectType subjectType,
        String subjectId,
        String bizType,
        String bizId,
        String recipientAddress,
        String recipientNormalized,
        String recipientHash,
        String clientIpHash,
        String deviceHash,
        String recipientMask,
        String codeHash,
        VerificationChallengeStatus status,
        Instant expiresAt,
        Instant verifiedAt,
        Instant consumedAt,
        Instant lockedAt,
        int sendCount,
        int attemptCount,
        Instant lastSentAt,
        String traceId,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {
    public VerificationChallenge {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(channel, "channel must not be null");
        Objects.requireNonNull(purpose, "purpose must not be null");
        Objects.requireNonNull(subjectType, "subjectType must not be null");
        boolean secretRequired = status == VerificationChallengeStatus.PENDING
                || status == VerificationChallengeStatus.VERIFIED;
        recipientAddress = secretRequired
                ? requireText(recipientAddress, "recipientAddress", 320)
                : trimToNull(recipientAddress, 320, "recipientAddress");
        recipientNormalized = requireText(recipientNormalized, "recipientNormalized", 320);
        recipientHash = trimToNull(recipientHash, 128, "recipientHash");
        clientIpHash = trimToNull(clientIpHash, 128, "clientIpHash");
        deviceHash = trimToNull(deviceHash, 128, "deviceHash");
        recipientMask = requireText(recipientMask, "recipientMask", 320);
        codeHash = secretRequired
                ? requireText(codeHash, "codeHash", 256)
                : trimToNull(codeHash, 256, "codeHash");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (sendCount < 0 || attemptCount < 0 || versionNo < 0) {
            throw new IllegalArgumentException("counts and versionNo must not be negative");
        }
    }

    public static VerificationChallenge pending(
            Long id,
            Long tenantId,
            Long sourceAppId,
            Long grantId,
            VerificationChannel channel,
            VerificationPurpose purpose,
            VerificationSubjectType subjectType,
            String subjectId,
            String bizType,
            String bizId,
            String recipientAddress,
            String recipientNormalized,
            String recipientHash,
            String recipientMask,
            String codeHash,
            Instant expiresAt,
            String traceId,
            Instant now
    ) {
        return pending(
                id, tenantId, sourceAppId, grantId, channel, purpose, subjectType, subjectId, bizType, bizId,
                recipientAddress, recipientNormalized, recipientHash, null, null, recipientMask, codeHash, expiresAt,
                traceId, now
        );
    }

    public static VerificationChallenge pending(
            Long id,
            Long tenantId,
            Long sourceAppId,
            Long grantId,
            VerificationChannel channel,
            VerificationPurpose purpose,
            VerificationSubjectType subjectType,
            String subjectId,
            String bizType,
            String bizId,
            String recipientAddress,
            String recipientNormalized,
            String recipientHash,
            String clientIpHash,
            String deviceHash,
            String recipientMask,
            String codeHash,
            Instant expiresAt,
            String traceId,
            Instant now
    ) {
        return new VerificationChallenge(
                id,
                tenantId,
                sourceAppId,
                grantId,
                channel,
                purpose,
                subjectType,
                subjectId,
                bizType,
                bizId,
                recipientAddress,
                recipientNormalized,
                recipientHash,
                clientIpHash,
                deviceHash,
                recipientMask,
                codeHash,
                VerificationChallengeStatus.PENDING,
                expiresAt,
                null,
                null,
                null,
                1,
                0,
                now,
                traceId,
                now,
                now,
                0
        );
    }

    public boolean expiredAt(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        return !now.isBefore(expiresAt);
    }

    public VerificationChallenge recordFailedAttempt(int maxAttempts, Instant now) {
        if (status != VerificationChallengeStatus.PENDING) {
            throw new IllegalStateException("challenge is not pending");
        }
        if (maxAttempts <= 0) {
            throw new IllegalArgumentException("maxAttempts must be positive");
        }
        int nextAttempts = attemptCount + 1;
        VerificationChallengeStatus nextStatus = nextAttempts >= maxAttempts
                ? VerificationChallengeStatus.LOCKED
                : VerificationChallengeStatus.PENDING;
        Instant nextLockedAt = nextStatus == VerificationChallengeStatus.LOCKED ? now : lockedAt;
        return copy(nextStatus, verifiedAt, consumedAt, nextLockedAt, sendCount, nextAttempts, lastSentAt, now);
    }

    public VerificationChallenge resent(String nextCodeHash, Instant nextExpiresAt, Instant now) {
        if (status != VerificationChallengeStatus.PENDING) {
            throw new IllegalStateException("challenge is not pending");
        }
        String normalizedCodeHash = requireText(nextCodeHash, "codeHash", 256);
        Objects.requireNonNull(nextExpiresAt, "nextExpiresAt must not be null");
        Objects.requireNonNull(now, "now must not be null");
        return new VerificationChallenge(
                id, tenantId, sourceAppId, grantId, channel, purpose, subjectType, subjectId, bizType, bizId,
                recipientAddress, recipientNormalized, recipientHash, clientIpHash, deviceHash, recipientMask,
                normalizedCodeHash, status, nextExpiresAt, verifiedAt, consumedAt, lockedAt,
                sendCount + 1, attemptCount, now, traceId, createdAt, now, versionNo + 1
        );
    }

    public VerificationChallenge markVerified(Instant now) {
        if (status != VerificationChallengeStatus.PENDING) {
            throw new IllegalStateException("challenge is not pending");
        }
        if (expiredAt(now)) {
            throw new IllegalStateException("challenge is expired");
        }
        return copy(
                VerificationChallengeStatus.VERIFIED,
                now,
                consumedAt,
                lockedAt,
                sendCount,
                attemptCount,
                lastSentAt,
                now
        );
    }

    public VerificationChallenge markConsumed(Instant now) {
        if (status != VerificationChallengeStatus.VERIFIED
                && (status != VerificationChallengeStatus.EXPIRED || verifiedAt == null)) {
            throw new IllegalStateException("challenge is not verified");
        }
        return copy(
                VerificationChallengeStatus.CONSUMED,
                verifiedAt,
                now,
                lockedAt,
                sendCount,
                attemptCount,
                lastSentAt,
                now
        );
    }

    public VerificationChallenge markExpired(Instant now) {
        if (status != VerificationChallengeStatus.PENDING && status != VerificationChallengeStatus.VERIFIED) {
            throw new IllegalStateException("challenge is not pending or verified");
        }
        return copy(
                VerificationChallengeStatus.EXPIRED,
                verifiedAt,
                consumedAt,
                lockedAt,
                sendCount,
                attemptCount,
                lastSentAt,
                now
        );
    }

    public VerificationChallenge markCancelled(Instant now) {
        return copy(
                VerificationChallengeStatus.CANCELLED,
                verifiedAt,
                consumedAt,
                lockedAt,
                sendCount,
                attemptCount,
                lastSentAt,
                now
        );
    }

    private VerificationChallenge copy(
            VerificationChallengeStatus nextStatus,
            Instant nextVerifiedAt,
            Instant nextConsumedAt,
            Instant nextLockedAt,
            int nextSendCount,
            int nextAttemptCount,
            Instant nextLastSentAt,
            Instant now
    ) {
        return new VerificationChallenge(
                id,
                tenantId,
                sourceAppId,
                grantId,
                channel,
                purpose,
                subjectType,
                subjectId,
                bizType,
                bizId,
                recipientAddress,
                recipientNormalized,
                recipientHash,
                clientIpHash,
                deviceHash,
                recipientMask,
                codeHash,
                nextStatus,
                expiresAt,
                nextVerifiedAt,
                nextConsumedAt,
                nextLockedAt,
                nextSendCount,
                nextAttemptCount,
                nextLastSentAt,
                traceId,
                createdAt,
                now,
                versionNo + 1
        );
    }

    private static String requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        String normalized = value.trim();
        if (normalized.length() > maxLength) {
            throw new IllegalArgumentException(field + " must not exceed " + maxLength + " characters");
        }
        return normalized;
    }

    private static String trimToNull(String value, int maxLength, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim();
        if (normalized.length() > maxLength) {
            throw new IllegalArgumentException(field + " must not exceed " + maxLength + " characters");
        }
        return normalized;
    }
}
