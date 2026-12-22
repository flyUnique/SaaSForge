package io.saasforge.app.auth.dingtalk;

import io.saasforge.app.auth.token.AuthTokenException;
import io.saasforge.app.auth.external.ExternalLoginPolicy;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import java.time.Instant;
import java.util.Objects;

public record ExternalLoginAttempt(Long id, Long sourceAppId, Long tenantId, String clientCode, DirectorySourceKey sourceKey,
        String attemptCode, String challengeDigest, Status status, String requestReference, Instant requestedAt,
        Instant expiresAt, Long externalIdentityId, Long verifiedUserId, Long verifiedAuthenticationVersion,
        Instant verifiedAt, Instant tokenExpiresAt, String exchangeDigest, Instant exchangeExpiresAt,
        Instant consumedAt, String failureCode, long versionNo) {
    public enum Status { CREATED, TOKEN_VERIFIED, CONSUMED, FAILED }
    public ExternalLoginAttempt {
        Objects.requireNonNull(sourceKey); Objects.requireNonNull(status); Objects.requireNonNull(requestedAt); Objects.requireNonNull(expiresAt);
        if (id == null || id <= 0 || sourceAppId == null || sourceAppId <= 0 || tenantId == null || tenantId <= 0
                || clientCode == null || clientCode.isBlank()
                || attemptCode == null || !attemptCode.matches("[A-Za-z0-9_-]{43}")
                || challengeDigest == null || !challengeDigest.matches("[0-9a-f]{64}") || requestReference == null || requestReference.isBlank()
                || !requestedAt.isBefore(expiresAt) || expiresAt.isAfter(requestedAt.plusSeconds(600)) || versionNo < 0
                || (status == Status.CONSUMED) != (consumedAt != null)) { throw new IllegalArgumentException("Invalid external login attempt"); }
    }
    public static ExternalLoginAttempt created(Long id, DingtalkSsoPolicy policy, String code, String challenge, Instant now) {
        return created(id, policy, code, challenge, "dingtalk-start:" + id, now);
    }
    public static ExternalLoginAttempt created(Long id, ExternalLoginPolicy policy, String code, String challenge,
            String requestReference, Instant now) {
        return new ExternalLoginAttempt(id, policy.appId(), policy.tenantId(), policy.clientCode(), policy.sourceKey(), code, challenge, Status.CREATED,
                requestReference, now, now.plusSeconds(600), null, null, null, null, null, null, null, null, null, 0L);
    }
    public ExternalLoginAttempt verified(Long identityId, Long userId, long authenticationVersion, Instant tokenExpiry,
            String digest, Instant now) {
        require(Status.CREATED, now);
        Instant exchangeExpiry = now.plusSeconds(60);
        if (expiresAt.isBefore(exchangeExpiry)) { exchangeExpiry = expiresAt; }
        if (tokenExpiry.isBefore(exchangeExpiry)) { exchangeExpiry = tokenExpiry; }
        if (!now.isBefore(exchangeExpiry)) { throw invalid(); }
        return new ExternalLoginAttempt(id, sourceAppId, tenantId, clientCode, sourceKey, attemptCode, challengeDigest, Status.TOKEN_VERIFIED,
                requestReference, requestedAt, expiresAt, identityId, userId, authenticationVersion, now, tokenExpiry,
                digest, exchangeExpiry, null, null, versionNo + 1);
    }
    public ExternalLoginAttempt consume(Instant now) {
        require(Status.TOKEN_VERIFIED, now);
        if (exchangeExpiresAt == null || !now.isBefore(exchangeExpiresAt) || !now.isBefore(tokenExpiresAt)) { throw invalid(); }
        return new ExternalLoginAttempt(id, sourceAppId, tenantId, clientCode, sourceKey, attemptCode, challengeDigest, Status.CONSUMED,
                requestReference, requestedAt, expiresAt, externalIdentityId, verifiedUserId, verifiedAuthenticationVersion,
                verifiedAt, tokenExpiresAt, exchangeDigest, exchangeExpiresAt, now, null, versionNo + 1);
    }
    public ExternalLoginAttempt failed(String code) {
        if (status == Status.CONSUMED || status == Status.FAILED) { throw invalid(); }
        return new ExternalLoginAttempt(id, sourceAppId, tenantId, clientCode, sourceKey, attemptCode, challengeDigest, Status.FAILED,
                requestReference, requestedAt, expiresAt, externalIdentityId, verifiedUserId, verifiedAuthenticationVersion,
                verifiedAt, tokenExpiresAt, exchangeDigest, exchangeExpiresAt, null, code, versionNo + 1);
    }
    private void require(Status expected, Instant now) {
        if (status != expected || !now.isBefore(expiresAt)) { throw invalid(); }
    }
    private static AuthTokenException invalid() { return new AuthTokenException("External login attempt expired or already used"); }
}
