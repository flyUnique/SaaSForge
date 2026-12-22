package io.saasforge.app.auth.wecom;

import io.saasforge.app.auth.application.AdminLoginOutcome;
import io.saasforge.app.auth.application.SysUserLoginIssuanceService;
import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.dingtalk.ExternalLoginAttempt;
import io.saasforge.app.auth.dingtalk.ExternalLoginAttemptService;
import io.saasforge.app.auth.external.ExternalLoginPolicy;
import io.saasforge.app.auth.external.ExternalLoginProvider;
import io.saasforge.app.auth.external.ExternalLoginStart;
import io.saasforge.app.auth.external.ExternalLoginEntry;
import io.saasforge.app.auth.external.ExternalLoginUris;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;

import java.net.URI;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.List;

public final class WecomLoginApplicationService implements ExternalLoginProvider {
    private final ExternalLoginAttemptService attempts;
    private final SysUserLoginIssuanceService issuance;
    private final WecomSsoPolicyRegistry policies;
    private final WecomLoginGateway gateway;

    public WecomLoginApplicationService(ExternalLoginAttemptService attempts, SysUserLoginIssuanceService issuance,
            WecomSsoPolicyRegistry policies, WecomLoginGateway gateway) {
        this.attempts = Objects.requireNonNull(attempts);
        this.issuance = Objects.requireNonNull(issuance);
        this.policies = Objects.requireNonNull(policies);
        this.gateway = Objects.requireNonNull(gateway);
    }

    @Override public String code() { return "wecom"; }
    @Override public String displayName() { return "企业微信登录"; }
    @Override public boolean available(AppClientContext client) { return policies.find(client).isPresent(); }
    @Override public boolean acceptsOrigin(AppClientContext client, String origin) {
        return origin != null && policies.find(client)
                .map(policy -> origin.equals(ExternalLoginUris.origin(policy.frontendCallbackUri())))
                .orElse(false);
    }
    @Override public Set<String> callbackQueryParameters() { return Set.of("code", "state"); }

    @Override
    public ExternalLoginStart start(AppClientContext client, String challengeDigest) {
        var policy = policies.require(client);
        return start(client, challengeDigest, policy.loginEntryCode());
    }

    @Override
    public List<ExternalLoginEntry> loginEntries(AppClientContext client) {
        return policies.entries(client.appContext().appId(), client.clientCode()).stream()
                .map(policy -> new ExternalLoginEntry(policy.loginEntryCode(), "企业微信 · " + policy.tenantCode(), policy.tenantCode()))
                .toList();
    }

    @Override
    public ExternalLoginStart start(AppClientContext client, String challengeDigest, String loginEntryCode) {
        var policy = policies.require(client, loginEntryCode);
        ExternalLoginAttempt attempt = attempts.create(client, challengeDigest, policy, "wecom-start");
        return new ExternalLoginStart(policy.authorizationUri(attempt.attemptCode()), attempt.expiresAt());
    }

    @Override
    public URI callback(String attemptCode, Map<String, String> parameters) {
        String code = parameters.get("code");
        String state = parameters.get("state");
        if (code == null || code.isBlank() || state == null || !attemptCode.equals(state)) {
            throw new IllegalArgumentException("Invalid Enterprise WeChat callback");
        }
        try {
            ExternalLoginPolicy policy = attempts.policyForAttempt(attemptCode);
            if (!(policy instanceof WecomSsoPolicy wecomPolicy)) {
                throw new IllegalArgumentException("Invalid Enterprise WeChat login policy");
            }
            var verified = gateway.resolve(wecomPolicy, code);
            return attempts.callback(attemptCode, verified, "WECOM_CALLBACK_FAILED");
        } catch (RuntimeException rejected) {
            attempts.failCallback(attemptCode, "WECOM_CALLBACK_FAILED");
            throw rejected;
        }
    }

    @Override
    public AdminLoginOutcome exchange(AppClientContext client, String code, String verifier) {
        var consumed = attempts.consume(client, code, verifier);
        var origin = SessionAuthenticationOrigin.externalIdentity(consumed.sourceKey().sourceCode(),
                consumed.externalIdentityId(), consumed.verifiedAuthenticationVersion());
        return issuance.completeForTenant(consumed.verifiedUserId(), client, consumed.tenantId(), origin, consumed.tokenExpiresAt());
    }
}
