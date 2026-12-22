package io.saasforge.metadatarelease.core.model;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;

import java.time.Instant;
import java.util.Objects;

/** Technical transfer, with an immutable native file identity and fenced attempts. */
public record AttachmentTransfer(Long id, Key key, PortableAttachment descriptor, Long storageTenantId,
        State state, long revision, Instant leaseExpiresAt, TargetFileReference file,
        Long requestedById, String executionReference, Long inheritedFromTransferId) {
    public enum Purpose { RECEIVED, MATERIALIZED }
    public enum State { RESERVED, TRANSFERRING, AVAILABLE, FAILED, DISCARDED }
    public record Key(Long appId, Long installationId, String artifactDigest, String logicalKey,
            Purpose purpose, NativeMetadataOwner owner) {
        public Key {
            appId = ReleaseModelRules.positive(appId, "appId");
            installationId = ReleaseModelRules.positive(installationId, "installationId");
            artifactDigest = ReleaseModelRules.digest(artifactDigest, "artifactDigest");
            if (logicalKey == null || !logicalKey.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}"))
                throw new IllegalArgumentException("Invalid attachment logical key");
            Objects.requireNonNull(purpose, "purpose");
            Objects.requireNonNull(owner, "owner");
            if (owner.appId() != null && !appId.equals(owner.appId()))
                throw new IllegalArgumentException("Attachment owner App mismatch");
            if (purpose == Purpose.RECEIVED && !owner.scope().equals(MetadataScope.TENANT))
                throw new IllegalArgumentException("Received attachment requires an explicit storage tenant");
        }
    }
    public AttachmentTransfer {
        id = ReleaseModelRules.positive(id, "id");
        storageTenantId = ReleaseModelRules.positive(storageTenantId, "storageTenantId");
        requestedById = ReleaseModelRules.positive(requestedById, "requestedById");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(state, "state");
        if (revision < 0 || !key.logicalKey().equals(descriptor.logicalKey())) throw new IllegalArgumentException("Invalid transfer revision or descriptor");
        if (key.owner().tenantId() != null && !storageTenantId.equals(key.owner().tenantId()))
            throw new IllegalArgumentException("Attachment storage owner mismatch");
        if ((state == State.TRANSFERRING) != (leaseExpiresAt != null)) throw new IllegalArgumentException("Transfer lease mismatch");
        if (file == null && (state == State.TRANSFERRING || state == State.AVAILABLE)) throw new IllegalArgumentException("Native transfer file required");
        if (file != null && (!file.tenantId().equals(storageTenantId) || !file.sourceAppId().equals(key.appId()) || !file.descriptor().equals(descriptor)))
            throw new IllegalArgumentException("Native attachment file mismatch");
        if (inheritedFromTransferId != null && (inheritedFromTransferId <= 0 || inheritedFromTransferId.equals(id)
                || key.purpose() != Purpose.RECEIVED)) throw new IllegalArgumentException("Invalid inherited attachment source");
        executionReference = ReleaseModelRules.required(executionReference, "executionReference");
    }
}
