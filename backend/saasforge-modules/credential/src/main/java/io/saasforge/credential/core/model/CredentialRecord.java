package io.saasforge.credential.core.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.time.Instant;
import java.util.Objects;

/** Public configuration only: neither plaintext nor encrypted material is part of this contract. */
public record CredentialRecord(Long id, CredentialScope scope, String code, String name, CredentialKind kind,
        CredentialStatus status, long currentVersion, long policyGeneration, long versionNo, Instant expiresAt,
        MetadataMaintenanceActor createdBy, Instant createdAt, MetadataMaintenanceActor updatedBy, Instant updatedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) CredentialMaterial.CloudVendor cloudVendor) {
    public CredentialRecord(Long id, CredentialScope scope, String code, String name, CredentialKind kind,
            CredentialStatus status, long currentVersion, long policyGeneration, long versionNo, Instant expiresAt,
            MetadataMaintenanceActor createdBy, Instant createdAt, MetadataMaintenanceActor updatedBy, Instant updatedAt) {
        this(id, scope, code, name, kind, status, currentVersion, policyGeneration, versionNo, expiresAt,
                createdBy, createdAt, updatedBy, updatedAt, null);
    }

    public CredentialRecord {
        CredentialValues.id(id);
        Objects.requireNonNull(scope, "scope");
        if (code == null || !code.matches("[a-z0-9][a-z0-9._-]{0,127}")) {
            throw new IllegalArgumentException("CREDENTIAL_CODE_INVALID");
        }
        CredentialValues.text(name, 128);
        Objects.requireNonNull(kind, "kind");
        if ((kind == CredentialKind.CLOUD_ACCESS_KEY) != (cloudVendor != null)) {
            throw new IllegalArgumentException("CREDENTIAL_CLOUD_VENDOR_INVALID");
        }
        Objects.requireNonNull(status, "status");
        CredentialValues.positiveVersion(currentVersion);
        CredentialValues.positiveVersion(policyGeneration);
        if (versionNo < 0) throw new IllegalArgumentException("CREDENTIAL_CAS_INVALID");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedBy, "updatedBy");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (updatedAt.isBefore(createdAt)) throw new IllegalArgumentException("CREDENTIAL_TIME_INVALID");
    }

    public CredentialRecord rename(String value, MetadataMaintenanceActor actor, Instant at) {
        return new CredentialRecord(id, scope, code, value, kind, status, currentVersion, policyGeneration,
                Math.addExact(versionNo, 1), expiresAt, createdBy, createdAt, actor, at, cloudVendor);
    }

    public CredentialRecord rotated(Instant expiry, MetadataMaintenanceActor actor, Instant at) {
        return new CredentialRecord(id, scope, code, name, kind, status, Math.addExact(currentVersion, 1),
                policyGeneration, Math.addExact(versionNo, 1), expiry, createdBy, createdAt, actor, at, cloudVendor);
    }

    public CredentialRecord withStatus(CredentialStatus value, MetadataMaintenanceActor actor, Instant at) {
        return new CredentialRecord(id, scope, code, name, kind, value, currentVersion, policyGeneration,
                Math.addExact(versionNo, 1), expiresAt, createdBy, createdAt, actor, at, cloudVendor);
    }
}
