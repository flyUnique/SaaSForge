package io.saasforge.metadatarelease.core.model;

public record EnvironmentRequirement(
        String logicalKey,
        String kind,
        String contractJson,
        String contractDigest
) {
    public EnvironmentRequirement {
        logicalKey = ReleaseModelRules.required(logicalKey, "logicalKey");
        kind = ReleaseModelRules.required(kind, "kind");
        contractJson = ReleaseModelRules.required(contractJson, "contractJson");
        contractDigest = ReleaseModelRules.digest(contractDigest, "contractDigest");
    }
}
