package io.saasforge.iam.application;

import io.saasforge.metadata.installation.NativeMetadataOwner;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Exact native definitions for target bindings, distinct from effective user permission grants. */
public interface IamPermissionBindingCatalog {
    Optional<Definition> findExact(NativeMetadataOwner owner, String code);
    /** A null tenant selects only APP and explicit GLOBAL definitions; it never supplies a default tenant. */
    List<Definition> pageVisible(Long appId, Long tenantId, int offset, int limit, String search);

    record Definition(NativeMetadataOwner owner, Long id, String code, String name, String resourceCode,
            String actionCode, String permissionType, String status, boolean apiKeyEnabled,
            String apiKeyRiskLevel, Instant updatedAt) { }
}
