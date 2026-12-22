package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PortableAttachment;

import java.util.List;

/** Package ceilings. Native file and owning-module policies may impose smaller limits. */
public record ReleaseAttachmentLimits(int maxAttachments, long maxTotalBytes, int maxFileBytes,
        int maxDocumentBytes, int maxDocumentMetadataBytes) {
    public static final int MAX_ATTACHMENTS = 64;
    public static final int MAX_TOTAL_BYTES = 128 * 1024 * 1024;
    public static final int MAX_DOCUMENT_BYTES = 16 * 1024 * 1024;
    public static final int MAX_DOCUMENT_METADATA_BYTES = 256 * 1024;

    public ReleaseAttachmentLimits {
        if (maxAttachments < 1 || maxAttachments > MAX_ATTACHMENTS || maxTotalBytes < 1 || maxTotalBytes > MAX_TOTAL_BYTES
                || maxFileBytes < 1 || maxFileBytes > MAX_TOTAL_BYTES || maxDocumentBytes < 1 || maxDocumentBytes > MAX_DOCUMENT_BYTES
                || maxDocumentMetadataBytes < 1 || maxDocumentMetadataBytes > MAX_DOCUMENT_METADATA_BYTES)
            throw new IllegalArgumentException("RELEASE_ATTACHMENT_LIMITS_INVALID");
    }
    public static ReleaseAttachmentLimits defaults() {
        return new ReleaseAttachmentLimits(MAX_ATTACHMENTS, MAX_TOTAL_BYTES, MAX_TOTAL_BYTES, MAX_DOCUMENT_BYTES, MAX_DOCUMENT_METADATA_BYTES);
    }
    public int fileLimit(String resourceType) {
        return "DOCUMENT_TEMPLATE".equals(resourceType) ? Math.min(maxFileBytes, maxDocumentBytes) : maxFileBytes;
    }
    public void validateFile(String resourceType, PortableAttachment attachment) {
        if (attachment.sizeBytes() > fileLimit(resourceType)) throw new IllegalArgumentException("RELEASE_ATTACHMENT_FILE_LIMIT_EXCEEDED");
    }
    public void validateArtifacts(List<PortableArtifact> artifacts) {
        int count = 0;
        long bytes = 0;
        PortableArtifactJson json = new PortableArtifactJson();
        for (PortableArtifact artifact : artifacts) {
            if ("DOCUMENT_TEMPLATE".equals(artifact.ref().key().resourceType())
                    && json.canonicalBytes(artifact.payloadJson()).length > maxDocumentMetadataBytes)
                throw new IllegalArgumentException("RELEASE_DOCUMENT_METADATA_LIMIT_EXCEEDED");
            count += artifact.attachments().size();
            if (count > maxAttachments) throw new IllegalArgumentException("RELEASE_ATTACHMENT_COUNT_EXCEEDED");
            for (PortableAttachment attachment : artifact.attachments()) {
                validateFile(artifact.ref().key().resourceType(), attachment);
                // All individual sizes are bounded before adding, so the maximum intermediate total is small.
                bytes += attachment.sizeBytes();
                if (bytes > maxTotalBytes) throw new IllegalArgumentException("RELEASE_ATTACHMENT_TOTAL_EXCEEDED");
            }
        }
    }
}
