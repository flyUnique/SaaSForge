package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/** PostgreSQL durability with real File/owner rows; only the object store is controlled. */
class FileParseDebugStagingPostgresTest extends FileParseDebugStagingPostgresSupport {
    @Test void expiredCrashReservationIsActuallyCollectedByCoordinatorAndPublishedFilesSurvive() {
        var execution=running(); var prepared=outputService().prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        assertThat(sweep().deletedCount()).isZero();
        assertThat(objects).hasSize(5);
        clock.now=NOW.plusSeconds(121);
        assertThat(sweep().deletedCount()).isEqualTo(2);
        assertThat(objects).hasSize(3);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_staging where state='RECONCILING'",Integer.class)).isEqualTo(2);
        assertThatThrownBy(() -> outputService().publish(prepared,io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState.PASS,() -> {})).isInstanceOf(RuntimeException.class);
        assertThat(sweep().deletedCount()).isZero();
    }
    @Test void realHoldBlocksLogicalPhysicalCleanupUntilExpiry() {
        var execution=running(); outputService().prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        var id=jdbc.queryForObject("select id from file_parse_debug_staging where role='OUTPUT'",Long.class);
        jdbc.update("insert into data_retention_hold(id,app_id,tenant_id,target_code,resource_id,reason,status,hold_until,created_by,created_at,version_no) values(9001,10,7,'file-parse-debug-staging',?,'test hold','ACTIVE',?,9,?,0)",id,java.sql.Timestamp.from(NOW.plusSeconds(180)),java.sql.Timestamp.from(NOW));
        clock.now=NOW.plusSeconds(121);
        var result=sweep(); assertThat(result.heldCount()).isEqualTo(1); assertThat(result.deletedCount()).isEqualTo(1); assertThat(objects).hasSize(4);
        assertThat(jdbc.queryForObject("select count(*) from file_binding b join file_parse_debug_staging s on s.file_id=b.file_id where s.id=? and b.unbound_at is null",Integer.class,id)).isEqualTo(1);
        clock.now=NOW.plusSeconds(181);
        assertThat(sweep().deletedCount()).isEqualTo(1); assertThat(objects).hasSize(3);
    }
    @Test void lateRemoteWriteAndDeleteFailureAreReconciledFromCommittedTombstone() {
        var execution=running(); outputService().prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        var keys=jdbc.queryForList("select a.object_key from file_asset a join file_parse_debug_staging s on s.file_id=a.id where s.run_id=800",String.class);
        doAnswer(call -> { objects.remove(call.getArgument(0)); throw new IllegalStateException("delete committed but ACK lost"); }).when(storage).deleteObject(any());
        clock.now=NOW.plusSeconds(121); sweep(); assertThat(objects).hasSize(3);
        doAnswer(call -> { assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); objects.remove(call.getArgument(0)); return null; }).when(storage).deleteObject(any());
        clock.now=clock.now.plusSeconds(3601); sweep(); assertThat(objects).hasSize(3);
        objects.put(keys.getFirst(),"late write".getBytes());
        clock.now=clock.now.plusSeconds(3601); sweep(); assertThat(objects).hasSize(3);
    }
    @Test void heldStagingCannotBeUnboundThroughNativeFileMutation() {
        var execution=running(); outputService().prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        var id=jdbc.queryForObject("select id from file_parse_debug_staging where role='OUTPUT'",Long.class);
        jdbc.update("insert into data_retention_hold(id,app_id,tenant_id,target_code,resource_id,reason,status,created_by,created_at,version_no) values(9001,10,7,'file-parse-debug-staging',?,'test hold','ACTIVE',9,?,0)",id,java.sql.Timestamp.from(NOW));
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> nativeFiles.unbindActiveRole(context(10,7),"FILE_PARSE_DEBUG_RUN","800","CASE_802_OUTPUT")))
                .isInstanceOf(io.saasforge.file.application.FileValidationException.class);
    }
    @Test void activeCaseUploadIsProtectedUntilHardDeadlineAndLateCrashWriteIsSwept() throws Exception {
        var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("inflight","Inflight fixture",List.of()));
        var entered=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        doAnswer(call -> { entered.countDown(); await(release);
            var request=(io.saasforge.file.port.PutObjectRequest)call.getArgument(0);
            objects.put(request.objectKey(),request.inputStream().readAllBytes()); throw new AssertionError("crash after late remote write");
        }).when(storage).putObject(any());
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var upload=pool.submit(() -> cases.append(context(10,7),owner.caseId(),new FileParseDebugCaseCommands.Append(0,selection(),io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.RULE_REPLAY,JSON.readTree("{}"),io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact())));
            await(entered);
            try {
                clock.now=NOW.plusSeconds(899); assertThat(sweep().deletedCount()).isZero();
                clock.now=NOW.plusSeconds(961); assertThat(sweep().deletedCount()).isEqualTo(1); assertThat(objects).hasSize(2);
            } finally { release.countDown(); }
            assertThatThrownBy(() -> upload.get(10,java.util.concurrent.TimeUnit.SECONDS)).hasCauseInstanceOf(AssertionError.class);
            assertThat(objects).hasSize(3);
            clock.now=clock.now.plusSeconds(3601); assertThat(sweep().deletedCount()).isEqualTo(1); assertThat(objects).hasSize(2);
            assertThat(debug.findCase(new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(7L,10L),owner.caseId()).orElseThrow().currentRevisionId()).isNull();
        }
    }
    @Test void freshHoldIsObservedAfterWaitingForRealFileLock() throws Exception {
        var execution=running(); outputService().prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        var id=jdbc.queryForObject("select id from file_parse_debug_staging where role='OUTPUT'",Long.class);
        var file=jdbc.queryForObject("select file_id from file_parse_debug_staging where role='OUTPUT'",Long.class);
        clock.now=NOW.plusSeconds(121);
        var locked=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var blocker=pool.submit(() -> tx.executeWithoutResult(status -> {
                fileRepository.findAssetByIdForUpdate(7L,file).orElseThrow(); locked.countDown(); await(release);
            })); await(locked);
            var cleanup=pool.submit(this::sweep);
            try {
                assertWaitingForLock(cleanup,"file_asset");
                jdbc.update("insert into data_retention_hold(id,app_id,tenant_id,target_code,resource_id,reason,status,created_by,created_at,version_no) values(9001,10,7,'file-parse-debug-staging',?,'fresh hold','ACTIVE',9,?,0)",id,java.sql.Timestamp.from(NOW));
            } finally { release.countDown(); }
            blocker.get(10,java.util.concurrent.TimeUnit.SECONDS); cleanup.get(10,java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(jdbc.queryForObject("select state from file_parse_debug_staging where id=?",String.class,id)).isEqualTo("UPLOADED");
        assertThat(objects).hasSize(4);
    }
    @Test void publicationWaitingOnFileCannotOutliveDurableDeadline() throws Exception {
        var execution=running(); var service=outputService(); var prepared=service.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        var file=jdbc.queryForObject("select file_id from file_parse_debug_staging where role='OUTPUT'",Long.class);
        var locked=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var blocker=pool.submit(() -> tx.executeWithoutResult(status -> { fileRepository.findAssetByIdForUpdate(7L,file).orElseThrow(); locked.countDown(); await(release); })); await(locked);
            var publish=pool.submit(() -> service.publish(prepared,io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState.PASS,() -> {}));
            try { assertWaitingForLock(publish,"file_asset"); clock.now=NOW.plusSeconds(601); }
            finally { release.countDown(); }
            blocker.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThatThrownBy(() -> publish.get(10,java.util.concurrent.TimeUnit.SECONDS)).hasCauseInstanceOf(IllegalStateException.class);
        }
        assertThat(objects).hasSize(3);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_staging where run_id=800 and state='PUBLISHED'",Integer.class)).isZero();
    }
    @Test void publishedResultsAreNeverOrphansAndScopedCasCannotCrossOwner() {
        var execution=running(); var service=outputService();
        service.publish(service.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024),io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState.PASS,() -> {});
        var code=jdbc.queryForObject("select file_code from file_parse_debug_staging where role='OUTPUT'",String.class);
        var row=stagingRepository.find(execution.scope(),code,false).orElseThrow();
        assertThat(stagingRepository.find(new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(8L,10L),row.id())).isEmpty();
        assertThat(stagingRepository.find(new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(7L,20L),row.id())).isEmpty();
        assertThatThrownBy(() -> staging.discard(io.saasforge.security.SecurityContext.systemExecution(context(10,7).tenantContext(),context(10,7).appContext(),null,"wrong execution"),code)).isInstanceOf(IllegalStateException.class);
        clock.now=NOW.plusSeconds(100000); assertThat(sweep().deletedCount()).isZero(); assertThat(objects).hasSize(5);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_staging where state='PUBLISHED'",Integer.class)).isEqualTo(3);
    }
    @Test void sourceRemovalCannotStrandAnUnpublishedReservationForever() {
        var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("missing-source","Crash fixture",List.of()));
        doAnswer(call -> { throw new AssertionError("crash"); }).when(storage).putObject(any());
        assertThatThrownBy(() -> cases.append(context(10,7),owner.caseId(),new FileParseDebugCaseCommands.Append(0,selection(),io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.RULE_REPLAY,JSON.readTree("{}"),io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact()))).isInstanceOf(AssertionError.class);
        jdbc.update("delete from file_parse_request where id=100 and tenant_id=7 and source_app_id=10");
        clock.now=NOW.plusSeconds(961);
        assertThat(sweep().deletedCount()).isEqualTo(1);
    }
    @Test void cleanupWaitsForPublicationCommitAndNeverDeletesItsFiles() throws Exception {
        var execution=running(); var service=outputService(); var prepared=service.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        var publishing=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var publish=pool.submit(() -> service.publish(prepared,io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState.PASS,() -> { publishing.countDown(); await(release); }));
            await(publishing); clock.now=NOW.plusSeconds(121);
            var cleanup=pool.submit(this::sweep);
            try { assertWaitingForLock(cleanup,"file_parse_request"); } finally { release.countDown(); }
            publish.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(cleanup.get(10,java.util.concurrent.TimeUnit.SECONDS).deletedCount()).isZero();
        }
        assertThat(objects).hasSize(5);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_staging where run_id=800 and state='PUBLISHED'",Integer.class)).isEqualTo(2);
    }
    @Test void realCurrentLeaseAndWrongCleanupJobAreRechecked() {
        var execution=running(); outputService().prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        jdbc.update("update file_parse_debug_run_case set lease_until=? where id=802",java.sql.Timestamp.from(NOW.plusSeconds(500)));
        clock.now=NOW.plusSeconds(121); assertThat(sweep().deletedCount()).isZero(); assertThat(objects).hasSize(5);
        var id=jdbc.queryForObject("select id from file_parse_debug_staging where role='OUTPUT'",Long.class);
        var bad=new io.saasforge.retention.core.RetentionCleanupContext(7L,10L,801L,clock.instant(),clock.instant(),false,io.saasforge.retention.core.RetentionResourceScope.APP);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> staging.cleanup(bad,id))).isInstanceOf(IllegalStateException.class);
        clock.now=NOW.plusSeconds(561); assertThat(sweep().deletedCount()).isEqualTo(2); assertThat(objects).hasSize(3);
    }
    @Test void staleStagingCasAndCrossScopeExecutionCannotPublish() {
        var execution=running(); outputService().prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        var code=jdbc.queryForObject("select file_code from file_parse_debug_staging where role='OUTPUT'",String.class);
        var value=stagingRepository.find(execution.scope(),code,false).orElseThrow();
        tx.executeWithoutResult(status -> {
            assertThat(stagingRepository.transition(value,value.state(),value.nextCleanupAt(),null,NOW)).isTrue();
            assertThat(stagingRepository.transition(value,io.saasforge.fileparsing.core.debug.FileParseDebugStaging.State.PUBLISHED,value.nextCleanupAt(),null,NOW)).isFalse();
        });
        for(var c:List.of(context(20,7),context(10,8))) {
            var wrong=io.saasforge.security.SecurityContext.systemExecution(c.tenantContext(),c.appContext(),null,value.execution().executionReference());
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> staging.publish(wrong,code))).isInstanceOf(IllegalStateException.class);
        }
        assertThat(stagingRepository.find(execution.scope(),code,false).orElseThrow().state()).isEqualTo(io.saasforge.fileparsing.core.debug.FileParseDebugStaging.State.UPLOADED);
    }
    @Test void ordinaryDiscardReportsPhysicalFailureAndRetainsDurableRetry() {
        var execution=running(); var service=outputService(); var prepared=service.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        doAnswer(call -> { throw new IllegalStateException("delete unavailable"); }).when(storage).deleteObject(any());
        assertThatThrownBy(() -> service.discard(prepared)).hasMessageContaining("CLEANUP_PENDING");
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_staging where run_id=800 and state='RECONCILING'",Integer.class)).isEqualTo(2);
        assertThat(objects).hasSize(5);
    }
    @Test void batchLocksAllSourceRequestsBeforeTakingAnyHigherOwnerOrFileLock() throws Exception {
        jdbc.update("insert into file_parse_request select (jsonb_populate_record(null::file_parse_request,to_jsonb(r)||jsonb_build_object('id',200,'async_job_id',901,'idempotency_key','second-source'))).* from file_parse_request r where id=100");
        var a=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("batch-a","",List.of()));
        var b=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("batch-b","",List.of()));
        tx.executeWithoutResult(status -> {
            debugFiles.reserveExpected(context(10,7),a.caseId(),90001L,List.of(200L),"{}".getBytes(),1024);
            debugFiles.reserveExpected(context(10,7),b.caseId(),90002L,List.of(100L),"{}".getBytes(),1024);
        });
        clock.now=NOW.plusSeconds(961);
        var locked=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var blocker=pool.submit(() -> tx.executeWithoutResult(status -> { jdbc.queryForList("select id from file_parse_request where id=100 for update"); locked.countDown(); await(release); }));
            await(locked); var cleanup=pool.submit(this::sweep);
            try {
                assertWaitingForLock(cleanup,"file_parse_request");
                tx.executeWithoutResult(status -> jdbc.queryForList("select id from file_parse_request where id=200 for update nowait"));
            } finally { release.countDown(); }
            blocker.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(cleanup.get(10,java.util.concurrent.TimeUnit.SECONDS).deletedCount()).isEqualTo(2);
        }
    }
    @Test void ledgerPublicationRequiresCurrentDurableOwnerLeaseEvenWithoutOutputFacade() {
        var execution=running(); outputService().prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        var code=jdbc.queryForObject("select file_code from file_parse_debug_staging where role='OUTPUT'",String.class);
        var value=stagingRepository.find(execution.scope(),code,false).orElseThrow();
        debug.cancel(execution.scope(),800L,9L,NOW);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> staging.publish(value.execution(),code))).hasMessageContaining("FENCE_REJECTED");
        assertThat(stagingRepository.find(execution.scope(),code,false).orElseThrow().state()).isEqualTo(io.saasforge.fileparsing.core.debug.FileParseDebugStaging.State.UPLOADED);
    }
    @Test void reconciliationLocksDeletedPhysicalFileBeforeItsLedger() throws Exception {
        var execution=running(); outputService().prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        clock.now=NOW.plusSeconds(121); sweep(); clock.now=clock.now.plusSeconds(3601);
        var id=jdbc.queryForObject("select id from file_parse_debug_staging where role='OUTPUT'",Long.class);
        var file=jdbc.queryForObject("select file_id from file_parse_debug_staging where id=?",Long.class,id);
        var locked=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var blocker=pool.submit(() -> tx.executeWithoutResult(status -> { fileRepository.findAssetByIdForUpdate(7L,file).orElseThrow(); locked.countDown(); await(release); })); await(locked);
            var cleanup=pool.submit(this::sweep);
            try {
                assertWaitingForLock(cleanup,"file_asset");
                tx.executeWithoutResult(status -> jdbc.queryForList("select id from file_parse_debug_staging where id=? for update nowait",id));
            } finally { release.countDown(); }
            blocker.get(10,java.util.concurrent.TimeUnit.SECONDS); cleanup.get(10,java.util.concurrent.TimeUnit.SECONDS);
        }
    }
    @Test void processCrashBeforeExpectedWriteLeavesDurableReservation() {
        var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("crash","Crash fixture",List.of()));
        doAnswer(call -> { throw new AssertionError("process crash"); }).when(storage).putObject(any());
        assertThatThrownBy(() -> cases.append(context(10,7),owner.caseId(),new FileParseDebugCaseCommands.Append(0,selection(),io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.RULE_REPLAY,JSON.readTree("{}"),io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact()))).isInstanceOf(AssertionError.class);
        assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_name='file_parse_debug_staging'",Integer.class))
                .as("reserved native File needs an independently recoverable staging fact").isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_staging where tenant_id=7 and source_app_id=10 and case_id=? and state='UPLOADING'",Integer.class,owner.caseId())).isEqualTo(1);
    }
    @Test void processCrashAfterOutputWriteLeavesBothActualReservations() {
        var execution=running();
        doAnswer(call -> {
            var request=(io.saasforge.file.port.PutObjectRequest)call.getArgument(0);
            objects.put(request.objectKey(),request.inputStream().readAllBytes());
            throw new AssertionError("crash after write before acknowledgement");
        }).when(storage).putObject(any());
        assertThatThrownBy(() -> outputService().prepare(execution,"{}".getBytes(),"[]".getBytes(),1024)).isInstanceOf(AssertionError.class);
        assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_name='file_parse_debug_staging'",Integer.class))
                .as("both reservations must commit before any object IO").isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_staging where run_id=800 and run_case_id=802 and state in ('RESERVED','UPLOADING')",Integer.class)).isEqualTo(2);
    }
}
