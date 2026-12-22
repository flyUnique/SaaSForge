package io.saasforge.file.application;

import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.port.ObjectMetadata;

/** Local storage observation, never an execution lease or a serializable client completion command. */
public final class VerifiedInternalArtifactUpload {
    enum CompletionWindow { ACTIVE_UPLOAD, ORIGINAL_EXECUTION_RESULT }
    private final io.saasforge.file.domain.StorageWriteObligation.Execution actualExecution;
    private final CompletionWindow window;
    private final InternalArtifactApplicationService issuer;
    private final FileAsset asset;
    private final FileBinding binding;
    private final ObjectMetadata metadata;
    private final InternalFileDescriptor descriptor;
    private final FileStorageOwner.VerifiedBoundedUpload boundedVersion;

    VerifiedInternalArtifactUpload(InternalArtifactApplicationService issuer, FileAsset asset, FileBinding binding,
            ObjectMetadata metadata, InternalFileDescriptor descriptor, CompletionWindow window,
            io.saasforge.file.domain.StorageWriteObligation.Execution actualExecution) {
        this(issuer, asset, binding, metadata, descriptor, window, actualExecution, null);
    }

    VerifiedInternalArtifactUpload(InternalArtifactApplicationService issuer, FileAsset asset, FileBinding binding,
            ObjectMetadata metadata, InternalFileDescriptor descriptor, CompletionWindow window,
            io.saasforge.file.domain.StorageWriteObligation.Execution actualExecution,
            FileStorageOwner.VerifiedBoundedUpload boundedVersion) {
        this.boundedVersion = boundedVersion;
        this.actualExecution = actualExecution;
        this.window = java.util.Objects.requireNonNull(window);
        this.issuer = issuer;
        this.asset = asset;
        this.binding = binding;
        this.metadata = metadata;
        this.descriptor = descriptor;
    }

    io.saasforge.file.domain.StorageWriteObligation.Execution actualExecution() { return actualExecution; }
    CompletionWindow window() { return window; }
    boolean issuedBy(InternalArtifactApplicationService service) { return issuer == service; }
    FileAsset asset() { return asset; }
    FileBinding binding() { return binding; }
    ObjectMetadata metadata() { return metadata; }
    FileStorageOwner.VerifiedBoundedUpload boundedVersion() { return boundedVersion; }
    public Long fileId() { return asset.fileId(); }
    public Long tenantId() { return asset.tenantId(); }
    public Long sourceAppId() { return binding.sourceAppId(); }
    public String fileCode() { return asset.fileCode(); }
    public InternalFileDescriptor descriptor() { return descriptor; }

    @Override public String toString() { return "VerifiedInternalArtifactUpload[storage observation]"; }
}
