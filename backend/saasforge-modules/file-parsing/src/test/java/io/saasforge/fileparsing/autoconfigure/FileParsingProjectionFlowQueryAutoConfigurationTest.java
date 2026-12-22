package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.toolflow.query.FileParseProjectionFlowQueryService;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadAccess;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingProjectionFlowQueryAutoConfigurationTest {
    private ApplicationContextRunner runner() {
        var json=new JsonMapper();
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingProjectionFlowQueryAutoConfiguration.class))
                .withBean(ObjectMapper.class,()->json).withBean(FileParseProjectionTransformRegistry.class,()->FileParseProjectionTransformRegistry.builtins(json))
                .withBean(FileParseRequestRepository.class,()->mock(FileParseRequestRepository.class))
                .withBean(FileParseStageReceiptRepository.class,()->mock(FileParseStageReceiptRepository.class))
                .withBean(FileParseProfileRepository.class,()->mock(FileParseProfileRepository.class))
                .withBean(FileParseExecutionUnitRepository.class,()->mock(FileParseExecutionUnitRepository.class))
                .withBean(FileParseArtifactRepository.class,()->mock(FileParseArtifactRepository.class));
    }
    @Test void theReadMechanismNeedsActualCurrentSourceAccessAndNoRuntimeFlowIdentityOrFlag() {
        runner().withBean(FileParseFlowReadAccess.class,()->mock(FileParseFlowReadAccess.class))
                .run(context->assertThat(context).hasSingleBean(FileParseProjectionFlowQueryService.class));
    }
    @Test void missingCurrentAccessNeverInstallsAnAuthorizationBypass() {
        runner().run(context->assertThat(context).doesNotHaveBean(FileParseProjectionFlowQueryService.class));
    }
    @Test void anExplicitReadImplementationIsPreserved() {
        var custom=mock(FileParseProjectionFlowQueryService.class);
        runner().withBean(FileParseFlowReadAccess.class,()->mock(FileParseFlowReadAccess.class))
                .withBean(FileParseProjectionFlowQueryService.class,()->custom)
                .run(context->assertThat(context.getBean(FileParseProjectionFlowQueryService.class)).isSameAs(custom));
    }
}
