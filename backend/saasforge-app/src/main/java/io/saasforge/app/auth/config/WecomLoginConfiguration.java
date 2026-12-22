package io.saasforge.app.auth.config;

import io.saasforge.app.auth.application.SysUserLoginIssuanceService;
import io.saasforge.app.auth.dingtalk.ExternalLoginAttemptService;
import io.saasforge.app.auth.wecom.WecomApiLoginGateway;
import io.saasforge.app.auth.wecom.WecomLoginApplicationService;
import io.saasforge.app.auth.wecom.WecomLoginGateway;
import io.saasforge.app.auth.wecom.WecomSsoPolicy;
import io.saasforge.app.auth.wecom.WecomSsoPolicyRegistry;
import io.saasforge.app.iam.config.DirectorySourceContribution;
import io.saasforge.app.iam.config.ConfiguredDirectorySourceConfiguration;
import io.saasforge.app.iam.config.InternalExternalLoginRegistration;
import io.saasforge.app.iam.config.WecomDirectoryGateway;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Configuration(proxyBeanMethods = false)
@Import(ConfiguredDirectorySourceConfiguration.class)
@EnableConfigurationProperties(WecomSsoProperties.class)
public class WecomLoginConfiguration {
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(name = "wecomLoginHttpClient")
    public HttpClient wecomLoginHttpClient() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Bean
    @ConditionalOnMissingBean(WecomLoginGateway.class)
    WecomLoginGateway wecomLoginGateway(@Qualifier("wecomLoginHttpClient") HttpClient client, Clock clock) {
        return new WecomApiLoginGateway(client, clock);
    }

    @Bean
    DirectorySourceContribution wecomDirectorySourceContribution(WecomSsoProperties properties,
            IamAppClientRepository clients, ObjectProvider<IamTenantRepository> tenants,
            @Qualifier("wecomLoginHttpClient") HttpClient httpClient, Clock clock) {
        if (!properties.configured()) {
            return new DirectorySourceContribution(java.util.List.of());
        }
        var client = InternalExternalLoginRegistration.registeredClient(clients);
        var tenantRepository = tenants.getIfAvailable(() -> { throw new IllegalArgumentException("Tenant repository required for Enterprise WeChat bindings"); });
        var entries = new ArrayList<DirectorySourceContribution.Entry>();
        var sourceCodes = new HashSet<String>();
        for (var binding : properties.getTenants()) {
            requireTenant(tenantRepository, clients, client.appId(), binding);
            var key = new io.saasforge.iam.core.directory.DirectorySourceKey(binding.getSourceCode(), binding.getEnterpriseNamespace());
            if (!sourceCodes.add(key.sourceCode())) {
                throw new IllegalArgumentException("Enterprise WeChat directory source code must be unique per tenant binding");
            }
            var definition = new io.saasforge.iam.core.directory.DirectorySourceDefinition(key,
                    "Enterprise WeChat directory for " + binding.getTenantCode(), Set.of(client.appCode()), 100);
            var gateway = new WecomDirectoryGateway(key, binding.getCorpId(), binding.getSecret(),
                    binding.getDepartmentId(), httpClient, clock);
            entries.add(new DirectorySourceContribution.Entry(definition, gateway));
        }
        return new DirectorySourceContribution(entries);
    }

    @Bean
    @ConditionalOnMissingBean(WecomSsoPolicyRegistry.class)
    WecomSsoPolicyRegistry wecomSsoPolicyRegistry(WecomSsoProperties properties,
            DirectorySourceRegistry sources, IamAppClientRepository clients, ObjectProvider<IamTenantRepository> tenants) {
        var policies = new ArrayList<WecomSsoPolicy>();
        if (properties.configured()) {
            var client = InternalExternalLoginRegistration.registeredClient(clients);
            var tenantRepository = tenants.getIfAvailable(() -> { throw new IllegalArgumentException("Tenant repository required for Enterprise WeChat bindings"); });
            var backend = URI.create(properties.getBackendBaseUrl());
            var frontend = URI.create(properties.getFrontendBaseUrl()).resolve("login/external/wecom/callback");
            for (var binding : properties.getTenants()) {
                requireTenant(tenantRepository, clients, client.appId(), binding);
                var source = sources.source(binding.getSourceCode());
                policies.add(new WecomSsoPolicy(client.appId(), binding.getTenantId(), binding.getTenantCode(),
                        binding.getLoginEntryCode(), client.clientCode(), source.key(), backend, frontend,
                        binding.getCorpId(), binding.getAgentId(), binding.getSecret()));
            }
        }
        return new WecomSsoPolicyRegistry(policies);
    }

    @Bean
    WecomLoginApplicationService wecomLoginApplicationService(ExternalLoginAttemptService attempts,
            SysUserLoginIssuanceService issuance, WecomSsoPolicyRegistry policies, WecomLoginGateway gateway) {
        return new WecomLoginApplicationService(attempts, issuance, policies, gateway);
    }

    private static void requireTenant(IamTenantRepository tenants, IamAppClientRepository clients, Long appId,
            WecomSsoProperties.TenantBinding binding) {
        var tenant = tenants.findById(binding.getTenantId()).orElseThrow(() ->
                new IllegalArgumentException("Enterprise WeChat tenant binding references an unknown tenant"));
        if (!tenant.tenantCode().equals(binding.getTenantCode())
                || tenant.status() != io.saasforge.iam.core.tenant.IamTenantStatus.ACTIVE
                || !clients.isTenantAppActive(binding.getTenantId(), appId)) {
            throw new IllegalArgumentException("Enterprise WeChat tenant binding is not active for the registered App");
        }
    }
}
