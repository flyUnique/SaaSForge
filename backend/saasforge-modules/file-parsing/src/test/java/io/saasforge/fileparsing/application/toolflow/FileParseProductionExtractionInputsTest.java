package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionExtractionInputs;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowAdmission;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Metadata-only input construction: no File, provider or effect port is available. */
class FileParseProductionExtractionInputsTest {
    private final FileParseStageReceiptRepository receipts=mock(FileParseStageReceiptRepository.class);
    private final FileParseFlowStageSchemas schemas=new FileParseFlowStageSchemas();
    private final FileParseProductionExtractionInputs inputs=new FileParseProductionExtractionInputs(receipts,schemas,JsonContractSupport.strictMapper());
    private record Fixture(FileParseProductionUnitFlowAdmission.Selection selection) { }
    private Fixture fixture(Long app,boolean legacyText) {
        var scope=new FileParseExecutionScope(7L,app,10L);var sourceIds=legacyText?List.of(21L):List.of(22L,21L);
        var plan=new FileParseUnitPlan("root",77L,sourceIds,600L,"handler","flow.extract","1",Map.of(),"a".repeat(64),null,FileParseUnitKind.ROOT,null);
        var unit=new FileParseUnitSnapshot(800L,scope,plan,FileParseUnitSnapshot.State.RUNNING,7,1,Instant.parse("2026-11-01T00:10:00Z"),null,null,List.of(),null,false);
        var owner=new FileParseFlowOwner.UnitOwner(new FileParseFlowScope(7L,app),10L,800L,800L,FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,null,FileParseStageCode.EXTRACT);
        var first=artifact(app,21L,legacyText?FileParseArtifactRole.NATIVE_TEXT:FileParseArtifactRole.PREPROCESS_PAGE,legacyText?"application/json":"image/png",0,legacyText?Map.of("nativeContentType","application/json"):binding(1L));
        var second=artifact(app,22L,FileParseArtifactRole.PREPROCESS_PAGE,"image/png",0,binding(2L));
        var text31=artifact(app,31L,FileParseArtifactRole.NATIVE_TEXT,"text/plain",0,withLength(binding(1L),31));
        var text32=artifact(app,32L,FileParseArtifactRole.NATIVE_TEXT,"text/plain",0,withLength(binding(2L),32));
        var discarded=artifact(app,33L,FileParseArtifactRole.NATIVE_TEXT,"text/plain",0,withLength(binding(2L),999));
        var workspace=mock(FileParseStageWorkspaceView.class);var request=mock(FileParseRequestSnapshot.class);when(request.tenantId()).thenReturn(7L);when(request.sourceAppId()).thenReturn(app);when(request.requestId()).thenReturn(10L);when(workspace.request()).thenReturn(request);
        when(workspace.artifacts()).thenReturn(legacyText?List.of(first):List.of(first,second));
        when(workspace.sourceEvidenceArtifacts()).thenReturn(legacyText?List.of(first):List.of(first,second,text31,text32,discarded,
                artifact(app,1L,FileParseArtifactRole.INPUT,"application/pdf",null,Map.of()),artifact(app,2L,FileParseArtifactRole.INPUT,"application/pdf",null,Map.of())));
        var group=mock(FileParseGroup.class);when(group.groupId()).thenReturn(77L);when(group.tenantId()).thenReturn(7L);when(group.sourceAppId()).thenReturn(app);when(group.requestId()).thenReturn(10L);when(group.state()).thenReturn(FileParseGroupState.CONFIRMED);when(workspace.groups()).thenReturn(List.of(group));
        var receipt=mock(FileParseStageReceiptSnapshot.class);when(receipt.receiptId()).thenReturn(40L);when(receipt.tenantId()).thenReturn(7L);when(receipt.sourceAppId()).thenReturn(app);when(receipt.requestId()).thenReturn(10L);when(receipt.stageCode()).thenReturn(FileParseStageCode.PREPROCESS);when(receipt.status()).thenReturn(FileParseStageReceiptStatus.SUCCEEDED);when(receipt.stageAttempt()).thenReturn(1);
        when(receipt.outputArtifactRefs()).thenReturn(Map.of("createdArtifactIds",legacyText?List.of("21"):List.of("21","22","31","32")));when(receipts.findByRequestId(7L,app,10L)).thenReturn(List.of(receipt));
        var target=mock(FileParseProfileVersion.class);when(target.appId()).thenReturn(app);when(target.profileVersionId()).thenReturn(600L);
        var flow=mock(FileParseFlowPlan.class);when(flow.inputSchema()).thenReturn(schemas.require(FileParseStageCode.EXTRACT).input());
        var context=new FileParseProcessorContext(7L,app,10L,FileParseStageCode.EXTRACT,Map.of(),Map.of(),workspace,null,41L);
        return new Fixture(new FileParseProductionUnitFlowAdmission.Selection(context,owner,unit,unit,target,target,flow));
    }
    @Test void exactFrozenSourceOrderAndPhysicalPageNumbersSurviveTwoFilesWhoseFirstPageIsZero() {
        for(Long app:List.of(21L,22L)) {
            var value=inputs.prepare(fixture(app,false).selection);var pages=value.path("pages");
            assertThat(pages.get(0).path("source").path("artifactId").asString()).isEqualTo("22");
            assertThat(pages.get(1).path("source").path("artifactId").asString()).isEqualTo("21");
            assertThat(pages.get(0).path("pageIndex").intValue()).isZero();assertThat(pages.get(1).path("pageIndex").intValue()).isZero();
            assertThat(pages.get(0).path("nativeText").path("artifactId").asString()).isEqualTo("32");
            assertThat(io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowCollectionProofs.originalSourceAnchor(pages.get(0))).isEqualTo(pages.get(0).path("source"));
            assertThat(pages.get(0).path("nativeTextLength").intValue()).isEqualTo(32);
            assertThat(pages.get(0).path("target").path("rootCode").asString()).isEqualTo("root");
        }
    }
    @Test void anExistingLegacyTextWithoutAnOriginalMetricDoesNotClaimAnObservedZero() {
        var page=inputs.prepare(fixture(21L,true).selection).path("pages").get(0);
        assertThat(page.has("nativeText")).isTrue();assertThat(page.has("nativeTextLength")).isFalse();
    }
    @Test void wholeDocumentTextCannotPretendToBeAPhysicalPageWithoutAnOriginalSinglePageFact() {
        var fixture=fixture(21L,true);var workspace=fixture.selection.context().requireWorkspace();
        var metadata=new java.util.LinkedHashMap<>(withLength(binding(1L),27));metadata.put("sourceDocumentPageCount",2);
        var parent=artifact(21L,1L,FileParseArtifactRole.INPUT,"application/pdf",null,Map.of());
        var whole=artifact(21L,21L,FileParseArtifactRole.NATIVE_TEXT,"text/plain",null,metadata);
        when(workspace.artifacts()).thenReturn(List.of(whole));when(workspace.sourceEvidenceArtifacts()).thenReturn(List.of(whole,parent));
        assertThatThrownBy(()->inputs.prepare(fixture.selection)).hasMessage("FLOW_EXTRACTION_PHYSICAL_PAGE_REQUIRED");
        metadata.put("sourceDocumentPageCount",1);var single=artifact(21L,21L,FileParseArtifactRole.NATIVE_TEXT,"text/plain",null,metadata);
        when(workspace.artifacts()).thenReturn(List.of(single));when(workspace.sourceEvidenceArtifacts()).thenReturn(List.of(single,parent));
        assertThat(inputs.prepare(fixture.selection).path("pages").get(0).path("pageIndex").intValue()).isZero();
    }
    private static String hash(Long id) {return String.format(java.util.Locale.ROOT,"%064x",id);}
    private static Map<String,Object> binding(Long id) {return Map.of("preprocessBinding",Map.of("sourceArtifactId",id.toString(),"inputDigest",hash(id)));}
    private static Map<String,Object> withLength(Map<String,Object> values,int length) {var result=new java.util.LinkedHashMap<>(values);result.put("textLength",length);return Map.copyOf(result);}
    private static FileParseArtifact artifact(Long app,Long id,FileParseArtifactRole role,String contentType,Integer page,Map<String,Object> summary) {
        return new FileParseArtifact(id,7L,app,10L,100L+id,40L,role,"file-"+id,contentType,100,hash(id),page,null,role==FileParseArtifactRole.PREPROCESS_PAGE?100:null,
                role==FileParseArtifactRole.PREPROCESS_PAGE?100:null,true,false,summary,"SYSTEM",null,"test-source",Instant.EPOCH);
    }
}
