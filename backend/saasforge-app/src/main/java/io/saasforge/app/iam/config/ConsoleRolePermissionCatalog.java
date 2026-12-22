package io.saasforge.app.iam.config;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.core.access.IamPermissionArea;
import io.saasforge.iam.core.menu.IamRolePermissionMenu;
import io.saasforge.iam.port.IamRolePermissionCatalog;
import io.saasforge.security.SecurityContext;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Console policy belongs to the host; the IAM module only consumes its catalog port. */
public final class ConsoleRolePermissionCatalog implements IamRolePermissionCatalog {
    private final JsonNode catalog;

    public ConsoleRolePermissionCatalog(JsonNode catalog) {
        this.catalog = Objects.requireNonNull(catalog);
        if (!catalog.path("businessMenus").isArray() || !catalog.path("platformMenus").isArray()
                || !catalog.path("accountSecurity").isObject()) {
            throw new IllegalArgumentException("invalid console menu catalog");
        }
    }

    @Override
    public List<IamRolePermissionMenu> menus(SecurityContext context, IamPermissionArea area) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(area, "area");
        String tenantType = context.tenantContext().tenantType();
        boolean configuration = area == IamPermissionArea.PLATFORM_CONFIG;
        if (configuration && !"ADMIN".equals(tenantType)) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "IAM_MENU_AREA_FORBIDDEN", "platform configuration requires an ADMIN tenant");
        }
        List<IamRolePermissionMenu> result = new ArrayList<>();
        if (!configuration) {
            for (JsonNode menu : catalog.path("businessMenus")) result.add(toMenu(menu, text(menu, "group")));
        }
        String target = configuration ? "PLATFORM_CONFIG" : "RUNTIME_CENTER";
        for (JsonNode menu : catalog.path("platformMenus")) {
            List<String> areas = strings(menu.path("consoleAreas"));
            if (areas.isEmpty()) areas = List.of(text(menu, "consoleArea"));
            List<String> allowedTenants = strings(menu.path("allowedTenantTypes"));
            boolean allowed = allowedTenants.isEmpty() ? configuration == "ADMIN".equals(tenantType) : allowedTenants.contains(tenantType);
            if (areas.contains(target) && allowed) result.add(toMenu(menu, text(menu, "group")));
        }
        if (configuration) {
            JsonNode employeeRoles = null;
            for (JsonNode menu : catalog.path("businessMenus")) {
                if ("rbac".equals(text(menu, "key"))) employeeRoles = menu;
            }
            if (employeeRoles == null) throw new IllegalStateException("shared employee-role menu is missing");
            result.add(toMenu(employeeRoles, "系统管理"));
        }
        result.add(toMenu(catalog.path("accountSecurity"), "系统与权限"));
        return List.copyOf(result);
    }

    private static IamRolePermissionMenu toMenu(JsonNode menu, String directory) {
        List<IamRolePermissionMenu> children = new ArrayList<>();
        for (JsonNode child : menu.path("children")) children.add(toMenu(child, directory));
        List<String> permissions = strings(menu.path("requiredPermissions"));
        if (permissions.isEmpty() && menu.hasNonNull("permissionCode")) permissions = List.of(text(menu, "permissionCode"));
        return new IamRolePermissionMenu(directory, text(menu, "key"), text(menu, "label"),
                children.isEmpty() ? permissions : List.of(), strings(menu.path("actionPermissionCodes")), children);
    }

    private static List<String> strings(JsonNode node) {
        if (node.isMissingNode() || node.isNull()) return List.of();
        if (!node.isArray()) throw new IllegalArgumentException("menu list must be an array");
        List<String> result = new ArrayList<>();
        for (JsonNode value : node) {
            if (!value.isString() || value.asString().isBlank()) throw new IllegalArgumentException("menu list requires text");
            result.add(value.asString());
        }
        return List.copyOf(result);
    }

    private static String text(JsonNode node, String name) {
        JsonNode value = node.path(name);
        if (!value.isString() || value.asString().isBlank()) throw new IllegalArgumentException("missing menu property: " + name);
        return value.asString();
    }
}
