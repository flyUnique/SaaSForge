package io.saasforge.fileparsing.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.application.SynchronousStructuredAiService;
import io.saasforge.fileparsing.adapter.capability.DocumentMultimodalAiExtractProcessor;
import io.saasforge.fileparsing.adapter.capability.StructuredTextAiExtractProcessor;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseMultimodalAiService;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = FileParsingRuntimeAutoConfiguration.class)
public class FileParsingAiProcessorsAutoConfiguration {

    @Bean
    @ConditionalOnBean(value = {
            SynchronousStructuredAiService.class,
            FileParseAiExecutionContextResolver.class, ObjectMapper.class, FileParsingProperties.class, FileParseWorkloadGuard.class
    })
    @ConditionalOnMissingBean
    StructuredTextAiExtractProcessor structuredTextAiExtractProcessor(
            SynchronousStructuredAiService aiService,
            FileParseAiExecutionContextResolver securityContextResolver,
            ObjectMapper objectMapper,
            FileParsingProperties properties,
            FileParseWorkloadGuard workloadGuard,
            ObjectProvider<FileParseResourceCalls> resources
    ) {
        return new StructuredTextAiExtractProcessor(
                aiService,
                securityContextResolver,
                objectMapper,
                properties.getAi().getStructuredTextUseCaseCode(),
                properties.getAi().getMaximumTextChars(),
                workloadGuard,
                resources.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnBean(value = {
            FileParseMultimodalAiService.class,
            FileParseAiExecutionContextResolver.class,
            FileParseArtifactPort.class, ObjectMapper.class
    })
    @ConditionalOnMissingBean
    DocumentMultimodalAiExtractProcessor documentMultimodalAiExtractProcessor(
            FileParseMultimodalAiService aiService,
            FileParseAiExecutionContextResolver securityContextResolver,
            FileParseArtifactPort artifactPort,
            ObjectMapper objectMapper
    ) {
        return new DocumentMultimodalAiExtractProcessor(
                aiService,
                securityContextResolver,
                artifactPort,
                objectMapper
        );
    }
}
