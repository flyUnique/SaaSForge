package io.saasforge.metadatarelease.core.model;

public record CapabilityRequirement(
        String kind,
        String code,
        String contractVersion,
        String contractDigest
) {
    public CapabilityRequirement {
        kind = ReleaseModelRules.required(kind, "kind");
        code = ReleaseModelRules.required(code, "code");
        contractVersion = ReleaseModelRules.required(contractVersion, "contractVersion");
        contractDigest = ReleaseModelRules.digest(contractDigest, "contractDigest");
    }
}
