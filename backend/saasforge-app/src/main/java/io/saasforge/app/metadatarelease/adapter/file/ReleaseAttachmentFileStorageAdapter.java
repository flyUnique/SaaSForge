package io.saasforge.app.metadatarelease.adapter.file;

import io.saasforge.file.application.DiscardFileUploadCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.ReadOwnedFileContentCommand;
import io.saasforge.file.application.ReserveFileUploadCommand;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.metadatarelease.core.model.AttachmentTransfer;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.TargetFileReference;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import io.saasforge.metadatarelease.port.ReleaseAttachmentStoragePort;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;

import java.io.InputStream;
import java.util.List;
import java.util.Set;

public final class ReleaseAttachmentFileStorageAdapter implements ReleaseAttachmentStoragePort {
    private final FileApplicationService files;
    private final ReleaseAttachmentRepository repository;
    private final ReleaseAttachmentFileAuthority authority;

    public ReleaseAttachmentFileStorageAdapter(FileApplicationService files, ReleaseAttachmentRepository repository, ReleaseAttachmentFileAuthority authority) {
        this.files = files; this.repository = repository; this.authority = authority;
    }
    @Override public TargetFileReference reserve(ReleaseAccess access, AttachmentTransfer transfer) {
        var context = context(access, current(transfer));
        var descriptor = transfer.descriptor();
        var asset = files.reserveInternalDirectUpload(new ReserveFileUploadCommand(context, descriptor.filename(), descriptor.contentType(),
                descriptor.sizeBytes(), descriptor.checksumSha256(), "METADATA_ATTACHMENT", binding(transfer), FileVisibility.INTERNAL,
                FileSensitivityLevel.RESTRICTED, transfer.executionReference()));
        return new TargetFileReference(asset.fileId(), asset.fileCode(), asset.tenantId(), access.appId(), descriptor);
    }
    @Override public void write(ReleaseAccess access, AttachmentTransfer transfer, byte[] verifiedBytes) {
        var current = current(transfer);
        files.writeReservedInternalUpload(context(access,current), current.file().fileCode(), binding(current), verifiedBytes);
        current(transfer);
    }
    @Override public void complete(ReleaseAccess access, AttachmentTransfer transfer) {
        var current = current(transfer);
        var completed = files.completeReservedInternalUpload(context(access,current), current.file().fileCode(), binding(current));
        if (!completed.fileId().equals(current.file().fileId()) || !completed.checksumSha256().equals(current.descriptor().checksumSha256()))
            throw new IllegalStateException("RELEASE_ATTACHMENT_NATIVE_FILE_CHANGED");
    }
    @Override public void verify(ReleaseAccess access, AttachmentTransfer transfer) {
        var current = current(transfer);
        if (current.state() != AttachmentTransfer.State.AVAILABLE) throw new IllegalStateException("RELEASE_ATTACHMENT_NATIVE_FILE_UNAVAILABLE");
        var actual = files.describeOwnedContentAccess(read(context(access,current),current));
        var expected = current.descriptor();
        if (!actual.fileId().equals(current.file().fileId()) || !actual.fileCode().equals(current.file().fileCode())
                || !actual.filename().equals(expected.filename()) || !actual.contentType().equals(expected.contentType())
                || actual.sizeBytes() != expected.sizeBytes() || !actual.checksumSha256().equals(expected.checksumSha256()))
            throw new IllegalStateException("RELEASE_ATTACHMENT_NATIVE_FILE_CHANGED");
    }
    @Override public InputStream open(ReleaseAccess access, AttachmentTransfer transfer, int maxBytes) {
        verify(access,transfer);
        return files.openOwnedContentForAccessBounded(read(context(access,transfer),transfer),maxBytes);
    }
    @Override public void discard(ReleaseAccess access, AttachmentTransfer transfer) {
        var current = current(transfer);
        files.discardOwnUpload(discard(context(access,current),current));
    }
    @Override public boolean cleanup(ReleaseAccess access, AttachmentTransfer transfer) {
        var current = repository.findById(access.appId(), transfer.id(), false).orElseThrow();
        if (current.state() != AttachmentTransfer.State.DISCARDED || !current.key().equals(transfer.key()) || !current.file().equals(transfer.file()))
            throw new IllegalStateException("RELEASE_ATTACHMENT_REVISION_CONFLICT");
        return files.cleanupDiscardedUpload(discard(context(access,current),current));
    }
    private AttachmentTransfer current(AttachmentTransfer expected) {
        var current = repository.findById(expected.key().appId(),expected.id(),false).orElseThrow();
        if (!current.equals(expected)) throw new IllegalStateException("RELEASE_ATTACHMENT_REVISION_CONFLICT");
        return current;
    }
    private SecurityContext context(ReleaseAccess original, AttachmentTransfer transfer) {
        var tenant = authority.requireCaller(original,transfer);
        return new SecurityContext(tenant,original.securityContext().appContext(),Set.of(tenant.tenantId()),SecurityActor.system(),Set.of(),
                Set.of(),
                List.of(),null,Set.of(),Set.of(),original.securityContext().traceId(),AuthenticationMethod.SYSTEM_EXECUTION,null,transfer.executionReference());
    }
    private static ExpectedFileBinding binding(AttachmentTransfer transfer) {
        return new ExpectedFileBinding(ReleaseAttachmentFileMutationGuard.BIZ_TYPE,transfer.id().toString(),ReleaseAttachmentFileMutationGuard.ROLE);
    }
    private static ReadOwnedFileContentCommand read(SecurityContext context,AttachmentTransfer transfer) {
        return new ReadOwnedFileContentCommand(context,transfer.storageTenantId(),transfer.file().fileCode(),FileAccessAction.DOWNLOAD,
                binding(transfer),Set.of(transfer.descriptor().contentType()));
    }
    private static DiscardFileUploadCommand discard(SecurityContext context,AttachmentTransfer transfer) {
        return new DiscardFileUploadCommand(context,transfer.file().fileCode(),ReleaseAttachmentFileMutationGuard.BIZ_TYPE,transfer.id().toString());
    }
}
