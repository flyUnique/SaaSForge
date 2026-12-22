package io.saasforge.sandbox.e2b;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.port.SandboxPortLeaseAuthority;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(afterName = {
        "io.saasforge.sandbox.autoconfigure.SandboxRuntimeAutoConfiguration"
})
@EnableConfigurationProperties(E2bSandboxProperties.class)
@ConditionalOnProperty(prefix = "saasforge.sandbox.e2b", name = "enabled", havingValue = "true")
@ConditionalOnBean({SandboxProviderCredentialPort.class, SandboxPortLeaseAuthority.class})
public class E2bSandboxAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(E2bProviderBindingCodec.class)
    public E2bProviderBindingCodec e2bProviderBindingCodec(
            ObjectProvider<ObjectMapper> objectMapperProvider,
            E2bSandboxProperties properties
    ) {
        return new E2bProviderBindingCodec(
                objectMapperProvider.getIfAvailable(() -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build()),
                properties);
    }

    @Bean
    @ConditionalOnMissingBean(E2bSessionMaterialCodec.class)
    public E2bSessionMaterialCodec e2bSessionMaterialCodec(ObjectProvider<ObjectMapper> objectMapperProvider) {
        return new E2bSessionMaterialCodec(
                objectMapperProvider.getIfAvailable(() -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build()));
    }

    @Bean
    @ConditionalOnMissingBean(E2bConnectRpcTransport.class)
    public E2bConnectRpcTransport e2bConnectRpcTransport(
            E2bSandboxProperties properties,
            ObjectProvider<Clock> clockProvider
    ) {
        return new E2bConnectRpcTransport(
                properties.getRequestTimeout(), properties.getMaxMessageBytes(),
                clockProvider.getIfAvailable(Clock::systemUTC), properties.isAllowInsecureHttpForTests());
    }

    @Bean
    @ConditionalOnMissingBean(E2bProcessConnectClient.class)
    public E2bProcessConnectClient e2bProcessConnectClient(E2bConnectRpcTransport transport) {
        return new E2bProcessConnectClient(transport);
    }

    @Bean
    @ConditionalOnMissingBean(E2bFilesystemConnectClient.class)
    public E2bFilesystemConnectClient e2bFilesystemConnectClient(E2bConnectRpcTransport transport) {
        return new E2bFilesystemConnectClient(transport);
    }

    @Bean
    @ConditionalOnMissingBean(E2bEnvdRestClient.class)
    public E2bEnvdRestClient e2bEnvdRestClient(
            E2bSandboxProperties properties,
            ObjectProvider<Clock> clockProvider
    ) {
        return new GeneratedE2bEnvdRestClient(
                properties.getRequestTimeout(), properties.getMaxMessageBytes(),
                clockProvider.getIfAvailable(Clock::systemUTC), properties.isAllowInsecureHttpForTests());
    }

    @Bean
    @ConditionalOnMissingBean(E2bApiSdkAdapter.class)
    public E2bApiSdkAdapter e2bApiSdkAdapter(
            E2bProviderBindingCodec bindingCodec,
            E2bSessionMaterialCodec sessionMaterialCodec,
            E2bProcessConnectClient processClient,
            E2bFilesystemConnectClient filesystemClient,
            E2bEnvdRestClient envdRestClient,
            SandboxProviderCredentialPort credentialPort,
            SandboxPortLeaseAuthority portLeaseAuthority,
            E2bSandboxProperties properties,
            ObjectProvider<Clock> clockProvider
    ) {
        return new E2bApiSdkAdapter(
                bindingCodec, sessionMaterialCodec, processClient, filesystemClient, envdRestClient,
                credentialPort, portLeaseAuthority, properties, clockProvider.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnMissingBean(name = "e2bSandboxProvider")
    public E2bSandboxProvider e2bSandboxProvider(
            E2bApiSdkAdapter adapter,
            E2bSandboxProperties properties,
            E2bProviderBindingCodec bindingCodec,
            SandboxProviderCredentialPort credentialPort
    ) {
        return new E2bSandboxProvider(adapter, properties, bindingCodec, credentialPort);
    }

    @Bean
    @ConditionalOnMissingBean(name = "e2bSandboxProviderBinding")
    public SandboxProviderBinding e2bSandboxProviderBinding(E2bSandboxProvider provider) {
        return new SandboxProviderBinding(
                provider.providerCode(), provider.protocolVersion(), provider,
                provider, provider, provider, provider, provider);
    }
}
