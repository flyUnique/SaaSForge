package io.saasforge.iam.autoconfigure;

import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.IamInitializationContent;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.IamTenantAppInitializationTemplateVersionEntity;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = IamPersistenceAutoConfiguration.class)
public class IamContentCacheAutoConfiguration {
    @Bean
    NativeMetadataContentDefinition<IamTenantAppInitializationTemplateVersionEntity> iamInitializationContentDefinition() { return IamInitializationContent.DEFINITION; }
}
