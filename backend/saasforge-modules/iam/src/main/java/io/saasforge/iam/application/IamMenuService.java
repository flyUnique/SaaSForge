package io.saasforge.iam.application;

import io.saasforge.iam.core.menu.IamMenu;
import io.saasforge.iam.core.menu.IamMenuAccess;
import io.saasforge.iam.core.menu.IamMenuNode;
import io.saasforge.iam.core.menu.IamMenuRoute;
import io.saasforge.iam.core.menu.IamMenuStatus;
import io.saasforge.iam.core.menu.IamMenuType;
import io.saasforge.iam.port.IamMenuRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public class IamMenuService {

    private static final Logger log = LoggerFactory.getLogger(IamMenuService.class);

    private final IamMenuRepository menuRepository;

    public IamMenuService(IamMenuRepository menuRepository) {
        this.menuRepository = Objects.requireNonNull(menuRepository, "menuRepository must not be null");
    }

    public IamMenuAccess buildAvailableMenus(Long appId, Long tenantId, Set<String> permissionCodes) {
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Set<String> permissions = Set.copyOf(Objects.requireNonNull(permissionCodes, "permissionCodes must not be null"));
        List<IamMenu> availableMenus = resolveTenantOverrides(menuRepository.findActiveMenus(appId, tenantId)).stream()
                .filter(menu -> menu.status() == IamMenuStatus.ACTIVE)
                .filter(menu -> canAccess(menu, permissions))
                .sorted(menuComparator())
                .toList();
        Map<Long, List<IamMenu>> childrenByParentId = availableMenus.stream()
                .filter(menu -> menu.parentId() != null)
                .collect(Collectors.groupingBy(IamMenu::parentId));

        List<IamMenuNode> menus = availableMenus.stream()
                .filter(menu -> menu.parentId() == null)
                .map(menu -> toVisibleNode(menu, childrenByParentId))
                .filter(Objects::nonNull)
                .toList();
        List<IamMenuRoute> routes = availableMenus.stream()
                .filter(menu -> menu.menuType() == IamMenuType.MENU)
                .filter(menu -> hasText(menu.routePath()) && hasText(menu.componentPath()))
                .map(IamMenuRoute::from)
                .toList();
        log.info("iamMenusBuilt appId={} tenantId={} permissionCount={} availableMenuCount={} visibleRootCount={} routeCount={}",
                appId, tenantId, permissions.size(), availableMenus.size(), menus.size(), routes.size());
        return new IamMenuAccess(menus, routes);
    }

    private static List<IamMenu> resolveTenantOverrides(List<IamMenu> menus) {
        Map<String, IamMenu> resolvedByCode = menus.stream()
                .sorted(Comparator.comparing(IamMenuService::tenantSpecific).thenComparing(IamMenu::menuCode))
                .collect(Collectors.toMap(
                        IamMenu::menuCode,
                        menu -> menu,
                        (globalMenu, tenantMenu) -> tenantSpecific(tenantMenu) ? tenantMenu : globalMenu,
                        java.util.LinkedHashMap::new
                ));
        return new ArrayList<>(resolvedByCode.values());
    }

    private static boolean tenantSpecific(IamMenu menu) {
        return menu.tenantId() != null;
    }

    private static IamMenuNode toVisibleNode(IamMenu menu, Map<Long, List<IamMenu>> childrenByParentId) {
        List<IamMenuNode> children = childrenByParentId.getOrDefault(menu.menuId(), List.of()).stream()
                .sorted(menuComparator())
                .map(child -> toVisibleNode(child, childrenByParentId))
                .filter(Objects::nonNull)
                .toList();
        if (menu.menuType() == IamMenuType.DIRECTORY && children.isEmpty()) {
            return null;
        }
        if (!menu.visible()) {
            return null;
        }
        return IamMenuNode.from(menu, new ArrayList<>(children));
    }

    private static boolean canAccess(IamMenu menu, Set<String> permissions) {
        if (!hasText(menu.permissionCode())) {
            return menu.menuType() == IamMenuType.DIRECTORY;
        }
        return permissions.contains(menu.permissionCode());
    }

    private static Comparator<IamMenu> menuComparator() {
        return Comparator.comparingInt(IamMenu::sortNo).thenComparing(IamMenu::menuCode);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
