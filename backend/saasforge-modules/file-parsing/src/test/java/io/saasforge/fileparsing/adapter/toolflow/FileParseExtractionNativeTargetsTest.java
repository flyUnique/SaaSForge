package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionArtifacts;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionNativeTargets;
import io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool;
import io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowImplementationManifest;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class FileParseExtractionNativeTargetsTest {
    private final FileParseResourcePolicy cpu=new FileParseResourcePolicy(false,Set.of(),"cpu:preprocess",2,2,100,Duration.ofMinutes(1),Duration.ofSeconds(30));
    @Test void pinsActualNativeWriterAndProjectionWithoutExternalCredentialsInBothApps() {
        var targets=new FileParseExtractionNativeTargets(cpu,FileParseFlowImplementationManifest.registeredProviders(List.of()),new FileParsingProperties());
        var definition=FileParseFlowDefinition.parse("""
                {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"native","tool":{"code":"document.native-extract","version":"1"},
                "inputs":{"page":{"type":"REFERENCE","from":"ITEM","pointer":""}},"parameters":{},"retry":{"maxAttempts":1}}}
                """);
        for(long app:List.of(21L,22L)) {
            var request=new FileParseFlowCompileRequest(definition,FileParseStageCode.EXTRACT,new FileParseFlowStageSchemas().require(FileParseStageCode.EXTRACT).input(),ExpressionScopeKey.app(app),"profile",1,FileParseFlowLimits.defaults(),FileParseFlowCompileRequest.Mode.VALIDATE);
            var pin=targets.qualify(request,(FileParseFlowNodeDefinition.Tool)definition.body(),new NativeExtractTool());
            var actual=FileParseExtractionArtifacts.outputIdentity();
            assertThat(pin.consumerAppId()).isEqualTo(app);
            assertThat(pin.kind()).isEqualTo(FileParseFlowToolTargetBinding.Kind.PREPROCESS);
            assertThat(pin.targetCode()).isEqualTo(actual.code());assertThat(pin.targetVersion()).isEqualTo(actual.version());
            assertThat(pin.targetDefinitionDigest()).isEqualTo(actual.digest());assertThat(pin.bindingDigest()).isEqualTo(actual.digest());
            assertThat(pin.implementation().configuration()).containsKeys("extraction-resource-policy","extraction-native-limits");
        }
        assertThat(targets.supports(new OcrExtractTool())).isFalse();
    }
    @Test void aChangedNativePolicyChangesTheExactImplementationClosure() {
        var implementation=FileParseFlowImplementationManifest.registeredProviders(List.of());
        var properties=new FileParsingProperties();
        var first=new FileParseExtractionNativeTargets(cpu,implementation,properties).implementation();
        properties.setMaxInputBytes(properties.getMaxInputBytes()-1);
        var second=new FileParseExtractionNativeTargets(cpu,implementation,properties).implementation();
        assertThat(second.digest()).isNotEqualTo(first.digest());
    }
}
