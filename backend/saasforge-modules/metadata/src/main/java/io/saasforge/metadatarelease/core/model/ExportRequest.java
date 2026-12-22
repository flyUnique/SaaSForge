package io.saasforge.metadatarelease.core.model;

import java.util.Objects;

public record ExportRequest(
        ArtifactKey key,
        Long localVersionId,
        String originDomain
) {
    public ExportRequest {
        Objects.requireNonNull(key, "key must not be null");
        localVersionId = ReleaseModelRules.positive(localVersionId, "localVersionId");
        originDomain = ReleaseModelRules.required(originDomain, "originDomain");
    }
}
