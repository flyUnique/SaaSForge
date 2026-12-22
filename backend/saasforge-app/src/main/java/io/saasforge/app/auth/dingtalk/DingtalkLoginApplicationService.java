package io.saasforge.app.auth.dingtalk;
import io.saasforge.app.auth.application.AdminLoginOutcome;
import io.saasforge.app.auth.application.SysUserLoginIssuanceService;
import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import java.net.URI;
import java.util.Objects;
public final class DingtalkLoginApplicationService {
    private final ExternalLoginAttemptService attempts;
    private final SysUserLoginIssuanceService issuance;
    public DingtalkLoginApplicationService(ExternalLoginAttemptService attempts, SysUserLoginIssuanceService issuance) {
        this.attempts = Objects.requireNonNull(attempts); this.issuance = Objects.requireNonNull(issuance);
    }
    public StartedExternalLogin start(AppClientContext client, String challenge) { return attempts.start(client, challenge); }
    public URI callback(String attemptCode, String accessToken) {
        try { return attempts.callback(attemptCode, accessToken); }
        catch (RuntimeException rejected) {
            // Verification transaction rolled back; terminal failure is stored separately. An already verified callback is left intact.
            attempts.failCallback(attemptCode);
            throw rejected;
        }
    }
    public AdminLoginOutcome exchange(AppClientContext client, String code, String verifier) {
        var consumed = attempts.consume(client, code, verifier);
        var origin = SessionAuthenticationOrigin.externalIdentity(consumed.sourceKey().sourceCode(), consumed.externalIdentityId(), consumed.verifiedAuthenticationVersion());
        return issuance.complete(consumed.verifiedUserId(), client, origin, consumed.tokenExpiresAt());
    }
}
