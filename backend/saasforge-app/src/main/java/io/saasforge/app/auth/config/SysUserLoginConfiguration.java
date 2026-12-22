package io.saasforge.app.auth.config;

import io.saasforge.app.auth.application.SysUserLoginIssuanceService;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.auth.token.TenantSelectionTokenService;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.iam.application.IamAuthenticationService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.time.Clock;

/** Full application issuance assembly; token/resolver configuration remains independently testable. */
@Configuration(proxyBeanMethods = false)
public class SysUserLoginConfiguration {
    @Bean
    public SysUserLoginIssuanceService sysUserLoginIssuanceService(IamAuthenticationService authentication,
            AuthTokenService tokens, TenantSelectionTokenService selections, RefreshSessionService sessions, Clock clock) {
        return new SysUserLoginIssuanceService(authentication, tokens, selections, sessions, clock);
    }
}
