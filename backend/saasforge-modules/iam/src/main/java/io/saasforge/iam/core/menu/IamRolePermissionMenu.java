package io.saasforge.iam.core.menu;

import java.util.List;
import java.util.Objects;

public record IamRolePermissionMenu(String directoryName, String menuKey, String menuName,
        List<String> menuPermissionCodes, List<String> actionPermissionCodes, List<IamRolePermissionMenu> children) {
    public IamRolePermissionMenu {
        Objects.requireNonNull(directoryName, "directoryName");
        Objects.requireNonNull(menuKey, "menuKey");
        Objects.requireNonNull(menuName, "menuName");
        menuPermissionCodes = List.copyOf(menuPermissionCodes);
        actionPermissionCodes = List.copyOf(actionPermissionCodes);
        children = List.copyOf(children);
    }
}
