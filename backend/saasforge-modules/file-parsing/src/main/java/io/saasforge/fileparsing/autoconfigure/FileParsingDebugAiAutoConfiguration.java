package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.ai.autoconfigure.AiSynchronousRuntimeAutoConfiguration;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugAiDependencies;
import io.saasforge.fileparsing.config.FileParsingProperties;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {AiSynchronousRuntimeAutoConfiguration.class,FileParsingFoundationAutoConfiguration.class}, before = FileParsingRuntimeAutoConfiguration.class)
@ConditionalOnBean({AiUseCaseRepository.class,AiPromptTemplateRepository.class,AiModelProfileCapabilityResolver.class})
public class FileParsingDebugAiAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    AiModuleFileParseDebugAiDependencies fileParseDebugAiDependencies(AiUseCaseRepository useCases,
            AiPromptTemplateRepository templates,AiModelProfileCapabilityResolver models,FileParsingProperties properties) {
        return new AiModuleFileParseDebugAiDependencies(useCases,templates,models,properties.getAi());
    }
}
