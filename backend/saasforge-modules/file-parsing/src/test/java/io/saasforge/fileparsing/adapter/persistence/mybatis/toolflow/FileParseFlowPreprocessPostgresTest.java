package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Full current schema and actual Flow owners; native/File producer fixtures are explicitly controlled. */
class FileParseFlowPreprocessPostgresTest extends FileParseFlowPostgresSupport {
    @TempDir Path storage;
    @BeforeEach void nativeSource() {
        jdbc.execute("truncate file_parse_preprocess_unit_output,file_parse_preprocess_unit,file_parse_artifact_relation,file_parse_artifact");
        sourceArtifact(31L);
    }
    @Test void theExistingNativeLedgerSeparatesProducerReservationStoredReturnAndPublication() {
        assertThat(jdbc.queryForList("select column_name from information_schema.columns where table_schema='public' and table_name='file_parse_preprocess_unit'",String.class))
                .contains("flow_run_id","flow_node_id","flow_attempt_id","native_call_identity","native_call_plan_digest",
                        "native_output_bytes","native_output_snapshot","native_returned_artifact","native_returned_at","native_published_by_flow_attempt_id");
    }
    @Test void preparationUsesTheActualProducerAndCannotBeReplacedOrReadThroughAnotherApp() {
        var lease=nodes.claim(ready(freeze()),authority(),CLOCK).orElseThrow();var repository=repository();var planned=nativePlan();
        var call=new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan("PREPROCESS_UNIT","pdfbox.inspect","1",HASH,HASH,"preprocess",1,lease.authority().leaseUntil());
        var budget=new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget(1024,10000);
        var first=repository.prepare(lease,"flow-call:inspection",call,planned,budget);
        assertThat(first.firstPreparation()).isTrue();assertThat(first.fact().producer()).isEqualTo(lease.node());
        assertThat(repository.prepare(lease,"flow-call:inspection",call,planned,budget).firstPreparation()).isFalse();
        assertThat(repository.find(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(7L,20L,100L),first.fact().unit().id())).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from file_parse_preprocess_unit",Integer.class)).isEqualTo(1);
    }
    @Test void storedButUnacceptedOutputSurvivesAPublicationRollbackWithoutBecomingAWorkspaceSource() throws Exception {
        var lease=nodes.claim(ready(freeze()),authority(),CLOCK).orElseThrow();var repository=repository();var planned=nativePlan();
        var call=new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan("PREPROCESS_UNIT","pdfbox.inspect","1",HASH,HASH,"preprocess",1,lease.authority().leaseUntil());
        var producer=repository.prepare(lease,"flow-call:inspection",call,planned,new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget(1024,10000)).fact();
        byte[] bytes="{\"pageCount\":1}".getBytes(java.nio.charset.StandardCharsets.UTF_8);String hash=io.saasforge.common.crypto.Sha256Digests.bytes(bytes);
        var output=new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessOutput("application/json",bytes.length,hash,null,Map.of("pageCount",1));
        repository.reserveOutput(lease,producer.unit().id(),output);Files.write(storage.resolve("stored-inspection.json"),bytes);
        var reference=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference("PREPROCESS_UNIT",producer.unit().id(),
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse.DISPATCH,"preprocess:1",HASH);
        var prepared=new io.saasforge.fileparsing.core.toolflow.proof.PreparedNativeArtifact(lease.node(),lease.attemptId(),reference,planned.digest(),31L,HASH,
                io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EVIDENCE,"controlled-stored-file","inspection.json","application/json",bytes.length,hash,null,0,null,Map.of("pageCount",1));
        repository.recordReturned(producer,prepared);
        assertThatThrownBy(() -> repository.publish(lease,prepared,(context,fact) -> {sourceArtifact(42L);throw new IllegalStateException("controlled publication rollback");}))
                .hasMessage("controlled publication rollback");
        assertThat(Files.readAllBytes(storage.resolve("stored-inspection.json"))).isEqualTo(bytes);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_artifact where artifact_id=42",Integer.class)).isZero();
        assertThat(repository.find(producer.unit().context().scope(),producer.unit().id()).orElseThrow().returnedArtifact()).isEqualTo(prepared);
    }
    @Test void verifiedStoredOutputPublishesOnceThroughTheRealWorkspaceWriter() throws Exception {
        var staged=staged();var fileReads=new java.util.concurrent.atomic.AtomicInteger();var adapter=artifactAdapter(staged,fileReads,false);
        var accepted=adapter.publish(staged.lease(),staged.prepared());
        assertThat(accepted).isNotNull();assertThat(accepted.fileCode()).isEqualTo(staged.prepared().fileCode());
        var scope=staged.producer().unit().context().scope();var nativeRepository=repository();
        assertThat(nativeRepository.findPublishedByArtifact(scope,accepted.artifactId())).get().satisfies(fact->{
            assertThat(fact.unit().id()).isEqualTo(staged.producer().unit().id());assertThat(fact.unit().result().artifact().artifactId()).isEqualTo(accepted.artifactId());
        });
        assertThat(nativeRepository.findPublishedByArtifact(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(7L,20L,100L),accepted.artifactId())).isEmpty();
        assertThat(nativeRepository.findPublishedByArtifact(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(8L,10L,100L),accepted.artifactId())).isEmpty();
        assertThat(nativeRepository.findPublishedByArtifact(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(7L,10L,200L),accepted.artifactId())).isEmpty();
        assertThat(nativeRepository.findPublishedByArtifact(scope,31L)).isEmpty();
        assertThat(adapter.publish(staged.lease(),staged.prepared()).artifactId()).isEqualTo(accepted.artifactId());
        assertThat(fileReads).hasValue(2);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_artifact where artifact_role='EVIDENCE'",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select groupable from file_parse_artifact where artifact_id=?",Boolean.class,accepted.artifactId())).isFalse();
        assertThat(jdbc.queryForObject("select produced_by_ref from file_parse_artifact where artifact_id=?",String.class,accepted.artifactId())).isEqualTo(staged.lease().executionRef());
        assertThat(jdbc.queryForObject("select count(*) from file_parse_preprocess_unit_output",Integer.class)).isEqualTo(1);
    }
    @Test void auxiliaryFilePublicationVerifiesItsOwnReuseChainWhenOcrIsThePrimaryNativeReference() throws Exception {
        var staged=staged();var call=staged.producer().callPlan();var current=staged.lease();
        var sourceRef=staged.prepared().nativeReference();
        jdbc.update("update file_parse_flow_attempt set native_ref_kind='PREPROCESS_UNIT',native_ref_id=?,native_use='DISPATCH',native_slot=?,target_binding_digest=? where id=?",
                sourceRef.id(),sourceRef.slot(),sourceRef.targetBindingDigest(),current.attemptId());
        var original=decisions.append(new io.saasforge.fileparsing.core.toolflow.runtime.FlowDecision(current.node(),1,
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DecisionType.NATIVE_PREPARATION,"native/"+current.attemptId()+"/"+call.purpose()+"/"+call.ordinal(),current.attemptId(),null,HASH,HASH,
                JSON.valueToTree(Map.of("nativePlan",call,"nativeReference",sourceRef,"callIdentity",staged.producer().callIdentity(),"toolDigest",HASH)),null,null,null,current.executionRef()));
        // Establish legal attempt frontiers as in native-reuse SQL tests; lost-Job recovery is tested separately.
        for(int physicalAttempt=2;physicalAttempt<=3;physicalAttempt++) {
            attempts.accept(current,new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult(null,List.of(),List.of(),new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.Failure(
                    io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.UNKNOWN,"LOCAL_ACCEPTANCE_LOST",java.util.Set.of(),List.of())));
            jdbc.update("update file_parse_flow_node set state='READY' where id=?",current.node().nodeId());
            jdbc.update("update async_job set attempts=? where job_id=901",physicalAttempt);
            var a=current.authority();var previous=current;
            var next=new io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority(a.ownerGeneration(),a.flowGeneration(),a.parentJobId(),a.executionWindowNo(),a.deadline(),a.childJobId(),physicalAttempt,
                    a.supervisionGeneration(),a.supervisionAttempt(),a.inputDigest(),a.toolDigest(),a.leaseUntil().plusSeconds(10));
            current=nodes.claim(current.node(),next,CLOCK).orElseThrow();
            jdbc.update("update file_parse_flow_attempt set native_ref_kind='OCR_RECOGNITION',native_ref_id=9999,native_use='REUSE',native_slot='ocr:1',target_binding_digest=?,reused_from_attempt_id=? where id=?",HASH,previous.attemptId(),current.attemptId());
            var reused=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference(sourceRef.kind(),sourceRef.id(),io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse.REUSE,sourceRef.slot(),sourceRef.targetBindingDigest());
            String slot="native/"+current.attemptId()+"/"+call.purpose()+"/"+call.ordinal();
            var prepared=decisions.append(new io.saasforge.fileparsing.core.toolflow.runtime.FlowDecision(current.node(),1,
                    io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DecisionType.NATIVE_PREPARATION,slot,current.attemptId(),null,HASH,HASH,
                    JSON.valueToTree(Map.of("nativePlan",call,"nativeReference",reused,"callIdentity",staged.producer().callIdentity(),"toolDigest",HASH)),null,null,null,current.executionRef()));
            decisions.append(new io.saasforge.fileparsing.core.toolflow.runtime.FlowDecision(current.node(),1,
                    io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DecisionType.REUSE,slot,current.attemptId(),null,HASH,HASH,
                    JSON.valueToTree(Map.of("nativePlanDigest",call.digest(),"nativeReference",reused,"preparationDecisionId",prepared.id().toString())),previous.attemptId(),original.id(),null,current.executionRef()));
            original=prepared;
        }
        var finalLease=current;
        var accepted=artifactAdapter(staged,new java.util.concurrent.atomic.AtomicInteger(),false).publish(finalLease,staged.prepared());
        assertThat(jdbc.queryForObject("select native_published_by_flow_attempt_id from file_parse_preprocess_unit where id=?",Long.class,staged.producer().unit().id())).isEqualTo(finalLease.attemptId());
        assertThat(jdbc.queryForObject("select produced_by_ref from file_parse_artifact where artifact_id=?",String.class,accepted.artifactId())).isEqualTo(finalLease.executionRef());
    }
    @Test void cancellationAfterFileVerificationRejectsPublicationButPreservesTheNativeReturn() throws Exception {
        var staged=staged();var reads=new java.util.concurrent.atomic.AtomicInteger();var adapter=artifactAdapter(staged,reads,true);
        assertThatThrownBy(() -> adapter.publish(staged.lease(),staged.prepared())).isInstanceOf(IllegalStateException.class);
        assertThat(reads).hasValue(1);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_artifact where artifact_role='EVIDENCE'",Integer.class)).isZero();
        assertThat(repository().find(staged.producer().unit().context().scope(),staged.producer().unit().id()).orElseThrow().returnedArtifact()).isEqualTo(staged.prepared());
    }
    @Test void aLateStoredFileFactCanBeRecordedAfterCancellationWithoutGrantingPublication() throws Exception {
        var staged=staged(false);jdbc.update("update file_parse_request set status='CANCELLED' where id=100");
        repository().recordReturned(staged.producer(),staged.prepared());
        assertThat(repository().find(staged.producer().unit().context().scope(),staged.producer().unit().id()).orElseThrow().returnedArtifact()).isEqualTo(staged.prepared());
        var reads=new java.util.concurrent.atomic.AtomicInteger();var adapter=artifactAdapter(staged,reads,false);
        assertThatThrownBy(() -> adapter.publish(staged.lease(),staged.prepared())).isInstanceOf(IllegalStateException.class);
        assertThat(reads).hasValue(0);
    }
    @Test void anotherNativeCallCannotResetTheOwnersAlreadyReservedOutputBudget() {
        var lease=nodes.claim(ready(freeze()),authority(),CLOCK).orElseThrow();var repo=repository();var plan=nativePlan();
        var call=new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan("PREPROCESS_UNIT","pdfbox.inspect","1",HASH,HASH,"preprocess",1,lease.authority().leaseUntil());
        var first=repo.prepare(lease,"flow-call:first",call,plan,new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget(20,10000)).fact();
        var output=new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessOutput("application/json",15,HASH,null,Map.of());
        repo.reserveOutput(lease,first.unit().id(),output);
        var nextPlan=new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan("flow-inspection-next",plan.sourceArtifactId(),plan.inputDigest(),plan.pageIndex(),plan.order(),plan.recipe(),plan.outputRole(),plan.relationType());
        var nextCall=new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan("PREPROCESS_UNIT","pdfbox.inspect","1",HASH,HASH,"preprocess",2,lease.authority().leaseUntil());
        var second=repo.prepare(lease,"flow-call:second",nextCall,nextPlan,new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget(1024,10000)).fact();
        assertThatThrownBy(() -> repo.reserveOutput(lease,second.unit().id(),output)).hasMessage("FLOW_PREPROCESS_OWNER_BYTE_BUDGET");
        assertThat(repo.failBeforeStore(first,new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure(
                io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.Kind.TEMPORARY,"CONTROLLED_STORE_UNCONFIRMED",null))).isFalse();
        assertThat(jdbc.queryForObject("select sum(native_output_bytes) from file_parse_preprocess_unit",Long.class)).isEqualTo(15);
    }
    @Test void theOriginalAlgorithmRequesterAndCreationFactsCannotBeRebased() throws Exception {
        var staged=staged();Long id=staged.producer().unit().id();
        assertThatThrownBy(() -> jdbc.update("update file_parse_preprocess_unit set renderer_version='changed' where id=?",id))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("update file_parse_preprocess_unit set created_at=created_at+interval '1 second' where id=?",id))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("update file_parse_preprocess_unit set unit_code='changed' where id=?",id))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void changedStoredBytesCannotBecomeAnAcceptedWorkspaceSource() throws Exception {
        var staged=staged();Files.writeString(staged.file(),"changed after native return");
        assertThatThrownBy(() -> artifactAdapter(staged,new java.util.concurrent.atomic.AtomicInteger(),false).publish(staged.lease(),staged.prepared()))
                .hasMessage("FLOW_NATIVE_STORED_BYTES_CHANGED");
        assertThat(jdbc.queryForObject("select count(*) from file_parse_preprocess_unit_output",Integer.class)).isZero();
    }
    @Test void ownedInspectionReadsTheLateNativeReturnAfterCancellationWithoutFileIo() throws Exception {
        var staged=staged();var lease=staged.lease();var admission=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class);
        var inspector=new io.saasforge.fileparsing.adapter.toolflow.preprocess.PreprocessNativeInspection(repository(),admission);
        var preparation=new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.NativePreparation(700L,staged.producer().callPlan(),staged.prepared().nativeReference(),staged.producer().callIdentity());
        var candidate=new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.Candidate(runs.find(lease.node().run()).orElseThrow(),
                nodes.find(lease.node()).orElseThrow(),attempts.find(lease.node().run(),lease.attemptId()).orElseThrow(),List.of(preparation));
        jdbc.update("update file_parse_request set status='CANCELLED' where id=100");
        var outcome=inspector.inspect(candidate,preparation);
        assertThat(outcome).isInstanceOf(io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned.class);
        org.mockito.Mockito.verify(admission).confirmOwnedNativeOutcome(7L,10L,io.saasforge.fileparsing.application.scheduling.FileParseResourceContext.OwnerType.REQUEST,
                100L,staged.producer().callPlan(),outcome);
        var changed=new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.NativePreparation(700L,preparation.plan(),preparation.reference(),"forged-call");
        assertThatThrownBy(() -> inspector.inspect(candidate,changed)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void actualRegisteredInspectionRestartsThroughItsNativeFactWithoutAnotherPdfOrStoreCall() throws Exception {
        byte[] pdf;
        try(var document=new org.apache.pdfbox.pdmodel.PDDocument();var bytes=new java.io.ByteArrayOutputStream()) {
            document.addPage(new org.apache.pdfbox.pdmodel.PDPage());document.addPage(new org.apache.pdfbox.pdmodel.PDPage());document.save(bytes);pdf=bytes.toByteArray();
        }
        String sourceHash=io.saasforge.common.crypto.Sha256Digests.bytes(pdf);Files.write(storage.resolve("source.pdf"),pdf);
        jdbc.update("update file_parse_artifact set checksum_sha256=?,size_bytes=? where artifact_id=31",sourceHash,pdf.length);
        jdbc.update("update file_parse_request set current_stage_code='PREPROCESS' where id=100");
        jdbc.update("update file_parse_stage_receipt set stage_code='PREPROCESS',processor_code='flow.preprocess' where id=400");
        var source=new io.saasforge.fileparsing.core.workspace.FileParseArtifact(31L,7L,10L,100L,null,400L,io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.INPUT,
                "controlled-source","application/pdf",pdf.length,sourceHash,null,null,null,null,false,true,Map.of(),"SYSTEM",null,"async-job:900",NOW);
        var tool=new io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfInspectTool();
        var registry=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry(List.of(tool));
        try(var engine=new io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime()) {
            var definition=io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition.parse("""
                    {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"inspect","tool":{"code":"pdf.inspect","version":"1"},
                    "inputs":{"source":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/source"}},"parameters":{},"retry":{"maxAttempts":3}}}
                    """);
            var compiled=new io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler(registry,engine.expressions).compile(
                    new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest(definition,io.saasforge.fileparsing.core.stage.FileParseStageCode.PREPROCESS,
                            new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(tool.descriptor().inputSchema()),io.saasforge.expression.model.ExpressionScopeKey.app(10L),
                            "profile:500",1L,io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits.defaults(),io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest.Mode.PUBLISH));
            var input=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(Map.of("source",Map.of("artifactId","31","checksumSha256",sourceHash)),Map.of(),List.of());
            var owner=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.StageOwner(SCOPE,100L,io.saasforge.fileparsing.core.stage.FileParseStageCode.PREPROCESS);
            var frozen=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot(input().definition(),new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.Payload(JSON.valueToTree(input.values()),262144));
            var run=runs.freeze(owner,compiled,frozen,window());var ref=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(SCOPE,run.id());
            var node=nodes.activate(ref,"body",io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeIdentity.key(compiled.digest(),"body",Map.of()),null,null,null,
                    definition.body().kind(),901L,"async-job:900");
            var nativeCalls=new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService(new MybatisFileParseFlowNativeCallRepository(store,
                    ignored -> new io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver.Resolved(compiled,false,false),registry));
            var files=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseArtifactPort.class);var stores=new java.util.concurrent.atomic.AtomicInteger();
            org.mockito.Mockito.when(files.readContent(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> {
                assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand command=invocation.getArgument(0);
                byte[] bytes=Files.readAllBytes(storage.resolve(command.fileCode().equals("controlled-source")?"source.pdf":"inspection.json"));
                return new io.saasforge.fileparsing.port.FileParseArtifactContent(command.fileCode(),"controlled.pdf",command.fileCode().equals("controlled-source")?"application/pdf":"application/json",
                        bytes.length,io.saasforge.common.crypto.Sha256Digests.bytes(bytes),bytes);
            });
            org.mockito.Mockito.when(files.storeArtifact(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> {
                assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();stores.incrementAndGet();
                io.saasforge.fileparsing.port.StoreFileParseArtifactCommand command=invocation.getArgument(0);Files.write(storage.resolve("inspection.json"),command.bytes());
                return new io.saasforge.fileparsing.port.StoredFileParseArtifact("native-inspection","inspection.json",command.contentType(),command.bytes().length,io.saasforge.common.crypto.Sha256Digests.bytes(command.bytes()));
            });
            var inspections=new java.util.concurrent.atomic.AtomicInteger();var pdfs=new io.saasforge.fileparsing.adapter.capability.FileParsePdfInspector() {
                @Override public Inspection inspect(byte[] bytes,Policy policy) {inspections.incrementAndGet();return super.inspect(bytes,policy);}
            };
            var operations=new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry(List.of(new io.saasforge.fileparsing.adapter.preprocess.PdfInspectPreprocessOperation(pdfs)));
            var resources=new io.saasforge.fileparsing.adapter.persistence.mybatis.resource.PostgresFileParseResourceAdmission(jdbc,tx,CLOCK);
            var policy=new io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy(false,java.util.Set.of(),"cpu:inspection",2,2,100,java.time.Duration.ofMinutes(1),java.time.Duration.ofSeconds(30));
            var execution=org.mockito.Mockito.mock(io.saasforge.asynctask.core.AsyncJob.class);
            org.mockito.Mockito.when(execution.jobId()).thenReturn(901L);org.mockito.Mockito.when(execution.tenantId()).thenReturn(7L);org.mockito.Mockito.when(execution.sourceAppId()).thenReturn(10L);
            org.mockito.Mockito.when(execution.executionScope()).thenReturn(io.saasforge.security.ExecutionScope.APP);org.mockito.Mockito.when(execution.status()).thenReturn(io.saasforge.asynctask.core.AsyncJobStatus.RUNNING);org.mockito.Mockito.when(execution.attempts()).thenReturn(1);
            try(var resourceCalls=new io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls(resources,
                    org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseRequestRepository.class),new io.saasforge.fileparsing.config.FileParsingProperties(),CLOCK,List.of())) {
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease lease=null;Long outputId=null;
                for(int restart=0;restart<2;restart++) {
                    var invocation=new io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParsePreprocessInvocation((r,n,t,i) ->
                            new io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParsePreprocessInvocation.Binding(source,null,0,Map.of(),new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget(1024,10000)),
                            nativeCalls,repository(),new MybatisFileParseFlowArtifactAuthority(store),files,artifactAdapter(files),operations,resources,policy,resourceCalls);
                    try(var prepared=invocation.prepare(run,node,tool,input,execution,NOW.plusSeconds(60))) {
                        if(lease==null)lease=nodes.claim(new io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef(ref,node.id()),new io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority(
                                7,1,900L,1,DEADLINE,901L,1,null,null,io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JSON.valueToTree(prepared.input())),compiled.tools().getFirst().descriptorDigest(),NOW.plusSeconds(60)),CLOCK).orElseThrow();
                        var result=prepared.execute(lease);assertThat(result.failure()).isNull();assertThat(result.value().path("pageCount").asInt()).isEqualTo(2);
                        assertThat(result.value().path("pages").get(1).path("pageIndex").asInt()).isEqualTo(1);
                        if(outputId==null)outputId=result.createdArtifactIds().getFirst();else assertThat(result.createdArtifactIds()).containsExactly(outputId);
                    }
                }
                assertThat(inspections).hasValue(1);assertThat(stores).hasValue(1);
                assertThat(jdbc.queryForObject("select count(*) from file_parse_preprocess_unit",Integer.class)).isEqualTo(1);
                assertThat(resources.hasUnknownCalls(7L,10L,100L)).isFalse();
                assertThat(jdbc.queryForObject("select count(*) from file_parse_preprocess_unit_output",Integer.class)).isEqualTo(1);
            }
        }
    }
    @Test void reversePagePublicationPreservesOriginalPageOrderWithoutCreatingDocumentGroups() throws Exception {
        var run=freeze();var first=nodes.claim(ready(run),authority(),CLOCK).orElseThrow();var ref=first.node().run();
        var secondNode=nodes.activate(ref,"body/steps/second","b".repeat(64),null,null,null,
                io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Kind.TOOL,902L,"async-job:900");
        var secondAuthority=new io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority(7,1,900L,1,DEADLINE,902L,1,null,null,HASH,HASH,NOW.plusSeconds(60));
        var second=nodes.claim(new io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef(ref,secondNode.id()),secondAuthority,CLOCK).orElseThrow();
        var page0=page(first,0);var page1=page(second,1);
        repository().recordReturned(page1.producer(),page1.prepared());
        var accepted1=artifactAdapter(page1,new java.util.concurrent.atomic.AtomicInteger(),false).publish(second,page1.prepared());
        assertThat(jdbc.queryForObject("select count(*) from file_parse_group where request_id=100",Integer.class)).isZero();
        repository().recordReturned(page0.producer(),page0.prepared());
        var accepted0=artifactAdapter(page0,new java.util.concurrent.atomic.AtomicInteger(),false).publish(first,page0.prepared());
        assertThat(accepted1.pageIndex()).isEqualTo(1);assertThat(accepted0.pageIndex()).isZero();
        assertThat(jdbc.queryForList("select relation_order from file_parse_artifact_relation where parent_artifact_id=31 order by relation_order",Integer.class)).containsExactly(0,1);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_group where request_id=100",Integer.class)).isZero();
    }
    @Test void imageGeometryIsCheckedAgainstTheActualStoredRasterBeforePublication() throws Exception {
        var lease=nodes.claim(ready(freeze()),authority(),CLOCK).orElseThrow();var staged=page(lease,0,true);
        repository().recordReturned(staged.producer(),staged.prepared());
        assertThatThrownBy(() -> artifactAdapter(staged,new java.util.concurrent.atomic.AtomicInteger(),false).publish(lease,staged.prepared()))
                .hasMessage("FLOW_NATIVE_ACTUAL_GEOMETRY_CHANGED");
        assertThat(jdbc.queryForObject("select count(*) from file_parse_preprocess_unit_output",Integer.class)).isZero();
    }
    private Staged page(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease lease,int page) throws Exception {return page(lease,page,false);}
    private Staged page(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease lease,int page,boolean wrongDimensions) throws Exception {
        var operation=new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity("pdfbox.render","1",HASH);
        var recipe=new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe("atomic-render","1",List.of(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step(operation,Map.of())));
        var plan=new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan("page:"+page,31L,HASH,page,page,recipe,
                io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.PREPROCESS_PAGE,io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType.PDF_RENDERED_PAGE);
        var call=new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan("PREPROCESS_UNIT","pdfbox.render","1",HASH,HASH,"preprocess",1,lease.authority().leaseUntil());
        var producer=repository().prepare(lease,"flow-call:page:"+page,call,plan,new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget(1024,10000)).fact();
        byte[] bytes;try(var output=new java.io.ByteArrayOutputStream()) {javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(10,10,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",output);bytes=output.toByteArray();}
        String hash=io.saasforge.common.crypto.Sha256Digests.bytes(bytes);var geometry=io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry.scale(10,10,wrongDimensions?5:10,wrongDimensions?5:10);
        repository().reserveOutput(lease,producer.unit().id(),new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessOutput("image/png",bytes.length,hash,geometry,Map.of("pdfPageIndex",page)));
        var file=storage.resolve("page-"+page+".png");Files.write(file,bytes);
        var reference=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference("PREPROCESS_UNIT",producer.unit().id(),
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse.DISPATCH,call.slot(),HASH);
        var prepared=new io.saasforge.fileparsing.core.toolflow.proof.PreparedNativeArtifact(lease.node(),lease.attemptId(),reference,plan.digest(),31L,HASH,
                plan.outputRole(),"controlled-page-"+page,file.getFileName().toString(),"image/png",bytes.length,hash,page,page,geometry,Map.of("pdfPageIndex",page));
        return new Staged(lease,producer,prepared,file);
    }
    record Staged(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease lease,
            io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository.NativeFact producer,
            io.saasforge.fileparsing.core.toolflow.proof.PreparedNativeArtifact prepared,Path file) { }
    private Staged staged() throws Exception {return staged(true);}
    private Staged staged(boolean recordReturn) throws Exception {
        var lease=nodes.claim(ready(freeze()),authority(),CLOCK).orElseThrow();var repository=repository();var plan=nativePlan();
        var call=new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan("PREPROCESS_UNIT","pdfbox.inspect","1",HASH,HASH,"preprocess",1,lease.authority().leaseUntil());
        var producer=repository.prepare(lease,"flow-call:inspection",call,plan,new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget(1024,10000)).fact();
        byte[] bytes="{\"pageCount\":1}".getBytes(java.nio.charset.StandardCharsets.UTF_8);String hash=io.saasforge.common.crypto.Sha256Digests.bytes(bytes);
        repository.reserveOutput(lease,producer.unit().id(),new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessOutput("application/json",bytes.length,hash,null,Map.of("pageCount",1)));
        var file=storage.resolve("stored-inspection.json");Files.write(file,bytes);
        var reference=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference("PREPROCESS_UNIT",producer.unit().id(),
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse.DISPATCH,"preprocess:1",HASH);
        var prepared=new io.saasforge.fileparsing.core.toolflow.proof.PreparedNativeArtifact(lease.node(),lease.attemptId(),reference,plan.digest(),31L,HASH,
                io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EVIDENCE,"controlled-stored-file","inspection.json","application/json",bytes.length,hash,null,0,null,Map.of("pageCount",1));
        if(recordReturn)repository.recordReturned(producer,prepared);return new Staged(lease,producer,prepared,file);
    }
    private io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter artifactAdapter(Staged staged,java.util.concurrent.atomic.AtomicInteger reads,boolean cancel) {
        var files=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseArtifactPort.class);
        org.mockito.Mockito.when(files.readContent(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();reads.incrementAndGet();
            if(cancel)jdbc.update("update file_parse_request set status='CANCELLED' where id=100");
            var value=staged.prepared();return new io.saasforge.fileparsing.port.FileParseArtifactContent(value.fileCode(),value.safeFilename(),value.contentType(),value.sizeBytes(),value.checksumSha256(),Files.readAllBytes(staged.file()));
        });
        return artifactAdapter(files);
    }
    private io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter artifactAdapter(io.saasforge.fileparsing.port.FileParseArtifactPort files) {
        return productionArtifactAdapter(files);
    }
    private io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.MybatisFileParseFlowPreprocessRepository repository() {
        return preprocessRepository();
    }
    private io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan nativePlan() {
        var operation=new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity("pdfbox.inspect","1",HASH);
        var recipe=new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe("atomic-inspection","1",List.of(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step(operation,Map.of())));
        return new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan("flow-inspection",31L,HASH,null,0,recipe,
                io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EVIDENCE,io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType.EVIDENCE_OF);
    }
    private void sourceArtifact(Long id) {
        jdbc.update("""
                insert into file_parse_artifact(artifact_id,tenant_id,source_app_id,request_id,stage_receipt_id,artifact_role,file_code,content_type,size_bytes,
                    checksum_sha256,groupable,restricted,safe_summary,produced_by_type,produced_by_id,produced_by_ref,created_at)
                values (?,7,10,100,400,'INPUT','controlled-source','application/pdf',10,?,false,true,'{}','SYSTEM',null,'async-job:900',?)
                """,id,HASH,at(NOW));
    }
}
