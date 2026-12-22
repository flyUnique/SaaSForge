package io.saasforge.iam.core.menu;

import java.time.Instant;
import java.util.Objects;

public record IamMenu(
        Long tenantId,
        Long appId,
        Long menuId,
        Long parentId,
        String menuCode,
        String menuName,
        IamMenuType menuType,
        String permissionCode,
        String routePath,
        String componentPath,
        String redirectPath,
        String icon,
        int sortNo,
        boolean visible,
        boolean keepAlive,
        String externalUrl,
        IamMenuStatus status,
        Instant createdAt,
        Instant updatedAt
) {
    public IamMenu {
        Objects.requireNonNull(appId, "appId must not be null");
        if (appId <= 0) {
            throw new IllegalArgumentException("appId must be positive");
        }
        Objects.requireNonNull(menuId, "menuId must not be null");
        if (menuCode == null || menuCode.isBlank()) {
            throw new IllegalArgumentException("menuCode must not be blank");
        }
        if (menuName == null || menuName.isBlank()) {
            throw new IllegalArgumentException("menuName must not be blank");
        }
        Objects.requireNonNull(menuType, "menuType must not be null");
        Objects.requireNonNull(status, "status must not be null");
        if (sortNo < 0) {
            throw new IllegalArgumentException("sortNo must not be negative");
        }
    }

    public IamMenu withStatus(IamMenuStatus status) {
        return new IamMenu(
                tenantId,
                appId,
                menuId,
                parentId,
                menuCode,
                menuName,
                menuType,
                permissionCode,
                routePath,
                componentPath,
                redirectPath,
                icon,
                sortNo,
                visible,
                keepAlive,
                externalUrl,
                Objects.requireNonNull(status, "status must not be null"),
                createdAt,
                updatedAt
        );
    }
}
