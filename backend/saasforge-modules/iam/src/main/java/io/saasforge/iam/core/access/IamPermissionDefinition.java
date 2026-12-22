package io.saasforge.iam.core.access;

import io.saasforge.security.PermissionCode;

import java.util.Objects;

/** Shared invariants for authoring and loading permission catalog entries. */
public final class IamPermissionDefinition {
    private IamPermissionDefinition() { }

    public static void requireValid(String code, IamPermissionType type, String resource, String action,
                                    boolean apiKeyEnabled) {
        var identity = PermissionCode.parse(code);
        Objects.requireNonNull(type, "permissionType must not be null");
        if (!identity.resourceCode().equals(resource) || !identity.action().equals(action)) {
            throw new IllegalArgumentException("permission resource and action must match its canonical code");
        }
        if (identity.wildcard() && type != IamPermissionType.MENU) {
            throw new IllegalArgumentException("resource-wide permissions must use MENU type");
        }
        if (apiKeyEnabled && type != IamPermissionType.API) {
            throw new IllegalArgumentException("only API action permissions can opt into API Key access");
        }
    }
}
