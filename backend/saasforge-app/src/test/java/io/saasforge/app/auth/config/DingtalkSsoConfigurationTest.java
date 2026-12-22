package io.saasforge.app.auth.config;
import io.saasforge.app.auth.dingtalk.DingtalkSsoPolicyRegistry;
import io.saasforge.app.auth.dingtalk.DingtalkSsoTokenDecoder;
import io.saasforge.iam.core.app.IamAppClient;
import io.saasforge.iam.core.app.IamAppClientStatus;
import io.saasforge.iam.core.app.IamAppClientType;
import io.saasforge.iam.core.directory.ConfiguredDirectorySourceRegistry;
import io.saasforge.iam.core.directory.DirectorySourceDefinition;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import io.saasforge.iam.port.directory.UserDirectoryGateway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
class DingtalkSsoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(DingtalkSsoConfiguration.class)
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(DirectorySourceRegistry.class, () -> {
                var source = new DirectorySourceKey("employees", "company-a");
                return new ConfiguredDirectorySourceRegistry(List.of(new DirectorySourceDefinition(source, "员工", Set.of("platform"), 100)),
                        Map.of(source, mock(UserDirectoryGateway.class)));
            }).withBean(IamAppClientRepository.class, () -> {
                var repository = mock(IamAppClientRepository.class);
                when(repository.findByClientCode("platform-admin-web")).thenReturn(Optional.of(new IamAppClient(11L, 1L, "platform", "Platform",
                        "platform-admin-web", "Admin Web", IamAppClientType.ADMIN_WEB, IamAppClientStatus.ACTIVE, IamAppClientStatus.ACTIVE,
                        Set.of("https://web.example.test"), "{}")));
                return repository;
            });
    @Test void loginUrlAloneRegistersTheExistingLocalAuthorizationPolicy() {
        runner.withPropertyValues("saasforge.dingtalk.login.url=https://sso.example.test/login-ding.html?url=https%3A%2F%2Fweb.example.test%2F&channel=saasforge&appid=synthetic-external-app#/login")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(DingtalkSsoPolicyRegistry.class).require(1L, "platform-admin-web").sourceKey())
                            .isEqualTo(new DirectorySourceKey("employees", "company-a"));
                });
    }
    @Test void keepsNativeLoginAssemblyWithoutDeclaringSsoCredentials() {
        runner.run(context -> {
            assertThat(context).hasNotFailed(); assertThat(context).hasSingleBean(DingtalkSsoTokenDecoder.class);
            assertThat(context.getBean(DingtalkSsoPolicyRegistry.class).find(1L, "platform-admin-web")).isEmpty();
        });
    }
    @Test void bindsLoginUrlToRegisteredClientAndControlledCallbacks() {
        runner.withPropertyValues(completeProperties()).run(context -> {
            assertThat(context).hasNotFailed();
            var policy = context.getBean(DingtalkSsoPolicyRegistry.class).require(1L, "platform-admin-web");
            assertThat(policy.sourceKey().enterpriseNamespace()).isEqualTo("company-a");
            assertThat(policy.callbackBaseUri()).hasToString("https://web.example.test/");
            assertThat(policy.frontendCallbackUri()).hasToString("https://web.example.test/login/dingtalk/callback");
            assertThat(policy.scanPageUri()).hasToString("https://sso.example.test/login-ding.html#/login");
            assertThat(policy.channel()).isEqualTo("saasforge");
            assertThat(policy.externalAppId()).isEqualTo("synthetic-external-app");
        });
    }
    @Test void rejectsInvalidConfiguredLoginUrl() {
        runner.withPropertyValues("saasforge.dingtalk.login.url=https://sso.example.test/login-ding.html")
                .run(context -> assertThat(context).hasFailed());
    }
    @Test void removedLoginKeyPropertyIsNotAnAlternateConfigurationPath() {
        runner.withPropertyValues(completeProperties()).withPropertyValues("saasforge.dingtalk.login.key=removed")
                .run(context -> assertThat(context).hasFailed());
    }
    private static String[] completeProperties() {
        return new String[] {
                "saasforge.dingtalk.login.url=https://sso.example.test/login-ding.html?url=https%3A%2F%2Fweb.example.test%2F&channel=saasforge&appid=synthetic-external-app#/login"
        };
    }

}
