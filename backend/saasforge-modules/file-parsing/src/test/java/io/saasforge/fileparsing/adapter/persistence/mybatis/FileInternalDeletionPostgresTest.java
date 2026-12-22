package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.file.application.DeleteInternalFilesCommand;
import io.saasforge.file.application.DeleteExclusiveInternalArtifactsCommand;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalArtifactBindingPolicyRegistry;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.fileparsing.adapter.file.FileParsingInternalArtifactBindingPolicy;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real PostgreSQL transactions and observable object bytes; no inherited executable tests. */
class FileInternalDeletionPostgresTest extends FileParseDebugCaseLifecyclePostgresSupport {
    DeleteInternalFilesCommand command() {
        return new DeleteInternalFilesCommand(7L,"FILE_PARSE_REQUEST","100",Set.of(image.artifactRole().name(),raw.artifactRole().name()),"test");
    }
    InternalFileExecutionContext execution() { return new InternalFileExecutionContext(context(10,7).appContext(),"test:delete"); }
    @Test void outerRollbackPreservesEveryObjectAndMetadata() {
        var before = MapSnapshot.capture(objects);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            nativeFiles.deleteInternal(command(),execution());
            throw new IllegalStateException("outer rollback");
        })).hasMessage("outer rollback");
        before.assertUnchanged(objects);
        assertThat(jdbc.queryForObject("select count(*) from file_asset where status='AVAILABLE'",Integer.class)).isEqualTo(2);
        assertThat(fileRepository.findActiveBindingsByBizRef(7L,10L,"FILE_PARSE_REQUEST","100")).hasSize(2);
    }
    @Test void laterGuardRejectsWholeBatchWithoutDestroyingEarlierBytes() {
        var before=MapSnapshot.capture(objects);
        var service=new FileApplicationService(fileRepository,storage,ids::incrementAndGet,() -> "unused",Clock.fixed(NOW,ZoneOffset.UTC),new FileProperties(),
                List.of((asset,binding,action) -> { if(asset.fileCode().equals(raw.fileCode())) throw new IllegalStateException("later guard"); }));
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> service.deleteInternal(command(),execution()))).hasMessage("later guard");
        before.assertUnchanged(objects);
        assertThat(fileRepository.findActiveBindingsByBizRef(7L,10L,"FILE_PARSE_REQUEST","100")).hasSize(2);
    }
    @Test void committedIntentSurvivesStorageFailureAndNewCleanerRetriesWithoutResurrectingMetadata() {
        tx.executeWithoutResult(status -> nativeFiles.deleteInternal(command(),execution()));
        assertThat(objects).hasSize(2);
        var cleaner=cleaner();
        var candidates=cleaner.findCandidates(cleanupContext(10),null,100).candidates();
        assertThat(candidates).hasSize(2);
        assertThat(cleaner.findCandidates(cleanupContext(20),null,100).candidates()).isEmpty();
        org.mockito.Mockito.doThrow(new IllegalStateException("storage timeout")).when(storage).deleteObject(org.mockito.ArgumentMatchers.any());
        assertThatThrownBy(() -> cleaner.apply(cleanupContext(10),io.saasforge.retention.core.RetentionAction.DELETE,candidates.stream().map(c -> c.resourceId()).toList())).hasMessage("storage timeout");
        assertThat(objects).hasSize(2);
        assertThat(jdbc.queryForObject("select count(*) from file_asset where status='DELETED' and object_deleted_at is null",Integer.class)).isEqualTo(2);
        org.mockito.Mockito.doAnswer(call -> { objects.remove(call.getArgument(0)); return null; }).when(storage).deleteObject(org.mockito.ArgumentMatchers.any());
        var restarted=cleaner();
        restarted.apply(cleanupContext(10),io.saasforge.retention.core.RetentionAction.DELETE,candidates.stream().map(c -> c.resourceId()).toList());
        assertThat(objects).isEmpty();
        assertThat(restarted.findCandidates(cleanupContext(10),null,100).candidates()).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from file_asset a join async_job j on j.job_id=a.object_deletion_job_id where j.tenant_id=a.tenant_id and j.source_app_id=a.object_deletion_source_app_id and j.job_type='data_retention_cleanup'",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForList("select distinct unbound_by_type from file_binding",String.class)).containsExactly("SYSTEM");
        assertThat(jdbc.queryForObject("select count(*) from file_binding where unbound_by_id is not null or unbound_execution_reference is null",Integer.class)).isZero();
        restarted.apply(cleanupContext(10),io.saasforge.retention.core.RetentionAction.DELETE,candidates.stream().map(c -> c.resourceId()).toList());
        assertThat(fileRepository.findActiveBindingsByBizRef(7L,10L,"FILE_PARSE_REQUEST","100")).isEmpty();
    }
    @Test void physicalSuccessThenMarkerRollbackRemainsDiscoverableAndIdempotent() {
        tx.executeWithoutResult(status -> nativeFiles.deleteInternal(command(),execution()));
        var ids=cleaner().findCandidates(cleanupContext(10),null,100).candidates().stream().map(c -> c.resourceId()).toList();
        jdbc.execute("alter table file_asset add constraint test_marker_failure check(object_deleted_at is null)");
        try {
            assertThatThrownBy(() -> cleaner().apply(cleanupContext(10),io.saasforge.retention.core.RetentionAction.DELETE,ids)).isInstanceOf(RuntimeException.class);
            assertThat(objects).hasSize(1);
            assertThat(cleaner().findCandidates(cleanupContext(10),null,100).candidates()).hasSize(2);
        } finally { jdbc.execute("alter table file_asset drop constraint test_marker_failure"); }
        cleaner().apply(cleanupContext(10),io.saasforge.retention.core.RetentionAction.DELETE,ids);
        assertThat(objects).isEmpty();
    }

    @Test void metadataWriteFailureNeverDeletesObjects() {
        var before=MapSnapshot.capture(objects);
        jdbc.execute("alter table file_asset add constraint test_delete_failure check(status<>'DELETED')");
        try {
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> nativeFiles.deleteInternal(command(),execution()))).isInstanceOf(RuntimeException.class);
            before.assertUnchanged(objects);
            assertThat(fileRepository.findActiveBindingsByBizRef(7L,10L,"FILE_PARSE_REQUEST","100")).hasSize(2);
            assertThat(cleaner().findCandidates(cleanupContext(10),null,100).candidates()).isEmpty();
        } finally { jdbc.execute("alter table file_asset drop constraint test_delete_failure"); }
    }
    @Test void sharedOtherAppBindingPreventsTombstoneUntilLastAuthorizedUnbind() {
        var asset=fileRepository.findAssetByCode(7L,image.fileCode()).orElseThrow();
        fileRepository.saveBinding(new io.saasforge.file.domain.FileBinding(ids.incrementAndGet(),7L,20L,asset.fileId(),"FILE_PARSE_REQUEST","other","INPUT",
                io.saasforge.file.domain.FileVisibility.INTERNAL,0,io.saasforge.file.domain.FileActorType.SYS_USER,8L,NOW,null,null,null,null,null));
        tx.executeWithoutResult(status -> nativeFiles.deleteInternal(command(),execution()));
        assertThat(fileRepository.findAssetByCode(7L,image.fileCode()).orElseThrow().isAvailable()).isTrue();
        assertThat(cleaner().findCandidates(cleanupContext(10),null,100).candidates()).hasSize(1);
        assertThat(cleaner().findCandidates(cleanupContext(20),null,100).candidates()).isEmpty();
        tx.executeWithoutResult(status -> nativeFiles.deleteInternal(new DeleteInternalFilesCommand(7L,"FILE_PARSE_REQUEST","other",Set.of("INPUT"),"test"),
                new InternalFileExecutionContext(context(20,7).appContext(),"test:other-app-delete")));
        assertThat(cleaner().findCandidates(cleanupContext(20),null,100).candidates()).hasSize(1);
        org.mockito.Mockito.doAnswer(call -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            objects.remove(call.getArgument(0)); return null;
        }).when(storage).deleteObject(org.mockito.ArgumentMatchers.any());
        cleaner().apply(cleanupContext(20),io.saasforge.retention.core.RetentionAction.DELETE,List.of(asset.fileId()));
        assertThat(objects).doesNotContainKey(image.fileCode());
        assertThat(fileRepository.findAssetByCode(7L,image.fileCode())).isEmpty();
    }

    @Test void storageTimeoutAfterObjectRemovalRemainsPendingAndRetriesSameKeys() {
        tx.executeWithoutResult(status -> nativeFiles.deleteInternal(command(),execution()));
        var ids=cleaner().findCandidates(cleanupContext(10),null,100).candidates().stream().map(c -> c.resourceId()).toList();
        org.mockito.Mockito.doAnswer(call -> { objects.remove(call.getArgument(0)); throw new IllegalStateException("response timeout after delete"); }).when(storage).deleteObject(org.mockito.ArgumentMatchers.any());
        assertThatThrownBy(() -> cleaner().apply(cleanupContext(10),io.saasforge.retention.core.RetentionAction.DELETE,ids)).hasMessage("response timeout after delete");
        assertThat(objects).hasSize(1);
        assertThat(cleaner().findCandidates(cleanupContext(10),null,100).candidates()).hasSize(2);
        org.mockito.Mockito.doAnswer(call -> { objects.remove(call.getArgument(0)); return null; }).when(storage).deleteObject(org.mockito.ArgumentMatchers.any());
        cleaner().apply(cleanupContext(10),io.saasforge.retention.core.RetentionAction.DELETE,ids);
        assertThat(objects).isEmpty();
        assertThat(cleaner().findCandidates(cleanupContext(10),null,100).candidates()).isEmpty();
    }

    @Test void incompleteUploadCleanupOuterRollbackPreservesBytesThenCommitsDurableIntent() {
        var asset=fileRepository.findAssetByCode(7L,image.fileCode()).orElseThrow();
        jdbc.update("update file_asset set status='BLOCKED',upload_maximum_bytes=1024,upload_expires_at=? where id=?",java.sql.Timestamp.from(NOW),asset.fileId());
        var incomplete=new io.saasforge.file.adapter.retention.InternalFileUploadRetentionContributor(
                org.mockito.Mockito.mock(io.saasforge.file.port.InternalFileUploadCleanupRepository.class),fileRepository,List.of());
        var before=MapSnapshot.capture(objects);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            incomplete.apply(cleanupContext(10),io.saasforge.retention.core.RetentionAction.DELETE,List.of(asset.fileId()));
            throw new IllegalStateException("outer incomplete rollback");
        })).hasMessage("outer incomplete rollback");
        before.assertUnchanged(objects);
        assertThat(jdbc.queryForObject("select status from file_asset where id=?",String.class,asset.fileId())).isEqualTo("BLOCKED");
        tx.executeWithoutResult(status -> incomplete.apply(cleanupContext(10),io.saasforge.retention.core.RetentionAction.DELETE,List.of(asset.fileId())));
        before.assertUnchanged(objects);
        assertThat(cleaner().findCandidates(cleanupContext(10),null,100).candidates()).extracting(io.saasforge.retention.core.RetentionCandidate::resourceId).containsExactly(asset.fileId());
        cleaner().apply(cleanupContext(10),io.saasforge.retention.core.RetentionAction.DELETE,List.of(asset.fileId()));
        assertThat(objects).doesNotContainKey(image.fileCode());
    }

    @Test void databaseRejectsIncompletePhysicalCleanupReceipt() {
        tx.executeWithoutResult(status -> nativeFiles.deleteInternal(command(),execution()));
        var id=cleaner().findCandidates(cleanupContext(10),null,100).candidates().getFirst().resourceId();
        assertThatThrownBy(() -> jdbc.update("update file_asset set object_deleted_at=? where id=?",java.sql.Timestamp.from(NOW),id))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update file_asset set object_deletion_job_id=901 where id=?",id))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(cleaner().findCandidates(cleanupContext(10),null,100).candidates()).hasSize(2);
    }

    @Test
    void exclusiveArtifactOuterRollbackPreservesBytesBindingsAndNoCleanupIntent() {
        var before = MapSnapshot.capture(objects);
        var artifacts = exclusiveArtifacts(List.of());

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            artifacts.deleteExclusive(exclusiveCommand(10));
            throw new IllegalStateException("exclusive outer rollback");
        })).hasMessage("exclusive outer rollback");

        before.assertUnchanged(objects);
        assertThat(jdbc.queryForObject("select count(*) from file_asset where status='AVAILABLE'", Integer.class)).isEqualTo(2);
        assertThat(fileRepository.findActiveBindingsByBizRef(7L, 10L, "FILE_PARSE_REQUEST", "100")).hasSize(2);
        assertThat(cleaner().findCandidates(cleanupContext(10), null, 100).candidates()).isEmpty();
    }

    @Test
    void exclusiveArtifactLaterGuardRollsBackEarlierTombstoneWithoutDeletingBytes() {
        jdbc.update("update file_binding set biz_role='EVIDENCE',sort_order=0 where file_id=(select id from file_asset where file_code='image')");
        jdbc.update("update file_binding set sort_order=1 where file_id=(select id from file_asset where file_code='raw')");
        var before = MapSnapshot.capture(objects);
        var artifacts = exclusiveArtifacts(List.of((asset, binding, action) -> {
            if (asset.fileCode().equals(raw.fileCode())) throw new IllegalStateException("exclusive later guard");
        }));

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> artifacts.deleteExclusive(exclusiveCommand(10))))
                .hasMessage("exclusive later guard");

        before.assertUnchanged(objects);
        assertThat(fileRepository.findActiveBindingsByBizRef(7L, 10L, "FILE_PARSE_REQUEST", "100")).hasSize(2);
        assertThat(cleaner().findCandidates(cleanupContext(10), null, 100).candidates()).isEmpty();
    }

    @Test
    void exclusiveArtifactCommittedIntentSurvivesStorageFailureAndRestart() {
        var rawId = fileRepository.findAssetByCode(7L, raw.fileCode()).orElseThrow().fileId();
        org.mockito.Mockito.doThrow(new IllegalStateException("exclusive storage timeout"))
                .when(storage).deleteObject(org.mockito.ArgumentMatchers.any());

        tx.executeWithoutResult(status -> exclusiveArtifacts(List.of()).deleteExclusive(exclusiveCommand(10)));

        assertThat(objects).containsKeys("image", "raw");
        assertThat(jdbc.queryForObject("select status from file_asset where id=?", String.class, rawId)).isEqualTo("DELETED");
        assertThat(jdbc.queryForObject("select object_deletion_source_app_id from file_asset where id=?", Long.class, rawId)).isEqualTo(10L);
        assertThat(fileRepository.findActiveBindingsByBizRef(7L, 10L, "FILE_PARSE_REQUEST", "100"))
                .extracting(io.saasforge.file.domain.FileBinding::bizRole).containsExactly("INPUT");
        assertThat(cleaner().findCandidates(cleanupContext(10), null, 100).candidates())
                .extracting(io.saasforge.retention.core.RetentionCandidate::resourceId).containsExactly(rawId);
        assertThat(cleaner().findCandidates(cleanupContext(20), null, 100).candidates()).isEmpty();
        assertThatThrownBy(() -> cleaner().apply(cleanupContext(10), io.saasforge.retention.core.RetentionAction.DELETE, List.of(rawId)))
                .hasMessage("exclusive storage timeout");
        assertThat(objects).containsKey("raw");

        org.mockito.Mockito.doAnswer(call -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            objects.remove(call.getArgument(0));
            return null;
        }).when(storage).deleteObject(org.mockito.ArgumentMatchers.any());
        var restarted = cleaner();
        var cleanup = cleanupContext(10);
        restarted.apply(cleanup, io.saasforge.retention.core.RetentionAction.DELETE, List.of(rawId));
        restarted.apply(cleanup, io.saasforge.retention.core.RetentionAction.DELETE, List.of(rawId));
        tx.executeWithoutResult(status -> exclusiveArtifacts(List.of()).deleteExclusive(exclusiveCommand(10)));

        assertThat(objects).containsOnlyKeys("image");
        assertThat(restarted.findCandidates(cleanupContext(10), null, 100).candidates()).isEmpty();
        assertThat(jdbc.queryForObject("select object_deletion_job_id from file_asset where id=?", Long.class, rawId)).isEqualTo(cleanup.currentJobId());
        assertThat(jdbc.queryForObject("select unbound_by_type from file_binding where file_id=?", String.class, rawId)).isEqualTo("SYSTEM");
        assertThat(jdbc.queryForObject("select unbound_by_id from file_binding where file_id=?", Long.class, rawId)).isNull();
        assertThat(jdbc.queryForObject("select unbound_execution_reference from file_binding where file_id=?", String.class, rawId))
                .isEqualTo("file-parse-retention:100");
    }

    @Test
    void exclusiveArtifactSharedOtherAppOrUnselectedBindingRejectsWithoutMutation() {
        var rawId = fileRepository.findAssetByCode(7L, raw.fileCode()).orElseThrow().fileId();
        var before = MapSnapshot.capture(objects);
        long sharedBindingId = ids.incrementAndGet();
        fileRepository.saveBinding(new io.saasforge.file.domain.FileBinding(sharedBindingId, 7L, 20L, rawId,
                "FILE_PARSE_REQUEST", "100", "OCR_RAW", io.saasforge.file.domain.FileVisibility.INTERNAL,
                0, io.saasforge.file.domain.FileActorType.SYS_USER, 8L, NOW, null, null, null, null, null));

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> exclusiveArtifacts(List.of()).deleteExclusive(exclusiveCommand(10))))
                .isInstanceOf(FileAccessDeniedException.class);
        jdbc.update("update file_binding set source_app_id=10,biz_role='INPUT' where id=?", sharedBindingId);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> exclusiveArtifacts(List.of()).deleteExclusive(exclusiveCommand(10))))
                .isInstanceOf(FileAccessDeniedException.class);

        before.assertUnchanged(objects);
        assertThat(jdbc.queryForObject("select status from file_asset where id=?", String.class, rawId)).isEqualTo("AVAILABLE");
        assertThat(cleaner().findCandidates(cleanupContext(10), null, 100).candidates()).isEmpty();
        assertThat(cleaner().findCandidates(cleanupContext(20), null, 100).candidates()).isEmpty();
    }

    @Test
    void exclusiveArtifactDelegationUsesActualAppAndPhysicalCleanupRespectsHold() {
        var rawId = fileRepository.findAssetByCode(7L, raw.fileCode()).orElseThrow().fileId();
        jdbc.update("update file_binding set source_app_id=20 where file_id=?", rawId);
        tx.executeWithoutResult(status -> exclusiveArtifacts(List.of()).deleteExclusive(exclusiveCommand(10)));
        assertThat(fileRepository.findAssetByCode(7L, raw.fileCode()).orElseThrow().isAvailable()).isTrue();
        tx.executeWithoutResult(status -> exclusiveArtifacts(List.of()).deleteExclusive(exclusiveCommand(20)));
        assertThat(cleaner().findCandidates(cleanupContext(10), null, 100).candidates()).isEmpty();
        assertThat(cleaner().findCandidates(cleanupContext(20), null, 100).candidates())
                .extracting(io.saasforge.retention.core.RetentionCandidate::resourceId).containsExactly(rawId);

        long holdId = ids.incrementAndGet();
        jdbc.update("insert into data_retention_hold(id,app_id,tenant_id,target_code,resource_id,reason,status,created_by,created_at,version_no) values(?,20,7,'file-internal-upload',?,'exclusive cleanup hold','ACTIVE',9,?,0)",
                holdId, rawId, java.sql.Timestamp.from(NOW));
        try {
            cleaner().apply(cleanupContext(20), io.saasforge.retention.core.RetentionAction.DELETE, List.of(rawId));
            assertThat(objects).containsKeys("image", "raw");
            assertThat(cleaner().findCandidates(cleanupContext(20), null, 100).candidates()).hasSize(1);
        } finally {
            jdbc.update("delete from data_retention_hold where id=?", holdId);
        }
        cleaner().apply(cleanupContext(20), io.saasforge.retention.core.RetentionAction.DELETE, List.of(rawId));
        assertThat(objects).containsOnlyKeys("image");
    }

    private DeleteExclusiveInternalArtifactsCommand exclusiveCommand(long sourceAppId) {
        return new DeleteExclusiveInternalArtifactsCommand(7L, "FILE_PARSE_REQUEST", "100", Set.of("OCR_RAW", "EVIDENCE"),
                sourceAppId, "file-parse-retention:100");
    }

    private InternalArtifactApplicationService exclusiveArtifacts(List<FileMutationGuard> guards) {
        return new InternalArtifactApplicationService(fileRepository, storage, ids::incrementAndGet, () -> "unused",
                Clock.fixed(NOW, ZoneOffset.UTC), new FileProperties(),
                new InternalArtifactBindingPolicyRegistry(Set.of(new FileParsingInternalArtifactBindingPolicy())),
                appId -> context(appId, 7).appContext(), guards);
    }

    private record MapSnapshot(java.util.Map<String,byte[]> values) {
        static MapSnapshot capture(java.util.Map<String,byte[]> objects) { return new MapSnapshot(new java.util.HashMap<>(objects)); }
        void assertUnchanged(java.util.Map<String,byte[]> objects) {
            assertThat(objects.keySet()).isEqualTo(values.keySet());
            values.forEach((key,bytes) -> assertThat(objects.get(key)).containsExactly(bytes));
        }
    }
}
