package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowExtractionBindings;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowExtractionInvocation;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowInvocationBindings;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionArtifacts;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets;
import io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool;
import io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowPreclaim;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicExtractionTool;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.JSON;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DebugFlowExtractionBindingsTest {
    final DebugFlowInvocationBindings qualified=mock(DebugFlowInvocationBindings.class);
    final DebugFlowToolSources sources=mock(DebugFlowToolSources.class);
    final FileParseOcrNativeTargets ocr=mock(FileParseOcrNativeTargets.class);
    final DebugFlowExtractionBindings bindings=new DebugFlowExtractionBindings(qualified,sources,mock(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof.class),new FileParsingProperties(),Optional.of(ocr),Optional.empty(),Optional.empty());
    record Fixture(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,AsyncJob job,
            FileParseAtomicExtractionTool tool,FileParseToolInput input,DebugFlowInvocationBindings.Context context,DebugFlowToolSources.Source source) { }
    Fixture fixture(Long app,boolean nativeText) {
        FileParseAtomicExtractionTool tool=nativeText?new NativeExtractTool():new OcrExtractTool();
        var source=new DebugFlowToolSources.Source(new FileParseArtifact(401L,7L,app,400L,null,null,nativeText?FileParseArtifactRole.NATIVE_TEXT:FileParseArtifactRole.INPUT,
                "source",nativeText?"text/plain":"image/png",100,HASH,0,null,nativeText?null:10,nativeText?null:20,true,false,Map.of(),"SYSTEM",null,"actual-source",NOW),null,nativeText?null:10,nativeText?null:20,null);
        var owner=new FileParseFlowOwner.DebugOwner(new FileParseFlowScope(7L,app),100L,101L,FileParseFlowOwner.Side.CANDIDATE,"root-a",io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,FileParseFlowOwner.Purpose.STAGE,null,HASH,null);
        var run=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);when(run.owner()).thenReturn(owner);
        var node=mock(FileParseFlowRuntimeRecords.NodeSnapshot.class);var job=mock(AsyncJob.class);
        var page=Map.of("source",source.reference(),"nativeText",source.reference(),"pageIndex",0);
        Map<String,Object> parameters=nativeText?Map.of():Map.of("executionProfile",Map.of("code","ocr-policy","version","1"));
        var input=new FileParseToolInput(Map.of("page",page),parameters,List.of());
        var side=mock(FileParseDebugPlan.class);var target=mock(FileParseDebugTarget.class);var definition=mock(FileParseProfileDefinition.class);
        when(side.sourceRequestId()).thenReturn(400L);when(side.target()).thenReturn(target);when(target.definition()).thenReturn(definition);
        when(definition.outputSchema()).thenReturn(JSON.createObjectNode());when(definition.inputPolicy()).thenReturn(new FileParseProfileDefinition.InputPolicy(java.util.Set.of("text/plain","image/png"),1000,2,10000));
        var selected=new DebugFlowOwnerAdapter.Selected(null,side,null,List.of(target));
        var preclaim=mock(VerifiedDebugFlowPreclaim.class);var debugRun=mock(FileParseDebugRecords.Run.class);when(debugRun.mode()).thenReturn(FileParseDebugRecords.Mode.PARSE_COMPARE);when(preclaim.debugRun()).thenReturn(debugRun);
        var preflight=new DebugFlowSourceAccess.Preflight(preclaim,null,null,List.of(target),null);
        var call=mock(FileParseFlowNodeDefinition.Tool.class);when(call.id()).thenReturn("extract");when(call.parameters()).thenReturn(parameters);
        var writer=FileParseExtractionArtifacts.outputIdentity();
        var implementation=new ExpressionImplementationManifest(Map.of("test","sha256:"+HASH),Map.of(),Map.of());
        String code=nativeText?writer.code():"ocr-policy", version=nativeText?writer.version():"1", digest=nativeText?writer.digest():HASH;
        var pin=new FileParseFlowToolTargetBinding(app,tool.descriptor().code(),"1",HASH,nativeText?FileParseFlowToolTargetBinding.Kind.PREPROCESS:FileParseFlowToolTargetBinding.Kind.OCR,
                code,version,digest,digest,implementation);
        var plan=mock(FileParseFlowPlan.class);when(plan.targetBindings()).thenReturn(Map.of("extract",pin));
        var context=new DebugFlowInvocationBindings.Context(selected,preflight,plan,call,Map.of("maximumBytes",800));
        when(qualified.prepare(run,node,tool,input,job)).thenReturn(context);when(sources.resolve(preflight,selected,source.reference())).thenReturn(source);
        if(!nativeText) {
            var profile=new io.saasforge.ocr.domain.OcrExecutionProfile(app,"ocr-policy","1","local",Map.of(),null);
            var resolved=new FileParseOcrNativeTargets.Resolved(new io.saasforge.ocr.domain.OcrNativeRecognitionCall.Target(io.saasforge.ocr.domain.OcrRecognitionType.GENERAL_TEXT,profile,HASH),
                    mock(io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy.class),implementation);
            pin=new FileParseFlowToolTargetBinding(app,tool.descriptor().code(),"1",HASH,FileParseFlowToolTargetBinding.Kind.OCR,"ocr-policy","1",profile.digest(),resolved.target().bindingDigest(),implementation);
            when(plan.targetBindings()).thenReturn(Map.of("extract",pin));
            when(ocr.resolvePinned(app,parameters,tool,pin)).thenReturn(resolved);
        }
        return new Fixture(run,node,job,tool,input,context,source);
    }
    @Test void bothAppsUseQualifiedNativeTextAndActualOcrPolicyWithoutFileIo() {
        for(Long app:List.of(21L,22L))for(boolean nativeText:List.of(true,false)) {
            var f=fixture(app,nativeText);var result=bindings.resolve(f.run(),f.node(),f.tool(),f.input(),f.job());
            assertThat(result.page()).isEqualTo(JSON.valueToTree(f.input().values().get("page")));
            assertThat(result.strategy()).isInstanceOf(nativeText?DebugFlowExtractionInvocation.Native.class:DebugFlowExtractionInvocation.Ocr.class);
            if(!nativeText)assertThat(((DebugFlowExtractionInvocation.Ocr)result.strategy()).target().executionProfile().sourceAppId()).isEqualTo(app);
        }
    }
    @Test void singlePageSavedRawMayRetainTransitiveAncestorsButCannotCoverAnotherSelectedPage() {
        for(Long app:List.of(21L,22L)) {
            var f=fixture(app,false);
            when(f.context().source().current().debugRun().mode()).thenReturn(FileParseDebugRecords.Mode.RULE_REPLAY);
            var root=mock(io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.Root.class);
            when(root.pageArtifactIds()).thenReturn(List.of(401L));
            when(root.replayInputs()).thenReturn(List.of(new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.Input(402L,501L,FileParseArtifactRole.OCR_RAW,List.of(399L,401L))));
            var selected=new DebugFlowOwnerAdapter.Selected(null,f.context().selected().plan(),root,f.context().selected().targets());
            var source=mock(io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.class);
            var raw=mock(FileParseArtifact.class);when(raw.artifactId()).thenReturn(402L);when(raw.checksumSha256()).thenReturn(HASH);
            when(source.artifacts()).thenReturn(List.of(raw));
            var material=new DebugFlowSourceAccess.Preflight(f.context().source().current(),null,source,f.context().source().targets(),null);
            var context=new DebugFlowInvocationBindings.Context(selected,material,f.context().plan(),f.context().call(),f.context().contractParameters());
            when(qualified.prepare(f.run(),f.node(),f.tool(),f.input(),f.job())).thenReturn(context);
            when(sources.resolve(material,selected,f.source().reference())).thenReturn(f.source());
            var binding=bindings.resolve(f.run(),f.node(),f.tool(),f.input(),f.job());
            assertThat(binding.strategy()).isInstanceOfSatisfying(DebugFlowExtractionInvocation.Saved.class,
                    saved->assertThat(saved.rawReference()).containsEntry("artifactId","402"));
            when(root.pageArtifactIds()).thenReturn(List.of(401L,403L));
            when(root.replayInputs()).thenReturn(List.of(new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.Input(402L,501L,FileParseArtifactRole.OCR_RAW,List.of(399L,401L,403L))));
            assertThatThrownBy(()->bindings.resolve(f.run(),f.node(),f.tool(),f.input(),f.job())).hasMessage("DEBUG_FLOW_EXTRACTION_BINDING_INVALID");
        }
    }
    @Test void missingSavedRawInReplayCannotStartANewProviderCall() {
        var f=fixture(21L,false);when(f.context().source().current().debugRun().mode()).thenReturn(FileParseDebugRecords.Mode.RULE_REPLAY);
        assertThatThrownBy(()->bindings.resolve(f.run(),f.node(),f.tool(),f.input(),f.job())).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void resolvedSourceCannotCrossAppAndDriftedTargetCannotBeDispatched() {
        var f=fixture(21L,false);when(f.context().plan().targetBindings()).thenReturn(Map.of());
        assertThatThrownBy(()->bindings.resolve(f.run(),f.node(),f.tool(),f.input(),f.job())).isInstanceOf(IllegalArgumentException.class);
        var other=fixture(21L,true);var wrong=mock(FileParseArtifact.class);when(wrong.tenantId()).thenReturn(7L);when(wrong.sourceAppId()).thenReturn(22L);
        when(sources.resolve(other.context().source(),other.context().selected(),other.source().reference())).thenReturn(new DebugFlowToolSources.Source(wrong,null,null,null,null));
        final var changed=other;assertThatThrownBy(()->bindings.resolve(changed.run(),changed.node(),changed.tool(),changed.input(),changed.job())).isInstanceOf(IllegalArgumentException.class);
    }
}
