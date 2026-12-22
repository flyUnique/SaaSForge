package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowAdmission;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.security.ExecutionScope;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Current admission boundaries; independent historical ownership and real SQL supervision are tested separately. */
class FileParseProductionUnitFlowAdmissionTest {
    private static final Instant NOW=Instant.parse("2026-11-01T00:00:00Z");
    private final AsyncJobRepository jobs=mock(AsyncJobRepository.class);
    private final FileParseFlowRunRepository runs=mock(FileParseFlowRunRepository.class);
    private final FileParseFlowPublicationAdmission publication=mock(FileParseFlowPublicationAdmission.class);
    private final FileParseFlowPlanResolver plans=mock(FileParseFlowPlanResolver.class);
    private final FileParseProductionUnitFlowAdmission.Inputs inputs=mock(FileParseProductionUnitFlowAdmission.Inputs.class);
    private record Fixture(FileParseProcessorContext context,FileParseFlowOwner owner,FileParseProductionUnitFlowAdmission admission,FileParseProductionUnitFlowOwnersTest nativeFacts) { }
    private Fixture fixture(Long app,boolean repair,int capturedUnitAttempt) {return fixture(app,repair,capturedUnitAttempt,false);}
    private Fixture fixture(Long app,boolean repair,int capturedUnitAttempt,boolean targetPolicy) {
        var nativeFacts=new FileParseProductionUnitFlowOwnersTest();var f=nativeFacts.fixture(app,repair,targetPolicy);var owner=f.run().owner();
        var request=nativeFacts.requests.findSnapshotById(7L,app,10L).orElseThrow();when(request.versionNo()).thenReturn(7L);when(request.status()).thenReturn(FileParseRequestStatus.PROCESSING);when(request.asyncJobId()).thenReturn(900L);when(request.currentStageCode()).thenReturn(owner.owningStage());
        var active=new FileParseUnitSnapshot(f.unit().unitId(),f.scope(),f.unit().plan(),FileParseUnitSnapshot.State.RUNNING,7,1,NOW.plusSeconds(600),null,null,List.of(),null,false,f.unit().parentAttempt(),null);
        when(nativeFacts.units.findById(f.scope(),active.unitId())).thenReturn(Optional.of(active));
        if(repair)when(nativeFacts.units.findByUnitCode(f.scope(),"root")).thenReturn(Optional.of(f.root()));
        var receipt=nativeFacts.receipts.findById(7L,app,40L).orElseThrow();when(receipt.status()).thenReturn(FileParseStageReceiptStatus.PREPARED);
        var job=mock(AsyncJob.class);when(job.jobId()).thenReturn(900L);when(job.tenantId()).thenReturn(7L);when(job.sourceAppId()).thenReturn(app);when(job.executionScope()).thenReturn(ExecutionScope.APP);when(job.status()).thenReturn(AsyncJobStatus.RUNNING);when(job.attempts()).thenReturn(3);when(job.timeoutAt()).thenReturn(NOW.plusSeconds(600));when(jobs.findById(7L,app,900L)).thenReturn(Optional.of(job));
        var target=nativeFacts.profiles.findVersionById(app,600L).orElseThrow();
        var stage=target.stageConfig().stream().filter(value->value.stageCode()==FileParseStageCode.EXTRACT).findFirst().orElseThrow();
        var plan=mock(FileParseFlowPlan.class);when(plan.stageCode()).thenReturn(FileParseStageCode.EXTRACT);when(plan.digest()).thenReturn("d".repeat(64));when(publication.verifyStage(target,stage)).thenReturn(plan);when(publication.verifyRepair(any(),any())).thenReturn(plan);
        when(inputs.prepare(any())).thenReturn(JsonContractSupport.strictMapper().createObjectNode());
        var context=new FileParseProcessorContext(7L,app,10L,FileParseStageCode.EXTRACT,
                Map.of("asyncJobId","900","stageAttempt",3,"_fileParseUnitId",active.unitId().toString(),"_fileParseUnitAttempt",capturedUnitAttempt,"_fileParseUnitGeneration","7",
                        "_fileParseUnitPlanDigest",CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(active.plan()))),active.plan().parameters(),null,null,40L);
        var admission=new FileParseProductionUnitFlowAdmission(nativeFacts.requests,nativeFacts.units,nativeFacts.profiles,nativeFacts.receipts,jobs,runs,publication,plans,inputs,
                JsonContractSupport.strictMapper(),Clock.fixed(NOW,ZoneOffset.UTC));
        return new Fixture(context,owner,admission,nativeFacts);
    }
    @Test void rootAndRepairCaptureActualSupervisionAndKeepTheirDifferentDefinitionAndReceiptRoles() {
        for(Long app:List.of(21L,22L))for(boolean repair:List.of(false,true)) {
            var f=fixture(app,repair,1);var accepted=f.admission.prepare(f.context);
            assertThat(accepted.owner()).isEqualTo(f.owner);assertThat(accepted.input().definition().profileVersionId()).isEqualTo(repair?500L:600L);
            assertThat(accepted.window().activeReceiptId()).isEqualTo(40L);assertThat(accepted.window().supervisionGeneration()).isEqualTo(7L);assertThat(accepted.window().supervisionAttempt()).isEqualTo(1);
        }
    }
    @Test void aBorrowedUnitAttemptCannotQualifyTargetsOrFreezeInputs() {
        var f=fixture(21L,true,2);
        assertThatThrownBy(()->f.admission.prepare(f.context)).hasMessage("FLOW_UNIT_ADMISSION_STALE");
        verifyNoInteractions(publication,inputs);
    }
    @Test void aFrozenTargetOwnedRepairPolicyUsesTheTargetDefinitionWhileKeepingTheOriginalBusinessMatchReceipt() {
        for(Long app:List.of(21L,22L)) {
            var f=fixture(app,true,1,true);var admitted=f.admission.prepare(f.context);
            assertThat(admitted.owner()).isEqualTo(f.owner);assertThat(admitted.input().definition().profileVersionId()).isEqualTo(600L);
            assertThat(admitted.owner().owningStage()).isEqualTo(FileParseStageCode.BUSINESS_MATCH);assertThat(admitted.window().activeReceiptId()).isEqualTo(40L);
        }
    }
    @Test void storageNumberRepresentationsMustNotInvalidateAnOtherwiseExactFrozenNativeContract() {
        var f=fixture(21L,false,1);var scope=new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(7L,21L,10L);
        var active=f.nativeFacts.units.findById(scope,1001L).orElseThrow();var old=active.plan();
        var parameters=Map.<String,Object>of("flow",Map.of(),"contract",Map.of("maximumBytes",1024));
        var plan=new io.saasforge.fileparsing.core.flow.FileParseUnitPlan(old.unitCode(),old.groupId(),old.artifactIds(),old.profileVersionId(),old.businessHandlerCode(),old.processorCode(),old.processorVersion(),parameters,old.inputDigest(),null,old.kind(),null);
        var replacement=new FileParseUnitSnapshot(active.unitId(),scope,plan,active.state(),active.generation(),active.attempt(),active.leaseUntil(),null,null,List.of(),null,false);
        when(f.nativeFacts.units.findById(scope,active.unitId())).thenReturn(Optional.of(replacement));
        var target=f.nativeFacts.profiles.findVersionById(21L,600L).orElseThrow();
        var same=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT,"flow.extract","1","native",1,false,Map.of("flow",Map.of(),"contract",Map.of("maximumBytes",java.math.BigInteger.valueOf(1024))));
        when(target.stageConfig()).thenReturn(List.of(same));
        var compiled=mock(FileParseFlowPlan.class);when(compiled.stageCode()).thenReturn(FileParseStageCode.EXTRACT);when(compiled.digest()).thenReturn("d".repeat(64));
        when(publication.verifyStage(target,same)).thenReturn(compiled);
        var source=f.context;var inputs=new java.util.LinkedHashMap<String,Object>(source.safeInputs());inputs.put("_fileParseUnitPlanDigest",CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(plan)));
        var context=new FileParseProcessorContext(7L,21L,10L,FileParseStageCode.EXTRACT,inputs,parameters,null,null,40L);
        assertThat(f.admission.prepare(context).owner()).isEqualTo(f.owner);
        var changed=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT,"flow.extract","1","native",1,false,Map.of("flow",Map.of(),"contract",Map.of("maximumBytes",1025)));
        when(target.stageConfig()).thenReturn(List.of(changed));
        assertThatThrownBy(()->f.admission.prepare(context)).hasMessage("FLOW_UNIT_ADMISSION_STALE");
    }

}
