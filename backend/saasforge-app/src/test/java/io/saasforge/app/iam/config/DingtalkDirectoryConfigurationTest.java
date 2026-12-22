package io.saasforge.app.iam.config;

import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import io.saasforge.iam.core.app.IamAppClient;
import io.saasforge.iam.core.app.IamAppClientStatus;
import io.saasforge.iam.core.app.IamAppClientType;
import io.saasforge.iam.port.IamAppClientRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.security.KeyPairGenerator;
import java.time.Clock;
import java.util.Base64;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DingtalkDirectoryConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(DingtalkDirectoryConfiguration.class)
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(IamAppClientRepository.class, () -> {
                var clients = mock(IamAppClientRepository.class);
                when(clients.findByClientCode("platform-admin-web")).thenReturn(Optional.of(new IamAppClient(
                        11L, 41L, "registered-admin", "Registered admin", "platform-admin-web", "Admin Web",
                        IamAppClientType.ADMIN_WEB, IamAppClientStatus.ACTIVE, IamAppClientStatus.ACTIVE, Set.of(), "{}")));
                return clients;
            });

    @Test
    void registersEmptyMechanismWithoutAnEnabledSwitchOrDefaultSource() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(DirectorySourceRegistry.class);
            var registry = context.getBean(DirectorySourceRegistry.class);
            assertThat(registry.sources()).isEmpty();
            assertThatThrownBy(() -> registry.source("employees")).isInstanceOf(IllegalArgumentException.class);
        });
    }

    @Test
    void declaredUrlRequiresItsKey() {
        runner.withPropertyValues("saasforge.dingtalk.sync.url=http://127.0.0.1:9999/dingTalk/api/v1/open/getDingUser")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void twoPropertiesRegisterStableIdentityAndUseTheActualRegisteredAppWithoutFallback() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String key = Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
        runner.withPropertyValues(
                "saasforge.dingtalk.sync.url=http://127.0.0.1:9999/dingTalk/api/v1/open/getDingUser?companyObject=company-a",
                "saasforge.dingtalk.sync.key=" + key)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var registry = context.getBean(DirectorySourceRegistry.class);
                    var source = registry.source("employees");
                    assertThat(source.key().enterpriseNamespace()).isEqualTo("dingtalk-directory");
                    assertThat(source.managementAppCodes()).containsExactly("registered-admin");
                    assertThat(registry.gateway(source.key())).isNotNull();
                    assertThat(context.getBean(DingtalkDirectoryProperties.class).toString()).doesNotContain(key);
                });
    }

    @Test
    void refusesUnknownOrDisabledRegisteredClientRatherThanSelectingAnApp() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String key = Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
        runner.withPropertyValues("saasforge.dingtalk.sync.url=http://127.0.0.1:9999/dingTalk/api/v1/open/getDingUser",
                "saasforge.dingtalk.sync.key=" + key).run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(DirectorySourceRegistry.class).source("employees").managementAppCodes())
                            .doesNotContain("platform", "other-app");
                });
        new ApplicationContextRunner().withUserConfiguration(DingtalkDirectoryConfiguration.class)
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(IamAppClientRepository.class, () -> mock(IamAppClientRepository.class))
                .withPropertyValues("saasforge.dingtalk.sync.url=http://127.0.0.1:9999/dingTalk/api/v1/open/getDingUser",
                        "saasforge.dingtalk.sync.key=" + key)
                .run(context -> assertThat(context).hasFailed());
    }
}
