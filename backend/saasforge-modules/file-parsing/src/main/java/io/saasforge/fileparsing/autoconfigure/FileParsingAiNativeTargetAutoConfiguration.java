package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.ai.autoconfigure.AiNativeAutoConfiguration;
import io.saasforge.ai.autoconfigure.AiPersistenceAutoConfiguration;
import io.saasforge.ai.autoconfigure.AiRuntimeAutoConfiguration;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.ai.port.AiNativeModelTargetResolver;
import io.saasforge.fileparsing.adapter.ai.FileParseAiNativeModelTargets;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Installs exact server-owned metadata before the AI-owned native dispatcher; credentials are qualified per target. */
@AutoConfiguration(after = {AiPersistenceAutoConfiguration.class, AiRuntimeAutoConfiguration.class}, before = AiNativeAutoConfiguration.class)
@ConditionalOnBean({AiModelProfileCatalogRepository.class, AiModelProfileCapabilityResolver.class})
public class FileParsingAiNativeTargetAutoConfiguration {
    @Bean @ConditionalOnMissingBean(AiNativeModelTargetResolver.class)
    public AiNativeModelTargetResolver aiNativeModelTargetResolver(AiModelProfileCatalogRepository catalog, AiModelProfileCapabilityResolver capabilities) {
        return new FileParseAiNativeModelTargets(catalog, capabilities);
    }
}
