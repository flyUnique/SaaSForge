package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.capability.BuiltinDocumentPreprocessProcessor;
import io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowDependencyGuard;
import io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowFileMutationGuard;
import io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowRetentionContributor;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceLoader;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNodeExecutionService;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageInputs;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseToolFlowHostProcessor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeRetentionProbe;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageExecutionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParsingToolFlowHostAutoConfigurationTest {
    private ApplicationContextRunner runtime(boolean withProof) {
        var nativeProcessor=mock(BuiltinDocumentPreprocessProcessor.class);
        when(nativeProcessor.descriptor()).thenReturn(FileParseProcessorDescriptor.builder("builtin.document-preprocess","1",FileParseStageCode.PREPROCESS).build());
        var runtime=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowContractsAutoConfiguration.class,FileParsingToolFlowHostAutoConfiguration.class,FileParsingToolFlowStageExportsAutoConfiguration.class))
                .withBean(ObjectMapper.class,ObjectMapper::new).withBean(FileParseFlowStageSchemas.class,FileParseFlowStageSchemas::new)
                .withBean(FileParseProductionStageInputs.class,()->new FileParseProductionStageInputs(new ObjectMapper(),new FileParseFlowStageSchemas()))
                .withBean(FileParseFlowStageAdmissionPort.class,()->mock(FileParseFlowStageAdmissionPort.class))
                .withBean(FileParseFlowStageExecutionPort.class,()->mock(FileParseFlowStageExecutionPort.class))
                .withBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository.class,()->mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository.class))
                .withBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver.class,()->mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver.class))
                .withBean(FileParseFlowProofMetadataPort.class,()->mock(FileParseFlowProofMetadataPort.class))
                .withBean(FileParseFlowToolInvocationPort.class,()->mock(FileParseFlowToolInvocationPort.class))
                .withBean(FileParseToolRegistry.class,()->new FileParseToolRegistry(List.of()))
                .withBean(FileParseFlowNodeExecutionService.class,()->mock(FileParseFlowNodeExecutionService.class))
                .withBean(io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeAsyncJobHandler.class,()->mock(io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeAsyncJobHandler.class))
                .withBean(FileParseFlowDependencyGuard.class,()->mock(FileParseFlowDependencyGuard.class))
                .withBean(FileParseFlowFileMutationGuard.class,()->mock(FileParseFlowFileMutationGuard.class))
                .withBean(FileParseFlowRetentionContributor.class,()->mock(FileParseFlowRetentionContributor.class))
                .withBean(FileParseFlowNativeRetentionProbe.class,()->mock(FileParseFlowNativeRetentionProbe.class))
                .withBean(BuiltinDocumentPreprocessProcessor.class,()->nativeProcessor)
                .withBean(FileParseStageWorkspaceLoader.class,()->mock(FileParseStageWorkspaceLoader.class));
        return withProof?runtime.withBean(FileParseFlowProofVerifier.class,()->mock(FileParseFlowProofVerifier.class)):runtime;
    }
    @Test void missingIndependentProofCannotAdvertiseAnExecutableHost() {
        runtime(false).run(context->assertThat(context).hasNotFailed().hasSingleBean(io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageExports.class)
                .doesNotHaveBean(FileParseFlowHostAdmission.class).doesNotHaveBean(FileParseToolFlowHostProcessor.class));
    }
    @Test void preparseFeaturesHostHasItsActualContractWithoutCallingAnOrdinaryProbeLoop() {
        runtime(true).run(context->{
            assertThat(context).hasNotFailed().hasBean("fileParseFlowPreparseContract").hasBean("fileParseFlowPreparseHost");
            var host=context.getBean("fileParseFlowPreparseHost",FileParseToolFlowHostProcessor.class);
            assertThat(host.descriptor().stageCode()).isEqualTo(FileParseStageCode.PREPARSE);
            assertThat(host.descriptor().safeParameterSchema().at("/properties/contract/required")).containsExactly(
                    io.saasforge.common.json.JsonContractSupport.strictMapper().getNodeFactory().stringNode("featureSchema"));
        });
    }
    @Test void completeNativeMechanismsExposeOnlyAnActuallyInstalledStageContract() {
        runtime(true).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowHostAdmission.class);
            assertThat(context.getBeansOfType(FileParseToolFlowHostProcessor.class)).hasSize(2);
            var descriptor=context.getBean("fileParseFlowPreprocessHost",FileParseToolFlowHostProcessor.class).descriptor();
            assertThat(descriptor.processorCode()).isEqualTo("flow.preprocess");assertThat(descriptor.skippable()).isFalse();
            assertThat(descriptor.safeParameterSchema().path("properties").has("flow")).isTrue();
            assertThat(context).doesNotHaveBean("fileParseFlowExtractHost");
        });
    }
    @Test void extractionHostUsesTheActualNativeRootPlannerAndUnitContract() {
        var action=mock(io.saasforge.fileparsing.adapter.capability.DocumentRoutedExtractProcessor.class);
        when(action.descriptor()).thenReturn(FileParseProcessorDescriptor.builder("document.routed-extract","1",FileParseStageCode.EXTRACT).build());
        runtime(true).withConfiguration(AutoConfigurations.of(FileParsingToolFlowExtractionRootsAutoConfiguration.class))
                .withBean(io.saasforge.fileparsing.application.quality.FileParseFlowUnitProofVerifier.class,()->mock(io.saasforge.fileparsing.application.quality.FileParseFlowUnitProofVerifier.class))
                .withBean(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class,()->mock(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseProfileRepository.class,()->mock(io.saasforge.fileparsing.port.FileParseProfileRepository.class))
                .withBean(io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService.class,()->mock(io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService.class))
                .withBean(io.saasforge.fileparsing.adapter.capability.DocumentRoutedExtractProcessor.class,()->action)
                .withBean("fileParseFlowExtractContract",io.saasforge.fileparsing.adapter.toolflow.stage.ExtractionStageContract.class,
                        ()->new io.saasforge.fileparsing.adapter.toolflow.stage.ExtractionStageContract(mock(FileParseFlowStageAdmissionPort.class),mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowStageOutputPort.class)))
                .run(context->{
                    assertThat(context).hasNotFailed().hasSingleBean(io.saasforge.fileparsing.application.toolflow.stage.FileParseUnroutedFlowRoots.class)
                            .hasSingleBean(io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowExtractProcessor.class);
                    assertThat(context.getBean(io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowExtractProcessor.class).descriptor().processorCode()).isEqualTo("flow.extract");
                });
    }

    @Test void anExtractionContractWithoutNativeUnitSourceAcceptanceDoesNotAcquireAnOuterHost() {
        var action=mock(io.saasforge.fileparsing.adapter.capability.DocumentRoutedExtractProcessor.class);
        runtime(true).withConfiguration(AutoConfigurations.of(FileParsingToolFlowExtractionRootsAutoConfiguration.class))
                .withBean(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class,()->mock(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseProfileRepository.class,()->mock(io.saasforge.fileparsing.port.FileParseProfileRepository.class))
                .withBean(io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService.class,()->mock(io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService.class))
                .withBean(io.saasforge.fileparsing.adapter.capability.DocumentRoutedExtractProcessor.class,()->action)
                .withBean("fileParseFlowExtractContract",io.saasforge.fileparsing.adapter.toolflow.stage.ExtractionStageContract.class,
                        ()->new io.saasforge.fileparsing.adapter.toolflow.stage.ExtractionStageContract(mock(FileParseFlowStageAdmissionPort.class),mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowStageOutputPort.class)))
                .run(context->assertThat(context).hasNotFailed().doesNotHaveBean(io.saasforge.fileparsing.application.toolflow.stage.FileParseUnroutedFlowRoots.class)
                        .doesNotHaveBean(io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowExtractProcessor.class));
    }

    @Test void groupHostsRequireTheirRealNativeCoordinatorAndProjectionPort() {
        var runtime = runtime(true).withBean(io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort.class,
                () -> mock(io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort.class));
        for (var stage : List.of(FileParseStageCode.CLEAN, FileParseStageCode.MAP, FileParseStageCode.AGGREGATE)) {
            String title = stage == FileParseStageCode.CLEAN ? "Clean" : stage == FileParseStageCode.MAP ? "Map" : "Aggregate";
            var action = new io.saasforge.fileparsing.adapter.capability.FileParseTransformationProcessor(stage,
                    new io.saasforge.fileparsing.core.transform.FileParseTransformEngine(new ObjectMapper()),
                    mock(io.saasforge.fileparsing.port.FileParseDocumentProfilePort.class),
                    mock(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class), new ObjectMapper());
            runtime = runtime.withBean("fileParse" + title + "Processor", io.saasforge.fileparsing.adapter.capability.FileParseTransformationProcessor.class, () -> action)
                    .withBean("fileParseFlow" + title + "Contract", io.saasforge.fileparsing.adapter.toolflow.stage.TransformationStageContract.class,
                            () -> new io.saasforge.fileparsing.adapter.toolflow.stage.TransformationStageContract(stage,
                                    mock(FileParseFlowStageAdmissionPort.class), mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowStageOutputPort.class)));
        }
        runtime.run(context -> {
            assertThat(context).hasNotFailed();
            for (String title : List.of("Clean", "Map", "Aggregate")) {
                assertThat(context).hasBean("fileParseFlow" + title + "Host");
                var host = context.getBean("fileParseFlow" + title + "Host", io.saasforge.fileparsing.port.FileParseStageProcessor.class);
                assertThat(host.processorCode()).isEqualTo("flow." + title.toLowerCase(java.util.Locale.ROOT));
                assertThat(host.descriptor().skippable()).isFalse();
            }
        });
    }

}
