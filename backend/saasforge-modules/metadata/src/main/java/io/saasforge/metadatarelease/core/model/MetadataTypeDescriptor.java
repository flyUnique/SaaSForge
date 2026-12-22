package io.saasforge.metadatarelease.core.model;

import java.util.Objects;
import java.util.Set;

public record MetadataTypeDescriptor(
        String resourceType,
        String localResourceType,
        Set<String> scopes,
        int portableSchemaVersion,
        String contractVersion,
        PreparationMode preparationMode,
        RollbackMode rollbackMode
) {
    public enum PreparationMode { PORTABLE_MATERIAL, NATIVE_CANDIDATE }
    public enum RollbackMode { NATIVE_GUARDED, NOT_SUPPORTED }

    public MetadataTypeDescriptor {
        resourceType = ReleaseModelRules.required(resourceType, "resourceType");
        localResourceType = ReleaseModelRules.required(localResourceType, "localResourceType");
        scopes = Set.copyOf(Objects.requireNonNull(scopes, "scopes"));
        if (scopes.isEmpty() || !Set.of("APP", "TENANT", "GLOBAL").containsAll(scopes)) {
            throw new IllegalArgumentException("RELEASE_TYPE_SCOPE_INVALID");
        }
        if (portableSchemaVersion < 1) {
            throw new IllegalArgumentException("RELEASE_TYPE_SCHEMA_INVALID");
        }
        contractVersion = ReleaseModelRules.required(contractVersion, "contractVersion");
        Objects.requireNonNull(preparationMode, "preparationMode");
        Objects.requireNonNull(rollbackMode, "rollbackMode");
    }
}
