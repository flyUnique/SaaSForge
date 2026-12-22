package io.saasforge.iam.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Objects;

/** Native IAM authorization for metadata ownership. Temporary profiles are checks, never replacement caller contexts. */
public final class MetadataOwnerAuthorizationService implements MetadataOwnerAuthorizationPort {
    private final IamAuthenticationService authentication;
    private final IamAppRepository apps;
    private final io.saasforge.iam.port.IamAccessRepository permissions;

    public MetadataOwnerAuthorizationService(IamAuthenticationService authentication,IamAppRepository apps, io.saasforge.iam.port.IamAccessRepository permissions) {
        this.authentication = Objects.requireNonNull(authentication,"authentication");
        this.apps = Objects.requireNonNull(apps,"apps");
        this.permissions = Objects.requireNonNull(permissions,"permissions");
    }

    @Override public Authorization requireAllowed(SecurityContext original,NativeMetadataOwner owner,String permission) {
        var profiles = authorize(original, owner, permission);
        var tenantCode = owner.scope() == MetadataScope.TENANT ? profiles.target().tenantContext().tenantCode() : null;
        return new Authorization(owner, tenantCode, profiles.current().isSuperAdmin());
    }

    private AuthorizedProfiles authorize(SecurityContext original, NativeMetadataOwner owner, String permission) {
        Objects.requireNonNull(original,"original"); Objects.requireNonNull(owner,"owner");
        if (permission == null || !permission.matches("[A-Za-z0-9:._-]{1,128}")
                || original.actor().actorType() != PrincipalType.SYS_USER || !original.hasPermission(permission)
                || (owner.appId() != null && !owner.appId().equals(original.appId()))) throw denied();
        boolean activeApp = apps.findByIds(List.of(original.appId())).stream().anyMatch(app -> app.appId().equals(original.appId())
                && app.appCode().equals(original.appCode()) && app.status().equals("ACTIVE"));
        if (!activeApp) throw denied();
        var action = permissions.findPermissionForMetadataOwner(
                owner.scope(),
                owner.appId(), owner.tenantId(), permission).orElseThrow(MetadataOwnerAuthorizationService::denied);
        if (action.status() != io.saasforge.iam.core.access.IamPermissionStatus.ACTIVE
                || action.permissionType() != io.saasforge.iam.core.access.IamPermissionType.API) throw denied();
        var current = authentication.createSecurityContext(original.actor().actorId(),original.tenantId(),original.appContext());
        if (!current.hasPermission(permission)) throw denied();
        var target = current;
        if (owner.scope().equals(MetadataScope.GLOBAL)) {
            if (!original.isSuperAdmin() || !current.isSuperAdmin()) throw denied();
        } else if (owner.scope() == MetadataScope.TENANT && !owner.tenantId().equals(original.tenantId())) {
            target = authentication.createSecurityContext(original.actor().actorId(),owner.tenantId(),original.appContext());
            if (!target.hasPermission(permission)) throw denied();
        }
        return new AuthorizedProfiles(current, target);
    }

    @Override public boolean hasDataScope(SecurityContext original, NativeMetadataOwner owner, String resourceCode,
            io.saasforge.security.DataScopeType type) {
        if (resourceCode == null || resourceCode.isBlank() || resourceCode.length() > 128 || type == null) throw denied();
        return authorize(original, owner, "iam:role:read").target().hasDataScope(resourceCode, type);
    }

    private record AuthorizedProfiles(SecurityContext current, SecurityContext target) {}

    private static IllegalArgumentException denied() { return new IllegalArgumentException("METADATA_OWNER_ACCESS_DENIED"); }
}
