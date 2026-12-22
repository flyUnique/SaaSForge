package io.saasforge.app.metadatarelease.adapter.file;

import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileValidationException;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.metadatarelease.core.model.AttachmentTransfer;
import io.saasforge.metadatarelease.core.model.TargetFileReference;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReleaseAttachmentFileMutationGuardTest {
    @Test
    void protectsReferencedAndActiveTransferFilesWhileAllowingSettledUnreferencedCleanup() {
        var repository = mock(ReleaseAttachmentRepository.class);
        var guard = new ReleaseAttachmentFileMutationGuard(repository);
        var asset = mock(FileAsset.class);
        when(asset.fileCode()).thenReturn("material");
        var binding = mock(FileBinding.class);
        when(binding.bizType()).thenReturn(ReleaseAttachmentFileMutationGuard.BIZ_TYPE);
        when(binding.bizId()).thenReturn("71");
        when(binding.sourceAppId()).thenReturn(2L);
        when(binding.tenantId()).thenReturn(9L);
        var transfer = mock(AttachmentTransfer.class);
        var file = mock(TargetFileReference.class);
        when(transfer.file()).thenReturn(file);
        when(file.fileCode()).thenReturn("material");
        when(transfer.storageTenantId()).thenReturn(9L);
        when(repository.findById(2L, 71L, false)).thenReturn(Optional.of(transfer));
        for (var action : new FileAccessAction[] {FileAccessAction.DELETE, FileAccessAction.REPLACE}) {
            when(transfer.state()).thenReturn(AttachmentTransfer.State.AVAILABLE);
            when(repository.isReferenced(2L, 71L)).thenReturn(true);
            assertThatThrownBy(() -> guard.requireMutable(asset, binding, action)).isInstanceOf(FileValidationException.class);
            when(repository.isReferenced(2L, 71L)).thenReturn(false);
            when(transfer.state()).thenReturn(AttachmentTransfer.State.TRANSFERRING);
            assertThatThrownBy(() -> guard.requireMutable(asset, binding, action)).isInstanceOf(FileValidationException.class);
            when(transfer.state()).thenReturn(AttachmentTransfer.State.DISCARDED);
            assertThatCode(() -> guard.requireMutable(asset, binding, action)).doesNotThrowAnyException();
        }
    }

    @Test
    void doesNotReintroduceReadAuthorization() {
        var repository = mock(ReleaseAttachmentRepository.class);
        var binding = mock(FileBinding.class);
        when(binding.bizType()).thenReturn(ReleaseAttachmentFileMutationGuard.BIZ_TYPE);
        new ReleaseAttachmentFileMutationGuard(repository).requireMutable(mock(FileAsset.class), binding, FileAccessAction.DOWNLOAD);
        verifyNoInteractions(repository);
    }
}
