package io.saasforge.app.metadatachange.config;

import io.saasforge.app.metadatachange.adapter.ai.AiPromptMetadataVersionProvider;
import io.saasforge.ai.autoconfigure.AiPersistenceAutoConfiguration;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {AiPersistenceAutoConfiguration.class, MetadataChangePersistenceAutoConfiguration.class},
        before = MetadataChangeRuntimeAutoConfiguration.class)
@ConditionalOnBean({AiPromptTemplateRepository.class, AiUseCaseRepository.class, MetadataRevisionRepository.class})
public class AiPromptMetadataVersionConfiguration {
    @Bean
    @ConditionalOnMissingBean(AiPromptMetadataVersionProvider.class)
    AiPromptMetadataVersionProvider aiPromptMetadataVersionProvider(AiPromptTemplateRepository p0, AiUseCaseRepository p1, MetadataSnapshotCodec codec) {
        return new AiPromptMetadataVersionProvider(p0, p1, codec);
    }
}
