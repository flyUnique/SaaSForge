package io.saasforge.metadatarelease.core.model;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;

import java.util.Objects;

/** Target native file identity; storage keys and access URLs never enter the release contract. */
public record TargetFileReference(@JsonSerialize(using = ToStringSerializer.class) Long fileId, String fileCode,
        @JsonSerialize(using = ToStringSerializer.class) Long tenantId,
        @JsonSerialize(using = ToStringSerializer.class) Long sourceAppId, PortableAttachment descriptor) {
    public TargetFileReference {
        fileId = ReleaseModelRules.positive(fileId, "fileId");
        tenantId = ReleaseModelRules.positive(tenantId, "tenantId");
        sourceAppId = ReleaseModelRules.positive(sourceAppId, "sourceAppId");
        fileCode = ReleaseModelRules.identity(fileCode, "fileCode");
        Objects.requireNonNull(descriptor, "descriptor");
    }
}
