package io.saasforge.fileparsing.adapter.file;

import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FinalizeInternalArtifactCommand;
import io.saasforge.file.application.VerifiedInternalArtifactUpload;
import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStagePreparationService;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.fileparsing.core.stage.CompletedArtifactRef;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteCallbackStorageProof;

import java.util.List;
import java.util.Objects;

public class FileParseRemoteArtifactFinalizer {

    private final InternalArtifactApplicationService internalArtifacts;

    public FileParseRemoteArtifactFinalizer(InternalArtifactApplicationService internalArtifacts) {
        this.internalArtifacts = Objects.requireNonNull(internalArtifacts, "internalArtifacts must not be null");
    }

    public List<FinalizedRemoteArtifact> finalizeArtifacts(
            Long tenantId,
            Long sourceAppId,
            List<CompletedArtifactRef> artifacts
    ) {
        return finalizeArtifacts(tenantId, sourceAppId, artifacts, null);
    }

    public List<FinalizedRemoteArtifact> finalizeArtifacts(Long tenantId, Long sourceAppId,
            List<CompletedArtifactRef> artifacts, String executionReference) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        return List.copyOf(Objects.requireNonNull(artifacts, "artifacts must not be null").stream()
                .map(artifact -> finalizeArtifact(tenantId, sourceAppId, artifact, executionReference))
                .toList());
    }

    public VerifiedInternalArtifactUpload verifyArtifact(FileParseRemoteCallbackStorageProof proof) {
        var callback = proof.callback();
        var context = callback.context();
        var artifact = proof.artifact();
        return internalArtifacts.verifyVersionedUploadForExecution(
                new FinalizeInternalArtifactCommand(context.tenantId(), context.sourceAppId(), artifact.fileCode(),
                        artifact.contentType(), artifact.sizeBytes(), artifact.checksumSha256(), callback.reference()),
                new ExpectedFileBinding("FILE_PARSE_REQUEST", callback.requestId().toString(), artifact.artifactRole()),
                FileParseRemoteStagePreparationService.executionRef(context.jobId(), context.attempt()), callback.purpose(), proof);
    }

    public FinalizedRemoteArtifact finalizeVerifiedArtifact(CompletedArtifactRef artifact, VerifiedInternalArtifactUpload verified,
            SystemFileStorageProof publication) {
        return finalized(artifact, internalArtifacts.finalizeVerifiedUpload(verified, publication));
    }

    private FinalizedRemoteArtifact finalizeArtifact(Long tenantId, Long sourceAppId, CompletedArtifactRef artifact, String executionReference) {
        CompletedArtifactRef requiredArtifact = Objects.requireNonNull(artifact, "artifact must not be null");
        InternalFileDescriptor descriptor = internalArtifacts.finalizeUpload(new FinalizeInternalArtifactCommand(
                tenantId,
                sourceAppId,
                requiredArtifact.fileCode(),
                requiredArtifact.contentType(),
                requiredArtifact.sizeBytes(),
                requiredArtifact.checksumSha256(), executionReference
        ));
        return finalized(requiredArtifact, descriptor);
    }

    private static FinalizedRemoteArtifact finalized(CompletedArtifactRef artifact, InternalFileDescriptor descriptor) {
        requireDescriptorMatches(artifact, descriptor);
        return new FinalizedRemoteArtifact(
                descriptor.fileCode(),
                artifact.artifactRole(),
                descriptor.contentType(),
                descriptor.sizeBytes(),
                descriptor.checksumSha256(),
                requireSafeFilename(descriptor.filename())
        );
    }

    private static void requireDescriptorMatches(CompletedArtifactRef artifact, InternalFileDescriptor descriptor) {
        Objects.requireNonNull(descriptor, "finalized artifact descriptor must not be null");
        if (!artifact.fileCode().equals(descriptor.fileCode())
                || !artifact.contentType().equals(descriptor.contentType())
                || artifact.sizeBytes() != descriptor.sizeBytes()
                || !artifact.checksumSha256().equals(descriptor.checksumSha256())) {
            throw new IllegalStateException("finalized artifact metadata conflicts with callback artifact");
        }
    }

    private static String requireSafeFilename(String filename) {
        if (filename == null
                || filename.isBlank()
                || filename.contains("/")
                || filename.contains("\\")
                || filename.contains("..")) {
            throw new IllegalStateException("finalized artifact filename is not safe");
        }
        return filename;
    }

    public record FinalizedRemoteArtifact(
            String fileCode,
            String artifactRole,
            String contentType,
            Long sizeBytes,
            String checksumSha256,
            String safeFilename
    ) {

        public FinalizedRemoteArtifact {
            Objects.requireNonNull(fileCode, "fileCode must not be null");
            Objects.requireNonNull(artifactRole, "artifactRole must not be null");
            Objects.requireNonNull(contentType, "contentType must not be null");
            Objects.requireNonNull(sizeBytes, "sizeBytes must not be null");
            Objects.requireNonNull(checksumSha256, "checksumSha256 must not be null");
            Objects.requireNonNull(safeFilename, "safeFilename must not be null");
        }
    }
}
