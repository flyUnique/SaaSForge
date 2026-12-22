package io.saasforge.verification.adapter.persistence.mybatis;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.verification.domain.VerificationChallenge;
import io.saasforge.verification.domain.VerificationChallengeStatus;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationGrant;
import io.saasforge.verification.domain.VerificationGrantStatus;
import io.saasforge.verification.domain.VerificationGrantType;
import io.saasforge.verification.domain.VerificationPurpose;
import io.saasforge.verification.domain.VerificationSubjectType;

import java.util.List;
import java.util.Set;

public final class VerificationEntityConverter {

    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private VerificationEntityConverter() {
    }

    public static VerificationGrantEntity toGrantEntity(VerificationGrant grant) {
        VerificationGrantEntity entity = new VerificationGrantEntity();
        entity.id = grant.id();
        entity.tenantId = grant.tenantId();
        entity.sourceAppId = grant.sourceAppId();
        entity.grantType = grant.grantType().name();
        entity.parentGrantId = grant.parentGrantId();
        entity.purpose = grant.purpose().value();
        entity.grantCodeHash = grant.grantCodeHash();
        entity.scopes = scopesToJson(grant.scopes());
        entity.status = grant.status().name();
        entity.expiresAt = grant.expiresAt();
        entity.usedAt = grant.usedAt();
        entity.revokedAt = grant.revokedAt();
        entity.issuedByType = grant.issuedByType();
        entity.issuedById = grant.issuedById();
        entity.createdAt = grant.createdAt();
        entity.updatedAt = grant.updatedAt();
        entity.versionNo = grant.versionNo();
        return entity;
    }

    public static VerificationGrant toGrant(VerificationGrantEntity entity) {
        return new VerificationGrant(
                entity.id,
                entity.tenantId,
                entity.sourceAppId,
                VerificationGrantType.valueOf(entity.grantType),
                entity.parentGrantId,
                VerificationPurpose.of(entity.purpose),
                entity.grantCodeHash,
                scopesFromJson(entity.scopes),
                VerificationGrantStatus.valueOf(entity.status),
                entity.expiresAt,
                entity.usedAt,
                entity.revokedAt,
                entity.issuedByType,
                entity.issuedById,
                entity.createdAt,
                entity.updatedAt,
                longValue(entity.versionNo)
        );
    }

    public static VerificationChallengeEntity toChallengeEntity(VerificationChallenge challenge) {
        VerificationChallengeEntity entity = new VerificationChallengeEntity();
        entity.id = challenge.id();
        entity.tenantId = challenge.tenantId();
        entity.sourceAppId = challenge.sourceAppId();
        entity.grantId = challenge.grantId();
        entity.channel = challenge.channel().name();
        entity.purpose = challenge.purpose().value();
        entity.subjectType = challenge.subjectType().name();
        entity.subjectId = challenge.subjectId();
        entity.bizType = challenge.bizType();
        entity.bizId = challenge.bizId();
        entity.recipientAddress = challenge.recipientAddress();
        entity.recipientNormalized = challenge.recipientNormalized();
        entity.recipientHash = challenge.recipientHash();
        entity.clientIpHash = challenge.clientIpHash();
        entity.deviceHash = challenge.deviceHash();
        entity.recipientMask = challenge.recipientMask();
        entity.codeHash = challenge.codeHash();
        entity.status = challenge.status().name();
        entity.expiresAt = challenge.expiresAt();
        entity.verifiedAt = challenge.verifiedAt();
        entity.consumedAt = challenge.consumedAt();
        entity.lockedAt = challenge.lockedAt();
        entity.sendCount = challenge.sendCount();
        entity.attemptCount = challenge.attemptCount();
        entity.lastSentAt = challenge.lastSentAt();
        entity.traceId = challenge.traceId();
        entity.createdAt = challenge.createdAt();
        entity.updatedAt = challenge.updatedAt();
        entity.versionNo = challenge.versionNo();
        return entity;
    }

    public static VerificationChallenge toChallenge(VerificationChallengeEntity entity) {
        return new VerificationChallenge(
                entity.id,
                entity.tenantId,
                entity.sourceAppId,
                entity.grantId,
                VerificationChannel.valueOf(entity.channel),
                VerificationPurpose.of(entity.purpose),
                VerificationSubjectType.valueOf(entity.subjectType),
                entity.subjectId,
                entity.bizType,
                entity.bizId,
                entity.recipientAddress,
                entity.recipientNormalized,
                entity.recipientHash,
                entity.clientIpHash,
                entity.deviceHash,
                entity.recipientMask,
                entity.codeHash,
                VerificationChallengeStatus.valueOf(entity.status),
                entity.expiresAt,
                entity.verifiedAt,
                entity.consumedAt,
                entity.lockedAt,
                intValue(entity.sendCount),
                intValue(entity.attemptCount),
                entity.lastSentAt,
                entity.traceId,
                entity.createdAt,
                entity.updatedAt,
                longValue(entity.versionNo)
        );
    }

    private static String scopesToJson(Set<String> scopes) {
        try {
            return JSON.writeValueAsString(scopes.stream().sorted().toList());
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("failed to serialize verification scopes", ex);
        }
    }

    private static Set<String> scopesFromJson(String scopes) {
        if (scopes == null || scopes.isBlank()) {
            return Set.of();
        }
        try {
            return Set.copyOf(JSON.readValue(scopes, STRING_LIST));
        } catch (JacksonException | IllegalArgumentException ex) {
            throw new IllegalArgumentException("failed to deserialize verification scopes", ex);
        }
    }

    private static int intValue(Integer value) {
        return value == null ? 0 : value;
    }

    private static long longValue(Long value) {
        return value == null ? 0L : value;
    }
}
