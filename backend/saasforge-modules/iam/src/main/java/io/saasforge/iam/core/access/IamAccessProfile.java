package io.saasforge.iam.core.access;

import io.saasforge.iam.core.user.IamUser;
import io.saasforge.security.SecurityRoles;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record IamAccessProfile(
        IamUser user,
        Set<String> roleCodes,
        Set<String> permissionCodes,
        List<IamDataScopeGrant> dataScopes,
        Long primaryOrgId,
        Set<Long> orgIds,
        Set<Long> positionIds
) {
    public IamAccessProfile(
            IamUser user,
            Set<String> roleCodes,
            Set<String> permissionCodes,
            List<IamDataScopeGrant> dataScopes
    ) {
        this(user, roleCodes, permissionCodes, dataScopes, null, Set.of(), Set.of());
    }

    public IamAccessProfile {
        Objects.requireNonNull(user, "user must not be null");
        roleCodes = immutableOrderedSet(roleCodes, "roleCodes must not be null");
        permissionCodes = effectivePermissionCodes(permissionCodes, roleCodes);
        dataScopes = List.copyOf(Objects.requireNonNull(dataScopes, "dataScopes must not be null"));
        orgIds = immutableOrderedSet(orgIds, "orgIds must not be null");
        positionIds = immutableOrderedSet(positionIds, "positionIds must not be null");
    }

    public static IamAccessProfile empty(IamUser user) {
        return new IamAccessProfile(user, Set.of(), Set.of(), List.of(), null, Set.of(), Set.of());
    }

    private static <T> Set<T> immutableOrderedSet(Set<T> values, String message) {
        return Collections.unmodifiableSet(new LinkedHashSet<>(Objects.requireNonNull(values, message)));
    }

    private static Set<String> effectivePermissionCodes(Set<String> permissionCodes, Set<String> roleCodes) {
        LinkedHashSet<String> ordered = new LinkedHashSet<>();
        if (roleCodes.contains(SecurityRoles.SUPER_ADMIN)) {
            ordered.add("*");
        }
        ordered.addAll(Objects.requireNonNull(permissionCodes, "permissionCodes must not be null"));
        return Collections.unmodifiableSet(ordered);
    }
}
