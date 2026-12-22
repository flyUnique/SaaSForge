package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFrozenFlowBinding;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.security.ExecutionScope;
import java.time.Clock;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Actual ROOT/REPAIR admission. Logical EXTRACT never changes the native owning receipt or supervision. */
public final class FileParseProductionUnitFlowAdmission {
    @FunctionalInterface public interface Inputs { JsonNode prepare(Selection selection); }
    public record Selection(FileParseProcessorContext context,FileParseFlowOwner.UnitOwner owner,FileParseUnitSnapshot unit,
            FileParseUnitSnapshot originalRoot,FileParseProfileVersion target,FileParseProfileVersion definition,FileParseFlowPlan plan) { }
    private final FileParseRequestRepository requests;
    private final FileParseExecutionUnitRepository units;
    private final FileParseProfileRepository profiles;
    private final FileParseStageReceiptRepository receipts;
    private final AsyncJobRepository jobs;
    private final FileParseFlowRunRepository runs;
    private final FileParseFlowPublicationAdmission publication;
    private final FileParseFlowPlanResolver plans;
    private final Inputs inputs;
    private final ObjectMapper json;
    private final Clock clock;
    public FileParseProductionUnitFlowAdmission(FileParseRequestRepository requests,FileParseExecutionUnitRepository units,FileParseProfileRepository profiles,
            FileParseStageReceiptRepository receipts,AsyncJobRepository jobs,FileParseFlowRunRepository runs,FileParseFlowPublicationAdmission publication,
            FileParseFlowPlanResolver plans,Inputs inputs,ObjectMapper json,Clock clock) {
        this.requests=Objects.requireNonNull(requests);this.units=Objects.requireNonNull(units);this.profiles=Objects.requireNonNull(profiles);
        this.receipts=Objects.requireNonNull(receipts);this.jobs=Objects.requireNonNull(jobs);this.runs=Objects.requireNonNull(runs);
        this.publication=Objects.requireNonNull(publication);this.plans=Objects.requireNonNull(plans);this.inputs=Objects.requireNonNull(inputs);
        this.json=Objects.requireNonNull(json);this.clock=Objects.requireNonNull(clock);
    }
    public FileParseFlowAdmission prepare(FileParseProcessorContext context) {
        require(context.stageCode()==FileParseStageCode.EXTRACT && context.safeInputs().get("_fileParseUnitId") instanceof String);
        var scope=new FileParseExecutionScope(context.tenantId(),context.sourceAppId(),context.requestId());
        Long id=InternalIdStrings.requirePositive((String)context.safeInputs().get("_fileParseUnitId"));
        var unit=units.findById(scope,id).orElseThrow(FileParseProductionUnitFlowAdmission::stale);
        require(scope.equals(unit.scope()) && id.equals(unit.unitId()) && unit.state()==FileParseUnitSnapshot.State.RUNNING
                && unit.leaseUntil()!=null && unit.leaseUntil().isAfter(clock.instant()) && unit.plan().usesFlowHost()
                && context.safeInputs().get("_fileParseUnitAttempt") instanceof Integer attempt && attempt>0 && attempt==unit.attempt()
                && Long.toString(unit.generation()).equals(context.safeInputs().get("_fileParseUnitGeneration"))
                && CanonicalJson.sha256Hex(json.valueToTree(unit.plan())).equals(context.safeInputs().get("_fileParseUnitPlanDigest"))
                && FileParseFlowContracts.sameValues(context.safeParameters(),unit.plan().processorParameters()));
        var request=requests.findSnapshotById(scope.tenantId(),scope.sourceAppId(),scope.requestId()).orElseThrow(FileParseProductionUnitFlowAdmission::stale);
        require(scope.tenantId().equals(request.tenantId()) && scope.sourceAppId().equals(request.sourceAppId()) && scope.requestId().equals(request.requestId())
                && request.status()==FileParseRequestStatus.PROCESSING && request.versionNo()==unit.generation());
        var job=jobs.findById(scope.tenantId(),scope.sourceAppId(),request.asyncJobId()).orElseThrow(FileParseProductionUnitFlowAdmission::stale);
        require(job.executionScope()==ExecutionScope.APP && scope.tenantId().equals(job.tenantId()) && scope.sourceAppId().equals(job.sourceAppId())
                && request.asyncJobId().equals(job.jobId()) && job.jobId().toString().equals(context.safeInputs().get("asyncJobId"))
                && job.status()==AsyncJobStatus.RUNNING && job.cancellationRequestedAt()==null && context.safeInputs().get("stageAttempt") instanceof Integer parentAttempt
                && parentAttempt>0 && parentAttempt==job.attempts() && job.timeoutAt()!=null && job.timeoutAt().isAfter(clock.instant()));
        var receipt=receipts.findById(scope.tenantId(),scope.sourceAppId(),context.stageReceiptId()).orElseThrow(FileParseProductionUnitFlowAdmission::stale);
        require(scope.tenantId().equals(receipt.tenantId()) && scope.sourceAppId().equals(receipt.sourceAppId()) && scope.requestId().equals(receipt.requestId())
                && Objects.equals(context.stageReceiptId(),receipt.receiptId()) && job.jobId().equals(receipt.asyncJobId()) && receipt.requestGeneration()==unit.generation()
                && receipt.stageCode()==request.currentStageCode() && receipt.executionTarget()==FileParseExecutionTarget.IN_PROCESS
                && Set.of(FileParseStageReceiptStatus.PREPARED,FileParseStageReceiptStatus.WAITING_NODES).contains(receipt.status()));
        var original=profile(scope,request.profileVersionId());var target=profile(scope,unit.plan().profileVersionId());
        var owning=original.stageConfig().stream().filter(stage->!stage.skipped() && stage.stageCode()==receipt.stageCode()).toList();
        require(owning.size()==1 && owning.getFirst().processorCode().equals(receipt.processorCode()) && owning.getFirst().processorVersion().equals(receipt.processorVersion()));
        FileParseUnitSnapshot root;PostQualityConfiguration.Round round=null;StageDefinition stage=null;FileParseProfileVersion definition;FileParseFrozenFlowBinding binding;
        if(unit.plan().kind()==FileParseUnitKind.ROOT) {
            require(receipt.stageCode()==FileParseStageCode.EXTRACT);root=unit;definition=target;
            var selected=target.stageConfig().stream().filter(value->!value.skipped() && value.stageCode()==FileParseStageCode.EXTRACT).toList();
            require(selected.size()==1 && FileParseFlowHosts.isHost(selected.getFirst()) && FileParseFlowContracts.sameValues(selected.getFirst().safeParameters(),unit.plan().processorParameters()));
            stage=selected.getFirst();binding=stage.frozenFlow();
        } else {
            require(unit.plan().kind()==FileParseUnitKind.REPAIR && receipt.stageCode()==FileParseStageCode.BUSINESS_MATCH);
            root=units.findByUnitCode(scope,unit.plan().parentUnitCode()).orElseThrow(FileParseProductionUnitFlowAdmission::stale);
            require(scope.equals(root.scope()) && root.plan().kind()==FileParseUnitKind.ROOT && root.state()==FileParseUnitSnapshot.State.SUCCEEDED
                    && root.result()!=null && root.resultDigest()!=null && root.resultDigest().equals(CanonicalJson.sha256Hex(root.result())));
            definition=PostQualityConfiguration.matchSource(target,original);
            var policyStages=definition.stageConfig().stream().filter(value->!value.skipped() && value.stageCode()==FileParseStageCode.BUSINESS_MATCH).toList();require(policyStages.size()==1);
            var selected=PostQualityConfiguration.rounds(policyStages.getFirst()).stream()
                    .filter(value->FileParseExpectedChildPlanner.originalRepair(root,value,json).unitCode().equals(unit.plan().unitCode())).toList();
            require(selected.size()==1 && selected.getFirst().usesFlowHost());round=selected.getFirst();binding=round.frozenFlow();
            require(FileParseFlowContracts.sameValues(round.parameters(),unit.plan().parameters()) && root.plan().groupId().equals(unit.plan().groupId())
                    && root.plan().profileVersionId().equals(unit.plan().profileVersionId()) && root.plan().businessHandlerCode().equals(unit.plan().businessHandlerCode())
                    && unit.plan().repairSource()!=null && unit.plan().repairSource().parentGeneration()==root.generation()
                    && unit.plan().repairSource().parentAttempt()==root.attempt() && Objects.equals(unit.parentAttempt(),root.attempt())
                    && unit.plan().repairSource().parentResultDigest().equals(root.resultDigest()));
        }
        var owner=new FileParseFlowOwner.UnitOwner(new FileParseFlowScope(scope.tenantId(),scope.sourceAppId()),scope.requestId(),unit.unitId(),root.unitId(),
                round==null?FileParseFlowOwner.Purpose.INITIAL_EXTRACT:FileParseFlowOwner.Purpose.REPAIR,round==null?null:round.code(),
                round==null?null:CanonicalJson.sha256Hex(json.valueToTree(unit.plan().repairSource())),receipt.stageCode());
        var retained=runs.findOwned(owner);FileParseFlowPlan plan;FileParseFlowInputSnapshot input;int windowNo=1;
        if(retained.isPresent()) {
            var run=retained.get();require(owner.equals(run.owner()) && binding!=null && run.definition().kind()==FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE
                    && definition.profileVersionId().equals(run.definition().profileVersionId()) && binding.plan().digest().equals(run.planDigest()));
            plan=plans.resolve(run).plan();input=new FileParseFlowInputSnapshot(run.definition(),run.inputPayload());
            var ref=new FileParseFlowRunRef(owner.scope(),run.id());var previous=runs.currentWindow(ref);
            var expected=new FileParseFlowExecutionWindow(unit.generation(),job.jobId(),receipt.receiptId(),run.executionWindowNo(),job.timeoutAt(),unit.generation(),unit.attempt(),"async-job:"+job.jobId());
            boolean same=previous.ownerGeneration()==expected.ownerGeneration() && previous.parentJobId().equals(expected.parentJobId())
                    && Objects.equals(previous.activeReceiptId(),expected.activeReceiptId()) && previous.deadline().equals(expected.deadline())
                    && Objects.equals(previous.supervisionGeneration(),expected.supervisionGeneration()) && Objects.equals(previous.supervisionAttempt(),expected.supervisionAttempt());
            windowNo=same?run.executionWindowNo():Math.addExact(run.executionWindowNo(),1);
            if(!same)runs.adoptWindow(ref,plan,new FileParseFlowExecutionWindow(unit.generation(),job.jobId(),receipt.receiptId(),windowNo,job.timeoutAt(),unit.generation(),unit.attempt(),"async-job:"+job.jobId()));
        } else {
            plan=round==null?publication.verifyStage(target,stage):publication.verifyRepair(definition,round);
            input=new FileParseFlowInputSnapshot(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,definition.profileVersionId(),null,null),
                    new FileParseFlowRuntimeRecords.Payload(inputs.prepare(new Selection(context,owner,unit,root,target,definition,plan)),20971520));
        }
        return new FileParseFlowAdmission(owner,plan,input,new FileParseFlowExecutionWindow(unit.generation(),job.jobId(),receipt.receiptId(),windowNo,job.timeoutAt(),unit.generation(),unit.attempt(),"async-job:"+job.jobId()));
    }
    private FileParseProfileVersion profile(FileParseExecutionScope scope,Long id) {
        var value=profiles.findVersionById(scope.sourceAppId(),id).orElseThrow(FileParseProductionUnitFlowAdmission::stale);
        require(scope.sourceAppId().equals(value.appId()) && id.equals(value.profileVersionId())
                && (value.status()==FileParseProfileVersion.Status.PUBLISHED || value.status()==FileParseProfileVersion.Status.RETIRED));return value;
    }
    private static void require(boolean valid) {if(!valid)throw stale();}
    private static IllegalArgumentException stale() {return new IllegalArgumentException("FLOW_UNIT_ADMISSION_STALE");}
}
