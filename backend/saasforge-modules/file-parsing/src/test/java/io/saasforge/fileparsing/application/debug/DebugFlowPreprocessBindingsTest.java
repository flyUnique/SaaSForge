package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowInvocationBindings;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowPreprocessBindings;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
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
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicPreprocessTool;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Qualified owner/source ports are controlled; native Tool identity, source metadata and policy reduction are actual. */
class DebugFlowPreprocessBindingsTest {
    final DebugFlowInvocationBindings qualified=mock(DebugFlowInvocationBindings.class);
    final DebugFlowToolSources sources=mock(DebugFlowToolSources.class);
    final FileParsingProperties properties=new FileParsingProperties();
    final DebugFlowPreprocessBindings bindings=new DebugFlowPreprocessBindings(qualified,sources,properties);
    record Fixture(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseToolInput input,
            AsyncJob job,FileParseAtomicPreprocessTool tool,DebugFlowInvocationBindings.Context context,DebugFlowToolSources.Source source) { }
    Fixture fixture(Long app,String code,Map<String,Object> parameters) {
        FileParseAtomicPreprocessTool tool=switch(code) {
            case "pdf.inspect"->new io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfInspectTool();
            case "pdf.native-text"->new io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfNativeTextTool();
            case "pdf.render"->new io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfRenderTool();
            case "image.normalize"->new io.saasforge.fileparsing.adapter.toolflow.preprocess.ImageNormalizeTool();
            case "zip.member"->new io.saasforge.fileparsing.adapter.toolflow.preprocess.ZipMemberTool();
            case "region.crop"->new io.saasforge.fileparsing.adapter.toolflow.preprocess.RegionCropTool();
            default->throw new AssertionError();
        };
        String type=code.startsWith("pdf.")?"application/pdf":code.equals("zip.member")?"application/zip":"image/png";
        boolean image=type.equals("image/png");
        var original=new FileParseArtifact(401L,7L,app,400L,null,null,FileParseArtifactRole.INPUT,"original",type,100,HASH,image?0:null,null,image?2:null,image?3:null,true,false,Map.of(),"SYSTEM",null,"actual-source",NOW);
        var source=new DebugFlowToolSources.Source(original,null,image?2:null,image?3:null,null);
        var preprocess=new FileParseProfileDefinition.StageDefinition(FileParseStageCode.PREPROCESS,"builtin.document-preprocess","1","native",1,false,Map.of("allowedArchiveMemberContentTypes",List.of("image/png")));
        var target=new FileParseDebugTarget(FileParseDebugTarget.Kind.PUBLISHED,30L,31L,0,null,HASH,new FileParseProfileDefinition(app,"profile","Profile",1,"handler",
                new FileParseProfileDefinition.InputPolicy(Set.of("application/pdf","image/png","application/zip"),1000,2,1000),List.of(preprocess),FileParseDebugCasePlanTest.JSON.createObjectNode(),
                new FileParseProfileDefinition.QualityPolicy(0),new FileParseProfileDefinition.ReviewPolicy(false),new FileParseProfileDefinition.RetentionPolicy(1)));
        var side=new FileParseDebugPlan(FileParseDebugPlan.Side.CANDIDATE,400L,HASH,List.of(401L),target,FileParseDebugCasePlanTest.JSON.createObjectNode(),List.of());
        var owner=new FileParseFlowOwner.DebugOwner(new FileParseFlowScope(7L,app),100L,101L,FileParseFlowOwner.Side.CANDIDATE,"root-a",FileParseStageCode.PREPROCESS,FileParseFlowOwner.Purpose.STAGE,null,side.digest(),null);
        var run=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);when(run.owner()).thenReturn(owner);
        var node=mock(FileParseFlowRuntimeRecords.NodeSnapshot.class);when(node.itemOrder()).thenReturn(null);
        var job=mock(AsyncJob.class);var selected=new DebugFlowOwnerAdapter.Selected(null,side,null,List.of(target));
        var current=mock(VerifiedDebugFlowPreclaim.class);var nativeRun=mock(FileParseDebugRecords.Run.class);when(nativeRun.mode()).thenReturn(FileParseDebugRecords.Mode.PARSE_COMPARE);when(current.debugRun()).thenReturn(nativeRun);
        var preflight=new DebugFlowSourceAccess.Preflight(current,null,null,List.of(target),null);
        var call=mock(FileParseFlowNodeDefinition.Tool.class);when(call.id()).thenReturn("native");
        var pin=new FileParseFlowToolTargetBinding(app,code,"1",HASH,FileParseFlowToolTargetBinding.Kind.PREPROCESS,tool.operation().code(),tool.operation().version(),tool.operation().digest(),tool.operation().digest(),new ExpressionImplementationManifest(Map.of("test","sha256:"+HASH),Map.of(),Map.of()));
        var plan=mock(FileParseFlowPlan.class);when(plan.targetBindings()).thenReturn(Map.of("native",pin));
        var context=new DebugFlowInvocationBindings.Context(selected,preflight,plan,call,Map.of("maximumBytes",800,"maximumPages",1));
        var values=new java.util.LinkedHashMap<String,Object>();values.put("source",source.reference());if(code.equals("pdf.render"))values.put("page",Map.of("pageIndex",0));if(code.equals("zip.member"))values.put("memberOrder",0);
        var input=new FileParseToolInput(values,parameters,List.of());
        when(qualified.prepare(eq(run),eq(node),eq(tool),eq(input),eq(job))).thenReturn(context);when(sources.resolve(preflight,selected,source.reference())).thenReturn(source);
        return new Fixture(run,node,input,job,tool,context,source);
    }
    @Test void bothAppsReducePdfImageAndArchiveOperationsToActualTargetAndPlatformLimits() {
        properties.getPreprocess().setLocalPdfRenderDpi(120);
        for(Long app:List.of(21L,22L))for(String code:List.of("pdf.inspect","pdf.native-text","pdf.render","image.normalize","zip.member")) {
            var f=fixture(app,code,code.equals("pdf.render")?Map.of("dpi",300):Map.of());
            var value=bindings.resolve(f.run(),f.node(),f.tool(),f.input(),f.job());
            assertThat(value.budget().maximumOwnerBytes()).isEqualTo(800);assertThat(value.budget().maximumOutputPixels()).isEqualTo(1000);
            if(code.startsWith("pdf."))assertThat(value.operationParameters().get("maxPages")).isEqualTo(1);
            if(code.equals("pdf.render"))assertThat(value.operationParameters().get("dpi")).isEqualTo(120);
            if(code.equals("image.normalize"))assertThat(value.pageIndex()).isZero();
            if(code.equals("zip.member")){assertThat(value.operationParameters().get("allowedContentTypes")).isEqualTo(List.of("image/png"));assertThat(value.operationParameters().get("maxDepth")).isEqualTo(0);}
            verify(qualified).prepare(f.run(),f.node(),f.tool(),f.input(),f.job());
        }
    }
    @Test void configuredCropDerivesOnlyTheActualSourceFrameAndNoRegionIdentity() {
        var f=fixture(21L,"region.crop",Map.of("rectangle",Map.of("x",0,"y",0,"width",0.5,"height",1),"regionCode","left"));
        var value=bindings.resolve(f.run(),f.node(),f.tool(),f.input(),f.job());
        var geometry=io.saasforge.common.json.JsonContractSupport.readContract(FileParseDebugCasePlanTest.JSON.valueToTree(value.operationParameters().get("debugGeometry")),io.saasforge.fileparsing.core.debug.FileParseDebugCropGeometry.class);
        assertThat(geometry.regionId()).isNull();assertThat(geometry.regionCode()).isEqualTo("left");assertThat(geometry.input()).isEqualTo(f.source().reference());assertThat(geometry.pixelBounds().width()).isEqualTo(1);
    }
    @Test void replayModeCannotAcquireANewPreprocessingBinding() {
        var f=fixture(21L,"pdf.render",Map.of());
        when(f.context().source().current().debugRun().mode()).thenReturn(FileParseDebugRecords.Mode.RULE_REPLAY);
        assertThatThrownBy(()->bindings.resolve(f.run(),f.node(),f.tool(),f.input(),f.job())).hasMessage("DEBUG_FLOW_PREPROCESS_BINDING_INVALID");
    }
    @Test void evenAResolvedSourceCannotCrossTheActualNativeApplication() {
        var f=fixture(21L,"image.normalize",Map.of());var original=org.mockito.Mockito.spy(f.source().original());when(original.sourceAppId()).thenReturn(22L);
        when(sources.resolve(f.context().source(),f.context().selected(),f.source().reference())).thenReturn(new DebugFlowToolSources.Source(original,null,2,3,null));
        assertThatThrownBy(()->bindings.resolve(f.run(),f.node(),f.tool(),f.input(),f.job())).hasMessage("DEBUG_FLOW_PREPROCESS_BINDING_INVALID");
    }
    @Test void aPageOutsideTheActualReducedContractIsRejectedDuringBinding() {
        var f=fixture(21L,"pdf.render",Map.of());var values=new java.util.LinkedHashMap<>(f.input().values());values.put("page",Map.of("pageIndex",1));
        var changed=new FileParseToolInput(values,f.input().parameters(),List.of());when(qualified.prepare(f.run(),f.node(),f.tool(),changed,f.job())).thenReturn(f.context());
        assertThatThrownBy(()->bindings.resolve(f.run(),f.node(),f.tool(),changed,f.job())).isInstanceOf(IllegalArgumentException.class);
    }

}
