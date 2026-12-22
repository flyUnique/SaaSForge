package io.saasforge.externalautomation.core;

import java.time.Instant;
import java.util.Objects;

public record ExternalAuthChallenge(
        Long sourceAppId,
        Long tenantId,
        Long challengeId,
        ExternalAccountOwner owner,
        Long externalSiteAccountId,
        Long jobId,
        CredentialIdentity credentialIdentity,
        String bizType,
        String bizId,
        ExternalAuthChallengeType type,
        ExternalAuthChallengeStatus status,
        Instant expiresAt,
        String checkpointCiphertext,
        String checkpointKeyVersion,
        String responseCiphertext,
        String responseKeyVersion,
        int attemptCount,
        Long answeredBy,
        String answeredByType,
        long versionNo,
        Instant createdAt,
        Instant updatedAt
) {
    public static ExternalAuthChallenge create(
            Long sourceAppId, Long tenantId, Long challengeId, ExternalAccountOwner owner, Long externalSiteAccountId, Long jobId, CredentialIdentity credentialIdentity,
            ExternalAuthChallengeType type, String checkpointCiphertext, String checkpointKeyVersion,
            Instant expiresAt, Instant now
    ) {
        return new ExternalAuthChallenge(sourceAppId, tenantId, challengeId, owner, externalSiteAccountId, jobId, credentialIdentity,
                null, null, Objects.requireNonNull(type, "type must not be null"), ExternalAuthChallengeStatus.PENDING,
                Objects.requireNonNull(expiresAt, "expiresAt must not be null"), checkpointCiphertext, checkpointKeyVersion,
                null, null, 0, null, null, 0L, Objects.requireNonNull(now, "now must not be null"), now);
    }

    public ExternalAuthChallenge {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        Objects.requireNonNull(challengeId, "challengeId must not be null");
        Objects.requireNonNull(owner, "owner must not be null");
        Objects.requireNonNull(externalSiteAccountId, "externalSiteAccountId must not be null");
        Objects.requireNonNull(jobId, "jobId must not be null");
        if(credentialIdentity==null && (status==ExternalAuthChallengeStatus.PENDING || status==ExternalAuthChallengeStatus.ANSWERED))throw new IllegalArgumentException("EXTERNAL_CHALLENGE_IDENTITY_REQUIRED");
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        requireCipherVersionPair(checkpointCiphertext, checkpointKeyVersion);
        requireCipherVersionPair(responseCiphertext, responseKeyVersion);
        if ((answeredBy == null) != (answeredByType == null) || (answeredBy != null && answeredBy <= 0)) {
            throw new IllegalArgumentException("answer actor requires explicit type and positive ID");
        }
        if (answeredByType != null && !java.util.Set.of("SYS_USER", "CUSTOMER").contains(answeredByType)) {
            throw new IllegalArgumentException("unsupported challenge answer actor type");
        }
        if (attemptCount < 0 || versionNo < 0) {
            throw new IllegalArgumentException("challenge counters must not be negative");
        }
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    public ExternalAuthChallenge answer(String ciphertext, String keyVersion, io.saasforge.security.SecurityActor actor, Instant now) {
        requirePending();
        if (!now.isBefore(expiresAt)) {
            throw new IllegalStateException("external auth challenge is expired");
        }
        return new ExternalAuthChallenge(sourceAppId, tenantId, challengeId, owner, externalSiteAccountId, jobId, credentialIdentity, bizType, bizId, type,
                ExternalAuthChallengeStatus.ANSWERED, expiresAt, checkpointCiphertext, checkpointKeyVersion, requireText(ciphertext), requireText(keyVersion), attemptCount + 1,
                Objects.requireNonNull(actor.actorId(), "answer actor ID must not be null"), actor.actorType().name(), versionNo, createdAt,
                Objects.requireNonNull(now, "now must not be null"));
    }

    public ExternalAuthChallenge consume(Instant now) {
        if (status != ExternalAuthChallengeStatus.ANSWERED) {
            throw new IllegalStateException("external auth challenge is not answered");
        }
        return new ExternalAuthChallenge(sourceAppId, tenantId, challengeId, owner, externalSiteAccountId, jobId, credentialIdentity, bizType, bizId, type,
                ExternalAuthChallengeStatus.CONSUMED, expiresAt, null, null, null, null, attemptCount, answeredBy, answeredByType, versionNo, createdAt,
                Objects.requireNonNull(now, "now must not be null"));
    }

    public ExternalAuthChallenge expire(Instant now) {
        if (status == ExternalAuthChallengeStatus.CONSUMED || status == ExternalAuthChallengeStatus.CANCELLED
                || status == ExternalAuthChallengeStatus.EXPIRED) {
            return this;
        }
        return new ExternalAuthChallenge(sourceAppId, tenantId, challengeId, owner, externalSiteAccountId, jobId, credentialIdentity, bizType, bizId, type,
                ExternalAuthChallengeStatus.EXPIRED, expiresAt, null, null, null, null, attemptCount, answeredBy, answeredByType, versionNo, createdAt,
                Objects.requireNonNull(now, "now must not be null"));
    }

    public ExternalAuthChallenge cancel(Instant now) {
        return new ExternalAuthChallenge(sourceAppId, tenantId, challengeId, owner, externalSiteAccountId, jobId, credentialIdentity, bizType, bizId, type,
                ExternalAuthChallengeStatus.CANCELLED, expiresAt, null, null, null, null, attemptCount, answeredBy, answeredByType, versionNo, createdAt,
                Objects.requireNonNull(now, "now must not be null"));
    }

    public boolean isExpiredAt(Instant now) {
        return !Objects.requireNonNull(now, "now must not be null").isBefore(expiresAt);
    }

    private void requirePending() {
        if (status != ExternalAuthChallengeStatus.PENDING) {
            throw new IllegalStateException("external auth challenge is not pending");
        }
    }

    private static void requireCipherVersionPair(String ciphertext, String keyVersion) {
        if ((ciphertext == null) != (keyVersion == null)
                || (keyVersion != null && keyVersion.isBlank())) {
            throw new IllegalArgumentException("challenge ciphertext requires its explicit key version");
        }
    }

    private static String requireText(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("external auth response must not be blank");
        }
        return value;
    }
}
