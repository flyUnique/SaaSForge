package io.saasforge.metadatarelease.core;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.metadatarelease.core.model.PortableAttachment;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

public final class ReleaseAttachmentStreams {
    private ReleaseAttachmentStreams() { }

    /** The caller owns the stream. Read at most the declared size plus one before any file write. */
    public static byte[] readExact(InputStream input, PortableAttachment expected, int maxBytes) {
        Objects.requireNonNull(input, "input must not be null");
        Objects.requireNonNull(expected, "expected must not be null");
        if (maxBytes < 1 || maxBytes > ReleaseAttachmentLimits.MAX_TOTAL_BYTES || expected.sizeBytes() > maxBytes)
            throw new IllegalArgumentException("RELEASE_ATTACHMENT_FILE_LIMIT_EXCEEDED");
        try {
            byte[] bytes = input.readNBytes(Math.toIntExact(expected.sizeBytes()) + 1);
            if (bytes.length != expected.sizeBytes()) throw new IllegalArgumentException("RELEASE_ATTACHMENT_SIZE_MISMATCH");
            if (!Sha256Digests.bytes(bytes).equals(expected.checksumSha256()))
                throw new IllegalArgumentException("RELEASE_ATTACHMENT_CHECKSUM_MISMATCH");
            return bytes;
        } catch (IOException failure) {
            // Provider errors can include signed URLs or headers; do not retain them in public failures.
            throw new IllegalStateException("RELEASE_ATTACHMENT_CONTENT_UNAVAILABLE");
        }
    }
}
