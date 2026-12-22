package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParsePreprocessInvocation;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfInspectTool;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowInvocationRouter;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowProductionPreprocessAutoConfigurationTest {
    private ApplicationContextRunner runtime() {return runtime(true);}
    private ApplicationContextRunner runtime(boolean unitOwner) {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowCpuPolicyAutoConfiguration.class,
                FileParsingToolFlowProductionPreprocessAutoConfiguration.class,FileParsingToolFlowInvocationAutoConfiguration.class))
                .withBean(FileParseToolRegistry.class,()->new FileParseToolRegistry(List.of(new PdfInspectTool(),new io.saasforge.fileparsing.adapter.toolflow.preprocess.RegionCropTool(),new io.saasforge.fileparsing.adapter.toolflow.preprocess.ImageNormalizeTool())))
                .withBean(FileParseRequestRepository.class,()->mock(FileParseRequestRepository.class))
                .withBean(FileParseProfileRepository.class,()->mock(FileParseProfileRepository.class))
                .withBean(FileParseArtifactRepository.class,()->mock(FileParseArtifactRepository.class))
                .withBean(FileParseFlowPlanResolver.class,()->mock(FileParseFlowPlanResolver.class))
                .withBean(FileParseFlowTargetBindingPort.class,()->mock(FileParseFlowTargetBindingPort.class))
                .withBean(FileParseArtifactPort.class,()->mock(FileParseArtifactPort.class))
                .withBean(FileParseFlowArtifactAuthorityPort.class,()->mock(FileParseFlowArtifactAuthorityPort.class))
                .withBean(FileParseFlowPreprocessRepository.class,()->mock(FileParseFlowPreprocessRepository.class))
                .withBean(FileParseFlowNativeCallService.class,()->mock(FileParseFlowNativeCallService.class))
                .withBean(ProductionFlowArtifactAdapter.class,()->mock(ProductionFlowArtifactAdapter.class))
                .withBean(FileParsePreprocessRegistry.class,()->new FileParsePreprocessRegistry(List.of()))
                .withBean(FileParseResourceAdmission.class,()->mock(FileParseResourceAdmission.class))
                .withBean(FileParseResourceCalls.class,()->mock(FileParseResourceCalls.class));
        return unitOwner?runner.withBean(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowOwners.class,
                ()->mock(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowOwners.class)):runner;
    }
    @Test void unitToolsAreNotAdvertisedWithoutTheIndependentNativeUnitOwnerVerifier() {
        runtime(false).run(context->{
            assertThat(context).hasNotFailed();var port=context.getBean(FileParseFlowToolInvocationPort.class);
            assertThat(port.supports(FileParseFlowOwner.Kind.PRODUCTION_STAGE,new ToolRef("pdf.inspect","1"))).isTrue();
            assertThat(port.supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT,new ToolRef("region.crop","1"))).isFalse();
        });
    }
    @Test void nativeProductionFactoriesAreInstalledBeforeTheQualifiedInvocationDirectory() {
        runtime().run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParsePreprocessInvocation.BindingResolver.class).hasSingleBean(FileParseFlowToolInvocationPort.class);
            var port=context.getBean(FileParseFlowToolInvocationPort.class);
            assertThat(port.supports(FileParseFlowOwner.Kind.PRODUCTION_STAGE,new ToolRef("pdf.inspect","1"))).isTrue();
            assertThat(port.supports(FileParseFlowOwner.Kind.DEBUG_CASE,new ToolRef("pdf.inspect","1"))).isFalse();
            assertThat(port.supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT,new ToolRef("region.crop","1"))).isTrue();
            assertThat(port.supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT,new ToolRef("pdf.inspect","1"))).isFalse();
            assertThat(port.supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT,new ToolRef("image.normalize","1"))).isFalse();
            assertThat(context).doesNotHaveBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission.class);
        });
    }
    @Test void explicitOwnerBindingResolverIsPreserved() {
        var bindings=mock(FileParsePreprocessInvocation.BindingResolver.class);
        runtime().withBean(FileParsePreprocessInvocation.BindingResolver.class,()->bindings).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParsePreprocessInvocation.BindingResolver.class);
            assertThat(context.getBean(FileParsePreprocessInvocation.BindingResolver.class)).isSameAs(bindings);
        });
    }
}
