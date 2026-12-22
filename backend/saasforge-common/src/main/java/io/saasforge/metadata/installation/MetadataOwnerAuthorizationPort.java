package io.saasforge.metadata.installation;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.security.SecurityContext;

/** Rechecks the caller's native rights for an explicit metadata owner without replacing their session or audit context. */
public interface MetadataOwnerAuthorizationPort {
    Authorization requireAllowed(SecurityContext original,NativeMetadataOwner owner,String permission);

    boolean hasDataScope(SecurityContext original, NativeMetadataOwner owner, String resourceCode,
            io.saasforge.security.DataScopeType type);

    record Authorization(NativeMetadataOwner owner, String tenantCode, boolean superAdministrator) {
        public Authorization {
            java.util.Objects.requireNonNull(owner, "owner");
            if (owner.scope().equals(MetadataScope.TENANT)) {
                if (tenantCode == null || tenantCode.isBlank() || !tenantCode.equals(tenantCode.trim()))
                    throw new IllegalArgumentException("METADATA_OWNER_TENANT_CODE_REQUIRED");
            } else if (tenantCode != null) throw new IllegalArgumentException("METADATA_OWNER_TENANT_CODE_FORBIDDEN");
        }
    }
}
