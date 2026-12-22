package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileInspection;
import io.saasforge.fileparsing.adapter.toolflow.extract.AiNativeInspection;
import io.saasforge.fileparsing.adapter.toolflow.extract.OcrNativeInspection;
import io.saasforge.fileparsing.adapter.toolflow.extract.OcrNativeQualitySource;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry;
import io.saasforge.fileparsing.port.FileParseDebugStagingRepository;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeInspectionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowQualityEvidencePort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadOnlyNativeInspection;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import io.saasforge.ai.port.AiNativeModelRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowNativeInspectionAutoConfigurationTest {
    private ApplicationContextRunner registry() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                FileParsingToolFlowNativeInspectionAutoConfiguration.class,FileParsingToolFlowQualityAutoConfiguration.class));
    }
    @Test void defaultReadOnlyAndRecoveryPortsShareOneActualRegistryWithoutClaimingAnyMissingSource() {
        registry().run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowNativeInspectionRegistry.class)
                    .hasSingleBean(FileParseFlowReadOnlyNativeInspection.class).hasSingleBean(FileParseFlowNativeInspectionPort.class)
                    .doesNotHaveBean(OcrNativeInspection.class).doesNotHaveBean(AiNativeInspection.class).doesNotHaveBean(FileParseFlowQualityEvidencePort.class);
            assertThat(context.getBean(FileParseFlowReadOnlyNativeInspection.class)).isSameAs(context.getBean(FileParseFlowNativeInspectionPort.class));
        });
    }
    @Test void realOwningSourcePortsInstallTheirInspectorsAndOnlyActualOcrConfidenceAuthority() {
        registry().withBean(OcrNativeRecognitionRepository.class,()->mock(OcrNativeRecognitionRepository.class))
                .withBean(AiNativeModelRepository.class,()->mock(AiNativeModelRepository.class))
                .withBean(FileParseDebugStagingRepository.class,()->mock(FileParseDebugStagingRepository.class))
                .withBean(FileParseResourceAdmission.class,()->mock(FileParseResourceAdmission.class))
                .withBean(FileParseFlowRecoveryRepository.class,()->mock(FileParseFlowRecoveryRepository.class))
                .withBean(FileParseToolRegistry.class,()->new FileParseToolRegistry(java.util.List.of()))
                .run(context->assertThat(context).hasNotFailed().hasSingleBean(OcrNativeInspection.class).hasSingleBean(AiNativeInspection.class)
                        .hasSingleBean(DebugNativeFileInspection.class).hasSingleBean(OcrNativeQualitySource.class).hasSingleBean(FileParseFlowQualityEvidencePort.class));
    }
    @Test void explicitQualifiedInspectionRegistryIsNotShadowed() {
        var explicit=new FileParseFlowNativeInspectionRegistry(java.util.List.of());
        registry().withBean(FileParseFlowNativeInspectionRegistry.class,()->explicit).run(context->{
            assertThat(context).hasNotFailed();assertThat(context.getBean(FileParseFlowNativeInspectionPort.class)).isSameAs(explicit);});
    }
}
