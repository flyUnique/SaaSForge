package io.saasforge.fileparsing.application.quality;

import io.saasforge.fileparsing.application.toolflow.query.FileParseProjectionFlowQueryService;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPageQuery;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseRepairSource;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.toolflow.proof.ProjectionFlowProof;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadAccess;
import io.saasforge.fileparsing.support.FileParsePureFlowFixtures;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Actual scoped receipt codec/frozen program and native unit records; the retained proof port is controlled. */
class FileParseProjectionFlowQueryServiceTest {
    static SecurityContext context(Long app) {
        return new SecurityContext(new TenantContext(7L,"tenant","PLATFORM","Tenant",1L),new AppContext(app,"app-"+app,"App",0L),Set.of(7L),
                new SecurityActor(PrincipalType.SYS_USER,501L,"Test","INTERNAL"),Set.of(),Set.of(),List.of(),null,Set.of(),Set.of(),"projection-query",AuthenticationMethod.BEARER,901L);
    }
    static final class Fixture {
        final FileParseInitialNormalizationSourcesTest.Fixture nativeRows;
        final FileParseRequestRepository requests=mock(FileParseRequestRepository.class);
        final FileParseProfileRepository profiles=mock(FileParseProfileRepository.class);
        final FileParseExecutionUnitRepository units=mock(FileParseExecutionUnitRepository.class);
        final FileParseFlowReadAccess access=mock(FileParseFlowReadAccess.class);
        final io.saasforge.fileparsing.port.FileParseArtifactRepository artifacts=mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class);
        final FileParseProjectionFlowQueryService service;
        final FileParseStageReceiptSnapshot receipt;
        final ProjectionFlowProof proof;
        final StageDefinition match;
        final FileParseProjectionFlowQueryService.Owner owner;
        Fixture(Long app,FileParsePureFlowFixtures installed) {
            nativeRows=new FileParseInitialNormalizationSourcesTest.Fixture(app);var f=nativeRows;
            when(artifacts.findByIds(any(),any(),any(),any())).thenAnswer(call->{
                assertThat(call.getArgument(0,Long.class)).isEqualTo(7L);assertThat(call.getArgument(1,Long.class)).isEqualTo(app);assertThat(call.getArgument(2,Long.class)).isEqualTo(10L);
                List<Long> ids=call.getArgument(3);return ids.stream().filter(id->id.equals(61L)||id.equals(62L)).map(id->new io.saasforge.fileparsing.core.workspace.FileParseArtifact(id,7L,app,10L,null,null,
                        io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.INPUT,"source-"+id,"image/png",20,"a".repeat(64),0,null,10,10,true,false,Map.of(),"SYSTEM",null,"actual-source",java.time.Instant.EPOCH)).toList();
            });
            var stage=installed.stage(FileParseStageCode.CLEAN,Map.of(),app,"profile");
            match=new StageDefinition(FileParseStageCode.BUSINESS_MATCH,"business-handler.match","1","native",1,false,Map.of());
            when(f.profile.stageConfig()).thenReturn(List.of(f.extract,stage,match));when(f.profile.status()).thenReturn(io.saasforge.fileparsing.core.profile.FileParseProfileVersion.Status.PUBLISHED);
            when(requests.findSnapshotById(7L,app,10L)).thenReturn(Optional.of(f.request));when(profiles.findVersionById(app,31L)).thenReturn(Optional.of(f.profile));
            var raw=f.json.valueToTree(Map.of("extractedCandidate",Map.of("value","2.50")));
            var root=f.root;
            var repair=new FileParseUnitSnapshot(72L,f.scope,new FileParseUnitPlan("p1:repair:second",41L,List.of(61L),31L,"handler","document.ocr-extract","1",Map.of(),"a".repeat(64),"p1",FileParseUnitKind.REPAIR,
                    new FileParseRepairSource(root.generation(),root.attempt(),root.resultDigest())),FileParseUnitSnapshot.State.SUCCEEDED,1,1,null,raw,CanonicalJson.sha256Hex(raw),List.of(),null,false,1,null);
            when(units.findById(f.scope,71L)).thenReturn(Optional.of(root));when(units.findById(f.scope,72L)).thenReturn(Optional.of(repair));
            var frame=Map.of("source",Map.of("groupId","41","rootCodes",List.of("p1"),"artifacts",List.of(Map.of("artifactId","61","checksumSha256","a".repeat(64)))),
                    "candidates",List.of(Map.of("rootCode","p1","sourceRefs",List.of("artifact:61"),"value",Map.of("secret","SENSITIVE"))),"retainedProblems",List.of(),"transformations",List.of(),"executions",List.of());
            var value=f.json.valueToTree(Map.of("projection",frame));var out=CanonicalJson.sha256Hex(value);
            var facts=f.json.valueToTree(Map.of("purpose","PURE_REPLAY","tools",stage.frozenFlow().plan().tools(),"evaluations",Map.of(),"decisions",List.of(),"invocations",List.of()));
            proof=new ProjectionFlowProof(1,1031L,"second",List.of(new ProjectionFlowProof.Selection(71L,72L,1,1,repair.resultDigest())),
                    List.of(new ProjectionFlowProof.Stage(FileParseStageCode.CLEAN,stage.frozenFlow().plan().digest(),"a".repeat(64),out,facts)),value,out);
            var envelope=Map.of("version",1,"purpose","PURE_REPLAY","groupId","41","stage","CLEAN","proof",proof);
            receipt=f.receipt(match,3,1,f.before.outputDigest(),"2.50",FileParseStageReceiptStatus.SUCCEEDED,Map.of(FileParseQualityFlowProjectionService.PROOFS,List.of(envelope)));
            when(f.receipts.findById(7L,app,1031L)).thenReturn(Optional.of(receipt));
            owner=new FileParseProjectionFlowQueryService.Owner(10L,1031L,41L,FileParseStageCode.CLEAN);
            service=new FileParseProjectionFlowQueryService(requests,f.receipts,profiles,units,artifacts,io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.builtins(f.json),access,f.json);
        }
    }
    @Test void bothAppsExposeActualReceiptOwnedMetadataAndFrozenStructureWithoutInventingAFlowOrAttempt() {
        try(var installed=new FileParsePureFlowFixtures()) {
            for(Long app:List.of(21L,22L)) {
                var f=new Fixture(app,installed);var page=f.service.production(context(app),10L,1031L,new FlowPageQuery(1,20));
                assertThat(page.items()).singleElement().satisfies(row->{assertThat(row.purpose()).isEqualTo("PURE_REPLAY");assertThat(row.owner()).isEqualTo(f.owner);assertThat(row.selectedCount()).isEqualTo(1);});
                var safe=f.nativeRows.json.writeValueAsString(page);
                assertThat(safe).doesNotContain("SENSITIVE","flowRunId","attemptId","evaluationFacts");
                assertThat(f.service.structure(context(app),f.owner).nodes()).isNotEmpty();
                assertThat(f.service.readOutput(context(app),f.owner).value().toString()).contains("SENSITIVE");
                verifyNoInteractions(f.nativeRows.proofs);
            }
        }
    }
    private static void retainFacts(Fixture f,tools.jackson.databind.JsonNode facts) {
        var before=f.proof;var stage=before.stages().getFirst();
        var proof=new ProjectionFlowProof(1,before.owningReceiptId(),before.qualityRoundCode(),before.selectedUnits(),
                List.of(new ProjectionFlowProof.Stage(stage.stage(),stage.planDigest(),stage.inputDigest(),stage.outputDigest(),facts)),before.value(),before.finalDigest());
        var receipt=f.nativeRows.receipt(f.match,3,1,f.nativeRows.before.outputDigest(),"2.50",FileParseStageReceiptStatus.SUCCEEDED,
                Map.of(FileParseQualityFlowProjectionService.PROOFS,List.of(Map.of("version",1,"purpose","PURE_REPLAY","groupId","41","stage","CLEAN","proof",proof))));
        when(f.nativeRows.receipts.findById(7L,21L,1031L)).thenReturn(Optional.of(receipt));
    }
    @Test void retainedEvidencePagesExposeOnlyActualOrdinalAndDigestUntilSeparatelyAuthorized() {
        try(var installed=new FileParsePureFlowFixtures()) {
            var f=new Fixture(21L,installed);var facts=(tools.jackson.databind.node.ObjectNode)f.proof.stages().getFirst().evaluationFacts();
            var secret=f.nativeRows.json.valueToTree(Map.of("key","a".repeat(64),"value",Map.of("sensitive","EVIDENCE SECRET")));
            facts.putArray("invocations").add(secret).add(secret);
            retainFacts(f,facts);
            var page=f.service.evidence(context(21L),f.owner,FileParseProjectionFlowQueryService.EvidenceKind.INVOCATION,new FlowPageQuery(2,1));
            assertThat(page.total()).isEqualTo(2);assertThat(page.items()).singleElement().satisfies(row->{assertThat(row.index()).isEqualTo(1);assertThat(row.key()).isEqualTo("a".repeat(64));assertThat(row.readable()).isTrue();});
            assertThat(f.nativeRows.json.writeValueAsString(page)).doesNotContain("EVIDENCE SECRET","attemptId","flowRunId");
            assertThat(f.service.readEvidence(context(21L),f.owner,FileParseProjectionFlowQueryService.EvidenceKind.INVOCATION,1).value()).isEqualTo(secret);
            doThrow(new SecurityException("revoked")).when(f.access).projection(any(),any(),any(),any(),org.mockito.ArgumentMatchers.eq(true));
            assertThatThrownBy(()->f.service.readEvidence(context(21L),f.owner,FileParseProjectionFlowQueryService.EvidenceKind.INVOCATION,1)).hasMessage("FILE_PARSE_PROJECTION_FORBIDDEN");
            verifyNoInteractions(f.nativeRows.proofs);
        }
    }
    @Test void evaluationKeysAreStableAndLargeRetainedDecisionsRemainBoundedMetadata() {
        try(var installed=new FileParsePureFlowFixtures()) {
            var f=new Fixture(21L,installed);var facts=(tools.jackson.databind.node.ObjectNode)f.proof.stages().getFirst().evaluationFacts();
            facts.putObject("evaluations").putObject("b".repeat(64)).put("result",true);
            ((tools.jackson.databind.node.ObjectNode)facts.path("evaluations")).putObject("a".repeat(64)).put("result",false);
            facts.putArray("decisions").addObject().put("key","c".repeat(64)).put("value","x".repeat(262145));retainFacts(f,facts);
            assertThat(f.service.evidence(context(21L),f.owner,FileParseProjectionFlowQueryService.EvidenceKind.EVALUATION,new FlowPageQuery(1,20)).items()).extracting(row->row.key()).containsExactly("a".repeat(64),"b".repeat(64));
            assertThat(f.service.evidence(context(21L),f.owner,FileParseProjectionFlowQueryService.EvidenceKind.DECISION,new FlowPageQuery(1,20)).items()).singleElement().satisfies(row->assertThat(row.readable()).isFalse());
            assertThatThrownBy(()->f.service.readEvidence(context(21L),f.owner,FileParseProjectionFlowQueryService.EvidenceKind.DECISION,0)).hasMessage("FILE_PARSE_PROJECTION_EVIDENCE_TOO_LARGE");
            assertThatThrownBy(()->f.service.readEvidence(context(21L),f.owner,FileParseProjectionFlowQueryService.EvidenceKind.EVALUATION,2)).hasMessage("FILE_PARSE_PROJECTION_NOT_FOUND");
        }
    }
    @Test void aForeignReceiptOrMissingNativeRepairCannotBecomeAReadOnlyProjection() {
        try(var installed=new FileParsePureFlowFixtures()) {
            var f=new Fixture(21L,installed);
            assertThatThrownBy(()->f.service.production(context(22L),10L,1031L,new FlowPageQuery(1,20))).hasMessage("FILE_PARSE_PROJECTION_NOT_FOUND");
            when(f.units.findById(f.nativeRows.scope,72L)).thenReturn(Optional.empty());
            assertThatThrownBy(()->f.service.structure(context(21L),f.owner)).hasMessage("FILE_PARSE_PROJECTION_NOT_FOUND");
        }
    }
    @Test void aPageLoadsOnlyItsActualSelectedGroupSources() {
        try(var installed=new FileParsePureFlowFixtures()) {
            var f=new Fixture(21L,installed);var scope=f.nativeRows.scope;var json=f.nativeRows.json;
            var original=f.nativeRows.root;var rootPlan=new FileParseUnitPlan("p2",42L,List.of(62L),31L,"handler","flow.extract","1",Map.of(),"a".repeat(64),null,FileParseUnitKind.ROOT,null);
            var secondRoot=new FileParseUnitSnapshot(81L,scope,rootPlan,FileParseUnitSnapshot.State.SUCCEEDED,1,1,null,original.result(),original.resultDigest(),List.of(),null,false);
            var repairPlan=new FileParseUnitPlan("p2:repair:second",42L,List.of(62L),31L,"handler","document.ocr-extract","1",Map.of(),"a".repeat(64),"p2",FileParseUnitKind.REPAIR,
                    new FileParseRepairSource(1,1,secondRoot.resultDigest()));
            var raw=json.valueToTree(Map.of("extractedCandidate",Map.of("value","2.50")));
            var secondRepair=new FileParseUnitSnapshot(82L,scope,repairPlan,FileParseUnitSnapshot.State.SUCCEEDED,1,1,null,raw,CanonicalJson.sha256Hex(raw),List.of(),null,false,1,null);
            when(f.units.findById(scope,81L)).thenReturn(Optional.of(secondRoot));when(f.units.findById(scope,82L)).thenReturn(Optional.of(secondRepair));
            var value=f.proof.value();((tools.jackson.databind.node.ObjectNode)value.at("/projection/source")).put("groupId","42");
            ((tools.jackson.databind.node.ObjectNode)value.at("/projection/source")).set("rootCodes",json.valueToTree(List.of("p2")));
            ((tools.jackson.databind.node.ObjectNode)value.at("/projection/source/artifacts/0")).put("artifactId","62");
            ((tools.jackson.databind.node.ObjectNode)value.at("/projection/candidates/0")).put("rootCode","p2").set("sourceRefs",json.valueToTree(List.of("artifact:62")));
            var out=CanonicalJson.sha256Hex(value);var firstStage=f.proof.stages().getFirst();
            var second=new ProjectionFlowProof(1,1031L,"second",List.of(new ProjectionFlowProof.Selection(81L,82L,1,1,secondRepair.resultDigest())),
                    List.of(new ProjectionFlowProof.Stage(firstStage.stage(),firstStage.planDigest(),firstStage.inputDigest(),out,firstStage.evaluationFacts())),value,out);
            var envelopes=List.of(Map.of("version",1,"purpose","PURE_REPLAY","groupId","41","stage","CLEAN","proof",f.proof),
                    Map.of("version",1,"purpose","PURE_REPLAY","groupId","42","stage","CLEAN","proof",second));
            var receipt=f.nativeRows.receipt(f.match,3,1,f.nativeRows.before.outputDigest(),"2.50",FileParseStageReceiptStatus.SUCCEEDED,Map.of(FileParseQualityFlowProjectionService.PROOFS,envelopes));
            when(f.nativeRows.receipts.findById(7L,21L,1031L)).thenReturn(Optional.of(receipt));
            var page=f.service.production(context(21L),10L,1031L,new FlowPageQuery(1,1));assertThat(page.total()).isEqualTo(2);assertThat(page.items()).hasSize(1);
            org.mockito.Mockito.verify(f.units,org.mockito.Mockito.never()).findById(scope,81L);org.mockito.Mockito.verify(f.units,org.mockito.Mockito.never()).findById(scope,82L);
            assertThat(f.service.production(context(21L),10L,1031L,new FlowPageQuery(2,1)).items()).singleElement().satisfies(row->assertThat(row.owner().groupId()).isEqualTo(42L));
            org.mockito.Mockito.verify(f.units,org.mockito.Mockito.times(1)).findById(scope,71L);org.mockito.Mockito.verify(f.units,org.mockito.Mockito.times(1)).findById(scope,81L);
        }
    }
    @Test void frameRootCodesMustBeTheActualSelectedNativeRoots() {rejectChangedSource("roots");}
    @Test void frameArtifactIdsMustBeTheActualSelectedNativeSources() {rejectChangedSource("artifacts");}
    @Test void frameArtifactDigestsMustMatchActualScopedMetadata() {rejectChangedSource("digest");}
    @Test void oversizedVersionReturnsClosedNotFoundInsteadOfAConversionError() {rejectChangedSource("version");}
    private void rejectChangedSource(String mutation) {
        try(var installed=new FileParsePureFlowFixtures()) {
            var f=new Fixture(21L,installed);var value=f.proof.value();var json=f.nativeRows.json;
            if(mutation.equals("roots"))((tools.jackson.databind.node.ObjectNode)value.at("/projection/source")).set("rootCodes",json.valueToTree(List.of("unrelated")));
            if(mutation.equals("artifacts"))((tools.jackson.databind.node.ObjectNode)value.at("/projection/source/artifacts/0")).put("artifactId","999");
            if(mutation.equals("digest"))((tools.jackson.databind.node.ObjectNode)value.at("/projection/source/artifacts/0")).put("checksumSha256","b".repeat(64));
            var out=CanonicalJson.sha256Hex(value);var stage=f.proof.stages().getFirst();
            var changed=new ProjectionFlowProof(1,1031L,f.proof.qualityRoundCode(),f.proof.selectedUnits(),
                    List.of(new ProjectionFlowProof.Stage(stage.stage(),stage.planDigest(),stage.inputDigest(),out,stage.evaluationFacts())),value,out);
            var envelope=Map.of("version",mutation.equals("version")?new java.math.BigInteger("4294967297"):java.math.BigInteger.ONE,
                    "purpose","PURE_REPLAY","groupId","41","stage","CLEAN","proof",changed);
            var receipt=f.nativeRows.receipt(f.match,3,1,f.nativeRows.before.outputDigest(),"2.50",FileParseStageReceiptStatus.SUCCEEDED,Map.of(FileParseQualityFlowProjectionService.PROOFS,List.of(envelope)));
            when(f.nativeRows.receipts.findById(7L,21L,1031L)).thenReturn(Optional.of(receipt));
            assertThatThrownBy(()->f.service.structure(context(21L),f.owner)).hasMessage("FILE_PARSE_PROJECTION_NOT_FOUND");
        }
    }
    @Test void anotherReceiptGroupOrFrozenProgramCannotBorrowTheRetainedProjection() {
        try(var installed=new FileParsePureFlowFixtures()) {
            for(String mutation:List.of("receipt","group","plan")) {
                var f=new Fixture(21L,installed);var proof=f.proof;var stage=proof.stages().getFirst();
                var changed=new ProjectionFlowProof(1,mutation.equals("receipt")?1032L:1031L,proof.qualityRoundCode(),proof.selectedUnits(),
                        List.of(new ProjectionFlowProof.Stage(stage.stage(),mutation.equals("plan")?"b".repeat(64):stage.planDigest(),stage.inputDigest(),stage.outputDigest(),stage.evaluationFacts())),proof.value(),proof.finalDigest());
                var envelope=Map.of("version",1,"purpose","PURE_REPLAY","groupId",mutation.equals("group")?"42":"41","stage","CLEAN","proof",changed);
                var receipt=f.nativeRows.receipt(f.match,3,1,f.nativeRows.before.outputDigest(),"2.50",FileParseStageReceiptStatus.SUCCEEDED,
                        Map.of(FileParseQualityFlowProjectionService.PROOFS,List.of(envelope)));
                when(f.nativeRows.receipts.findById(7L,21L,1031L)).thenReturn(Optional.of(receipt));
                assertThatThrownBy(()->f.service.production(context(21L),10L,1031L,new FlowPageQuery(1,20))).hasMessage("FILE_PARSE_PROJECTION_NOT_FOUND");
            }
        }
    }
    @Test void revokedTargetMetadataAccessStopsTheListAsWellAsProtectedOutput() {
        try(var installed=new FileParsePureFlowFixtures()) {
            var f=new Fixture(21L,installed);
            doThrow(new SecurityException("target revoked")).when(f.access).projection(any(),any(),any(),any(),org.mockito.ArgumentMatchers.eq(false));
            assertThatThrownBy(()->f.service.production(context(21L),10L,1031L,new FlowPageQuery(1,20))).hasMessage("FILE_PARSE_PROJECTION_FORBIDDEN");
        }
    }
    @Test void currentBodyAuthorizationIsIndependentOfTheSafeListAndNoProjectionExecutesDuringARead() {
        try(var installed=new FileParsePureFlowFixtures()) {
            var f=new Fixture(21L,installed);assertThat(f.service.production(context(21L),10L,1031L,new FlowPageQuery(1,20)).items()).hasSize(1);
            doThrow(new SecurityException("revoked")).when(f.access).projection(any(),any(),any(),any(),org.mockito.ArgumentMatchers.eq(true));
            assertThatThrownBy(()->f.service.readOutput(context(21L),f.owner)).hasMessage("FILE_PARSE_PROJECTION_FORBIDDEN");
            verifyNoInteractions(f.nativeRows.proofs);
        }
    }
}
