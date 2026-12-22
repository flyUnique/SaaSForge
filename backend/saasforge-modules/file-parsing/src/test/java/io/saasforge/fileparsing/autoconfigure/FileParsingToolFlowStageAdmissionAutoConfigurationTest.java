package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageInputs;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowStageAdmissionAutoConfigurationTest {
    private ApplicationContextRunner runtime() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowStageAdmissionAutoConfiguration.class))
                .withBean(ObjectMapper.class,ObjectMapper::new).withBean(Clock.class,Clock::systemUTC)
                .withBean(FileParseFlowStageSchemas.class,FileParseFlowStageSchemas::new)
                .withBean(FileParseRequestRepository.class,()->mock(FileParseRequestRepository.class))
                .withBean(FileParseProfileRepository.class,()->mock(FileParseProfileRepository.class))
                .withBean(FileParseStageReceiptRepository.class,()->mock(FileParseStageReceiptRepository.class))
                .withBean(AsyncJobRepository.class,()->mock(AsyncJobRepository.class))
                .withBean(FileParseFlowRunRepository.class,()->mock(FileParseFlowRunRepository.class))
                .withBean(FileParseFlowPlanResolver.class,()->mock(FileParseFlowPlanResolver.class))
                .withBean(FileParseFlowPublicationAdmission.class,()->mock(FileParseFlowPublicationAdmission.class));
    }
    @Test void nativeAdmissionUsesExternalOrderedDependenciesWithoutClaimingAHost() {
        runtime().run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowStageAdmissionPort.class).hasSingleBean(FileParseProductionStageInputs.class)
                    .hasSingleBean(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageAdmission.class);
            assertThat(context).doesNotHaveBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission.class);
        });
    }
    @Test void explicitNativeAdmissionOverrideIsPreserved() {
        var custom=mock(FileParseFlowStageAdmissionPort.class);
        runtime().withBean(FileParseFlowStageAdmissionPort.class,()->custom).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowStageAdmissionPort.class);
            assertThat(context.getBean(FileParseFlowStageAdmissionPort.class)).isSameAs(custom);
        });
    }
    @Test void anInstalledUnitEntryDoesNotReplaceTheOrdinaryStageAdmission() {
        var unit=mock(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowAdmission.class);
        runtime().withBean(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowAdmission.class,()->unit).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowStageAdmissionPort.class);
            var port=context.getBean(FileParseFlowStageAdmissionPort.class);assertThat(port).isNotSameAs(unit);
            var extract=new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(7L,21L,10L,io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,java.util.Map.of("_fileParseUnitId","71"));
            port.prepare(extract);org.mockito.Mockito.verify(unit).prepare(extract);
            var input=new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(7L,21L,10L,io.saasforge.fileparsing.core.stage.FileParseStageCode.INPUT_VALIDATE,java.util.Map.of());
            org.assertj.core.api.Assertions.assertThatThrownBy(()->port.prepare(input)).isInstanceOf(RuntimeException.class);
            org.mockito.Mockito.verify(unit,org.mockito.Mockito.never()).prepare(input);
        });
    }
    @Test void actualUnitAdmissionAndPageInputsAssembleWithoutPublishingAHost() {
        runtime().withConfiguration(AutoConfigurations.of(FileParsingToolFlowUnitAdmissionAutoConfiguration.class))
                .withBean(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class,()->mock(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class))
                .run(context->{
                    assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowStageAdmissionPort.class)
                            .hasSingleBean(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowAdmission.class)
                            .hasSingleBean(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionExtractionInputs.class);
                    assertThat(context).doesNotHaveBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission.class);
                });
    }

    @Test void independentExtractionExportsAndContractUseTheActualUnitEntry() {
        runtime().withConfiguration(AutoConfigurations.of(FileParsingToolFlowUnitAdmissionAutoConfiguration.class,FileParsingToolFlowExtractionOutputsAutoConfiguration.class,FileParsingToolFlowContractsAutoConfiguration.class))
                .withBean(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class,()->mock(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class))
                .withBean(io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier.class,()->mock(io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier.class))
                .withBean(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry.class,()->new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry(java.util.List.of(new io.saasforge.fileparsing.adapter.toolflow.extract.CollectPagesTool())))
                .run(context->{
                    assertThat(context).hasNotFailed().hasSingleBean(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionExtractionOutputs.class)
                            .hasSingleBean(io.saasforge.fileparsing.adapter.toolflow.stage.ExtractionStageContract.class);
                    assertThat(context.getBean(io.saasforge.fileparsing.application.toolflow.stage.FileParseStageContractRegistry.class).require(io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT))
                            .isSameAs(context.getBean(io.saasforge.fileparsing.adapter.toolflow.stage.ExtractionStageContract.class));
                    assertThat(context).doesNotHaveBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission.class);
                });
    }

}
