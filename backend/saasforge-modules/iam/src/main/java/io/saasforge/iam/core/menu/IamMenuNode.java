package io.saasforge.iam.core.menu;

import java.util.List;
import java.util.Objects;

public record IamMenuNode(
        String menuCode,
        String menuName,
        IamMenuType menuType,
        String permissionCode,
        String routePath,
        String componentPath,
        String redirectPath,
        String icon,
        int sortNo,
        boolean keepAlive,
        String externalUrl,
        List<IamMenuNode> children
) {
    public IamMenuNode {
        if (menuCode == null || menuCode.isBlank()) {
            throw new IllegalArgumentException("menuCode must not be blank");
        }
        if (menuName == null || menuName.isBlank()) {
            throw new IllegalArgumentException("menuName must not be blank");
        }
        Objects.requireNonNull(menuType, "menuType must not be null");
        children = List.copyOf(Objects.requireNonNull(children, "children must not be null"));
    }

    public static IamMenuNode from(IamMenu menu, List<IamMenuNode> children) {
        return new IamMenuNode(
                menu.menuCode(),
                menu.menuName(),
                menu.menuType(),
                menu.permissionCode(),
                menu.routePath(),
                menu.componentPath(),
                menu.redirectPath(),
                menu.icon(),
                menu.sortNo(),
                menu.keepAlive(),
                menu.externalUrl(),
                children
        );
    }
}
