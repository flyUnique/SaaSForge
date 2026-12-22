package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParseProductionPreprocessBindings;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfInspectTool;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseProductionPreprocessBindingsTest {
    private static final String HASH="a".repeat(64);
    private final PdfInspectTool tool=new PdfInspectTool();
    private final FileParseRequestRepository requests=mock(FileParseRequestRepository.class);
    private final FileParseProfileRepository profiles=mock(FileParseProfileRepository.class);
    private final FileParseArtifactRepository artifacts=mock(FileParseArtifactRepository.class);
    private final FileParseFlowPlanResolver plans=mock(FileParseFlowPlanResolver.class);
    private final FileParseFlowTargetBindingPort targets=mock(FileParseFlowTargetBindingPort.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    private final FileParsingProperties properties=new FileParsingProperties();
    private record Fixture(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseToolInput input,FileParseArtifact source,FileParseProfileVersion profile) { }
    private Fixture fixture(Long app) {return fixture(app,tool,Map.of(),null);}
    private Fixture fixture(Long app,io.saasforge.fileparsing.port.toolflow.FileParseAtomicPreprocessTool selected,Map<String,Object> parameters,FileParseArtifact image) {
        var request=mock(FileParseRequestSnapshot.class);when(request.requestId()).thenReturn(10L);when(request.tenantId()).thenReturn(7L);when(request.sourceAppId()).thenReturn(app);
        when(request.profileVersionId()).thenReturn(500L);when(request.status()).thenReturn(FileParseRequestStatus.PROCESSING);when(request.versionNo()).thenReturn(7L);when(request.asyncJobId()).thenReturn(900L);
        when(requests.findSnapshotById(7L,app,10L)).thenReturn(Optional.of(request));
        var profile=mock(FileParseProfileVersion.class);when(profile.appId()).thenReturn(app);when(profile.profileVersionId()).thenReturn(500L);when(profile.profileCode()).thenReturn("profile");when(profile.versionNo()).thenReturn(1);
        when(profile.status()).thenReturn(FileParseProfileVersion.Status.RETIRED);when(profile.inputPolicy()).thenReturn(new FileParseProfileDefinition.InputPolicy(Set.of("application/pdf","image/png"),4096,2,10000));
        when(profile.stageConfig()).thenReturn(List.of(stage(Map.of())));
        when(profiles.findVersionById(app,500L)).thenReturn(Optional.of(profile));
        var pdf=new FileParseArtifact(61L,7L,app,10L,31L,40L,FileParseArtifactRole.INPUT,"source","application/pdf",100,HASH,null,null,null,null,true,false,Map.of(),"SYSTEM",null,"job:900",Instant.EPOCH);
        var source=image==null?pdf:image;when(artifacts.findById(7L,app,10L,61L)).thenReturn(Optional.of(source));
        var input=new FileParseToolInput(Map.of("source",Map.of("artifactId","61","checksumSha256",HASH)),parameters,List.of());
        var definition=FileParseFlowDefinition.parse("""
                {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"inspect","tool":{"code":"pdf.inspect","version":"1"},
                "inputs":{"source":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/source"}},"parameters":{},"retry":{"maxAttempts":1}}}
                """.replace("pdf.inspect",selected.descriptor().code()).replace("\"parameters\":{}","\"parameters\":"+JsonContractSupport.strictMapper().writeValueAsString(parameters)));
        var pin=new FileParseFlowToolTargetBinding(app,selected.descriptor().code(),"1",CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(parameters)),FileParseFlowToolTargetBinding.Kind.PREPROCESS,
                selected.operation().code(),selected.operation().version(),selected.operation().digest(),selected.operation().digest(),new ExpressionImplementationManifest(Map.of("test","sha256:"+HASH),Map.of(),Map.of()));
        var plan=mock(FileParseFlowPlan.class);when(plan.definition()).thenReturn(definition);when(plan.stageCode()).thenReturn(FileParseStageCode.PREPROCESS);when(plan.inputSchema()).thenReturn(new FileParseFlowPortSchema(selected.descriptor().inputSchema()));
        when(plan.limits()).thenReturn(io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits.defaults());when(plan.digest()).thenReturn(HASH);when(plan.targetBindings()).thenReturn(Map.of("inspect",pin));
        var run=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);when(run.owner()).thenReturn(new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L,app),10L,FileParseStageCode.PREPROCESS));
        when(run.ownerGeneration()).thenReturn(7L);when(run.parentJobId()).thenReturn(900L);when(run.planDigest()).thenReturn(HASH);when(run.definition()).thenReturn(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,500L,null,null));
        when(plans.resolve(run)).thenReturn(new FileParseFlowPlanResolver.Resolved(plan,false,false));when(targets.qualify(any(),any())).thenReturn(Map.of("inspect",pin));
        var node=mock(FileParseFlowRuntimeRecords.NodeSnapshot.class);when(node.nodePath()).thenReturn("body");when(node.itemOrder()).thenReturn(null);
        return new Fixture(run,node,input,source,profile);
    }
    private static FileParseProfileDefinition.StageDefinition stage(Map<String,Object> contract) {
        return new FileParseProfileDefinition.StageDefinition(FileParseStageCode.PREPROCESS,"flow.preprocess","1","native",1,false,Map.of("flow",Map.of(),"contract",contract));
    }
    private FileParseProductionPreprocessBindings bindings() {return new FileParseProductionPreprocessBindings(requests,profiles,artifacts,plans,targets,properties);}
    @Test void repairCropUsesItsVerifiedUnitContractAndTargetBudgetWithoutTreatingPhysicalPageAsUnitCount() {
        for(Long app:List.of(21L,22L)) {
            var crop=new io.saasforge.fileparsing.adapter.toolflow.preprocess.RegionCropTool();
            var parameters=Map.<String,Object>of("rectangle",Map.of("x",0,"y",0,"width",0.5,"height",1),"regionCode","body");
            var page=new FileParseArtifact(61L,7L,app,10L,31L,40L,FileParseArtifactRole.PREPROCESS_PAGE,"page","image/png",100,HASH,7,null,100,100,true,false,Map.of(),"SYSTEM",null,"job:900",Instant.EPOCH);
            var f=fixture(app,crop,parameters,page);
            when(f.profile.inputPolicy()).thenReturn(new FileParseProfileDefinition.InputPolicy(Set.of("image/png"),4096,10,10000));
            var plan=plans.resolve(f.run).plan();when(plan.stageCode()).thenReturn(FileParseStageCode.EXTRACT);
            when(f.run.owner()).thenReturn(new FileParseFlowOwner.UnitOwner(new FileParseFlowScope(7L,app),10L,1002L,1001L,
                    FileParseFlowOwner.Purpose.REPAIR,"r1",HASH,FileParseStageCode.BUSINESS_MATCH));
            when(f.node.itemOrder()).thenReturn(0);
            var target=mock(FileParseProfileVersion.class);when(target.appId()).thenReturn(app);when(target.profileVersionId()).thenReturn(600L);
            when(target.status()).thenReturn(FileParseProfileVersion.Status.RETIRED);
            when(target.inputPolicy()).thenReturn(new FileParseProfileDefinition.InputPolicy(Set.of("image/png"),2048,1,5000));
            when(profiles.findVersionById(app,600L)).thenReturn(Optional.of(target));
            var unitPlan=mock(io.saasforge.fileparsing.core.flow.FileParseUnitPlan.class);
            when(unitPlan.profileVersionId()).thenReturn(600L);when(unitPlan.artifactIds()).thenReturn(List.of(61L));
            when(unitPlan.processorParameters()).thenReturn(Map.of("flow",Map.of(),"contract",Map.of("maximumBytes",512,"maximumPages",1)));
            var unit=mock(io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.class);when(unit.plan()).thenReturn(unitPlan);
            when(unit.state()).thenReturn(io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.RUNNING);
            var owners=mock(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowOwners.class);when(owners.verify(f.run)).thenReturn(unit);
            var bindings=new FileParseProductionPreprocessBindings(requests,profiles,artifacts,plans,targets,properties,()->owners);
            var binding=bindings.resolve(f.run,f.node,crop,f.input);
            assertThat(binding.pageIndex()).isEqualTo(7);assertThat(binding.outputOrder()).isZero();
            assertThat(binding.budget().maximumOwnerBytes()).isEqualTo(512);assertThat(binding.budget().maximumOutputPixels()).isEqualTo(5000);
            when(unitPlan.artifactIds()).thenReturn(List.of(62L));
            assertThatThrownBy(()->bindings.resolve(f.run,f.node,crop,f.input)).isInstanceOf(IllegalArgumentException.class);
            when(unitPlan.artifactIds()).thenReturn(List.of(61L));
            when(unit.state()).thenReturn(io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.SUCCEEDED);
            assertThatThrownBy(()->bindings.resolve(f.run,f.node,crop,f.input)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void configuredRectangleUsesActualCanonicalPageDimensionsAndNeverInventsARegionId() {
        for(Long app:List.of(21L,22L)) {
            var crop=new io.saasforge.fileparsing.adapter.toolflow.preprocess.RegionCropTool();
            var rectangle=Map.<String,Object>of("x",0.25,"y",0.1,"width",0.5,"height",0.8);
            var parameters=Map.<String,Object>of("rectangle",rectangle,"regionCode","body");
            var page=new FileParseArtifact(61L,7L,app,10L,31L,40L,FileParseArtifactRole.PREPROCESS_PAGE,"page","image/png",100,HASH,0,null,100,100,true,false,Map.of(),"SYSTEM",null,"job:900",Instant.EPOCH);
            var f=fixture(app,crop,parameters,page);
            new FileParseFlowPortSchema(crop.descriptor().inputSchema()).validateValue(JsonContractSupport.strictMapper().valueToTree(f.input.values()));
            new FileParseFlowPortSchema(crop.descriptor().parameterSchema()).validateValue(JsonContractSupport.strictMapper().valueToTree(parameters));
            assertThat(FileParseProductionPreprocessBindings.supports(crop)).isTrue();
            var binding=bindings().resolve(f.run,f.node,crop,f.input);
            var geometry=io.saasforge.fileparsing.core.region.FileParseRegionGeometry.fromSummary((Map<?,?>)binding.operationParameters().get("geometry"));
            assertThat(geometry.sourceArtifactId()).isEqualTo(61L);assertThat(geometry.rootArtifactId()).isEqualTo(61L);
            assertThat(geometry.pixelBounds()).isEqualTo(new io.saasforge.fileparsing.core.region.FileParsePixelRectangle(25,10,50,80));
            assertThat(geometry.detectorCode()).isEqualTo(crop.operation().code());
            assertThat(binding.operationParameters()).containsEntry("maxOutputBytes",4096).doesNotContainKeys("rectangle","regionCode");
            var withForgedRegion=new FileParseToolInput(Map.of("source",f.input.values().get("source"),"region",Map.of("regionId","999")),parameters,List.of());
            assertThatThrownBy(()->bindings().resolve(f.run,f.node,crop,withForgedRegion)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void aStandaloneImageHasItsRealFirstPhysicalPageBeforeAFollowingCrop() {
        var image=new FileParseArtifact(61L,7L,21L,10L,31L,40L,FileParseArtifactRole.INPUT,"image","image/png",100,HASH,null,null,100,100,true,false,Map.of(),"SYSTEM",null,"job:900",Instant.EPOCH);
        var normalize=new io.saasforge.fileparsing.adapter.toolflow.preprocess.ImageNormalizeTool();
        var f=fixture(21L,normalize,Map.of(),image);
        assertThat(bindings().resolve(f.run,f.node,normalize,f.input).pageIndex()).isZero();
    }
    @Test void aRectangleCannotExceedItsPageOrPixelBudgetOrBorrowAnotherCropAsCanonicalSource() {
        var crop=new io.saasforge.fileparsing.adapter.toolflow.preprocess.RegionCropTool();
        var page=new FileParseArtifact(61L,7L,21L,10L,31L,40L,FileParseArtifactRole.PREPROCESS_PAGE,"page","image/png",100,HASH,0,null,100,100,true,false,Map.of(),"SYSTEM",null,"job:900",Instant.EPOCH);
        var wrong=Map.<String,Object>of("rectangle",Map.of("x",0.5,"y",0,"width",1,"height",1),"regionCode","outside");
        var f=fixture(21L,crop,wrong,page);
        assertThatThrownBy(()->bindings().resolve(f.run,f.node,crop,f.input)).isInstanceOf(IllegalArgumentException.class);
        var parameters=Map.<String,Object>of("rectangle",Map.of("x",0,"y",0,"width",1,"height",1),"regionCode","body");
        var full=fixture(21L,crop,parameters,page);
        properties.setMaxPixelsPerPage(100);
        assertThatThrownBy(()->bindings().resolve(full.run,full.node,crop,full.input)).isInstanceOf(IllegalArgumentException.class);
        properties.setMaxPixelsPerPage(10000);
        var nested=new FileParseArtifact(page.artifactId(),page.tenantId(),page.sourceAppId(),page.requestId(),page.inputItemId(),page.stageReceiptId(),page.artifactRole(),
                page.fileCode(),page.contentType(),page.sizeBytes(),page.checksumSha256(),page.pageIndex(),page.pageLabel(),page.width(),page.height(),page.groupable(),page.restricted(),
                Map.of("geometry",Map.of()),page.producedByType(),page.producedById(),page.producedByRef(),page.createdAt());
        var recrop=fixture(21L,crop,parameters,nested);
        assertThatThrownBy(()->bindings().resolve(recrop.run,recrop.node,crop,recrop.input)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void zipMemberTypesAreTheIntersectionOfPlatformAcceptedProfileAndNodePolicy() {
        for(Long app:List.of(21L,22L)) {
            var zip=new io.saasforge.fileparsing.adapter.toolflow.preprocess.ZipMemberTool();
            var archive=new FileParseArtifact(61L,7L,app,10L,31L,40L,FileParseArtifactRole.INPUT,"archive","application/zip",100,HASH,null,null,null,null,true,false,Map.of(),"SYSTEM",null,"job:900",Instant.EPOCH);
            var parameters=Map.<String,Object>of("allowedContentTypes",List.of("application/pdf","text/plain"));
            new FileParseFlowPortSchema(zip.descriptor().parameterSchema()).validateValue(JsonContractSupport.strictMapper().valueToTree(parameters));
            var f=fixture(app,zip,parameters,archive);
            when(f.profile.stageConfig()).thenReturn(List.of(stage(Map.of("allowedArchiveMemberContentTypes",List.of("text/plain")))));
            properties.getPreprocess().setAllowedArchiveMemberContentTypes(Set.of("image/png","text/plain"));
            var input=new FileParseToolInput(Map.of("source",f.input.values().get("source"),"memberOrder",1),parameters,List.of());
            var binding=bindings().resolve(f.run,f.node,zip,input);
            assertThat(binding.operationParameters()).containsEntry("allowedContentTypes",List.of("text/plain")).containsEntry("memberOrder",1).containsEntry("maxDepth",0);
        }
    }
    @Test void exactOwnedMetadataSuppliesTheRealSourceAndOnlyTightensAcceptedProfileBudgets() {
        for(Long app:List.of(21L,22L)) {
            var f=fixture(app);var binding=bindings().resolve(f.run,f.node,tool,f.input);
            assertThat(binding.source()).isEqualTo(f.source);assertThat(binding.budget().maximumOwnerBytes()).isEqualTo(4096);
            assertThat(binding.budget().maximumOutputPixels()).isEqualTo(10000);assertThat(binding.operationParameters()).containsEntry("maxPages",2);
        }
    }
    @Test void sourceChecksumOrFrozenTargetDriftCannotAcquireAProductionInvocation() {
        var f=fixture(21L);var changed=new FileParseToolInput(Map.of("source",Map.of("artifactId","61","checksumSha256","b".repeat(64))),Map.of(),List.of());
        assertThatThrownBy(()->bindings().resolve(f.run,f.node,tool,changed)).isInstanceOf(IllegalArgumentException.class);
        when(targets.qualify(any(),any())).thenReturn(Map.of());
        assertThatThrownBy(()->bindings().resolve(f.run,f.node,tool,f.input)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void frozenMandatoryContractLimitsApplyBeforeNativeWorkRatherThanOnlyAtStageFinish() {
        var f=fixture(21L);when(f.profile.stageConfig()).thenReturn(List.of(stage(Map.of("maximumBytes",1024,"maximumPages",1))));
        var binding=bindings().resolve(f.run,f.node,tool,f.input);
        assertThat(binding.budget().maximumOwnerBytes()).isEqualTo(1024);
        assertThat(binding.operationParameters()).containsEntry("maxPages",1);
    }
}
