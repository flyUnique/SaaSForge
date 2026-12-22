package io.saasforge.metadatarelease.core.model;

import java.util.Comparator;
import java.util.Objects;

public record ArtifactRef(
        ArtifactKey key,
        String originDomain,
        String version,
        String portableDigest
) {
    public static final Comparator<ArtifactRef> IDENTITY_COMPARATOR = Comparator
            .comparing((ArtifactRef value) -> value.key().resourceType())
            .thenComparing(value -> value.key().metadataScope())
            .thenComparing(value -> value.key().appCode(), Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(value -> value.key().tenantCode(), Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(value -> value.key().resourceCode())
            .thenComparing(ArtifactRef::originDomain)
            .thenComparing(ArtifactRef::version)
            .thenComparing(ArtifactRef::portableDigest);

    public ArtifactRef {
        Objects.requireNonNull(key, "key must not be null");
        originDomain = ReleaseModelRules.identity(originDomain, "originDomain");
        version = ReleaseModelRules.identity(version, "version");
        portableDigest = ReleaseModelRules.digest(portableDigest, "portableDigest");
    }

    public String versionIdentity() {
        return String.join("\u001f",
                key.resourceType(),
                key.metadataScope(),
                key.appCode() == null ? "" : key.appCode(),
                key.tenantCode() == null ? "" : key.tenantCode(),
                key.resourceCode(),
                originDomain,
                version);
    }
}
