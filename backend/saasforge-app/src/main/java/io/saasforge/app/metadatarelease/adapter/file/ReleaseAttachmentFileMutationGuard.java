package io.saasforge.app.metadatarelease.adapter.file;

import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileValidationException;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.metadatarelease.core.model.AttachmentTransfer;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;

import java.util.Objects;
import java.util.Set;

/** Protects immutable installation material references without granting file access. */
public final class ReleaseAttachmentFileMutationGuard implements FileMutationGuard {
    public static final String BIZ_TYPE = "METADATA_RELEASE_ATTACHMENT";
    public static final String ROLE = "CONTENT";
    private final ReleaseAttachmentRepository repository;

    public ReleaseAttachmentFileMutationGuard(ReleaseAttachmentRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository");
    }

    @Override
    public void requireMutable(FileAsset asset, FileBinding binding, FileAccessAction action) {
        if (!BIZ_TYPE.equals(binding.bizType())
                || action != FileAccessAction.DELETE && action != FileAccessAction.REPLACE) {
            return;
        }
        long transferId;
        try {
            transferId = Long.parseLong(binding.bizId());
        } catch (NumberFormatException invalid) {
            throw immutable();
        }
        var transfer = repository.findById(binding.sourceAppId(), transferId, false).orElseThrow(
                ReleaseAttachmentFileMutationGuard::immutable);
        if (repository.isReferenced(binding.sourceAppId(), transferId)
                || !binding.tenantId().equals(transfer.storageTenantId())
                || transfer.file() == null || !asset.fileCode().equals(transfer.file().fileCode())
                || !Set.of(AttachmentTransfer.State.RESERVED, AttachmentTransfer.State.FAILED,
                        AttachmentTransfer.State.AVAILABLE, AttachmentTransfer.State.DISCARDED).contains(transfer.state())) {
            throw immutable();
        }
    }

    private static FileValidationException immutable() {
        return new FileValidationException("Referenced or active installation material file cannot be changed");
    }
}
