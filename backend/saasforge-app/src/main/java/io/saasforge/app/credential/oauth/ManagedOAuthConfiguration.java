package io.saasforge.app.credential.oauth;

import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.security.AppContextResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class ManagedOAuthConfiguration {
    @Bean public ManagedOAuthInitiators managedOAuthInitiators(io.saasforge.app.credential.security.CurrentCredentialUser users,
            io.saasforge.authsession.application.RefreshSessionService sessions, io.saasforge.app.auth.client.AppClientResolver clients,
            io.saasforge.credential.core.oauth.model.OAuthBrowserPolicy browser) {
        return new ManagedOAuthInitiators(users, sessions, clients, browser);
    }
    @Bean public ManagedOAuthExecution managedOAuthExecution(OAuthRepository oauth, AppContextResolver apps, IamTenantService tenants, Clock clock, AsyncJobRepository jobs) {
        return new ManagedOAuthExecution(oauth, apps, tenants, clock, jobs);
    }
    @Bean public OAuthNativeJobScheduler oauthNativeJobScheduler(AsyncJobService jobs) { return new OAuthNativeJobScheduler(jobs); }
    @Bean public OAuthNativeJobHandler oauthNativeJobHandler(AsyncJobRepository jobs, OAuthRepository oauth, OAuthTokenService tokens, Clock clock) {
        return new OAuthNativeJobHandler(jobs, oauth, tokens, clock);
    }
    @Bean public OAuthPlatformRecovery oauthPlatformRecovery(io.saasforge.credential.port.oauth.OAuthPlatformRecoveryScanPort scan,
            OAuthTokenService tokens, Clock clock) { return new OAuthPlatformRecovery(scan, tokens, clock); }
    @Bean public OAuthNativeJobHook oauthNativeJobHook(OAuthTokenService tokens) { return new OAuthNativeJobHook(tokens); }
    @Bean(destroyMethod="close") public OAuthNativeExecutionLane oauthNativeExecutionLane(
            @org.springframework.beans.factory.annotation.Value("${saasforge.credential.oauth.execution.concurrency:4}") int concurrency,
            @org.springframework.beans.factory.annotation.Value("${saasforge.credential.oauth.execution.queue-capacity:64}") int queueCapacity) {
        return new OAuthNativeExecutionLane(concurrency, queueCapacity);
    }
}
