package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionInvocation;
import io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool;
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

class FileParsingToolFlowProductionExtractionAutoConfigurationTest {
    private ApplicationContextRunner runtime() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowCpuPolicyAutoConfiguration.class,
                FileParsingToolFlowProductionExtractionAutoConfiguration.class,FileParsingToolFlowInvocationAutoConfiguration.class))
                .withBean(FileParseToolRegistry.class,()->new FileParseToolRegistry(List.of(new NativeExtractTool(),new io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool(),new io.saasforge.fileparsing.adapter.toolflow.extract.LayoutExtractTool(),new io.saasforge.fileparsing.adapter.toolflow.extract.MultimodalExtractTool())))
                .withBean(tools.jackson.databind.ObjectMapper.class,io.saasforge.common.json.JsonContractSupport::strictMapper)
                .withBean(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class,()->mock(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseStageReceiptRepository.class,()->mock(io.saasforge.fileparsing.port.FileParseStageReceiptRepository.class))
                .withBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository.class,()->mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository.class))
                .withBean(io.saasforge.ocr.port.OcrNativeRecognitionRepository.class,()->mock(io.saasforge.ocr.port.OcrNativeRecognitionRepository.class))
                .withBean(io.saasforge.ai.port.AiNativeModelRepository.class,()->mock(io.saasforge.ai.port.AiNativeModelRepository.class))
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
    }
    @Test void nativeProductionFactoriesAreInstalledBeforeTheQualifiedInvocationDirectory() {
        runtime().run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseExtractionInvocation.BindingResolver.class).hasSingleBean(FileParseFlowToolInvocationPort.class);
            var port=context.getBean(FileParseFlowToolInvocationPort.class);
            assertThat(port.supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT,new ToolRef("document.native-extract","1"))).isTrue();
            assertThat(port.supports(FileParseFlowOwner.Kind.DEBUG_CASE,new ToolRef("document.native-extract","1"))).isFalse();
            assertThat(port.supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT,new ToolRef("document.ocr-extract","1"))).isFalse();
            assertThat(port.supports(FileParseFlowOwner.Kind.PRODUCTION_STAGE,new ToolRef("document.native-extract","1"))).isFalse();
            assertThat(context).doesNotHaveBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission.class);
        });
    }
    @Test void ocrAndLayoutRequireBothActualTargetResolverAndNativeExecutor() {
        var targetType=io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets.class;
        var serviceType=io.saasforge.ocr.application.NativeOcrRecognitionService.class;
        runtime().withBean(targetType,()->mock(targetType)).run(context->assertThat(context.getBean(FileParseFlowToolInvocationPort.class)
                .supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT,new ToolRef("document.ocr-extract","1"))).isFalse());
        runtime().withBean(serviceType,()->mock(serviceType)).run(context->assertThat(context.getBean(FileParseFlowToolInvocationPort.class)
                .supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT,new ToolRef("document.ocr-extract","1"))).isFalse());
        runtime().withBean(targetType,()->mock(targetType)).withBean(serviceType,()->mock(serviceType)).run(context->{
            var port=context.getBean(FileParseFlowToolInvocationPort.class);
            assertThat(port.supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT,new ToolRef("document.ocr-extract","1"))).isTrue();
            assertThat(port.supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT,new ToolRef("document.layout-extract","1"))).isTrue();
            assertThat(port.supports(FileParseFlowOwner.Kind.DEBUG_CASE,new ToolRef("document.ocr-extract","1"))).isFalse();
        });
    }
    @Test void aiRequiresActualTargetRequestBuilderAndNativeExecutor() {
        var target=io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets.class;
        var requests=io.saasforge.fileparsing.adapter.ai.FileParseAiNativeRequests.class;
        var executor=io.saasforge.ai.application.NativeAiModelTurnService.class;
        runtime().withBean(target,()->mock(target)).withBean(executor,()->mock(executor)).run(context->assertThat(context.getBean(FileParseFlowToolInvocationPort.class)
                .supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT,new ToolRef("document.ai-extract","1"))).isFalse());
        runtime().withBean(target,()->mock(target)).withBean(requests,()->mock(requests)).withBean(executor,()->mock(executor)).run(context->{
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(FileParseFlowToolInvocationPort.class).supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT,new ToolRef("document.ai-extract","1"))).isTrue();
        });
    }
    @Test void explicitOwnerBindingResolverIsPreserved() {
        var bindings=mock(FileParseExtractionInvocation.BindingResolver.class);
        runtime().withBean(FileParseExtractionInvocation.BindingResolver.class,()->bindings).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseExtractionInvocation.BindingResolver.class);
            assertThat(context.getBean(FileParseExtractionInvocation.BindingResolver.class)).isSameAs(bindings);
        });
    }
}
