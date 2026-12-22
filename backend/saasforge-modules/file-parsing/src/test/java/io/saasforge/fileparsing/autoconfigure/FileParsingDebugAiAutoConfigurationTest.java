package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugAiDependencies;
import io.saasforge.fileparsing.config.FileParsingProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingDebugAiAutoConfigurationTest {
    @Test void exactDependencyHelperIsInstalledWithNativeAiPorts() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingDebugAiAutoConfiguration.class))
                .withBean(FileParsingProperties.class,FileParsingProperties::new)
                .withBean(AiUseCaseRepository.class,() -> mock(AiUseCaseRepository.class))
                .withBean(AiPromptTemplateRepository.class,() -> mock(AiPromptTemplateRepository.class))
                .withBean(AiModelProfileCapabilityResolver.class,() -> mock(AiModelProfileCapabilityResolver.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(AiModuleFileParseDebugAiDependencies.class));
    }
    @Test void textBoundaryIsInstalledWithActualSourceAndGovernedConsumers() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingDebugTextAiAutoConfiguration.class))
                .withBean(AiModuleFileParseDebugAiDependencies.class,() -> mock(AiModuleFileParseDebugAiDependencies.class))
                .withBean(io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner.class,() -> mock(io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner.class))
                .withBean(io.saasforge.fileparsing.application.debug.FileParseDebugSourceService.class,() -> mock(io.saasforge.fileparsing.application.debug.FileParseDebugSourceService.class))
                .withBean(io.saasforge.ai.application.GovernedModelTurnService.class,() -> mock(io.saasforge.ai.application.GovernedModelTurnService.class))
                .withBean(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class,() -> mock(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class))
                .withBean(io.saasforge.ai.port.AiOutputValidator.class,() -> mock(io.saasforge.ai.port.AiOutputValidator.class))
                .withBean(tools.jackson.databind.ObjectMapper.class,tools.jackson.databind.json.JsonMapper::new)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugTextAiService.class));
    }

}
