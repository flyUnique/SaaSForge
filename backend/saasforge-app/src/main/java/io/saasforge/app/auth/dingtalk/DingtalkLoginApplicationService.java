package io.saasforge.app.auth.dingtalk;

import io.saasforge.app.auth.application.AdminLoginOutcome;
import io.saasforge.app.auth.application.SysUserLoginIssuanceService;
import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.external.ExternalLoginProvider;
import io.saasforge.app.auth.external.ExternalLoginStart;
import io.saasforge.app.auth.external.ExternalLoginEntry;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;

import java.net.URI;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.List;

public final class DingtalkLoginApplicationService implements ExternalLoginProvider {
    private final ExternalLoginAttemptService attempts;
    private final SysUserLoginIssuanceService issuance;
    private final DingtalkSsoPolicyRegistry policies;

    public DingtalkLoginApplicationService(ExternalLoginAttemptService attempts, SysUserLoginIssuanceService issuance,
            DingtalkSsoPolicyRegistry policies) {
        this.attempts = Objects.requireNonNull(attempts);
        this.issuance = Objects.requireNonNull(issuance);
        this.policies = Objects.requireNonNull(policies);
    }

    @Override
    public String code() {
        return "dingtalk";
    }

    @Override
    public String displayName() {
        return "钉钉登录";
    }

    @Override
    public boolean available(AppClientContext client) {
        return policies.find(client).isPresent();
    }

    @Override
    public boolean acceptsOrigin(AppClientContext client, String origin) {
        return origin != null && policies.entries(client.appContext().appId(), client.clientCode()).stream()
                .anyMatch(policy -> origin.equals(DingtalkSsoUris.origin(policy.frontendCallbackUri())));
    }

    @Override
    public Set<String> callbackQueryParameters() {
        return Set.of("access_token", "refresh_token", "token_prefix");
    }

    @Override
    public ExternalLoginStart start(AppClientContext client, String challenge) {
        var started = attempts.start(client, challenge);
        return new ExternalLoginStart(started.scanUri(), started.expiresAt());
    }

    @Override
    public List<ExternalLoginEntry> loginEntries(AppClientContext client) {
        return policies.entries(client.appContext().appId(), client.clientCode()).stream()
                .map(policy -> new ExternalLoginEntry(policy.loginEntryCode(), "钉钉 · " + policy.tenantCode(), policy.tenantCode()))
                .toList();
    }

    @Override
    public ExternalLoginStart start(AppClientContext client, String challenge, String loginEntryCode) {
        var started = attempts.start(client, challenge, loginEntryCode);
        return new ExternalLoginStart(started.scanUri(), started.expiresAt());
    }

    @Override
    public URI callback(String attemptCode, Map<String, String> parameters) {
        var accessToken = parameters.get("access_token");
        if (accessToken == null || accessToken.isBlank()) {
            throw new IllegalArgumentException("Missing provider callback credential");
        }
        try {
            return attempts.callback(attemptCode, accessToken);
        } catch (RuntimeException rejected) {
            // Verification transaction rolled back; terminal failure is stored separately. An already verified callback is left intact.
            attempts.failCallback(attemptCode);
            throw rejected;
        }
    }

    @Override
    public AdminLoginOutcome exchange(AppClientContext client, String code, String verifier) {
        var consumed = attempts.consume(client, code, verifier);
        var origin = SessionAuthenticationOrigin.externalIdentity(consumed.sourceKey().sourceCode(), consumed.externalIdentityId(), consumed.verifiedAuthenticationVersion());
        return issuance.completeForTenant(consumed.verifiedUserId(), client, consumed.tenantId(), origin, consumed.tokenExpiresAt());
    }
}
