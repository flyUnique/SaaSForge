package io.saasforge.app.auth.config;

import io.saasforge.app.auth.application.SysUserLoginIssuanceService;
import io.saasforge.app.auth.dingtalk.ExternalLoginAttemptService;
import io.saasforge.app.auth.wecom.WecomLoginApplicationService;
import io.saasforge.app.auth.wecom.WecomLoginGateway;
import io.saasforge.app.auth.wecom.WecomSsoPolicyRegistry;
import io.saasforge.iam.core.app.IamAppClient;
import io.saasforge.iam.core.app.IamAppClientStatus;
import io.saasforge.iam.core.app.IamAppClientType;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.iam.core.tenant.IamTenant;
import io.saasforge.iam.core.tenant.IamTenantType;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantIsolationMode;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.util.Optional;
import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WecomLoginConfigurationTest {
    private static final IamAppClient REGISTERED_CLIENT = new IamAppClient(
            11L, 41L, "platform", "Platform", "platform-admin-web", "Admin Web",
            IamAppClientType.ADMIN_WEB, IamAppClientStatus.ACTIVE, IamAppClientStatus.ACTIVE,
            Set.of("https://console.example.test"), "{}");

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(WecomLoginConfiguration.class)
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(ExternalLoginAttemptService.class, () -> mock(ExternalLoginAttemptService.class))
            .withBean(SysUserLoginIssuanceService.class, () -> mock(SysUserLoginIssuanceService.class))
            .withBean(IamAppClientRepository.class, () -> {
                var clients = mock(IamAppClientRepository.class);
                when(clients.findByClientCode("platform-admin-web")).thenReturn(Optional.of(REGISTERED_CLIENT));
                when(clients.isTenantAppActive(1L, REGISTERED_CLIENT.appId())).thenReturn(true);
                return clients;
            })
            .withBean(IamTenantRepository.class, () -> {
                var tenants = mock(IamTenantRepository.class);
                when(tenants.findById(1L)).thenReturn(Optional.of(new IamTenant(1L, "tenant-a", "Tenant A",
                        IamTenantType.ORGANIZATION, IamTenantStatus.ACTIVE, IamTenantIsolationMode.SHARED_SCHEMA,
                        Instant.EPOCH, Instant.EPOCH)));
                return tenants;
            });

    @Test
    void keepsProviderAndDirectoryMechanismAvailableWithoutConfiguration() {
        runner.run(context -> {
            assertThat(context).hasNotFailed()
                    .hasSingleBean(WecomLoginApplicationService.class)
                    .hasSingleBean(WecomLoginGateway.class)
                    .hasSingleBean(WecomSsoPolicyRegistry.class)
                    .hasSingleBean(DirectorySourceRegistry.class);
            assertThat(context.getBean(WecomSsoPolicyRegistry.class).find(41L, "platform-admin-web")).isEmpty();
            assertThat(context.getBean(DirectorySourceRegistry.class).sources()).isEmpty();
        });
    }

    @Test
    void registersTheConfiguredClientPolicyAndDirectorySource() {
        runner.withPropertyValues(
                        "saasforge.wecom.login.backend-base-url=https://api.example.test/",
                        "saasforge.wecom.login.frontend-base-url=https://console.example.test/",
                        "saasforge.wecom.login.tenants[0].tenant-id=1",
                        "saasforge.wecom.login.tenants[0].tenant-code=tenant-a",
                        "saasforge.wecom.login.tenants[0].login-entry-code=tenant-a-wecom",
                        "saasforge.wecom.login.tenants[0].corp-id=corp-fixture",
                        "saasforge.wecom.login.tenants[0].agent-id=1000001",
                        "saasforge.wecom.login.tenants[0].secret=wecom-secret-fixture",
                        "saasforge.wecom.login.tenants[0].source-code=wecom-tenant-a",
                        "saasforge.wecom.login.tenants[0].enterprise-namespace=wecom-directory-a",
                        "saasforge.wecom.login.tenants[0].department-id=2")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var source = context.getBean(DirectorySourceRegistry.class).source("wecom-tenant-a");
                    assertThat(source.key()).isEqualTo(new DirectorySourceKey("wecom-tenant-a", "wecom-directory-a"));
                    assertThat(source.managementAppCodes()).containsExactly("platform");
                    assertThat(context.getBean(DirectorySourceRegistry.class).gateway(source.key())).isNotNull();

                    var policy = context.getBean(WecomSsoPolicyRegistry.class)
                            .find(REGISTERED_CLIENT.appId(), REGISTERED_CLIENT.clientCode()).orElseThrow();
                    assertThat(policy.sourceKey()).isEqualTo(source.key());
                    assertThat(policy.tenantId()).isEqualTo(1L);
                    assertThat(policy.loginEntryCode()).isEqualTo("tenant-a-wecom");
                    assertThat(policy.callbackBaseUri()).hasToString("https://api.example.test/");
                    assertThat(policy.frontendCallbackUri())
                            .hasToString("https://console.example.test/login/external/wecom/callback");
                    assertThat(policy.toString()).doesNotContain("wecom-secret-fixture");
                    assertThat(context.getBean(WecomSsoProperties.class).toString())
                            .doesNotContain("wecom-secret-fixture");
                });
    }

    @Test
    void rejectsInvalidDepartmentIdDuringConfigurationBindingUse() {
        runner.withPropertyValues(
                        "saasforge.wecom.login.backend-base-url=https://api.example.test/",
                        "saasforge.wecom.login.frontend-base-url=https://console.example.test/",
                        "saasforge.wecom.login.tenants[0].tenant-id=1",
                        "saasforge.wecom.login.tenants[0].tenant-code=tenant-a",
                        "saasforge.wecom.login.tenants[0].login-entry-code=tenant-a-wecom",
                        "saasforge.wecom.login.tenants[0].corp-id=corp-fixture",
                        "saasforge.wecom.login.tenants[0].agent-id=1000001",
                        "saasforge.wecom.login.tenants[0].secret=wecom-secret-fixture",
                        "saasforge.wecom.login.tenants[0].source-code=wecom-tenant-a",
                        "saasforge.wecom.login.tenants[0].enterprise-namespace=wecom-directory-a",
                        "saasforge.wecom.login.tenants[0].department-id=0")
                .run(context -> assertThat(context).hasFailed());
    }
}
