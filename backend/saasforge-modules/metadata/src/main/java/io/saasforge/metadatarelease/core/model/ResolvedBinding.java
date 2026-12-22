package io.saasforge.metadatarelease.core.model;

import java.util.Objects;

public record ResolvedBinding(BindingValue value, String targetConfigRevision, String targetEvidenceDigest) {
    public ResolvedBinding {
        Objects.requireNonNull(value, "value must not be null");
        targetConfigRevision = ReleaseModelRules.identity(targetConfigRevision, "targetConfigRevision");
        targetEvidenceDigest = ReleaseModelRules.digest(targetEvidenceDigest, "targetEvidenceDigest");
    }
}
