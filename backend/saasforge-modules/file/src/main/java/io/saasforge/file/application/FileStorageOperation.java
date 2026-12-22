package io.saasforge.file.application;

import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.LegacyStorageReadPin;
import io.saasforge.file.domain.StorageWriteObligation.Dispatch;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Identity;
import io.saasforge.file.domain.StorageWriteObligation.Mode;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.retention.port.RetentionPhysicalCleanupGuard;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/** Owner-issued proof carrier, not credential authority. Only the owner coordinator can construct it. */
public final class FileStorageOperation {
    public enum Action { WRITE, SIGN_UPLOAD, VERIFY_UPLOAD_VERSION, VERIFY_LEGACY_UPLOAD, STAT, READ, SIGN_ACCESS, DELETE }
    private enum WriteHandoff { READY, HANDED_OFF, SEALED }
    private final Action action;
    private final Execution execution;
    private final Identity identity;
    private final Target target;
    private final Dispatch dispatch;
    private final StorageCleanup cleanup;
    private final SystemFileStorageProof systemProof;
    private final String internalPurpose;
    private final String internalUploadContentType;
    private final BoundedUploadVerification boundedUploadVerification;
    private final StorageWriteLifecycle.SigningPermit signingPermit;
    private final FileBinding validatedBinding;
    private final String objectVersion;
    private final LegacyRead legacyRead;
    private final AtomicReference<WriteHandoff> writeHandoff = new AtomicReference<>(WriteHandoff.READY);

    FileStorageOperation(Action action, Execution execution, Identity identity, Target target, Dispatch dispatch) {
        this(action, execution, identity, target, dispatch, null);
    }
    FileStorageOperation(Action action, Execution execution, Identity identity, Target target, Dispatch dispatch,
            FileBinding validatedBinding) {
        this(action, execution, identity, target, dispatch, validatedBinding, null);
    }
    FileStorageOperation(Action action, Execution execution, Identity identity, Target target, Dispatch dispatch,
            FileBinding validatedBinding, StorageCleanup cleanup) {
        this(action, execution, identity, target, dispatch, validatedBinding, cleanup, null);
    }
    FileStorageOperation(Action action, Execution execution, Identity identity, Target target, Dispatch dispatch,
            FileBinding validatedBinding, StorageCleanup cleanup,
            StorageWriteLifecycle.SigningPermit signingPermit) {
        this(action, execution, identity, target, dispatch, validatedBinding, cleanup, signingPermit, null, null, null);
    }
    FileStorageOperation(Action action, Execution execution, Identity identity, Target target, Dispatch dispatch,
            FileBinding validatedBinding, StorageCleanup cleanup,
            StorageWriteLifecycle.SigningPermit signingPermit, SystemFileStorageProof systemProof, String internalPurpose,
            String objectVersion) {
        this(action, execution, identity, target, dispatch, validatedBinding, cleanup, signingPermit, systemProof,
                internalPurpose, objectVersion, null);
    }
    FileStorageOperation(Action action, Execution execution, Identity identity, Target target, Dispatch dispatch,
            io.saasforge.file.domain.FileBinding validatedBinding, StorageCleanup cleanup,
            StorageWriteLifecycle.SigningPermit signingPermit, SystemFileStorageProof systemProof, String internalPurpose,
            String objectVersion, String internalUploadContentType) {
        this(action, execution, identity, target, dispatch, validatedBinding, cleanup, signingPermit, systemProof,
                internalPurpose, objectVersion, internalUploadContentType, null);
    }

    FileStorageOperation(Action action, Execution execution, Identity identity, Target target, Dispatch dispatch,
            FileBinding validatedBinding, StorageCleanup cleanup, StorageWriteLifecycle.SigningPermit signingPermit,
            SystemFileStorageProof systemProof, String internalPurpose, String objectVersion, String internalUploadContentType,
            BoundedUploadVerification boundedUploadVerification) {
        this.boundedUploadVerification = boundedUploadVerification;
        this.internalUploadContentType = internalUploadContentType;
        this.systemProof = systemProof;
        this.internalPurpose = internalPurpose;
        this.legacyRead = null;
        this.signingPermit = signingPermit;
        this.cleanup = cleanup;
        this.validatedBinding = validatedBinding;
        this.action = Objects.requireNonNull(action);
        this.execution = Objects.requireNonNull(execution);
        this.identity = Objects.requireNonNull(identity);
        this.target = Objects.requireNonNull(target);
        this.dispatch = dispatch;
        this.objectVersion = objectVersion;
    }
    FileStorageOperation(Action action, Execution execution, LegacyStorageReadPin pin, FileAsset asset,
            FileBinding validatedBinding) {
        this(action, execution, pin, asset, validatedBinding, null, null);
    }

    FileStorageOperation(Action action, Execution execution, LegacyStorageReadPin pin, FileAsset asset,
            FileBinding validatedBinding, SystemFileStorageProof systemProof, String internalPurpose) {
        if (systemProof != null && action != Action.READ) throw new FileAccessDeniedException("Predecessor proof requires a read");
        if (action == Action.VERIFY_LEGACY_UPLOAD ? !pin.matchesPendingUpload(asset)
                : (action != Action.READ && action != Action.STAT || !pin.matchesAsset(asset)))
            throw new FileAccessDeniedException("Exact predecessor read required");
        this.action = action;
        this.execution = Objects.requireNonNull(execution);
        this.identity = null;
        this.target = pin.target();
        this.dispatch = null;
        this.cleanup = null;
        this.signingPermit = null;
        this.systemProof = systemProof;
        this.internalPurpose = internalPurpose;
        this.internalUploadContentType = null;
        this.boundedUploadVerification = null;
        this.objectVersion = null;
        this.validatedBinding = Objects.requireNonNull(validatedBinding);
        this.legacyRead = new LegacyRead(pin, asset);
    }

    FileStorageOperation forBoundedUploadPublication(SystemFileStorageProof publication) {
        if (boundedUploadVerification == null || publication == null)
            throw new FileAccessDeniedException("Exact bounded upload publication required");
        return new FileStorageOperation(action, execution, identity, target, dispatch, validatedBinding, cleanup,
                signingPermit, publication, internalPurpose, objectVersion, internalUploadContentType, boundedUploadVerification);
    }

    public record BoundedUploadVerification(String contentType, long sizeBytes, String checksumSha256) { }

    public BoundedUploadVerification boundedUploadVerification() { return boundedUploadVerification; }

    public record LegacyRead(LegacyStorageReadPin pin, FileAsset asset) { }

    public Action action() { return action; }
    public Execution execution() { return execution; }
    public Identity identity() {
        if (identity == null) throw new IllegalStateException("Original storage obligation required");
        return identity;
    }
    public LegacyRead legacyRead() { return legacyRead; }
    public Long ownerTenantId() { return legacyRead == null ? identity.ownerTenantId() : legacyRead.pin().tenantId(); }
    public Long originalSourceAppId() { return legacyRead == null ? identity.sourceAppId() : legacyRead.pin().sourceAppId(); }
    public Long targetRevisionId() { return legacyRead == null ? identity.targetRevisionId() : legacyRead.pin().target().revisionId(); }
    public String objectKey() { return legacyRead == null ? identity.objectKey() : legacyRead.pin().objectKey(); }
    public Target target() { return target; }
    public Dispatch dispatch() { return dispatch; }
    public StorageWriteLifecycle.SigningPermit signingPermit() { return signingPermit; }
    public StorageCleanup cleanup() { return cleanup; }
    public SystemFileStorageProof systemProof() { return systemProof; }
    public String internalPurpose() { return internalPurpose; }
    public String uploadContentType() {
        if (action == Action.SIGN_UPLOAD && signingPermit != null && identity.mode() == Mode.BOUNDED_PRESIGNED)
            return internalUploadContentType;
        return identity.contentType();
    }
    public String objectVersion() { return objectVersion; }

    private boolean committedWriteAdmission;

    /** Called only after the owning credential transaction has committed this operation's write start. */
    public void markCommittedWriteAdmission() {
        if (action == Action.WRITE) committedWriteAdmission = true;
    }

    boolean committedWriteAdmission() { return committedWriteAdmission; }

    /** Last native request boundary. Multipart protocol steps share the original write handoff. */
    public void requireNativeWriteHandoff() throws IOException {
        if (action == Action.WRITE && writeHandoff.updateAndGet(state -> state == WriteHandoff.READY
                ? WriteHandoff.HANDED_OFF : state) != WriteHandoff.HANDED_OFF)
            throw new IOException("Original native write was closed before dispatch");
    }

    /** Seal a failed synchronous dispatch before recording positive no-wire evidence. */
    boolean sealBeforeNativeWrite() {
        return writeHandoff.compareAndSet(WriteHandoff.READY, WriteHandoff.SEALED);
    }
    public record StorageCleanup(io.saasforge.file.domain.StorageWriteObligation.Cleanup orphanClaim, Long actualJobId,
                                 boolean tombstone, RetentionPhysicalCleanupGuard.Proof inheritedLocks) {
        public StorageCleanup(io.saasforge.file.domain.StorageWriteObligation.Cleanup orphanClaim, Long actualJobId,
                boolean tombstone) {
            this(orphanClaim, actualJobId, tombstone, null);
        }
    }
    public FileBinding validatedBinding() { return validatedBinding; }
}
