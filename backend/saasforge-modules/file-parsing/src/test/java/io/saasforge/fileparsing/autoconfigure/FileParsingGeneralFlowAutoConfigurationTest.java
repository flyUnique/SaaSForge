package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.flow.FileParseDocumentRouter;
import io.saasforge.fileparsing.application.flow.FileParseRoutingConfiguration;
import io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService;
import io.saasforge.fileparsing.adapter.capability.BuiltinInitializationProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentPreparseProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentRoutedExtractProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentRouteProcessor;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseMultimodalAiService;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.config.FileParsingProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingGeneralFlowAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FileParsingFoundationAutoConfiguration.class,
                    FileParsingGeneralFlowAutoConfiguration.class, FileParsingGroupTransformationAutoConfiguration.class,
                    FileParsingRoutingAutoConfiguration.class))
            .withBean(FileParseExecutionUnitRepository.class, () -> mock(FileParseExecutionUnitRepository.class))
            .withBean(FileParseProfileRepository.class, () -> mock(FileParseProfileRepository.class))
            .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
            .withBean(FileParseCheckpointRepository.class, () -> mock(FileParseCheckpointRepository.class))
            .withBean(FileParseRoutingConfiguration.class, () -> mock(FileParseRoutingConfiguration.class))
            .withBean(FileParseAiExecutionContextResolver.class, () -> mock(FileParseAiExecutionContextResolver.class))
            .withBean(FileParseMultimodalAiService.class, () -> mock(FileParseMultimodalAiService.class))
            .withBean(io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry.class,
                    () -> new io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry(List.of()))
            .withBean(FileParseBusinessHandlerRegistry.class, () -> new FileParseBusinessHandlerRegistry(List.of()));

    @Test
    void registersWholeMechanismAndAllStageProcessorsWithoutOwnBeanConditionsOrRegistryCycle() {
        runner.withUserConfiguration(RegistryConfiguration.class, BroadScanConfiguration.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParseDocumentRouter.class);
                    assertThat(context).hasSingleBean(FileParseDocumentProfilePort.class);
                    assertThat(context).hasSingleBean(FileParseUnitExecutionService.class);
                    assertThat(context).hasSingleBean(io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier.class);
                    assertThat(context).hasSingleBean(BuiltinInitializationProcessor.class);
                    assertThat(context).hasSingleBean(DocumentPreparseProcessor.class);
                    assertThat(context).hasSingleBean(DocumentRoutedExtractProcessor.class);
                    assertThat(context).hasSingleBean(DocumentRouteProcessor.class);
                    var registry = context.getBean(FileParseProcessorRegistry.class);
                    assertThat(registry.require("document.strategy-extract", "1", FileParseExecutionTarget.IN_PROCESS).stageCode()).isEqualTo(FileParseStageCode.EXTRACT);
                    assertThat(registry.require("document.extraction-attempt", "1", FileParseExecutionTarget.IN_PROCESS).stageCode()).isEqualTo(FileParseStageCode.EXTRACT);
                    assertThat(registry.require("builtin.clean", "1", FileParseExecutionTarget.IN_PROCESS).stageCode()).isEqualTo(FileParseStageCode.CLEAN);
                    assertThat(registry.require("builtin.map", "1", FileParseExecutionTarget.IN_PROCESS).stageCode()).isEqualTo(FileParseStageCode.MAP);
                    assertThat(registry.require("builtin.aggregate", "1", FileParseExecutionTarget.IN_PROCESS).stageCode()).isEqualTo(FileParseStageCode.AGGREGATE);
                    assertThat(registry.require("document.route", "1", FileParseExecutionTarget.IN_PROCESS).descriptor().inputArtifactRoles())
                            .containsExactly(FileParseArtifactRole.INPUT);
                    assertThat(context.getBean(FileParsingProperties.class).getExecution().getUnitParallelism()).isEqualTo(4);
                });
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @org.springframework.context.annotation.ComponentScan(basePackages = "io.saasforge.fileparsing.autoconfigure",
            useDefaultFilters = false,
            includeFilters = @org.springframework.context.annotation.ComponentScan.Filter(
                    type = org.springframework.context.annotation.FilterType.ANNOTATION,
                    classes = org.springframework.context.annotation.Configuration.class),
            excludeFilters = @org.springframework.context.annotation.ComponentScan.Filter(
                    type = org.springframework.context.annotation.FilterType.ANNOTATION,
                    classes = org.springframework.boot.autoconfigure.AutoConfiguration.class))
    static class BroadScanConfiguration { }

    @Test
    void explicitlyConfiguredUnitParallelismIsBounded() {
        runner.withPropertyValues("saasforge.file-parsing.execution.unit-parallelism=2")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(FileParsingProperties.class).getExecution().getUnitParallelism()).isEqualTo(2);
                });
        runner.withPropertyValues("saasforge.file-parsing.execution.unit-parallelism=0")
                .run(context -> assertThat(context).hasFailed());
    }    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    static class RegistryConfiguration {
        @org.springframework.context.annotation.Bean
        FileParseProcessorRegistry processors(List<FileParseStageProcessor> processors) {
            return new FileParseProcessorRegistry(processors, Optional.empty());
        }
    }

}
