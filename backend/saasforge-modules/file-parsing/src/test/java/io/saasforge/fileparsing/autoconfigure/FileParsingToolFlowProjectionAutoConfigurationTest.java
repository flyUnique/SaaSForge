package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionTargets;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageAdmission;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProjectionFrames;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseStageContractRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageExecutionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowProjectionAutoConfigurationTest {
    private ApplicationContextRunner runtime(boolean proof) {
        var runtime = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                FileParsingToolFlowProjectionAutoConfiguration.class, FileParsingToolFlowContractsAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new).withBean(Clock.class, Clock::systemUTC)
                .withBean(FileParseProductionStageAdmission.class, () -> mock(FileParseProductionStageAdmission.class))
                .withBean(FileParseProductionProjectionTargets.class, () -> mock(FileParseProductionProjectionTargets.class))
                .withBean(FileParseFlowStageAdmissionPort.class, () -> mock(FileParseFlowStageAdmissionPort.class))
                .withBean(FileParseFlowStageExecutionPort.class, () -> mock(FileParseFlowStageExecutionPort.class))
                .withBean(FileParseArtifactRepository.class, () -> mock(FileParseArtifactRepository.class))
                .withBean(FileParseGroupRepository.class, () -> mock(FileParseGroupRepository.class))
                .withBean(io.saasforge.fileparsing.application.quality.FileParseQualityFlowProjectionService.class,
                        () -> mock(io.saasforge.fileparsing.application.quality.FileParseQualityFlowProjectionService.class));
        return proof ? runtime.withBean(FileParseFlowProofVerifier.class, () -> mock(FileParseFlowProofVerifier.class)) : runtime;
    }
    @Test void actualNativeSourcesAndProofInstallAllPureGroupContractsWithoutAFlag() {
        runtime(true).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(FileParseProjectionFrames.class).hasSingleBean(FileParseProjectionStageFlowPort.class);
            var contracts = context.getBean(FileParseStageContractRegistry.class);
            assertThat(contracts.all()).extracting(io.saasforge.fileparsing.port.toolflow.FileParseStageContract::stageCode)
                    .containsExactlyInAnyOrderElementsOf(Set.of(FileParseStageCode.CLEAN, FileParseStageCode.MAP, FileParseStageCode.AGGREGATE));
            assertThat(context).doesNotHaveBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission.class);
        });
    }
    @Test void missingIndependentProofCannotOfferGroupExecutionOrContracts() {
        runtime(false).run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(FileParseProjectionStageFlowPort.class);
            assertThat(context.getBean(FileParseStageContractRegistry.class).all()).isEmpty();
        });
    }
    @Test void explicitProjectionPortOverrideRemainsOwnedByTheInstaller() {
        var override = mock(FileParseProjectionStageFlowPort.class);
        runtime(true).withBean(FileParseProjectionStageFlowPort.class, () -> override).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(FileParseProjectionStageFlowPort.class);
            assertThat(context.getBean(FileParseProjectionStageFlowPort.class)).isSameAs(override);
        });
    }
}
