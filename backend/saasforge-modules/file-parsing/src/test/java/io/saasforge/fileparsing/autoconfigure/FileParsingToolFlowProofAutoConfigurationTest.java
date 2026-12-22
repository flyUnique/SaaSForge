package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowProofAutoConfigurationTest {
    private ApplicationContextRunner runtime() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowProofAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(FileParseFlowProofRepository.class, () -> mock(FileParseFlowProofRepository.class))
                .withBean(FileParseFlowPlanResolver.class, () -> mock(FileParseFlowPlanResolver.class))
                .withBean(FileParseToolRegistry.class, () -> new FileParseToolRegistry(List.of()));
    }
    @Test void independentProofMechanismDoesNotGrantMissingOwnerQualification() {
        runtime().run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowProofVerifier.class).hasSingleBean(FileParseFlowProofMetadataPort.class);
            assertThat(context.getBean(FileParseFlowProofMetadataPort.class).supports(FileParseFlowOwner.Kind.PRODUCTION_STAGE)).isFalse();
            assertThat(context).doesNotHaveBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission.class);
        });
    }
    @Test void registeredSourcesAndWholePortOverridesRemainExplicit() {
        var source = mock(FileParseFlowProofMetadataPort.class);
        runtime().withBean(FileParseFlowProofMetadataPort.Registration.class, () -> new FileParseFlowProofMetadataPort.Registration(
                Set.of(FileParseFlowOwner.Kind.PRODUCTION_STAGE), source)).run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(FileParseFlowProofMetadataPort.class).supports(FileParseFlowOwner.Kind.PRODUCTION_STAGE)).isTrue();
                    assertThat(context.getBean(FileParseFlowProofMetadataPort.class).supports(FileParseFlowOwner.Kind.DEBUG_CASE)).isFalse();
                });
        runtime().withBean(FileParseFlowProofMetadataPort.class, () -> source).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowProofMetadataPort.class);
            assertThat(context.getBean(FileParseFlowProofMetadataPort.class)).isSameAs(source);
        });
    }
    @Test void actualProductionSourceAndStageExecutorAreOrderedIndependentlyOfProviderCredentials() {
        runtime().withConfiguration(AutoConfigurations.of(FileParsingToolFlowProductionProofAutoConfiguration.class,
                        FileParsingToolFlowStageExecutionAutoConfiguration.class))
                .withBean(java.time.Clock.class,java.time.Clock::systemUTC)
                .withBean(io.saasforge.fileparsing.port.FileParseRequestRepository.class,()->mock(io.saasforge.fileparsing.port.FileParseRequestRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseProfileRepository.class,()->mock(io.saasforge.fileparsing.port.FileParseProfileRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class,()->mock(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseStageReceiptRepository.class,()->mock(io.saasforge.fileparsing.port.FileParseStageReceiptRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseArtifactRepository.class,()->mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class))
                .withBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository.class,()->mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository.class))
                .withBean(io.saasforge.ocr.port.OcrNativeRecognitionRepository.class,()->mock(io.saasforge.ocr.port.OcrNativeRecognitionRepository.class))
                .withBean(io.saasforge.ai.port.AiNativeModelRepository.class,()->mock(io.saasforge.ai.port.AiNativeModelRepository.class))
                .withBean(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry.class,
                        ()->mock(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry.class))
                .withBean(io.saasforge.asynctask.port.AsyncJobRepository.class,()->mock(io.saasforge.asynctask.port.AsyncJobRepository.class))
                .withBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository.class,()->mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository.class))
                .withBean(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService.class,
                        ()->mock(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService.class))
                .run(context->{
                    assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowProofVerifier.class)
                            .hasSingleBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowStageExecutionPort.class);
                    var metadata=context.getBean(FileParseFlowProofMetadataPort.class);
                    assertThat(metadata.supports(FileParseFlowOwner.Kind.PRODUCTION_STAGE)).isTrue();
                    assertThat(metadata.supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT)).isTrue();
                });
    }
}
