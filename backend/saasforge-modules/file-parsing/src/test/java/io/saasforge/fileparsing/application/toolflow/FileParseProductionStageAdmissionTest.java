package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageAdmission;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageInputs;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFrozenFlowBinding;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseProductionStageAdmissionTest {
    private static final Instant NOW=Instant.parse("2026-11-01T00:00:00Z");
    private final FileParseRequestRepository requests=mock(FileParseRequestRepository.class);
    private final FileParseProfileRepository profiles=mock(FileParseProfileRepository.class);
    private final FileParseStageReceiptRepository receipts=mock(FileParseStageReceiptRepository.class);
    private final AsyncJobRepository jobs=mock(AsyncJobRepository.class);
    private final FileParseFlowRunRepository runs=mock(FileParseFlowRunRepository.class);
    private final FileParseFlowPublicationAdmission publication=mock(FileParseFlowPublicationAdmission.class);
    private final FileParseFlowPlanResolver plans=mock(FileParseFlowPlanResolver.class);
    private final FileParseProductionStageInputs inputs=mock(FileParseProductionStageInputs.class);
    private final FileParseProductionStageAdmission admission=new FileParseProductionStageAdmission(requests,profiles,receipts,jobs,runs,publication,plans,inputs,Clock.fixed(NOW,ZoneOffset.UTC));
    private record Fixture(FileParseProcessorContext context,FileParseFlowOwner.StageOwner owner,AsyncJob job,FileParseRequestSnapshot request,FileParseFlowPlan plan) { }
    private Fixture fixture(Long app) {
        var stage=FileParseStageCode.PREPROCESS;var parameters=Map.<String,Object>of("flow",Map.of());
        var context=new FileParseProcessorContext(7L,app,10L,stage,Map.of("stageAttempt",3),parameters,null,null,40L);
        var request=mock(FileParseRequestSnapshot.class);when(request.tenantId()).thenReturn(7L);when(request.sourceAppId()).thenReturn(app);when(request.requestId()).thenReturn(10L);
        when(request.status()).thenReturn(FileParseRequestStatus.PROCESSING);when(request.currentStageCode()).thenReturn(stage);when(request.versionNo()).thenReturn(7L);when(request.asyncJobId()).thenReturn(900L);when(request.profileVersionId()).thenReturn(500L);
        when(requests.findSnapshotById(7L,app,10L)).thenReturn(Optional.of(request));
        var binding=mock(FileParseFrozenFlowBinding.class);var selected=new StageDefinition(stage,FileParseFlowHosts.code(stage),"1","native",1,false,parameters,null,binding);
        var profile=mock(FileParseProfileVersion.class);when(profile.appId()).thenReturn(app);when(profile.profileVersionId()).thenReturn(500L);when(profile.status()).thenReturn(FileParseProfileVersion.Status.RETIRED);when(profile.stageConfig()).thenReturn(List.of(selected));
        when(profiles.findVersionById(app,500L)).thenReturn(Optional.of(profile));var plan=mock(FileParseFlowPlan.class);when(plan.digest()).thenReturn("d".repeat(64));when(plan.stageCode()).thenReturn(stage);when(binding.plan()).thenReturn(plan);when(publication.verifyStage(profile,selected)).thenReturn(plan);
        var receipt=mock(FileParseStageReceiptSnapshot.class);when(receipt.tenantId()).thenReturn(7L);when(receipt.sourceAppId()).thenReturn(app);when(receipt.receiptId()).thenReturn(40L);when(receipt.requestId()).thenReturn(10L);when(receipt.asyncJobId()).thenReturn(900L);when(receipt.stageCode()).thenReturn(stage);when(receipt.processorCode()).thenReturn(FileParseFlowHosts.code(stage));when(receipt.processorVersion()).thenReturn("1");when(receipt.executionTarget()).thenReturn(FileParseExecutionTarget.IN_PROCESS);when(receipt.requestGeneration()).thenReturn(7L);when(receipt.status()).thenReturn(FileParseStageReceiptStatus.PREPARED);
        when(receipts.findById(7L,app,40L)).thenReturn(Optional.of(receipt));
        var job=mock(AsyncJob.class);when(job.tenantId()).thenReturn(7L);when(job.sourceAppId()).thenReturn(app);when(job.jobId()).thenReturn(900L);when(job.executionScope()).thenReturn(ExecutionScope.APP);when(job.status()).thenReturn(AsyncJobStatus.RUNNING);when(job.attempts()).thenReturn(3);when(job.timeoutAt()).thenReturn(NOW.plusSeconds(600));when(jobs.findById(7L,app,900L)).thenReturn(Optional.of(job));
        when(inputs.build(context)).thenReturn(io.saasforge.common.json.JsonContractSupport.strictMapper().readTree("{\"sources\":[],\"groups\":[]}"));
        return new Fixture(context,new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L,app),10L,stage),job,request,plan);
    }
    @Test void actualOwnerAndOriginalJobDeadlineAreCapturedForBothApps() {
        for(Long app:List.of(21L,22L)) {
            var f=fixture(app);var admitted=admission.prepare(f.context);
            assertThat(admitted.owner()).isEqualTo(f.owner);assertThat(admitted.input().definition().profileVersionId()).isEqualTo(500L);
            assertThat(admitted.window().deadline()).isEqualTo(NOW.plusSeconds(600));assertThat(admitted.window().ownerGeneration()).isEqualTo(7L);
        }
    }
    @Test void groupAdmissionFreezesTheActualTargetProgramAndKeepsItsOriginalInputOnResume() {
        for(long app:List.of(21L,22L))for(boolean rootHost:List.of(true,false)) {
            var f=fixture(app);when(f.request.currentStageCode()).thenReturn(FileParseStageCode.CLEAN);when(f.plan.stageCode()).thenReturn(FileParseStageCode.CLEAN);
            var receipt=receipts.findById(7L,app,40L).orElseThrow();when(receipt.stageCode()).thenReturn(FileParseStageCode.CLEAN);when(receipt.processorCode()).thenReturn(rootHost?"flow.clean":"builtin.clean");
            var root=profiles.findVersionById(app,500L).orElseThrow();
            when(root.stageConfig()).thenReturn(List.of(new StageDefinition(FileParseStageCode.CLEAN,rootHost?"flow.clean":"builtin.clean","1","native",1,false,Map.of())));
            var frozen=mock(FileParseFrozenFlowBinding.class);when(frozen.plan()).thenReturn(f.plan);
            var parameters=Map.<String,Object>of("flow",Map.of("target","specific"));
            var targetStage=new StageDefinition(FileParseStageCode.CLEAN,"flow.clean","1","native",1,false,parameters,null,frozen);
            var target=mock(FileParseProfileVersion.class);when(target.appId()).thenReturn(app);when(target.profileVersionId()).thenReturn(600L);
            when(target.status()).thenReturn(FileParseProfileVersion.Status.RETIRED);when(target.stageConfig()).thenReturn(List.of(targetStage));
            var group=mock(io.saasforge.fileparsing.core.workspace.FileParseGroup.class);when(group.groupId()).thenReturn(31L);
            var projections=mock(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionTargets.class);
            var executionScope=new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(7L,app,10L);
            when(projections.resolve(executionScope,List.of(31L),500L,FileParseStageCode.CLEAN)).thenReturn(Map.of(31L,
                new io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionTargets.Target(group,root,target,target,targetStage)));
            when(publication.verifyStage(target,targetStage)).thenReturn(f.plan);
            var current=new FileParseProductionStageAdmission(requests,profiles,receipts,jobs,runs,publication,plans,inputs,Clock.fixed(NOW,ZoneOffset.UTC),Optional.of(projections));
            var context=new FileParseProcessorContext(7L,app,10L,FileParseStageCode.CLEAN,Map.of("stageAttempt",3),parameters,null,null,40L);
            var frame=io.saasforge.common.json.JsonContractSupport.strictMapper().readTree("{\"projection\":{\"source\":{\"groupId\":\"31\"}}}");
            when(runs.findOwned(new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L,app),10L,FileParseStageCode.CLEAN,31L))).thenReturn(Optional.empty());
            when(receipt.processorCode()).thenReturn("unrelated.clean");
            assertThatThrownBy(()->current.prepareProjection(context,31L,()->{throw new AssertionError("wrong receipt cannot build input");})).hasMessage("FLOW_STAGE_ADMISSION_STALE");
            when(receipt.processorCode()).thenReturn(rootHost?"flow.clean":"builtin.clean");
            var admitted=current.prepareProjection(context,31L,()->frame);
            assertThat(((FileParseFlowOwner.StageOwner)admitted.owner()).projectionGroupId()).isEqualTo(31L);
            assertThat(admitted.input().definition().profileVersionId()).isEqualTo(600L);assertThat(admitted.input().input().json()).isEqualTo(frame);
            var retained=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);when(retained.owner()).thenReturn(admitted.owner());when(retained.definition()).thenReturn(admitted.input().definition());
            when(retained.inputPayload()).thenReturn(admitted.input().input());when(retained.ownerGeneration()).thenReturn(7L);when(retained.parentJobId()).thenReturn(900L);
            when(retained.activeReceiptId()).thenReturn(40L);when(retained.executionWindowNo()).thenReturn(1);when(retained.deadline()).thenReturn(NOW.plusSeconds(600));
            when(runs.findOwned(admitted.owner())).thenReturn(Optional.of(retained));when(plans.resolve(retained)).thenReturn(new FileParseFlowPlanResolver.Resolved(f.plan,false,false));
            assertThat(current.prepareProjection(context,31L,()->{throw new AssertionError("retained input must not be rebuilt");}).input()).isEqualTo(admitted.input());
            when(f.job.attempts()).thenReturn(4);
            assertThatThrownBy(()->current.prepareProjection(context,31L,()->{throw new AssertionError("stale claim cannot build inputs");})).hasMessage("FLOW_STAGE_ADMISSION_STALE");
        }
    }
    @Test void stalePhysicalClaimCannotFreezeInputOrQualifyTargets() {
        var f=fixture(21L);when(f.job.attempts()).thenReturn(4);
        assertThatThrownBy(()->admission.prepare(f.context)).hasMessage("FLOW_STAGE_ADMISSION_STALE");
        verifyNoInteractions(inputs,publication);
    }
    @Test void aCoordinatingTickReusesOriginalInputAndWindowWithoutRequalifyingHistoricalTargets() {
        var f=fixture(21L);var run=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
        when(run.owner()).thenReturn(f.owner);when(run.id()).thenReturn(60L);when(run.planDigest()).thenReturn("d".repeat(64));when(run.definition()).thenReturn(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,500L,null,null));
        var original=new FileParseFlowRuntimeRecords.Payload(io.saasforge.common.json.JsonContractSupport.strictMapper().readTree("{\"sources\":[],\"groups\":[]}"),20971520);when(run.inputPayload()).thenReturn(original);
        when(run.ownerGeneration()).thenReturn(7L);when(run.parentJobId()).thenReturn(900L);when(run.activeReceiptId()).thenReturn(40L);when(run.executionWindowNo()).thenReturn(1);when(run.deadline()).thenReturn(NOW.plusSeconds(600));
        when(runs.findOwned(f.owner)).thenReturn(Optional.of(run));when(plans.resolve(run)).thenReturn(new FileParseFlowPlanResolver.Resolved(f.plan,false,false));
        var admitted=admission.prepare(f.context);assertThat(admitted.input().input().json()).isEqualTo(original.json());
        verifyNoInteractions(inputs,publication);verify(runs,never()).adoptWindow(any(),any(),any());
    }
}
