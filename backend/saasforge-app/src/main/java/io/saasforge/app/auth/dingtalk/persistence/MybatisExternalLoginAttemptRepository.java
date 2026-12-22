package io.saasforge.app.auth.dingtalk.persistence;
import io.saasforge.app.auth.dingtalk.ExternalLoginAttempt;
import io.saasforge.app.auth.dingtalk.ExternalLoginAttemptRepository;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import java.util.Optional;
import java.util.Objects;
public final class MybatisExternalLoginAttemptRepository implements ExternalLoginAttemptRepository {
    private final ExternalLoginAttemptMapper mapper;
    public MybatisExternalLoginAttemptRepository(ExternalLoginAttemptMapper mapper) { this.mapper = Objects.requireNonNull(mapper); }
    public void insert(ExternalLoginAttempt attempt) {
        if (attempt.versionNo() != 0) { throw new IllegalArgumentException("New external attempt version"); }
        mapper.insert(entity(attempt));
    }
    public boolean update(ExternalLoginAttempt attempt, long version) {
        if (attempt.versionNo() != version + 1) { throw new IllegalArgumentException("External attempt CAS version must advance once"); }
        return mapper.updateVersion(entity(attempt), version) == 1;
    }
    public Optional<ExternalLoginAttempt> lockByAttemptCode(String code) {
        return Optional.ofNullable(mapper.lockAttempt(code)).map(MybatisExternalLoginAttemptRepository::domain);
    }
    public Optional<ExternalLoginAttempt> lockExchangeScoped(Long app, String client, String digest) {
        if (app == null || app <= 0 || client == null || client.isBlank()) { throw new IllegalArgumentException("Explicit exchange App/client required"); }
        return Optional.ofNullable(mapper.lockExchange(app, client, digest)).map(MybatisExternalLoginAttemptRepository::domain);
    }
    private static ExternalLoginAttemptEntity entity(ExternalLoginAttempt attempt) {
        var row = new ExternalLoginAttemptEntity();
        row.setId(attempt.id());
        row.setSourceAppId(attempt.sourceAppId());
        row.setTenantId(attempt.tenantId());
        row.setClientCode(attempt.clientCode());
        row.setSourceCode(attempt.sourceKey().sourceCode());
        row.setEnterpriseNamespace(attempt.sourceKey().enterpriseNamespace());
        row.setAttemptCode(attempt.attemptCode());
        row.setChallengeDigest(attempt.challengeDigest());
        row.setStatus(attempt.status().name());
        row.setRequestReference(attempt.requestReference());
        row.setRequestedAt(attempt.requestedAt());
        row.setExpiresAt(attempt.expiresAt());
        row.setExternalIdentityId(attempt.externalIdentityId());
        row.setVerifiedUserId(attempt.verifiedUserId());
        row.setVerifiedAuthenticationVersion(attempt.verifiedAuthenticationVersion());
        row.setVerifiedAt(attempt.verifiedAt());
        row.setTokenExpiresAt(attempt.tokenExpiresAt());
        row.setExchangeDigest(attempt.exchangeDigest());
        row.setExchangeExpiresAt(attempt.exchangeExpiresAt());
        row.setConsumedAt(attempt.consumedAt());
        row.setFailureCode(attempt.failureCode());
        row.setVersionNo(attempt.versionNo());
        return row;
    }
    private static ExternalLoginAttempt domain(ExternalLoginAttemptEntity row) {
        return new ExternalLoginAttempt(row.getId(), row.getSourceAppId(), row.getTenantId(), row.getClientCode(),
                new DirectorySourceKey(row.getSourceCode(), row.getEnterpriseNamespace()), row.getAttemptCode(), row.getChallengeDigest(),
                ExternalLoginAttempt.Status.valueOf(row.getStatus()), row.getRequestReference(), row.getRequestedAt(), row.getExpiresAt(),
                row.getExternalIdentityId(), row.getVerifiedUserId(), row.getVerifiedAuthenticationVersion(), row.getVerifiedAt(), row.getTokenExpiresAt(),
                row.getExchangeDigest(), row.getExchangeExpiresAt(), row.getConsumedAt(), row.getFailureCode(), row.getVersionNo());
    }
}
