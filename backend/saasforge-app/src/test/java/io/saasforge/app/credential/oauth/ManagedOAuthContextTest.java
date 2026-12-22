package io.saasforge.app.credential.oauth;

import io.saasforge.app.auth.client.AppClientResolver;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.credential.core.oauth.model.OAuthBrowserPolicy;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.port.oauth.OAuthPlatformRecoveryScanPort;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import java.time.Clock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ManagedOAuthContextTest {
    @Test void registersExistingAsyncJobAdaptersAndBoundedNativeLaneByDefault() {
        new ApplicationContextRunner().withUserConfiguration(ManagedOAuthConfiguration.class)
                .withBean(CurrentCredentialUser.class, () -> mock(CurrentCredentialUser.class))
                .withBean(RefreshSessionService.class, () -> mock(RefreshSessionService.class))
                .withBean(AppClientResolver.class, () -> mock(AppClientResolver.class))
                .withBean(OAuthBrowserPolicy.class, () -> mock(OAuthBrowserPolicy.class))
                .withBean(OAuthRepository.class, () -> mock(OAuthRepository.class))
                .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
                .withBean(IamTenantService.class, () -> mock(IamTenantService.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .withBean(OAuthTokenService.class, () -> mock(OAuthTokenService.class))
                .withBean(OAuthPlatformRecoveryScanPort.class, () -> mock(OAuthPlatformRecoveryScanPort.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(OAuthNativeExecutionLane.class)
                        .hasSingleBean(OAuthNativeJobHook.class).hasSingleBean(OAuthNativeJobScheduler.class)
                        .hasSingleBean(OAuthNativeJobHandler.class));
    }
}
