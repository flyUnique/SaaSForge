package io.saasforge.app.auth.config;

import io.saasforge.app.auth.dingtalk.DingtalkLoginUrl;
import io.saasforge.app.auth.dingtalk.DingtalkSsoPolicy;
import io.saasforge.app.auth.dingtalk.DingtalkSsoPolicyRegistry;
import io.saasforge.app.auth.dingtalk.DingtalkSsoTokenDecoder;
import io.saasforge.app.iam.config.InternalExternalLoginRegistration;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.URI;
import java.time.Clock;
import java.util.ArrayList;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DingtalkSsoProperties.class)
public class DingtalkSsoConfiguration {
    @Bean
    @ConditionalOnMissingBean(DingtalkSsoPolicyRegistry.class)
    public DingtalkSsoPolicyRegistry dingtalkSsoPolicyRegistry(DingtalkSsoProperties properties,
            DirectorySourceRegistry sources, IamAppClientRepository clients, ObjectProvider<IamTenantRepository> tenants) {
        var policies = new ArrayList<DingtalkSsoPolicy>();
        if (properties.configured()) {
            var client = InternalExternalLoginRegistration.registeredClient(clients);
            var tenantRepository = tenants.getIfAvailable(() -> {
                throw new IllegalArgumentException("Tenant repository required for DingTalk bindings");
            });
            for (var binding : properties.getTenants()) {
                requireTenant(tenantRepository, clients, client.appId(), binding);
                var source = sources.source(binding.getSourceCode());
                if (!source.key().enterpriseNamespace().equals(binding.getEnterpriseNamespace())) {
                    throw new IllegalArgumentException("DingTalk tenant binding directory namespace does not match the registered source");
                }
                var link = DingtalkLoginUrl.parse(URI.create(binding.getUrl()));
                policies.add(new DingtalkSsoPolicy(client.appId(), binding.getTenantId(), binding.getTenantCode(),
                        binding.getLoginEntryCode(), client.clientCode(), source.key(), link.scanPage(), link.applicationBase(),
                        link.applicationBase().resolve("login/external/dingtalk/callback"), link.channel(), link.externalAppId()));
            }
        }
        return new DingtalkSsoPolicyRegistry(policies);
    }

    @Bean
    @ConditionalOnMissingBean(DingtalkSsoTokenDecoder.class)
    public DingtalkSsoTokenDecoder dingtalkSsoTokenDecoder(Clock clock) {
        return new DingtalkSsoTokenDecoder(clock);
    }

    private static void requireTenant(IamTenantRepository tenants, IamAppClientRepository clients, Long appId,
            DingtalkSsoProperties.TenantBinding binding) {
        var tenant = tenants.findById(binding.getTenantId()).orElseThrow(() ->
                new IllegalArgumentException("DingTalk tenant binding references an unknown tenant"));
        if (!tenant.tenantCode().equals(binding.getTenantCode()) || tenant.status() != IamTenantStatus.ACTIVE
                || !clients.isTenantAppActive(binding.getTenantId(), appId)) {
            throw new IllegalArgumentException("DingTalk tenant binding is not active for the registered App");
        }
    }
}
