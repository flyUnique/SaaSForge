package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowExtractionInvocation;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFileWriter;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolReader;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionTools;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicExtractionTool;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.JSON;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DebugFlowExtractionInvocationTest {
    final FileParseDebugFlowFixture fixture=new FileParseDebugFlowFixture();
    final DebugFlowOwnerAdapter owners=mock(DebugFlowOwnerAdapter.class);
    final DebugFlowSourceAccess access=mock(DebugFlowSourceAccess.class);
    final DebugFlowToolSources sources=mock(DebugFlowToolSources.class);
    final DebugFlowToolReader reader=mock(DebugFlowToolReader.class);
    final DebugFlowFileWriter writer=mock(DebugFlowFileWriter.class);
    final FileParseFlowNativeCallService calls=mock(FileParseFlowNativeCallService.class);
    final FileParseResourceAdmission resources=mock(FileParseResourceAdmission.class);
    final FileParseResourceCalls runner=mock(FileParseResourceCalls.class);
    final FileParseResourcePolicy cpu=mock(FileParseResourcePolicy.class);
    final FileParseAtomicExtractionTool tool=(FileParseAtomicExtractionTool)FileParseExtractionTools.defaults().stream()
            .filter(value -> value.descriptor().code().equals("document.native-extract")).findFirst().orElseThrow();
    @Test void actualRegisteredNativeToolRunsWithDebugFilesAndNoProductionExecutionOrProvider() {
        var context=context(FileParseDebugRecords.Mode.PARSE_COMPARE);
        var invocation=invocation(new DebugFlowExtractionInvocation.Native(context.source().reference()));
        var permit=mock(FileParseResourcePermit.class);
        when(resources.tryAcquire(any(),eq(cpu),any())).thenReturn(permit);
        when(runner.executeAdmitted(any(),any())).thenAnswer(call -> call.getArgument(1,Supplier.class).get());
        when(reader.read(context.child().lease(),context.preflight(),context.selected(),context.source().reference(),20*1024*1024))
                .thenReturn(new DebugFlowToolReader.Content(context.source(),"native text".getBytes()));
        when(writer.store(eq(context.child().lease()),eq(context.preflight()),eq(context.source()),eq(FileParseDebugOutputFilePort.Role.EXTRACTED_JSON),
                eq("extracted"),any(),eq(20*1024*1024),eq(null),eq(0),eq(null),any())).thenReturn(file(context));
        try(var prepared=invocation.prepare(context.child().flowRun(),context.preflight().current().node(),tool,context.input(),context.job(),context.child().lease().authority().leaseUntil())) {
            assertThat(prepared.input().artifacts()).isEmpty();
            verifyNoInteractions(reader,writer,calls);
            var result=prepared.execute(context.child().lease());
            assertThat(result.failure()).isNull(); assertThat(result.createdArtifactIds()).containsExactly(901L);
            assertThat(result.value().path("extracted").path("debugTechnicalFileId").asText()).isEqualTo("901");
            assertThat(result.value().path("raw")).isEqualTo(JSON.valueToTree(context.source().reference()));
            assertThatThrownBy(() -> prepared.execute(context.child().lease())).hasMessage("DEBUG_FLOW_EXTRACTION_INVOCATION_ORIGIN_INVALID");
        }
        verify(resources).release(permit,true); verifyNoInteractions(calls);
    }
    @Test void ruleReplayRejectsUnsavedProviderBranchBeforeResourceClaim() {
        var context=context(FileParseDebugRecords.Mode.RULE_REPLAY);
        var ocr=mock(io.saasforge.ocr.domain.OcrNativeRecognitionCall.Target.class);
        when(ocr.executionProfile()).thenReturn(mock(io.saasforge.ocr.domain.OcrExecutionProfile.class));
        var invocation=invocation(new DebugFlowExtractionInvocation.Ocr(ocr,cpu,null));
        var ocrTool=(FileParseAtomicExtractionTool)FileParseExtractionTools.defaults().stream()
                .filter(value -> value.descriptor().code().equals("document.ocr-extract")).findFirst().orElseThrow();
        assertThatThrownBy(() -> invocation.prepare(context.child().flowRun(),context.preflight().current().node(),ocrTool,context.input(),context.job(),context.child().lease().authority().leaseUntil()))
                .hasMessage("DEBUG_FLOW_REPLAY_SAVED_SOURCE_REQUIRED");
        verifyNoInteractions(resources,reader,writer,calls);
        verify(owners,never()).requireProvider(any());
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("savedCases")
    void ruleReplayProjectsAnExplicitPinnedRawWithoutAnyProviderOrProcessingUrl(FileParseAtomicExtractionTool.Kind kind,boolean missingField,boolean retained) {
        var original=context(retained?FileParseDebugRecords.Mode.PARSE_COMPARE:FileParseDebugRecords.Mode.RULE_REPLAY,true);
        Object raw=kind==FileParseAtomicExtractionTool.Kind.OCR?new io.saasforge.ocr.domain.OcrProviderResult("saved-return","text",List.of(),
                List.of(new io.saasforge.ocr.domain.OcrTextBlock("saved text",0.9)),List.of(),List.of())
                :new io.saasforge.ai.port.AiModelResponse("saved-return",JSON.valueToTree(Map.of("field","saved text")),10,5);
        var rules=kind==FileParseAtomicExtractionTool.Kind.LAYOUT?JSON.valueToTree(Map.of("version","v2","fields",List.of(Map.of(
                "target","/field","anchor",Map.of("text",missingField?"Absent":"Label"),"required",true,"direction","RIGHT")))):null;
        if(kind==FileParseAtomicExtractionTool.Kind.LAYOUT) {
            var blocks=new java.util.ArrayList<io.saasforge.ocr.domain.OcrLayout.Block>();
            for(int index=0;index<2;index++)blocks.add(new io.saasforge.ocr.domain.OcrLayout.Block("b"+index,
                    io.saasforge.ocr.domain.OcrLayout.BlockKind.TEXT,index==0?"Label":"saved text",0.99,
                    io.saasforge.ocr.adapter.provider.OcrGeometry.polygon(io.saasforge.ocr.adapter.provider.OcrGeometry.rectangle(1+4*index,1,2,1),
                            io.saasforge.ocr.domain.OcrLayout.Frame.INPUT_IMAGE,10,20),index,"/native/"+index));
            var layout=new io.saasforge.ocr.domain.OcrLayout(1,"controlled",List.of(new io.saasforge.ocr.domain.OcrLayout.Page("page",10,20,null,blocks,List.of(),List.of())));
            raw=new io.saasforge.ocr.domain.OcrProviderResult("saved-return","text",List.of(),List.of(),List.of(),List.of(),layout,
                    new io.saasforge.ocr.domain.OcrNativeEvidence("controlled","1","recognize","{\"native\":[\"Label\",\"saved text\"]}"));
        }
        var rawRole=kind==FileParseAtomicExtractionTool.Kind.MULTIMODAL?FileParseArtifactRole.AI_RAW:FileParseArtifactRole.OCR_RAW;
        byte[] bytes=io.saasforge.common.json.JsonContractSupport.canonicalJson(JSON.valueToTree(raw)).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var rawArtifact=new FileParseArtifact(402L,7L,10L,400L,null,300L,rawRole,"saved-raw","application/json",bytes.length,
                Sha256Digests.bytes(bytes),0,null,null,null,false,true,Map.of("sourceArtifactId","401"),"SYSTEM",null,"original-producer",NOW);
        var old=original.selected().root();
        var root=new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.Root(old.rootCode(),old.sourceGroupId(),old.sourceUnitId(),old.pageArtifactIds(),
                List.of(new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.Input(402L,22L,rawRole,List.of(399L,401L))),old.sourceRecipes(),old.calls());
        var selected=new DebugFlowOwnerAdapter.Selected(original.selected().revision(),original.selected().plan(),root,original.selected().targets());
        var parameters=new java.util.LinkedHashMap<String,Object>(original.input().parameters());if(rules!=null)parameters.put("layoutRules",rules);
        var input=new FileParseToolInput(original.input().values(),parameters,List.of());
        var context=new Context(original.child(),original.preflight(),selected,original.source(),input,original.job());
        when(owners.prepare(context.child().lease().node(),context.job())).thenReturn(new DebugFlowOwnerAdapter.PreclaimSelection(context.preflight().current(),selected));
        when(sources.resolve(context.preflight(),selected,context.source().reference())).thenReturn(context.source());
        var role=kind==FileParseAtomicExtractionTool.Kind.MULTIMODAL?FileParseDebugOutputFilePort.Role.AI_RAW:FileParseDebugOutputFilePort.Role.OCR_RAW;
        var retainedFile=new FileParseDebugTechnicalFile(801L,context.child().debugRun().scope(),50L,51L,FileParseDebugPlan.Side.CANDIDATE,
                context.child().owner().sidePlanDigest(),"root-a","flow:1",HASH,HASH,400L,401L,context.source().digest(),context.source().digest(),role,null,
                1801L,"retained-raw",Sha256Digests.bytes(bytes),bytes.length,null,"async-job:71/attempt:1",NOW,0,
                kind==FileParseAtomicExtractionTool.Kind.MULTIMODAL?777L:null,700L);
        var rawSource=retained?new DebugFlowToolSources.Source(context.source().original(),retainedFile,null,null,null):new DebugFlowToolSources.Source(rawArtifact,null,null,null,null);
        when(sources.resolve(context.preflight(),selected,rawSource.reference())).thenReturn(rawSource);
        when(reader.read(context.child().lease(),context.preflight(),selected,rawSource.reference(),20*1024*1024))
                .thenReturn(new DebugFlowToolReader.Content(rawSource,bytes));
        var permit=mock(FileParseResourcePermit.class);when(resources.tryAcquire(any(),eq(cpu),any())).thenReturn(permit);
        when(runner.executeAdmitted(any(),any())).thenAnswer(call -> call.getArgument(1,Supplier.class).get());
        when(writer.store(eq(context.child().lease()),eq(context.preflight()),eq(context.source()),eq(FileParseDebugOutputFilePort.Role.EXTRACTED_JSON),
                eq("extracted"),any(),eq(20*1024*1024),eq(null),eq(0),eq(null),any())).thenReturn(file(context));
        if(rules!=null) {
            var evidenceJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(file(context));evidenceJson.put("id",902L);evidenceJson.put("fileId",1902L);evidenceJson.put("role","EVIDENCE");
            when(writer.store(eq(context.child().lease()),eq(context.preflight()),eq(context.source()),eq(FileParseDebugOutputFilePort.Role.EVIDENCE),
                    eq("projection-evidence"),any(),eq(20*1024*1024),eq(null),eq(0),eq(null),any()))
                    .thenReturn(JSON.treeToValue(evidenceJson,FileParseDebugTechnicalFile.class));
        }
        var strategy=new DebugFlowExtractionInvocation.Saved(kind,rawSource.reference(),
                Map.of("code","fixture","version","1"),rules,JSON.createObjectNode());
        var rawProof=mock(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof.class);
        var sourceProof=mock(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof.Original.class);
        var target=new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding(10L,
                kind==FileParseAtomicExtractionTool.Kind.MULTIMODAL?"document.multimodal-extract":kind==FileParseAtomicExtractionTool.Kind.LAYOUT?"document.layout-extract":"document.ocr-extract",
                "1",io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JSON.valueToTree(input.parameters())),
                kind==FileParseAtomicExtractionTool.Kind.MULTIMODAL?io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding.Kind.AI:io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding.Kind.OCR,
                "fixture","1",HASH,HASH,new io.saasforge.expression.model.ExpressionImplementationManifest(Map.of("test-sdk","sha256:"+HASH),Map.of(),Map.of()));
        var plan=mock(io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan.class);
        when(plan.targetBindings()).thenReturn(Map.of("extract",target));when(plan.digest()).thenReturn(HASH);
        when(context.preflight().current().node().nodePath()).thenReturn("body");
        when(plan.definition()).thenReturn(io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition.parse(
                "{\"schemaVersion\":\"file-parse-tool-flow/v1\",\"body\":{\"type\":\"TOOL\",\"id\":\"extract\",\"tool\":{\"code\":\""+target.toolCode()+"\",\"version\":\"1\"},\"inputs\":{},\"parameters\":{},\"retry\":{\"maxAttempts\":1}}}"));
        var nativeRef=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference(
                retainedFile.role()==FileParseDebugOutputFilePort.Role.AI_RAW?"AI_INVOCATION":"OCR_RECOGNITION",777L,
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse.DISPATCH,"generate/1",HASH);
        var nativePlan=new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan(nativeRef.kind(),"fixture","1",HASH,HASH,"generate",1,context.child().lease().authority().leaseUntil());
        when(sourceProof.metadata()).thenReturn(new io.saasforge.fileparsing.core.debug.FileParseDebugFlowFileMetadata(401L,context.source().digest(),null,null,0,nativeRef,Map.of()));
        when(sourceProof.nativeFacts()).thenReturn(List.of(new io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowNativeProofVerifier.Observation(
                mock(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.AttemptSnapshot.class),
                new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.NativePreparation(701L,nativePlan,nativeRef,"controlled-original"),
                new NativeCallOutcome.KnownReturned(nativeRef,JSON.valueToTree(raw)))));
        when(rawProof.verifyInput(eq(retainedFile),eq(plan),eq(context.child().flowRun()),eq(context.preflight().current().node()),eq(input))).thenReturn(sourceProof);
        DebugFlowExtractionInvocation.Strategy selectedStrategy=retained?new DebugFlowExtractionInvocation.Retained(strategy,target):strategy;
        var selectedInvocation=retained?new DebugFlowExtractionInvocation((run,node,chosenTool,received,actualJob) -> new DebugFlowExtractionInvocation.Binding(JSON.valueToTree(received.values().get("page")),selectedStrategy,Duration.ofSeconds(30)),
                owners,access,sources,reader,writer,calls,Optional.empty(),Optional.empty(),resources,cpu,runner,rawProof,
                ignored -> new io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver.Resolved(plan,false,false)):invocation(strategy);
        var ocrTool=(FileParseAtomicExtractionTool)FileParseExtractionTools.defaults().stream()
                .filter(value -> value instanceof FileParseAtomicExtractionTool atomic && atomic.extractionKind()==kind).findFirst().orElseThrow();
        if(retained) {
            assertThatThrownBy(() -> invocation(selectedStrategy).prepare(context.child().flowRun(),context.preflight().current().node(),ocrTool,context.input(),context.job(),context.child().lease().authority().leaseUntil()))
                    .hasMessage("DEBUG_FLOW_RETAINED_RAW_PROOF_REQUIRED");
            verifyNoInteractions(resources,reader,writer,calls);
        }
        try(var prepared=selectedInvocation.prepare(context.child().flowRun(),context.preflight().current().node(),ocrTool,context.input(),context.job(),context.child().lease().authority().leaseUntil())) {
            var result=prepared.execute(context.child().lease());
            if(missingField) {
                assertThat(result.failure().kind().name()).isEqualTo("CONTENT");assertThat(result.failure().contentReasons()).containsExactly(
                        io.saasforge.fileparsing.core.quality.FileParseContentFailureReason.FIELD_MISSING);
                assertThat(result.failure().evidenceArtifactIds()).containsExactly(902L);assertThat(result.createdArtifactIds()).containsExactly(902L);
                verify(writer,never()).store(any(),any(),any(),eq(FileParseDebugOutputFilePort.Role.EXTRACTED_JSON),any(),any(),org.mockito.ArgumentMatchers.anyInt(),any(),any(),any(),any());
            } else {
                assertThat(result.failure()).isNull();assertThat(result.value().path("candidate").toString()).contains("saved text");
                assertThat(result.value().path("raw").path(retained?"debugTechnicalFileId":"artifactId").asString()).isEqualTo(retained?"801":"402");
                if(rules==null)assertThat(result.createdArtifactIds()).containsExactly(901L);else assertThat(result.createdArtifactIds()).containsExactly(902L,901L);
            }
        }
        verifyNoInteractions(calls);verify(owners,never()).requireProvider(any());verify(reader,never()).processingUrl(any(),any(),any(),any());
        verify(resources,org.mockito.Mockito.times(1)).tryAcquire(any(),eq(cpu),any());verify(resources).release(permit,true);
        org.mockito.Mockito.clearInvocations(resources,reader,writer,calls);
        if(retained) {
            var originalFact=sourceProof.nativeFacts().getFirst();
            when(sourceProof.nativeFacts()).thenReturn(List.of(new io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowNativeProofVerifier.Observation(
                    originalFact.producer(),originalFact.preparation(),new NativeCallOutcome.Unknown(nativeRef,"CONTROLLED_OUTCOME_UNKNOWN"))));
            assertThatThrownBy(() -> selectedInvocation.prepare(context.child().flowRun(),context.preflight().current().node(),ocrTool,context.input(),context.job(),context.child().lease().authority().leaseUntil()))
                    .hasMessage("DEBUG_FLOW_RETAINED_RAW_BINDING_DRIFT");
            verifyNoInteractions(resources,reader,writer,calls);
            org.mockito.Mockito.doThrow(new IllegalStateException("DEBUG_RETAINED_FILE_PROOF_INVALID")).when(rawProof).verifyInput(any(),any(),any(),any(),any());
            assertThatThrownBy(() -> selectedInvocation.prepare(context.child().flowRun(),context.preflight().current().node(),ocrTool,context.input(),context.job(),context.child().lease().authority().leaseUntil()))
                    .hasMessage("DEBUG_RETAINED_FILE_PROOF_INVALID");
            verifyNoInteractions(resources,reader,writer,calls);return;
        }
        when(owners.prepare(context.child().lease().node(),context.job())).thenReturn(new DebugFlowOwnerAdapter.PreclaimSelection(context.preflight().current(),original.selected()));
        when(sources.resolve(context.preflight(),original.selected(),rawSource.reference())).thenReturn(rawSource);
        assertThatThrownBy(() -> invocation(strategy).prepare(context.child().flowRun(),context.preflight().current().node(),ocrTool,context.input(),context.job(),context.child().lease().authority().leaseUntil()))
                .hasMessage("DEBUG_FLOW_REPLAY_SAVED_SOURCE_REQUIRED");
        verifyNoInteractions(resources,reader,writer,calls);
    }
    private static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> savedCases() {
        return java.util.stream.Stream.of(false,true).flatMap(retained -> java.util.stream.Stream.of(
                org.junit.jupiter.params.provider.Arguments.of(FileParseAtomicExtractionTool.Kind.OCR,false,retained),
                org.junit.jupiter.params.provider.Arguments.of(FileParseAtomicExtractionTool.Kind.MULTIMODAL,false,retained),
                org.junit.jupiter.params.provider.Arguments.of(FileParseAtomicExtractionTool.Kind.LAYOUT,false,retained),
                org.junit.jupiter.params.provider.Arguments.of(FileParseAtomicExtractionTool.Kind.LAYOUT,true,retained)));
    }
    @Test void ocrOwnsItsRawReturnAndPublishesOnlyDebugFilesAfterNativeResourceBinding() {
        provider(false);
    }
    @Test void unknownOcrCannotPublishFilesOrReleaseItsProviderOccupancyEarly() {
        provider(true);
    }
    private void provider(boolean unknown) {
        var context=context(FileParseDebugRecords.Mode.PARSE_COMPARE,true);
        var profile=new io.saasforge.ocr.domain.OcrExecutionProfile(10L,"fixture","1","local",Map.of(),null);
        var target=new io.saasforge.ocr.domain.OcrNativeRecognitionCall.Target(io.saasforge.ocr.domain.OcrRecognitionType.GENERAL_TEXT,profile,HASH);
        var facts=mock(io.saasforge.ocr.port.OcrNativeRecognitionRepository.class);
        var service=mock(io.saasforge.ocr.application.NativeOcrRecognitionService.class);
        var actual=new java.util.concurrent.atomic.AtomicReference<io.saasforge.ocr.port.OcrNativeRecognitionRepository.Fact>();
        var raw=new io.saasforge.ocr.domain.OcrProviderResult("controlled-return","text",List.of(),
                List.of(new io.saasforge.ocr.domain.OcrTextBlock("returned text",0.9)),List.of(),List.of());
        when(owners.requireProvider(context.child().lease())).thenReturn(context.child());
        when(facts.prepare(any())).thenAnswer(call -> {
            var origin=call.getArgument(0,io.saasforge.ocr.domain.OcrNativeRecognitionCall.class);
            assertThat(origin.origin().executionReference()).isEqualTo(context.child().lease().executionRef());
            actual.set(new io.saasforge.ocr.port.OcrNativeRecognitionRepository.Fact(501L,origin,"token",
                    io.saasforge.ocr.port.OcrNativeRecognitionRepository.State.RESERVED,null,null,null,null,null,null));
            return new io.saasforge.ocr.port.OcrNativeRecognitionRepository.Preparation(actual.get(),true);
        });
        when(facts.find(7L,10L,501L)).thenAnswer(call -> Optional.ofNullable(actual.get()));
        var cpuPermit=mock(FileParseResourcePermit.class);var providerPermit=mock(FileParseResourcePermit.class);
        when(resources.tryAcquire(any(),eq(cpu),any())).thenReturn(cpuPermit,providerPermit);
        when(reader.processingUrl(context.child().lease(),context.preflight(),context.selected(),context.source().reference()))
                .thenReturn(java.net.URI.create("https://controlled.invalid/page"));
        when(service.dispatch(any(),any())).thenAnswer(call -> {
            verify(resources).markNativeDispatched(eq(providerPermit),any());
            var command=(io.saasforge.ocr.application.SynchronousOcrCommand)call.getArgument(1,Supplier.class).get();
            assertThat(command.fileUrl()).hasHost("controlled.invalid");
            var original=actual.get();
            actual.set(new io.saasforge.ocr.port.OcrNativeRecognitionRepository.Fact(original.id(),original.call(),"token",
                    unknown?io.saasforge.ocr.port.OcrNativeRecognitionRepository.State.UNKNOWN:io.saasforge.ocr.port.OcrNativeRecognitionRepository.State.RETURNED,
                    unknown?null:raw,unknown?null:HASH,new io.saasforge.ocr.port.OcrNativeRecognitionRepository.Quality(0,1,0,0,null),null,null,unknown?"OCR_NATIVE_OUTCOME_UNCONFIRMED":null));
            return actual.get();
        });
        when(calls.execute(eq(context.child().lease()),any(),any(),any())).thenAnswer(call -> {
            var plan=call.getArgument(1,io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan.class);
            var operation=call.getArgument(2,io.saasforge.fileparsing.port.toolflow.NativeCallOperation.class);
            var prepared=operation.prepare("controlled-call",plan);return operation.dispatch(prepared.reference(),plan);
        });
        when(runner.executeAdmitted(any(),any())).thenAnswer(call -> call.getArgument(1,Supplier.class).get());
        when(writer.store(eq(context.child().lease()),eq(context.preflight()),any(),any(),any(),any(),eq(20*1024*1024),eq(null),eq(0),any(),any()))
                .thenAnswer(call -> {
                    var source=call.getArgument(2,DebugFlowToolSources.Source.class);var role=call.getArgument(3,FileParseDebugOutputFilePort.Role.class);var body=call.getArgument(5,byte[].class);
                    return new FileParseDebugTechnicalFile(role==FileParseDebugOutputFilePort.Role.OCR_RAW?901L:902L,context.child().debugRun().scope(),100L,101L,
                            FileParseDebugPlan.Side.CANDIDATE,context.child().owner().sidePlanDigest(),"root-a","flow:1",HASH,HASH,400L,401L,context.source().digest(),source.digest(),role,
                            source.derived()==null?null:source.derived().id(),role==FileParseDebugOutputFilePort.Role.OCR_RAW?1901L:1902L,"debug-output",Sha256Digests.bytes(body),body.length,null,
                            context.child().lease().executionRef(),NOW,0,null,1002L);
                });
        var strategy=new DebugFlowExtractionInvocation.Ocr(target,cpu,null);
        var invocation=new DebugFlowExtractionInvocation((run,node,selected,input,actualJob) -> new DebugFlowExtractionInvocation.Binding(JSON.valueToTree(input.values().get("page")),strategy,Duration.ofSeconds(30)),
                owners,access,sources,reader,writer,calls,Optional.of(new DebugFlowExtractionInvocation.OcrPorts(facts,service)),Optional.empty(),resources,cpu,runner);
        var ocrTool=(FileParseAtomicExtractionTool)FileParseExtractionTools.defaults().stream().filter(value -> value.descriptor().code().equals("document.ocr-extract")).findFirst().orElseThrow();
        try(var prepared=invocation.prepare(context.child().flowRun(),context.preflight().current().node(),ocrTool,context.input(),context.job(),context.child().lease().authority().leaseUntil())) {
            var result=prepared.execute(context.child().lease());
            if(unknown) {assertThat(result.failure().kind().name()).isEqualTo("UNKNOWN");verifyNoInteractions(writer);}
            else {assertThat(result.failure()).isNull();assertThat(result.createdArtifactIds()).containsExactly(901L,902L);}
        }
        verify(resources).release(providerPermit,!unknown);
        verify(resources).release(cpuPermit,true);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(io.saasforge.fileparsing.config.FileParsingProperties.ImageTransferMode.class)
    void aiUsesItsActualMediaIdentityAndOwnedReturnForDebugRawAndProjection(io.saasforge.fileparsing.config.FileParsingProperties.ImageTransferMode mode) {
        var originalContext=context(FileParseDebugRecords.Mode.PARSE_COMPARE,true);
        var actualInput=new FileParseToolInput(originalContext.input().values(),Map.of("executionProfile",Map.of("code","vision-policy","version","3")),List.of());
        var context=new Context(originalContext.child(),originalContext.preflight(),originalContext.selected(),originalContext.source(),actualInput,originalContext.job());
        var profile=new io.saasforge.ai.core.AiModelProfile("fixture","controlled","model",4096,512,
                Set.of(io.saasforge.ai.core.AiInputModality.TEXT,io.saasforge.ai.core.AiInputModality.IMAGE),512,512);
        var target=new io.saasforge.ai.core.AiNativeModelCall.Target("1",profile,HASH);
        var identity=new io.saasforge.ai.port.AiVerifiedMediaIdentity(10L,7L,401L,context.source().digest(),"image/png",10,20);
        var request=new io.saasforge.ai.port.AiModelRequest("fixture","model",List.of(new io.saasforge.ai.port.AiMessage(
                io.saasforge.ai.port.AiMessageRole.USER,List.of(io.saasforge.ai.port.AiContentPart.imageUrl(identity.semanticReference())))),
                0,512,Duration.ofSeconds(30),JSON.readTree("{\"type\":\"object\"}"),List.of(),io.saasforge.ai.port.AiToolChoiceMode.NONE,
                new io.saasforge.ai.port.AiModelInvocationContext(10L,7L,"actual-child-test"));
        var requalified=new java.util.concurrent.atomic.AtomicInteger();
        var strategy=new DebugFlowExtractionInvocation.Multimodal(new io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionInvocation.Multimodal(target,request,List.of(new io.saasforge.ai.core.AiNativeModelCall.Media(0,0,identity)),cpu,
                "vision-policy","3",requalified::incrementAndGet,mode,1024));
        var facts=mock(io.saasforge.ai.port.AiNativeModelRepository.class);
        var service=mock(io.saasforge.ai.application.NativeAiModelTurnService.class);
        var actual=new java.util.concurrent.atomic.AtomicReference<io.saasforge.ai.port.AiNativeModelRepository.Fact>();
        when(owners.requireProvider(context.child().lease())).thenReturn(context.child());
        when(facts.prepare(any(),eq(request))).thenAnswer(call -> {
            var origin=call.getArgument(0,io.saasforge.ai.core.AiNativeModelCall.class);origin.validateRequest(request);
            assertThat(origin.origin().executionReference()).isEqualTo(context.child().lease().executionRef());
            actual.set(new io.saasforge.ai.port.AiNativeModelRepository.Fact(501L,origin,request,"token",
                    io.saasforge.ai.port.AiNativeModelRepository.State.RESERVED,null,null,null,null,null));
            return new io.saasforge.ai.port.AiNativeModelRepository.Preparation(actual.get(),true);
        });
        when(facts.find(7L,10L,501L)).thenAnswer(call -> Optional.ofNullable(actual.get()));
        var cpuPermit=mock(FileParseResourcePermit.class);var providerPermit=mock(FileParseResourcePermit.class);
        when(resources.tryAcquire(any(),eq(cpu),any())).thenReturn(cpuPermit,providerPermit);
        when(reader.processingUrl(context.child().lease(),context.preflight(),context.selected(),context.source().reference()))
                .thenReturn(java.net.URI.create("https://controlled.invalid/media"));
        byte[] image = new byte[]{1,2,3};
        when(reader.read(context.child().lease(),context.preflight(),context.selected(),context.source().reference(),1024))
                .thenReturn(new DebugFlowToolReader.Content(context.source(),image));
        when(service.dispatch(any(),any(),any())).thenAnswer(call -> {
            assertThat(requalified.get()).isPositive();
            verify(resources).markNativeDispatched(eq(providerPermit),any());
            var resolver=call.getArgument(1,io.saasforge.ai.application.NativeAiModelTurnService.MediaResolver.class);
            var transport=resolver.resolve(identity);
            if(mode==io.saasforge.fileparsing.config.FileParsingProperties.ImageTransferMode.URL)assertThat(transport).hasHost("controlled.invalid");
            else {assertThat(transport.toString()).isEqualTo("data:image/png;base64,AQID");verify(reader,never()).processingUrl(any(),any(),any(),any());}
            var original=actual.get();
            actual.set(new io.saasforge.ai.port.AiNativeModelRepository.Fact(original.id(),original.call(),request,"token",
                    io.saasforge.ai.port.AiNativeModelRepository.State.RETURNED,new io.saasforge.ai.port.AiModelResponse("controlled-return",JSON.readTree("{\"field\":\"value\"}"),10,5),HASH,null,null,null));
            return actual.get();
        });
        when(calls.execute(eq(context.child().lease()),any(),any(),any())).thenAnswer(call -> {
            var plan=call.getArgument(1,io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan.class);
            var operation=call.getArgument(2,io.saasforge.fileparsing.port.toolflow.NativeCallOperation.class);
            return operation.dispatch(operation.prepare("controlled-call",plan).reference(),plan);
        });
        when(runner.executeAdmitted(any(),any())).thenAnswer(call -> call.getArgument(1,Supplier.class).get());
        when(writer.store(eq(context.child().lease()),eq(context.preflight()),any(),any(),any(),any(),eq(20*1024*1024),eq(null),eq(0),any(),any()))
                .thenAnswer(call -> {
                    var source=call.getArgument(2,DebugFlowToolSources.Source.class);var role=call.getArgument(3,FileParseDebugOutputFilePort.Role.class);var body=call.getArgument(5,byte[].class);
                    return new FileParseDebugTechnicalFile(role==FileParseDebugOutputFilePort.Role.AI_RAW?901L:902L,context.child().debugRun().scope(),100L,101L,
                            FileParseDebugPlan.Side.CANDIDATE,context.child().owner().sidePlanDigest(),"root-a","flow:1",HASH,HASH,400L,401L,context.source().digest(),source.digest(),role,
                            source.derived()==null?null:source.derived().id(),role==FileParseDebugOutputFilePort.Role.AI_RAW?1901L:1902L,"debug-output",Sha256Digests.bytes(body),body.length,null,
                            context.child().lease().executionRef(),NOW,0,role==FileParseDebugOutputFilePort.Role.AI_RAW?501L:null,1002L);
                });
        var invocation=new DebugFlowExtractionInvocation((run,node,selected,input,actualJob) -> new DebugFlowExtractionInvocation.Binding(JSON.valueToTree(input.values().get("page")),strategy,Duration.ofSeconds(30)),
                owners,access,sources,reader,writer,calls,Optional.empty(),Optional.of(new DebugFlowExtractionInvocation.AiPorts(facts,service)),resources,cpu,runner);
        var aiTool=(FileParseAtomicExtractionTool)FileParseExtractionTools.defaults().stream().filter(value -> value instanceof FileParseAtomicExtractionTool atomic && atomic.extractionKind()==FileParseAtomicExtractionTool.Kind.MULTIMODAL).findFirst().orElseThrow();
        try(var prepared=invocation.prepare(context.child().flowRun(),context.preflight().current().node(),aiTool,context.input(),context.job(),context.child().lease().authority().leaseUntil())) {
            var result=prepared.execute(context.child().lease());
            assertThat(result.failure()).isNull();assertThat(result.createdArtifactIds()).containsExactly(901L,902L);
            assertThat(result.value().path("candidate").path("field").asText()).isEqualTo("value");
        }
        verify(resources).release(providerPermit,true);verify(resources).release(cpuPermit,true);
    }
    @Test void aDerivedPageMustBindItsActualOriginalSourceAnchorBeforeCpuAdmission() {
        var context=context(FileParseDebugRecords.Mode.PARSE_COMPARE);var derived=new DebugFlowToolSources.Source(context.source().original(),file(context),null,null,null);
        when(sources.resolve(context.preflight(),context.selected(),derived.reference())).thenReturn(derived);
        var originalPage=JSON.convertValue(context.input().values().get("page"),new tools.jackson.core.type.TypeReference<Map<String,Object>>() {});
        var page=new java.util.LinkedHashMap<String,Object>(originalPage);page.put("source",derived.reference());
        page.put("sourceAnchor",Map.of("artifactId","402","checksumSha256",HASH));
        var wrong=new FileParseToolInput(Map.of("page",page),Map.of(),List.of());
        var invocation=invocation(new DebugFlowExtractionInvocation.Native(context.source().reference()));
        var permit=mock(FileParseResourcePermit.class);when(resources.tryAcquire(any(),eq(cpu),any())).thenReturn(permit);
        org.mockito.Mockito.clearInvocations(resources,reader,writer,calls);
        assertThatThrownBy(() -> invocation.prepare(context.child().flowRun(),context.preflight().current().node(),tool,wrong,context.job(),context.child().lease().authority().leaseUntil()))
                .hasMessage("DEBUG_FLOW_EXTRACTION_SOURCE_ANCHOR_DRIFT");
        verifyNoInteractions(resources,reader,writer,calls);
        page.put("sourceAnchor",context.source().reference());var valid=new FileParseToolInput(Map.of("page",page),Map.of(),List.of());
        try(var prepared=invocation.prepare(context.child().flowRun(),context.preflight().current().node(),tool,valid,context.job(),context.child().lease().authority().leaseUntil())) {
            assertThat(prepared.input()).isSameAs(valid);verifyNoInteractions(reader,writer,calls);
        }
        verify(resources).release(permit,true);
    }
    @Test void bindingReceivesTheActualChildJobBeforeDeadlineAndPrepare() {
        var context=context(FileParseDebugRecords.Mode.PARSE_COMPARE);
        var invocation=new DebugFlowExtractionInvocation((run,node,tool,input,actualJob)->{
            assertThat(actualJob).isSameAs(context.job());throw new IllegalStateException("ACTUAL_EXTRACTION_CHILD_BINDING_VISITED");
        },owners,access,sources,reader,writer,calls,Optional.empty(),Optional.empty(),resources,cpu,runner);
        var tool=new io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool();
        org.mockito.Mockito.clearInvocations(resources,reader,writer,calls);
        assertThatThrownBy(()->invocation.deadline(context.child().flowRun(),context.preflight().current().node(),tool,context.input(),context.job(),NOW,NOW.plusSeconds(30))).hasMessage("ACTUAL_EXTRACTION_CHILD_BINDING_VISITED");
        assertThatThrownBy(()->invocation.prepare(context.child().flowRun(),context.preflight().current().node(),tool,context.input(),context.job(),NOW.plusSeconds(30))).hasMessage("ACTUAL_EXTRACTION_CHILD_BINDING_VISITED");
        verifyNoInteractions(resources,reader,writer,calls);
    }
    private DebugFlowExtractionInvocation invocation(DebugFlowExtractionInvocation.Strategy strategy) {
        return new DebugFlowExtractionInvocation((run,node,selected,input,actualJob) -> new DebugFlowExtractionInvocation.Binding(JSON.valueToTree(input.values().get("page")),strategy,Duration.ofSeconds(30)),
                owners,access,sources,reader,writer,calls,Optional.empty(),Optional.empty(),resources,cpu,runner);
    }
    private record Context(io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner child,DebugFlowSourceAccess.Preflight preflight,
            DebugFlowOwnerAdapter.Selected selected,DebugFlowToolSources.Source source,FileParseToolInput input,io.saasforge.asynctask.core.AsyncJob job) { }
    private Context context(FileParseDebugRecords.Mode mode) {return context(mode,false);}
    private Context context(FileParseDebugRecords.Mode mode,boolean image) {
        var child=fixture.child("root-a",HASH,mode);var preclaim=fixture.preclaim(child);
        var job=mock(io.saasforge.asynctask.core.AsyncJob.class);when(job.jobId()).thenReturn(201L);when(job.attempts()).thenReturn(1);
        when(job.tenantId()).thenReturn(7L);when(job.sourceAppId()).thenReturn(10L);
        when(job.executionScope()).thenReturn(io.saasforge.security.ExecutionScope.APP);when(job.status()).thenReturn(io.saasforge.asynctask.core.AsyncJobStatus.RUNNING);
        when(owners.requireFlowChild(child.lease())).thenReturn(child);
        when(fixture.authority.requirePreclaim(child.lease().node(),job)).thenReturn(preclaim);
        var selected=fixture.owners.prepare(child.lease().node(),job).selected();
        when(owners.prepare(child.lease().node(),job)).thenReturn(new DebugFlowOwnerAdapter.PreclaimSelection(preclaim,selected));
        var source=new FileParseArtifact(401L,7L,10L,400L,null,300L,FileParseArtifactRole.NATIVE_TEXT,"native-text",image?"image/png":"text/plain",11,
                Sha256Digests.bytes("native text".getBytes()),0,null,image?10:null,image?20:null,true,false,Map.of(),"SYSTEM",null,"original-fixture",NOW);
        var resolved=new DebugFlowToolSources.Source(source,null,image?10:null,image?20:null,null);
        var frozen=mock(FileParseVerifiedDebugSource.class);when(frozen.artifacts()).thenReturn(List.of(source));
        var preflight=new DebugFlowSourceAccess.Preflight(preclaim,selected.revision(),frozen,selected.targets(),null);
        when(access.preparePreclaim(child.lease().node(),job)).thenReturn(preflight);
        when(sources.resolve(preflight,selected,resolved.reference())).thenReturn(resolved);
        var page=Map.<String,Object>of("itemKey","page-0","order",0,"pageIndex",0,"source",resolved.reference(),"nativeText",resolved.reference(),"nativeTextLength",11,
                "target",Map.of("debugRunId","100","runCaseId","101","side","CANDIDATE","rootCode","root-a","targetDigest",selected.plan().target().digest()));
        return new Context(child,preflight,selected,resolved,new FileParseToolInput(Map.of("page",page),image?Map.of("executionProfile",Map.of("code","fixture","version","1")):Map.of(),List.of()),job);
    }
    private FileParseDebugTechnicalFile file(Context context) {
        return new FileParseDebugTechnicalFile(901L,context.child().debugRun().scope(),100L,101L,FileParseDebugPlan.Side.CANDIDATE,
                context.child().owner().sidePlanDigest(),"root-a","flow:1",HASH,HASH,400L,401L,context.source().digest(),context.source().digest(),
                FileParseDebugOutputFilePort.Role.EXTRACTED_JSON,null,1901L,"debug-json",HASH,2,null,context.child().lease().executionRef(),NOW,0,null,1002L);
    }
}
