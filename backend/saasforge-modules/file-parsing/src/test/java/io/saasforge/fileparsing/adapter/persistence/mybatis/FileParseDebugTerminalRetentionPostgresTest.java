package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.application.debug.FileParseDebugRetentionService;
import io.saasforge.fileparsing.adapter.retention.FileParseDebugRunRetentionContributor;
import io.saasforge.fileparsing.adapter.persistence.mybatis.debug.PostgresFileParseDebugRetentionRepository;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.OwnerType;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.ArgumentMatchers.any;

/** Real PostgreSQL and coordinator; only object storage is an in-memory failure fixture. */
class FileParseDebugTerminalRetentionPostgresTest extends FileParseDebugTerminalRetentionPostgresSupport {
    @Test void terminalExpiryReleasesOnlyOwnPinsAndFilesAndPreservesImmutableHistory() {
        var scope=terminal();
        clock.now=NOW.plus(Duration.ofDays(29));
        assertThat(cleanRuns().deletedCount()).isZero(); assertThat(objects).hasSize(5);
        clock.now=NOW.plus(Duration.ofDays(30));
        assertThat(cleanRuns().deletedCount()).isEqualTo(1);
        assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,800L)).isEmpty();
        assertThat(objects).hasSize(3);
        assertThat(debug.findRun(scope,800L)).isPresent();
        assertThat(debug.pageRunCases(scope,800L,0,100)).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_staging where run_id=800 and state='OWNED_RECONCILING'",Integer.class)).isEqualTo(2);
        assertThat(cleanRuns().deletedCount()).isZero();
    }
    @Test void unresolvedFlowEffectsBlockRealCoordinatorPinAndFileReleaseUntilTheOriginalSourceIsKnown() {
        var scope=terminal();clock.now=NOW.plus(Duration.ofDays(30));
        debug=org.mockito.Mockito.spy(debug);
        var unresolved=new java.util.concurrent.atomic.AtomicBoolean(true);
        org.mockito.Mockito.doAnswer(call->unresolved.get()).when(debug).hasUnresolvedNativeCalls(scope,800L);
        assertThat(cleanRuns().deletedCount()).isZero();
        assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,800L)).isNotEmpty();assertThat(objects).hasSize(5);
        unresolved.set(false);
        assertThat(cleanRuns().deletedCount()).isEqualTo(1);assertThat(objects).hasSize(3);
        assertThat(debug.findRun(scope,800L)).isPresent();
    }
    @Test void lostPhysicalDeleteAcknowledgementRemainsDurablyRetryableAfterCommit() {
        terminal(); clock.now=NOW.plus(Duration.ofDays(30));
        doAnswer(call -> { assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); objects.remove(call.getArgument(0)); throw new IllegalStateException("delete ACK lost"); }).when(storage).deleteObject(any());
        assertThat(cleanRuns().deletedCount()).isEqualTo(1); assertThat(objects).hasSize(3);
        doAnswer(call -> { assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); objects.remove(call.getArgument(0)); return null; }).when(storage).deleteObject(any());
        clock.now=clock.now.plusSeconds(3601);
        assertThat(sweep().deletedCount()).isEqualTo(2);
        assertThat(objects).hasSize(3);
    }
    @Test void retiredExpectedObjectCanBeCollectedAfterSourceBodyWasCleanedWithoutChangingHistory() {
        var scope=terminal(); var revision=debug.findRevision(scope,debug.pageRunCases(scope,800L,0,100).getFirst().revisionId()).orElseThrow();
        cases.archive(context(10,7),revision.caseId(),1);
        assertThat(cleanExpected().deletedCount()).isZero();
        clock.now=NOW.plus(Duration.ofDays(30)); assertThat(cleanRuns().deletedCount()).isEqualTo(1);
        jdbc.update("delete from file_parse_request where id=100"); objects.clear();
        assertThat(cleanExpected().deletedCount()).isEqualTo(1);
        assertThat(debug.findRevision(scope,revision.revisionId())).contains(revision);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_case_action where case_id=?",Integer.class,revision.caseId())).isEqualTo(1);
        assertThat(debug.findCase(scope,revision.caseId()).orElseThrow().archived()).isTrue();
    }
    @Test void sourceFileHoldPreventsOwnPinReleaseEvenWhenOutputHasNoHold() {
        var scope=terminal(); clock.now=NOW.plus(Duration.ofDays(30));
        hold("file-internal-upload",fileRepository.findAssetByCode(7L,"raw").orElseThrow().fileId());
        assertThat(cleanRuns().deletedCount()).isZero();
        assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,800L)).isNotEmpty();
    }
    @Test void runHoldBlocksNativeRequiredBindingMutationAndCleanupButNotUnrelatedBindings() {
        terminal(); clock.now=NOW.plus(Duration.ofDays(30)); hold("file-parse-debug-run",800L);
        assertThat(cleanRuns().deletedCount()).isZero(); assertThat(objects).hasSize(5);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> tx.executeWithoutResult(s -> nativeFiles.unbindActiveRole(context(10,7),"FILE_PARSE_DEBUG_RUN","800","CASE_802_OUTPUT"))).isInstanceOf(RuntimeException.class);
        jdbc.update("delete from data_retention_hold"); assertThat(cleanRuns().deletedCount()).isEqualTo(1);
    }
    @Test void activeJobOrCorruptSummaryRetainsTerminalRunAndItsPins() {
        var scope=terminal(); clock.now=NOW.plus(Duration.ofDays(30));
        jdbc.update("update async_job set status='RUNNING' where job_id=801");
        assertThat(cleanRuns().deletedCount()).isZero();
        jdbc.update("update async_job set status='SUCCEEDED',finished_at=null where job_id=801");
        assertThat(cleanRuns().deletedCount()).isZero();
        jdbc.update("update async_job set finished_at=? where job_id=801",java.sql.Timestamp.from(NOW));
        jdbc.update("update file_parse_debug_run set pass_count=0,fail_count=1 where id=800");
        assertThat(cleanRuns().deletedCount()).isZero(); assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,800L)).isNotEmpty();
    }
    @Test void physicalFailureDoesNotLoseObjectsOrDurableCleanupIntent() {
        terminal(); clock.now=NOW.plus(Duration.ofDays(30));
        doAnswer(call -> { throw new IllegalStateException("storage unavailable"); }).when(storage).deleteObject(any());
        assertThat(cleanRuns().deletedCount()).isEqualTo(1); assertThat(objects).hasSize(5);
        doAnswer(call -> { objects.remove(call.getArgument(0)); return null; }).when(storage).deleteObject(any());
        clock.now=clock.now.plusSeconds(3601); assertThat(sweep().deletedCount()).isEqualTo(2); assertThat(objects).hasSize(3);
    }

    @Test void descendantRetainsOriginalBindingUntilItsOwnRetentionThenParentCanRelease() {
        var scope=terminal(); var prepared=reuse().prepare(context(10,7),800L,1024);
        tx.executeWithoutResult(status -> resume(prepared));
        assertThat(debug.finish(scope,900L,0,NOW)).isTrue(); jdbc.update("update async_job set status='SUCCEEDED',finished_at=? where job_id=901",java.sql.Timestamp.from(NOW));
        clock.now=NOW.plus(Duration.ofDays(30));
        assertThat(cleanRuns().deletedCount()).isEqualTo(1);
        assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,800L)).isNotEmpty();
        assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,900L)).isEmpty(); assertThat(objects).hasSize(5);
        assertThat(cleanRuns().deletedCount()).isEqualTo(1); assertThat(objects).hasSize(3);
        assertThat(debug.pageRunCases(scope,800L,0,100)).hasSize(1); assertThat(debug.pageRunCases(scope,900L,0,100)).hasSize(1);
    }
    @Test void admissionCommitWinsCleanupRaceAndProtectsOriginalOwner() throws Exception {
        var scope=terminal(); clock.now=NOW.plus(Duration.ofDays(30)); var prepared=reuse().prepare(context(10,7),800L,1024);
        var locked=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var admission=pool.submit(() -> tx.executeWithoutResult(status -> { resume(prepared); locked.countDown(); await(release); }));
            await(locked); var cleaning=pool.submit(this::cleanRuns);
            try { assertWaitingForLock(cleaning,"file_parse_request"); } finally { release.countDown(); }
            admission.get(10,java.util.concurrent.TimeUnit.SECONDS); assertThat(cleaning.get(10,java.util.concurrent.TimeUnit.SECONDS).deletedCount()).isZero();
        }
        assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,900L)).isNotEmpty(); assertThat(objects).hasSize(5);
        assertThat(outputService().read(context(10,7),900L,902L,false,1024)).isEqualTo("{}".getBytes());
    }
    @Test void cleanupCommitWinsAndPreparedReuseCannotResurrectReferences() throws Exception {
        var scope=terminal(); clock.now=NOW.plus(Duration.ofDays(30)); var prepared=reuse().prepare(context(10,7),800L,1024);
        var locked=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var blocker=pool.submit(() -> tx.executeWithoutResult(status -> { jdbc.queryForList("select id from file_parse_request where id=100 for update"); locked.countDown(); await(release); }));
            await(locked); var cleaning=pool.submit(this::cleanRuns);
            try { assertWaitingForLock(cleaning,"file_parse_request"); } finally { release.countDown(); }
            blocker.get(10,java.util.concurrent.TimeUnit.SECONDS); assertThat(cleaning.get(10,java.util.concurrent.TimeUnit.SECONDS).deletedCount()).isEqualTo(1);
            var admission=pool.submit(() -> tx.executeWithoutResult(status -> resume(prepared)));
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> admission.get(10,java.util.concurrent.TimeUnit.SECONDS)).hasCauseInstanceOf(RuntimeException.class);
        }
        assertThat(debug.findRun(scope,900L)).isEmpty(); assertThat(objects).hasSize(3);
    }
    @Test void freshSourceHoldAfterFileWaitPreventsPinReleaseAndPhysicalDelete() throws Exception {
        var scope=terminal(); clock.now=NOW.plus(Duration.ofDays(30));
        var file=jdbc.queryForObject("select file_id from file_parse_debug_staging where role='OUTPUT'",Long.class);
        var locked=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var blocker=pool.submit(() -> tx.executeWithoutResult(status -> { fileRepository.findAssetByIdForUpdate(7L,file).orElseThrow(); locked.countDown(); await(release); }));
            await(locked); var cleaning=pool.submit(this::cleanRuns);
            try { assertWaitingForLock(cleaning,"file_asset"); hold("file-parse-request",100L); } finally { release.countDown(); }
            blocker.get(10,java.util.concurrent.TimeUnit.SECONDS); assertThat(cleaning.get(10,java.util.concurrent.TimeUnit.SECONDS).deletedCount()).isZero();
        }
        assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,800L)).isNotEmpty(); assertThat(objects).hasSize(5);
    }
    @Test void thousandAndOneReleasedHistoriesDoNotExpandNewOwnerLocksOrBlockRetention() throws Exception {
        var initial=running(); var scope=initial.scope();
        assertThat(debug.cancel(scope,800L,9L,NOW)).isTrue(); cancelFixtureJob(801L,NOW);
        clock.now=NOW.plus(Duration.ofDays(30)); assertThat(cleanRuns().deletedCount()).isEqualTo(1);
        // Bulk historical fixtures copy a genuinely cancelled/released owner, complete scoped lineage,
        // unbound pins and native terminal Jobs. This is correctness coverage, not a production load claim.
        jdbc.update("""
                insert into async_job select (jsonb_populate_record(null::async_job,to_jsonb(j)||jsonb_build_object(
                    'job_id',1000000+g,'biz_id',(2000000+g)::text,'idempotency_key','history-job-'||g,
                    'payload',j.payload||jsonb_build_object('runId',(2000000+g)::text)))).*
                from async_job j cross join generate_series(1,1000) g where j.job_id=801
                """);
        jdbc.update("""
                insert into file_parse_debug_run select (jsonb_populate_record(null::file_parse_debug_run,to_jsonb(r)||jsonb_build_object(
                    'id',2000000+g,'async_job_id',1000000+g,'execution_ref','async-job:'||(1000000+g),'idempotency_key','history-run-'||g))).*
                from file_parse_debug_run r cross join generate_series(1,1000) g where r.id=800
                """);
        jdbc.update("""
                insert into file_parse_debug_run_case select (jsonb_populate_record(null::file_parse_debug_run_case,to_jsonb(c)||jsonb_build_object(
                    'id',3000000+g,'run_id',2000000+g))).*
                from file_parse_debug_run_case c cross join generate_series(1,1000) g where c.id=802
                """);
        jdbc.update("""
                insert into file_parse_debug_run_source select (jsonb_populate_record(null::file_parse_debug_run_source,to_jsonb(d)||jsonb_build_object(
                    'id',40000000+g*10000+row_number() over(partition by g order by d.id),'run_id',2000000+g))).*
                from file_parse_debug_run_source d cross join generate_series(1,1000) g where d.run_id=800
                """);
        jdbc.update("""
                insert into file_parse_debug_source_pin select (jsonb_populate_record(null::file_parse_debug_source_pin,to_jsonb(p)||jsonb_build_object(
                    'id',60000000+g*10000+row_number() over(partition by g order by p.id),'owner_id',2000000+g,
                    'unbound_execution_ref',regexp_replace(p.unbound_execution_ref,':800$',':'||(2000000+g))))).*
                from file_parse_debug_source_pin p cross join generate_series(1,1000) g where p.owner_type='RUN' and p.owner_id=800
                """);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_run where tenant_id=7 and source_app_id=10 and references_released_at is not null",Integer.class)).isEqualTo(1001);
        var old=debug.findRun(scope,800L).orElseThrow();
        var revision=debug.pageRunCases(scope,800L,0,10).getFirst().revisionId();
        var now=clock.instant();
        var next=new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run(900L,scope,old.mode(),io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunState.PENDING,
                "history-new",old.frozenDigest(),old.frozenDefinition(),9L,901L,null,0,0,1,0,0,0,0,0,now,now.plusSeconds(600),null,null,null);
        var job=io.saasforge.asynctask.core.AsyncJob.create(new io.saasforge.asynctask.core.SubmitAsyncJobCommand(7L,10L,"file-parsing.debug","FILE_PARSE_DEBUG_RUN","900",
                java.util.Map.of("runId","900","frozenDigest",next.frozenDigest(),"mediaIdentityContractVersion",1),3,"history-new-job",io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(10)),
                901L,new io.saasforge.asynctask.core.AsyncJobRequester(io.saasforge.security.PrincipalType.SYS_USER,9L),null,now);
        tx.executeWithoutResult(status -> {
            jobs.insert(job); debug.insertRun(next);
            debug.insertRunCase(new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunCase(902L,scope,900L,0,revision,CaseState.PENDING,0,null,null,null,null,null,null,null,0,null,null));
            new io.saasforge.fileparsing.application.debug.FileParseDebugReferenceService(debug,jobs,cases,caseSource,debugFiles,clock).acquireAdmission(context(10,7),900L);
            assertThat(debug.cancel(scope,900L,9L,now)).isTrue();
        });
        cancelFixtureJob(901L,now); clock.now=now.plus(Duration.ofDays(30));
        var locked=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var blocker=pool.submit(() -> tx.executeWithoutResult(status -> {
                jdbc.queryForObject("select id from file_parse_debug_run where id=2000001 for update",Long.class);
                jdbc.queryForObject("select job_id from async_job where job_id=1000001 for update",Long.class);
                locked.countDown(); await(release);
            }));
            await(locked);
            try { assertThat(pool.submit(this::cleanRuns).get(10,java.util.concurrent.TimeUnit.SECONDS).deletedCount()).isEqualTo(1); }
            finally { release.countDown(); }
            blocker.get(10,java.util.concurrent.TimeUnit.SECONDS);
        }
        var closure=new PostgresFileParseDebugRetentionRepository(jdbc).closure(scope,java.util.List.of(900L),java.util.List.of());
        assertThat(closure.runIds()).containsExactly(900L); assertThat(closure.sourceIds()).containsExactly(100L);
        assertThat(closure.caseIds()).hasSize(1); assertThat(closure.fileCodes()).hasSizeLessThan(20);
        assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,900L)).isEmpty();
        cases.archive(context(10,7),debug.findRevision(scope,revision).orElseThrow().caseId(),1);
        assertThat(cleanExpected().deletedCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_run where references_released_at is not null",Integer.class)).isEqualTo(1002);
    }
    private void cancelFixtureJob(Long id,java.time.Instant at) {
        var job=jobs.findById(7L,10L,id).orElseThrow(); var version=job.versionNo();
        job.requestCancellation(at);
        if(job.status()==io.saasforge.asynctask.core.AsyncJobStatus.RUNNING) job.markCancelledAtSafePoint(at);
        assertThat(jobs.updateIfVersionMatches(job,version)).isTrue();
    }

    @Test void failedPublicationRetryOrphanDoesNotBlockRunAndArchivedGoldenRetention() {
        var execution=running(); var output=outputService();
        var failed=output.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        var orphanKeys=jdbc.queryForList("select a.object_key from file_asset a join file_parse_debug_staging s on s.file_id=a.id where s.run_id=800 order by s.id",String.class);
        var orphanId=jdbc.queryForObject("select min(id) from file_parse_debug_staging where run_id=800",Long.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> output.publish(failed,CaseState.PASS,() -> { throw new IllegalStateException("publication transaction failed"); })).hasMessageContaining("publication transaction failed");
        output.publish(output.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024),CaseState.PASS,() -> {});
        assertThat(debug.finish(execution.scope(),800L,0,NOW)).isTrue();
        jdbc.update("update async_job set status='SUCCEEDED',finished_at=? where job_id=801",java.sql.Timestamp.from(NOW));
        clock.now=NOW.plusSeconds(3601); sweep();
        clock.now=NOW.plus(Duration.ofDays(30)); hold(FileParseDebugRetentionService.RUN_TARGET,800L);
        assertThat(cleanRuns().deletedCount()).isZero();
        jdbc.update("delete from data_retention_hold");
        assertThat(cleanRuns().deletedCount()).isEqualTo(1);
        assertThat(debug.pinnedDependencies(execution.scope(),OwnerType.RUN,800L)).isEmpty();
        var revision=debug.findRevision(execution.scope(),debug.pageRunCases(execution.scope(),800L,0,100).getFirst().revisionId()).orElseThrow();
        cases.archive(context(10,7),revision.caseId(),1);
        assertThat(cleanExpected().deletedCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_staging where run_id=800 and state='RECONCILING'",Integer.class)).isEqualTo(2);
        objects.put(orphanKeys.getFirst(),"late remote put".getBytes());
        hold("file-parse-debug-staging",orphanId); clock.now=clock.now.plusSeconds(3601); sweep();
        assertThat(objects).containsKey(orphanKeys.getFirst());
        jdbc.update("delete from data_retention_hold"); clock.now=clock.now.plusSeconds(3601); sweep();
        assertThat(objects).doesNotContainKey(orphanKeys.getFirst());
    }

    @Test void onlyIrrevocableReconciledOrphanAllowsRunOwnerRelease() {
        var execution=running(); outputService().prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        assertThat(debug.cancel(execution.scope(),800L,9L,NOW)).isTrue(); jdbc.update("update async_job set status='CANCELLED',finished_at=? where job_id=801",java.sql.Timestamp.from(NOW));
        clock.now=NOW.plus(Duration.ofDays(30)); assertThat(cleanRuns().deletedCount()).isZero();
        assertThat(sweep().deletedCount()).isEqualTo(2);
        assertThat(cleanRuns().deletedCount()).isEqualTo(1);
        assertThat(debug.pinnedDependencies(execution.scope(),OwnerType.RUN,800L)).isEmpty(); assertThat(debug.findRun(execution.scope(),800L)).isPresent();
    }
    @Test void wrongCleanupJobAndOtherScopesCannotReleaseActualOwner() {
        var scope=terminal(); clock.now=NOW.plus(Duration.ofDays(30));
        var context=new io.saasforge.retention.core.RetentionCleanupContext(7L,10L,801L,clock.instant(),clock.instant(),false,io.saasforge.retention.core.RetentionResourceScope.APP);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> tx.executeWithoutResult(status -> cleanup().cleanupBatch(context,java.util.List.of(800L),false))).isInstanceOf(RuntimeException.class);
        var repository=new PostgresFileParseDebugRetentionRepository(jdbc);
        assertThat(repository.candidates(new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(8L,10L),false,clock.instant(),null,10)).isEmpty();
        assertThat(repository.candidates(new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(7L,20L),false,clock.instant(),null,10)).isEmpty();
        assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,800L)).isNotEmpty();
    }

    @Test void actualJobDeletionCannotStrandHeldRunButMayFollowOwnReferenceRelease() {
        terminal();
        var config=new com.baomidou.mybatisplus.core.MybatisConfiguration(); config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new org.apache.ibatis.mapping.Environment("debug-retention-jobs",new org.mybatis.spring.transaction.SpringManagedTransactionFactory(),jdbc.getDataSource()));
        config.addMapper(io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper.class);
        var mapper=new org.mybatis.spring.SqlSessionTemplate(new com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder().build(config)).getMapper(io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper.class);
        var guard=new io.saasforge.fileparsing.adapter.retention.FileParseDebugJobRetentionGuard(jdbc);
        var deletion=new io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisAsyncJobDeletion(mapper,tx.getTransactionManager(),java.util.List.of(guard));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> deletion.deleteTerminalBefore(io.saasforge.security.ExecutionScope.APP,7L,10L,java.util.Set.of("SUCCEEDED"),NOW,java.util.List.of(801L),null)).isInstanceOf(IllegalStateException.class);
        assertThat(guard.blockedResourceIds(7L,java.util.Set.of(801L),NOW)).containsExactly(801L);
        assertThat(guard.blockedResourceIds(8L,java.util.Set.of(801L),NOW)).isEmpty();
        clock.now=NOW.plus(Duration.ofDays(30)); assertThat(cleanRuns().deletedCount()).isEqualTo(1);
        assertThat(deletion.deleteTerminalBefore(io.saasforge.security.ExecutionScope.APP,7L,10L,java.util.Set.of("SUCCEEDED"),clock.instant(),java.util.List.of(801L),null)).isEqualTo(1);
        var revision=debug.findRevision(new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(7L,10L),debug.pageRunCases(new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(7L,10L),800L,0,100).getFirst().revisionId()).orElseThrow();
        cases.archive(context(10,7),revision.caseId(),1); assertThat(cleanExpected().deletedCount()).isEqualTo(1);
    }
    @Test void retiredRevisionOnlyDeletesItsOwnExpectedObjectAndRetainsCurrentGolden() {
        var actor=context(10,7); var owner=cases.create(actor,new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Create("retire","",java.util.List.of()));
        var old=cases.append(actor,owner.caseId(),new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Append(0,selection(),io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.RULE_REPLAY,JSON.readTree("{}"),io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact()));
        var current=cases.append(actor,owner.caseId(),new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Append(1,selection(),io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.RULE_REPLAY,JSON.readTree("{\"current\":true}"),io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact()));
        var preserved=debug.findRevision(old.scope(),old.revisionId()).orElseThrow();
        cases.retire(actor,old.revisionId(),2);
        assertThat(cleanExpected().deletedCount()).isEqualTo(1); assertThat(objects).hasSize(3);
        assertThat(debug.findRevision(old.scope(),old.revisionId())).contains(preserved);
        assertThat(debugFiles.readExpected(actor,current,1024)).isEqualTo("{\"current\":true}".getBytes());
    }
    @Test void unchangedFrozenDigestMustNotHideChangedRunCaseRevision() {
        var scope=terminal(); clock.now=NOW.plus(Duration.ofDays(30));
        var old=debug.findRevision(scope,debug.pageRunCases(scope,800L,0,100).getFirst().revisionId()).orElseThrow();
        var other=cases.append(context(10,7),old.caseId(),new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Append(1,selection(),io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.RULE_REPLAY,JSON.readTree("{}"),io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact()));
        jdbc.update("update file_parse_debug_run_case set revision_id=? where id=802",other.revisionId());
        assertThat(cleanRuns().deletedCount()).isZero(); assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,800L)).isNotEmpty();
    }

    @Test void sourceTechnicalCleanupRemainsBlockedUntilBothGoldenAndRunConsumersRelease() {
        var scope=terminal();
        var rawFileId=fileRepository.findAssetByCode(7L,"raw").orElseThrow().fileId();
        jdbc.update("update file_parse_request set status='ACCEPTED',terminal_at=? where id=100",java.sql.Timestamp.from(NOW.minusSeconds(172800)));
        jdbc.update("update file_parse_stage_receipt set output_artifact_refs='{\"raw\":\"raw\"}'::jsonb where id=401");
        var internal=new io.saasforge.file.application.InternalArtifactApplicationService(fileRepository,storage,ids::incrementAndGet,
                () -> "artifact-"+ids.incrementAndGet(),clock,new io.saasforge.file.application.FileProperties(),
                new io.saasforge.file.application.InternalArtifactBindingPolicyRegistry(java.util.List.of(new io.saasforge.fileparsing.adapter.file.FileParsingInternalArtifactBindingPolicy())),
                id -> context(id,7).appContext(),java.util.List.of(new io.saasforge.fileparsing.adapter.file.FileParseDebugFileMutationGuard(debug),new io.saasforge.fileparsing.adapter.file.FileParseDebugStagingHoldGuard(stagingRepository,holds,clock)));
        var contributor=new io.saasforge.fileparsing.adapter.retention.FileParseArtifactRetentionContributor(receiptMapper,internal);
        var ctx=new io.saasforge.retention.core.RetentionCleanupContext(7L,10L,null,NOW,NOW,false,io.saasforge.retention.core.RetentionResourceScope.APP);
        tx.executeWithoutResult(status -> contributor.apply(ctx,io.saasforge.retention.core.RetentionAction.DELETE,java.util.List.of(100L)));
        assertThat(objects).containsKey("raw");
        assertThat(fileRepository.findAssetByCode(7L,"raw").orElseThrow().isAvailable()).isTrue();
        assertThat(cleaner().findCandidates(cleanupContext(10),null,100).candidates()).isEmpty();
        var revision=debug.findRevision(scope,debug.pageRunCases(scope,800L,0,100).getFirst().revisionId()).orElseThrow();
        cases.archive(context(10,7),revision.caseId(),1);
        tx.executeWithoutResult(status -> contributor.apply(ctx,io.saasforge.retention.core.RetentionAction.DELETE,java.util.List.of(100L)));
        assertThat(objects).containsKey("raw");
        assertThat(fileRepository.findAssetByCode(7L,"raw").orElseThrow().isAvailable()).isTrue();
        assertThat(cleaner().findCandidates(cleanupContext(10),null,100).candidates()).isEmpty();
        clock.now=NOW.plus(Duration.ofDays(30)); assertThat(cleanRuns().deletedCount()).isEqualTo(1);
        tx.executeWithoutResult(status -> contributor.apply(ctx,io.saasforge.retention.core.RetentionAction.DELETE,java.util.List.of(100L)));
        assertThat(fileRepository.findAssetByCode(7L,"raw")).isEmpty();
        assertThat(jdbc.queryForObject("select status from file_asset where id=?",String.class,rawFileId)).isEqualTo("DELETED");
        assertThat(jdbc.queryForObject("select object_deletion_source_app_id from file_asset where id=?",Long.class,rawFileId)).isEqualTo(10L);
        assertThat(jdbc.queryForObject("select object_deleted_at from file_asset where id=?",java.sql.Timestamp.class,rawFileId)).isNull();
        assertThat(fileRepository.findBindingsByFileId(7L,10L,rawFileId)).isEmpty();
        assertThat(objects).containsKey("raw");
        var physicalCleanup=cleaner();
        var physicalContext=cleanupContext(10);
        assertThat(physicalCleanup.findCandidates(physicalContext,null,100).candidates())
                .extracting(io.saasforge.retention.core.RetentionCandidate::resourceId).containsExactly(rawFileId);
        assertThat(physicalCleanup.apply(physicalContext,io.saasforge.retention.core.RetentionAction.DELETE,java.util.List.of(rawFileId)).deletedCount()).isEqualTo(1);
        assertThat(objects).doesNotContainKey("raw"); assertThat(objects).containsKey("image");
        assertThat(jdbc.queryForObject("select object_deleted_at from file_asset where id=?",java.sql.Timestamp.class,rawFileId))
                .isEqualTo(java.sql.Timestamp.from(physicalContext.now()));
        assertThat(jdbc.queryForObject("select object_deletion_job_id from file_asset where id=?",Long.class,rawFileId))
                .isEqualTo(physicalContext.currentJobId());
        assertThat(physicalCleanup.findCandidates(physicalContext,null,100).candidates()).isEmpty();
        assertThat(cleanExpected().deletedCount()).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> debugFiles.readExpected(context(10,7),revision,1024)).isInstanceOf(RuntimeException.class);
        assertThat(debug.findRevision(scope,revision.revisionId())).isPresent();
    }
    @Test void allBatchSourcesAreLockedBeforeAnyCaseRunJobOrFile() throws Exception {
        var actor=context(10,7);
        jdbc.update("insert into file_parse_request select (jsonb_populate_record(null::file_parse_request,to_jsonb(r)||jsonb_build_object('id',200,'async_job_id',901,'idempotency_key','batch-source','biz_id','other'))).* from file_parse_request r where id=100");
        jdbc.update("insert into file_parse_input_item select (jsonb_populate_record(null::file_parse_input_item,to_jsonb(r)||jsonb_build_object('input_item_id',302,'request_id',200))).* from file_parse_input_item r where input_item_id=102");
        jdbc.update("insert into file_parse_artifact select (jsonb_populate_record(null::file_parse_artifact,to_jsonb(r)||jsonb_build_object('artifact_id',301,'input_item_id',302,'request_id',200))).* from file_parse_artifact r where artifact_id=101");
        var processing=new io.saasforge.file.application.InternalProcessingBindingService(fileRepository,ids::incrementAndGet,clock,java.util.List.of(new io.saasforge.fileparsing.adapter.file.FileParseDebugFileMutationGuard(debug)));
        tx.executeWithoutResult(status -> processing.attach(new io.saasforge.file.application.AttachExistingForProcessingCommand(7L,"image",new io.saasforge.file.application.ExpectedFileBinding("FILE_PARSE_REQUEST","100","INPUT"),new io.saasforge.file.application.ExpectedFileBinding("FILE_PARSE_REQUEST","200","INPUT"),"test",actor.appContext(),"request:200")));
        var selection=new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection(200L,java.util.List.of(new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection.Root(null,null,java.util.List.of(301L),java.util.List.of())));
        var first=cases.create(actor,new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Create("batch-first","",java.util.List.of()));
        var second=cases.create(actor,new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Create("batch-second","",java.util.List.of()));
        cases.append(actor,first.caseId(),new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Append(0,selection,io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.PARSE_COMPARE,JSON.readTree("{}"),io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact()));
        cases.append(actor,second.caseId(),new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Append(0,selection(),io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.RULE_REPLAY,JSON.readTree("{}"),io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact()));
        cases.archive(actor,first.caseId(),1); cases.archive(actor,second.caseId(),1);
        var locked=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var blocker=pool.submit(() -> tx.executeWithoutResult(status -> { jdbc.queryForList("select id from file_parse_request where id=100 for update"); locked.countDown(); await(release); }));
            await(locked); var cleaning=pool.submit(this::cleanExpected);
            try {
                assertWaitingForLock(cleaning,"file_parse_request");
                tx.executeWithoutResult(status -> { jdbc.queryForList("select id from file_parse_request where id=200 for update nowait"); jdbc.queryForList("select id from file_parse_debug_case where id=? for update nowait",first.caseId()); });
            } finally { release.countDown(); }
            blocker.get(10,java.util.concurrent.TimeUnit.SECONDS); assertThat(cleaning.get(10,java.util.concurrent.TimeUnit.SECONDS).deletedCount()).isEqualTo(2);
        }
    }
    @Test void currentRetentionJobTimeoutAfterFileWaitRollsBackEverything() throws Exception {
        var scope=terminal(); clock.now=NOW.plus(Duration.ofDays(30));
        var file=jdbc.queryForObject("select file_id from file_parse_debug_staging where role='OUTPUT'",Long.class);
        var locked=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var blocker=pool.submit(() -> tx.executeWithoutResult(status -> { fileRepository.findAssetByIdForUpdate(7L,file).orElseThrow(); locked.countDown(); await(release); }));
            await(locked); var cleaning=pool.submit(this::cleanRuns);
            try { assertWaitingForLock(cleaning,"file_asset"); clock.now=clock.now.plusSeconds(301); } finally { release.countDown(); }
            blocker.get(10,java.util.concurrent.TimeUnit.SECONDS);
            var result=cleaning.get(10,java.util.concurrent.TimeUnit.SECONDS); assertThat(result.truncated()).isTrue(); assertThat(result.deletedCount()).isZero();
        }
        assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,800L)).isNotEmpty(); assertThat(objects).hasSize(5);
    }

    @Test void sourceFileHoldAddedAfterLogicalDeletionPausesDurableObjectRetry() {
        terminal(); clock.now=NOW.plus(Duration.ofDays(30));
        doAnswer(call -> { throw new IllegalStateException("unavailable"); }).when(storage).deleteObject(any());
        assertThat(cleanRuns().deletedCount()).isEqualTo(1); assertThat(objects).hasSize(5);
        hold("file-internal-upload",fileRepository.findAssetByCode(7L,"raw").orElseThrow().fileId());
        doAnswer(call -> { objects.remove(call.getArgument(0)); return null; }).when(storage).deleteObject(any());
        clock.now=clock.now.plusSeconds(3601); assertThat(sweep().deletedCount()).isZero(); assertThat(objects).hasSize(5);
        jdbc.update("delete from data_retention_hold"); assertThat(sweep().deletedCount()).isEqualTo(2); assertThat(objects).hasSize(3);
    }

    @Test void unresolvedActualAiInvocationBlocksReleaseIncludingExpiredUnknownButOtherScopesDoNot() {
        var scope=terminal(); clock.now=NOW.plus(Duration.ofDays(30));
        jdbc.update("insert into ai_invocation(id,tenant_id,source_app_id,invocation_type,biz_type,biz_id,provider_code,model_name,idempotency_key,status,attempt_count,retention_expires_at,created_at,updated_at) values(9601,7,10,'AGENT_MODEL_TURN','FILE_PARSE_DEBUG_RUN','800','provider','model','debug-retention-fixture','PENDING',0,?,?,?)",java.sql.Timestamp.from(NOW),java.sql.Timestamp.from(NOW),java.sql.Timestamp.from(NOW));
        assertThat(cleanRuns().deletedCount()).isZero();
        jdbc.update("update ai_invocation set status='RUNNING',attempt_count=1,lease_expires_at=?,expired_reclaim_allowed=false where id=9601",java.sql.Timestamp.from(NOW.plusSeconds(30)));
        assertThat(cleanRuns().deletedCount()).isZero();
        assertThat(debug.pinnedDependencies(scope,OwnerType.RUN,800L)).isNotEmpty();
        jdbc.update("insert into ai_invocation select (jsonb_populate_record(null::ai_invocation,to_jsonb(a)||'{\"id\":9602,\"source_app_id\":20}'::jsonb)).* from ai_invocation a where id=9601");
        jdbc.update("insert into ai_invocation select (jsonb_populate_record(null::ai_invocation,to_jsonb(a)||'{\"id\":9603,\"tenant_id\":8}'::jsonb)).* from ai_invocation a where id=9601");
        jdbc.update("update ai_invocation set status='FAILED',lease_expires_at=null,completed_at=?,request_digest=?,request_redacted_at=? where id=9601",java.sql.Timestamp.from(NOW),"a".repeat(64),java.sql.Timestamp.from(NOW));
        assertThat(cleanRuns().deletedCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from ai_invocation where status='RUNNING'",Integer.class)).isEqualTo(2);
    }
    @Test void ownedDeletionStateAloneCannotAuthorizeCollectionBeforeTerminalRelease() {
        var scope=terminal();
        tx.executeWithoutResult(status -> debug.releasePins(scope,OwnerType.RUN,800L,9L,null,NOW));
        jdbc.update("update file_parse_debug_staging set state='OWNED_RECONCILING',next_cleanup_at=? where run_id=800",java.sql.Timestamp.from(NOW));
        clock.now=NOW.plusSeconds(3601);
        assertThat(sweep().deletedCount()).isZero(); assertThat(objects).hasSize(5);
    }

    @Test void unrelatedFutureRevisionReservationIsOutsideSelectedOwnerClosureAndRelease() {
        var scope=terminal();
        var revision=debug.findRevision(scope,debug.pageRunCases(scope,800L,0,100).getFirst().revisionId()).orElseThrow();
        jdbc.update("insert into file_parse_request select (jsonb_populate_record(null::file_parse_request,to_jsonb(r)||jsonb_build_object('id',200,'async_job_id',901,'idempotency_key','unpublished-source'))).* from file_parse_request r where id=100");
        var pending=tx.execute(status -> debugFiles.reserveExpected(context(10,7),revision.caseId(),99999L,java.util.List.of(100L,200L),"{}".getBytes(),1024));
        var closure=new PostgresFileParseDebugRetentionRepository(jdbc).closure(scope,java.util.List.of(800L),java.util.List.of());
        assertThat(closure.sourceIds()).containsExactly(100L);
        assertThat(closure.fileCodes()).doesNotContain(pending.fileCode());
        clock.now=NOW.plus(Duration.ofDays(30)); assertThat(cleanRuns().deletedCount()).isEqualTo(1);
        cases.archive(context(10,7),revision.caseId(),1);
        assertThat(cleanExpected().deletedCount()).isEqualTo(1);
        assertThat(stagingRepository.find(scope,pending.fileCode(),false).orElseThrow().state()).isEqualTo(io.saasforge.fileparsing.core.debug.FileParseDebugStaging.State.RESERVED);
        assertThat(fileRepository.findAssetById(7L,pending.fileId()).orElseThrow().status().name()).isEqualTo("PENDING_UPLOAD");
    }

}
