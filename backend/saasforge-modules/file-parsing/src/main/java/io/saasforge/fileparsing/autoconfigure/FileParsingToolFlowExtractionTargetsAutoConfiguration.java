package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionNativeTargets;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.port.toolflow.FileParseOcrTargetEquivalence;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={FileParsingToolFlowImplementationAutoConfiguration.class,FileParsingToolFlowCpuPolicyAutoConfiguration.class},
        afterName={"io.saasforge.ocr.autoconfigure.OcrNativeAutoConfiguration","io.saasforge.ai.autoconfigure.AiNativeAutoConfiguration"},before=FileParsingToolFlowTargetAutoConfiguration.class)
@EnableConfigurationProperties(FileParsingProperties.class)
@ConditionalOnBean(name={"fileParseFlowRuntimeImplementation","fileParseFlowCpuPolicy"})
public class FileParsingToolFlowExtractionTargetsAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseExtractionNativeTargets.class)
    public FileParseExtractionNativeTargets fileParseExtractionNativeTargets(@Qualifier("fileParseFlowCpuPolicy") FileParseResourcePolicy cpu,
            @Qualifier("fileParseFlowRuntimeImplementation") ExpressionImplementationManifest implementation,FileParsingProperties properties) {
        return new FileParseExtractionNativeTargets(cpu,implementation,properties);
    }
    @Bean
    @ConditionalOnBean({io.saasforge.ai.port.AiUseCaseRepository.class,io.saasforge.ai.port.AiPromptTemplateRepository.class,
            io.saasforge.ai.port.AiModelProfileCatalogRepository.class,io.saasforge.ai.port.AiNativeModelTargetResolver.class,
            io.saasforge.ai.application.NativeAiModelTurnService.class})
    @ConditionalOnMissingBean(io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets.class)
    public io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets fileParseAiNativeTargets(
            io.saasforge.ai.port.AiUseCaseRepository useCases,io.saasforge.ai.port.AiPromptTemplateRepository templates,
            io.saasforge.ai.port.AiModelProfileCatalogRepository catalog,io.saasforge.ai.port.AiNativeModelTargetResolver models,
            @Qualifier("fileParseFlowCpuPolicy") FileParseResourcePolicy cpu,@Qualifier("fileParseFlowRuntimeImplementation") ExpressionImplementationManifest implementation,
            java.util.List<io.saasforge.fileparsing.application.scheduling.FileParseResourceRegistration> registrations,FileParsingProperties properties) {
        return new io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets(useCases,templates,catalog,models,cpu,implementation,registrations,properties);
    }
    @Bean
    @ConditionalOnBean(io.saasforge.ai.port.AiOutputValidator.class)
    @ConditionalOnMissingBean(io.saasforge.fileparsing.adapter.ai.FileParseAiNativeRequests.class)
    public io.saasforge.fileparsing.adapter.ai.FileParseAiNativeRequests fileParseAiNativeRequests(io.saasforge.ai.port.AiOutputValidator validator,
            tools.jackson.databind.ObjectMapper json,FileParsingProperties properties) {
        return new io.saasforge.fileparsing.adapter.ai.FileParseAiNativeRequests(validator,json,properties.getAi());
    }
    @Bean
    @ConditionalOnBean({io.saasforge.ocr.application.OcrExecutionProfileRegistry.class,io.saasforge.ocr.application.OcrProviderRegistry.class,
            io.saasforge.ocr.application.NativeOcrRecognitionService.class})
    @ConditionalOnMissingBean(io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets.class)
    public io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets fileParseOcrNativeTargets(
            io.saasforge.ocr.application.OcrExecutionProfileRegistry profiles,io.saasforge.ocr.application.OcrProviderRegistry providers,
            @Qualifier("fileParseFlowCpuPolicy") FileParseResourcePolicy cpu,@Qualifier("fileParseFlowRuntimeImplementation") ExpressionImplementationManifest implementation,
            java.util.List<io.saasforge.fileparsing.application.scheduling.FileParseResourceRegistration> registrations, FileParsingProperties properties,
            ObjectProvider<FileParseOcrTargetEquivalence> equivalences) {
        return new io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets(
                profiles, providers, cpu, implementation, registrations, properties, equivalences.getIfAvailable(() -> check -> false));
    }
}
