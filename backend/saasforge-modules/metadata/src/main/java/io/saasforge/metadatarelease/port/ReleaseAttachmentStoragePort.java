package io.saasforge.metadatarelease.port;

import io.saasforge.metadatarelease.core.model.AttachmentTransfer;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.TargetFileReference;

import java.io.InputStream;

/** File-native lifecycle. Reserve/complete/discard join the coordinator's short transaction. */
public interface ReleaseAttachmentStoragePort {
    TargetFileReference reserve(ReleaseAccess access, AttachmentTransfer transfer);
    void write(ReleaseAccess access, AttachmentTransfer transfer, byte[] verifiedBytes);
    void complete(ReleaseAccess access, AttachmentTransfer transfer);
    void verify(ReleaseAccess access, AttachmentTransfer transfer);
    InputStream open(ReleaseAccess access, AttachmentTransfer transfer, int maxBytes);
    void discard(ReleaseAccess access, AttachmentTransfer transfer);
    boolean cleanup(ReleaseAccess access, AttachmentTransfer transfer);
}
