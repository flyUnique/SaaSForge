package io.saasforge.app.auth.config;
import io.saasforge.app.auth.dingtalk.DingtalkSsoPolicyRegistry;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.port.ExternalSessionAuthority;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
class ExternalSessionConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(ExternalSessionConfiguration.class)
            .withBean(ExternalIdentityRepository.class, () -> mock(ExternalIdentityRepository.class))
            .withBean(IamUserRepository.class, () -> mock(IamUserRepository.class))
            .withBean(IamAppClientRepository.class, () -> mock(IamAppClientRepository.class))
            .withBean(DirectorySourceRegistry.class, () -> mock(DirectorySourceRegistry.class))
            .withBean(DingtalkSsoPolicyRegistry.class, () -> new DingtalkSsoPolicyRegistry(List.of()))
            .withBean(RefreshSessionService.class, () -> mock(RefreshSessionService.class))
            .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class));
    @Test void registersIamAuthorityAndTransactionListenerWithoutSsoDeclarations() {
        runner.run(context -> {
            assertThat(context).hasNotFailed(); assertThat(context).hasSingleBean(ExternalSessionAuthority.class);
            assertThat(context).hasSingleBean(io.saasforge.app.iam.directory.ExternalIdentitySessionListener.class);
        });
    }
    @Test void preservesCustomAuthorityPort() {
        var authority = mock(ExternalSessionAuthority.class);
        runner.withBean(ExternalSessionAuthority.class, () -> authority).run(context -> {
            assertThat(context).hasNotFailed(); assertThat(context.getBean(ExternalSessionAuthority.class)).isSameAs(authority);
        });
    }
}
