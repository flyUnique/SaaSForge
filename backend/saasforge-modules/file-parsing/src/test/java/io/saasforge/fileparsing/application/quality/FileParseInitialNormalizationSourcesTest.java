package io.saasforge.fileparsing.application.quality;

import io.saasforge.fileparsing.application.pipeline.FileParseStageOutputService;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.transform.FileParseProjectionInput;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseInitialNormalizationSourcesTest {
    static final class Fixture {
        final JsonMapper json=new JsonMapper();final Long app;final FileParseExecutionScope scope;
        final FileParseStageReceiptRepository receipts=mock(FileParseStageReceiptRepository.class);
        final FileParseFlowProofVerifier proofs=mock(FileParseFlowProofVerifier.class);
        final FileParseRequestSnapshot request=mock(FileParseRequestSnapshot.class);final FileParseProfileVersion profile=mock(FileParseProfileVersion.class);
        final StageDefinition extract=new StageDefinition(FileParseStageCode.EXTRACT,"document.routed-extract","1","local-only-v1",1,false,Map.of());
        final StageDefinition normalize=new StageDefinition(FileParseStageCode.NORMALIZE,"custom.normalize","1","local-only-v1",1,false,Map.of());
        final FileParseUnitSnapshot root;final FileParseStageReceiptSnapshot before;FileParseStageReceiptSnapshot normalized;
        Fixture(Long app) {
            this.app=app;scope=new FileParseExecutionScope(7L,app,10L);
            when(request.tenantId()).thenReturn(7L);when(request.sourceAppId()).thenReturn(app);when(request.requestId()).thenReturn(10L);
            when(request.profileVersionId()).thenReturn(31L);when(request.versionNo()).thenReturn(3L);when(request.asyncJobId()).thenReturn(101L);
            when(profile.appId()).thenReturn(app);when(profile.profileVersionId()).thenReturn(31L);when(profile.businessHandlerCode()).thenReturn("handler");when(profile.stageConfig()).thenReturn(List.of(extract,normalize));
            var raw=json.valueToTree(Map.of("extractedCandidate",Map.of("value","1.25")));
            var plan=new FileParseUnitPlan("p1",41L,List.of(61L),31L,"handler","flow.extract","1",Map.of(),"a".repeat(64),null,FileParseUnitKind.ROOT,null);
            root=new FileParseUnitSnapshot(71L,scope,plan,FileParseUnitSnapshot.State.SUCCEEDED,1,1,null,raw,CanonicalJson.sha256Hex(raw),List.of(),null,false);
            before=receipt(extract,1,1,"a".repeat(64),"1.25",FileParseStageReceiptStatus.SUCCEEDED);
            normalized=receipt(normalize,2,1,before.outputDigest(),"2.50",FileParseStageReceiptStatus.SUCCEEDED);bind(List.of(before,normalized));
        }
        void bind(List<FileParseStageReceiptSnapshot> rows) {when(receipts.findByRequestId(7L,app,10L)).thenReturn(rows);}
        FileParseStageReceiptSnapshot receipt(StageDefinition stage,int order,int attempt,String input,String value,FileParseStageReceiptStatus status) {
            return receipt(stage,order,attempt,input,value,status,Map.of());
        }
        FileParseStageReceiptSnapshot receipt(StageDefinition stage,int order,int attempt,String input,String value,FileParseStageReceiptStatus status,Map<String,Object> extra) {
            var body=new java.util.LinkedHashMap<String,Object>(Map.of("extractedUnitCandidates",List.of(Map.of("unitCode","p1","groupId","41","candidate",Map.of("value",value)))));body.putAll(extra);
            long id=1000L+order*10+attempt;
            var saved=new FileParseStageOutputService(receipts,new FileParsePayloadJsonCodec(json),json).snapshot(7L,app,10L,id,31L,stage.stageCode(),2,attempt,body);
            return new FileParseStageReceiptSnapshot(id,7L,app,10L,101L,stage.stageCode(),order,stage.processorCode(),stage.processorVersion(),attempt,1,"actual-stage-"+order,
                    FileParseExecutionTarget.IN_PROCESS,null,status,input,CanonicalJson.sha256Hex(json.valueToTree(body)),Map.of(),Map.of(),Map.of(),null,false,null,Instant.EPOCH,Instant.EPOCH,Instant.EPOCH,
                    1,2,saved.payload(),saved.payloadDigest(),saved.schemaVersion(),saved.safeContext(),null);
        }
        FileParseQualityFlowProjection.Input input(String beforeValue) {
            return new FileParseQualityFlowProjection.Input(41L,normalize,List.of(new FileParseProjectionInput.Candidate("p1",List.of("artifact:61"),json.valueToTree(Map.of("value",beforeValue)))),
                    Map.of("p1",root),List.of(),List.of(),List.of(),List.of());
        }
        FileParseInitialNormalizationSources source() {
            var session=new FileParseInitialFlowProjectionReader(receipts,proofs,json).session(scope,request,profile);
            return new FileParseInitialNormalizationSources(scope,request,profile,session,input->{throw new AssertionError("ordinary receipt source must not create a Flow frame");},json);
        }
    }
    @Test void bothAppsReadActualReceiptValuesAndTheIncomingDigestChainWithoutReplayingAnyStage() {
        for(Long app:List.of(21L,22L)) {
            var f=new Fixture(app);var values=f.source().verify(f.input("1.25"),"extractedUnitCandidates");
            assertThat(values).singleElement().satisfies(value->{assertThat(value.rootCode()).isEqualTo("p1");assertThat(value.sourceRefs()).containsExactly("artifact:61");assertThat(value.value().path("value").asString()).isEqualTo("2.50");});
            assertThat(f.root.result().at("/extractedCandidate/value").asString()).isEqualTo("1.25");verifyNoInteractions(f.proofs);
        }
    }
    @Test void initialServiceThreadsActualNormalizeReceiptValuesIntoTheFollowingPureStages() {
        var f=new Fixture(21L);var transforms=io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.builtins(f.json);
        var map=transforms.freeze(new StageDefinition(FileParseStageCode.MAP,"builtin.map","1","local-only-v1",1,false,
                Map.of("rules",Map.of("version","1","fields",List.of(Map.of("source","/value","target","/amount","type","decimal","factor","100"))))));
        var aggregate=transforms.freeze(new StageDefinition(FileParseStageCode.AGGREGATE,"builtin.aggregate","1","local-only-v1",1,false,
                Map.of("rules",Map.of("version","1","arrayPolicy","APPEND","collectAt","/items"))));
        when(f.profile.stageConfig()).thenReturn(List.of(f.extract,f.normalize,map,aggregate));
        var units=mock(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class);when(units.findByUnitCode(f.scope,"p1")).thenReturn(java.util.Optional.of(f.root));
        var replay=mock(io.saasforge.fileparsing.application.toolflow.proof.FileParseProjectionFlowReplayer.class);
        var artifacts=mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class);var jobs=mock(io.saasforge.asynctask.port.AsyncJobRepository.class);
        var admission=mock(io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission.class);
        var service=new FileParseQualityFlowProjectionService(f.json,transforms,admission,replay,f.proofs,artifacts,units,f.receipts,jobs);
        var result=service.verifyInitial(f.scope,f.request,f.profile,Map.of(41L,f.profile),Map.of("p1",f.root));
        assertThat(result.candidates().get(41L).at("/items/0/amount").decimalValue()).isEqualByComparingTo("250");
        assertThat(result.executions()).hasSize(2);verifyNoInteractions(replay,artifacts,jobs,admission,f.proofs);
    }
    @Test void flowNormalizationRequiresItsExactCompiledProgramAndActualGroupProofOutputInBothApps() {
        try(var installed=new io.saasforge.fileparsing.support.FileParsePureFlowFixtures()) {
            for(Long app:List.of(21L,22L)) {
                var f=new Fixture(app);var stage=installed.stage(FileParseStageCode.NORMALIZE,Map.of(),app,"profile");when(f.profile.stageConfig()).thenReturn(List.of(f.extract,stage));
                var original=f.input("1.25");var input=new FileParseQualityFlowProjection.Input(41L,stage,original.candidates(),original.selected(),List.of(),List.of(),List.of(),List.of());
                var artifacts=mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class);
                var artifact=new io.saasforge.fileparsing.core.workspace.FileParseArtifact(61L,7L,app,10L,null,null,io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.INPUT,"source","image/png",20,"a".repeat(64),0,null,10,20,false,true,Map.of(),"SYSTEM",null,"actual-source",Instant.EPOCH);
                when(artifacts.findById(7L,app,10L,61L)).thenReturn(java.util.Optional.of(artifact));
                var frames=new io.saasforge.fileparsing.application.toolflow.stage.FileParseProjectionFrames(f.json,artifacts);var before=frames.build(f.scope,input);
                var output=installed.tools.require("candidate.normalize","1").execute(new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(Map.of("projection",before),Map.of(),List.of()),new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Pure());
                var owner=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.StageOwner(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L,app),10L,FileParseStageCode.NORMALIZE,41L);
                var proof=new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof(1,owner,801L,stage.frozenFlow().plan().digest(),CanonicalJson.sha256Hex(f.json.createObjectNode().set("projection",before)),CanonicalJson.sha256Hex(output.value()),List.of(),List.of(),List.of());
                when(f.proofs.verify(owner,proof)).thenReturn(new io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult(proof,stage.frozenFlow().plan(),output,f.json.createObjectNode().set("projection",before)));
                var extra=Map.<String,Object>of(io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads.FLOW_PROOFS,List.of(Map.of("groupId","41","proof",proof)));
                var norm=f.receipt(stage,2,1,f.before.outputDigest(),"1.25",FileParseStageReceiptStatus.SUCCEEDED,extra);f.bind(List.of(f.before,norm));
                var reader=new FileParseInitialFlowProjectionReader(f.receipts,f.proofs,f.json);
                var source=new FileParseInitialNormalizationSources(f.scope,f.request,f.profile,reader.session(f.scope,f.request,f.profile),value->frames.build(f.scope,value),f.json);
                assertThat(source.verify(input,"extractedUnitCandidates")).singleElement().satisfies(value->assertThat(value.value().path("value").asString()).isEqualTo("1.25"));
                var inconsistent=f.receipt(stage,2,1,f.before.outputDigest(),"2.50",FileParseStageReceiptStatus.SUCCEEDED,extra);f.bind(List.of(f.before,inconsistent));
                var invalid=new FileParseInitialNormalizationSources(f.scope,f.request,f.profile,reader.session(f.scope,f.request,f.profile),value->frames.build(f.scope,value),f.json);
                assertThatThrownBy(()->invalid.verify(input,"extractedUnitCandidates")).isInstanceOf(IllegalArgumentException.class);
            }
        }
    }
    @Test void missingPureFactsAreValidOnlyWhenNoPureStagePrecedesNormalization() {
        var f=new Fixture(21L);
        assertThat(f.source().verify(f.input("1.25"),"extractedUnitCandidates")).hasSize(1);
        var original=f.input("1.25");
        var withFacts=new FileParseQualityFlowProjection.Input(41L,f.normalize,original.candidates(),original.selected(),
                List.of(),List.of(),List.of(),List.of(f.json.createObjectNode().put("stage","CLEAN")));
        assertThatThrownBy(()->f.source().verify(withFacts,"extractedUnitCandidates")).isInstanceOf(IllegalArgumentException.class);
        var malformed=f.receipt(f.normalize,2,1,f.before.outputDigest(),"2.50",FileParseStageReceiptStatus.SUCCEEDED,
                Map.of("_fileParseTransformExecutions",Map.of("invalid",true)));
        f.bind(List.of(f.before,malformed));
        assertThatThrownBy(()->f.source().verify(original,"extractedUnitCandidates")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void wrongInputLinkOrChangedIncomingValuesCannotBorrowASuccessfulReceipt() {
        var f=new Fixture(21L);
        assertThatThrownBy(()->f.source().verify(f.input("9.99"),"extractedUnitCandidates")).isInstanceOf(IllegalArgumentException.class);
        f.normalized=f.receipt(f.normalize,2,1,"b".repeat(64),"2.50",FileParseStageReceiptStatus.SUCCEEDED);f.bind(List.of(f.before,f.normalized));
        assertThatThrownBy(()->f.source().verify(f.input("1.25"),"extractedUnitCandidates")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void anotherPolicyOrArtifactAttributionCannotBorrowTheSameReceiptValues() {
        var f=new Fixture(21L);var original=f.input("1.25");
        var other=new StageDefinition(FileParseStageCode.NORMALIZE,"other.normalize","1","local-only-v1",1,false,Map.of());
        var policy=new FileParseQualityFlowProjection.Input(41L,other,original.candidates(),original.selected(),List.of(),List.of(),List.of(),List.of());
        assertThatThrownBy(()->f.source().verify(policy,"extractedUnitCandidates")).isInstanceOf(IllegalArgumentException.class);
        var refs=new FileParseQualityFlowProjection.Input(41L,f.normalize,List.of(new FileParseProjectionInput.Candidate("p1",List.of("artifact:999"),original.candidates().getFirst().value())),original.selected(),List.of(),List.of(),List.of(),List.of());
        assertThatThrownBy(()->f.source().verify(refs,"extractedUnitCandidates")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void aNewerFailureOrForeignAppReceiptNeverFallsBackToOlderSuccess() {
        var f=new Fixture(21L);var later=f.receipt(f.normalize,2,2,f.before.outputDigest(),"2.50",FileParseStageReceiptStatus.FAILED);f.bind(List.of(f.before,f.normalized,later));
        assertThatThrownBy(()->f.source().verify(f.input("1.25"),"extractedUnitCandidates")).isInstanceOf(IllegalArgumentException.class);
        var foreign=new Fixture(22L);f.bind(List.of(foreign.before,foreign.normalized));
        assertThatThrownBy(()->f.source().verify(f.input("1.25"),"extractedUnitCandidates")).isInstanceOf(IllegalArgumentException.class);
    }
}
