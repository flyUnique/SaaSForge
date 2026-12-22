package io.saasforge.metadatarelease.core;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.AttachmentTransfer;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.TargetFileReference;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import io.saasforge.metadatarelease.port.ReleaseAttachmentStoragePort;
import io.saasforge.security.PrincipalType;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.io.InputStream;
import java.io.FilterInputStream;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class ReleaseAttachmentService {
    public static final String RECEIVE_PERMISSION = "metadata-release:receiver:attachment";
    public static final String MANAGE_PERMISSION = ReleasePreflightService.INSTALL_PERMISSION;
    private static final Set<String> MUTABLE_STATES = Set.of("RECEIVED", "BINDING_REQUIRED", "BLOCKED", "FAILED", "READY_TO_INSTALL");
    private final ReleaseAttachmentRepository repository;
    private final ReleaseAttachmentStoragePort storage;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final ReleaseAttachmentLimits limits;

    public ReleaseAttachmentService(ReleaseAttachmentRepository repository, ReleaseAttachmentStoragePort storage,
            TransactionOperations transactions, Clock clock, ReleaseAttachmentLimits limits) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    public TargetFileReference receive(ReleaseAccess access, Long installationId, String artifactDigest, String logicalKey, InputStream input) {
        requireOutsideTransaction();
        requireAccess(access, RECEIVE_PERMISSION);
        var reception = reception(access, installationId, true, false);
        var artifact = artifact(reception, artifactDigest);
        var expected = attachment(artifact, logicalKey);
        byte[] bytes = ReleaseAttachmentStreams.readExact(input, expected, limits.fileLimit(artifact.ref().key().resourceType()));
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, access.appId(), access.operationTenantId());
        return transfer(access, reception, artifact, expected, AttachmentTransfer.Purpose.RECEIVED, owner, bytes, true, null);
    }

    /** The owner is resolved from trusted preparation bindings; the original caller is preserved. */
    public TargetFileReference materialize(ReleaseAccess access, Long installationId, String artifactDigest,
            String logicalKey, NativeMetadataOwner owner) {
        requireOutsideTransaction();
        requireAccess(access, MANAGE_PERMISSION);
        var reception = reception(access, installationId, false, false);
        var artifact = artifact(reception, artifactDigest);
        var expected = attachment(artifact, logicalKey);
        requireOwner(access, artifact, owner);
        var receivedKey = new AttachmentTransfer.Key(access.appId(), installationId, artifactDigest, logicalKey,
                AttachmentTransfer.Purpose.RECEIVED, new NativeMetadataOwner(MetadataScope.TENANT, access.appId(), access.operationTenantId()));
        var received = repository.find(receivedKey, false).orElseThrow(() -> new IllegalStateException("RELEASE_ATTACHMENT_NOT_RECEIVED"));
        if (received.state() != AttachmentTransfer.State.AVAILABLE) throw new IllegalStateException("RELEASE_ATTACHMENT_NOT_RECEIVED");
        access.requireExecutionFence().probe(() -> storage.verify(access, received));
        byte[] bytes = read(access, received, expected, limits.fileLimit(artifact.ref().key().resourceType()));
        access.requireExecutionFence().probe(() -> storage.verify(access, received));
        return transfer(access, reception, artifact, expected, AttachmentTransfer.Purpose.MATERIALIZED, owner, bytes, false, null);
    }

    /** Reads the exact frozen preparation input through the same native file authority used during materialization. */
    public InputStream openMaterialized(ReleaseAccess access, Long installationId, String artifactDigest,
            NativeMetadataOwner owner, TargetFileReference expectedFile, int maxBytes) {
        requireOutsideTransaction();
        requireAccess(access, MANAGE_PERMISSION);
        var selectedArtifact = artifact(reception(access, installationId, false, false), artifactDigest);
        requireOwner(access, selectedArtifact, owner);
        var descriptor = attachment(selectedArtifact, expectedFile.descriptor().logicalKey());
        int nativeLimit = limits.fileLimit(selectedArtifact.ref().key().resourceType());
        if (maxBytes <= 0 || maxBytes > nativeLimit || descriptor.sizeBytes() > maxBytes)
            throw new IllegalArgumentException("RELEASE_ATTACHMENT_FILE_LIMIT_EXCEEDED");
        var key = new AttachmentTransfer.Key(access.appId(), installationId, artifactDigest, descriptor.logicalKey(),
                AttachmentTransfer.Purpose.MATERIALIZED, owner);
        var transfer = repository.find(key, false).orElseThrow(() -> new IllegalStateException("RELEASE_ATTACHMENT_NOT_MATERIALIZED"));
        if (transfer.state() != AttachmentTransfer.State.AVAILABLE || !expectedFile.equals(transfer.file())
                || !descriptor.equals(transfer.descriptor())) throw new IllegalStateException("RELEASE_ATTACHMENT_NATIVE_FILE_CHANGED");
        var fence = access.requireExecutionFence();
        fence.probe(() -> storage.verify(access, transfer));
        fence.requireCurrent(false);
        var opened = storage.open(access, transfer, maxBytes);
        try { fence.requireCurrent(false); }
        catch (RuntimeException revoked) {
            try { opened.close(); } catch (IOException cleanup) { revoked.addSuppressed(cleanup); }
            throw revoked;
        }
        return new FilterInputStream(opened) {
            private boolean closed;

            @Override
            public void close() throws IOException {
                if (closed) return;
                closed = true;
                try { super.close(); } finally { fence.requireCurrent(false); }
                var current = repository.find(key, false).orElseThrow(() -> new IllegalStateException("RELEASE_ATTACHMENT_NOT_MATERIALIZED"));
                if (!current.equals(transfer)) throw new IllegalStateException("RELEASE_ATTACHMENT_NATIVE_FILE_CHANGED");
                fence.probe(() -> storage.verify(access, current));
            }
        };
    }

    /** Copies frozen received content into independent variant files, without copying materials, candidates or gates. */
    public List<TargetFileReference> inheritVariantAttachments(ReleaseAccess access, Long installationId) {
        requireOutsideTransaction();
        requireAccess(access, MANAGE_PERMISSION);
        return inheritVariantAttachments(access, reception(access, installationId, false, false), new java.util.HashSet<>());
    }

    private List<TargetFileReference> inheritVariantAttachments(ReleaseAccess access, ReleaseAttachmentRepository.Reception target, Set<Long> visited) {
        if (!visited.add(target.installationId()) || visited.size() > ReleaseDependencyGraph.MAX_LAYERS)
            throw new IllegalArgumentException("RELEASE_ATTACHMENT_VARIANT_CHAIN_INVALID");
        var result = new java.util.ArrayList<TargetFileReference>();
        ReleaseAttachmentRepository.Reception parent = null;
        for (var artifact : target.artifacts()) {
            for (var descriptor : artifact.attachments()) {
                var key = new AttachmentTransfer.Key(access.appId(), target.installationId(), artifact.ref().portableDigest(), descriptor.logicalKey(),
                        AttachmentTransfer.Purpose.RECEIVED, new NativeMetadataOwner(MetadataScope.TENANT, access.appId(), access.operationTenantId()));
                var current = repository.find(key, false).orElse(null);
                if (current != null && current.state() == AttachmentTransfer.State.AVAILABLE) {
                    access.requireExecutionFence().probe(() -> storage.verify(access, current));
                    result.add(current.file());
                    continue;
                }
                if (target.supersedesInstallationId() == null) throw new IllegalStateException("RELEASE_ATTACHMENT_NOT_RECEIVED");
                if (parent == null) {
                    parent = reception(access, target.supersedesInstallationId(), false, false);
                    if (!target.artifacts().equals(parent.artifacts())) throw new IllegalArgumentException("RELEASE_ATTACHMENT_VARIANT_BUNDLE_MISMATCH");
                    inheritVariantAttachments(access, parent, visited);
                }
                var sourceKey = new AttachmentTransfer.Key(access.appId(), parent.installationId(), artifact.ref().portableDigest(), descriptor.logicalKey(),
                        AttachmentTransfer.Purpose.RECEIVED, key.owner());
                var source = repository.find(sourceKey, false).orElseThrow(() -> new IllegalStateException("RELEASE_ATTACHMENT_NOT_RECEIVED"));
                if (source.state() != AttachmentTransfer.State.AVAILABLE) throw new IllegalStateException("RELEASE_ATTACHMENT_NOT_RECEIVED");
                access.requireExecutionFence().probe(() -> storage.verify(access, source));
                byte[] bytes = read(access, source, descriptor, limits.fileLimit(artifact.ref().key().resourceType()));
                access.requireExecutionFence().probe(() -> storage.verify(access, source));
                result.add(transfer(access, target, artifact, descriptor, AttachmentTransfer.Purpose.RECEIVED, key.owner(), bytes, false, source.id()));
            }
        }
        return List.copyOf(result);
    }

    public List<AttachmentTransfer> list(ReleaseAccess access, Long installationId) {
        requireAccess(access, ReleasePreflightService.READ_PERMISSION);
        reception(access, installationId, false, false);
        return repository.list(access.appId(), installationId);
    }

    public void discard(ReleaseAccess access, Long transferId, long expectedRevision) {
        requireOutsideTransaction();
        requireAccess(access, MANAGE_PERMISSION);
        var before = repository.findById(access.appId(), transferId, false)
                .orElseThrow(() -> new IllegalArgumentException("RELEASE_ATTACHMENT_NOT_FOUND"));
        var discarded = transactions.execute(status -> {
            var installation = reception(access, before.key().installationId(), false, true);
            if (!MUTABLE_STATES.contains(installation.state())) throw new IllegalStateException("RELEASE_ATTACHMENT_INSTALLATION_IMMUTABLE");
            var current = repository.findById(access.appId(), transferId, true)
                    .orElseThrow(() -> new IllegalArgumentException("RELEASE_ATTACHMENT_NOT_FOUND"));
            if (current.revision() != expectedRevision) throw new IllegalStateException("RELEASE_ATTACHMENT_REVISION_CONFLICT");
            if (current.state() == AttachmentTransfer.State.TRANSFERRING) throw new IllegalStateException("RELEASE_ATTACHMENT_TRANSFER_IN_PROGRESS");
            if (repository.isReferenced(access.appId(), transferId)) throw new IllegalStateException("RELEASE_ATTACHMENT_IN_USE");
            if (current.state() != AttachmentTransfer.State.DISCARDED) {
                if (current.file() != null) storage.discard(access, current);
                repository.discard(current, access, clock.instant());
            }
            return current;
        });
        if (discarded.file() != null) storage.cleanup(access, discarded);
    }

    private TargetFileReference transfer(ReleaseAccess access, ReleaseAttachmentRepository.Reception reception, PortableArtifact artifact,
            PortableAttachment expected, AttachmentTransfer.Purpose purpose, NativeMetadataOwner owner, byte[] bytes, boolean receiver, Long inheritedFromTransferId) {
        var key = new AttachmentTransfer.Key(access.appId(), reception.installationId(), artifact.ref().portableDigest(), expected.logicalKey(), purpose, owner);
        var previous = repository.find(key, false).orElse(null);
        if (previous != null && previous.state() == AttachmentTransfer.State.AVAILABLE) {
            if (!previous.descriptor().equals(expected)) throw new IllegalStateException("RELEASE_ATTACHMENT_DESCRIPTOR_CHANGED");
            if (receiver) storage.verify(access, previous);
            else access.requireExecutionFence().probe(() -> storage.verify(access, previous));
            return previous.file();
        }
        var claimed = transactions.execute(status -> {
            if (!receiver) access.requireExecutionFence().requireCurrent(true);
            var currentReception = reception(access, reception.installationId(), receiver, true);
            requireTransferState(currentReception, purpose);
            var current = repository.find(key, true).orElseGet(() -> repository.create(access, reception.installationId(),
                    artifact.ref(), expected, purpose, owner, inheritedFromTransferId, clock.instant()));
            if (current.state() != AttachmentTransfer.State.AVAILABLE && !Objects.equals(current.inheritedFromTransferId(), inheritedFromTransferId))
                throw new IllegalStateException("RELEASE_ATTACHMENT_COPY_SOURCE_CHANGED");
            if (!current.descriptor().equals(expected)) throw new IllegalStateException("RELEASE_ATTACHMENT_DESCRIPTOR_CHANGED");
            if (current.state() == AttachmentTransfer.State.AVAILABLE) return current;
            if (current.state() == AttachmentTransfer.State.DISCARDED) throw new IllegalStateException("RELEASE_ATTACHMENT_DISCARDED");
            if (current.state() == AttachmentTransfer.State.TRANSFERRING && current.leaseExpiresAt().isAfter(clock.instant()))
                throw new IllegalStateException("RELEASE_ATTACHMENT_TRANSFER_IN_PROGRESS");
            if (current.file() == null) current = repository.attachFile(current, storage.reserve(access, current), clock.instant());
            return repository.claim(current, clock.instant().plusSeconds(120), clock.instant());
        });
        if (claimed.state() == AttachmentTransfer.State.AVAILABLE) {
            if (receiver) storage.verify(access, claimed);
            else access.requireExecutionFence().probe(() -> storage.verify(access, claimed));
            return claimed.file();
        }
        var lease = new io.saasforge.metadata.installation.NativeExecutionFence() {
            @Override public void requireCurrent(boolean lock) {
                if (!receiver) access.requireExecutionFence().requireCurrent(lock);
                var current = repository.find(key, lock).orElseThrow();
                if (current.revision() != claimed.revision() || current.state() != AttachmentTransfer.State.TRANSFERRING
                        || !current.file().equals(claimed.file()) || !current.leaseExpiresAt().isAfter(clock.instant()))
                    throw new IllegalStateException("RELEASE_ATTACHMENT_TRANSFER_LEASE_LOST");
            }
        };
        try {
            lease.probe(() -> storage.write(access, claimed, bytes));
            return transactions.execute(status -> {
                lease.requireCurrent(true);
                var currentReception = reception(access, reception.installationId(), receiver, true);
                requireTransferState(currentReception, purpose);
                var current = repository.find(key, true).orElseThrow();
                if (current.revision() != claimed.revision() || current.state() != AttachmentTransfer.State.TRANSFERRING
                        || !current.file().equals(claimed.file())) throw new IllegalStateException("RELEASE_ATTACHMENT_REVISION_CONFLICT");
                storage.complete(access, current);
                return repository.complete(current, clock.instant()).file();
            });
        } catch (RuntimeException failed) {
            try {
                transactions.executeWithoutResult(status -> {
                    lease.requireCurrent(true);
                    repository.fail(claimed, "RELEASE_ATTACHMENT_TRANSFER_FAILED", clock.instant());
                });
            } catch (RuntimeException recordingFailure) { failed.addSuppressed(recordingFailure); }
            throw failed;
        }
    }

    private byte[] read(ReleaseAccess access, AttachmentTransfer transfer, PortableAttachment expected, int maxBytes) {
        return access.requireExecutionFence().probe(() -> {
            try (var input = storage.open(access, transfer, maxBytes)) {
                return ReleaseAttachmentStreams.readExact(input, expected, maxBytes);
            } catch (IOException unavailable) { throw new IllegalStateException("RELEASE_ATTACHMENT_CONTENT_UNAVAILABLE"); }
        });
    }

    private ReleaseAttachmentRepository.Reception reception(ReleaseAccess access, Long installationId, boolean receiver, boolean lock) {
        if (installationId == null || installationId <= 0) throw new IllegalArgumentException("RELEASE_ATTACHMENT_INSTALLATION_INVALID");
        var value = (lock ? repository.lockReception(access.appId(), installationId) : repository.reception(access.appId(), installationId))
                .orElseThrow(() -> new IllegalArgumentException("RELEASE_ATTACHMENT_INSTALLATION_NOT_FOUND"));
        if (!access.operationTenantId().equals(value.operationTenantId()) || (receiver && !access.actor().id().equals(value.receivedById())))
            throw new IllegalArgumentException("RELEASE_ATTACHMENT_RECEPTION_SCOPE_DENIED");
        if (value.schemaVersion() != 2) throw new IllegalArgumentException("RELEASE_ATTACHMENT_FORMAT_UNSUPPORTED");
        limits.validateArtifacts(value.artifacts());
        return value;
    }

    private static void requireTransferState(ReleaseAttachmentRepository.Reception reception, AttachmentTransfer.Purpose purpose) {
        if (!MUTABLE_STATES.contains(reception.state())
                && !(purpose == AttachmentTransfer.Purpose.MATERIALIZED && reception.state().equals("INSTALLING"))) {
            throw new IllegalStateException("RELEASE_ATTACHMENT_INSTALLATION_IMMUTABLE");
        }
    }

    private static PortableArtifact artifact(ReleaseAttachmentRepository.Reception reception, String digest) {
        var found = reception.artifacts().stream().filter(value -> value.ref().portableDigest().equals(digest)).toList();
        if (found.size() != 1) throw new IllegalArgumentException("RELEASE_ATTACHMENT_ARTIFACT_NOT_FOUND");
        return found.getFirst();
    }
    private static PortableAttachment attachment(PortableArtifact artifact, String key) {
        return artifact.attachments().stream().filter(value -> value.logicalKey().equals(key)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("RELEASE_ATTACHMENT_NOT_DECLARED"));
    }
    private static void requireAccess(ReleaseAccess access, String permission) {
        Objects.requireNonNull(access, "access");
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasPermission(permission))
            throw new IllegalArgumentException("RELEASE_ATTACHMENT_ACCESS_DENIED");
    }
    private static void requireOwner(ReleaseAccess access, PortableArtifact artifact, NativeMetadataOwner owner) {
        if (!artifact.ref().key().metadataScope().equals(owner.scope().name()) || owner.appId() != null && !access.appId().equals(owner.appId())
                || owner.scope().equals(MetadataScope.GLOBAL) && !access.securityContext().isSuperAdmin())
            throw new IllegalArgumentException("RELEASE_ATTACHMENT_MATERIALIZATION_OWNER_DENIED");
    }
    private static void requireOutsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("RELEASE_ATTACHMENT_IO_IN_TRANSACTION");
    }
}
