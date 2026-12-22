package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.capability.BuiltinNormalizeProcessor;
import io.saasforge.fileparsing.adapter.capability.FileParseNormalizationFlows;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionTargets;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageAdmission;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProjectionFrames;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseStageContractRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowNormalizationAutoConfigurationTest {
    private ApplicationContextRunner runtime(boolean execution) {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowNormalizationAutoConfiguration.class,FileParsingToolFlowContractsAutoConfiguration.class))
                .withBean(ObjectMapper.class,ObjectMapper::new).withBean(BuiltinNormalizeProcessor.class,()->new BuiltinNormalizeProcessor(new ObjectMapper()))
                .withBean(FileParseProductionProjectionTargets.class,()->mock(FileParseProductionProjectionTargets.class))
                .withBean(FileParseProjectionFrames.class,()->mock(FileParseProjectionFrames.class))
                .withBean(FileParseExecutionUnitRepository.class,()->mock(FileParseExecutionUnitRepository.class))
                .withBean(FileParseProductionStageAdmission.class,()->mock(FileParseProductionStageAdmission.class))
                .withBean(FileParseFlowStageAdmissionPort.class,()->mock(FileParseFlowStageAdmissionPort.class));
        return execution?runner.withBean(FileParseProjectionStageFlowPort.class,()->mock(FileParseProjectionStageFlowPort.class)):runner;
    }
    @Test void completeExternalGroupExecutionInstallsNativeNormalizationMechanismAndContractWithoutAFlag() {
        runtime(true).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseNormalizationFlows.class).hasBean("fileParseFlowNormalizeContract");
            assertThat(context.getBean(FileParseStageContractRegistry.class).require(FileParseStageCode.NORMALIZE)).isSameAs(context.getBean("fileParseFlowNormalizeContract"));
            assertThat(context).doesNotHaveBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission.class);
        });
    }
    @Test void missingActualGroupExecutorDoesNotOfferANormalizationContract() {
        runtime(false).run(context->{
            assertThat(context).hasNotFailed().doesNotHaveBean(FileParseNormalizationFlows.class).doesNotHaveBean("fileParseFlowNormalizeContract");
            assertThat(context.getBean(FileParseStageContractRegistry.class).all()).isEmpty();
        });
    }
    @Test void explicitNativeCoordinatorOverrideIsPreserved() {
        var override=mock(FileParseNormalizationFlows.class);
        runtime(true).withBean(FileParseNormalizationFlows.class,()->override).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseNormalizationFlows.class);assertThat(context.getBean(FileParseNormalizationFlows.class)).isSameAs(override);
        });
    }
}
