package io.saasforge.metadatarelease.core.model;

import java.util.Objects;

public record BindingSnapshot(Long id, long revision, String logicalKey, ResolvedBinding target, String bindingDigest) {
    public BindingSnapshot {
        id = ReleaseModelRules.positive(id, "id");
        if (revision <= 0) throw new IllegalArgumentException("revision must be positive");
        logicalKey = ReleaseModelRules.identity(logicalKey, "logicalKey");
        Objects.requireNonNull(target, "target must not be null");
        bindingDigest = ReleaseModelRules.digest(bindingDigest, "bindingDigest");
    }
    public BindingValue value() { return target.value(); }
    public String targetConfigRevision() { return target.targetConfigRevision(); }
    public String targetEvidenceDigest() { return target.targetEvidenceDigest(); }
    public BindingValue.DataSource dataSource() {
        if (value() instanceof BindingValue.DataSource source) return source;
        throw new IllegalArgumentException("ENVIRONMENT_BINDING_KIND_MISMATCH");
    }
}
