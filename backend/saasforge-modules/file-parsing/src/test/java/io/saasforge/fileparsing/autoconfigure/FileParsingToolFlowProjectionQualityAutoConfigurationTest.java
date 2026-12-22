package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.quality.FileParseQualityFlowProjectionService;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseProjectionFlowReplayer;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPureReplayBudget;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPureReplaySources;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowProjectionQualityAutoConfigurationTest {
    private ApplicationContextRunner runtime(boolean budget) {
        var runtime = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowProjectionQualityAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(FileParseProjectionTransformRegistry.class, () -> FileParseProjectionTransformRegistry.builtins(new ObjectMapper()))
                .withBean(FileParseFlowPublicationAdmission.class, () -> mock(FileParseFlowPublicationAdmission.class))
                .withBean(FileParseFlowExpressionAdapter.class, () -> mock(FileParseFlowExpressionAdapter.class))
                .withBean(FileParseToolRegistry.class, () -> new FileParseToolRegistry(List.of()))
                .withBean(FileParseFlowProofVerifier.class, () -> mock(FileParseFlowProofVerifier.class))
                .withBean(FileParseArtifactRepository.class, () -> mock(FileParseArtifactRepository.class))
                .withBean(FileParseGroupRepository.class, () -> mock(FileParseGroupRepository.class))
                .withBean(FileParseExecutionUnitRepository.class, () -> mock(FileParseExecutionUnitRepository.class))
                .withBean(FileParseStageReceiptRepository.class, () -> mock(FileParseStageReceiptRepository.class))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class));
        return budget ? runtime.withBean(FileParseFlowPureReplayBudget.class, () -> mock(FileParseFlowPureReplayBudget.class)) : runtime;
    }
    @Test void nativeBudgetSourcesAndProofInstallTheRealQualityProjectionService() {
        runtime(true).run(context -> assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowPureReplaySources.class)
                .hasSingleBean(FileParseProjectionFlowReplayer.class).hasSingleBean(FileParseQualityFlowProjectionService.class));
    }
    @Test void missingNativeBudgetCannotAdvertisePureReplay() {
        runtime(false).run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(FileParseProjectionFlowReplayer.class)
                .doesNotHaveBean(FileParseQualityFlowProjectionService.class));
    }
}
