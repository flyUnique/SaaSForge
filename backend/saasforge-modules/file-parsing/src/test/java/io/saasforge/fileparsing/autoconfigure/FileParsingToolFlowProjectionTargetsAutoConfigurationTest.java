package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionTargets;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowProjectionTargetsAutoConfigurationTest {
    private final ApplicationContextRunner runtime=new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FileParsingToolFlowProjectionTargetsAutoConfiguration.class))
            .withBean(FileParseProfileRepository.class,()->mock(FileParseProfileRepository.class))
            .withBean(FileParseExecutionUnitRepository.class,()->mock(FileParseExecutionUnitRepository.class));
    @Test void actualGroupMetadataIsRequiredAndDoesNotGrantAnExecutableHost() {
        runtime.run(context->assertThat(context).hasNotFailed().doesNotHaveBean(FileParseProductionProjectionTargets.class));
        runtime.withBean(FileParseGroupRepository.class,()->mock(FileParseGroupRepository.class)).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseProductionProjectionTargets.class);
            assertThat(context).doesNotHaveBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission.class);
        });
    }
    @Test void explicitNativeMetadataOverrideIsPreserved() {
        var targets=mock(FileParseProductionProjectionTargets.class);
        runtime.withBean(FileParseGroupRepository.class,()->mock(FileParseGroupRepository.class)).withBean(FileParseProductionProjectionTargets.class,()->targets)
            .run(context->{assertThat(context).hasNotFailed().hasSingleBean(FileParseProductionProjectionTargets.class);assertThat(context.getBean(FileParseProductionProjectionTargets.class)).isSameAs(targets);});
    }
}
