package io.saasforge.app.auth.config;

import io.saasforge.app.auth.dingtalk.DingtalkSsoPolicyRegistry;
import io.saasforge.iam.core.app.IamAppClient;
import io.saasforge.iam.core.app.IamAppClientStatus;
import io.saasforge.iam.core.app.IamAppClientType;
import io.saasforge.iam.core.directory.ConfiguredDirectorySourceRegistry;
import io.saasforge.iam.core.directory.DirectorySourceDefinition;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.tenant.IamTenant;
import io.saasforge.iam.core.tenant.IamTenantIsolationMode;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import io.saasforge.iam.port.directory.UserDirectoryGateway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DingtalkSsoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(DingtalkSsoConfiguration.class)
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(DirectorySourceRegistry.class, () -> {
                var source = new DirectorySourceKey("employees", "company-a");
                return new ConfiguredDirectorySourceRegistry(List.of(new DirectorySourceDefinition(source, "员工", Set.of("platform"), 100)),
                        Map.of(source, mock(UserDirectoryGateway.class)));
            })
            .withBean(IamAppClientRepository.class, () -> {
                var repository = mock(IamAppClientRepository.class);
                when(repository.findByClientCode("platform-admin-web")).thenReturn(Optional.of(new IamAppClient(11L, 1L,
                        "platform", "Platform", "platform-admin-web", "Admin Web", IamAppClientType.ADMIN_WEB,
                        IamAppClientStatus.ACTIVE, IamAppClientStatus.ACTIVE, Set.of("https://web.example.test"), "{}")));
                when(repository.isTenantAppActive(1L, 1L)).thenReturn(true);
                when(repository.isTenantAppActive(2L, 1L)).thenReturn(true);
                return repository;
            })
            .withBean(IamTenantRepository.class, () -> {
                var repository = mock(IamTenantRepository.class);
                when(repository.findById(1L)).thenReturn(Optional.of(new IamTenant(1L, "tenant-a", "Tenant A",
                        IamTenantType.PLATFORM, IamTenantStatus.ACTIVE, IamTenantIsolationMode.SHARED_SCHEMA,
                        Instant.EPOCH, Instant.EPOCH)));
                when(repository.findById(2L)).thenReturn(Optional.of(new IamTenant(2L, "tenant-b", "Tenant B",
                        IamTenantType.PLATFORM, IamTenantStatus.ACTIVE, IamTenantIsolationMode.SHARED_SCHEMA,
                        Instant.EPOCH, Instant.EPOCH)));
                return repository;
            });

    @Test
    void tenantBindingRegistersTheDirectoryAndAuthorizationPolicy() {
        runner.withPropertyValues(completeProperties()).run(context -> {
            assertThat(context).hasNotFailed();
            var policies = context.getBean(DingtalkSsoPolicyRegistry.class);
            var policy = policies.entries(1L, "platform-admin-web").getFirst();
            assertThat(policy.sourceKey()).isEqualTo(new DirectorySourceKey("employees", "company-a"));
            assertThat(policy.tenantCode()).isEqualTo("tenant-a");
            assertThat(policy.loginEntryCode()).isEqualTo("tenant-a-dingtalk");
        });
    }

    @Test
    void keepsNativeLoginAssemblyWithoutDeclaringSsoBindings() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(DingtalkSsoPolicyRegistry.class).find(1L, "platform-admin-web")).isEmpty();
        });
    }

    @Test
    void bindsLoginUrlToRegisteredClientAndControlledCallbacks() {
        runner.withPropertyValues(completeProperties()).run(context -> {
            var policy = context.getBean(DingtalkSsoPolicyRegistry.class).entries(1L, "platform-admin-web").getFirst();
            assertThat(policy.callbackBaseUri()).hasToString("https://web.example.test/");
            assertThat(policy.frontendCallbackUri()).hasToString("https://web.example.test/login/external/dingtalk/callback");
            assertThat(policy.scanPageUri()).hasToString("https://sso.example.test/login-ding.html#/login");
            assertThat(policy.channel()).isEqualTo("saasforge");
            assertThat(policy.externalAppId()).isEqualTo("synthetic-external-app");
        });
    }

    @Test
    void registersEachTenantBindingAsAnIndependentLoginEntry() {
        var properties = new String[completeProperties().length + 6];
        System.arraycopy(completeProperties(), 0, properties, 0, completeProperties().length);
        properties[6] = "saasforge.dingtalk.login.tenants[1].tenant-id=2";
        properties[7] = "saasforge.dingtalk.login.tenants[1].tenant-code=tenant-b";
        properties[8] = "saasforge.dingtalk.login.tenants[1].login-entry-code=tenant-b-dingtalk";
        properties[9] = "saasforge.dingtalk.login.tenants[1].url=https://sso.example.test/login-ding.html?url=https%3A%2F%2Fweb.example.test%2F&channel=saasforge&appid=synthetic-external-app#/login";
        properties[10] = "saasforge.dingtalk.login.tenants[1].source-code=employees";
        properties[11] = "saasforge.dingtalk.login.tenants[1].enterprise-namespace=company-a";

        runner.withPropertyValues(properties).run(context -> {
            assertThat(context).hasNotFailed();
            var registry = context.getBean(DingtalkSsoPolicyRegistry.class);
            assertThat(registry.entries(1L, "platform-admin-web"))
                    .extracting(policy -> policy.tenantCode())
                    .containsExactly("tenant-a", "tenant-b");
            assertThat(registry.find(1L, 2L, "platform-admin-web", new DirectorySourceKey("employees", "company-a")))
                    .get().extracting(policy -> policy.tenantCode()).isEqualTo("tenant-b");
        });
    }

    @Test
    void rejectsInvalidConfiguredLoginUrl() {
        runner.withPropertyValues("saasforge.dingtalk.login.tenants[0].tenant-id=1",
                        "saasforge.dingtalk.login.tenants[0].tenant-code=tenant-a",
                        "saasforge.dingtalk.login.tenants[0].login-entry-code=tenant-a-dingtalk",
                        "saasforge.dingtalk.login.tenants[0].url=https://sso.example.test/login-ding.html",
                        "saasforge.dingtalk.login.tenants[0].source-code=employees",
                        "saasforge.dingtalk.login.tenants[0].enterprise-namespace=company-a")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void unknownLoginPropertyIsRejected() {
        runner.withPropertyValues(completeProperties()).withPropertyValues("saasforge.dingtalk.login.legacy-option=removed")
                .run(context -> assertThat(context).hasFailed());
    }

    private static String[] completeProperties() {
        return new String[] {
                "saasforge.dingtalk.login.tenants[0].tenant-id=1",
                "saasforge.dingtalk.login.tenants[0].tenant-code=tenant-a",
                "saasforge.dingtalk.login.tenants[0].login-entry-code=tenant-a-dingtalk",
                "saasforge.dingtalk.login.tenants[0].url=https://sso.example.test/login-ding.html?url=https%3A%2F%2Fweb.example.test%2F&channel=saasforge&appid=synthetic-external-app#/login",
                "saasforge.dingtalk.login.tenants[0].source-code=employees",
                "saasforge.dingtalk.login.tenants[0].enterprise-namespace=company-a"
        };
    }
}
