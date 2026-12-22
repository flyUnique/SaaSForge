package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.security.ExecutionScope;
import java.time.Clock;
import java.util.Objects;
import java.util.Set;

/** Native admission captures current authority once and preserves the first input across coordinating ticks. */
public final class FileParseProductionStageAdmission {
    private final FileParseRequestRepository requests;
    private final FileParseProfileRepository profiles;
    private final FileParseStageReceiptRepository receipts;
    private final AsyncJobRepository jobs;
    private final FileParseFlowRunRepository runs;
    private final FileParseFlowPublicationAdmission publication;
    private final FileParseFlowPlanResolver plans;
    private final FileParseProductionStageInputs inputs;
    private final Clock clock;
    private final java.util.Optional<FileParseProductionProjectionTargets> projections;
    public FileParseProductionStageAdmission(FileParseRequestRepository requests, FileParseProfileRepository profiles,
            FileParseStageReceiptRepository receipts, AsyncJobRepository jobs, FileParseFlowRunRepository runs,
            FileParseFlowPublicationAdmission publication, FileParseFlowPlanResolver plans, FileParseProductionStageInputs inputs, Clock clock) {
        this(requests,profiles,receipts,jobs,runs,publication,plans,inputs,clock,java.util.Optional.empty());
    }
    public FileParseProductionStageAdmission(FileParseRequestRepository requests, FileParseProfileRepository profiles,
            FileParseStageReceiptRepository receipts, AsyncJobRepository jobs, FileParseFlowRunRepository runs,
            FileParseFlowPublicationAdmission publication, FileParseFlowPlanResolver plans, FileParseProductionStageInputs inputs, Clock clock,
            java.util.Optional<FileParseProductionProjectionTargets> projections) {
        this.projections=Objects.requireNonNull(projections);
        this.requests=Objects.requireNonNull(requests);this.profiles=Objects.requireNonNull(profiles);this.receipts=Objects.requireNonNull(receipts);
        this.jobs=Objects.requireNonNull(jobs);this.runs=Objects.requireNonNull(runs);this.publication=Objects.requireNonNull(publication);
        this.plans=Objects.requireNonNull(plans);this.inputs=Objects.requireNonNull(inputs);this.clock=Objects.requireNonNull(clock);
    }
    public FileParseFlowAdmission prepare(FileParseProcessorContext context) {
        return prepare(context,null,()->inputs.build(context));
    }
    /** Server-only group dispatcher supplies the native frame lazily; a retained tick never rebuilds its first input. */
    public FileParseFlowAdmission prepareProjection(FileParseProcessorContext context,Long groupId,java.util.function.Supplier<tools.jackson.databind.JsonNode> input) {
        FileParseFlowContracts.positiveId(groupId);return prepare(context,groupId,Objects.requireNonNull(input));
    }
    private FileParseFlowAdmission prepare(FileParseProcessorContext context,Long groupId,java.util.function.Supplier<tools.jackson.databind.JsonNode> inputSource) {
        var scope=new FileParseFlowScope(context.tenantId(),context.sourceAppId());
        var owner=new FileParseFlowOwner.StageOwner(scope,context.requestId(),context.stageCode(),groupId);
        var request=requests.findSnapshotById(scope.tenantId(),scope.sourceAppId(),context.requestId()).orElseThrow(FileParseProductionStageAdmission::stale);
        require(request.tenantId().equals(scope.tenantId()) && request.sourceAppId().equals(scope.sourceAppId())
                && request.requestId().equals(context.requestId()) && request.status()==FileParseRequestStatus.PROCESSING
                && request.currentStageCode()==context.stageCode());
        var job=jobs.findById(scope.tenantId(),scope.sourceAppId(),request.asyncJobId()).orElseThrow(FileParseProductionStageAdmission::stale);
        require(job.executionScope()==ExecutionScope.APP && scope.tenantId().equals(job.tenantId()) && scope.sourceAppId().equals(job.sourceAppId())
                && request.asyncJobId().equals(job.jobId()) && job.status()==AsyncJobStatus.RUNNING && job.cancellationRequestedAt()==null
                && context.safeInputs().get("stageAttempt") instanceof Integer attempt && attempt>0 && job.attempts()==attempt
                && job.timeoutAt()!=null && job.timeoutAt().isAfter(clock.instant()));
        var receipt=receipts.findById(scope.tenantId(),scope.sourceAppId(),context.stageReceiptId()).orElseThrow(FileParseProductionStageAdmission::stale);
        require(scope.tenantId().equals(receipt.tenantId()) && scope.sourceAppId().equals(receipt.sourceAppId())
                && context.stageReceiptId().equals(receipt.receiptId()) && context.requestId().equals(receipt.requestId())
                && job.jobId().equals(receipt.asyncJobId()) && context.stageCode()==receipt.stageCode()
                && receipt.requestGeneration()==request.versionNo() && receipt.executionTarget()==FileParseExecutionTarget.IN_PROCESS
                && Set.of(FileParseStageReceiptStatus.PREPARED,FileParseStageReceiptStatus.WAITING_NODES).contains(receipt.status())
                && (groupId!=null || FileParseFlowHosts.isHost(context.stageCode(),receipt.processorCode(),receipt.processorVersion())));
        var profile=profiles.findVersionById(scope.sourceAppId(),request.profileVersionId()).orElseThrow(FileParseProductionStageAdmission::stale);
        require(scope.sourceAppId().equals(profile.appId()) && request.profileVersionId().equals(profile.profileVersionId())
                && (profile.status()==FileParseProfileVersion.Status.PUBLISHED || profile.status()==FileParseProfileVersion.Status.RETIRED));
        java.util.List<io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition> selected;
        if(groupId==null)selected=profile.stageConfig().stream().filter(stage->stage.stageCode()==context.stageCode() && !stage.skipped()).toList();
        else {
            var target=projections.orElseThrow(FileParseProductionStageAdmission::stale).resolve(
                    new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(scope.tenantId(),scope.sourceAppId(),context.requestId()),
                    java.util.List.of(groupId),request.profileVersionId(),context.stageCode()).get(groupId);
            require(target!=null && target.stage()!=null && groupId.equals(target.group().groupId()) && request.profileVersionId().equals(target.root().profileVersionId()));
            var declared=io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.activeStage(target.root(),context.stageCode());
            require(declared!=null && declared.processorCode().equals(receipt.processorCode()) && declared.processorVersion().equals(receipt.processorVersion()));
            profile=target.definition();
            require(scope.sourceAppId().equals(profile.appId()) && Set.of(FileParseProfileVersion.Status.PUBLISHED,FileParseProfileVersion.Status.RETIRED).contains(profile.status()));
            selected=java.util.List.of(target.stage());
        }
        require(selected.size()==1 && FileParseFlowHosts.isHost(selected.getFirst()) && selected.getFirst().frozenFlow()!=null
                && FileParseFlowContracts.sameValues(selected.getFirst().safeParameters(),context.safeParameters()));
        var retained=runs.findOwned(owner);
        if(retained.isPresent()) {
            var run=retained.get();var plan=plans.resolve(run).plan();
            require(owner.equals(run.owner()) && run.definition().kind()==FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE
                    && profile.profileVersionId().equals(run.definition().profileVersionId())
                    && plan.digest().equals(selected.getFirst().frozenFlow().plan().digest()));
            boolean same=run.ownerGeneration()==request.versionNo() && job.jobId().equals(run.parentJobId())
                    && context.stageReceiptId().equals(run.activeReceiptId()) && job.timeoutAt().equals(run.deadline());
            var window=new FileParseFlowExecutionWindow(request.versionNo(),job.jobId(),context.stageReceiptId(),
                    same?run.executionWindowNo():Math.addExact(run.executionWindowNo(),1),job.timeoutAt(),null,null,"async-job:"+job.jobId());
            if(!same)runs.adoptWindow(new FileParseFlowRunRef(scope,run.id()),plan,window);
            return new FileParseFlowAdmission(owner,plan,new FileParseFlowInputSnapshot(run.definition(),run.inputPayload()),window);
        }
        var plan=publication.verifyStage(profile,selected.getFirst());
        var body=Objects.requireNonNull(inputSource.get());
        if(groupId!=null)require(groupId.toString().equals(body.at("/projection/source/groupId").asString()));
        var input=new FileParseFlowInputSnapshot(new FileParseFlowRuntimeRecords.DefinitionReference(
                FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,profile.profileVersionId(),null,null),
                new FileParseFlowRuntimeRecords.Payload(body,20971520));
        var window=new FileParseFlowExecutionWindow(request.versionNo(),job.jobId(),context.stageReceiptId(),1,job.timeoutAt(),null,null,"async-job:"+job.jobId());
        return new FileParseFlowAdmission(owner,plan,input,window);
    }
    private static void require(boolean valid) {if(!valid)throw stale();}
    private static IllegalArgumentException stale() {return new IllegalArgumentException("FLOW_STAGE_ADMISSION_STALE");}
}
