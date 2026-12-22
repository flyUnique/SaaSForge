package io.saasforge.metadatarelease.core.model;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;

/** Portable content identity. Source file IDs, storage locations and authorization never enter the manifest. */
public record PortableAttachment(String logicalKey, String purpose, String filename, String contentType,
        @JsonSerialize(using = ToStringSerializer.class) long sizeBytes, String checksumSha256) {
    public PortableAttachment {
        if (logicalKey == null || !logicalKey.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}"))
            throw new IllegalArgumentException("RELEASE_ATTACHMENT_LOGICAL_KEY_INVALID");
        if (purpose == null || !purpose.matches("[A-Z][A-Z0-9_]{0,63}"))
            throw new IllegalArgumentException("RELEASE_ATTACHMENT_PURPOSE_INVALID");
        filename = ReleaseModelRules.identity(filename, "filename");
        if (filename.contains("/") || filename.contains("\\") || filename.equals(".") || filename.equals(".."))
            throw new IllegalArgumentException("RELEASE_ATTACHMENT_FILENAME_INVALID");
        if (contentType == null || !contentType.matches("[a-z0-9][a-z0-9!#$&^_.+-]*/[a-z0-9][a-z0-9!#$&^_.+-]*") || contentType.length() > 256)
            throw new IllegalArgumentException("RELEASE_ATTACHMENT_CONTENT_TYPE_INVALID");
        if (sizeBytes < 0) throw new IllegalArgumentException("RELEASE_ATTACHMENT_SIZE_INVALID");
        checksumSha256 = ReleaseModelRules.digest(checksumSha256, "checksumSha256");
    }
}
