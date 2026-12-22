package io.saasforge.metadatachange.core;

public record MetadataSnapshot(int schemaVersion, String canonicalJson, String digest) {
    public MetadataSnapshot {
        if (schemaVersion < 1 || canonicalJson == null || digest == null || !digest.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("Invalid metadata snapshot");
        }
    }
}
