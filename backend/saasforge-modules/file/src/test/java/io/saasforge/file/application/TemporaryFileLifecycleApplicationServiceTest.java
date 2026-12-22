package io.saasforge.file.application;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.ObjectStoragePort;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TemporaryFileLifecycleApplicationServiceTest {

    private static final Long TENANT_ID = 101L;
    private static final Instant BOUND_AT = Instant.parse("2026-08-10T08:00:00Z");
    private static final Instant NOW = Instant.parse("2026-08-11T08:00:00Z");

    @Test
    void soleExpiredActiveBindingIsUnboundAndItsObjectIsDeleted() {
        FileBinding binding = binding(201L, 301L, "PREVIEW", "PREVIEW", BOUND_AT, null);
        FileAsset asset = asset(301L, FileAssetStatus.AVAILABLE);
        FileRepository repository = mock(FileRepository.class);
        ObjectStoragePort storage = mock(ObjectStoragePort.class);
        when(repository.findBindingsByIds(TENANT_ID,1L,java.util.Set.of(binding.bindingId()))).thenReturn(List.of(binding));
        when(repository.findBindingByIdForUpdate(TENANT_ID, 1L, binding.bindingId()))
                .thenReturn(java.util.Optional.of(binding));
        when(repository.findAssetByIdForUpdate(TENANT_ID, binding.fileId()))
                .thenReturn(java.util.Optional.of(asset));
        when(repository.findAllActiveBindingsByFileIdForInternalExecution(TENANT_ID, binding.fileId()))
                .thenReturn(List.of(binding));
        TemporaryFileLifecycleApplicationService service = new TemporaryFileLifecycleApplicationService(
                repository,
                storage,
                new TestTransactionManager()
        , java.util.List.of());

        int expired = service.expireActiveBindings(TENANT_ID, 1L, "PREVIEW", "PREVIEW", BOUND_AT, List.of(binding.bindingId()), "async-job:9001", NOW);

        assertThat(expired).isEqualTo(1);
        ArgumentCaptor<FileBinding> bindingCaptor = ArgumentCaptor.forClass(FileBinding.class);
        verify(repository).saveBinding(bindingCaptor.capture());
        assertThat(bindingCaptor.getValue().unboundAt()).isEqualTo(NOW);
        verify(storage).deleteObject(asset.objectKey());
        ArgumentCaptor<FileAsset> assetCaptor = ArgumentCaptor.forClass(FileAsset.class);
        verify(repository).saveAsset(assetCaptor.capture());
        assertThat(assetCaptor.getValue().status()).isEqualTo(FileAssetStatus.DELETED);
    }

    @Test
    void candidateRequiresBindingIdAndBoundAt() {
        assertThatThrownBy(() -> new TemporaryFileBindingCandidate(null, BOUND_AT))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("bindingId");
        assertThatThrownBy(() -> new TemporaryFileBindingCandidate(201L, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("boundAt");
    }

    @Test
    void sharedAssetRetainsAuthorizationOwnedByAnotherApp() {
        FileBinding target = binding(201L, 301L, "PREVIEW", "PREVIEW", BOUND_AT, null);
        FileBinding formalBinding = new FileBinding(202L, TENANT_ID, 2L, 301L, "CONTRACT_INSTANCE", "contract-1", "FORMAL",
                FileVisibility.INTERNAL, 0, FileActorType.SYSTEM, null, BOUND_AT, null, "async-job:9002", null, null, null);
        FileAsset asset = asset(301L, FileAssetStatus.AVAILABLE);
        RecordingFileRepository repository = new RecordingFileRepository(target, formalBinding, asset);
        ObjectStoragePort storage = mock(ObjectStoragePort.class);
        RecordingTransactionManager transactions = new RecordingTransactionManager();
        TemporaryFileLifecycleApplicationService service = service(repository, storage, transactions);

        int expired = service.expireActiveBindings(TENANT_ID, 1L, "PREVIEW", "PREVIEW", BOUND_AT, List.of(target.bindingId(), formalBinding.bindingId()), "async-job:9001", NOW);

        assertThat(expired).isEqualTo(1);
        assertThat(repository.binding(target.bindingId()).unboundAt()).isEqualTo(NOW);
        assertThat(repository.binding(target.bindingId()).unboundByType()).isEqualTo(FileActorType.SYSTEM);
        assertThat(repository.binding(target.bindingId()).unboundById()).isNull();
        assertThat(repository.binding(target.bindingId()).unboundExecutionReference()).isEqualTo("async-job:9001");
        assertThat(repository.binding(formalBinding.bindingId()).unboundAt()).isNull();
        assertThat(repository.asset(asset.fileId()).status()).isEqualTo(FileAssetStatus.AVAILABLE);
        assertThat(repository.activeReloadCount(asset.fileId())).isEqualTo(1);
        verify(storage, never()).deleteObject(asset.objectKey());
        assertThat(transactions.commits()).isEqualTo(2);
    }

    @Test
    void activeReloadMissingTheTargetFailsSafeWithoutDeletingTheObject() {
        FileBinding binding = binding(201L, 301L, "PREVIEW", "PREVIEW", BOUND_AT, null);
        FileAsset asset = asset(301L, FileAssetStatus.AVAILABLE);
        FileRepository repository = mock(FileRepository.class);
        ObjectStoragePort storage = mock(ObjectStoragePort.class);
        when(repository.findBindingsByIds(TENANT_ID,1L,java.util.Set.of(binding.bindingId()))).thenReturn(List.of(binding));
        when(repository.findBindingByIdForUpdate(TENANT_ID, 1L, binding.bindingId()))
                .thenReturn(Optional.of(binding));
        when(repository.findAssetByIdForUpdate(TENANT_ID, binding.fileId()))
                .thenReturn(Optional.of(asset));
        when(repository.findAllActiveBindingsByFileIdForInternalExecution(TENANT_ID, binding.fileId()))
                .thenReturn(List.of());
        TemporaryFileLifecycleApplicationService service = new TemporaryFileLifecycleApplicationService(
                repository,
                storage,
                new TestTransactionManager()
        , java.util.List.of());

        int expired = service.expireActiveBindings(TENANT_ID, 1L, "PREVIEW", "PREVIEW", BOUND_AT, List.of(binding.bindingId()), "async-job:9001", NOW);

        assertThat(expired).isEqualTo(1);
        verify(repository).saveBinding(org.mockito.ArgumentMatchers.argThat(
                saved -> NOW.equals(saved.unboundAt())
        ));
        verify(storage, never()).deleteObject(asset.objectKey());
        verify(repository, never()).saveAsset(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void twoExpiredTargetsSharingAnAssetReloadStateBeforeTheLastOneDeletes() {
        FileBinding first = binding(201L, 301L, "PREVIEW", "PREVIEW", BOUND_AT.minusSeconds(1), null);
        FileBinding second = binding(202L, 301L, "PREVIEW", "PREVIEW", BOUND_AT, null);
        FileAsset asset = asset(301L, FileAssetStatus.AVAILABLE);
        RecordingFileRepository repository = new RecordingFileRepository(first, second, asset);
        ObjectStoragePort storage = mock(ObjectStoragePort.class);
        RecordingTransactionManager transactions = new RecordingTransactionManager();
        TemporaryFileLifecycleApplicationService service = service(repository, storage, transactions);

        int expired = service.expireActiveBindings(TENANT_ID, 1L, "PREVIEW", "PREVIEW", BOUND_AT, List.of(first.bindingId(), second.bindingId()), "async-job:9001", NOW);

        assertThat(expired).isEqualTo(2);
        assertThat(repository.binding(first.bindingId()).unboundAt()).isEqualTo(NOW);
        assertThat(repository.binding(second.bindingId()).unboundAt()).isEqualTo(NOW);
        assertThat(repository.activeReloadCount(asset.fileId())).isEqualTo(2);
        assertThat(repository.asset(asset.fileId()).status()).isEqualTo(FileAssetStatus.DELETED);
        verify(storage, times(1)).deleteObject(asset.objectKey());
        assertThat(transactions.commits()).isEqualTo(2);
    }

    @Test
    void eachDistinctTargetUsesRequiresNewSoEarlierCleanupSurvivesALaterStorageFailure() {
        FileBinding first = binding(201L, 301L, "PREVIEW", "PREVIEW", BOUND_AT, null);
        FileBinding second = binding(202L, 302L, "PREVIEW", "PREVIEW", BOUND_AT, null);
        FileAsset firstAsset = asset(301L, FileAssetStatus.AVAILABLE);
        FileAsset secondAsset = asset(302L, FileAssetStatus.AVAILABLE);
        RecordingFileRepository repository = new RecordingFileRepository(
                first,
                second,
                firstAsset,
                secondAsset
        );
        ObjectStoragePort storage = mock(ObjectStoragePort.class);
        IllegalStateException failure = new IllegalStateException("second object cannot be deleted");
        doThrow(failure).when(storage).deleteObject(secondAsset.objectKey());
        RecordingTransactionManager transactions = new RecordingTransactionManager(repository);
        TemporaryFileLifecycleApplicationService service = service(repository, storage, transactions);

        assertThatThrownBy(() -> service.expireActiveBindings(TENANT_ID, 1L, "PREVIEW", "PREVIEW", BOUND_AT, List.of(first.bindingId(), second.bindingId()), "async-job:9001", NOW)).isSameAs(failure);

        assertThat(transactions.propagationBehaviors()).containsExactly(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW,
                TransactionDefinition.PROPAGATION_REQUIRES_NEW
        );
        assertThat(transactions.commits()).isEqualTo(1);
        assertThat(transactions.rollbacks()).isEqualTo(1);
        assertThat(repository.binding(first.bindingId()).unboundAt()).isEqualTo(NOW);
        assertThat(repository.asset(firstAsset.fileId()).status()).isEqualTo(FileAssetStatus.DELETED);
        assertThat(repository.binding(second.bindingId()).unboundAt()).isNull();
        assertThat(repository.asset(secondAsset.fileId()).status()).isEqualTo(FileAssetStatus.AVAILABLE);
        verify(storage).deleteObject(firstAsset.objectKey());
        verify(storage).deleteObject(secondAsset.objectKey());
    }

    @Test
    void applyTimeRechecksSkipMissingNewerInactiveAndWrongScopeTargets() {
        FileBinding valid = binding(201L, 301L, "PREVIEW", "PREVIEW", BOUND_AT, null);
        FileBinding retained = binding(210L, 301L, "OTHER", "OTHER", BOUND_AT, null);
        FileBinding newer = binding(202L, 302L, "PREVIEW", "PREVIEW", BOUND_AT.plusNanos(1), null);
        FileBinding wrongType = binding(203L, 303L, "FORMAL", "PREVIEW", BOUND_AT, null);
        FileBinding wrongRole = binding(204L, 304L, "PREVIEW", "FORMAL", BOUND_AT, null);
        FileBinding inactive = binding(205L, 305L, "PREVIEW", "PREVIEW", BOUND_AT, NOW.minusSeconds(1));
        FileBinding wrongTenant = bindingForTenant(
                206L,
                999L,
                306L,
                "PREVIEW",
                "PREVIEW",
                BOUND_AT,
                null
        );
        RecordingFileRepository repository = new RecordingFileRepository(
                valid,
                retained,
                newer,
                wrongType,
                wrongRole,
                inactive,
                wrongTenant,
                asset(301L, FileAssetStatus.AVAILABLE)
        );
        ObjectStoragePort storage = mock(ObjectStoragePort.class);
        TemporaryFileLifecycleApplicationService service = service(
                repository,
                storage,
                new RecordingTransactionManager()
        );

        int expired = service.expireActiveBindings(TENANT_ID, 1L, "PREVIEW", "PREVIEW", BOUND_AT, List.of(201L, 201L, 202L, 203L, 204L, 205L, 206L, 999L), "async-job:9001", NOW);

        assertThat(expired).isEqualTo(1);
        assertThat(repository.savedBindingIds()).containsExactly(201L);
        assertThat(repository.bindingLockIds()).contains(201L);
        assertThat(repository.binding(valid.bindingId()).unboundAt()).isEqualTo(NOW);
        assertThat(repository.binding(retained.bindingId()).unboundAt()).isNull();
        verify(storage, never()).deleteObject("preview/301.pdf");
    }

    @Test
    void missingOrAlreadyDeletedAssetsDoNotPreserveExpiredBindings() {
        FileBinding missingAsset = binding(201L, 301L, "PREVIEW", "PREVIEW", BOUND_AT, null);
        FileBinding deletedAsset = binding(202L, 302L, "PREVIEW", "PREVIEW", BOUND_AT, null);
        FileAsset deleted = asset(302L, FileAssetStatus.DELETED);
        RecordingFileRepository repository = new RecordingFileRepository(missingAsset, deletedAsset, deleted);
        ObjectStoragePort storage = mock(ObjectStoragePort.class);
        TemporaryFileLifecycleApplicationService service = service(
                repository,
                storage,
                new RecordingTransactionManager()
        );

        int expired = service.expireActiveBindings(TENANT_ID, 1L, "PREVIEW", "PREVIEW", BOUND_AT, List.of(missingAsset.bindingId(), deletedAsset.bindingId()), "async-job:9001", NOW);

        assertThat(expired).isEqualTo(2);
        assertThat(repository.binding(missingAsset.bindingId()).unboundAt()).isEqualTo(NOW);
        assertThat(repository.binding(deletedAsset.bindingId()).unboundAt()).isEqualTo(NOW);
        assertThat(repository.savedAssetIds()).isEmpty();
        verify(storage, never()).deleteObject(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void storageFailurePropagatesAndPreventsAssetDeletionState() {
        FileBinding binding = binding(201L, 301L, "PREVIEW", "PREVIEW", BOUND_AT, null);
        FileAsset asset = asset(301L, FileAssetStatus.AVAILABLE);
        RecordingFileRepository repository = new RecordingFileRepository(binding, asset);
        ObjectStoragePort storage = mock(ObjectStoragePort.class);
        IllegalStateException failure = new IllegalStateException("storage unavailable");
        doThrow(failure).when(storage).deleteObject(asset.objectKey());
        RecordingTransactionManager transactions = new RecordingTransactionManager();
        TemporaryFileLifecycleApplicationService service = service(repository, storage, transactions);

        assertThatThrownBy(() -> service.expireActiveBindings(TENANT_ID, 1L, "PREVIEW", "PREVIEW", BOUND_AT, List.of(binding.bindingId()), "async-job:9001", NOW)).isSameAs(failure);

        assertThat(repository.asset(asset.fileId()).status()).isEqualTo(FileAssetStatus.AVAILABLE);
        assertThat(repository.savedAssetIds()).isEmpty();
        assertThat(transactions.commits()).isZero();
        assertThat(transactions.rollbacks()).isEqualTo(1);
    }

    private static TemporaryFileLifecycleApplicationService service(
            FileRepository repository,
            ObjectStoragePort storage,
            RecordingTransactionManager transactions
    ) {
        return new TemporaryFileLifecycleApplicationService(
                repository,
                storage,
                transactions
        , java.util.List.of());
    }

    private static FileBinding binding(
            Long bindingId,
            Long fileId,
            String bizType,
            String bizRole,
            Instant boundAt,
            Instant unboundAt
    ) {
        return bindingForTenant(bindingId, TENANT_ID, fileId, bizType, bizRole, boundAt, unboundAt);
    }

    private static FileBinding bindingForTenant(
            Long bindingId,
            Long tenantId,
            Long fileId,
            String bizType,
            String bizRole,
            Instant boundAt,
            Instant unboundAt
    ) {
        return new FileBinding(bindingId, tenantId, 1L, fileId, bizType, "preview-001", bizRole, FileVisibility.INTERNAL, 0, FileActorType.SYSTEM, null, boundAt, unboundAt, "test:binding:" + bindingId, unboundAt == null ? null : FileActorType.SYSTEM, null, unboundAt == null ? null : "test:unbind:" + bindingId);
    }

    private static FileAsset asset(Long fileId, FileAssetStatus status) {
        FileAsset available = FileAsset.availableDirect(
                fileId,
                TENANT_ID,
                "FILE-" + fileId,
                "preview.pdf",
                "application/pdf",
                "pdf",
                128L,
                "a".repeat(64),
                "memory",
                "bucket",
                "preview/" + fileId + ".pdf",
                "preview:" + fileId,
                FileSensitivityLevel.INTERNAL,
                FileActorType.SYSTEM,
                null,
                BOUND_AT
        );
        return status == FileAssetStatus.DELETED ? available.delete(NOW.minusSeconds(1)) : available;
    }

    private static final class TestTransactionManager extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }

    private static final class RecordingTransactionManager extends AbstractPlatformTransactionManager {

        private final RecordingFileRepository repository;
        private final List<Integer> propagationBehaviors = new ArrayList<>();
        private int commits;
        private int rollbacks;

        private RecordingTransactionManager() {
            this(null);
        }

        private RecordingTransactionManager(RecordingFileRepository repository) {
            this.repository = repository;
        }

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            propagationBehaviors.add(definition.getPropagationBehavior());
            if (repository != null) {
                repository.beginTransaction();
            }
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            if (repository != null) {
                repository.commitTransaction();
            }
            commits++;
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            if (repository != null) {
                repository.rollbackTransaction();
            }
            rollbacks++;
        }

        int commits() {
            return commits;
        }

        int rollbacks() {
            return rollbacks;
        }

        List<Integer> propagationBehaviors() {
            return List.copyOf(propagationBehaviors);
        }
    }

    private static final class RecordingFileRepository implements FileRepository {
        @Override public void lockActiveRole(Long tenant, Long app, String type, String id, String role) {
            throw new AssertionError("Reserved role completion is outside this fixture's exercised contract");
        }
        @Override public java.util.List<FileBinding> findOwnedMetadataBindingsByFileId(Long app, Long fileId, String type, String id, String role) {
            throw new AssertionError("Owned metadata identity discovery is outside this fixture's exercised contract");
        }

        @Override public java.util.List<FileBinding> findOwnedMetadataBindings(Long app, String code, String type, String id, String role) {
            throw new AssertionError("Owned metadata source discovery is outside this fixture's exercised contract");
        }


        private final Map<Long, FileBinding> bindings = new LinkedHashMap<>();
        private final Map<Long, FileAsset> assets = new LinkedHashMap<>();
        private final List<Long> savedBindingIds = new ArrayList<>();
        private final List<Long> savedAssetIds = new ArrayList<>();
        private final List<Long> bindingLockIds = new ArrayList<>();
        private final Map<Long, Integer> activeReloadCounts = new LinkedHashMap<>();
        private Map<Long, FileBinding> bindingSnapshot;
        private Map<Long, FileAsset> assetSnapshot;
        private int savedBindingIdsSnapshotSize;
        private int savedAssetIdsSnapshotSize;

        RecordingFileRepository(Object... records) {
            for (Object record : records) {
                if (record instanceof FileBinding binding) {
                    bindings.put(binding.bindingId(), binding);
                } else if (record instanceof FileAsset asset) {
                    assets.put(asset.fileId(), asset);
                } else {
                    throw new IllegalArgumentException("unsupported test record: " + record);
                }
            }
        }

        @Override
        public void saveAssetForObjectDeletion(FileAsset asset, Long sourceAppId) {
            saveAsset(asset);
        }

        @Override
        public void saveAsset(FileAsset asset) {
            assets.put(asset.fileId(), asset);
            savedAssetIds.add(asset.fileId());
        }

        @Override
        public void saveBinding(FileBinding binding) {
            bindings.put(binding.bindingId(), binding);
            savedBindingIds.add(binding.bindingId());
        }

        @Override
        public Optional<FileAsset> findAssetByCode(Long tenantId, String fileCode) {
            return assets.values().stream()
                    .filter(asset -> asset.tenantId().equals(tenantId) && asset.fileCode().equals(fileCode))
                    .findFirst();
        }

        @Override
        public Optional<FileAsset> findAssetById(Long tenantId, Long fileId) {
            return Optional.ofNullable(assets.get(fileId)).filter(asset -> asset.tenantId().equals(tenantId));
        }

        @Override
        public Optional<FileAsset> findAssetByIdempotencyKey(
                Long tenantId,
                FileActorType createdByType,
                Long createdById,
                String idempotencyKey
        ) {
            return Optional.empty();
        }

        @Override
        public List<FileBinding> findBindingsByFileId(Long tenantId, Long sourceAppId, Long fileId) {
            return bindings.values().stream()
                    .filter(binding -> binding.tenantId().equals(tenantId))
                    .filter(binding -> binding.sourceAppId().equals(sourceAppId))
                    .filter(binding -> binding.fileId().equals(fileId))
                    .filter(binding -> binding.unboundAt() == null)
                    .toList();
        }

        @Override
        public List<FileBinding> findActiveBindingsByBizRef(Long tenantId, Long sourceAppId, String bizType, String bizId) {
            return List.of();
        }

        @Override
        public List<FileAsset> findAssetsByBizRef(Long tenantId, Long sourceAppId, String bizType, String bizId) {
            return List.of();
        }

        @Override
        public Optional<FileBinding> findBindingByIdForUpdate(Long tenantId, Long sourceAppId, Long bindingId) {
            bindingLockIds.add(bindingId);
            return Optional.ofNullable(bindings.get(bindingId))
                    .filter(binding -> binding.tenantId().equals(tenantId))
                    .filter(binding -> binding.sourceAppId().equals(sourceAppId));
        }

        @Override
        public Optional<FileAsset> findAssetByIdForUpdate(Long tenantId, Long fileId) {
            return Optional.ofNullable(assets.get(fileId))
                    .filter(asset -> asset.tenantId().equals(tenantId));
        }

        @Override
        public List<FileBinding> findActiveBindingsByFileId(Long tenantId, Long sourceAppId, Long fileId) {
            return findBindingsByFileId(tenantId, sourceAppId, fileId);
        }

        FileBinding binding(Long bindingId) {
            return bindings.get(bindingId);
        }

        FileAsset asset(Long fileId) {
            return assets.get(fileId);
        }

        List<Long> savedBindingIds() {
            return List.copyOf(savedBindingIds);
        }

        List<Long> savedAssetIds() {
            return List.copyOf(savedAssetIds);
        }

        List<Long> bindingLockIds() {
            return List.copyOf(bindingLockIds);
        }

        int activeReloadCount(Long fileId) {
            return activeReloadCounts.getOrDefault(fileId, 0);
        }

        void beginTransaction() {
            if (bindingSnapshot != null || assetSnapshot != null) {
                throw new IllegalStateException("test repository already has an active transaction");
            }
            bindingSnapshot = new LinkedHashMap<>(bindings);
            assetSnapshot = new LinkedHashMap<>(assets);
            savedBindingIdsSnapshotSize = savedBindingIds.size();
            savedAssetIdsSnapshotSize = savedAssetIds.size();
        }

        void commitTransaction() {
            clearTransactionSnapshot();
        }

        void rollbackTransaction() {
            bindings.clear();
            bindings.putAll(bindingSnapshot);
            assets.clear();
            assets.putAll(assetSnapshot);
            savedBindingIds.subList(savedBindingIdsSnapshotSize, savedBindingIds.size()).clear();
            savedAssetIds.subList(savedAssetIdsSnapshotSize, savedAssetIds.size()).clear();
            clearTransactionSnapshot();
        }

        private void clearTransactionSnapshot() {
            bindingSnapshot = null;
            assetSnapshot = null;
        }

        @Override public List<FileBinding> findAllActiveBindingsByFileIdForInternalExecution(Long tenantId, Long fileId) {
            activeReloadCounts.merge(fileId, 1, Integer::sum);
            return bindings.values().stream().filter(binding -> binding.tenantId().equals(tenantId))
                    .filter(binding -> binding.fileId().equals(fileId)).filter(binding -> binding.unboundAt() == null).toList();
        }

        @Override
        public Optional<FileAsset> findUploadForDiscard(Long tenantId, String fileCode) {
            throw new AssertionError("findUploadForDiscard is outside this fixture's exercised contract");
        }

        @Override
        public Optional<FileBinding> findUploadBindingForDiscard(Long tenantId, Long sourceAppId, Long fileId, String bizType, String bizId) {
            throw new AssertionError("findUploadBindingForDiscard is outside this fixture's exercised contract");
        }

        @Override
        public List<FileBinding> findActiveBindingsByBizTypeBefore(
            Long tenantId, Long sourceAppId,
            String bizType,
            Instant cutoff,
            Long afterBindingId,
            int limit
    ) {
            throw new AssertionError("findActiveBindingsByBizTypeBefore is outside this fixture's exercised contract");
        }

        @Override
        public List<FileBinding> findBindingsByIds(Long tenantId, Long sourceAppId, java.util.Set<Long> bindingIds) {
            return bindings.values().stream().filter(value -> bindingIds.contains(value.bindingId()) && value.tenantId().equals(tenantId) && value.sourceAppId().equals(sourceAppId)).toList();
        }

        @Override
        public List<io.saasforge.file.application.TemporaryFileBindingCandidate> findExpiredActiveBindings(
            Long tenantId, Long sourceAppId,
            String bizType,
            String bizRole,
            Instant cutoff,
            Instant cursorBoundAt,
            Long cursorBindingId,
            int limit
    ) {
            throw new AssertionError("findExpiredActiveBindings is outside this fixture's exercised contract");
        }

        @Override
        public Optional<FileBinding> findActiveBinding(Long tenantId, Long sourceAppId, Long fileId, String bizType, String bizId, String bizRole) {
            throw new AssertionError("findActiveBinding is outside this fixture's exercised contract");
        }
    }
}
