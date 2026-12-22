package io.saasforge.metadatarelease.port;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.AttachmentTransfer;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.TargetFileReference;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ReleaseAttachmentRepository {
    Optional<Reception> reception(Long appId, Long installationId);
    Optional<Reception> lockReception(Long appId, Long installationId);
    Optional<AttachmentTransfer> find(AttachmentTransfer.Key key, boolean lock);
    Optional<AttachmentTransfer> findById(Long appId, Long transferId, boolean lock);
    List<AttachmentTransfer> list(Long appId, Long installationId);
    boolean isReferenced(Long appId, Long transferId);
    AttachmentTransfer create(ReleaseAccess access, Long installationId, ArtifactRef source, PortableAttachment descriptor,
            AttachmentTransfer.Purpose purpose, NativeMetadataOwner owner, Long inheritedFromTransferId, Instant now);
    AttachmentTransfer attachFile(AttachmentTransfer expected, TargetFileReference file, Instant now);
    AttachmentTransfer claim(AttachmentTransfer expected, Instant leaseExpiresAt, Instant now);
    AttachmentTransfer complete(AttachmentTransfer expected, Instant now);
    void fail(AttachmentTransfer expected, String errorCode, Instant now);
    void discard(AttachmentTransfer expected, ReleaseAccess access, Instant now);

    record Reception(Long installationId, Long operationTenantId, Long receivedById, String state,
            int schemaVersion, List<PortableArtifact> artifacts, Long supersedesInstallationId) {
        public Reception { artifacts = List.copyOf(artifacts); }
    }
}
