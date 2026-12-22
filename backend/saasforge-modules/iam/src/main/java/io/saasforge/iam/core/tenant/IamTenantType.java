package io.saasforge.iam.core.tenant;

public enum IamTenantType {
    ADMIN,
    PLATFORM,
    ORGANIZATION;

    public boolean canManageMultipleTenants() {
        return this == ADMIN;
    }
}
