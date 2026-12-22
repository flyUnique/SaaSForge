package io.saasforge.ai.autoconfigure;

import io.saasforge.ai.adapter.persistence.mybatis.AiPromptContentDefinition;
import io.saasforge.ai.adapter.persistence.mybatis.AiPromptTemplateEntity;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = AiPersistenceAutoConfiguration.class)
public class AiCacheAutoConfiguration {
    @Bean
    NativeMetadataContentDefinition<AiPromptTemplateEntity> aiPromptContent() {
        return AiPromptContentDefinition.DEFINITION;
    }
}
