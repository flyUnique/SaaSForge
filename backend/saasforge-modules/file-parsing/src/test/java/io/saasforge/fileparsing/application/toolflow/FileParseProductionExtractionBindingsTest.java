package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionArtifacts;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseProductionExtractionBindings;
import io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowOwners;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseProductionExtractionBindingsTest {
    private static final String HASH="a".repeat(64);
    private final FileParseProductionUnitFlowOwnersTest nativeOwners=new FileParseProductionUnitFlowOwnersTest();
    private final FileParseArtifactRepository artifacts=mock(FileParseArtifactRepository.class);
    private final io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository nativeSources=mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository.class);
    private final FileParseFlowRunRepository runs=mock(FileParseFlowRunRepository.class);
    private final FileParseFlowPlanResolver plans=mock(FileParseFlowPlanResolver.class);
    private final FileParseFlowTargetBindingPort targets=mock(FileParseFlowTargetBindingPort.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    private final NativeExtractTool tool=new NativeExtractTool();
    private record Fixture(FileParseProductionUnitFlowOwnersTest.Fixture nativeOwner,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseToolInput input) { }
    private Fixture fixture(Long app,boolean repair) {
        var f=nativeOwners.fixture(app,repair);var json=JsonContractSupport.strictMapper();
        var request=nativeOwners.requests.findSnapshotById(7L,app,10L).orElseThrow();
        when(request.status()).thenReturn(FileParseRequestStatus.PROCESSING);when(request.versionNo()).thenReturn(7L);when(request.asyncJobId()).thenReturn(900L);
        if(!repair) {
            var root=f.root();var running=new FileParseUnitSnapshot(root.unitId(),root.scope(),root.plan(),FileParseUnitSnapshot.State.RUNNING,7,1,Instant.parse("2026-11-01T00:00:00Z"),null,null,List.of(),null,false);
            when(nativeOwners.units.findById(f.scope(),root.unitId())).thenReturn(Optional.of(running));
        }
        for(long id:List.of(500L,600L)) {
            var profile=nativeOwners.profiles.findVersionById(app,id).orElseThrow();
            when(profile.profileCode()).thenReturn("actual-"+id);when(profile.versionNo()).thenReturn(1);
            when(profile.inputPolicy()).thenReturn(new FileParseProfileDefinition.InputPolicy(Set.of("text/plain"),4096,10,10000));
        }
        var source=new FileParseArtifact(61L,7L,app,10L,null,39L,FileParseArtifactRole.NATIVE_TEXT,"native-source","text/plain",100,HASH,0,null,null,null,false,true,Map.of(),"SYSTEM",null,"native-preprocess",Instant.EPOCH);
        when(artifacts.findById(7L,app,10L,61L)).thenReturn(Optional.of(source));
        var reference=Map.of("artifactId","61","checksumSha256",HASH);
        var page=Map.<String,Object>of("itemKey","artifact:61:page:0","order",0,"pageIndex",0,"source",reference,"nativeText",reference,
                "target",Map.of("groupId","110","profileVersionId","600","rootCode","root"));
        when(f.run().generation()).thenReturn(1L);when(f.run().inputDigest()).thenReturn(HASH);when(f.run().id()).thenReturn(71L);when(f.run().planDigest()).thenReturn(HASH);when(f.run().executionWindowNo()).thenReturn(1);
        when(f.run().inputPayload()).thenReturn(new FileParseFlowRuntimeRecords.Payload(json.valueToTree(Map.of("pages",List.of(page))),20971520));
        when(runs.currentWindow(new FileParseFlowRunRef(f.run().owner().scope(),71L))).thenReturn(new FileParseFlowExecutionWindow(7,900L,40L,1,Instant.parse("2026-11-01T00:00:00Z"),7L,1,"actual-parent"));
        var definition=FileParseFlowDefinition.parse("""
                {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"native","tool":{"code":"document.native-extract","version":"1"},
                "inputs":{"page":{"type":"REFERENCE","from":"ITEM","pointer":""}},"parameters":{},"retry":{"maxAttempts":1}}}
                """);
        var writer=FileParseExtractionArtifacts.outputIdentity();
        var pin=new FileParseFlowToolTargetBinding(app,"document.native-extract","1",CanonicalJson.sha256Hex(json.createObjectNode()),FileParseFlowToolTargetBinding.Kind.PREPROCESS,
                writer.code(),writer.version(),writer.digest(),writer.digest(),new ExpressionImplementationManifest(Map.of("test","sha256:"+HASH),Map.of(),Map.of()));
        var plan=mock(FileParseFlowPlan.class);when(plan.definition()).thenReturn(definition);when(plan.stageCode()).thenReturn(FileParseStageCode.EXTRACT);when(plan.digest()).thenReturn(HASH);
        when(plan.inputSchema()).thenReturn(new FileParseFlowPortSchema(tool.descriptor().inputSchema()));when(plan.limits()).thenReturn(FileParseFlowLimits.defaults());when(plan.targetBindings()).thenReturn(Map.of("native",pin));
        when(plans.resolve(f.run())).thenReturn(new FileParseFlowPlanResolver.Resolved(plan,false,false));when(targets.qualify(any(),any())).thenReturn(Map.of("native",pin));
        var node=mock(FileParseFlowRuntimeRecords.NodeSnapshot.class);when(node.nodePath()).thenReturn("body");
        return new Fixture(f,node,new FileParseToolInput(Map.of("page",page),Map.of(),List.of()));
    }
    private FileParseProductionExtractionBindings bindings() {
        return new FileParseProductionExtractionBindings(nativeOwners.requests,nativeOwners.profiles,nativeOwners.units,artifacts,nativeSources,runs,plans,targets,
                new FileParseProductionUnitFlowOwners(nativeOwners.requests,nativeOwners.receipts,nativeOwners.units,nativeOwners.profiles,JsonContractSupport.strictMapper()),new FileParsingProperties());
    }
    @Test void exactInitialAndRepairPageSourcesAreQualifiedInBothAppsWithoutFileIo() {
        for(long app:List.of(21L,22L))for(boolean repair:List.of(false,true)) {
            var f=fixture(app,repair);var binding=bindings().resolve(f.nativeOwner.run(),f.node,tool,f.input);
            assertThat(binding.source().sourceAppId()).isEqualTo(app);assertThat(binding.budget().maximumOwnerBytes()).isEqualTo(4096);
            assertThat(binding.strategy()).isInstanceOf(io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionInvocation.Native.class);
        }
    }
    @Test void ocrPageUsesItsExactFrozenTargetWithoutRequiringNativeText() {
        for(long app:List.of(21L,22L)) {
            var f=fixture(app,false);var run=f.nativeOwner.run();var json=JsonContractSupport.strictMapper();
            var page=new java.util.LinkedHashMap<>((Map<String,Object>)f.input.values().get("page"));page.remove("nativeText");
            when(run.inputPayload()).thenReturn(new FileParseFlowRuntimeRecords.Payload(json.valueToTree(Map.of("pages",List.of(page))),20971520));
            var source=new FileParseArtifact(61L,7L,app,10L,null,39L,FileParseArtifactRole.INPUT,"page-source","image/png",100,HASH,0,null,100,100,false,true,Map.of(),"SYSTEM",null,"native-preprocess",Instant.EPOCH);
            when(artifacts.findById(7L,app,10L,61L)).thenReturn(Optional.of(source));
            var definition=FileParseFlowDefinition.parse("""
                {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"ocr","tool":{"code":"document.ocr-extract","version":"1"},"inputs":{"page":{"type":"REFERENCE","from":"ITEM","pointer":""}},"parameters":{"executionProfile":{"code":"receipt","version":"v1"}},"retry":{"maxAttempts":1}}}
                """);
            var call=(io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Tool)definition.body();
            var ocr=new io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool();
            var profile=new io.saasforge.ocr.domain.OcrExecutionProfile(app,"receipt","v1","controlled",Map.of(),null);
            var nativeTarget=new io.saasforge.ocr.domain.OcrNativeRecognitionCall.Target(io.saasforge.ocr.domain.OcrRecognitionType.GENERAL_TEXT,profile,HASH);
            var implementation=new ExpressionImplementationManifest(Map.of("test","sha256:"+HASH),Map.of(),Map.of());
            var pin=new FileParseFlowToolTargetBinding(app,"document.ocr-extract","1",CanonicalJson.sha256Hex(json.valueToTree(call.parameters())),FileParseFlowToolTargetBinding.Kind.OCR,"receipt","v1",profile.digest(),nativeTarget.bindingDigest(),implementation);
            var plan=plans.resolve(run).plan();when(plan.definition()).thenReturn(definition);when(plan.targetBindings()).thenReturn(Map.of("ocr",pin));when(targets.qualify(any(),any())).thenReturn(Map.of("ocr",pin));
            var policy=new io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy(false,Set.of(),"ocr:controlled:receipt.v1:controlled",2,2,100,java.time.Duration.ofMinutes(1),java.time.Duration.ofSeconds(30));
            var ocrTargets=mock(io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets.class,
                    org.mockito.Mockito.CALLS_REAL_METHODS);
            org.mockito.Mockito.doReturn(new io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets.Resolved(nativeTarget,policy,implementation))
                    .when(ocrTargets).resolve(app,call.parameters(),ocr);
            var resolver=new FileParseProductionExtractionBindings(nativeOwners.requests,nativeOwners.profiles,nativeOwners.units,artifacts,nativeSources,runs,plans,targets,
                new FileParseProductionUnitFlowOwners(nativeOwners.requests,nativeOwners.receipts,nativeOwners.units,nativeOwners.profiles,json),new FileParsingProperties(),Optional.of(ocrTargets));
            var binding=resolver.resolve(run,f.node,ocr,new FileParseToolInput(Map.of("page",page),call.parameters(),List.of()));
            assertThat(binding.source()).isEqualTo(source);
            assertThat(binding.strategy()).isInstanceOfSatisfying(io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionInvocation.Ocr.class,strategy->{
                assertThat(strategy.target().executionProfile().sourceAppId()).isEqualTo(app);assertThat(strategy.layoutRules()).isNull();
            });
            org.mockito.Mockito.doReturn(new io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets.Resolved(
                new io.saasforge.ocr.domain.OcrNativeRecognitionCall.Target(io.saasforge.ocr.domain.OcrRecognitionType.GENERAL_TEXT,profile,"b".repeat(64)),policy,implementation))
                    .when(ocrTargets).resolve(app,call.parameters(),ocr);
            assertThatThrownBy(()->resolver.resolve(run,f.node,ocr,new FileParseToolInput(Map.of("page",page),call.parameters(),List.of()))).hasMessage("FLOW_PRODUCTION_EXTRACTION_BINDING_INVALID");
        }
    }
    @Test void aiPagePinsUseCaseTemplateAndModelIndependentlyInBothApps() {
        for(long app:List.of(21L,22L)) {
            var f=fixture(app,false);var run=f.nativeOwner.run();var json=JsonContractSupport.strictMapper();
            var page=new java.util.LinkedHashMap<>((Map<String,Object>)f.input.values().get("page"));page.remove("nativeText");
            when(run.inputPayload()).thenReturn(new FileParseFlowRuntimeRecords.Payload(json.valueToTree(Map.of("pages",List.of(page))),20971520));
            var source=new FileParseArtifact(61L,7L,app,10L,null,39L,FileParseArtifactRole.PREPROCESS_PAGE,"page-source","image/png",100,HASH,0,null,100,100,false,true,Map.of(),"SYSTEM",null,"native-preprocess",Instant.EPOCH);
            when(artifacts.findById(7L,app,10L,61L)).thenReturn(Optional.of(source));
            var definition=FileParseFlowDefinition.parse("""
                {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"ai","tool":{"code":"document.ai-extract","version":"1"},"inputs":{"page":{"type":"REFERENCE","from":"ITEM","pointer":""}},"parameters":{"executionProfile":{"code":"vision-policy","version":"3"}},"retry":{"maxAttempts":1}}}
                """);
            var call=(io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Tool)definition.body();
            var ai=new io.saasforge.fileparsing.adapter.toolflow.extract.MultimodalExtractTool();
            var profile=new io.saasforge.ai.core.AiModelProfile("model-profile","controlled","actual-model",4096,512,Set.of(io.saasforge.ai.core.AiInputModality.TEXT,io.saasforge.ai.core.AiInputModality.IMAGE),64,64);
            var target=new io.saasforge.ai.core.AiNativeModelCall.Target("2",profile,HASH);
            var implementation=new ExpressionImplementationManifest(Map.of("test","sha256:"+HASH),Map.of(),Map.of());
            var policy=new io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy(false,Set.of(),"ai:controlled:model-profile:controlled",2,2,100,java.time.Duration.ofMinutes(1),java.time.Duration.ofSeconds(30));
            var useCase=new io.saasforge.ai.core.AiUseCase(900L+app,app,null,"vision-policy",io.saasforge.ai.core.AiExecutionMode.SYNC,false,null,"model-profile",1,true,1L,1L,Instant.EPOCH,Instant.EPOCH,3L);
            var template=new io.saasforge.ai.core.AiPromptTemplate(1000L+app,app,null,"vision-policy",1,"Extract", "{{page}}", "{\"type\":\"object\"}","{\"type\":\"object\"}",java.math.BigDecimal.ZERO,128,io.saasforge.ai.core.AiPromptTemplate.Status.ACTIVE,1L,1L,Instant.EPOCH,Instant.EPOCH,0L);
            var resolved=new io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets.Resolved(target,policy,implementation,HASH,useCase,template);
            var aiTargets=mock(io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets.class);
            when(aiTargets.resolve(app,call.parameters(),ai)).thenReturn(resolved);
            var pin=new FileParseFlowToolTargetBinding(app,"document.ai-extract","1",CanonicalJson.sha256Hex(json.valueToTree(call.parameters())),FileParseFlowToolTargetBinding.Kind.AI,"model-profile","2",HASH,target.bindingDigest(),implementation);
            var plan=plans.resolve(run).plan();when(plan.definition()).thenReturn(definition);when(plan.targetBindings()).thenReturn(Map.of("ai",pin));when(targets.qualify(any(),any())).thenReturn(Map.of("ai",pin));
            var actualProfile=nativeOwners.profiles.findVersionById(app,600L).orElseThrow();when(actualProfile.outputSchema()).thenReturn(json.readTree("{\"type\":\"object\"}"));
            var resolver=new FileParseProductionExtractionBindings(nativeOwners.requests,nativeOwners.profiles,nativeOwners.units,artifacts,nativeSources,runs,plans,targets,
                    new FileParseProductionUnitFlowOwners(nativeOwners.requests,nativeOwners.receipts,nativeOwners.units,nativeOwners.profiles,json),new FileParsingProperties(),Optional.empty(),Optional.of(aiTargets),
                    Optional.of(new io.saasforge.fileparsing.adapter.ai.FileParseAiNativeRequests((value,schema)->{ },json,new FileParsingProperties.Ai())));
            var binding=resolver.resolve(run,f.node,ai,new FileParseToolInput(Map.of("page",page),call.parameters(),List.of()));
            var strategy=(io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionInvocation.Multimodal)binding.strategy();
            assertThat(strategy.executionProfileCode()).isEqualTo("vision-policy");assertThat(strategy.target().profile().code()).isEqualTo("model-profile");
            assertThat(strategy.request().invocationContext().sourceAppId()).isEqualTo(app);strategy.requireCurrentPolicy().run();
            var changed=new io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets.Resolved(target,policy,implementation,"b".repeat(64),useCase,template);
            when(aiTargets.resolve(app,call.parameters(),ai)).thenReturn(changed);
            assertThatThrownBy(strategy.requireCurrentPolicy()::run).hasMessage("FLOW_PRODUCTION_EXTRACTION_BINDING_INVALID");
            assertThatThrownBy(()->resolver.resolve(run,f.node,ai,new FileParseToolInput(Map.of("page",page),call.parameters(),List.of()))).hasMessage("FLOW_PRODUCTION_EXTRACTION_BINDING_INVALID");
        }
    }
    @Test void aChangedPageOrNativeTargetCannotAcquireAnInvocation() {
        var f=fixture(21L,false);var page=new java.util.LinkedHashMap<>((Map<String,Object>)f.input.values().get("page"));page.put("nativeTextLength",100);
        assertThatThrownBy(()->bindings().resolve(f.nativeOwner.run(),f.node,tool,new FileParseToolInput(Map.of("page",page),Map.of(),List.of())))
                .hasMessage("FLOW_PRODUCTION_EXTRACTION_BINDING_INVALID");
        when(targets.qualify(any(),any())).thenReturn(Map.of());
        assertThatThrownBy(()->bindings().resolve(f.nativeOwner.run(),f.node,tool,f.input)).hasMessage("FLOW_PRODUCTION_EXTRACTION_BINDING_INVALID");
    }
    @Test void aDifferentNativeAttemptIsRejected() {
        var f=fixture(22L,true);
        when(runs.currentWindow(new FileParseFlowRunRef(f.nativeOwner.run().owner().scope(),71L))).thenReturn(new FileParseFlowExecutionWindow(7,900L,40L,1,Instant.parse("2026-11-01T00:00:00Z"),7L,2,"actual-parent"));
        assertThatThrownBy(()->bindings().resolve(f.nativeOwner.run(),f.node,tool,f.input)).hasMessage("FLOW_PRODUCTION_EXTRACTION_BINDING_INVALID");
    }
    @Test void anArtifactReturnedFromAnotherAppCannotBorrowTheDeclaredSourceId() {
        var f=fixture(22L,false);
        var foreign=new FileParseArtifact(61L,7L,21L,10L,null,39L,FileParseArtifactRole.NATIVE_TEXT,"foreign-source","text/plain",100,HASH,0,null,null,null,false,true,Map.of(),"SYSTEM",null,"native-preprocess",Instant.EPOCH);
        when(artifacts.findById(7L,22L,10L,61L)).thenReturn(Optional.of(foreign));
        assertThatThrownBy(()->bindings().resolve(f.nativeOwner.run(),f.node,tool,f.input)).hasMessage("FLOW_PRODUCTION_EXTRACTION_BINDING_INVALID");
    }
    @Test void aWaitingNativeUnitUsesItsExactRetainedFlowSupervisionWithoutBorrowingARootLease() {
        var f=fixture(21L,true);var unit=f.nativeOwner.unit();var run=f.nativeOwner.run();
        var supervision=new io.saasforge.fileparsing.core.flow.FileParseUnitFlowSupervision(new FileParseFlowRunRef(run.owner().scope(),71L),7,1,1,900L,1,Instant.parse("2026-11-01T00:00:00Z"),HASH,HASH);
        var waiting=new FileParseUnitSnapshot(unit.unitId(),unit.scope(),unit.plan(),FileParseUnitSnapshot.State.WAITING_NODES,7,1,null,null,null,List.of(),null,false,1,null,Instant.EPOCH,supervision);
        when(nativeOwners.units.findById(unit.scope(),unit.unitId())).thenReturn(Optional.of(waiting));
        assertThat(bindings().resolve(run,f.node,tool,f.input).source().artifactId()).isEqualTo(61L);
        when(run.generation()).thenReturn(2L);
        assertThatThrownBy(()->bindings().resolve(run,f.node,tool,f.input)).hasMessage("FLOW_PRODUCTION_EXTRACTION_BINDING_INVALID");
    }

}
