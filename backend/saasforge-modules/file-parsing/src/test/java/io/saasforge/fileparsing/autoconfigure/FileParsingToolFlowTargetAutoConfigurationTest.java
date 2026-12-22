package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.expression.aviator.autoconfigure.AviatorExpressionProviderAutoConfiguration;
import io.saasforge.expression.aviator.autoconfigure.ExpressionRuntimeAutoConfiguration;
import io.saasforge.fileparsing.adapter.preprocess.PdfInspectPreprocessOperation;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfInspectTool;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import io.saasforge.fileparsing.port.toolflow.FileParseOcrTargetEquivalence;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.application.OcrProviderRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowTargetAutoConfigurationTest {
    private ApplicationContextRunner runtime() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AviatorExpressionProviderAutoConfiguration.class,ExpressionRuntimeAutoConfiguration.class,
                FileParsingToolFlowRuntimeAutoConfiguration.class,FileParsingToolFlowImplementationAutoConfiguration.class,
                FileParsingToolFlowPreprocessTargetsAutoConfiguration.class,FileParsingToolFlowExtractionTargetsAutoConfiguration.class,FileParsingToolFlowTargetAutoConfiguration.class))
                .withBean(FileParseToolRegistry.class,()->new FileParseToolRegistry(List.of(new PdfInspectTool())))
                .withBean(FileParsePreprocessRegistry.class,()->new FileParsePreprocessRegistry(List.of(new PdfInspectPreprocessOperation(mock(io.saasforge.fileparsing.adapter.capability.FileParsePdfInspector.class)))))
                .withBean("fileParseFlowCpuPolicy",FileParseResourcePolicy.class,()->new FileParseResourcePolicy(false,Set.of(),"cpu:local",4,2,1000,Duration.ofMinutes(1),Duration.ofSeconds(30)));
    }
    @Test void actualPreviewAndNativeTargetMetadataExistWhileMissingHostProofStillRefusesPublication() {
        runtime().run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowPublicationAdmission.class).hasSingleBean(FileParseFlowTargetBindingPort.class)
                    .hasSingleBean(io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionNativeTargets.class);
            var admission=context.getBean(FileParseFlowPublicationAdmission.class);
            var definition=FileParseFlowDefinition.parse("""
                    {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"FOREACH","id":"sources","parallelism":2,"maximumItems":3,"failurePolicy":"REQUIRE_ALL",
                    "items":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/sources"},"body":{"type":"TOOL","id":"inspect","tool":{"code":"pdf.inspect","version":"1"},
                    "inputs":{"source":{"type":"REFERENCE","from":"ITEM","pointer":"/source"}},"parameters":{},"retry":{"maxAttempts":1}}}}
                    """);
            var preview=admission.preview(io.saasforge.expression.model.ExpressionScopeKey.app(21L),"profile",1,FileParseStageCode.PREPROCESS,definition);
            assertThat(preview.stageContract()).isEqualTo(context.getBean(FileParseFlowStageSchemas.class).require(FileParseStageCode.PREPROCESS));
            assertThat(preview.plan().targetBindings()).containsOnlyKeys("inspect");
            var request=new FileParseFlowCompileRequest(definition,FileParseStageCode.PREPROCESS,preview.stageContract().input(),io.saasforge.expression.model.ExpressionScopeKey.app(21L),
                    "profile",1,io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits.defaults(),FileParseFlowCompileRequest.Mode.PUBLISH);
            assertThatThrownBy(()->admission.freeze(request)).isInstanceOf(IllegalStateException.class).hasMessage("FLOW_HOST_NOT_READY");
        });
    }
    @Test void ocrTargetSourceInstallsOnlyWithTheActualNativeExecutorAndCatalogues() {
        var profiles=io.saasforge.ocr.application.OcrExecutionProfileRegistry.empty();
        var providers=new io.saasforge.ocr.application.OcrProviderRegistry(List.of(mockProvider()),null);
        runtime().withBean(io.saasforge.ocr.application.OcrExecutionProfileRegistry.class,()->profiles)
            .withBean(io.saasforge.ocr.application.OcrProviderRegistry.class,()->providers)
            .run(context->assertThat(context).doesNotHaveBean(io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets.class));
        runtime().withBean(io.saasforge.ocr.application.OcrExecutionProfileRegistry.class,()->profiles)
            .withBean(io.saasforge.ocr.application.OcrProviderRegistry.class,()->providers)
            .withBean(io.saasforge.ocr.application.NativeOcrRecognitionService.class,()->mock(io.saasforge.ocr.application.NativeOcrRecognitionService.class))
            .run(context->assertThat(context).hasNotFailed().hasSingleBean(io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets.class));
    }
    @Test
    void ocrTargetSourceUsesOnlyTheExplicitHistoricalEquivalencePort() {
        FileParseOcrTargetEquivalence equivalence = check -> false;
        runtime().withBean(OcrExecutionProfileRegistry.class, OcrExecutionProfileRegistry::empty)
                .withBean(OcrProviderRegistry.class, () -> new OcrProviderRegistry(List.of(mockProvider()), null))
                .withBean(NativeOcrRecognitionService.class, () -> mock(NativeOcrRecognitionService.class))
                .withBean(FileParseOcrTargetEquivalence.class, () -> equivalence)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(FileParseOcrNativeTargets.class);
                    assertThat(ReflectionTestUtils.getField(context.getBean(FileParseOcrNativeTargets.class), "equivalence"))
                            .isSameAs(equivalence);
                });
    }

    private io.saasforge.ocr.port.OcrProvider mockProvider() {
        return new io.saasforge.ocr.port.OcrProvider() {
            public String providerCode() {return "controlled";}
            public io.saasforge.ocr.domain.OcrProviderResult recognize(OcrProviderRequest request) {throw new AssertionError("no dispatch");}
        };
    }
    @Test void anExplicitActualTargetResolverIsPreserved() {
        var targets=mock(FileParseFlowTargetBindingPort.class);
        runtime().withBean(FileParseFlowTargetBindingPort.class,()->targets).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowTargetBindingPort.class);
            assertThat(context.getBean(FileParseFlowTargetBindingPort.class)).isSameAs(targets);
        });
    }
}
