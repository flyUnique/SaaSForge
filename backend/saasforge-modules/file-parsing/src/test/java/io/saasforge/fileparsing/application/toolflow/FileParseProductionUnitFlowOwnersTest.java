package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowOwners;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseRepairSource;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseProductionUnitFlowOwnersTest {
    final FileParseRequestRepository requests=mock(FileParseRequestRepository.class);
    final FileParseStageReceiptRepository receipts=mock(FileParseStageReceiptRepository.class);
    final FileParseExecutionUnitRepository units=mock(FileParseExecutionUnitRepository.class);
    final FileParseProfileRepository profiles=mock(FileParseProfileRepository.class);
    private final FileParseProductionUnitFlowOwners owners=new FileParseProductionUnitFlowOwners(requests,receipts,units,profiles,JsonContractSupport.strictMapper());
    record Fixture(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseExecutionScope scope,FileParseUnitSnapshot root,FileParseUnitSnapshot unit) { }
    Fixture fixture(Long app,boolean repair) {return fixture(app,repair,false);}
    Fixture fixture(Long app,boolean repair,boolean targetOwnsPolicy) {
        var scope=new FileParseExecutionScope(7L,app,10L);var json=JsonContractSupport.strictMapper();var rootResult=json.readTree("{\"value\":1}");var rootDigest=CanonicalJson.sha256Hex(rootResult);
        var parameters=Map.<String,Object>of("flow",Map.of());
        var rootPlan=new FileParseUnitPlan("root",110L,List.of(61L),600L,"handler","flow.extract","1",parameters,"a".repeat(64),null,FileParseUnitKind.ROOT,null);
        var root=new FileParseUnitSnapshot(1001L,scope,rootPlan,FileParseUnitSnapshot.State.SUCCEEDED,repair?3:7,1,null,rootResult,rootDigest,List.of(),null,false);
        var source=new FileParseRepairSource(3,1,rootDigest);
        String roundCode=targetOwnsPolicy?"r2":"r1";
        var repairPlan=io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner.originalRepair(root,
                new io.saasforge.fileparsing.core.quality.PostQualityConfiguration.Round(roundCode,"flow.extract","1",parameters),json);
        var unit=repair?new FileParseUnitSnapshot(1002L,scope,repairPlan,
                FileParseUnitSnapshot.State.RUNNING,7,1,Instant.EPOCH,null,null,List.of(),null,false,1,null):root;
        when(units.findById(scope,unit.unitId())).thenReturn(Optional.of(unit));when(units.findById(scope,1001L)).thenReturn(Optional.of(root));
        var owningStage=repair?FileParseStageCode.BUSINESS_MATCH:FileParseStageCode.EXTRACT;
        var owner=new FileParseFlowOwner.UnitOwner(new FileParseFlowScope(7L,app),10L,unit.unitId(),1001L,
                repair?FileParseFlowOwner.Purpose.REPAIR:FileParseFlowOwner.Purpose.INITIAL_EXTRACT,repair?roundCode:null,repair?CanonicalJson.sha256Hex(json.valueToTree(source)):null,owningStage);
        var run=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);when(run.owner()).thenReturn(owner);when(run.ownerGeneration()).thenReturn(7L);when(run.parentJobId()).thenReturn(900L);when(run.activeReceiptId()).thenReturn(40L);
        when(run.definition()).thenReturn(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,repair && !targetOwnsPolicy?500L:600L,null,null));
        var request=mock(FileParseRequestSnapshot.class);when(request.tenantId()).thenReturn(7L);when(request.sourceAppId()).thenReturn(app);when(request.requestId()).thenReturn(10L);when(request.profileVersionId()).thenReturn(500L);when(request.versionNo()).thenReturn(12L);when(request.currentStageCode()).thenReturn(FileParseStageCode.BUILD_CANDIDATE);when(requests.findSnapshotById(7L,app,10L)).thenReturn(Optional.of(request));
        var ordinaryCode=repair?"handler.match":"document.routed-extract";
        var receipt=mock(FileParseStageReceiptSnapshot.class);when(receipt.receiptId()).thenReturn(40L);when(receipt.tenantId()).thenReturn(7L);when(receipt.sourceAppId()).thenReturn(app);when(receipt.requestId()).thenReturn(10L);when(receipt.asyncJobId()).thenReturn(900L);when(receipt.requestGeneration()).thenReturn(7L);when(receipt.stageCode()).thenReturn(owningStage);when(receipt.processorCode()).thenReturn(ordinaryCode);when(receipt.processorVersion()).thenReturn("1");when(receipt.executionTarget()).thenReturn(FileParseExecutionTarget.IN_PROCESS);when(receipts.findById(7L,app,40L)).thenReturn(Optional.of(receipt));
        var profile=mock(FileParseProfileVersion.class);when(profile.appId()).thenReturn(app);when(profile.profileVersionId()).thenReturn(500L);when(profile.status()).thenReturn(FileParseProfileVersion.Status.RETIRED);
        var matchParameters=Map.<String,Object>of("repair",Map.of("rounds",List.of(Map.of("code","r1","processorCode","flow.extract","processorVersion","1","parameters",parameters))));
        when(profile.stageConfig()).thenReturn(List.of(new StageDefinition(FileParseStageCode.EXTRACT,"document.routed-extract","1","native",1,false,Map.of()),new StageDefinition(FileParseStageCode.BUSINESS_MATCH,"handler.match","1","native",1,false,matchParameters)));when(profiles.findVersionById(app,500L)).thenReturn(Optional.of(profile));
        var target=mock(FileParseProfileVersion.class);when(target.appId()).thenReturn(app);when(target.profileVersionId()).thenReturn(600L);when(target.status()).thenReturn(FileParseProfileVersion.Status.RETIRED);
        var targetStages=new java.util.ArrayList<StageDefinition>();targetStages.add(new StageDefinition(FileParseStageCode.EXTRACT,"flow.extract","1","native",1,false,parameters));
        if(targetOwnsPolicy)targetStages.add(new StageDefinition(FileParseStageCode.BUSINESS_MATCH,"handler.match","1","native",1,false,
                Map.of("repair",Map.of("rounds",List.of(Map.of("code","r2","processorCode","flow.extract","processorVersion","1","parameters",parameters))))));
        when(target.stageConfig()).thenReturn(List.copyOf(targetStages));when(profiles.findVersionById(app,600L)).thenReturn(Optional.of(target));
        return new Fixture(run,scope,root,unit);
    }
    @Test void initialAndRepairKeepTheirActualUnitAndReceiptOwnershipAfterTheRequestAdvances() {
        for(Long app:List.of(21L,22L))for(boolean repair:List.of(false,true)) {
            var f=fixture(app,repair);assertThat(owners.verify(f.run)).isSameAs(f.unit);
        }
    }
    @Test void aRepairCannotBorrowAnotherRootOrTheTargetsProfileAsItsPolicyDefinition() {
        var f=fixture(21L,true);
        when(f.run.definition()).thenReturn(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,600L,null,null));
        assertThatThrownBy(()->owners.verify(f.run)).hasMessage("FLOW_PRODUCTION_UNIT_OWNER_INVALID");
        when(f.run.definition()).thenReturn(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,500L,null,null));
        when(units.findById(f.scope,1001L)).thenReturn(Optional.empty());
        assertThatThrownBy(()->owners.verify(f.run)).hasMessage("FLOW_PRODUCTION_UNIT_OWNER_INVALID");
    }
    @Test void identicalParametersCannotSubstituteAnotherFrozenRepairRoundIdentity() {
        var f=fixture(21L,true);var original=f.unit.plan();
        var changed=new FileParseUnitPlan("repair-"+"f".repeat(64),original.groupId(),original.artifactIds(),original.profileVersionId(),original.businessHandlerCode(),
                original.processorCode(),original.processorVersion(),original.parameters(),original.inputDigest(),original.parentUnitCode(),original.kind(),original.repairSource());
        var impostor=new FileParseUnitSnapshot(f.unit.unitId(),f.scope,changed,f.unit.state(),f.unit.generation(),f.unit.attempt(),f.unit.leaseUntil(),
                null,null,List.of(),null,false,f.unit.parentAttempt(),null);
        when(units.findById(f.scope,f.unit.unitId())).thenReturn(Optional.of(impostor));
        assertThatThrownBy(()->owners.verify(f.run)).hasMessage("FLOW_PRODUCTION_UNIT_OWNER_INVALID");
    }
    @Test void theActualTargetOwnedRepairPolicyRetainsItsOwnExactDefinitionInsteadOfBorrowingTheRootPolicy() {
        for(Long app:List.of(21L,22L))owners.verify(fixture(app,true,true).run);
    }
}
