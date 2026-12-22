package io.saasforge.iam.port;

import io.saasforge.iam.core.access.IamPermissionArea;
import io.saasforge.iam.core.menu.IamRolePermissionMenu;
import io.saasforge.security.SecurityContext;

import java.util.List;

public interface IamRolePermissionCatalog {
    List<IamRolePermissionMenu> menus(SecurityContext context, IamPermissionArea area);
}
