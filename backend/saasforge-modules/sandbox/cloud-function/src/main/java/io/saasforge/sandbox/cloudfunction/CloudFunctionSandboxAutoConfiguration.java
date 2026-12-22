package io.saasforge.sandbox.cloudfunction;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.managedfunction.application.ManagedFunctionBoundInvocationService;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBindingService;
import io.saasforge.managedfunction.application.ManagedFunctionSessionControllerRegistry;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.sessionruntime.DefaultSandboxFunctionRuntimeClient;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeClient;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCodec;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(
        afterName = {
                "io.saasforge.managedfunction.autoconfigure.ManagedFunctionAutoConfiguration",
                "io.saasforge.managedfunction.autoconfigure.ManagedFunctionSessionAutoConfiguration"
        },
        beforeName = "io.saasforge.sandbox.autoconfigure.SandboxRuntimeAutoConfiguration"
)
@EnableConfigurationProperties(CloudFunctionSandboxProperties.class)
@ConditionalOnProperty(
        prefix = "saasforge.sandbox.cloud-function",
        name = "enabled",
        havingValue = "true")
public class CloudFunctionSandboxAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(name = "cloudFunctionRuntimeDefinitionProvider")
    public io.saasforge.managedfunction.port.FunctionDefinitionProvider cloudFunctionRuntimeDefinitionProvider() {
        return new CloudFunctionRuntimeDefinition();
    }

    @Bean
    @ConditionalOnBean(ManagedFunctionRouteBindingService.class)
    @ConditionalOnMissingBean(CloudFunctionProviderBindingCodec.class)
    public CloudFunctionProviderBindingCodec cloudFunctionProviderBindingCodec(
            ManagedFunctionRouteBindingService routeBindingService,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<CloudFunctionCredentials> managedCredentials
    ) {
        return new CloudFunctionProviderBindingCodec(
                objectMapperProvider.getIfAvailable(() -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build()),
                routeBindingService, managedCredentials.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(CloudFunctionSessionAffinity.class)
    public CloudFunctionSessionAffinity cloudFunctionSessionAffinity() {
        return new CloudFunctionSessionAffinity();
    }

    @Bean
    @ConditionalOnMissingBean(CloudFunctionSessionMaterialCodec.class)
    public CloudFunctionSessionMaterialCodec cloudFunctionSessionMaterialCodec(
            ObjectProvider<ObjectMapper> objectMapperProvider
    ) {
        return new CloudFunctionSessionMaterialCodec(
                objectMapperProvider.getIfAvailable(() -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build()));
    }

    @Bean
    @ConditionalOnMissingBean(SandboxFunctionRuntimeCodec.class)
    public SandboxFunctionRuntimeCodec sandboxFunctionRuntimeCodec(
            ObjectProvider<ObjectMapper> objectMapperProvider
    ) {
        return new SandboxFunctionRuntimeCodec(
                objectMapperProvider.getIfAvailable(() -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build()));
    }

    @Bean
    @ConditionalOnMissingBean(SandboxFunctionRuntimeClient.class)
    public SandboxFunctionRuntimeClient sandboxFunctionRuntimeClient(
            SandboxFunctionRuntimeCodec codec,
            ObjectProvider<Clock> clockProvider
    ) {
        return new DefaultSandboxFunctionRuntimeClient(codec, clockProvider.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnBean({
            ManagedFunctionRouteBindingService.class,
            ManagedFunctionBoundInvocationService.class,
            ManagedFunctionSessionControllerRegistry.class,
            SandboxProviderCredentialPort.class
    })
    @ConditionalOnMissingBean(name = "cloudFunctionSandboxProvider")
    public CloudFunctionSandboxProvider cloudFunctionSandboxProvider(
            CloudFunctionProviderBindingCodec bindingCodec,
            CloudFunctionSessionAffinity sessionAffinity,
            CloudFunctionSessionMaterialCodec sessionMaterialCodec,
            ManagedFunctionSessionControllerRegistry controllerRegistry,
            ManagedFunctionBoundInvocationService boundInvocationService,
            SandboxFunctionRuntimeClient runtimeClient,
            SandboxProviderCredentialPort credentialPort,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            CloudFunctionSandboxProperties properties,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<CloudFunctionCredentials> managedCredentials
    ) {
        return new CloudFunctionSandboxProvider(
                bindingCodec,
                sessionAffinity,
                sessionMaterialCodec,
                controllerRegistry,
                boundInvocationService,
                runtimeClient,
                credentialPort,
                objectMapperProvider.getIfAvailable(() -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build()),
                properties,
                clockProvider.getIfAvailable(Clock::systemUTC), managedCredentials.getIfAvailable());
    }

    @Bean
    @ConditionalOnBean(CloudFunctionSandboxProvider.class)
    @ConditionalOnMissingBean(name = "cloudFunctionSandboxProviderBinding")
    public SandboxProviderBinding cloudFunctionSandboxProviderBinding(CloudFunctionSandboxProvider provider) {
        return new SandboxProviderBinding(
                provider.providerCode(),
                provider.protocolVersion(),
                provider,
                provider,
                provider,
                provider,
                provider,
                provider);
    }
}
