package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.quality.FileParseFlowUnitProofVerifier;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowUnitProofAutoConfigurationTest {
    private ApplicationContextRunner runtime() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowUnitProofAutoConfiguration.class))
                .withBean(ObjectMapper.class,JsonContractSupport::strictMapper)
                .withBean(FileParseFlowPublicationAdmission.class,()->mock(FileParseFlowPublicationAdmission.class))
                .withBean(FileParseToolRegistry.class,()->new FileParseToolRegistry(List.of()));
    }
    @Test void actualUnitSourceProofRequiresTheIndependentNativeFlowProof() {
        runtime().run(context->assertThat(context).hasNotFailed().doesNotHaveBean(FileParseFlowUnitProofVerifier.class));
        runtime().withBean(FileParseFlowProofVerifier.class,()->mock(FileParseFlowProofVerifier.class))
                .run(context->assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowUnitProofVerifier.class));
    }
    @Test void anExplicitUnitSourceVerifierRemainsTheOnlyOne() {
        var custom=mock(FileParseFlowUnitProofVerifier.class);
        runtime().withBean(FileParseFlowProofVerifier.class,()->mock(FileParseFlowProofVerifier.class))
                .withBean(FileParseFlowUnitProofVerifier.class,()->custom).run(context->{
                    assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowUnitProofVerifier.class);
                    assertThat(context.getBean(FileParseFlowUnitProofVerifier.class)).isSameAs(custom);
                });
    }
}
