package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.aviator.autoconfigure.AviatorExpressionProviderAutoConfiguration;
import io.saasforge.expression.aviator.autoconfigure.ExpressionRuntimeAutoConfiguration;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowReducer;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class FileParsingToolFlowAutoConfigurationTest {
    private ApplicationContextRunner runtime() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                AviatorExpressionProviderAutoConfiguration.class,ExpressionRuntimeAutoConfiguration.class,
                FileParsingToolFlowToolsAutoConfiguration.class,FileParsingToolFlowRuntimeAutoConfiguration.class))
                .withBean(FileParseProjectionTransformRegistry.class,()->FileParseProjectionTransformRegistry.builtins(JsonContractSupport.strictMapper()));
    }
    @Test void coreMechanismsAndActualSoftwareToolsAreInstalledWithoutSwitchesOrSupplierCredentials() {
        runtime().run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowExpressionAdapter.class)
                    .hasSingleBean(FileParseFlowCompiler.class).hasSingleBean(FileParseFlowReducer.class)
                    .hasSingleBean(FileParseToolRegistry.class)
                    .hasSingleBean(io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas.class);
            var expression=context.getBean(FileParseToolRegistry.class).require("expression.eval","1");
            assertThat(expression).isInstanceOf(io.saasforge.fileparsing.port.toolflow.FileParseExpressionEvaluationTool.class);
            assertThat(((io.saasforge.fileparsing.port.toolflow.FileParseExpressionEvaluationTool)expression).resultType())
                    .isEqualTo(io.saasforge.expression.model.ExpectedResultType.BOOLEAN);
            assertThat(context.getBean(FileParseToolRegistry.class).list()).hasSize(17)
                    .allSatisfy(tool -> assertThat(tool.descriptor().version()).isEqualTo("1"));
            assertThat(context).doesNotHaveBean(FileParseFlowHostAdmission.class);
        });
    }
    @Test void explicitToolRegistryIsPreservedAndIncompleteRuntimeCannotAdvertiseAHost() {
        var explicit=new FileParseToolRegistry(java.util.List.of());
        runtime().withBean(FileParseToolRegistry.class,()->explicit).run(context->{
            assertThat(context).hasNotFailed();assertThat(context.getBean(FileParseToolRegistry.class)).isSameAs(explicit);
            assertThat(context).doesNotHaveBean(FileParseFlowHostAdmission.class);
        });
    }
    @Test void exactNativePlanLookupIsDefaultWithOwningRepositoriesWithoutGrantingHostReadiness() {
        runtime().withConfiguration(AutoConfigurations.of(FileParsingToolFlowNativePlanAutoConfiguration.class))
                .withBean(io.saasforge.fileparsing.port.FileParseProfileRepository.class,()->org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseProfileRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseDebugRepository.class,()->org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseDebugRepository.class))
                .run(context->{assertThat(context).hasNotFailed().hasSingleBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver.class)
                        .doesNotHaveBean(FileParseFlowHostAdmission.class);});
    }

}
