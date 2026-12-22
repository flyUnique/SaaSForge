package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.file.adapter.persistence.mybatis.FileAssetMapper;
import io.saasforge.file.adapter.persistence.mybatis.FileBindingMapper;
import io.saasforge.file.adapter.persistence.mybatis.MybatisPlusFileRepository;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter;
import io.saasforge.fileparsing.adapter.file.FileParseDebugFileMutationGuard;
import io.saasforge.fileparsing.adapter.file.FileParseDebugSourceContentAdapter;
import io.saasforge.fileparsing.adapter.persistence.mybatis.debug.PostgresFileParseDebugRepository;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseService;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands;
import io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import io.saasforge.fileparsing.core.debug.FileParseGoldenComparator;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Native PostgreSQL source/pin/File repositories and actual File application service; object store is an in-memory fixture. */
class FileParseDebugCaseLifecyclePostgresTest extends FileParseDebugCaseLifecyclePostgresSupport {
    @Test void archiveUsesCurrentAuthorityWithoutSourceDownloadAndRecordsIndependentAction() {
        var actor=context(10,7);
        var owner=cases.create(actor,new FileParseDebugCaseCommands.Create("archive","Golden",List.of()));
        var revision=cases.append(actor,owner.caseId(),append(0,"{}"));
        objects.clear(); // retirement must not download corrupt/missing source or expected bytes
        var archived=cases.archive(actor,owner.caseId(),1);
        assertThat(archived.archived()).isTrue();
        assertThat(archived.currentRevisionId()).isEqualTo(revision.revisionId());
        assertThat(debug.pinnedDependencies(revision.scope(),FileParseDebugRecords.OwnerType.REVISION,revision.revisionId())).isEmpty();
        assertThat(io.saasforge.fileparsing.core.crypto.CanonicalJson.toCanonicalString(debug.findRevision(revision.scope(),revision.revisionId()).orElseThrow().sourceSelection())).isEqualTo(io.saasforge.fileparsing.core.crypto.CanonicalJson.toCanonicalString(revision.sourceSelection()));
        assertThat(jdbc.queryForObject("select action_by from file_parse_debug_case_action where case_id=? and action_type='ARCHIVE'",Long.class,owner.caseId())).isEqualTo(9L);
        assertThatThrownBy(() -> jdbc.update("update file_parse_debug_case_action set action_by=9 where case_id=?",owner.caseId())).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> cases.append(actor,owner.caseId(),append(2,"{}"))).hasMessageContaining("VERSION_CONFLICT");
    }
    @Test void retiringOldRevisionPreservesCurrentRevisionAndRejectsStaleOrCrossScopeAction() {
        var actor=context(10,7);
        var owner=cases.create(actor,new FileParseDebugCaseCommands.Create("retire","Golden",List.of()));
        var old=cases.append(actor,owner.caseId(),append(0,"{}"));
        var current=cases.append(actor,owner.caseId(),append(1,"{\"v\":2}"));
        for(var other:List.of(context(20,7),context(10,8)))
            assertThatThrownBy(() -> cases.retire(other,old.revisionId(),2)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> cases.retire(actor,old.revisionId(),1)).hasMessageContaining("VERSION_CONFLICT");
        assertThatThrownBy(() -> cases.retire(actor,current.revisionId(),2))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, failure -> {
                    assertThat(failure.errorType()).isEqualTo(io.saasforge.error.ErrorType.CONFLICT);
                    assertThat(failure.errorCode()).isEqualTo("DEBUG_CURRENT_REVISION_REQUIRES_ARCHIVE");
                });
        cases.retire(actor,old.revisionId(),2);
        assertThat(debug.pinnedDependencies(old.scope(),FileParseDebugRecords.OwnerType.REVISION,old.revisionId())).isEmpty();
        assertThat(debug.pinnedDependencies(current.scope(),FileParseDebugRecords.OwnerType.REVISION,current.revisionId())).hasSize(10);
        assertThat(cases.readExpected(actor,current.revisionId())).isEqualTo(io.saasforge.common.json.JsonContractSupport.strictMapper().readTree("{\"v\":2}"));
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_case_action where action_type='RETIRE'",Integer.class)).isEqualTo(1);
    }
    @Test void currentRevisionConflictPreservesCaseHistoryAndAllRetainedPins() {
        var actor=context(10,7);
        var owner=cases.create(actor,new FileParseDebugCaseCommands.Create("current-conflict","Golden",List.of()));
        var revision=cases.append(actor,owner.caseId(),append(0,"{}"));
        var before=debug.findCase(revision.scope(),owner.caseId()).orElseThrow();
        var pins=debug.pinnedDependencies(revision.scope(),FileParseDebugRecords.OwnerType.REVISION,revision.revisionId());

        assertThatThrownBy(() -> cases.retire(actor,revision.revisionId(),before.versionNo()))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, failure -> {
                    assertThat(failure.errorType()).isEqualTo(io.saasforge.error.ErrorType.CONFLICT);
                    assertThat(failure.errorCode()).isEqualTo("DEBUG_CURRENT_REVISION_REQUIRES_ARCHIVE");
                    assertThat(failure.getMessage()).contains("归档");
                });

        assertThat(debug.findCase(revision.scope(),owner.caseId()).orElseThrow()).isEqualTo(before);
        assertThat(debug.isRevisionRetired(revision.scope(),revision.revisionId())).isFalse();
        assertThat(debug.pinnedDependencies(revision.scope(),FileParseDebugRecords.OwnerType.REVISION,revision.revisionId())).containsExactlyElementsOf(pins);
        assertThat(debug.findRevision(revision.scope(),revision.revisionId())).isPresent();
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_case_action where case_id=?",Integer.class,owner.caseId())).isZero();
    }
    @Test void actualRunReferencesKeepExpectedAliveAfterArchiveAndRollbackAsOneTransaction() {
        var actor=context(10,7);
        var owner=cases.create(actor,new FileParseDebugCaseCommands.Create("run-ref","Golden",List.of()));
        var revision=cases.append(actor,owner.caseId(),append(0,"{}"));
        var references=new io.saasforge.fileparsing.application.debug.FileParseDebugReferenceService(debug,jobs,cases,caseSource,debugFiles,Clock.fixed(NOW,ZoneOffset.UTC));
        var run=run(revision);
        tx.executeWithoutResult(status -> { createRun(run,revision); references.acquireAdmission(actor,run.runId()); status.setRollbackOnly(); });
        assertThat(debug.findRun(revision.scope(),run.runId())).isEmpty();
        assertThat(debug.pinnedDependencies(revision.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId())).isEmpty();
        tx.executeWithoutResult(status -> { createRun(run,revision); references.acquireAdmission(actor,run.runId()); });
        assertThat(debug.pinnedDependencies(revision.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId())).hasSize(10);
        cases.archive(actor,owner.caseId(),1);
        assertThat(debug.hasFilePins(revision.scope(),revision.expectedFileCode())).isTrue();
        assertThat(cases.readExpected(actor,revision.revisionId())).isEqualTo(JSON.readTree("{}"));
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> references.acquireAdmission(actor,run.runId()))).hasMessageContaining("UNAVAILABLE");
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> debug.releasePins(revision.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId(),9L,null,NOW))).hasMessageContaining("ACTIVE_RUN");
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> nativeFiles.unbindActiveRole(actor,"FILE_PARSE_DEBUG_GOLDEN",owner.caseId().toString(),"REVISION_"+revision.revisionId())))
                .isInstanceOf(io.saasforge.file.application.FileValidationException.class);
        org.mockito.Mockito.doThrow(new SecurityException("run-reader-revoked")).when(handler).requireAccess(any(),any(),any());
        assertThatThrownBy(() -> cases.readExpected(actor,revision.revisionId())).hasMessage("run-reader-revoked");
        assertThat(debug.hasFilePins(revision.scope(),revision.expectedFileCode())).isTrue();
    }
    @Test void archiveWaitsForActualRunAdmissionAndCannotReleaseTheNewRunPins() throws Exception {
        var actor=context(10,7);
        var owner=cases.create(actor,new FileParseDebugCaseCommands.Create("race-ref","Golden",List.of()));
        var revision=cases.append(actor,owner.caseId(),append(0,"{}"));
        var acquired=new java.util.concurrent.CountDownLatch(1); var commit=new java.util.concurrent.CountDownLatch(1);
        var wrapped=new DelegatingFiles(debugFiles) {
            @Override public List<FileParseDebugRecords.Dependency> lockReferences(io.saasforge.security.SecurityContext c,
                    List<io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource> source,List<FileParseDebugRecords.Revision> revisions) {
                var result=super.lockReferences(c,source,revisions); acquired.countDown(); await(commit); return result;
            }
        };
        var refs=new io.saasforge.fileparsing.application.debug.FileParseDebugReferenceService(debug,jobs,cases,caseSource,wrapped,Clock.fixed(NOW,ZoneOffset.UTC));
        var run=run(revision);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var admission=pool.submit(() -> tx.executeWithoutResult(status -> { createRun(run,revision); refs.acquireAdmission(actor,run.runId()); }));
            await(acquired);
            var archive=pool.submit(() -> cases.archive(actor,owner.caseId(),1));
            try { assertWaitingForLock(archive,"file_parse_request"); } finally { commit.countDown(); }
            admission.get(10,java.util.concurrent.TimeUnit.SECONDS); assertThat(archive.get(10,java.util.concurrent.TimeUnit.SECONDS).archived()).isTrue();
            assertThat(debug.pinnedDependencies(revision.scope(),FileParseDebugRecords.OwnerType.REVISION,revision.revisionId())).isEmpty();
            assertThat(debug.pinnedDependencies(revision.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId())).hasSize(10);
            assertThat(cases.readExpected(actor,revision.revisionId())).isEqualTo(JSON.readTree("{}"));
        }
    }
    @Test void referenceAdmissionRejectsChangedFileDigestAndWrongJobRequesterWithoutPartialPins() {
        var actor=context(10,7);
        var owner=cases.create(actor,new FileParseDebugCaseCommands.Create("invalid-ref","Golden",List.of()));
        var revision=cases.append(actor,owner.caseId(),append(0,"{}")); var run=run(revision);
        tx.executeWithoutResult(status -> createRun(run,revision));
        var refs=new io.saasforge.fileparsing.application.debug.FileParseDebugReferenceService(debug,jobs,cases,caseSource,debugFiles,Clock.fixed(NOW,ZoneOffset.UTC));
        for (var other:List.of(context(20,7),context(10,8))) assertThatThrownBy(() -> tx.executeWithoutResult(status -> refs.acquireAdmission(other,run.runId()))).isInstanceOf(RuntimeException.class);
        jdbc.update("update async_job set requested_by_id=8 where job_id=801");
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> refs.acquireAdmission(actor,run.runId()))).hasMessageContaining("UNAVAILABLE");
        jdbc.update("update async_job set requested_by_id=9 where job_id=801");
        jdbc.update("update file_asset set checksum_sha256=? where file_code=?","f".repeat(64),revision.expectedFileCode());
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> refs.acquireAdmission(actor,run.runId()))).hasMessageContaining("REFERENCE_FILE_CHANGED");
        assertThat(debug.pinnedDependencies(revision.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId())).isEmpty();
    }
    @Test void actualSourceCleanupWaitsForCasePublicationThenRechecksPins() throws Exception {
        var actor=context(10,7);
        var rawFileId=fileRepository.findAssetByCode(7L,"raw").orElseThrow().fileId();
        jdbc.update("update file_parse_request set status='ACCEPTED',terminal_at=? where id=100",java.sql.Timestamp.from(NOW.minusSeconds(172800)));
        jdbc.update("update file_parse_stage_receipt set output_artifact_refs='{\"raw\":\"raw\"}'::jsonb where id=401");
        var owner=cases.create(actor,new FileParseDebugCaseCommands.Create("cleanup-race","Golden",List.of()));
        var acquired=new java.util.concurrent.CountDownLatch(1); var commit=new java.util.concurrent.CountDownLatch(1);
        var wrapped=new DelegatingFiles(debugFiles) {
            @Override public void lockAndComplete(io.saasforge.security.SecurityContext c,
                    io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource source,Staged expected) {
                super.lockAndComplete(c,source,expected); acquired.countDown(); await(commit);
            }
        };
        var publisher=new FileParseDebugCaseService(debug,caseSource,wrapped,new FileParseGoldenComparator(),tx,JSON,Clock.fixed(NOW,ZoneOffset.UTC),ids::incrementAndGet);
        var internal=new io.saasforge.file.application.InternalArtifactApplicationService(fileRepository,storage,ids::incrementAndGet,
                () -> "artifact-"+ids.incrementAndGet(),Clock.fixed(NOW,ZoneOffset.UTC),new FileProperties(),
                new io.saasforge.file.application.InternalArtifactBindingPolicyRegistry(List.of(new io.saasforge.fileparsing.adapter.file.FileParsingInternalArtifactBindingPolicy())),
                id -> context(id,7).appContext(),List.of(new FileParseDebugFileMutationGuard(debug),new io.saasforge.fileparsing.adapter.file.FileParseDebugStagingHoldGuard(stagingRepository,holds,stagingClock)));
        var cleanup=new io.saasforge.fileparsing.adapter.retention.FileParseArtifactRetentionContributor(receiptMapper,internal);
        var ctx=new io.saasforge.retention.core.RetentionCleanupContext(7L,10L,null,NOW,NOW,false,io.saasforge.retention.core.RetentionResourceScope.APP);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var publication=pool.submit(() -> publisher.append(actor,owner.caseId(),append(0,"{}")));
            await(acquired);
            var deletion=pool.submit(() -> tx.execute(status -> cleanup.apply(ctx,io.saasforge.retention.core.RetentionAction.DELETE,List.of(100L))));
            try { assertWaitingForLock(deletion,"file_parse_request"); } finally { commit.countDown(); }
            var revision=publication.get(10,java.util.concurrent.TimeUnit.SECONDS); deletion.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(nativeFiles.getByCode(actor,"raw").isAvailable()).isTrue(); assertThat(objects).containsKeys("raw");
            assertThat(cleaner().findCandidates(cleanupContext(10),null,100).candidates()).isEmpty();
            assertThat(cases.readExpected(actor,revision.revisionId())).isEqualTo(JSON.readTree("{}"));
            cases.archive(actor,owner.caseId(),1);
            tx.executeWithoutResult(status -> cleanup.apply(ctx,io.saasforge.retention.core.RetentionAction.DELETE,List.of(100L)));
            assertThat(fileRepository.findAssetByCode(7L,"raw")).isEmpty();
            assertThat(jdbc.queryForObject("select deleted_at from file_asset where tenant_id=7 and file_code='raw'",java.sql.Timestamp.class)).isNotNull();
            assertThat(jdbc.queryForObject("select object_deletion_source_app_id from file_asset where id=?",Long.class,rawFileId)).isEqualTo(10L);
            assertThat(jdbc.queryForObject("select object_deleted_at from file_asset where id=?",java.sql.Timestamp.class,rawFileId)).isNull();
            assertThat(fileRepository.findBindingsByFileId(7L,10L,rawFileId)).isEmpty();
            assertThat(objects).containsKey("raw");
            var physicalCleanup=cleaner();
            var physicalContext=cleanupContext(10);
            assertThat(physicalCleanup.findCandidates(physicalContext,null,100).candidates())
                    .extracting(io.saasforge.retention.core.RetentionCandidate::resourceId).containsExactly(rawFileId);
            assertThat(physicalCleanup.apply(physicalContext,io.saasforge.retention.core.RetentionAction.DELETE,List.of(rawFileId)).deletedCount()).isEqualTo(1);
            assertThat(objects).doesNotContainKey("raw");
            assertThat(jdbc.queryForObject("select object_deleted_at from file_asset where id=?",java.sql.Timestamp.class,rawFileId))
                    .isEqualTo(java.sql.Timestamp.from(physicalContext.now()));
            assertThat(jdbc.queryForObject("select object_deletion_job_id from file_asset where id=?",Long.class,rawFileId))
                    .isEqualTo(physicalContext.currentJobId());
            assertThat(physicalCleanup.findCandidates(physicalContext,null,100).candidates()).isEmpty();
            assertThat(fileRepository.findAssetByCode(7L,"image").orElseThrow().isAvailable()).isTrue();
        }
    }
    @Test void archiveAndRetireRecheckCurrentAuthorityAndRollbackActionsOnRevocation() {
        var actor=context(10,7); var owner=cases.create(actor,new FileParseDebugCaseCommands.Create("revoked-archive","Golden",List.of()));
        var old=cases.append(actor,owner.caseId(),append(0,"{}")); cases.append(actor,owner.caseId(),append(1,"{}"));
        org.mockito.Mockito.doThrow(new SecurityException("revoked")).when(handler).requireAccess(any(),any(),any());
        assertThatThrownBy(() -> cases.archive(actor,owner.caseId(),2)).hasMessage("revoked");
        assertThatThrownBy(() -> cases.retire(actor,old.revisionId(),2)).hasMessage("revoked");
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_case_action",Integer.class)).isZero();
        assertThat(debug.pinnedDependencies(old.scope(),FileParseDebugRecords.OwnerType.REVISION,old.revisionId())).hasSize(10);
        assertThat(debug.findCase(old.scope(),owner.caseId()).orElseThrow().archived()).isFalse();
    }
    @Test void ordinaryAdmissionDoesNotAcceptAlreadyExecutedOrReusedCaseFacts() {
        var actor=context(10,7); var owner=cases.create(actor,new FileParseDebugCaseCommands.Create("executed-admission","Golden",List.of()));
        var revision=cases.append(actor,owner.caseId(),append(0,"{}")); var run=run(revision);
        tx.executeWithoutResult(status -> createRun(run,revision));
        jdbc.update("update file_parse_debug_run_case set state='ERROR',error_code='ALREADY_EXECUTED' where id=802");
        var refs=new io.saasforge.fileparsing.application.debug.FileParseDebugReferenceService(debug,jobs,cases,caseSource,debugFiles,Clock.fixed(NOW,ZoneOffset.UTC));
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> refs.acquireAdmission(actor,run.runId()))).hasMessageContaining("UNAVAILABLE");
        assertThat(debug.pinnedDependencies(revision.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId())).isEmpty();
    }
    @Test void archiveLocksActualFilesBeforeReleasingReferencesEvenWhenObjectsAreMissing() throws Exception {
        var actor=context(10,7); var owner=cases.create(actor,new FileParseDebugCaseCommands.Create("release-lock","Golden",List.of()));
        var revision=cases.append(actor,owner.caseId(),append(0,"{}")); objects.clear();
        var locked=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var blocker=pool.submit(() -> tx.executeWithoutResult(status -> {
                jdbc.queryForList("select id from file_asset where tenant_id=7 and file_code=? for update",revision.expectedFileCode());
                locked.countDown(); await(release);
            }));
            await(locked); var archive=pool.submit(() -> cases.archive(actor,owner.caseId(),1));
            try { assertWaitingForLock(archive,"file_asset"); } finally { release.countDown(); }
            blocker.get(10,java.util.concurrent.TimeUnit.SECONDS); assertThat(archive.get(10,java.util.concurrent.TimeUnit.SECONDS).archived()).isTrue();
        }
    }
    @Test void archiveRechecksAuthorityAfterWaitingForFileLock() throws Exception {
        var actor=context(10,7); var owner=cases.create(actor,new FileParseDebugCaseCommands.Create("release-revocation","Golden",List.of()));
        var revision=cases.append(actor,owner.caseId(),append(0,"{}"));
        var locked=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var blocker=pool.submit(() -> tx.executeWithoutResult(status -> {
                jdbc.queryForList("select id from file_asset where tenant_id=7 and file_code=? for update",revision.expectedFileCode());
                locked.countDown(); await(release);
            }));
            await(locked); var archive=pool.submit(() -> cases.archive(actor,owner.caseId(),1));
            try {
                assertWaitingForLock(archive,"file_asset");
                org.mockito.Mockito.doThrow(new SecurityException("revoked-after-lock")).when(handler).requireAccess(any(),any(),any());
            } finally { release.countDown(); }
            blocker.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThatThrownBy(() -> archive.get(10,java.util.concurrent.TimeUnit.SECONDS)).hasCauseInstanceOf(SecurityException.class);
            assertThat(debug.findCase(revision.scope(),owner.caseId()).orElseThrow().archived()).isFalse();
            assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_case_action",Integer.class)).isZero();
            assertThat(debug.pinnedDependencies(revision.scope(),FileParseDebugRecords.OwnerType.REVISION,revision.revisionId())).hasSize(10);
        }
    }
    @Test void archiveRequiresBusinessAuthorityButNotAnExecutableProfileOrReadableSource() {
        var actor=context(10,7); var owner=cases.create(actor,new FileParseDebugCaseCommands.Create("disabled-source","Golden",List.of()));
        var revision=cases.append(actor,owner.caseId(),append(0,"{}"));
        jdbc.update("update file_parse_profile set status='DISABLED' where app_id=10"); objects.clear();
        assertThatThrownBy(() -> cases.readExpected(actor,revision.revisionId())).isInstanceOf(RuntimeException.class);
        assertThat(cases.archive(actor,owner.caseId(),1).archived()).isTrue();
        assertThat(debug.pinnedDependencies(revision.scope(),FileParseDebugRecords.OwnerType.REVISION,revision.revisionId())).isEmpty();
    }
    @Test void archiveDoesNotReacquireAlreadyRetiredRevisionsWhoseSourceWasCleaned() {
        var actor=context(10,7); var owner=cases.create(actor,new FileParseDebugCaseCommands.Create("retired-source","Golden",List.of()));
        var old=cases.append(actor,owner.caseId(),append(0,"{}"));
        jdbc.update("""
                insert into file_parse_request select (jsonb_populate_record(null::file_parse_request,
                    to_jsonb(r)||jsonb_build_object('id',200,'async_job_id',901,'idempotency_key','new-source','biz_id','other'))).*
                    from file_parse_request r where id=100
                """);
        jdbc.update("""
                insert into file_parse_input_item select (jsonb_populate_record(null::file_parse_input_item,
                    to_jsonb(r)||jsonb_build_object('input_item_id',302,'request_id',200))).*
                    from file_parse_input_item r where input_item_id=102
                """);
        jdbc.update("""
                insert into file_parse_artifact select (jsonb_populate_record(null::file_parse_artifact,
                    to_jsonb(r)||jsonb_build_object('artifact_id',301,'input_item_id',302,'request_id',200))).*
                    from file_parse_artifact r where artifact_id=101
                """);
        var processing=new io.saasforge.file.application.InternalProcessingBindingService(fileRepository,ids::incrementAndGet,
                Clock.fixed(NOW,ZoneOffset.UTC),List.of(new FileParseDebugFileMutationGuard(debug),new io.saasforge.fileparsing.adapter.file.FileParseDebugStagingHoldGuard(stagingRepository,holds,stagingClock)));
        tx.executeWithoutResult(status -> processing.attach(new io.saasforge.file.application.AttachExistingForProcessingCommand(7L,"image",
                new io.saasforge.file.application.ExpectedFileBinding("FILE_PARSE_REQUEST","100","INPUT"),
                new io.saasforge.file.application.ExpectedFileBinding("FILE_PARSE_REQUEST","200","INPUT"),"test",context(10,7).appContext(),"request:200")));
        var selection=new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection(200L,List.of(
                new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection.Root(null,null,List.of(301L),List.of())));
        var current=cases.append(actor,owner.caseId(),new FileParseDebugCaseCommands.Append(1,selection,FileParseDebugRecords.Mode.PARSE_COMPARE,JSON.readTree("{}"),FileParseGoldenAssertions.exact()));
        cases.retire(actor,old.revisionId(),2);
        jdbc.update("delete from file_parse_request where id=100");
        assertThat(cases.archive(actor,owner.caseId(),3).archived()).isTrue();
        assertThat(debug.findRevision(old.scope(),old.revisionId())).isPresent();
        assertThat(debug.pinnedDependencies(current.scope(),FileParseDebugRecords.OwnerType.REVISION,current.revisionId())).isEmpty();
    }
    private FileParseDebugRecords.Run run(FileParseDebugRecords.Revision revision) {
        var definition=JSON.createObjectNode(); definition.put("revisionId",revision.revisionId());
        return new FileParseDebugRecords.Run(800L,revision.scope(),FileParseDebugRecords.Mode.RULE_REPLAY,FileParseDebugRecords.RunState.PENDING,
                "run-key",io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(definition),definition,9L,801L,null,0,0,1,0,0,0,0,0,NOW,NOW.plusSeconds(600),null,null,null);
    }
    private void createRun(FileParseDebugRecords.Run run,FileParseDebugRecords.Revision revision) {
        var job=io.saasforge.asynctask.core.AsyncJob.create(new io.saasforge.asynctask.core.SubmitAsyncJobCommand(7L,10L,
                "file-parsing.debug","FILE_PARSE_DEBUG_RUN",run.runId().toString(),Map.of("runId",run.runId().toString(),"frozenDigest",run.frozenDigest()),
                3,"job-key",io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,java.time.Duration.ofMinutes(10)),run.asyncJobId(),
                new io.saasforge.asynctask.core.AsyncJobRequester(io.saasforge.security.PrincipalType.SYS_USER,9L),null,NOW);
        jobs.insert(job); debug.insertRun(run);
        debug.insertRunCase(new FileParseDebugRecords.RunCase(802L,run.scope(),run.runId(),0,revision.revisionId(),FileParseDebugRecords.CaseState.PENDING,0,null,null,null,null,null,null,null,0,null,null));
    }
    @Test void actualCaseRevisionStoresServerSourceExpectedFileAndPinsAtomically() {
        var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("case-a","Golden",List.of("regression")));
        var revision=cases.append(context(10,7),owner.caseId(),append(0,"{\"value\":1}"));
        assertThat(revision.sourceDigest()).isEqualTo(caseSource.prepareCaseHttp(context(10,7),selection(),FileParseDebugRecords.Mode.RULE_REPLAY).sourceDigest());
        assertThat(debug.findCase(new FileParseDebugRecords.Scope(7L,10L),owner.caseId()).orElseThrow().currentRevisionId()).isEqualTo(revision.revisionId());
        assertThat(debug.pinnedDependencies(revision.scope(),FileParseDebugRecords.OwnerType.REVISION,revision.revisionId())).hasSize(10);
        assertThat(cases.readExpected(context(10,7),revision.revisionId())).isEqualTo(io.saasforge.common.json.JsonContractSupport.strictMapper().readTree("{\"value\":1}"));
        var next=cases.append(context(10,7),owner.caseId(),append(1,"{\"value\":2}"));
        assertThat(next.previousRevisionId()).isEqualTo(revision.revisionId());
        assertThat(cases.readExpected(context(10,7),revision.revisionId())).isEqualTo(io.saasforge.common.json.JsonContractSupport.strictMapper().readTree("{\"value\":1}"));
        assertThatThrownBy(() -> jdbc.update("update file_parse_debug_case_revision set expected_digest=? where id=?","a".repeat(64),revision.revisionId())).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void staleCasCompensatesStagedFileAndCrossScopeCannotReadOrAppend() {
        var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("case-a","Golden",List.of()));
        var revision=cases.append(context(10,7),owner.caseId(),append(0,"{}"));
        long before=jdbc.queryForObject("select count(*) from file_asset where deleted_at is null",Long.class);
        assertThatThrownBy(() -> cases.append(context(10,7),owner.caseId(),append(0,"{\"stale\":true}"))).hasMessageContaining("VERSION_CONFLICT");
        assertThat(jdbc.queryForObject("select count(*) from file_asset where deleted_at is null",Long.class)).isEqualTo(before);
        for (var ctx : List.of(context(20,7),context(10,8))) {
            assertThat(cases.page(ctx,0,20)).isEmpty();
            assertThatThrownBy(() -> cases.readExpected(ctx,revision.revisionId())).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> cases.append(ctx,owner.caseId(),append(1,"{}"))).isInstanceOf(RuntimeException.class);
        }
    }

    @Test void fileUnbindWaitingForPublicationLockSeesNewPinAfterCommit() throws Exception { fileMutationRace("UNBIND"); }
    @Test void multiFileDeleteWaitingForPublicationLockSeesNewPinAfterCommit() throws Exception { fileMutationRace("DELETE"); }
    @Test void temporaryExpiryUsesTheSameFileBeforeBindingLockOrder() throws Exception { fileMutationRace("TEMP"); }
    @Test void reservedReplaceWaitingForPublicationLockSeesNewPinAfterCommit() throws Exception { fileMutationRace("REPLACE"); }
    private void fileMutationRace(String action) throws Exception {
        var original=context(10,7);
        var system=io.saasforge.security.SecurityContext.systemExecution(original.tenantContext(),original.appContext(),"trace","replacement-test");
        var binding=new io.saasforge.file.application.ExpectedFileBinding("FILE_PARSE_REQUEST","100","OCR_RAW");
        var replacement="REPLACE".equals(action) ? tx.execute(status -> nativeFiles.reserveInternalDirectUpload(
                new io.saasforge.file.application.ReserveFileUploadCommand(system,"replacement.json","application/json",2L,
                io.saasforge.common.crypto.Sha256Digests.bytes("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8)),"test",binding,
                FileVisibility.INTERNAL,FileSensitivityLevel.RESTRICTED,"replace-test"))) : null;
        if (replacement!=null) nativeFiles.writeReservedInternalUpload(system,replacement.fileCode(),binding,"{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("race","Golden",List.of()));
        var locked=new java.util.concurrent.CountDownLatch(1);
        var attempted=new java.util.concurrent.CountDownLatch(1);
        var continuePublication=new java.util.concurrent.CountDownLatch(1);
        var wrapped=new DelegatingFiles(debugFiles) {
            @Override public void lockAndComplete(io.saasforge.security.SecurityContext c,
                    io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource source, Staged expected) {
                super.lockAndComplete(c,source,expected); locked.countDown();
                await(continuePublication);
            }
        };
        var publisher=new FileParseDebugCaseService(debug,caseSource,wrapped,new FileParseGoldenComparator(),tx,JSON,Clock.fixed(NOW,ZoneOffset.UTC),ids::incrementAndGet);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var create=pool.submit(() -> publisher.append(context(10,7),owner.caseId(),append(0,"{}")));
            await(locked);
            var deletion=pool.submit(() -> tx.executeWithoutResult(status -> {
                attempted.countDown();
                if ("TEMP".equals(action)) {
                    var old=nativeFiles.getByCode(original,"raw");
                    var target=fileRepository.findActiveBinding(7L,10L,old.fileId(),"FILE_PARSE_REQUEST","100","OCR_RAW").orElseThrow();
                    new io.saasforge.file.application.TemporaryFileLifecycleApplicationService(fileRepository,mock(ObjectStoragePort.class),tx.getTransactionManager(),List.of(new FileParseDebugFileMutationGuard(debug),new io.saasforge.fileparsing.adapter.file.FileParseDebugStagingHoldGuard(stagingRepository,holds,stagingClock)))
                            .expireActiveBindings(7L,10L,"FILE_PARSE_REQUEST","OCR_RAW",NOW,List.of(target.bindingId()),"temporary-test",NOW);
                }
                else if ("DELETE".equals(action)) nativeFiles.deleteInternal(new io.saasforge.file.application.DeleteInternalFilesCommand(7L,"FILE_PARSE_REQUEST","100",java.util.Set.of("OCR_RAW","INPUT"),"test cleanup"),
                        new io.saasforge.file.application.InternalFileExecutionContext(original.appContext(),"test-cleanup"));
                else if ("REPLACE".equals(action)) nativeFiles.completeReservedInternalUploadReplacingActiveRole(system,replacement.fileCode(),binding);
                else nativeFiles.unbindActiveRole(context(10,7),"FILE_PARSE_REQUEST","100","OCR_RAW");
            }));
            try {
                await(attempted);
                boolean waiting=false;
                for (int n=0;n<50 && !deletion.isDone();n++) {
                    waiting=Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from pg_stat_activity where datname=current_database() and wait_event_type='Lock')",Boolean.class));
                    if(waiting) break;
                    Thread.sleep(20);
                }
                assertThat(waiting).as("actual File mutation must wait for the physical file publication lock").isTrue();
                if ("TEMP".equals(action)) assertThat(jdbc.queryForList("select query from pg_stat_activity where datname=current_database() and wait_event_type='Lock'",String.class))
                        .allSatisfy(query -> assertThat(query).contains("file_asset"));
            } finally { continuePublication.countDown(); }
            var revision=create.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThatThrownBy(() -> deletion.get(10,java.util.concurrent.TimeUnit.SECONDS)).hasCauseInstanceOf(io.saasforge.file.application.FileValidationException.class);
            assertThat(debug.hasFilePins(revision.scope(),"raw")).isTrue();
            assertThat(fileRepository.findActiveBindingsByBizRef(7L,10L,"FILE_PARSE_REQUEST","100")).hasSize(replacement==null ? 2 : 3);
            assertThat(nativeFiles.getByCode(original,"raw").isAvailable()).isTrue();
        }
    }
    @Test void failedPostUploadCasRollsBackAllPinsAndDiscardsTheActualObject() {
        var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("loser","Golden",List.of()));
        var wrapped=new DelegatingFiles(debugFiles) {
            @Override public void uploadExpected(io.saasforge.security.SecurityContext c,Staged file,byte[] bytes) {
                super.uploadExpected(c,file,bytes);
                jdbc.update("update file_parse_debug_case set version_no=version_no+1 where id=?",owner.caseId());
            }
        };
        var loser=new FileParseDebugCaseService(debug,caseSource,wrapped,new FileParseGoldenComparator(),tx,JSON,Clock.fixed(NOW,ZoneOffset.UTC),ids::incrementAndGet);
        assertThatThrownBy(() -> loser.append(context(10,7),owner.caseId(),append(0,"{}"))).hasMessageContaining("VERSION_CONFLICT");
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_case_revision",Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_source_pin",Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from file_asset where deleted_at is null",Long.class)).isEqualTo(2);
        assertThat(objects).containsOnlyKeys("image","raw");
    }

    @Test void metadataEditUsesCasAndPreservesCreatorAndImmutableExpectation() {
        var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("edit","Old",List.of()));
        var revision=cases.append(context(10,7),owner.caseId(),append(0,"{}"));
        var updated=cases.update(context(10,7),owner.caseId(),new FileParseDebugCaseCommands.Update(1,"edited","New",List.of("中文标签")));
        assertThat(updated.createdBy()).isEqualTo(owner.createdBy());
        assertThat(updated.currentRevisionId()).isEqualTo(revision.revisionId());
        assertThat(updated.code()).isEqualTo("edited"); assertThat(updated.versionNo()).isEqualTo(2);
        assertThatThrownBy(() -> cases.update(context(10,7),owner.caseId(),new FileParseDebugCaseCommands.Update(1,"again","",List.of())))
                .hasMessageContaining("VERSION_CONFLICT");
        assertThatThrownBy(() -> cases.create(context(10,7),new FileParseDebugCaseCommands.Create("unsafe","",List.of("line\nbreak"))))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void expectedReadRechecksSourceAuthorizationAndActualObjectDigest() {
        var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("read","",List.of()));
        var revision=cases.append(context(10,7),owner.caseId(),append(0,"{}"));
        org.mockito.Mockito.doThrow(new SecurityException("SOURCE_REVOKED")).when(handler).requireAccess(any(),any(),any());
        assertThatThrownBy(() -> cases.readExpected(context(10,7),revision.revisionId())).hasMessage("SOURCE_REVOKED");
        org.mockito.Mockito.doNothing().when(handler).requireAccess(any(),any(),any());
        var asset=nativeFiles.getByCode(context(10,7),revision.expectedFileCode());
        objects.put(asset.objectKey(),"[]".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThatThrownBy(() -> cases.readExpected(context(10,7),revision.revisionId())).isInstanceOf(RuntimeException.class);
    }
    @Test void dedicatedFileBudgetHonorsTwentyMiBCeilingAndSmallerCallerBudgetBeforeReservation() {
        var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("budget","",List.of()));
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> debugFiles.reserveExpected(context(10,7),owner.caseId(),99L,List.of(100L),new byte[21*1024*1024],20*1024*1024)))
                .hasMessageContaining("BUDGET_EXCEEDED");
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> debugFiles.reserveExpected(context(10,7),owner.caseId(),99L,List.of(100L),new byte[1025],1024)))
                .hasMessageContaining("BUDGET_EXCEEDED");
        assertThat(jdbc.queryForObject("select count(*) from file_asset",Long.class)).isEqualTo(2);
    }

    @Test void processingDetachCannotRemoveTheRequiredSourceBinding() {
        var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("detach-required","",List.of()));
        cases.append(context(10,7),owner.caseId(),append(0,"{}"));
        var processing=new io.saasforge.file.application.InternalProcessingBindingService(fileRepository,ids::incrementAndGet,Clock.fixed(NOW,ZoneOffset.UTC),List.of(new FileParseDebugFileMutationGuard(debug),new io.saasforge.fileparsing.adapter.file.FileParseDebugStagingHoldGuard(stagingRepository,holds,stagingClock)));
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> processing.detach(new io.saasforge.file.application.DetachProcessingBindingCommand(7L,"image",
                new io.saasforge.file.application.ExpectedFileBinding("FILE_PARSE_REQUEST","100","INPUT"),"cleanup",context(10,7).appContext(),"cleanup-test"))))
                .isInstanceOf(io.saasforge.file.application.FileValidationException.class);
    }
    @Test void unrelatedBindingCanBeReleasedWhileSourceAndGoldenBindingsStayPinned() {
        var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("detach-unrelated","",List.of()));
        var revision=cases.append(context(10,7),owner.caseId(),append(0,"{}"));
        var source=nativeFiles.getByCode(context(10,7),"image");
        fileRepository.saveBinding(new FileBinding(ids.incrementAndGet(),7L,10L,source.fileId(),"TEMPORARY_PROCESSING","200","INPUT",FileVisibility.INTERNAL,0,FileActorType.SYSTEM,null,NOW,null,"temporary:200",null,null,null));
        tx.executeWithoutResult(status -> nativeFiles.unbindActiveRole(context(10,7),"TEMPORARY_PROCESSING","200","INPUT"));
        assertThat(fileRepository.findActiveBindingsByBizRef(7L,10L,"TEMPORARY_PROCESSING","200")).isEmpty();
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> nativeFiles.unbindActiveRole(context(10,7),"FILE_PARSE_DEBUG_GOLDEN",owner.caseId().toString(),"REVISION_"+revision.revisionId())))
                .isInstanceOf(io.saasforge.file.application.FileValidationException.class);
        assertThat(cases.readExpected(context(10,7),revision.revisionId())).isEqualTo(io.saasforge.common.json.JsonContractSupport.strictMapper().readTree("{}"));
    }

    @Test void anotherRealRequestsProcessingReferenceCanDetachWithoutRemovingPinnedSource() {
        var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("detach-other-request","",List.of()));
        var revision=cases.append(context(10,7),owner.caseId(),append(0,"{}"));
        jdbc.update("""
                insert into file_parse_request select (jsonb_populate_record(null::file_parse_request,
                    to_jsonb(r)||jsonb_build_object('id',200,'async_job_id',901,'idempotency_key','other-request'))).*
                    from file_parse_request r where id=100
                """);
        var processing=new io.saasforge.file.application.InternalProcessingBindingService(fileRepository,ids::incrementAndGet,
                Clock.fixed(NOW,ZoneOffset.UTC),List.of(new FileParseDebugFileMutationGuard(debug),new io.saasforge.fileparsing.adapter.file.FileParseDebugStagingHoldGuard(stagingRepository,holds,stagingClock)));
        var reference=new io.saasforge.file.application.ExpectedFileBinding("FILE_PARSE_REQUEST","200","INPUT");
        tx.executeWithoutResult(status -> processing.attach(new io.saasforge.file.application.AttachExistingForProcessingCommand(7L,"image",
                new io.saasforge.file.application.ExpectedFileBinding("FILE_PARSE_REQUEST","100","INPUT"),reference,"test",context(10,7).appContext(),"request:200")));
        tx.executeWithoutResult(status -> processing.detach(new io.saasforge.file.application.DetachProcessingBindingCommand(7L,"image",reference,"test",context(10,7).appContext(),"request:200:detach")));
        assertThat(fileRepository.findActiveBindingsByBizRef(7L,10L,"FILE_PARSE_REQUEST","200")).isEmpty();
        assertThat(cases.readExpected(context(10,7),revision.revisionId())).isEqualTo(io.saasforge.common.json.JsonContractSupport.strictMapper().readTree("{}"));
        assertThat(nativeFiles.getByCode(context(10,7),"image").isAvailable()).isTrue();
    }
    @Test void switchingSourceRechecksOriginalCaseAuthorityAfterUploadBeforePublication() {
        var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("owner-revocation","",List.of()));
        var original=cases.append(context(10,7),owner.caseId(),append(0,"{}"));
        jdbc.update("""
                insert into file_parse_request select (jsonb_populate_record(null::file_parse_request,
                    to_jsonb(r)||jsonb_build_object('id',200,'async_job_id',901,'idempotency_key','new-source','biz_id','other'))).*
                    from file_parse_request r where id=100
                """);
        jdbc.update("""
                insert into file_parse_input_item select (jsonb_populate_record(null::file_parse_input_item,
                    to_jsonb(r)||jsonb_build_object('input_item_id',302,'request_id',200))).*
                    from file_parse_input_item r where input_item_id=102
                """);
        jdbc.update("""
                insert into file_parse_artifact select (jsonb_populate_record(null::file_parse_artifact,
                    to_jsonb(r)||jsonb_build_object('artifact_id',301,'input_item_id',302,'request_id',200))).*
                    from file_parse_artifact r where artifact_id=101
                """);
        var processing=new io.saasforge.file.application.InternalProcessingBindingService(fileRepository,ids::incrementAndGet,
                Clock.fixed(NOW,ZoneOffset.UTC),List.of(new FileParseDebugFileMutationGuard(debug),new io.saasforge.fileparsing.adapter.file.FileParseDebugStagingHoldGuard(stagingRepository,holds,stagingClock)));
        tx.executeWithoutResult(status -> processing.attach(new io.saasforge.file.application.AttachExistingForProcessingCommand(7L,"image",
                new io.saasforge.file.application.ExpectedFileBinding("FILE_PARSE_REQUEST","100","INPUT"),
                new io.saasforge.file.application.ExpectedFileBinding("FILE_PARSE_REQUEST","200","INPUT"),"test",context(10,7).appContext(),"request:200")));
        var revoked=new java.util.concurrent.atomic.AtomicBoolean();
        org.mockito.Mockito.doAnswer(call -> {
            var reference=(io.saasforge.fileparsing.core.business.FileParseBusinessReference)call.getArgument(1);
            if (revoked.get() && reference.bizId().equals("source")) throw new SecurityException("ORIGINAL_OWNER_REVOKED");
            return null;
        }).when(handler).requireAccess(any(),any(),any());
        var wrapped=new DelegatingFiles(debugFiles) {
            @Override public void uploadExpected(io.saasforge.security.SecurityContext c,Staged file,byte[] bytes) {
                super.uploadExpected(c,file,bytes); revoked.set(true);
            }
        };
        var service=new FileParseDebugCaseService(debug,caseSource,wrapped,new FileParseGoldenComparator(),tx,JSON,Clock.fixed(NOW,ZoneOffset.UTC),ids::incrementAndGet);
        var selected=new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection(200L,List.of(
                new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection.Root(null,null,List.of(301L),List.of())));
        var command=new FileParseDebugCaseCommands.Append(1,selected,FileParseDebugRecords.Mode.PARSE_COMPARE,JSON.readTree("{}"),FileParseGoldenAssertions.exact());
        assertThatThrownBy(() -> service.append(context(10,7),owner.caseId(),command)).hasMessage("ORIGINAL_OWNER_REVOKED");
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_case_revision",Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select current_revision_id from file_parse_debug_case where id=?",Long.class,owner.caseId())).isEqualTo(original.revisionId());
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_source_pin where source_request_id=200",Long.class)).isZero();
        assertThat(objects).hasSize(3);
    }
    private FileParseDebugCaseCommands.Append append(long version,String expected) {
        return new FileParseDebugCaseCommands.Append(version,selection(),FileParseDebugRecords.Mode.RULE_REPLAY,JSON.readTree(expected),FileParseGoldenAssertions.exact());
    }
}
