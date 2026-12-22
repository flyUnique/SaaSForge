package io.saasforge.sandbox.opensandbox;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderCredentialDeriver;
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
                "io.saasforge.sandbox.autoconfigure.SandboxPersistenceAutoConfiguration"
        },
        beforeName = "io.saasforge.sandbox.autoconfigure.SandboxRuntimeAutoConfiguration"
)
@EnableConfigurationProperties(OpenSandboxSandboxProperties.class)
@ConditionalOnProperty(
        prefix = "saasforge.sandbox.opensandbox",
        name = "enabled",
        havingValue = "true")
public class OpenSandboxSandboxAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(OpenSandboxMetadataTagCodec.class)
    public OpenSandboxMetadataTagCodec openSandboxMetadataTagCodec() {
        return new OpenSandboxMetadataTagCodec();
    }

    @Bean
    @ConditionalOnMissingBean(OpenSandboxProviderBindingCodec.class)
    public OpenSandboxProviderBindingCodec openSandboxProviderBindingCodec(
            ObjectProvider<ObjectMapper> objectMapperProvider,
            OpenSandboxMetadataTagCodec metadataTagCodec,
            SandboxProviderCredentialDeriver credentialDeriver
    ) {
        return new OpenSandboxProviderBindingCodec(
                objectMapperProvider.getIfAvailable(() -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build()),
                metadataTagCodec,
                credentialDeriver);
    }

    @Bean
    @ConditionalOnMissingBean(OpenSandboxSdkAdapter.class)
    public OpenSandboxSdkAdapter openSandboxSdkAdapter(
            ObjectProvider<SandboxProviderCredentialPort> credentialPortProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new OpenSandboxSdkAdapter(java.util.Optional.ofNullable(credentialPortProvider.getIfAvailable()),
                clockProvider.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnMissingBean(OpenSandboxRuntimeEndpointResolver.class)
    public OpenSandboxRuntimeEndpointResolver openSandboxRuntimeEndpointResolver() {
        return new OpenSandboxRuntimeEndpointResolver();
    }

    @Bean
    @ConditionalOnMissingBean(OpenSandboxSessionMaterialCodec.class)
    public OpenSandboxSessionMaterialCodec openSandboxSessionMaterialCodec(
            ObjectProvider<ObjectMapper> objectMapperProvider
    ) {
        return new OpenSandboxSessionMaterialCodec(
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
    @ConditionalOnMissingBean(OpenSandboxSandboxProvider.class)
    public OpenSandboxSandboxProvider openSandboxSandboxProvider(
            OpenSandboxProviderBindingCodec bindingCodec,
            OpenSandboxMetadataTagCodec metadataTagCodec,
            OpenSandboxSdkAdapter sdkAdapter,
            OpenSandboxRuntimeEndpointResolver endpointResolver,
            OpenSandboxSessionMaterialCodec sessionMaterialCodec,
            SandboxFunctionRuntimeClient runtimeClient,
            ObjectProvider<SandboxProviderCredentialPort> credentialPortProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new OpenSandboxSandboxProvider(
                bindingCodec,
                metadataTagCodec,
                sdkAdapter,
                endpointResolver,
                sessionMaterialCodec,
                runtimeClient,
                java.util.Optional.ofNullable(credentialPortProvider.getIfAvailable()),
                clockProvider.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnMissingBean(name = "openSandboxProviderBinding")
    public SandboxProviderBinding openSandboxProviderBinding(OpenSandboxSandboxProvider provider) {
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
