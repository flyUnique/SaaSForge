package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.iam.core.access.IamPermissionArea;
import io.saasforge.iam.core.menu.IamRolePermissionMenu;

import java.util.List;

public record IamRoleMenuPermissionView(IamPermissionArea area, List<IamRolePermissionMenu> menus,
        List<IamPermission> permissions, List<Long> permissionIds, String revision) {
    public IamRoleMenuPermissionView {
        menus = List.copyOf(menus);
        permissions = List.copyOf(permissions);
        permissionIds = List.copyOf(permissionIds);
    }
}
