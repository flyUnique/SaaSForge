package io.saasforge.app.auth.dingtalk;

import io.saasforge.app.auth.adapter.IamExternalSessionAuthority;
import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.external.ExternalLoginPolicy;
import io.saasforge.app.auth.external.ExternalLoginPolicyResolver;
import io.saasforge.app.auth.external.ExternalLoginVerifiedIdentity;
import io.saasforge.app.auth.token.AuthTokenException;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.iam.core.directory.IamExternalIdentity;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import io.saasforge.security.AppContextResolver;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Objects;
import java.util.function.Supplier;

public class ExternalLoginAttemptService {
    private final ExternalLoginAttemptRepository attempts;
    private final ExternalIdentityRepository identities;
    private final DingtalkSsoPolicyRegistry dingtalkPolicies;
    private final ExternalLoginPolicyResolver policies;
    private final DingtalkSsoTokenDecoder decoder;
    private final IamExternalSessionAuthority authority;
    private final AppContextResolver apps;
    private final Supplier<Long> ids;
    private final Supplier<String> codes;
    private final Clock clock;

    public ExternalLoginAttemptService(ExternalLoginAttemptRepository attempts, ExternalIdentityRepository identities,
            DingtalkSsoPolicyRegistry dingtalkPolicies, ExternalLoginPolicyResolver policies,
            DingtalkSsoTokenDecoder decoder, IamExternalSessionAuthority authority, AppContextResolver apps,
            Supplier<Long> ids, Supplier<String> codes, Clock clock) {
        this.attempts = Objects.requireNonNull(attempts);
        this.identities = Objects.requireNonNull(identities);
        this.dingtalkPolicies = Objects.requireNonNull(dingtalkPolicies);
        this.policies = Objects.requireNonNull(policies);
        this.decoder = Objects.requireNonNull(decoder);
        this.authority = Objects.requireNonNull(authority);
        this.apps = Objects.requireNonNull(apps);
        this.ids = Objects.requireNonNull(ids);
        this.codes = Objects.requireNonNull(codes);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional
    public StartedExternalLogin start(AppClientContext client, String challenge) {
        return start(client, challenge, null);
    }

    @Transactional
    public StartedExternalLogin start(AppClientContext client, String challenge, String loginEntryCode) {
        var policy = dingtalkPolicies.require(client, loginEntryCode);
        var attempt = create(client, challenge, policy, "dingtalk-start");
        URI callback = policy.callbackBaseUri().resolve("api/v1/auth/external/dingtalk/callback/" + attempt.attemptCode());
        var base = policy.scanPageUri();
        String fragment = base.getRawFragment() == null ? "" : "#" + base.getRawFragment();
        String withoutFragment = base.toASCIIString().split("#", 2)[0];
        URI scan = URI.create(withoutFragment + "?url=" + encoded(callback.toASCIIString()) + "&channel="
                + encoded(policy.channel()) + "&appid=" + encoded(policy.externalAppId()) + fragment);
        return new StartedExternalLogin(scan, attempt.expiresAt());
    }

    @Transactional
    public ExternalLoginAttempt create(AppClientContext client, String challenge, ExternalLoginPolicy policy,
            String requestReferencePrefix) {
        if (!policy.appId().equals(client.appContext().appId()) || !policy.clientCode().equals(client.clientCode())
                || requestReferencePrefix == null || requestReferencePrefix.isBlank()) {
            throw invalid();
        }
        var id = ids.get();
        var attempt = ExternalLoginAttempt.created(id, policy, opaqueCode(), challenge,
                requestReferencePrefix + ":" + id, clock.instant());
        attempts.insert(attempt);
        return attempt;
    }

    @Transactional(readOnly = true)
    public ExternalLoginPolicy policyForAttempt(String attemptCode) {
        requireOpaque(attemptCode);
        var attempt = attempts.lockByAttemptCode(attemptCode).orElseThrow(ExternalLoginAttemptService::invalid);
        return policies.require(attempt.sourceAppId(), attempt.tenantId(), attempt.clientCode(), attempt.sourceKey());
    }

    @Transactional
    public URI callback(String attemptCode, String accessToken) {
        var decoded = decoder.decode(accessToken, (DingtalkSsoPolicy) policyForAttempt(attemptCode));
        return callback(attemptCode,
                new ExternalLoginVerifiedIdentity(decoded.sourceKey(), decoded.externalUuid(), decoded.expiresAt()),
                "DINGTALK_CALLBACK_FAILED");
    }

    @Transactional
    public URI callback(String attemptCode, ExternalLoginVerifiedIdentity verified, String failureCode) {
        requireOpaque(attemptCode);
        var attempt = attempts.lockByAttemptCode(attemptCode).orElseThrow(ExternalLoginAttemptService::invalid);
        if (attempt.status() != ExternalLoginAttempt.Status.CREATED || !clock.instant().isBefore(attempt.expiresAt())) {
            throw invalid();
        }
        var policy = policies.require(attempt.sourceAppId(), attempt.tenantId(), attempt.clientCode(), attempt.sourceKey());
        if (!policy.sourceKey().equals(verified.sourceKey())) {
            throw invalid();
        }
        var identity = identities.findByKey(attempt.tenantId(), verified.sourceKey(), verified.externalUuid()).orElseThrow(() ->
                new AuthTokenException("External login identity has not been provisioned"));
        if (identity.status() != IamExternalIdentity.Status.ACTIVE || identity.userId() == null) {
            throw invalid();
        }
        var origin = SessionAuthenticationOrigin.externalIdentity(identity.sourceKey().sourceCode(),
                identity.identityId(), identity.authenticationVersion());
        authority.requireIdentityCurrent(origin, identity.userId(), apps.requireAppContext(attempt.sourceAppId()), attempt.clientCode(),
                identity.tenantId());
        String code = opaqueCode();
        var next = attempt.verified(identity.identityId(), identity.userId(), identity.authenticationVersion(),
                verified.expiresAt(), digest(code), clock.instant());
        update(attempt, next);
        return URI.create(policy.frontendCallbackUri().toASCIIString() + "?code=" + encoded(code));
    }

    /** Consume commits before token issuance. A crash or failed grant requires a fresh browser attempt, never a replay. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ExternalLoginAttempt consume(AppClientContext client, String code, String browserVerifier) {
        requireOpaque(code);
        requireOpaque(browserVerifier);
        var attempt = attempts.lockExchangeScoped(client.appContext().appId(), client.clientCode(), digest(code))
                .orElseThrow(ExternalLoginAttemptService::invalid);
        if (!constantTime(attempt.challengeDigest(), digest(browserVerifier))) {
            throw invalid();
        }
        var policy = policies.require(attempt.sourceAppId(), attempt.tenantId(), attempt.clientCode(), attempt.sourceKey());
        if (!policy.sourceKey().equals(attempt.sourceKey())) {
            throw invalid();
        }
        var next = attempt.consume(clock.instant());
        update(attempt, next);
        return next;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failCallback(String attemptCode) {
        failCallback(attemptCode, "DINGTALK_CALLBACK_FAILED");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failCallback(String attemptCode, String failureCode) {
        requireOpaque(attemptCode);
        var existing = attempts.lockByAttemptCode(attemptCode);
        if (existing.isPresent() && existing.orElseThrow().status() == ExternalLoginAttempt.Status.CREATED) {
            var attempt = existing.orElseThrow();
            update(attempt, attempt.failed(failureCode));
        }
    }

    private void update(ExternalLoginAttempt previous, ExternalLoginAttempt next) {
        if (!attempts.update(next, previous.versionNo())) {
            throw invalid();
        }
    }

    private String opaqueCode() {
        var code = codes.get();
        requireOpaque(code);
        return code;
    }

    private static void requireOpaque(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{43}")) {
            throw invalid();
        }
    }

    private static String digest(String value) {
        return Sha256Digests.bytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String encoded(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static boolean constantTime(String expected, String actual) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), actual.getBytes(StandardCharsets.US_ASCII));
    }


    private static AuthTokenException invalid() {
        return new AuthTokenException("扫码登录已过期、已使用或浏览器校验失败，请重新登录");
    }
}
