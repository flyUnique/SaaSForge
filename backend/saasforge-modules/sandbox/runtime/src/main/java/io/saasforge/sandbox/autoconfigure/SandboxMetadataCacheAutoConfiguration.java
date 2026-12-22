package io.saasforge.sandbox.autoconfigure;

import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.cache.autoconfigure.CacheCoreAutoConfiguration;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxNativeMetadataDefinitions;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxTemplateEntity;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProfileEntity;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProviderRouteEntity;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = CacheCoreAutoConfiguration.class, before = SandboxPersistenceAutoConfiguration.class)
public class SandboxMetadataCacheAutoConfiguration {
    @Bean public NativeMetadataContentDefinition<SandboxTemplateEntity> sandboxTemplateContentDefinition() { return SandboxNativeMetadataDefinitions.TEMPLATE; }
    @Bean public NativeMetadataContentDefinition<SandboxProfileEntity> sandboxProfileContentDefinition() { return SandboxNativeMetadataDefinitions.PROFILE; }
    @Bean public NativeMetadataContentDefinition<SandboxProviderRouteEntity> sandboxProviderRouteContentDefinition() { return SandboxNativeMetadataDefinitions.PROVIDER_ROUTE; }
}
