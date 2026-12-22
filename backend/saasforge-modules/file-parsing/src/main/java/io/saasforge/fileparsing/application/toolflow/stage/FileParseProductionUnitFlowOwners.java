package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import java.util.Objects;
import tools.jackson.databind.ObjectMapper;

/** Independent historical ROOT/REPAIR ownership, without borrowing a current request or ROOT lease. */
public final class FileParseProductionUnitFlowOwners {
    private final FileParseRequestRepository requests;
    private final FileParseStageReceiptRepository receipts;
    private final FileParseExecutionUnitRepository units;
    private final FileParseProfileRepository profiles;
    private final ObjectMapper json;
    public FileParseProductionUnitFlowOwners(FileParseRequestRepository requests,FileParseStageReceiptRepository receipts,
            FileParseExecutionUnitRepository units,FileParseProfileRepository profiles,ObjectMapper json) {
        this.requests=Objects.requireNonNull(requests);this.receipts=Objects.requireNonNull(receipts);
        this.units=Objects.requireNonNull(units);this.profiles=Objects.requireNonNull(profiles);this.json=Objects.requireNonNull(json);
    }
    public FileParseUnitSnapshot verify(FileParseFlowRuntimeRecords.FlowRunSnapshot run) {
        require(run.owner() instanceof FileParseFlowOwner.UnitOwner);
        var owner=(FileParseFlowOwner.UnitOwner)run.owner();var scope=new FileParseExecutionScope(owner.scope().tenantId(),owner.scope().sourceAppId(),owner.requestId());
        var request=requests.findSnapshotById(scope.tenantId(),scope.sourceAppId(),scope.requestId()).orElseThrow(FileParseProductionUnitFlowOwners::invalid);
        require(scope.tenantId().equals(request.tenantId()) && scope.sourceAppId().equals(request.sourceAppId()) && scope.requestId().equals(request.requestId()));
        var unit=units.findById(scope,owner.unitId()).orElseThrow(FileParseProductionUnitFlowOwners::invalid);
        require(scope.equals(unit.scope()) && owner.unitId().equals(unit.unitId()) && unit.plan().usesFlowHost() && unit.generation()==run.ownerGeneration());
        var policy=profiles.findVersionById(scope.sourceAppId(),request.profileVersionId()).orElseThrow(FileParseProductionUnitFlowOwners::invalid);
        require(scope.sourceAppId().equals(policy.appId()) && request.profileVersionId().equals(policy.profileVersionId())
                && (policy.status()==FileParseProfileVersion.Status.PUBLISHED || policy.status()==FileParseProfileVersion.Status.RETIRED));
        var configured=policy.stageConfig().stream().filter(stage->!stage.skipped() && stage.stageCode()==owner.owningStage()).toList();require(configured.size()==1);
        var receipt=receipts.findById(scope.tenantId(),scope.sourceAppId(),run.activeReceiptId()).orElseThrow(FileParseProductionUnitFlowOwners::invalid);
        require(scope.tenantId().equals(receipt.tenantId()) && scope.sourceAppId().equals(receipt.sourceAppId()) && scope.requestId().equals(receipt.requestId())
                && run.activeReceiptId().equals(receipt.receiptId()) && run.parentJobId().equals(receipt.asyncJobId())
                && owner.owningStage()==receipt.stageCode() && receipt.requestGeneration()==run.ownerGeneration() && receipt.executionTarget()==FileParseExecutionTarget.IN_PROCESS
                && configured.getFirst().processorCode().equals(receipt.processorCode()) && configured.getFirst().processorVersion().equals(receipt.processorVersion()));
        require(run.definition().kind()==FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE);
        if(owner.purpose()==FileParseFlowOwner.Purpose.INITIAL_EXTRACT) {
            require(unit.plan().kind()==FileParseUnitKind.ROOT && owner.originalRootUnitId().equals(unit.unitId())
                    && run.definition().profileVersionId().equals(unit.plan().profileVersionId()));
            return unit;
        }
        require(owner.purpose()==FileParseFlowOwner.Purpose.REPAIR && unit.plan().kind()==FileParseUnitKind.REPAIR);
        var target=profiles.findVersionById(scope.sourceAppId(),unit.plan().profileVersionId()).orElseThrow(FileParseProductionUnitFlowOwners::invalid);
        require(scope.sourceAppId().equals(target.appId()) && unit.plan().profileVersionId().equals(target.profileVersionId())
                && (target.status()==FileParseProfileVersion.Status.PUBLISHED || target.status()==FileParseProfileVersion.Status.RETIRED));
        var definition=PostQualityConfiguration.matchSource(target,policy);
        require(definition.profileVersionId().equals(run.definition().profileVersionId()));
        var root=units.findById(scope,owner.originalRootUnitId()).orElseThrow(FileParseProductionUnitFlowOwners::invalid);
        var source=unit.plan().repairSource();
        require(scope.equals(root.scope()) && owner.originalRootUnitId().equals(root.unitId()) && root.plan().kind()==FileParseUnitKind.ROOT
                && root.state()==FileParseUnitSnapshot.State.SUCCEEDED && root.result()!=null && root.resultDigest()!=null
                && root.resultDigest().equals(CanonicalJson.sha256Hex(root.result())) && source!=null
                && root.plan().unitCode().equals(unit.plan().parentUnitCode()) && root.plan().groupId().equals(unit.plan().groupId())
                && root.plan().profileVersionId().equals(unit.plan().profileVersionId()) && root.plan().businessHandlerCode().equals(unit.plan().businessHandlerCode())
                && source.parentGeneration()==root.generation() && source.parentAttempt()==root.attempt()
                && Objects.equals(unit.parentAttempt(),root.attempt()) && source.parentResultDigest().equals(root.resultDigest())
                && owner.repairSourceDigest().equals(CanonicalJson.sha256Hex(json.valueToTree(source))));
        var policyStages=definition.stageConfig().stream().filter(stage->!stage.skipped() && stage.stageCode()==owner.owningStage()).toList();require(policyStages.size()==1);
        var rounds=PostQualityConfiguration.rounds(policyStages.getFirst()).stream().filter(round->owner.repairRoundCode().equals(round.code())).toList();
        require(rounds.size()==1 && rounds.getFirst().usesFlowHost() && rounds.getFirst().processorCode().equals(unit.plan().processorCode())
                && rounds.getFirst().processorVersion().equals(unit.plan().processorVersion()) && FileParseFlowContracts.sameValues(rounds.getFirst().parameters(),unit.plan().parameters())
                && FileParseExpectedChildPlanner.originalRepair(root,rounds.getFirst(),json).unitCode().equals(unit.plan().unitCode()));
        return unit;
    }
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("FLOW_PRODUCTION_UNIT_OWNER_INVALID");}
}
