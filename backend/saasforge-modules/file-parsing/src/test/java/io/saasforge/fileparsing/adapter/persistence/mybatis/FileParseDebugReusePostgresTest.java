package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.fileparsing.application.debug.FileParseDebugReuseService;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.OwnerType;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Native PG owners, File and pins; only object storage uses the inherited in-memory fixture. */
class FileParseDebugReusePostgresTest extends FileParseDebugOutputPostgresSupport {
    FileParseDebugReuseService reuse() {
        return new FileParseDebugReuseService(debug,jobs,outputService(),caseSource,debugFiles,debugFiles,Clock.fixed(NOW,ZoneOffset.UTC),new io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugInflightCallLookup(aiInvocations));
    }
    FileParseDebugRecords.Scope completed(CaseState state) {
        var execution=running(true);
        outputService().publish(outputService().prepare(execution,"{}".getBytes(),"[]".getBytes(),1024),state,() -> {});
        assertThat(debug.finish(execution.scope(),800L,0,NOW)).isTrue();
        return execution.scope();
    }
    void insertResume(Long oldId,Long newId) {
        var old=debug.findRun(new FileParseDebugRecords.Scope(7L,10L),oldId).orElseThrow();
        var run=new FileParseDebugRecords.Run(newId,old.scope(),old.mode(),FileParseDebugRecords.RunState.PENDING,"resume-"+newId,
                old.frozenDigest(),old.frozenDefinition(),9L,newId+1,oldId,old.reuseDepth()+1,0,old.caseCount(),0,0,0,0,0,
                NOW,NOW.plusSeconds(600),null,null,null);
        jobs.insert(AsyncJob.create(new SubmitAsyncJobCommand(7L,10L,"file-parsing.debug","FILE_PARSE_DEBUG_RUN",newId.toString(),
                Map.of("runId",newId.toString(),"frozenDigest",run.frozenDigest(),"mediaIdentityContractVersion",1),3,"resume-job-"+newId,
                AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(10)),newId+1,new AsyncJobRequester(PrincipalType.SYS_USER,9L),null,NOW));
        debug.insertRun(run);
    }
    @Test void cancelledCaseRetainsOriginalTechnicalFilesAndChargesTheirBytesInTheNewRun() {
        var execution=running();var scope=execution.scope();var actor=context(10,7);
        var system=io.saasforge.security.SecurityContext.systemExecution(actor.tenantContext(),actor.appContext(),actor.traceId(),execution.executionReference()+":INPUT_TEXT");
        var bytes="retained native text".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var staged=tx.execute(status -> debugFiles.reserve(system,800L,802L,io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role.INPUT_TEXT,bytes,1024));
        debugFiles.upload(staged,bytes);
        var run=debug.findRun(scope,800L).orElseThrow();
        var source=artifacts.findById(7L,10L,100L,103L).orElseThrow();
        var plan=JSON.treeToValue(run.frozenDefinition().path("cases").get(0),io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Case.class).plans().getFirst();
        var file=new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile(880L,scope,800L,802L,
                io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Side.CANDIDATE,plan.digest(),"root-a","extract",
                source.checksumSha256(),source.checksumSha256(),source.requestId(),source.artifactId(),source.checksumSha256(),source.checksumSha256(),
                staged.role(),null,staged.fileId(),staged.fileCode(),staged.digest(),staged.sizeBytes(),null,execution.executionReference(),NOW,null,null);
        tx.executeWithoutResult(status -> {
            debugFiles.complete(List.of(staged),source.requestId());debug.insertTechnicalFile(file);
            debug.bindPins(scope,OwnerType.RUN,800L,run.frozenDigest(),file.dependencies(),null,execution.executionReference(),NOW);
        });
        assertThat(debug.cancel(scope,800L,9L,NOW)).isTrue();
        var service=reuse();var prepared=service.prepare(actor,800L,1024);
        tx.executeWithoutResult(status -> {insertResume(800L,900L);service.admit(actor,prepared,900L,List.of(902L));});
        var item=debug.pageRunCases(scope,900L,0,100).getFirst();
        assertThat(item.state()).isEqualTo(CaseState.PENDING);assertThat(item.reusedFromRunCaseId()).isNull();
        assertThat(item.outputBytes()).isEqualTo(bytes.length);
        assertThat(debug.findRun(scope,900L).orElseThrow().outputBytes()).isEqualTo(bytes.length);
        assertThat(debug.technicalFiles(scope,900L,902L)).isEmpty();
        assertThat(debug.findTechnicalFile(scope,800L,802L,880L)).contains(file);
        var pins=debug.pinnedDependencies(scope,OwnerType.RUN,900L);
        assertThat(pins).containsAll(file.dependencies());
        assertThat(pins).contains(io.saasforge.fileparsing.application.debug.FileParseDebugResumeChain.caseDependency(source.requestId(),debug.pageRunCases(scope,800L,0,100).getFirst()));
        tx.executeWithoutResult(status -> debug.releasePins(scope,OwnerType.RUN,800L,9L,null,NOW));
        assertThat(debug.hasRunRetentionBlockers(scope,800L)).isTrue();
        assertThat(debugFiles.read(actor,800L,802L,file.role(),file.fileCode(),file.digest(),1024)).isEqualTo(bytes);
        // A second cancelled resume must carry the same original File closure and charge it again, without copying its row/body.
        assertThat(debug.cancel(scope,900L,9L,NOW)).isTrue();
        var next=service.prepare(actor,900L,1024);
        tx.executeWithoutResult(status -> {insertResume(900L,1000L);service.admit(actor,next,1000L,List.of(1002L));});
        assertThat(debug.pageRunCases(scope,1000L,0,100).getFirst().outputBytes()).isEqualTo(bytes.length);
        assertThat(debug.findRun(scope,1000L).orElseThrow().outputBytes()).isEqualTo(bytes.length);
        assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,1000L)).containsAll(file.dependencies());
        assertThat(debug.technicalFiles(scope,1000L,1002L)).isEmpty();
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            insertResume(900L,1100L);
            var sourceItem=debug.pageRunCases(scope,900L,0,100).getFirst();
            debug.insertRunCase(new FileParseDebugRecords.RunCase(1102L,scope,1100L,0,sourceItem.revisionId(),CaseState.PENDING,0,
                    null,null,null,null,null,null,null,bytes.length,null,null));
        })).hasMessage("DEBUG_REUSE_TECHNICAL_CLOSURE_CHANGED");
        assertThat(debug.findRun(scope,1100L)).isEmpty();
    }
    @Test void resumedPendingCasePinsItsOriginalCaseEvenBeforeAnyRawFileWasPublished() {
        var execution=running();var scope=execution.scope();
        var lease=new FileParseDebugRecords.Lease(debug.pageRunCases(scope,800L,0,100).getFirst(),0);
        assertThat(debug.completeCase(lease,CaseState.ERROR,null,null,null,null,0,"KNOWN_RETURN_NOT_PROJECTED",NOW)).isTrue();
        assertThat(debug.finish(scope,800L,0,NOW)).isTrue();
        var original=debug.pageRunCases(scope,800L,0,100).getFirst();
        var request=debug.findRevision(scope,original.revisionId()).orElseThrow().sourceRequestId();
        assertThat(debug.technicalFiles(scope,800L,802L)).isEmpty();
        var service=reuse();var prepared=service.prepare(context(10,7),800L,1024);
        tx.executeWithoutResult(status -> {insertResume(800L,900L);service.admit(context(10,7),prepared,900L,List.of(902L));});
        var item=debug.pageRunCases(scope,900L,0,100).getFirst();
        assertThat(item.state()).isEqualTo(CaseState.PENDING);assertThat(item.reusedFromRunCaseId()).isNull();assertThat(item.outputBytes()).isZero();
        assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,900L)).contains(
                io.saasforge.fileparsing.application.debug.FileParseDebugResumeChain.caseDependency(request,original));
        tx.executeWithoutResult(status -> debug.releasePins(scope,OwnerType.RUN,800L,9L,null,NOW));
        assertThat(debug.hasRunRetentionBlockers(scope,800L)).isTrue();
        assertThat(debug.pinnedDependencies(new FileParseDebugRecords.Scope(7L,20L),OwnerType.RUN,900L)).isEmpty();
    }
    @Test void unresolvedCallsBlockPreparationAndAChangedAdmissionRollsBackTheNewRun() {
        var scope=completed(CaseState.PASS);var unresolved=new java.util.concurrent.atomic.AtomicBoolean(true);
        var outputs=org.mockito.Mockito.spy(outputService());
        var service=new FileParseDebugReuseService(debug,jobs,outputs,caseSource,debugFiles,debugFiles,Clock.fixed(NOW,ZoneOffset.UTC),
                (selected,id) -> unresolved.get());
        assertThatThrownBy(() -> service.prepare(context(10,7),800L,1024)).hasMessage("DEBUG_REUSE_NATIVE_OUTCOME_UNCONFIRMED");
        org.mockito.Mockito.verifyNoInteractions(outputs);
        unresolved.set(false);var prepared=service.prepare(context(10,7),800L,1024);unresolved.set(true);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {insertResume(800L,900L);service.admit(context(10,7),prepared,900L,List.of(902L));}))
                .hasMessage("DEBUG_REUSE_NATIVE_OUTCOME_UNCONFIRMED");
        assertThat(debug.findRun(scope,900L)).isEmpty();assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,900L)).isEmpty();
        assertThat(debug.pageRunCases(scope,800L,0,100).getFirst().state()).isEqualTo(CaseState.PASS);
    }
    @Test void anUnresolvedAncestorCannotBeHiddenByAnotherCompletedResume() {
        var scope=completed(CaseState.PASS);var service=reuse();var prepared=service.prepare(context(10,7),800L,1024);
        tx.executeWithoutResult(status -> {insertResume(800L,900L);service.admit(context(10,7),prepared,900L,List.of(902L));});
        debug.finish(scope,900L,0,NOW);
        var guarded=new FileParseDebugReuseService(debug,jobs,outputService(),caseSource,debugFiles,debugFiles,Clock.fixed(NOW,ZoneOffset.UTC),
                (selected,id) -> id.equals(800L));
        assertThatThrownBy(() -> guarded.prepare(context(10,7),900L,1024)).hasMessage("DEBUG_REUSE_NATIVE_OUTCOME_UNCONFIRMED");
    }
    @Test void passReuseKeepsRealFilesAndNewOwnerReadsAfterOldPinsReleaseAndArchive() {
        var scope=completed(CaseState.PASS); var service=reuse(); var old=debug.pageRunCases(scope,800L,0,100).getFirst();
        var prepared=service.prepare(context(10,7),800L,1024);
        tx.executeWithoutResult(s -> { insertResume(800L,900L); service.admit(context(10,7),prepared,900L,List.of(902L)); });
        var item=debug.pageRunCases(scope,900L,0,100).getFirst();
        assertThat(item.state()).isEqualTo(CaseState.PASS); assertThat(item.reusedFromRunCaseId()).isEqualTo(802L);
        assertThat(item.outputFileCode()).isEqualTo(old.outputFileCode()); assertThat(item.attempt()).isZero();
        assertThat(debug.findRun(scope,900L).orElseThrow().outputBytes()).isEqualTo(4);
        assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,900L)).anyMatch(p -> p.kind()==FileParseDebugRecords.DependencyKind.REUSED_RUN_CASE && p.dependencyId().equals(802L));
        tx.executeWithoutResult(s -> debug.releasePins(scope,OwnerType.RUN,800L,9L,null,NOW));
        var revision=debug.findRevision(scope,item.revisionId()).orElseThrow(); cases.archive(context(10,7),revision.caseId(),1);
        assertThat(outputService().read(context(10,7),900L,902L,false,1024)).isEqualTo("{}".getBytes());
        assertThat(outputService().read(context(10,7),900L,902L,true,1024)).isEqualTo("[]".getBytes());
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> nativeFiles.unbindActiveRole(context(10,7),"FILE_PARSE_DEBUG_RUN","800","CASE_802_OUTPUT"))).isInstanceOf(RuntimeException.class);
        assertThat(debug.hasRunRetentionBlockers(scope,800L)).isTrue();
        assertThat(debug.hasCaseRetentionBlockers(scope,revision.caseId())).isTrue();
    }
    @Test void failIsReusableButErrorsArePendingAndNeverCopyAnEnvelope() {
        var execution=running(false,2); var output=outputService();
        output.publish(output.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024),CaseState.FAIL,() -> {});
        var lease=debug.claimCase(execution.scope(),800L,803L,0,NOW,NOW.plusSeconds(60)).orElseThrow();
        assertThat(debug.completeCase(lease,CaseState.ERROR,null,null,null,null,0,"TEST_ERROR",NOW)).isTrue();
        assertThat(debug.finish(execution.scope(),800L,0,NOW)).isTrue();
        var service=reuse(); var prepared=service.prepare(context(10,7),800L,1024);
        tx.executeWithoutResult(s -> { insertResume(800L,900L); service.admit(context(10,7),prepared,900L,List.of(902L,903L)); });
        var items=debug.pageRunCases(execution.scope(),900L,0,100);
        assertThat(items).extracting(FileParseDebugRecords.RunCase::state).containsExactly(CaseState.FAIL,CaseState.PENDING);
        assertThat(items.get(1).reusedFromRunCaseId()).isNull(); assertThat(items.get(1).outputFileCode()).isNull();
        assertThat(debug.findRun(execution.scope(),900L).orElseThrow().outputBytes()).isEqualTo(4);
    }
    @Test void actualPendingJobAndFrozenFenceRollBackAllNewReferences() {
        var scope=completed(CaseState.PASS); var service=reuse(); var prepared=service.prepare(context(10,7),800L,1024);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            insertResume(800L,900L); jdbc.update("update async_job set payload=jsonb_set(payload,'{frozenDigest}','\"forged\"') where job_id=901");
            service.admit(context(10,7),prepared,900L,List.of(902L));
        })).isInstanceOf(RuntimeException.class);
        assertThat(debug.findRun(scope,900L)).isEmpty(); assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,900L)).isEmpty();
        assertThat(debug.pageRunCases(scope,800L,0,100).getFirst().state()).isEqualTo(CaseState.PASS);
    }
    @Test void changedBytesCurrentBaselineAuthorityAndCrossScopeRejectPreparation() {
        var scope=completed(CaseState.PASS); var service=reuse();
        for (var actor:List.of(context(20,7),context(10,8))) assertThatThrownBy(() -> service.prepare(actor,800L,1024)).isInstanceOf(RuntimeException.class);
        var old=debug.pageRunCases(scope,800L,0,100).getFirst(); var asset=fileRepository.findAssetByCode(7L,old.outputFileCode()).orElseThrow();
        objects.put(asset.objectKey(),"!".getBytes()); assertThatThrownBy(() -> service.prepare(context(10,7),800L,1024)).isInstanceOf(RuntimeException.class);
        objects.put(asset.objectKey(),"{}".getBytes());
        org.mockito.Mockito.doThrow(new SecurityException("BASELINE_REVOKED")).when(otherHandler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        assertThatThrownBy(() -> service.prepare(context(10,7),800L,1024)).hasMessage("BASELINE_REVOKED");
    }

    @Test void changedSummaryCountsCannotBeReusedAsCompletedFacts() {
        completed(CaseState.PASS);
        jdbc.update("update file_parse_debug_run set pass_count=0,fail_count=1 where id=800");
        assertThatThrownBy(() -> reuse().prepare(context(10,7),800L,1024)).isInstanceOf(RuntimeException.class);
    }
    @Test void archiveMayWinAdmissionRaceWithoutRevokingAlreadyPinnedHistory() throws Exception {
        var scope=completed(CaseState.PASS); var service=reuse(); var prepared=service.prepare(context(10,7),800L,1024);
        var revision=debug.findRevision(scope,debug.pageRunCases(scope,800L,0,100).getFirst().revisionId()).orElseThrow();
        var held=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var archive=pool.submit(() -> tx.executeWithoutResult(s -> {
                cases.archive(context(10,7),revision.caseId(),1); held.countDown(); await(release);
            }));
            await(held);
            var admission=pool.submit(() -> tx.executeWithoutResult(s -> { insertResume(800L,900L); service.admit(context(10,7),prepared,900L,List.of(902L)); }));
            try { assertWaitingForLock(admission,"file_parse_request"); } finally { release.countDown(); }
            archive.get(10,java.util.concurrent.TimeUnit.SECONDS); admission.get(10,java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(outputService().read(context(10,7),900L,902L,false,1024)).isEqualTo("{}".getBytes());
        assertThat(service.prepare(context(10,7),800L,1024)).isNotNull();
    }
    @Test void oldReferenceReleaseWinsAndPreparedAdmissionRollsBack() throws Exception {
        var scope=completed(CaseState.PASS); var service=reuse(); var prepared=service.prepare(context(10,7),800L,1024);
        var held=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var retiring=pool.submit(() -> tx.executeWithoutResult(s -> {
                debug.releasePins(scope,OwnerType.RUN,800L,9L,null,NOW); held.countDown(); await(release);
            }));
            await(held);
            var admission=pool.submit(() -> tx.executeWithoutResult(s -> { insertResume(800L,900L); service.admit(context(10,7),prepared,900L,List.of(902L)); }));
            try { assertWaitingForLock(admission,"file_parse_request"); } finally { release.countDown(); }
            retiring.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThatThrownBy(() -> admission.get(10,java.util.concurrent.TimeUnit.SECONDS)).hasRootCauseMessage("DEBUG_REUSE_OWNER_UNAVAILABLE");
        }
        assertThat(debug.findRun(scope,900L)).isEmpty(); assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,900L)).isEmpty();
    }
    @Test void admissionWinsBeforeOldReferenceReleaseAndRetainsCompleteClosure() throws Exception {
        var scope=completed(CaseState.PASS); var service=reuse(); var prepared=service.prepare(context(10,7),800L,1024);
        var held=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var admission=pool.submit(() -> tx.executeWithoutResult(s -> {
                insertResume(800L,900L); service.admit(context(10,7),prepared,900L,List.of(902L)); held.countDown(); await(release);
            }));
            await(held);
            var retiring=pool.submit(() -> tx.executeWithoutResult(s -> debug.releasePins(scope,OwnerType.RUN,800L,9L,null,NOW)));
            try { assertWaitingForLock(retiring,"file_parse_request"); } finally { release.countDown(); }
            admission.get(10,java.util.concurrent.TimeUnit.SECONDS); retiring.get(10,java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,900L)).hasSize(13);
        assertThat(outputService().read(context(10,7),900L,902L,false,1024)).isEqualTo("{}".getBytes());
    }
    @Test void boundedChainUsesRealVisitedOwnersAndRejectsNinthResumeAndForgedCase() {
        var scope=completed(CaseState.PASS); var service=reuse(); long previous=800;
        for (int depth=1;depth<=8;depth++) {
            long oldId=previous; long id=800+depth*100;
            var prepared=service.prepare(context(10,7),oldId,1024);
            tx.executeWithoutResult(s -> { insertResume(oldId,id); service.admit(context(10,7),prepared,id,List.of(id+2)); });
            assertThat(debug.finish(scope,id,0,NOW)).isTrue(); previous=id;
        }
        assertThat(outputService().read(context(10,7),1600L,1602L,false,1024)).isEqualTo("{}".getBytes());
        assertThatThrownBy(() -> service.prepare(context(10,7),1600L,1024)).isInstanceOf(RuntimeException.class);
        jdbc.update("update file_parse_debug_run_case set reused_from_run_case_id=902 where id=1002");
        // Same valid edge remains readable, then corrupt it to a real case in the wrong ancestor.
        assertThat(outputService().read(context(10,7),1600L,1602L,false,1024)).isEqualTo("{}".getBytes());
        jdbc.update("update file_parse_debug_run_case set reused_from_run_case_id=802 where id=1002");
        assertThatThrownBy(() -> outputService().read(context(10,7),1600L,1602L,false,1024)).isInstanceOf(RuntimeException.class);
    }
    @Test void duplicateIdsRollBackAndFreshAuthorityIsRecheckedAfterFileWait() throws Exception {
        var scope=completed(CaseState.PASS); var service=reuse(); var prepared=service.prepare(context(10,7),800L,1024);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> { insertResume(800L,900L); service.admit(context(10,7),prepared,900L,List.of(802L)); })).isInstanceOf(RuntimeException.class);
        var code=debug.pageRunCases(scope,800L,0,100).getFirst().outputFileCode();
        long fileId=fileRepository.findAssetByCode(7L,code).orElseThrow().fileId();
        var held=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var blocker=pool.submit(() -> tx.executeWithoutResult(s -> { jdbc.queryForList("select id from file_asset where id=? for update",fileId); held.countDown(); await(release); }));
            await(held);
            var admission=pool.submit(() -> tx.executeWithoutResult(s -> { insertResume(800L,900L); service.admit(context(10,7),prepared,900L,List.of(902L)); }));
            try {
                assertWaitingForLock(admission,"file_asset");
                org.mockito.Mockito.doThrow(new SecurityException("BASELINE_REVOKED")).when(otherHandler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
            } finally { release.countDown(); }
            blocker.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThatThrownBy(() -> admission.get(10,java.util.concurrent.TimeUnit.SECONDS)).hasRootCauseMessage("BASELINE_REVOKED");
        }
        assertThat(debug.findRun(scope,900L)).isEmpty();
    }

    @Test void fractionalMediaContractIsNotCurrentPendingJobIdentity() {
        completed(CaseState.PASS); var service=reuse(); var prepared=service.prepare(context(10,7),800L,1024);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            insertResume(800L,900L);
            jdbc.update("update async_job set payload=jsonb_set(payload,'{mediaIdentityContractVersion}','1.5') where job_id=901");
            service.admit(context(10,7),prepared,900L,List.of(902L));
        })).isInstanceOf(RuntimeException.class);
    }
    @Test void nearLimitPersistedBudgetIsNotResetOrDoubleCountedByReuseAdmission() {
        var first=running(false,2); var output=outputService();
        output.publish(output.prepare(first,"{}".getBytes(),"[]".getBytes(),1024),CaseState.PASS,() -> {});
        var lease=debug.claimCase(first.scope(),800L,803L,0,NOW,NOW.plusSeconds(60)).orElseThrow();
        var second=new io.saasforge.fileparsing.application.debug.FileParseDebugExecution(first.scope(),800L,803L,801L,0,lease.attempt(),lease.runCase().leaseToken(), 1);
        output.publish(output.prepare(second,"{}".getBytes(),"[]".getBytes(),1024),CaseState.FAIL,() -> {});
        assertThat(debug.finish(first.scope(),800L,0,NOW)).isTrue();
        var service=reuse(); var prepared=service.prepare(context(10,7),800L,1024);
        // Explicit near-limit accounting fixture injects existing technical bytes at the first insert;
        // no 200 MiB body is allocated or claimed as object-store evidence.
        jdbc.execute("create function test_reuse_budget() returns trigger language plpgsql as $$ begin if new.run_id=900 and new.case_order=0 then update file_parse_debug_run set output_bytes=209715193 where id=900; end if; return new; end $$");
        jdbc.execute("create trigger test_reuse_budget before insert on file_parse_debug_run_case for each row execute function test_reuse_budget()");
        try {
            assertThatThrownBy(() -> tx.executeWithoutResult(s -> { insertResume(800L,900L); service.admit(context(10,7),prepared,900L,List.of(902L,903L)); }))
                    .hasMessage("DEBUG_RUN_OUTPUT_BUDGET_EXCEEDED");
        } finally { jdbc.execute("drop trigger test_reuse_budget on file_parse_debug_run_case"); jdbc.execute("drop function test_reuse_budget()"); }
        assertThat(debug.findRun(first.scope(),900L)).isEmpty(); assertThat(debug.pinnedDependencies(first.scope(),OwnerType.RUN,900L)).isEmpty();
        tx.executeWithoutResult(s -> { insertResume(800L,900L); service.admit(context(10,7),prepared,900L,List.of(902L,903L)); });
        assertThat(debug.findRun(first.scope(),900L).orElseThrow().outputBytes()).isEqualTo(8);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> service.admit(context(10,7),prepared,900L,List.of(904L,905L)))).isInstanceOf(RuntimeException.class);
        assertThat(debug.findRun(first.scope(),900L).orElseThrow().outputBytes()).isEqualTo(8);
    }
    @Test void oldStatusAndNewFrozenGoldenChangesCannotUsePreparedFacts() {
        var scope=completed(CaseState.PASS); var service=reuse(); var prepared=service.prepare(context(10,7),800L,1024);
        jdbc.update("update file_parse_debug_run_case set state='FAIL' where id=802");
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> { insertResume(800L,900L); service.admit(context(10,7),prepared,900L,List.of(902L)); })).isInstanceOf(RuntimeException.class);
        jdbc.update("update file_parse_debug_run_case set state='PASS' where id=802");
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            insertResume(800L,900L);
            var frozen=(tools.jackson.databind.node.ObjectNode)debug.findRun(scope,900L).orElseThrow().frozenDefinition();
            ((tools.jackson.databind.node.ObjectNode)frozen.path("cases").get(0)).put("revisionId","99999");
            jdbc.update("update file_parse_debug_run set frozen_definition=?::jsonb,frozen_digest=? where id=900",JSON.writeValueAsString(frozen),io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(frozen));
            service.admit(context(10,7),prepared,900L,List.of(902L));
        })).isInstanceOf(RuntimeException.class);
        assertThat(debug.findRun(scope,900L)).isEmpty();
    }
    @Test void retiredHistoricalGoldenCanResumeButMissingExpectedAndCorruptedChainCannot() {
        var scope=completed(CaseState.PASS); var item=debug.pageRunCases(scope,800L,0,100).getFirst();
        var revision=debug.findRevision(scope,item.revisionId()).orElseThrow();
        cases.append(context(10,7),revision.caseId(),new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Append(1,selection(),FileParseDebugRecords.Mode.RULE_REPLAY,
                JSON.readTree("{\"changed\":true}"),io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact()));
        cases.retire(context(10,7),revision.revisionId(),2);
        var service=reuse(); var prepared=service.prepare(context(10,7),800L,1024);
        tx.executeWithoutResult(s -> { insertResume(800L,900L); service.admit(context(10,7),prepared,900L,List.of(902L)); });
        assertThat(outputService().read(context(10,7),900L,902L,false,1024)).isEqualTo("{}".getBytes());
        assertThat(debug.finish(scope,900L,0,NOW)).isTrue();
        jdbc.update("update file_parse_debug_run set resume_from_run_id=900 where id=800");
        assertThatThrownBy(() -> service.prepare(context(10,7),900L,1024)).isInstanceOf(RuntimeException.class);
        jdbc.update("update file_parse_debug_run set resume_from_run_id=null where id=800");
        var expected=fileRepository.findAssetByCode(7L,revision.expectedFileCode()).orElseThrow();
        objects.remove(expected.objectKey()); assertThatThrownBy(() -> service.prepare(context(10,7),900L,1024)).isInstanceOf(RuntimeException.class);
    }
    @Test void cancelledUnstartedCasesStayPendingAndJobMustRemainPending() {
        var execution=running(false,2); assertThat(debug.cancel(execution.scope(),800L,9L,NOW)).isTrue();
        var service=reuse(); var prepared=service.prepare(context(10,7),800L,1024);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            insertResume(800L,900L); assertThat(jobs.claimById(901L,NOW)).isPresent(); service.admit(context(10,7),prepared,900L,List.of(902L,903L));
        })).isInstanceOf(RuntimeException.class);
        tx.executeWithoutResult(s -> { insertResume(800L,900L); service.admit(context(10,7),prepared,900L,List.of(902L,903L)); });
        assertThat(debug.pageRunCases(execution.scope(),900L,0,100)).extracting(FileParseDebugRecords.RunCase::state).containsExactly(CaseState.PENDING,CaseState.PENDING);
        assertThat(debug.findRun(execution.scope(),900L).orElseThrow().outputBytes()).isZero();
    }

    @Test void frozenPlanCannotReferenceArtifactsOutsideActualGoldenClosure() {
        completed(CaseState.PASS);
        var frozen=(tools.jackson.databind.node.ObjectNode)debug.findRun(new FileParseDebugRecords.Scope(7L,10L),800L).orElseThrow().frozenDefinition();
        ((tools.jackson.databind.node.ObjectNode)frozen.path("cases").get(0).path("plans").get(0)).putArray("artifactIds").add(999999L);
        jdbc.update("update file_parse_debug_run set frozen_definition=?::jsonb,frozen_digest=? where id=800",JSON.writeValueAsString(frozen),io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(frozen));
        assertThatThrownBy(() -> reuse().prepare(context(10,7),800L,1024)).isInstanceOf(RuntimeException.class);
    }
    @Test void stagingOwnersBlockRetentionUntilPublishedAndQueriesAreScoped() {
        var execution=running(); var output=outputService(); var prepared=output.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        assertThat(debug.hasRunRetentionBlockers(execution.scope(),800L)).isTrue();
        assertThat(debug.hasRunRetentionBlockers(new FileParseDebugRecords.Scope(8L,10L),800L)).isFalse();
        assertThat(debug.hasRunRetentionBlockers(new FileParseDebugRecords.Scope(7L,20L),800L)).isFalse();
        output.publish(prepared,CaseState.PASS,() -> {});
        assertThat(debug.hasRunRetentionBlockers(execution.scope(),800L)).isFalse();
    }
    @Test void reusedPinsProtectDeleteReplaceExactBindingsAndPermitUnrelatedDetach() {
        var scope=completed(CaseState.PASS); var service=reuse(); var prepared=service.prepare(context(10,7),800L,1024);
        tx.executeWithoutResult(s -> { insertResume(800L,900L); service.admit(context(10,7),prepared,900L,List.of(902L)); debug.releasePins(scope,OwnerType.RUN,800L,9L,null,NOW); });
        var item=debug.pageRunCases(scope,900L,0,100).getFirst(); var asset=fileRepository.findAssetByCode(7L,item.outputFileCode()).orElseThrow();
        var original=context(10,7);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> nativeFiles.deleteInternal(new io.saasforge.file.application.DeleteInternalFilesCommand(7L,"FILE_PARSE_DEBUG_RUN","800",java.util.Set.of("CASE_802_OUTPUT","CASE_802_DIFF"),"reuse-test"),
                new io.saasforge.file.application.InternalFileExecutionContext(original.appContext(),"reuse-delete-test")))).isInstanceOf(RuntimeException.class);
        var binding=new io.saasforge.file.application.ExpectedFileBinding("FILE_PARSE_DEBUG_RUN","800","CASE_802_OUTPUT");
        var system=io.saasforge.security.SecurityContext.systemExecution(original.tenantContext(),original.appContext(),"trace","reuse-replace-test");
        var replacement=tx.execute(s -> nativeFiles.reserveInternalDirectUpload(new io.saasforge.file.application.ReserveFileUploadCommand(system,"replacement.json","application/json",2L,
                io.saasforge.common.crypto.Sha256Digests.bytes("{}".getBytes()),"test",binding,io.saasforge.file.domain.FileVisibility.INTERNAL,io.saasforge.file.domain.FileSensitivityLevel.RESTRICTED,"reuse-replace")));
        nativeFiles.writeReservedInternalUpload(system,replacement.fileCode(),binding,"{}".getBytes());
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> nativeFiles.completeReservedInternalUploadReplacingActiveRole(system,replacement.fileCode(),binding))).isInstanceOf(RuntimeException.class);
        // Ordinary processing binding remains independently detachable even though the underlying File is pinned.
        fileRepository.saveBinding(new io.saasforge.file.domain.FileBinding(ids.incrementAndGet(),7L,10L,asset.fileId(),"TEMPORARY_PROCESSING","200","INPUT",
                io.saasforge.file.domain.FileVisibility.INTERNAL,0,io.saasforge.file.domain.FileActorType.SYSTEM,null,NOW,null,"temporary:200",null,null,null));
        tx.executeWithoutResult(s -> nativeFiles.unbindActiveRole(original,"TEMPORARY_PROCESSING","200","INPUT"));
        assertThat(fileRepository.findActiveBindingsByBizRef(7L,10L,"TEMPORARY_PROCESSING","200")).isEmpty();
        assertThat(debug.hasFilePins(scope,item.outputFileCode())).isTrue();
    }

    @Test void expiredPendingJobCannotAcquireReuseReferences() {
        completed(CaseState.PASS); var service=reuse(); var prepared=service.prepare(context(10,7),800L,1024);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            insertResume(800L,900L); jdbc.update("update async_job set timeout_at=? where job_id=901",java.sql.Timestamp.from(NOW.minusSeconds(1)));
            service.admit(context(10,7),prepared,900L,List.of(902L));
        })).isInstanceOf(RuntimeException.class);
    }

    @Test void actualJobDeadlineIsRecheckedAfterPhysicalFileLockWait() throws Exception {
        var scope=completed(CaseState.PASS);
        var now=new java.util.concurrent.atomic.AtomicReference<java.time.Instant>(NOW);
        var clock=new Clock() {
            @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public java.time.Instant instant() { return now.get(); }
        };
        var service=new FileParseDebugReuseService(debug,jobs,outputService(),caseSource,debugFiles,debugFiles,clock,new io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugInflightCallLookup(aiInvocations));
        var prepared=service.prepare(context(10,7),800L,1024);
        var held=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        var item=debug.pageRunCases(scope,800L,0,100).getFirst(); long id=fileRepository.findAssetByCode(7L,item.outputFileCode()).orElseThrow().fileId();
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var blocker=pool.submit(() -> tx.executeWithoutResult(s -> { jdbc.queryForList("select id from file_asset where id=? for update",id); held.countDown(); await(release); }));
            await(held);
            var admission=pool.submit(() -> tx.executeWithoutResult(s -> {
                insertResume(800L,900L); jdbc.update("update async_job set timeout_at=? where job_id=901",java.sql.Timestamp.from(NOW.plusSeconds(2)));
                service.admit(context(10,7),prepared,900L,List.of(902L));
            }));
            try { assertWaitingForLock(admission,"file_asset"); now.set(NOW.plusSeconds(3)); } finally { release.countDown(); }
            blocker.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThatThrownBy(() -> admission.get(10,java.util.concurrent.TimeUnit.SECONDS)).hasRootCauseMessage("DEBUG_REUSE_OWNER_UNAVAILABLE");
        }
        assertThat(debug.findRun(scope,900L)).isEmpty(); assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,900L)).isEmpty();
    }

    @Test void reusedReaderStillChecksCurrentAuthorityScopesAndRequestedFileBody() {
        var scope=completed(CaseState.PASS); var service=reuse(); var prepared=service.prepare(context(10,7),800L,1024);
        tx.executeWithoutResult(s -> { insertResume(800L,900L); service.admit(context(10,7),prepared,900L,List.of(902L)); });
        for (var actor:List.of(context(20,7),context(10,8)))
            assertThatThrownBy(() -> outputService().read(actor,900L,902L,false,1024)).isInstanceOf(RuntimeException.class);
        var item=debug.pageRunCases(scope,900L,0,100).getFirst(); var asset=fileRepository.findAssetByCode(7L,item.outputFileCode()).orElseThrow();
        objects.put(asset.objectKey(),"!!".getBytes());
        assertThatThrownBy(() -> outputService().read(context(10,7),900L,902L,false,1024)).isInstanceOf(RuntimeException.class);
        objects.put(asset.objectKey(),"{}".getBytes());
        org.mockito.Mockito.doThrow(new SecurityException("REUSED_READER_BASELINE_REVOKED")).when(otherHandler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        assertThatThrownBy(() -> outputService().read(context(10,7),900L,902L,false,1024)).hasMessage("REUSED_READER_BASELINE_REVOKED");
        org.mockito.Mockito.doNothing().when(otherHandler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doThrow(new SecurityException("REUSED_READER_SOURCE_REVOKED")).when(handler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        assertThatThrownBy(() -> outputService().read(context(10,7),900L,902L,false,1024)).hasMessage("REUSED_READER_SOURCE_REVOKED");
        assertThat(debug.hasFilePins(scope,item.outputFileCode())).isTrue();
        org.mockito.Mockito.doNothing().when(handler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        jdbc.update("update file_parse_debug_run_case set diff_file_code=output_file_code,diff_digest=output_digest where id=802");
        assertThatThrownBy(() -> service.prepare(context(10,7),800L,1024)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> outputService().read(context(10,7),900L,902L,false,1024)).isInstanceOf(RuntimeException.class);
    }
}
