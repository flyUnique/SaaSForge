package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParsePreprocessNativeTargets;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfInspectTool;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowNativeTargetBindings;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseFlowNativeTargetBindingsTest {
    private final PdfInspectTool tool=new PdfInspectTool();
    private final FileParsePreprocessOperation operation=org.mockito.Mockito.spy(new io.saasforge.fileparsing.adapter.preprocess.PdfInspectPreprocessOperation(
            mock(io.saasforge.fileparsing.adapter.capability.FileParsePdfInspector.class)));
    private final FileParseResourcePolicy cpu=new FileParseResourcePolicy(false,Set.of(),"cpu:local",4,2,1000,Duration.ofMinutes(1),Duration.ofSeconds(30));
    private static final ExpressionImplementationManifest IMPLEMENTATION=new ExpressionImplementationManifest(Map.of("controlled-runtime","sha256:"+"a".repeat(64)),Map.of(),Map.of());
    private static String node(String id) {return "{\"type\":\"TOOL\",\"id\":\""+id+"\",\"tool\":{\"code\":\"pdf.inspect\",\"version\":\"1\"},\"inputs\":{\"source\":{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/source\"}},\"parameters\":{},\"retry\":{\"maxAttempts\":1}}";}
    private FileParseFlowCompileRequest request(Long app) {
        String body="{\"type\":\"FALLBACK\",\"id\":\"choice\",\"attempts\":[{\"code\":\"primary\",\"body\":"+node("first")+"},{\"code\":\"backup\",\"body\":"+node("second")+"}],\"continueOn\":{\"qualityRejected\":true,\"contentReasons\":[]}}";
        return new FileParseFlowCompileRequest(FileParseFlowDefinition.parse("{\"schemaVersion\":\"file-parse-tool-flow/v1\",\"body\":"+body+"}"),FileParseStageCode.PREPROCESS,
                new FileParseFlowPortSchema(tool.descriptor().inputSchema()),ExpressionScopeKey.app(app),"profile-test",1,FileParseFlowLimits.defaults(),FileParseFlowCompileRequest.Mode.PUBLISH);
    }
    @Test void bindsEveryStaticNativeBranchToItsActualOperationAndConsumerAppWithoutExecution() {
        when(operation.identity()).thenReturn(tool.operation());var tools=new FileParseToolRegistry(List.of(tool));
        var source=new FileParsePreprocessNativeTargets(new FileParsePreprocessRegistry(List.of(operation)),cpu,IMPLEMENTATION,new io.saasforge.fileparsing.config.FileParsingProperties());
        var bindings=new FileParseFlowNativeTargetBindings(tools,List.of(source));
        try(var runtime=new FileParseToolFlowTestRuntime()) {
            var compiler=new FileParseFlowCompiler(tools,runtime.expressions);
            for(Long app:List.of(21L,22L)) {
                var request=request(app);var result=bindings.qualify(request,compiler.compile(request));
                assertThat(result).containsOnlyKeys("first","second");
                for(var pin:result.values()) {
                    assertThat(pin.consumerAppId()).isEqualTo(app);assertThat(pin.kind()).isEqualTo(FileParseFlowToolTargetBinding.Kind.PREPROCESS);
                    assertThat(pin.targetCode()).isEqualTo(tool.operation().code());assertThat(pin.targetDefinitionDigest()).isEqualTo(tool.operation().digest());
                    assertThat(pin.bindingDigest()).isEqualTo(tool.operation().digest());assertThat(pin.implementation().configuration()).containsKey("preprocess-resource-policy");
                }
            }
        }
        verify(operation,never()).execute(any(),any());verify(operation,never()).executeAdmitted(any(),any());
    }
    @Test void missingActualOperationOrNativeSourceRefusesQualificationInsteadOfTrustingTheSoftwareDirectory() {
        var tools=new FileParseToolRegistry(List.of(tool));
        var empty=new FileParseFlowNativeTargetBindings(tools,List.of());
        var missing=new FileParseFlowNativeTargetBindings(tools,List.of(new FileParsePreprocessNativeTargets(new FileParsePreprocessRegistry(List.of()),cpu,IMPLEMENTATION,new io.saasforge.fileparsing.config.FileParsingProperties())));
        try(var runtime=new FileParseToolFlowTestRuntime()) {
            var request=request(21L);var plan=new FileParseFlowCompiler(tools,runtime.expressions).compile(request);
            assertThatThrownBy(()->empty.qualify(request,plan)).isInstanceOf(IllegalArgumentException.class).hasMessage("FLOW_NATIVE_TARGET_UNAVAILABLE");
            assertThatThrownBy(()->missing.qualify(request,plan)).isInstanceOf(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.class);
        }
    }
    @Test void aChangedActualNativeLimitChangesTheFrozenBindingWithoutChangingTheOperationIdentity() {
        when(operation.identity()).thenReturn(tool.operation());
        var properties=new io.saasforge.fileparsing.config.FileParsingProperties();
        var source=new FileParsePreprocessNativeTargets(new FileParsePreprocessRegistry(List.of(operation)),cpu,IMPLEMENTATION,properties);
        var tools=new FileParseToolRegistry(List.of(tool));var bindings=new FileParseFlowNativeTargetBindings(tools,List.of(source));
        try(var runtime=new FileParseToolFlowTestRuntime()) {
            var request=request(21L);var plan=new FileParseFlowCompiler(tools,runtime.expressions).compile(request);
            var first=bindings.qualify(request,plan);properties.setMaxInputBytes(1024);
            var second=bindings.qualify(request,plan);
            assertThat(first.get("first").bindingDigest()).isEqualTo(second.get("first").bindingDigest());
            assertThat(first.get("first").implementation()).isNotEqualTo(second.get("first").implementation());
        }
    }
    @Test void duplicateActualTargetSourcesAreRejectedAtAssembly() {
        when(operation.identity()).thenReturn(tool.operation());
        var source=new FileParsePreprocessNativeTargets(new FileParsePreprocessRegistry(List.of(operation)),cpu,IMPLEMENTATION,new io.saasforge.fileparsing.config.FileParsingProperties());
        assertThatThrownBy(()->new FileParseFlowNativeTargetBindings(new FileParseToolRegistry(List.of(tool)),List.of(source,source)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("FLOW_NATIVE_TARGET_AMBIGUOUS");
    }
}
