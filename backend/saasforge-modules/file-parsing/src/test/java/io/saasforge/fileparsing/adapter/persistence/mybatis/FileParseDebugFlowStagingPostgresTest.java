package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowAttemptMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowDecisionMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowDependencyMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowItemMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowNodeMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowRunMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseDebugFlowAuthority;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowNodeRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowRunRepository;
import io.saasforge.fileparsing.application.debug.FileParseDebugStagingService;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real native File reservations/staging and actual Flow child Jobs; only object storage is controlled. */
class FileParseDebugFlowStagingPostgresTest extends FileParseDebugStagingPostgresSupport {
    @org.junit.jupiter.api.BeforeEach void clearFlowFacts() {
        jdbc.execute("truncate ocr_recognition,file_parse_debug_technical_file,file_parse_flow_dependency,file_parse_flow_item,file_parse_flow_decision,file_parse_flow_attempt,file_parse_flow_node,file_parse_flow_run");
    }
    @Test void waitingParentDoesNotOwnAChildUploadAndCancelRejectsItsLatePublication() {
        var fixture=child(); var current=fixture.authority().requireCurrent(fixture.lease());
        var system=SecurityContext.systemExecution(context(10,7).tenantContext(),context(10,7).appContext(),null,fixture.lease().executionRef());
        var service=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,fixture.authority());
        var filePort=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,service);
        var staged=tx.execute(status -> filePort.reserveFlow(system,current,FileParseDebugOutputFilePort.Role.INPUT_TEXT,"saved source".getBytes(),1024,"staging-fixture:"+fixture.lease().attemptId()));
        filePort.upload(staged,"saved source".getBytes());
        var durable=stagingRepository.find(current.debugRun().scope(),staged.fileCode(),false).orElseThrow();
        assertThat(durable.flowAttemptId()).isEqualTo(fixture.lease().attemptId());
        assertThat(durable.leaseToken()).isNull();
        assertThat(durable.asyncJobId()).isEqualTo(current.debugRun().asyncJobId());
        assertThat(durable.runCaseId()).isEqualTo(current.runCase().runCaseId());
        assertThat(durable.execution().actor().actorId()).isNull();
        assertThat(stagingRepository.find(new FileParseDebugRecords.Scope(7L,20L),staged.fileCode(),false)).isEmpty();
        assertThat(debug.cancel(current.debugRun().scope(),current.debugRun().runId(),9L,clock.instant())).isTrue();
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> filePort.complete(List.of(staged),100L))).isInstanceOf(IllegalStateException.class);
        assertThat(stagingRepository.find(current.debugRun().scope(),staged.fileCode(),false).orElseThrow().state().name()).isEqualTo("UPLOADED");
    }
    @Test void nativeFileSnapshotIsScopedAndImmutableBeforeTheStorageWrite() {
        var fixture=child(); var current=fixture.authority().requireCurrent(fixture.lease());
        var system=SecurityContext.systemExecution(context(10,7).tenantContext(),context(10,7).appContext(),null,fixture.lease().executionRef());
        var service=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,fixture.authority());
        var filePort=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,service);
        var staged=tx.execute(status -> filePort.reserveFlow(system,current,FileParseDebugOutputFilePort.Role.INPUT_TEXT,"saved source".getBytes(),1024,"staging-fixture:"+fixture.lease().attemptId()));
        var value=stagingRepository.find(current.debugRun().scope(),staged.fileCode(),false).orElseThrow();
        var snapshot=JSON.createObjectNode().put("callIdentity","actual-native-file-call").put("toolInputDigest",fixture.lease().authority().inputDigest());
        tx.executeWithoutResult(status -> stagingRepository.bindFlowOutput(value.scope(),value.id(),fixture.lease().attemptId(),snapshot));
        var saved=stagingRepository.find(value.scope(),value.id()).orElseThrow();
        assertThat(saved.flowOutputSnapshot()).isEqualTo(snapshot);
        assertThat(saved.flowOutputDigest()).isEqualTo(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(snapshot));
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> stagingRepository.bindFlowOutput(value.scope(),value.id(),
                fixture.lease().attemptId(),snapshot.deepCopy().put("changed",true)))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> jdbc.update("update file_parse_debug_staging set digest=? where id=?","b".repeat(64),value.id()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(stagingRepository.find(new FileParseDebugRecords.Scope(7L,20L),value.id())).isEmpty();
    }
    @Test void nativeFileIntentPrecedesStorageAndAStoredReturnNeverUploadsAgain() {
        var fixture=child(); var current=fixture.authority().requireCurrent(fixture.lease());
        var system=SecurityContext.systemExecution(context(10,7).tenantContext(),context(10,7).appContext(),null,fixture.lease().executionRef());
        var service=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,fixture.authority());
        var filePort=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,service);
        var operation=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall(fixture.lease(),fixture.authority(),stagingRepository,
                filePort,system,FileParseDebugOutputFilePort.Role.INPUT_TEXT,"saved source".getBytes(),1024,Map.of("sourceArtifactId","103"),"a".repeat(64),budgets(fixture));
        var plan=operation.plan("saved-source");
        long before=puts();
        org.mockito.Mockito.doAnswer(invocation -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_decision where attempt_id=? and decision_type='NATIVE_PREPARATION'",Integer.class,fixture.lease().attemptId())).isOne();
            assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_staging where flow_attempt_id=? and state='UPLOADING' and flow_output_snapshot is not null",Integer.class,fixture.lease().attemptId())).isOne();
            var request=(io.saasforge.file.port.PutObjectRequest)invocation.getArgument(0);
            objects.put(request.objectKey(),request.inputStream().readAllBytes()); return null;
        }).when(storage).putObject(org.mockito.ArgumentMatchers.any());
        var nativeCalls=nativeCalls(fixture);
        var prepared=nativeCalls.execute(fixture.lease(),plan,operation);
        assertThat(prepared).isInstanceOf(io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned.class);
        var reserved=stagingRepository.find(current.debugRun().scope(),prepared.reference().id()).orElseThrow();
        assertThat(reserved.state().name()).isEqualTo("UPLOADED");
        assertThat(reserved.flowUploadAcknowledgedAt()).isEqualTo(clock.instant());
        assertThat(reserved.flowOutputSnapshot()).isNotNull();
        assertThat(JSON.treeToValue(reserved.flowOutputSnapshot().path("nativePlan"),io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan.class)).isEqualTo(plan);
        var resources=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class);
        var inspection=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileInspection(stagingRepository,resources);
        var preparation=new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.NativePreparation(
                jdbc.queryForObject("select id from file_parse_flow_decision where attempt_id=? and decision_type='NATIVE_PREPARATION'",Long.class,fixture.lease().attemptId()),
                plan,prepared.reference(),reserved.flowOutputSnapshot().path("callIdentity").asString());
        var candidate=new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.Candidate(
                new MybatisFileParseFlowRunRepository(fixture.store()).find(fixture.lease().node().run()).orElseThrow(),
                new MybatisFileParseFlowNodeRepository(fixture.store()).find(fixture.lease().node()).orElseThrow(),
                new io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowAttemptRepository(fixture.store())
                        .find(fixture.lease().node().run(),fixture.lease().attemptId()).orElseThrow(),List.of(preparation));
        assertThat(inspection.readOnly(candidate,preparation)).isInstanceOf(io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned.class);
        org.mockito.Mockito.verifyNoInteractions(resources);
        var fresh=fixture.authority().requireCurrent(fixture.lease());
        var published=tx.execute(status -> filePort.completeFlow(fresh,prepared.reference()));
        assertThat(published.dependencyId()).isEqualTo(reserved.fileId());
        assertThat(stagingRepository.find(current.debugRun().scope(),reserved.id()).orElseThrow().state().name()).isEqualTo("PUBLISHED");
        assertThat(puts()).isEqualTo(before+1);
        assertThat(nativeCalls.execute(fixture.lease(),plan,operation)).isInstanceOf(io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned.class);
        assertThat(puts()).isEqualTo(before+1);
        assertThat(operation.dispatch(prepared.reference(),plan)).isInstanceOf(io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned.class);
        assertThat(puts()).isEqualTo(before+1);
        assertThat(debug.cancel(current.debugRun().scope(),current.debugRun().runId(),9L,clock.instant())).isTrue();
        assertThat(operation.lookup(prepared.reference(),plan)).isInstanceOf(io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned.class);
        assertThat(inspection.readOnly(candidate,preparation)).isInstanceOf(io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned.class);
        org.mockito.Mockito.verifyNoInteractions(resources);
        assertThat(puts()).isEqualTo(before+1);
        assertThatThrownBy(() -> operation.verify(prepared.reference(),"different-call",plan)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void aNewPhysicalChildPublishesTheOriginalFileWithoutRepeatingStorageIo() {
        var fixture=child();
        var lease=fixture.lease();
        var system=SecurityContext.systemExecution(context(10,7).tenantContext(),context(10,7).appContext(),null,lease.executionRef());
        var service=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,fixture.authority());
        var filePort=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,service);
        var operation=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall(lease,fixture.authority(),stagingRepository,
                filePort,system,FileParseDebugOutputFilePort.Role.INPUT_TEXT,"saved source".getBytes(),1024,Map.of("sourceArtifactId","103"),"a".repeat(64),budgets(fixture));
        long before=puts(); var calls=nativeCalls(fixture);
        var returned=calls.execute(lease,operation.plan("saved-source"),operation);
        var job=jobs.findById(7L,10L,lease.authority().childJobId()).orElseThrow();
        long version=job.versionNo();
        new io.saasforge.asynctask.core.AsyncJobResultTransitionService(clock,java.time.Duration.ZERO,
                io.saasforge.asynctask.core.AsyncHookDispatcher.noop()).apply(job,
                io.saasforge.asynctask.core.AsyncJobResult.rescheduleAt(clock.instant(),Map.of()));
        assertThat(jobs.updateIfVersionMatches(job,version)).isTrue();
        var nextJob=jobs.claimById(job.jobId(),clock.instant()).orElseThrow();
        assertThat(nextJob.attempts()).isEqualTo(2);
        var previous=lease.authority();
        var authority=new FlowExecutionAuthority(previous.ownerGeneration(),previous.flowGeneration(),previous.parentJobId(),
                previous.executionWindowNo(),previous.deadline(),nextJob.jobId(),nextJob.attempts(),previous.supervisionGeneration(),
                previous.supervisionAttempt(),previous.inputDigest(),previous.toolDigest(),previous.leaseUntil());
        var registry=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry(List.of(
                new io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool()));
        var inspection=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileInspection(stagingRepository,
                org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class));
        new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeRecoveryService(
                new io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowRecoveryRepository(fixture.store()),
                run -> new io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver.Resolved(fixture.plan(),false,false),
                registry,inspection::readOnly).recover(lease.node().run(),authority);
        var next=new MybatisFileParseFlowNodeRepository(fixture.store()).claim(lease.node(),authority,clock).orElseThrow();
        var nextFixture=new Child(next,fixture.authority(),fixture.store(),fixture.plan());
        var nextSystem=SecurityContext.systemExecution(system.tenantContext(),system.appContext(),null,next.executionRef());
        var nextOperation=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall(next,fixture.authority(),stagingRepository,
                filePort,nextSystem,FileParseDebugOutputFilePort.Role.INPUT_TEXT,"saved source".getBytes(),1024,Map.of("sourceArtifactId","103"),"a".repeat(64),budgets(nextFixture));
        var reused=calls.execute(next,nextOperation.plan("saved-source"),nextOperation);
        assertThat(reused.reference().use()).isEqualTo(FileParseFlowRuntimeRecords.NativeUse.REUSE);
        assertThat(reused.reference().id()).isEqualTo(returned.reference().id());
        assertThatThrownBy(() -> tx.execute(status -> filePort.completeFlow(fixture.authority().requireCurrent(lease),returned.reference())))
                .isInstanceOf(IllegalStateException.class);
        var published=tx.execute(status -> filePort.completeFlow(fixture.authority().requireCurrent(next),reused.reference()));
        var fact=stagingRepository.find(new FileParseDebugRecords.Scope(7L,10L),reused.reference().id()).orElseThrow();
        assertThat(published.dependencyId()).isEqualTo(fact.fileId());
        assertThat(fact.flowAttemptId()).isEqualTo(lease.attemptId());
        assertThat(fact.state().name()).isEqualTo("PUBLISHED");
        assertThat(puts()).isEqualTo(before+1);
    }
    @Test void flowTechnicalFactAndPinsRequireTheCurrentChildAndOriginalPublishedFile() {
        var fixture=child(); var owner=fixture.authority().requireCurrent(fixture.lease());
        var system=SecurityContext.systemExecution(context(10,7).tenantContext(),context(10,7).appContext(),null,fixture.lease().executionRef());
        var service=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,fixture.authority());
        var port=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,service);
        var metadata=new io.saasforge.fileparsing.core.debug.FileParseDebugFlowFileMetadata(103L,artifacts.findById(7L,10L,100L,103L).orElseThrow().checksumSha256(),
                null,null,0,null,Map.of("projection","native-text"));
        var operation=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall(fixture.lease(),fixture.authority(),stagingRepository,
                port,system,FileParseDebugOutputFilePort.Role.INPUT_TEXT,"saved source".getBytes(),1024,
                JSON.convertValue(metadata,new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}),"a".repeat(64),budgets(fixture));
        var returned=nativeCalls(fixture).execute(fixture.lease(),operation.plan("saved-source"),operation);
        var publisher=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFilePublication(fixture.authority(),debug,port,sourceAccess(fixture),new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeRawSources(java.util.Optional.empty(),java.util.Optional.empty()),tx,clock);
        var published=publisher.publish(fixture.lease(),returned.reference());
        assertThat(published.flowAttemptId()).isEqualTo(fixture.lease().attemptId());
        assertThat(debug.findTechnicalFile(owner.debugRun().scope(),800L,802L,published.id())).contains(published);
        assertThat(debug.findTechnicalFile(new FileParseDebugRecords.Scope(7L,20L),800L,802L,published.id())).isEmpty();
        assertThat(debug.findTechnicalFile(owner.debugRun().scope(),800L,803L,published.id())).isEmpty();
        assertThat(debug.findTechnicalFile(owner.debugRun().scope(),801L,802L,published.id())).isEmpty();
        assertThat(published.side().name()).isEqualTo(owner.owner().side().name());
        assertThat(published.planDigest()).isEqualTo(owner.owner().sidePlanDigest());
        assertThat(published.rootCode()).isEqualTo(owner.owner().rootCode());
        assertThat(debug.pinnedDependencies(owner.debugRun().scope(),FileParseDebugRecords.OwnerType.RUN,owner.debugRun().runId()))
                .contains(published.dependency());
        assertThat(publisher.publish(fixture.lease(),returned.reference())).isEqualTo(published);
        assertThat(jdbc.queryForObject("select output_bytes from file_parse_debug_run where id=800",Long.class)).isEqualTo(published.sizeBytes());
        assertThat(jdbc.queryForObject("select output_bytes from file_parse_debug_run_case where id=802",Long.class)).isEqualTo(published.sizeBytes());
        assertThat(debug.technicalFiles(new FileParseDebugRecords.Scope(7L,20L),800L,802L)).isEmpty();
        assertThatThrownBy(() -> jdbc.update("update file_parse_debug_technical_file set digest=? where id=?","b".repeat(64),published.id()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        debug.cancel(owner.debugRun().scope(),owner.debugRun().runId(),9L,clock.instant());
        assertThatThrownBy(() -> publisher.publish(fixture.lease(),returned.reference())).isInstanceOf(IllegalStateException.class);
        assertThat(debug.technicalFiles(owner.debugRun().scope(),owner.debugRun().runId(),owner.runCase().runCaseId())).containsExactly(published);
    }
    @Test void retainedFileProofUsesTheOriginalNativeOwnerWithoutRequiringItsCancelledLease() {
        var fixture=child();var lease=fixture.lease();var owner=fixture.authority().requireCurrent(lease);
        var system=SecurityContext.systemExecution(context(10,7).tenantContext(),context(10,7).appContext(),null,lease.executionRef());
        var staging=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,fixture.authority());
        var port=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,staging);
        var metadata=new io.saasforge.fileparsing.core.debug.FileParseDebugFlowFileMetadata(103L,
                artifacts.findById(7L,10L,100L,103L).orElseThrow().checksumSha256(),null,null,0,null,Map.of());
        var operation=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall(lease,fixture.authority(),stagingRepository,
                port,system,FileParseDebugOutputFilePort.Role.INPUT_TEXT,"saved source".getBytes(),1024,
                JSON.convertValue(metadata,new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}),"a".repeat(64),budgets(fixture));
        var returned=nativeCalls(fixture).execute(lease,operation.plan("saved-source"),operation);
        var raw=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeRawSources(java.util.Optional.empty(),java.util.Optional.empty());
        var publisher=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFilePublication(fixture.authority(),debug,port,sourceAccess(fixture),raw,tx,clock);
        var file=publisher.publish(lease,returned.reference());var uploads=puts();
        assertThat(debug.cancel(owner.debugRun().scope(),800L,9L,clock.instant())).isTrue();
        var resources=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class);
        var inspection=new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry(List.of(
                new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileInspection(stagingRepository,resources)));
        var proofs=new io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowProofRepository(fixture.store(),(run,attempt,result) -> null);
        var verifier=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof(debug,stagingRepository,proofs,inspection,raw);
        var proven=verifier.verify(file);
        var reuse=new io.saasforge.fileparsing.application.debug.FileParseDebugReuseService(debug,jobs,outputService(),caseSource,debugFiles,debugFiles,clock,
                new io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugInflightCallLookup(aiInvocations));
        var prepared=reuse.prepare(context(10,7),800L,1024);
        tx.executeWithoutResult(status -> {
            var old=debug.findRun(owner.debugRun().scope(),800L).orElseThrow();
            var resumed=new FileParseDebugRecords.Run(900L,old.scope(),old.mode(),FileParseDebugRecords.RunState.PENDING,"retained-resume",
                    old.frozenDigest(),old.frozenDefinition(),9L,901L,800L,1,0,1,0,0,0,0,0,NOW,NOW.plusSeconds(600),null,null,null);
            jobs.insert(io.saasforge.asynctask.core.AsyncJob.create(new io.saasforge.asynctask.core.SubmitAsyncJobCommand(7L,10L,
                    "file-parsing.debug","FILE_PARSE_DEBUG_RUN","900",Map.of("runId","900","frozenDigest",resumed.frozenDigest(),"mediaIdentityContractVersion",1),3,
                    "retained-resume-job",io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,java.time.Duration.ofMinutes(10)),
                    901L,new io.saasforge.asynctask.core.AsyncJobRequester(io.saasforge.security.PrincipalType.SYS_USER,9L),null,NOW));
            debug.insertRun(resumed);reuse.admit(context(10,7),prepared,900L,List.of(902L));
        });
        jobs.claimById(901L,NOW).orElseThrow();
        var newCase=debug.claimCase(owner.debugRun().scope(),900L,902L,0,NOW,NOW.plusSeconds(60)).orElseThrow();
        var execution=new io.saasforge.fileparsing.application.debug.FileParseDebugExecution(owner.debugRun().scope(),900L,902L,901L,0,
                newCase.attempt(),newCase.runCase().leaseToken(),1);
        var ready=readyChild(new io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool(),execution,"root");
        var access=sourceAccess(ready.authority());var preflight=access.preparePreclaim(ready.node(),ready.job());
        var next=new MybatisFileParseFlowNodeRepository(ready.store()).claim(ready.node(),ready.claimAuthority(),clock).orElseThrow();
        var binding=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileReuse(ready.authority(),debug,port,access,verifier,
                new io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowDecisionRepository(ready.store()),
                new io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowDependencyRepository(ready.store()),tx,clock);
        var original=preflight.source().artifacts().stream().filter(value -> value.artifactId().equals(file.sourceArtifactId())).findFirst().orElseThrow();
        var source=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources.Source(original,file,null,null,null);
        var receipt=binding.bind(next,preflight,source);
        assertThat(receipt.type()).isEqualTo(FileParseFlowRuntimeRecords.DecisionType.REUSE);
        assertThat(receipt.originalAttemptId()).isEqualTo(lease.attemptId());assertThat(receipt.reuseSourceDecisionId()).isEqualTo(proven.preparation().decisionId());
        assertThat(binding.bind(next,preflight,source)).isEqualTo(receipt);
        var snapshot=new io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowProofRepository(ready.store(),(run,attempt,result) -> null)
                .read(ready.authority().requireCurrent(next).owner(),next.node().run());
        assertThat(binding.verify(snapshot,receipt)).anyMatch(value -> value.kind().equals("DEBUG_TECHNICAL_FILE") && value.referenceId().equals(file.id()));
        var actualNode=snapshot.facts().nodes().values().stream().map(value -> value.node()).filter(value -> value.id().equals(next.node().nodeId())).findFirst().orElseThrow();
        var actualInput=new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowToolPreparation()
                .resolveAccepted(snapshot.run(),ready.plan(),snapshot.facts(),actualNode,snapshot.attempts().getFirst()).input();
        assertThat(verifier.verifyInput(file,ready.plan(),snapshot.run(),actualNode,actualInput).attempt().id()).isEqualTo(lease.attemptId());
        var changedValues=new java.util.LinkedHashMap<String,Object>(actualInput.values());changedValues.put("extra","not the original input");
        assertThatThrownBy(() -> verifier.verifyInput(file,ready.plan(),snapshot.run(),actualNode,
                new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(changedValues,actualInput.parameters(),actualInput.artifacts())))
                .hasMessage("DEBUG_FLOW_REUSE_INPUT_CHANGED");
        var missing=new io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository.Snapshot(snapshot.run(),snapshot.facts(),snapshot.attempts(),snapshot.decisions(),List.of());
        assertThatThrownBy(() -> binding.verify(missing,receipt)).hasMessage("DEBUG_RETAINED_FILE_REUSE_INVALID");
        var wrong=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(receipt);
        ((tools.jackson.databind.node.ObjectNode)wrong.path("evidence").path("json").path("file")).put("side","BASELINE");
        wrong.put("evidenceDigest",io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(wrong.path("evidence").path("json")));
        var forged=JSON.treeToValue(wrong,FileParseFlowRuntimeRecords.DecisionSnapshot.class);
        assertThatThrownBy(() -> binding.verify(snapshot,forged)).hasMessage("DEBUG_RETAINED_FILE_REUSE_INVALID");
        assertThat(debug.technicalFiles(owner.debugRun().scope(),900L,902L)).isEmpty();
        var derivedMetadata=new io.saasforge.fileparsing.core.debug.FileParseDebugFlowFileMetadata(file.sourceArtifactId(),file.digest(),file.id(),null,0,null,Map.of());
        var nextSystem=SecurityContext.systemExecution(context(10,7).tenantContext(),context(10,7).appContext(),null,next.executionRef());
        var nextFixture=new Child(next,ready.authority(),ready.store(),ready.plan());
        var derivedOperation=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall(next,ready.authority(),stagingRepository,port,nextSystem,
                FileParseDebugOutputFilePort.Role.INPUT_TEXT,"derived text".getBytes(),1024,
                JSON.convertValue(derivedMetadata,new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}),"a".repeat(64),budgets(nextFixture));
        var nextReturned=nativeCalls(nextFixture).execute(next,derivedOperation.plan("derived-source"),derivedOperation);
        var unqualified=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFilePublication(ready.authority(),debug,port,access,raw,tx,clock);
        assertThatThrownBy(() -> unqualified.publish(next,nextReturned.reference())).hasMessage("DEBUG_REUSE_PROOF_UNAVAILABLE");
        var qualified=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFilePublication(ready.authority(),debug,port,access,raw,tx,clock,verifier);
        var derived=qualified.publish(next,nextReturned.reference());
        assertThat(derived.runId()).isEqualTo(900L);assertThat(derived.runCaseId()).isEqualTo(902L);
        assertThat(derived.parentTechnicalFileId()).isEqualTo(file.id());assertThat(derived.inputDigest()).isEqualTo(file.digest());
        assertThat(debug.findRun(owner.debugRun().scope(),900L).orElseThrow().outputBytes()).isEqualTo(file.sizeBytes()+derived.sizeBytes());
        debug.cancel(owner.debugRun().scope(),900L,9L,NOW);
        assertThatThrownBy(() -> binding.bind(next,preflight,source)).isInstanceOf(IllegalStateException.class);
        assertThat(binding.verify(snapshot,receipt)).hasSize(5);
        assertThat(snapshot.dependencies()).anyMatch(value -> value.referenceKind().equals("FLOW_ATTEMPT") && value.referenceId().equals(lease.attemptId()));
        assertThat(snapshot.attempts().getFirst().nativeReference()).isNull();
        assertThat(debug.findTechnicalFile(owner.debugRun().scope(),800L,802L,file.id())).contains(file);
        assertThat(debug.technicalFiles(owner.debugRun().scope(),900L,902L)).containsExactly(derived);
        assertThat(proven.producer().id()).isEqualTo(lease.attemptId());
        assertThat(proven.preparation().reference()).isEqualTo(returned.reference());
        assertThat(puts()).isEqualTo(uploads+1);org.mockito.Mockito.verifyNoInteractions(resources);
        var unknown=new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry(List.of());
        assertThatThrownBy(() -> new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof(debug,stagingRepository,proofs,unknown,raw).verify(file))
                .hasMessage("FLOW_NATIVE_PROOF_INVALID");
    }
    @Test void anOcrRawFileWithoutTheActualNativeReturnCannotBecomeATechnicalFact() {
        var fixture=child(); var owner=fixture.authority().requireCurrent(fixture.lease());
        var system=SecurityContext.systemExecution(context(10,7).tenantContext(),context(10,7).appContext(),null,fixture.lease().executionRef());
        var service=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,fixture.authority());
        var port=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,service);
        var metadata=new io.saasforge.fileparsing.core.debug.FileParseDebugFlowFileMetadata(103L,
                artifacts.findById(7L,10L,100L,103L).orElseThrow().checksumSha256(),null,null,0,null,Map.of());
        var operation=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall(fixture.lease(),fixture.authority(),stagingRepository,
                port,system,FileParseDebugOutputFilePort.Role.OCR_RAW,"{}".getBytes(),1024,
                JSON.convertValue(metadata,new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}),"a".repeat(64),budgets(fixture));
        var returned=nativeCalls(fixture).execute(fixture.lease(),operation.plan("ocr-raw"),operation);
        var publisher=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFilePublication(fixture.authority(),debug,port,sourceAccess(fixture),new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeRawSources(java.util.Optional.empty(),java.util.Optional.empty()),tx,clock);
        assertThatThrownBy(() -> publisher.publish(fixture.lease(),returned.reference())).isInstanceOf(IllegalStateException.class)
                .hasMessage("DEBUG_FLOW_RAW_NATIVE_RETURN_REQUIRED");
        assertThat(stagingRepository.find(owner.debugRun().scope(),returned.reference().id()).orElseThrow().state().name()).isEqualTo("UPLOADED");
        assertThat(debug.technicalFiles(owner.debugRun().scope(),800L,802L)).isEmpty();
        assertThat(jdbc.queryForObject("select output_bytes from file_parse_debug_run where id=800",Long.class)).isZero();
    }
    @Test void actualNativeOcrReturnIsRequiredForThePublishedRawFileAndItsBody() {
        var fixture=child(new io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool(),FileParseDebugRecords.Mode.PARSE_COMPARE);
        var lease=fixture.lease(); var current=fixture.authority().requireCurrent(lease);
        var config=new com.baomidou.mybatisplus.core.MybatisConfiguration(); config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new org.apache.ibatis.mapping.Environment("flow-native-ocr",new org.mybatis.spring.transaction.SpringManagedTransactionFactory(),jdbc.getDataSource()));
        config.addMapper(io.saasforge.ocr.adapter.persistence.mybatis.OcrRecognitionMapper.class);
        var sql=new org.mybatis.spring.SqlSessionTemplate(new com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder().build(config));
        var repo=new io.saasforge.ocr.adapter.persistence.mybatis.JdbcOcrNativeRecognitionRepository(jdbc,tx,JSON,ids::incrementAndGet,clock,
                new io.saasforge.ocr.adapter.persistence.mybatis.MybatisPlusOcrRecognitionRepository(sql.getMapper(io.saasforge.ocr.adapter.persistence.mybatis.OcrRecognitionMapper.class)));
        var target=new io.saasforge.ocr.domain.OcrNativeRecognitionCall.Target(io.saasforge.ocr.domain.OcrRecognitionType.GENERAL_TEXT,
                new io.saasforge.ocr.domain.OcrExecutionProfile(10L,"fixture","1","local",Map.of(),null),"a".repeat(64));
        var source=artifacts.findById(7L,10L,100L,101L).orElseThrow();
        var raw=new io.saasforge.ocr.domain.OcrProviderResult("controlled-return","text",List.of(),
                List.of(new io.saasforge.ocr.domain.OcrTextBlock("actual returned text",0.9)),List.of(),List.of());
        var synchronous=org.mockito.Mockito.mock(io.saasforge.ocr.application.SynchronousOcrRecognitionService.class);
        org.mockito.Mockito.when(synchronous.recognize(org.mockito.ArgumentMatchers.any(io.saasforge.ocr.application.SynchronousOcrCommand.class))).thenReturn(raw);
        var nativeOcr=new io.saasforge.fileparsing.adapter.toolflow.extract.NativeOcrCall(lease,
                new io.saasforge.ocr.domain.OcrNativeRecognitionCall.Source(source.fileCode(),source.checksumSha256(),"image/png",1,1),target,
                new io.saasforge.asynctask.core.AsyncJobRequester(io.saasforge.security.PrincipalType.SYS_USER,current.debugRun().requestedBy()),
                repo,new io.saasforge.ocr.application.NativeOcrRecognitionService(repo,synchronous),() -> fixture.authority().requireCurrent(lease),
                () -> new io.saasforge.ocr.application.SynchronousOcrCommand(target.recognitionType(),java.net.URI.create("https://controlled.invalid/page"),
                        "page.png","image/png",1,1,"local",target.executionProfile()));
        var calls=nativeCalls(fixture);
        var providerReturn=calls.execute(lease,new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan("OCR_RECOGNITION",
                "fixture","1",target.bindingDigest(),lease.authority().inputDigest(),"ocr",1,lease.authority().leaseUntil()),nativeOcr);
        assertThat(providerReturn).isInstanceOf(io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned.class);
        var system=SecurityContext.systemExecution(context(10,7).tenantContext(),context(10,7).appContext(),null,lease.executionRef());
        var staging=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,fixture.authority());
        var port=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,staging);
        var metadata=new io.saasforge.fileparsing.core.debug.FileParseDebugFlowFileMetadata(source.artifactId(),source.checksumSha256(),null,null,0,
                providerReturn.reference(),Map.of());
        var operation=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall(lease,fixture.authority(),stagingRepository,port,system,
                FileParseDebugOutputFilePort.Role.OCR_RAW,io.saasforge.common.json.JsonContractSupport.canonicalJson(JSON.valueToTree(raw)).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                1024,JSON.convertValue(metadata,new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}),"a".repeat(64),budgets(fixture));
        var returned=calls.execute(lease,operation.plan("ocr-raw"),operation);
        var publisher=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFilePublication(fixture.authority(),debug,port,sourceAccess(fixture),
                new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeRawSources(java.util.Optional.of(repo),java.util.Optional.empty()),tx,clock);
        var published=publisher.publish(lease,returned.reference());
        assertThat(published.role()).isEqualTo(FileParseDebugOutputFilePort.Role.OCR_RAW);
        assertThat(published.flowAttemptId()).isEqualTo(lease.attemptId());
        assertThat(jdbc.queryForObject("select async_job_id from ocr_recognition where id=?",Long.class,providerReturn.reference().id())).isNull();
        var forgedBody=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall(lease,fixture.authority(),stagingRepository,port,system,
                FileParseDebugOutputFilePort.Role.OCR_RAW,"{}".getBytes(),1024,
                JSON.convertValue(metadata,new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}),"a".repeat(64),budgets(fixture));
        var forged=calls.execute(lease,forgedBody.plan("other-output"),forgedBody);
        assertThatThrownBy(() -> publisher.publish(lease,forged.reference())).hasMessage("DEBUG_FLOW_RAW_BODY_DRIFT");
        assertThat(debug.technicalFiles(current.debugRun().scope(),800L,802L)).containsExactly(published);
        org.mockito.Mockito.verify(synchronous).recognize(org.mockito.ArgumentMatchers.any(io.saasforge.ocr.application.SynchronousOcrCommand.class));
    }
    @Test void publishedTechnicalFilesCannotClaimAnUnselectedRootFromTheSameCase() {
        var fixture=child(new io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool(),FileParseDebugRecords.Mode.RULE_REPLAY,"other-root");
        var lease=fixture.lease();
        var system=SecurityContext.systemExecution(context(10,7).tenantContext(),context(10,7).appContext(),null,lease.executionRef());
        var staging=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,fixture.authority());
        var port=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,staging);
        var metadata=new io.saasforge.fileparsing.core.debug.FileParseDebugFlowFileMetadata(103L,
                artifacts.findById(7L,10L,100L,103L).orElseThrow().checksumSha256(),null,null,0,null,Map.of());
        var operation=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall(lease,fixture.authority(),stagingRepository,port,system,
                FileParseDebugOutputFilePort.Role.INPUT_TEXT,"saved source".getBytes(),1024,
                JSON.convertValue(metadata,new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}),"a".repeat(64),budgets(fixture));
        var returned=nativeCalls(fixture).execute(lease,operation.plan("source"),operation);
        var publisher=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFilePublication(fixture.authority(),debug,port,sourceAccess(fixture),
                new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeRawSources(java.util.Optional.empty(),java.util.Optional.empty()),tx,clock);
        assertThatThrownBy(() -> publisher.publish(lease,returned.reference())).hasMessage("DEBUG_FLOW_FILE_ROOT_MISMATCH");
        assertThat(debug.technicalFiles(new FileParseDebugRecords.Scope(7L,10L),800L,802L)).isEmpty();
    }
    @Test void actualParentWorkerUsesPersistedFlowSupervisionAndNeverReclaimsTheWaitingCase() {
        var fixture=child();var scope=new FileParseDebugRecords.Scope(7L,10L);
        var supervision=debug.flowSupervision(scope,800L,802L).orElseThrow();
        var parent=jobs.claimById(801L,clock.instant()).orElseThrow();assertThat(parent.attempts()).isEqualTo(3);
        var coordinator=org.mockito.Mockito.mock(io.saasforge.fileparsing.application.debug.FileParseDebugFlowCoordinator.class);
        org.mockito.Mockito.when(coordinator.advance(supervision,parent)).thenReturn(new io.saasforge.fileparsing.application.debug.FileParseDebugFlowCoordinator.Waiting(supervision,clock.instant().plusSeconds(2),"NODES"));
        var replay=org.mockito.Mockito.mock(io.saasforge.fileparsing.application.debug.FileParseRuleReplayService.class);
        var compare=org.mockito.Mockito.mock(io.saasforge.fileparsing.application.debug.FileParseDebugCompareService.class);
        var output=org.mockito.Mockito.mock(io.saasforge.fileparsing.application.debug.FileParseDebugOutputService.class);
        var evaluation=org.mockito.Mockito.mock(io.saasforge.fileparsing.application.debug.FileParseDebugEvaluation.class);
        var worker=new io.saasforge.fileparsing.application.debug.FileParseDebugRunExecutor(debug,jobs,
                new io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner(debug,jobs,clock),replay,compare,output,evaluation,tx,JSON,clock)
                .withFlowExecution(coordinator,(lease,actualParent) -> {throw new AssertionError("undrained Flow cannot finalize");});
        org.mockito.Mockito.clearInvocations(storage);
        var result=worker.execute(parent);
        assertThat(result.nextRunAt()).isEqualTo(clock.instant().plusSeconds(2));assertThat(result.preserveRetryBudget()).isTrue();
        assertThat(result.resultPayload()).containsEntry("reason","FLOW_NODES");
        assertThat(debug.flowSupervision(scope,800L,802L)).contains(supervision);
        assertThat(debug.pageRunCases(scope,800L,0,100).getFirst().attempt()).isOne();
        assertThat(debug.pageRunCases(scope,800L,0,100).getFirst().leaseToken()).isNull();
        assertThat(fixture.authority().requireCurrent(fixture.lease()).runCase().attempt()).isOne();
        org.mockito.Mockito.verify(coordinator).advance(supervision,parent);
        org.mockito.Mockito.verifyNoInteractions(replay,compare,output,evaluation,storage);
    }
    /** Coordination protocol only: child acceptance is controlled; final Golden source/output proof is a later boundary. */
    @Test void parentCoordinatorDrainsAChildFrontierBeforeGrantingActualFinalizeLease() {
        var fixture=child(); var lease=fixture.lease();
        var scope=new FileParseDebugRecords.Scope(7L,10L);
        var supervision=debug.flowSupervision(scope,800L,802L).orElseThrow();
        var parent=jobs.claimById(801L,clock.instant()).orElseThrow();
        assertThat(parent.attempts()).isEqualTo(3);
        var runtime=new io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowRuntimeRepository(fixture.store(),
                (flow,node) -> {throw new AssertionError("frontier already has its actual child Job");},
                (flow,node,source) -> {throw new AssertionError("no manifest in this frontier");},(flow,attempt,result) -> null);
        var registry=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry(
                io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionTools.defaults());
        io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver plans=flow ->
                new io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver.Resolved(fixture.plan(),false,false);
        var recovery=new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeRecoveryService(
                new io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowRecoveryRepository(fixture.store()),plans,registry,
                (candidate,preparation) -> {throw new AssertionError("no provider effects in this controlled frontier");});
        var engine=new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService(
                new MybatisFileParseFlowRunRepository(fixture.store()),runtime,plans,
                org.mockito.Mockito.mock(io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter.class),
                new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowReducer(),clock,recovery);
        var owners=new io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner(debug,jobs,clock);
        var coordinator=new io.saasforge.fileparsing.application.debug.FileParseDebugFlowCoordinator(debug,owners,
                new MybatisFileParseFlowRunRepository(fixture.store()),engine,clock);
        assertThat(coordinator.advance(supervision,parent)).isInstanceOf(io.saasforge.fileparsing.application.debug.FileParseDebugFlowCoordinator.Waiting.class);
        assertThat(debug.pageRunCases(scope,800L,0,100).getFirst().attempt()).isOne();
        assertThat(debug.pageRunCases(scope,800L,0,100).getFirst().leaseToken()).isNull();
        assertThat(new io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowAttemptRepository(fixture.store())
                .accept(lease,io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.success(JSON.createObjectNode())).accepted()).isTrue();
        var ready=(io.saasforge.fileparsing.application.debug.FileParseDebugFlowCoordinator.Ready)coordinator.advance(supervision,parent);
        var actual=ready.finalizeLease();
        assertThat(actual.parentJobAttempt()).isEqualTo(3);
        assertThat(actual.lease().attempt()).isOne();
        assertThat(actual.lease().runCase().leaseToken()).isNotBlank();
        var execution=new io.saasforge.fileparsing.application.debug.FileParseDebugExecution(scope,800L,802L,801L,
                actual.lease().generation(),actual.lease().attempt(),actual.lease().runCase().leaseToken(),actual.parentJobAttempt());
        assertThat(owners.requireActive(execution).runId()).isEqualTo(800L);
        assertThat(jdbc.queryForObject("select active_receipt_id from file_parse_flow_run where id=?",Long.class,lease.node().run().runId())).isNull();
        var running=jobs.findById(7L,10L,801L).orElseThrow();long version=running.versionNo();
        new io.saasforge.asynctask.core.AsyncJobResultTransitionService(clock,java.time.Duration.ZERO,io.saasforge.asynctask.core.AsyncHookDispatcher.noop())
                .apply(running,io.saasforge.asynctask.core.AsyncJobResult.rescheduleAtPreservingRetryBudget(clock.instant(),Map.of()));
        assertThat(jobs.updateIfVersionMatches(running,version)).isTrue();
        var next=jobs.claimById(801L,clock.instant()).orElseThrow();assertThat(next.attempts()).isEqualTo(4);
        assertThat(debug.claimCase(scope,800L,802L,supervision.generation(),clock.instant(),supervision.deadline(),next.attempts())).isEmpty();
        assertThat(debug.flowSupervision(scope,800L,802L)).contains(supervision);
        var recovered=(io.saasforge.fileparsing.application.debug.FileParseDebugFlowCoordinator.Ready)coordinator.advance(supervision,next);
        assertThat(recovered.finalizeLease().parentJobAttempt()).isEqualTo(4);assertThat(recovered.finalizeLease().lease().attempt()).isOne();
        assertThat(recovered.finalizeLease().lease().runCase().leaseToken()).isNotEqualTo(actual.lease().runCase().leaseToken());
        assertThatThrownBy(() -> owners.requireActive(execution)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> debug.resumeCaseFlow(supervision,next,clock.instant())).hasMessage("DEBUG_FLOW_FINALIZE_FENCE_CHANGED");
    }
    @Test void preclaimAuthorityUsesOnlyActualReadyChildFactsAndDoesNotInventALogicalAttempt() {
        var ready=readyChild(new io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool(),FileParseDebugRecords.Mode.RULE_REPLAY,"root");
        var before=puts();
        var actual=ready.authority().requirePreclaim(ready.node(),ready.job());
        assertThat(actual.node().currentAttempt()).isZero();
        assertThat(actual.jobId()).isEqualTo(ready.job().jobId());
        assertThat(actual.jobAttempt()).isOne();
        assertThat(actual.executionRef()).isEqualTo("async-job:"+ready.job().jobId()+"/attempt:1");
        assertThat(actual.runCase().state()).isEqualTo(FileParseDebugRecords.CaseState.WAITING_NODES);
        assertThat(actual.runCase().leaseToken()).isNull();
        assertThat(actual.flowRun().activeReceiptId()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_attempt",Integer.class)).isZero();
        assertThat(puts()).isEqualTo(before);
        var foreign=new FlowNodeRef(new FileParseFlowRunRef(new FileParseFlowScope(7L,20L),ready.node().run().runId()),ready.node().nodeId());
        assertThatThrownBy(() -> ready.authority().requirePreclaim(foreign,ready.job())).hasMessage("DEBUG_FLOW_PRECLAIM_STALE");
        var captured=ready.job();
        var job=jobs.findById(7L,10L,captured.jobId()).orElseThrow(); long version=job.versionNo();
        new io.saasforge.asynctask.core.AsyncJobResultTransitionService(clock,java.time.Duration.ZERO,
                io.saasforge.asynctask.core.AsyncHookDispatcher.noop()).apply(job,
                io.saasforge.asynctask.core.AsyncJobResult.rescheduleAt(clock.instant(),Map.of()));
        assertThat(jobs.updateIfVersionMatches(job,version)).isTrue();
        var next=jobs.claimById(job.jobId(),clock.instant()).orElseThrow();
        assertThatThrownBy(() -> ready.authority().requirePreclaim(ready.node(),captured)).hasMessage("DEBUG_FLOW_PRECLAIM_STALE");
        assertThat(ready.authority().requirePreclaim(ready.node(),next).jobAttempt()).isEqualTo(2);
        debug.cancel(actual.debugRun().scope(),actual.debugRun().runId(),9L,clock.instant());
        assertThatThrownBy(() -> ready.authority().requirePreclaim(ready.node(),next)).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_attempt",Integer.class)).isZero();
    }
    @Test void preclaimSourceMetadataNeverDownloadsBodiesAndSourceDeletionStopsBeforeClaim() {
        var ready=readyChild(new io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool(),FileParseDebugRecords.Mode.RULE_REPLAY,"root");
        var access=sourceAccess(ready.authority());
        org.mockito.Mockito.clearInvocations(storage);
        var material=access.preparePreclaim(ready.node(),ready.job());
        assertThat(material.current().node().currentAttempt()).isZero();
        assertThat(material.source().artifacts()).extracting(io.saasforge.fileparsing.core.workspace.FileParseArtifact::artifactId).contains(101L,103L);
        assertThat(material.requester().actor().actorId()).isEqualTo(9L);
        org.mockito.Mockito.verifyNoInteractions(storage);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_attempt",Integer.class)).isZero();
        jdbc.update("update file_asset set deleted_at=? where tenant_id=7 and id=?",java.sql.Timestamp.from(clock.instant()),fileRepository.findAssetByCode(7L,"image").orElseThrow().fileId());
        assertThatThrownBy(() -> access.preparePreclaim(ready.node(),ready.job())).isInstanceOf(RuntimeException.class);
        org.mockito.Mockito.verifyNoInteractions(storage);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_attempt",Integer.class)).isZero();
    }
    @Test void claimedFileWriterUsesTheRealNativeFileLedgerAndPublication() {
        var ready=readyChild(new io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool(),FileParseDebugRecords.Mode.RULE_REPLAY,"root");
        var access=sourceAccess(ready.authority()); var material=access.preparePreclaim(ready.node(),ready.job());
        var lease=new MybatisFileParseFlowNodeRepository(ready.store()).claim(ready.node(),ready.claimAuthority(),clock).orElseThrow();
        var fixture=new Child(lease,ready.authority(),ready.store(),ready.plan());
        var current=ready.authority().requireCurrent(lease);
        var owners=org.mockito.Mockito.mock(io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter.class);
        org.mockito.Mockito.when(owners.requireFlowChild(lease)).thenReturn(current);
        var staging=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,ready.authority());
        var port=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,staging);
        var publisher=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFilePublication(ready.authority(),debug,port,access,
                new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeRawSources(java.util.Optional.empty(),java.util.Optional.empty()),tx,clock);
        var writer=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFileWriter(owners,ready.authority(),stagingRepository,port,nativeCalls(fixture),
                publisher,budgets(fixture),(deadline,dispatch) -> dispatch.get(),"a".repeat(64));
        var original=material.source().artifacts().stream().filter(value -> value.artifactId().equals(103L)).findFirst().orElseThrow();
        var source=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources.Source(original,null,null,null,null);
        long before=puts();
        var published=writer.store(lease,material,source,FileParseDebugOutputFilePort.Role.INPUT_TEXT,"native-text","saved source".getBytes(),1024,null,0,null,Map.of());
        assertThat(published.flowAttemptId()).isEqualTo(lease.attemptId());
        assertThat(debug.findTechnicalFile(current.debugRun().scope(),800L,802L,published.id())).contains(published);
        assertThat(published.executionReference()).isEqualTo(lease.executionRef());
        assertThat(puts()).isEqualTo(before+1);
        assertThat(writer.store(lease,material,source,FileParseDebugOutputFilePort.Role.INPUT_TEXT,"native-text","saved source".getBytes(),1024,null,0,null,Map.of()))
                .isEqualTo(published);
        assertThat(puts()).isEqualTo(before+1);
        var side=FileParseDebugPlan.frozenCase(current.debugRun(),current.runCase(),material.revision()).plans().getFirst();
        var stage=side.target().definition().stages().stream().filter(value -> value.stageCode()==FileParseStageCode.EXTRACT).findFirst().orElseThrow();
        var call=new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.Call("extract",List.of(103L),stage,null,JSON.createObjectNode(),List.of());
        var root=new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.Root("root",null,null,List.of(103L),List.of(),List.of(),List.of(call));
        var selected=new io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter.Selected(material.revision(),side,root,material.targets());
        var resolver=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources(debug,port);
        var reader=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolReader(owners,access,resolver,port);
        var originalBody=reader.read(lease,material,selected,source.reference(),1024).bytes();
        assertThat(io.saasforge.common.crypto.Sha256Digests.bytes(originalBody)).isEqualTo(original.checksumSha256());
        var reference=Map.<String,Object>of("debugTechnicalFileId",published.id().toString(),"checksumSha256",published.digest());
        assertThat(reader.read(lease,material,selected,reference,1024).bytes()).isEqualTo("saved source".getBytes());
        org.mockito.Mockito.clearInvocations(storage);
        assertThat(debug.cancel(current.debugRun().scope(),800L,9L,clock.instant())).isTrue();
        assertThatThrownBy(() -> reader.read(lease,material,selected,reference,1024)).isInstanceOf(IllegalStateException.class);
        org.mockito.Mockito.verifyNoInteractions(storage);
    }
    @Test void actualImageToolAdmitsCpuBeforeClaimAndPublishesThroughNativeDebugFiles() {
        var tool=new io.saasforge.fileparsing.adapter.toolflow.preprocess.ImageNormalizeTool();
        var originalDefinition=target.definition();var declaredStages=new java.util.ArrayList<>(originalDefinition.stages());
        declaredStages.add(new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(FileParseStageCode.PREPROCESS,
                io.saasforge.fileparsing.adapter.capability.BuiltinDocumentPreprocessProcessor.PROCESSOR_CODE,
                io.saasforge.fileparsing.adapter.capability.BuiltinDocumentPreprocessProcessor.PROCESSOR_VERSION,"IN_PROCESS",1,false,Map.of()));
        var definition=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition(10L,"native-fixture","Native fixture",1,"handler",
                originalDefinition.inputPolicy(),declaredStages,originalDefinition.outputSchema(),originalDefinition.qualityPolicy(),originalDefinition.reviewPolicy(),originalDefinition.retentionPolicy());
        var version=new io.saasforge.fileparsing.core.profile.FileParseProfileVersion(41L,40L,10L,"native-fixture",1,"handler",
                io.saasforge.fileparsing.core.profile.FileParseProfileVersion.Status.PUBLISHED,definition.inputPolicy(),definition.stages(),definition.outputSchema(),
                definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy(),io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(definition.toSnapshotJson(JSON)));
        tx.executeWithoutResult(status -> profiles.savePublishedSnapshot(new io.saasforge.fileparsing.core.profile.FileParseProfile(null,10L,"native-fixture","Native fixture","handler",null,
                io.saasforge.fileparsing.core.profile.FileParseProfile.Status.ACTIVE),version,io.saasforge.fileparsing.port.FileParseProfilePublication.system(10L,"test-native-preprocess"),clock.instant()));
        target=targets.published(context(10,7),41L);
        var ready=readyChild(tool,FileParseDebugRecords.Mode.PARSE_COMPARE,"root");var access=sourceAccess(ready.authority());
        var material=access.preparePreclaim(ready.node(),ready.job());var preclaim=material.current();
        var side=FileParseDebugPlan.frozenCase(preclaim.debugRun(),preclaim.runCase(),material.revision()).plans().getFirst();
        var stage=side.target().definition().stages().stream().filter(value -> value.stageCode()==FileParseStageCode.PREPROCESS).findFirst().orElseThrow();
        var call=new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.Call("preprocess",List.of(101L),stage,null,JSON.createObjectNode(),List.of());
        var root=new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.Root("root",null,null,List.of(101L),List.of(),List.of(),List.of(call));
        var selected=new io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter.Selected(material.revision(),side,root,material.targets());
        var owners=org.mockito.Mockito.mock(io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter.class);
        org.mockito.Mockito.when(owners.prepare(ready.node(),ready.job())).thenReturn(new io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter.PreclaimSelection(preclaim,selected));
        org.mockito.Mockito.when(owners.requireFlowChild(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> ready.authority().requireCurrent(invocation.getArgument(0)));
        var staging=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,ready.authority());
        var files=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,staging);
        var resolver=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources(debug,files);
        var reader=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolReader(owners,access,resolver,files);
        var publisher=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFilePublication(ready.authority(),debug,files,access,
                new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeRawSources(java.util.Optional.empty(),java.util.Optional.empty()),tx,clock);
        var admission=new io.saasforge.fileparsing.adapter.persistence.mybatis.resource.PostgresFileParseResourceAdmission(jdbc,tx,clock);
        var cpu=new io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy(false,java.util.Set.of(),"debug-native-cpu",2,2,1000,java.time.Duration.ofMinutes(1),java.time.Duration.ofSeconds(30));
        var budget=new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget(200*1024*1024,1000000);
        var original=material.source().artifacts().stream().filter(value -> value.artifactId().equals(101L)).findFirst().orElseThrow();
        var expectedMedia=material.source().media().stream().filter(value -> value.artifactId().equals(101L)).findFirst().orElseThrow();
        long artifactCount=jdbc.queryForObject("select count(*) from file_parse_artifact",Long.class),unitCount=jdbc.queryForObject("select count(*) from file_parse_execution_unit",Long.class),
                receiptCount=jdbc.queryForObject("select count(*) from file_parse_stage_receipt",Long.class);
        var input=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(Map.of("source",Map.of("artifactId","101","checksumSha256",original.checksumSha256())),Map.of(),List.of());
        var fixture=new Child(null,ready.authority(),ready.store(),ready.plan());
        var writer=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFileWriter(owners,ready.authority(),stagingRepository,files,nativeCalls(fixture),publisher,budgets(fixture),
                (deadline,dispatch) -> dispatch.get(),"a".repeat(64));
        var operations=new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry(List.of(new io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation(
                new io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer())));
        try(var runner=new io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls(admission,requests,new io.saasforge.fileparsing.config.FileParsingProperties(),clock,List.of())) {
            var invocation=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowPreprocessInvocation((run,node,selectedTool,declared,actualJob) ->
                    new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowPreprocessInvocation.Binding(0,0,Map.of(),budget),owners,access,resolver,reader,writer,operations,admission,cpu,runner);
            org.mockito.Mockito.clearInvocations(storage);
            try(var prepared=invocation.prepare(preclaim.flowRun(),preclaim.node(),tool,input,ready.job(),ready.claimAuthority().leaseUntil())) {
                org.mockito.Mockito.verifyNoInteractions(storage);
                assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_attempt",Integer.class)).isZero();
                assertThat(jdbc.queryForObject("select count(*) from file_parse_resource_lease where owner_type='DEBUG_RUN' and owner_id=800 and state='ACTIVE'",Integer.class)).isOne();
                var claim=new FlowExecutionAuthority(ready.claimAuthority().ownerGeneration(),ready.claimAuthority().flowGeneration(),ready.claimAuthority().parentJobId(),
                        ready.claimAuthority().executionWindowNo(),ready.claimAuthority().deadline(),ready.claimAuthority().childJobId(),ready.claimAuthority().childJobAttempt(),
                        ready.claimAuthority().supervisionGeneration(),ready.claimAuthority().supervisionAttempt(),io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JSON.valueToTree(input)),
                        ready.claimAuthority().toolDigest(),ready.claimAuthority().leaseUntil());
                var lease=new MybatisFileParseFlowNodeRepository(ready.store()).claim(ready.node(),claim,clock).orElseThrow();
                var result=prepared.execute(lease);assertThat(result.failure()).isNull();
                var id=Long.valueOf(result.value().path("artifact").path("debugTechnicalFileId").asText());
                var file=debug.findTechnicalFile(preclaim.debugRun().scope(),800L,802L,id).orElseThrow();
                assertThat(file.flowAttemptId()).isEqualTo(lease.attemptId());assertThat(file.executionReference()).isEqualTo(lease.executionRef());
                assertThat(file.media().width()).isEqualTo(expectedMedia.width());assertThat(file.media().height()).isEqualTo(expectedMedia.height());
                assertThat(file.media().frame().kind().name()).isEqualTo("SOURCE_ARTIFACT");
                assertThat(file.geometry().sourceWidth()).isEqualTo(expectedMedia.width());assertThat(puts()).isPositive();
            }
        }
        assertThat(jdbc.queryForObject("select count(*) from file_parse_resource_lease where owner_type='DEBUG_RUN' and owner_id=800 and state='ACTIVE'",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_technical_file where flow_attempt_id is not null",Integer.class)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from file_parse_artifact",Long.class)).isEqualTo(artifactCount);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_execution_unit",Long.class)).isEqualTo(unitCount);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_stage_receipt",Long.class)).isEqualTo(receiptCount);
    }
    @Test void nativeMediaRoundTripsItsActualFileFrameAndNewMimeWithoutRewritingImmutableFacts() throws Exception {
        var ready=readyChild(new io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool(),FileParseDebugRecords.Mode.RULE_REPLAY,"root");
        var access=sourceAccess(ready.authority());var material=access.preparePreclaim(ready.node(),ready.job());
        var lease=new MybatisFileParseFlowNodeRepository(ready.store()).claim(ready.node(),ready.claimAuthority(),clock).orElseThrow();
        var fixture=new Child(lease,ready.authority(),ready.store(),ready.plan());var current=ready.authority().requireCurrent(lease);
        var owners=org.mockito.Mockito.mock(io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter.class);
        org.mockito.Mockito.when(owners.requireFlowChild(lease)).thenReturn(current);
        var staging=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,ready.authority());
        var port=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,staging);
        var publisher=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFilePublication(ready.authority(),debug,port,access,
                new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeRawSources(java.util.Optional.empty(),java.util.Optional.empty()),tx,clock);
        var writer=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFileWriter(owners,ready.authority(),stagingRepository,port,nativeCalls(fixture),publisher,budgets(fixture),
                (deadline,dispatch) -> dispatch.get(),"a".repeat(64));
        var original=material.source().artifacts().stream().filter(value -> value.artifactId().equals(103L)).findFirst().orElseThrow();
        var source=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources.Source(original,null,null,null,null);
        var image=new java.awt.image.BufferedImage(2,3,java.awt.image.BufferedImage.TYPE_INT_RGB);var output=new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image,"png",output);
        var media=new io.saasforge.fileparsing.core.debug.FileParseDebugMedia("image/png",2,3,
                new io.saasforge.fileparsing.core.debug.FileParseDebugMedia.Frame(io.saasforge.fileparsing.core.debug.FileParseDebugMedia.FrameKind.SELF_FILE,null,null));
        var published=writer.store(lease,material,source,FileParseDebugOutputFilePort.Role.INPUT_PNG,"new-image",output.toByteArray(),1024,null,0,null,Map.of(),media);
        assertThat(published.geometry()).isNull();assertThat(published.media()).isEqualTo(media);
        assertThat(published.media().coordinateFileId(published.fileId())).isEqualTo(published.fileId());
        assertThat(debug.findTechnicalFile(current.debugRun().scope(),800L,802L,published.id())).contains(published);
        assertThatThrownBy(() -> jdbc.update("update file_parse_debug_technical_file set media_snapshot='{}'::jsonb where id=?",published.id()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        var csvMedia=new io.saasforge.fileparsing.core.debug.FileParseDebugMedia("text/csv",null,null,null);
        var csv=writer.store(lease,material,source,FileParseDebugOutputFilePort.Role.INPUT_CSV,"csv-member","a,b\n1,2".getBytes(),1024,null,0,null,Map.of(),csvMedia);
        assertThat(csv.media().contentType()).isEqualTo("text/csv");
        assertThat(debug.findTechnicalFile(current.debugRun().scope(),800L,802L,csv.id())).contains(csv);
        assertThat(nativeFiles.getByCode(material.requester(),csv.fileCode()).contentType()).isEqualTo("text/csv");
        var derived=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources.Source(original,published,2,3,null);
        var childImage=new java.awt.image.BufferedImage(1,2,java.awt.image.BufferedImage.TYPE_INT_RGB);var childBytes=new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(childImage,"png",childBytes);
        var geometry=io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry.scale(2,3,1,2);
        var childMedia=new io.saasforge.fileparsing.core.debug.FileParseDebugMedia("image/png",1,2,media.childFrame(published.fileId()));
        var crop=writer.store(lease,material,derived,FileParseDebugOutputFilePort.Role.INPUT_PNG,"child-image",childBytes.toByteArray(),1024,geometry,0,null,Map.of(),childMedia);
        assertThat(crop.parentTechnicalFileId()).isEqualTo(published.id());assertThat(crop.media().coordinateFileId(crop.fileId())).isEqualTo(published.fileId());
        assertThat(debug.findTechnicalFile(current.debugRun().scope(),800L,802L,crop.id())).contains(crop);
        var other=writer.store(lease,material,source,FileParseDebugOutputFilePort.Role.INPUT_PNG,"other-image",output.toByteArray(),1024,null,0,null,Map.of(),media);
        var forgedMedia=new io.saasforge.fileparsing.core.debug.FileParseDebugMedia("image/png",1,2,media.childFrame(other.fileId()));
        assertThatThrownBy(() -> writer.store(lease,material,derived,FileParseDebugOutputFilePort.Role.INPUT_PNG,"forged-image",childBytes.toByteArray(),1024,geometry,0,null,Map.of(),forgedMedia))
                .hasMessage("DEBUG_FLOW_FILE_SOURCE_MISMATCH");
        assertThat(debug.technicalFiles(current.debugRun().scope(),800L,802L)).hasSize(4);
        var inventedOriginalFrame=new io.saasforge.fileparsing.core.debug.FileParseDebugMedia("image/png",2,3,
                new io.saasforge.fileparsing.core.debug.FileParseDebugMedia.Frame(io.saasforge.fileparsing.core.debug.FileParseDebugMedia.FrameKind.SOURCE_ARTIFACT,null,null));
        assertThatThrownBy(() -> writer.store(lease,material,source,FileParseDebugOutputFilePort.Role.INPUT_PNG,"false-source-frame",output.toByteArray(),1024,
                io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry.scale(2,3,2,3),0,null,Map.of(),inventedOriginalFrame)).hasMessage("DEBUG_FLOW_FILE_SOURCE_MISMATCH");
        assertThat(debug.technicalFiles(current.debugRun().scope(),800L,802L)).hasSize(4);
        var pdfBytes=new java.io.ByteArrayOutputStream();
        try(var pdf=new org.apache.pdfbox.pdmodel.PDDocument()) {pdf.addPage(new org.apache.pdfbox.pdmodel.PDPage());pdf.save(pdfBytes);}
        var pdf=writer.store(lease,material,source,FileParseDebugOutputFilePort.Role.INPUT_PDF,"pdf-member",pdfBytes.toByteArray(),2048,null,0,null,Map.of(),
                new io.saasforge.fileparsing.core.debug.FileParseDebugMedia("application/pdf",null,null,null));
        var pdfSource=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources.Source(original,pdf,null,null,null);
        var pageFrame=new io.saasforge.fileparsing.core.debug.FileParseDebugMedia.Frame(io.saasforge.fileparsing.core.debug.FileParseDebugMedia.FrameKind.PDF_PAGE,null,0);
        var pageMedia=new io.saasforge.fileparsing.core.debug.FileParseDebugMedia("image/png",2,3,pageFrame);
        var page=writer.store(lease,material,pdfSource,FileParseDebugOutputFilePort.Role.INPUT_PNG,"pdf-page",output.toByteArray(),1024,
                io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry.scale(2,3,2,3),0,null,Map.of(),pageMedia);
        var pageSource=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources.Source(original,page,2,3,page.geometry());
        var normalized=writer.store(lease,material,pageSource,FileParseDebugOutputFilePort.Role.INPUT_PNG,"normalized-pdf-page",childBytes.toByteArray(),1024,
                geometry,0,null,Map.of(),new io.saasforge.fileparsing.core.debug.FileParseDebugMedia("image/png",1,2,pageFrame));
        assertThat(normalized.parentTechnicalFileId()).isEqualTo(page.id());assertThat(normalized.media().frame()).isEqualTo(pageFrame);
        assertThat(debug.findTechnicalFile(current.debugRun().scope(),800L,802L,normalized.id())).contains(normalized);
    }
    @Test void anUnconfirmedWriterUploadDoesNotDispatchAgainOrPublishATechnicalFile() {
        var ready=readyChild(new io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool(),FileParseDebugRecords.Mode.RULE_REPLAY,"root");
        var access=sourceAccess(ready.authority()); var material=access.preparePreclaim(ready.node(),ready.job());
        var lease=new MybatisFileParseFlowNodeRepository(ready.store()).claim(ready.node(),ready.claimAuthority(),clock).orElseThrow();
        var fixture=new Child(lease,ready.authority(),ready.store(),ready.plan());
        var current=ready.authority().requireCurrent(lease);
        var owners=org.mockito.Mockito.mock(io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter.class);
        org.mockito.Mockito.when(owners.requireFlowChild(lease)).thenReturn(current);
        var staging=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,ready.authority());
        var port=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,staging);
        var publisher=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFilePublication(ready.authority(),debug,port,access,
                new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeRawSources(java.util.Optional.empty(),java.util.Optional.empty()),tx,clock);
        var writer=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFileWriter(owners,ready.authority(),stagingRepository,port,nativeCalls(fixture),
                publisher,budgets(fixture),(deadline,dispatch) -> dispatch.get(),"a".repeat(64));
        var original=material.source().artifacts().stream().filter(value -> value.artifactId().equals(103L)).findFirst().orElseThrow();
        var source=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources.Source(original,null,null,null,null);
        org.mockito.Mockito.doThrow(new IllegalStateException("controlled storage response loss")).when(storage).putObject(org.mockito.ArgumentMatchers.any());
        long before=puts();
        for(int attempt=0;attempt<2;attempt++)assertThatThrownBy(() -> writer.store(lease,material,source,FileParseDebugOutputFilePort.Role.INPUT_TEXT,
                "native-text","saved source".getBytes(),1024,null,0,null,Map.of()))
                .isInstanceOfSatisfying(io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionNativeFailure.class,
                        failure -> assertThat(failure.failure().kind().name()).isEqualTo("UNKNOWN"));
        assertThat(puts()).isEqualTo(before+1);
        assertThat(debug.technicalFiles(current.debugRun().scope(),800L,802L)).isEmpty();
    }
    @Test void lateStorageAcknowledgementUpdatesOnlyTheOriginalNativeFactAfterCancellation() {
        var fixture=child(); var current=fixture.authority().requireCurrent(fixture.lease());
        var system=SecurityContext.systemExecution(context(10,7).tenantContext(),context(10,7).appContext(),null,fixture.lease().executionRef());
        var service=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,fixture.authority());
        var filePort=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,service);
        var operation=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall(fixture.lease(),fixture.authority(),stagingRepository,
                filePort,system,FileParseDebugOutputFilePort.Role.INPUT_TEXT,"saved source".getBytes(),1024,Map.of("sourceArtifactId","103"),"a".repeat(64),budgets(fixture));
        org.mockito.Mockito.doAnswer(invocation -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(debug.cancel(current.debugRun().scope(),current.debugRun().runId(),9L,clock.instant())).isTrue();
            var request=(io.saasforge.file.port.PutObjectRequest)invocation.getArgument(0);
            objects.put(request.objectKey(),request.inputStream().readAllBytes()); return null;
        }).when(storage).putObject(org.mockito.ArgumentMatchers.any());
        var nativeCalls=nativeCalls(fixture);
        var returned=nativeCalls.execute(fixture.lease(),operation.plan("saved-source"),operation);
        assertThat(returned).isInstanceOf(io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned.class);
        assertThat(new io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowAttemptRepository(fixture.store())
                .accept(fixture.lease(),io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.success(JSON.createObjectNode())).accepted()).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_decision where attempt_id=? and decision_type='NATIVE_CONFIRMATION'",Integer.class,fixture.lease().attemptId())).isZero();
        assertThat(jdbc.queryForObject("select state from file_parse_debug_staging where flow_attempt_id=?",String.class,fixture.lease().attemptId())).isEqualTo("UPLOADED");
    }
    @Test void nativeFileMetadataSpendsTheSameOwnerBudgetBeforeStorageIo() {
        var fixture=child();
        var system=SecurityContext.systemExecution(context(10,7).tenantContext(),context(10,7).appContext(),null,fixture.lease().executionRef());
        var service=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,fixture.authority());
        var filePort=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,service);
        var operation=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall(fixture.lease(),fixture.authority(),stagingRepository,
                filePort,system,FileParseDebugOutputFilePort.Role.INPUT_TEXT,"saved source".getBytes(),1024,
                Map.of("sourceArtifactId","103","boundedProvenance","x".repeat(40000)),"a".repeat(64),budgets(fixture));
        jdbc.update("update file_parse_debug_run set flow_persisted_bytes=67108864-8192 where id=800");
        long before=puts();
        assertThatThrownBy(() -> nativeCalls(fixture).execute(fixture.lease(),operation.plan("saved-source"),operation)).isInstanceOf(IllegalStateException.class).hasMessage("FLOW_OWNER_BUDGET_EXCEEDED");
        assertThat(puts()).isEqualTo(before);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_staging where flow_attempt_id=?",Integer.class,fixture.lease().attemptId())).isZero();
    }
    @Test void pendingNativeFileBytesAreReservedBeforeObjectStorageIo() {
        var fixture=child();
        var system=SecurityContext.systemExecution(context(10,7).tenantContext(),context(10,7).appContext(),null,fixture.lease().executionRef());
        var service=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,fixture.authority());
        var filePort=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,service);
        var operation=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall(fixture.lease(),fixture.authority(),stagingRepository,
                filePort,system,FileParseDebugOutputFilePort.Role.INPUT_TEXT,"saved source".getBytes(),1024,Map.of("sourceArtifactId","103"),"a".repeat(64),budgets(fixture));
        jdbc.update("update file_parse_debug_run set output_bytes=209715200-3 where id=800");
        long before=puts();
        assertThatThrownBy(() -> nativeCalls(fixture).execute(fixture.lease(),operation.plan("saved-source"),operation)).isInstanceOf(IllegalStateException.class);
        assertThat(puts()).isEqualTo(before);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_staging where flow_attempt_id=?",Integer.class,fixture.lease().attemptId())).isZero();
    }
    @Test void twoPurposesInOneAttemptHaveDistinctNativeFilesEvenWithTheSameBytesAndRole() {
        var fixture=child();
        var system=SecurityContext.systemExecution(context(10,7).tenantContext(),context(10,7).appContext(),null,fixture.lease().executionRef());
        var service=new FileParseDebugStagingService(stagingRepository,debug,nativeFiles,holds,tx,clock,jobs,fixture.authority());
        var filePort=new io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter(nativeFiles,tx,clock,service);
        var operation=new io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall(fixture.lease(),fixture.authority(),stagingRepository,
                filePort,system,FileParseDebugOutputFilePort.Role.INPUT_TEXT,"saved source".getBytes(),1024,Map.of("sourceArtifactId","103"),"a".repeat(64),budgets(fixture));
        long before=puts(); var calls=nativeCalls(fixture);
        var first=calls.execute(fixture.lease(),operation.plan("first-purpose"),operation);
        var second=calls.execute(fixture.lease(),operation.plan("second-purpose"),operation);
        assertThat(first).isInstanceOf(io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned.class);
        assertThat(second).isInstanceOf(io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned.class);
        assertThat(first.reference().id()).isNotEqualTo(second.reference().id());
        assertThat(puts()).isEqualTo(before+2);
    }
    private io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService nativeCalls(Child fixture) {
        return new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService(
                new io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowNativeCallRepository(fixture.store(),
                        ignored -> new io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver.Resolved(fixture.plan(),false,false),
                        new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry(java.util.stream.Stream.concat(
                                io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionTools.defaults().stream(),
                                io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParsePreprocessTools.defaults().stream()).toList())));
    }
    private io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowBudgetService budgets(Child fixture) {
        return new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowBudgetService(new MybatisFileParseFlowRunRepository(fixture.store()));
    }
    private long puts() {
        return org.mockito.Mockito.mockingDetails(storage).getInvocations().stream().filter(invocation -> invocation.getMethod().getName().equals("putObject")).count();
    }
    private io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess sourceAccess(Child fixture) { return sourceAccess(fixture.authority()); }
    private io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess sourceAccess(io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort authority) {
        var auth=new io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization((scope,requester) -> {
            var actor=context(scope.sourceAppId(),scope.tenantId());
            return new SecurityContext(actor.tenantContext(),actor.appContext(),actor.actor(),actor.roleCodes(),actor.permissionCodes(),actor.dataScopes(),actor.traceId());
        },requests,() -> new io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry(List.of(handler,otherHandler)),() -> targets);
        return new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess(authority,debug,cases,caseSource,auth,debugFiles);
    }
    private record Child(FileParseFlowNodeLease lease,MybatisFileParseDebugFlowAuthority authority,
            FileParseFlowPersistenceSupport store,FileParseFlowPlan plan) { }
    private Child child() { return child(new io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool(),FileParseDebugRecords.Mode.RULE_REPLAY); }
    private Child child(io.saasforge.fileparsing.port.toolflow.FileParseTool tool,FileParseDebugRecords.Mode mode) { return child(tool,mode,"root"); }
    private Child child(io.saasforge.fileparsing.port.toolflow.FileParseTool tool,FileParseDebugRecords.Mode mode,String rootCode) {
        var ready=readyChild(tool,mode,rootCode);
        return new Child(new MybatisFileParseFlowNodeRepository(ready.store()).claim(ready.node(),ready.claimAuthority(),clock).orElseThrow(),
                ready.authority(),ready.store(),ready.plan());
    }
    private record ReadyChild(FlowNodeRef node,io.saasforge.asynctask.core.AsyncJob job,FlowExecutionAuthority claimAuthority,
            MybatisFileParseDebugFlowAuthority authority,FileParseFlowPersistenceSupport store,FileParseFlowPlan plan) { }
    private ReadyChild readyChild(io.saasforge.fileparsing.port.toolflow.FileParseTool tool,FileParseDebugRecords.Mode mode,String rootCode) {
        return readyChild(tool,running(false,1,mode),rootCode);
    }
    private ReadyChild readyChild(io.saasforge.fileparsing.port.toolflow.FileParseTool tool,
            io.saasforge.fileparsing.application.debug.FileParseDebugExecution execution,String rootCode) {
        var run=debug.findRun(execution.scope(),execution.runId()).orElseThrow();
        var item=debug.pageRunCases(execution.scope(),execution.runId(),0,100).getFirst();
        var side=JSON.treeToValue(run.frozenDefinition().path("cases").get(0).path("plans").get(0),FileParseDebugPlan.class);
        var config=new com.baomidou.mybatisplus.core.MybatisConfiguration(); config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new org.apache.ibatis.mapping.Environment("golden-flow-staging",new org.mybatis.spring.transaction.SpringManagedTransactionFactory(),jdbc.getDataSource()));
        for (Class<?> mapper:List.of(FileParseFlowRunMapper.class,FileParseFlowNodeMapper.class,FileParseFlowAttemptMapper.class,
                FileParseFlowDecisionMapper.class,FileParseFlowItemMapper.class,FileParseFlowDependencyMapper.class)) config.addMapper(mapper);
        var session=new org.mybatis.spring.SqlSessionTemplate(new com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder().build(config));
        var store=new FileParseFlowPersistenceSupport(jdbc,tx,JSON,ids::incrementAndGet,clock,session.getMapper(FileParseFlowRunMapper.class),
                session.getMapper(FileParseFlowNodeMapper.class),session.getMapper(FileParseFlowAttemptMapper.class),session.getMapper(FileParseFlowDecisionMapper.class),
                session.getMapper(FileParseFlowItemMapper.class),session.getMapper(FileParseFlowDependencyMapper.class));
        var runs=new MybatisFileParseFlowRunRepository(store); var nodes=new MybatisFileParseFlowNodeRepository(store);
        var scope=new FileParseFlowScope(7L,10L); String hash="a".repeat(64);
        boolean preprocess=tool instanceof io.saasforge.fileparsing.port.toolflow.FileParseAtomicPreprocessTool;
        var owningStage=preprocess?FileParseStageCode.PREPROCESS:FileParseStageCode.EXTRACT;
        var owner=new FileParseFlowOwner.DebugOwner(scope,run.runId(),item.runCaseId(),FileParseFlowOwner.Side.CANDIDATE,rootCode,
                owningStage,preprocess?FileParseFlowOwner.Purpose.STAGE:FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,side.digest(),null);
        var definitionJson=JSON.readTree("{\"schemaVersion\":\"file-parse-tool-flow/v1\",\"body\":{\"type\":\"TOOL\",\"id\":\"extract\",\"tool\":{\"code\":\"document.native-extract\",\"version\":\"1\"},\"inputs\":{\"page\":{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/page\"}},\"parameters\":{},\"retry\":{\"maxAttempts\":3}}}");
        ((tools.jackson.databind.node.ObjectNode)definitionJson.path("body").path("tool")).put("code",tool.descriptor().code());
        if (tool instanceof io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool)
            ((tools.jackson.databind.node.ObjectNode)definitionJson.path("body").path("parameters")).putObject("executionProfile").put("code","fixture").put("version","1");
        if(preprocess) {
            var declared=JSON.createObjectNode();declared.putObject("source").put("type","REFERENCE").put("from","STAGE_INPUT").put("pointer","/source");
            ((tools.jackson.databind.node.ObjectNode)definitionJson.path("body")).set("inputs",declared);
        }
        var definition=FileParseFlowDefinition.parse(definitionJson);
        var registry=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry(List.of(tool));
        var compiler=new io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler(registry,
                org.mockito.Mockito.mock(io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter.class));
        var schema=new FileParseFlowPortSchema(preprocess?tool.descriptor().inputSchema():io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionToolSchemas.input());
        var plan=compiler.compile(new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest(definition,
                owningStage,schema,io.saasforge.expression.model.ExpressionScopeKey.app(10L),"file-protocol-fixture",1,
                FileParseFlowLimits.defaults(),io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest.Mode.VALIDATE));
        var source=artifacts.findById(7L,10L,100L,preprocess || tool instanceof io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool?101L:103L).orElseThrow();
        var page=JSON.createObjectNode().put("itemKey","page-0").put("order",0).put("pageIndex",0).put("nativeTextLength",0);
        page.set("source",JSON.valueToTree(Map.of("artifactId",source.artifactId().toString(),"checksumSha256",source.checksumSha256())));
        page.set("target",JSON.valueToTree(Map.of("debugRunId",run.runId().toString(),"runCaseId",item.runCaseId().toString(),
                "side","CANDIDATE","rootCode",rootCode,"targetDigest",side.target().digest())));
        var frame=JSON.createObjectNode().set(preprocess?"source":"page",preprocess?page.path("source"):page);
        var flow=tx.execute(status -> {
            var saved=runs.freeze(owner,plan,new FileParseFlowInputSnapshot(new FileParseFlowRuntimeRecords.DefinitionReference(
                    FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,null,"debug-run:"+run.runId(),run.frozenDigest()),new FileParseFlowRuntimeRecords.Payload(frame,262144)),
                    new FileParseFlowExecutionWindow(run.generation(),run.asyncJobId(),null,1,run.deadline(),run.generation(),item.attempt(),execution.executionReference()));
            debug.suspendCaseForFlow(new FileParseDebugRecords.Lease(item,run.generation()),List.of(new FileParseFlowRunRef(scope,saved.id())),clock.instant());
            return saved;
        });
        jdbc.update("update async_job set status='WAITING_RETRY',attempts=2 where job_id=?",run.asyncJobId());
        var ref=new FileParseFlowRunRef(scope,flow.id());
        var dispatched=new java.util.ArrayList<Long>();
        var trigger=new io.saasforge.asynctask.adapter.trigger.SpringTransactionAwareAsyncJobTrigger(
                io.saasforge.fileparsing.support.FileParseToolFlowFixtures.controlledThreadTrigger(job -> dispatched.add(job.jobId())));
        var submission=new io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeJobSubmission(
                new io.saasforge.asynctask.core.AsyncJobService(jobs,ids::incrementAndGet,clock,trigger),clock);
        var node=tx.execute(status -> {
            var activated=nodes.activate(ref,"body",io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeIdentity.key(plan.digest(),"body",Map.of()),null,null,null,definition.body().kind(),null,"async-job:"+run.asyncJobId());
            var childId=submission.ensureNodeJob(flow,activated);
            jdbc.update("update file_parse_flow_node set current_job_id=? where id=? and current_job_id is null",childId,activated.id());
            assertThat(dispatched).isEmpty();
            return nodes.find(new FlowNodeRef(ref,activated.id())).orElseThrow();
        });
        Long childId=node.currentJobId();
        assertThat(dispatched).containsExactly(childId);
        var childJob=jobs.claimById(childId,clock.instant()).orElseThrow();
        assertThat(childJob.triggerMode()).isEqualTo(io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD);
        assertThat(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeJobPayload.parse(childJob.payload()).nodeId()).isEqualTo(node.id());
        var a=new FlowExecutionAuthority(run.generation(),1,run.asyncJobId(),1,run.deadline(),childId,1,run.generation(),item.attempt(),io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JSON.valueToTree(
                        new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(JSON.convertValue(frame,new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}),
                                ((io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Tool)definition.body()).parameters(),List.of()))),
                io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler.descriptorDigest(tool.descriptor()),clock.instant().plusSeconds(60));
        return new ReadyChild(new FlowNodeRef(ref,node.id()),childJob,a,new MybatisFileParseDebugFlowAuthority(store,debug),store,plan);
    }
}
