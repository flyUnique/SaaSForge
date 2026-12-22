package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets;
import io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool;
import io.saasforge.fileparsing.adapter.toolflow.extract.LayoutExtractTool;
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
import io.saasforge.fileparsing.port.toolflow.FileParseOcrTargetEquivalence;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.ocr.port.OcrNativeProviderBinding;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseOcrNativeTargetsTest {
    private final FileParseResourcePolicy cpu=new FileParseResourcePolicy(false,Set.of(),"cpu:preprocess",2,2,100,Duration.ofMinutes(1),Duration.ofSeconds(30));
    @Test void exactAppProfileAndActualProviderClosureQualifyWithoutDispatch() {
        var source=source(true);
        var definition=definition();var call=(FileParseFlowNodeDefinition.Tool)definition.body();
        for(long app:List.of(21L,22L)) {
            var request=new FileParseFlowCompileRequest(definition,FileParseStageCode.EXTRACT,new FileParseFlowStageSchemas().require(FileParseStageCode.EXTRACT).input(),ExpressionScopeKey.app(app),"profile",1,FileParseFlowLimits.defaults(),FileParseFlowCompileRequest.Mode.VALIDATE);
            var pin=source.qualify(request,call,new OcrExtractTool());
            assertThat(pin.consumerAppId()).isEqualTo(app);
            assertThat(pin.kind()).isEqualTo(FileParseFlowToolTargetBinding.Kind.OCR);
            assertThat(pin.targetCode()).isEqualTo("receipt");assertThat(pin.targetVersion()).isEqualTo("v1");
            assertThat(pin.implementation().codeArtifacts()).containsKey("ocr-provider-sdk-ocr-provider");
            assertThat(pin.implementation().configuration()).containsKeys("ocr-provider-configuration","ocr-profile","ocr-resource-policy");
            var resolved=source.resolve(app,call.parameters(),new OcrExtractTool());
            assertThat(resolved.target().executionProfile().sourceAppId()).isEqualTo(app);
            assertThat(resolved.target().bindingDigest()).isEqualTo(pin.bindingDigest());
        }
        assertThatThrownBy(()->source.resolve(23L,call.parameters(),new OcrExtractTool())).isInstanceOfSatisfying(io.saasforge.ocr.application.OcrCapabilityException.class,e->assertThat(e.errorCode()).isEqualTo("OCR_EXECUTION_PROFILE_UNAVAILABLE"));
        assertThat(source.supports(new LayoutExtractTool())).isTrue();
    }
    @Test void providerSdkNamesRemainDistinctAndTheActualProviderClassIsAlwaysPinned() {
        var parameters=((FileParseFlowNodeDefinition.Tool)definition().body()).parameters();
        assertThat(source(true).resolve(21L,parameters,new OcrExtractTool()).implementation().codeArtifacts())
                .containsKeys("ocr-provider-sdk-provider","ocr-provider-sdk-ocr-provider","ocr-actual-provider");
    }
    @Test void unregisteredProviderBindingOrWrongProfileVersionNeverFallsBack() {
        var params=((FileParseFlowNodeDefinition.Tool)definition().body()).parameters();
        assertThatThrownBy(()->source(false).resolve(21L,params,new OcrExtractTool())).hasMessageContaining("FLOW_OCR_PROVIDER_BINDING_UNAVAILABLE");
        assertThatThrownBy(()->source(true).resolve(21L,Map.of("executionProfile",Map.of("code","receipt","version","v2")),new OcrExtractTool())).isInstanceOfSatisfying(io.saasforge.ocr.application.OcrCapabilityException.class,e->assertThat(e.errorCode()).isEqualTo("OCR_EXECUTION_PROFILE_UNAVAILABLE"));
    }
    @Test
    void historicalHuaweiPinNeedsAnExactAppEquivalenceAndKeepsItsOriginalDigests() {
        var tool = new OcrExtractTool();
        var definition = definition();
        var call = (FileParseFlowNodeDefinition.Tool) definition.body();
        var old = source(true, "huawei", "a".repeat(64), false, check -> false, new FileParsingProperties());
        var request = new FileParseFlowCompileRequest(definition, FileParseStageCode.EXTRACT,
                new FileParseFlowStageSchemas().require(FileParseStageCode.EXTRACT).input(), ExpressionScopeKey.app(21L),
                "profile", 1, FileParseFlowLimits.defaults(), FileParseFlowCompileRequest.Mode.VALIDATE);
        var original = old.qualify(request, call, tool);
        var none = source(true, "huawei", "b".repeat(64), true, check -> false, new FileParsingProperties());
        assertThatThrownBy(() -> none.resolvePinned(21L, call.parameters(), tool, original))
                .hasMessageContaining("FLOW_OCR_PROVIDER_BINDING_UNAVAILABLE");

        var observed = new java.util.concurrent.atomic.AtomicReference<FileParseOcrTargetEquivalence.Check>();
        var managed = source(true, "huawei", "b".repeat(64), true, check -> {
            observed.set(check);
            return true;
        }, new FileParsingProperties());
        var current = managed.qualify(request, call, tool);
        assertThat(managed.matchesPinned(request, call, tool, original)).isTrue();
        assertThat(none.matchesPinned(request, call, tool, original)).isFalse();
        assertThat(current.bindingDigest()).isNotEqualTo(original.bindingDigest());
        var resolved = managed.resolvePinned(21L, call.parameters(), tool, original);
        assertThat(resolved.target().bindingDigest()).isEqualTo(original.bindingDigest());
        assertThat(resolved.implementation()).isEqualTo(original.implementation());
        assertThat(observed.get()).satisfies(check -> {
            assertThat(check.sourceAppId()).isEqualTo(21L);
            assertThat(check.profileDigest()).isEqualTo(original.targetDefinitionDigest());
            assertThat(check.originalBindingDigest()).isEqualTo(original.bindingDigest());
            assertThat(check.replacementBindingDigest()).isEqualTo(current.bindingDigest());
        });
        assertThatThrownBy(() -> managed.resolvePinned(22L, call.parameters(), tool, original))
                .hasMessageContaining("FLOW_OCR_PROVIDER_BINDING_UNAVAILABLE");

        var drifted = new FileParsingProperties();
        drifted.setMaxInputBytes(1024);
        var unsafe = source(true, "huawei", "b".repeat(64), true,
                check -> { throw new AssertionError("Non-provider policy drift is denied before equivalence lookup"); }, drifted);
        assertThatThrownBy(() -> unsafe.resolvePinned(21L, call.parameters(), tool, original))
                .hasMessageContaining("FLOW_OCR_PROVIDER_BINDING_UNAVAILABLE");
    }

    private FileParseOcrNativeTargets source(boolean qualified) {
        return source(qualified, "controlled", "a".repeat(64), false, check -> false, new FileParsingProperties());
    }

    private FileParseOcrNativeTargets source(boolean qualified, String code, String digest, boolean managed,
            FileParseOcrTargetEquivalence equivalence, FileParsingProperties properties) {
        OcrProvider provider=new OcrProvider() {
            public String providerCode() {return code;}
            public boolean requiresManagedCredentialProof() {return managed;}
            public Optional<OcrNativeProviderBinding> nativeBinding() {return qualified?Optional.of(new OcrNativeProviderBinding(OcrNativeProviderBinding.VERSION,code,digest,Map.of("provider",FileParseOcrNativeTargetsTest.class,"ocr-provider",getClass()))):Optional.empty();}
            public OcrProviderResult recognize(OcrProviderRequest request) {throw new AssertionError("metadata must not dispatch");}
        };
        var profiles=new OcrExecutionProfileRegistry(List.of(
            new OcrExecutionProfileRegistry.RegisteredProfile(21L,"receipt","v1",code,Map.of(),true),
            new OcrExecutionProfileRegistry.RegisteredProfile(22L,"receipt","v1",code,Map.of(),true)));
        return new FileParseOcrNativeTargets(profiles,new OcrProviderRegistry(List.of(provider),null),cpu,FileParseFlowImplementationManifest.registeredProviders(List.of()),List.of(),properties,equivalence);
    }
    private FileParseFlowDefinition definition() {return FileParseFlowDefinition.parse("""
        {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"ocr","tool":{"code":"document.ocr-extract","version":"1"},"inputs":{"page":{"type":"REFERENCE","from":"ITEM","pointer":""}},"parameters":{"executionProfile":{"code":"receipt","version":"v1"}},"retry":{"maxAttempts":1}}}
        """);}
}
