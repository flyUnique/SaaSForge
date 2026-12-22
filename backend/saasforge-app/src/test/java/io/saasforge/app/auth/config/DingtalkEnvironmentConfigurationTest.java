package io.saasforge.app.auth.config;

import io.saasforge.app.auth.dingtalk.DingtalkSsoPolicyRegistry;
import io.saasforge.app.iam.config.DingtalkDirectoryConfiguration;
import io.saasforge.iam.core.app.IamAppClient;
import io.saasforge.iam.core.app.IamAppClientStatus;
import io.saasforge.iam.core.app.IamAppClientType;
import io.saasforge.iam.core.tenant.IamTenant;
import io.saasforge.iam.core.tenant.IamTenantIsolationMode;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DingtalkEnvironmentConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withPropertyValues("spring.config.location=file:src/main/resources/application.yml",
                    "AUTH_TOKEN_SECRET=synthetic-native-key-not-company-key-32-bytes")
            .withUserConfiguration(DingtalkDirectoryConfiguration.class, DingtalkSsoConfiguration.class)
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(IamAppClientRepository.class, () -> {
                var clients = mock(IamAppClientRepository.class);
                when(clients.findByClientCode("platform-admin-web")).thenReturn(Optional.of(new IamAppClient(
                        11L, 41L, "registered-admin", "Registered admin", "platform-admin-web", "Admin Web",
                        IamAppClientType.ADMIN_WEB, IamAppClientStatus.ACTIVE, IamAppClientStatus.ACTIVE, Set.of(), "{}")));
                when(clients.isTenantAppActive(41L, 41L)).thenReturn(true);
                return clients;
            })
            .withBean(IamTenantRepository.class, () -> {
                var tenants = mock(IamTenantRepository.class);
                when(tenants.findById(41L)).thenReturn(Optional.of(new IamTenant(41L, "tenant-41", "Tenant 41",
                        IamTenantType.PLATFORM, IamTenantStatus.ACTIVE, IamTenantIsolationMode.SHARED_SCHEMA,
                        Instant.EPOCH, Instant.EPOCH)));
                return tenants;
            });

    @Test
    void actualApplicationYamlAcceptsTenantBindingEnvironmentVariables() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String privateKey = Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
        runner.withPropertyValues(
                "DINGTALK_SYNC_URL=http://127.0.0.1:9999/dingTalk/api/v1/open/getDingUser?companyObject=a%26b",
                "DINGTALK_SYNC_KEY=" + privateKey,
                "DINGTALK_TENANT_0_ID=41",
                "DINGTALK_TENANT_0_CODE=tenant-41",
                "DINGTALK_TENANT_0_LOGIN_ENTRY_CODE=tenant-41-dingtalk",
                "DINGTALK_TENANT_0_LOGIN_URL=https://sso.example.test/login-ding.html?url=https%3A%2F%2Fconsole.example.test%2F&channel=saasforge&appid=registered-app#/login",
                "DINGTALK_TENANT_0_SOURCE_CODE=employees",
                "DINGTALK_TENANT_0_ENTERPRISE_NAMESPACE=dingtalk-directory").run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(DirectorySourceRegistry.class).source("employees").managementAppCodes())
                            .containsExactly("registered-admin");
                    var policies = context.getBean(DingtalkSsoPolicyRegistry.class);
                    assertThat(policies.entries(41L, "platform-admin-web")).singleElement()
                            .extracting(policy -> policy.callbackBaseUri())
                            .hasToString("https://console.example.test/");
                    assertThat(policies.find(1L, "platform-admin-web")).isEmpty();
                });
    }

    @Test
    void actualApplicationYamlLeavesBothConnectionsAbsentWhenAllTenantValuesAreEmpty() {
        runner.withPropertyValues("DINGTALK_SYNC_URL=", "DINGTALK_SYNC_KEY=", "DINGTALK_TENANT_0_ID=",
                        "DINGTALK_TENANT_0_CODE=", "DINGTALK_TENANT_0_LOGIN_ENTRY_CODE=", "DINGTALK_TENANT_0_LOGIN_URL=",
                        "DINGTALK_TENANT_0_SOURCE_CODE=", "DINGTALK_TENANT_0_ENTERPRISE_NAMESPACE=")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(DirectorySourceRegistry.class).sources()).isEmpty();
                    assertThat(context.getBean(DingtalkSsoPolicyRegistry.class).find(41L, "platform-admin-web")).isEmpty();
                });
    }
}
