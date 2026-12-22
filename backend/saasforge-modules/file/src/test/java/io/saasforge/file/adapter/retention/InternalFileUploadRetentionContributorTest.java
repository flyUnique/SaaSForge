package io.saasforge.file.adapter.retention;

import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.InternalFileUploadCleanupRepository;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionResourceScope;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InternalFileUploadRetentionContributorTest {
    private static final Instant NOW = Instant.parse("2026-10-23T02:00:00Z");
    private final FileRepository files = mock(FileRepository.class);
    private final InternalFileUploadCleanupRepository cleanup = mock(InternalFileUploadCleanupRepository.class);
    private final FileMutationGuard guard = mock(FileMutationGuard.class);
    private final InternalFileUploadRetentionContributor contributor = new InternalFileUploadRetentionContributor(cleanup, files, List.of(guard));

    @Test
    void commitsTombstoneAndSystemUnbindForDurablePhysicalCleanup() {
        var asset = pending();
        when(files.findAssetByIdForUpdate(1L, 101L)).thenReturn(Optional.of(asset));
        var binding = binding(10L);
        when(files.findAllActiveBindingsByFileIdForInternalExecution(1L, 101L)).thenReturn(List.of(binding));
        assertThat(contributor.apply(context(1L, 10L, false), RetentionAction.DELETE, List.of(101L)).deletedCount()).isEqualTo(1);
        var deleted = org.mockito.ArgumentCaptor.forClass(FileAsset.class);
        var unbound = org.mockito.ArgumentCaptor.forClass(FileBinding.class);
        verify(files).saveAssetForObjectDeletion(deleted.capture(), org.mockito.ArgumentMatchers.eq(10L));
        verify(files).saveBinding(unbound.capture());
        assertThat(deleted.getValue().status()).isEqualTo(FileAssetStatus.DELETED);
        assertThat(unbound.getValue().unboundByType()).isEqualTo(FileActorType.SYSTEM);
        assertThat(unbound.getValue().unboundById()).isNull();
        assertThat(unbound.getValue().unboundExecutionReference()).isEqualTo("retention:file-internal-upload");
        verify(guard).requireMutable(asset, binding, FileAccessAction.DELETE);
    }

    @Test
    void finalizedFutureSharedOtherAppAndOtherTenantAssetsAreNeverDeleted() {
        var pending = pending();
        var available = pending.complete(new ObjectMetadata("object", "application/pdf", 3L, "a".repeat(64)), NOW.minusSeconds(1));
        when(files.findAssetByIdForUpdate(1L, 101L)).thenReturn(Optional.of(available));
        assertThat(contributor.apply(context(1L, 10L, false), RetentionAction.DELETE, List.of(101L)).deletedCount()).isZero();
        when(files.findAssetByIdForUpdate(1L, 101L)).thenReturn(Optional.of(pending));
        when(files.findAllActiveBindingsByFileIdForInternalExecution(1L, 101L)).thenReturn(List.of(binding(11L)));
        assertThat(contributor.apply(context(1L, 10L, false), RetentionAction.DELETE, List.of(101L)).deletedCount()).isZero();
        when(files.findAllActiveBindingsByFileIdForInternalExecution(1L, 101L)).thenReturn(List.of(binding(10L), binding(11L)));
        assertThat(contributor.apply(context(1L, 10L, false), RetentionAction.DELETE, List.of(101L)).deletedCount()).isZero();
        assertThat(contributor.apply(context(2L, 10L, false), RetentionAction.DELETE, List.of(101L)).deletedCount()).isZero();
        assertThat(contributor.apply(context(1L, 10L, true), RetentionAction.DELETE, List.of(101L)).deletedCount()).isZero();
        verify(files, never()).saveAssetForObjectDeletion(any(), any());
        verify(files, never()).saveBinding(any());
    }

    @Test
    void blockedUploadsRemainCandidatesAndDomainGuardPreventsDeletion() {
        var asset = pending().cancelUpload(NOW.minusSeconds(1));
        when(cleanup.findCandidates(1L, 10L, NOW, null, null, 5)).thenReturn(List.of(asset));
        assertThat(contributor.findCandidates(context(1L, 10L, false), null, 5).candidates()).hasSize(1);
        when(files.findAssetByIdForUpdate(1L, 101L)).thenReturn(Optional.of(asset));
        when(files.findAllActiveBindingsByFileIdForInternalExecution(1L, 101L)).thenReturn(List.of(binding(10L)));
        doThrow(new IllegalStateException("published reference retained")).when(guard).requireMutable(any(), any(), any());
        assertThatThrownBy(() -> contributor.apply(context(1L, 10L, false), RetentionAction.DELETE, List.of(101L)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("published reference");
        verify(files, never()).saveAssetForObjectDeletion(any(), any());
        verify(files, never()).saveBinding(any());
    }

    private FileAsset pending() {
        return FileAsset.pendingPresigned(101L, 1L, "file-1", "pending.bin", "application/octet-stream", "bin", 100L,
                null, "local", "test", "object", NOW.minusSeconds(1), "slot", FileSensitivityLevel.RESTRICTED,
                FileActorType.SYSTEM, null, NOW.minusSeconds(100)).reserveUploadBudget(100);
    }
    private FileBinding binding(Long app) {
        return new FileBinding(102L, 1L, app, 101L, "TEST_RESULT", "request-1", "RESULT", FileVisibility.COMPLIANCE,
                0, FileActorType.SYSTEM, null, NOW.minusSeconds(100), null, "job:1", null, null, null);
    }
    private RetentionCleanupContext context(Long tenant, Long app, boolean dryRun) {
        return new RetentionCleanupContext(tenant, app, 33L, NOW, NOW, dryRun, RetentionResourceScope.APP);
    }
}
