package io.saasforge.iam.application;

import io.saasforge.iam.core.menu.IamMenu;
import io.saasforge.iam.core.menu.IamMenuAccess;
import io.saasforge.iam.core.menu.IamMenuNode;
import io.saasforge.iam.core.menu.IamMenuRoute;
import io.saasforge.iam.core.menu.IamMenuStatus;
import io.saasforge.iam.core.menu.IamMenuType;
import io.saasforge.iam.port.IamMenuRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class IamMenuServiceTest {

    private static final Long APP_ID = 2L;
    private static final Long TENANT_ID = 1L;

    @Test
    void buildsVisibleMenuTreeAndRoutesFromPermissions() {
        IamMenuService service = new IamMenuService(new FixedMenuRepository(List.of(
                menu(APP_ID, null, 5001L, null, "menu:business", "业务中心", IamMenuType.DIRECTORY, null, null, null, true, 10),
                menu(APP_ID, null, 5002L, 5001L, "menu:billing", "账单回单", IamMenuType.MENU, "menu:billing", "/billing/payment-proofs", "billing/payment-proof-list", true, 20),
                menu(APP_ID, null, 5003L, 5002L, "menu:billing-detail", "回单详情", IamMenuType.MENU, "menu:billing", "/billing/payment-proofs/:id", "billing/payment-proof-detail", false, 21),
                menu(APP_ID, null, 5004L, 5001L, "menu:compliance", "KYC 审核", IamMenuType.MENU, "menu:compliance", "/compliance/kyc-records", "compliance/kyc-list", true, 30),
                menu(APP_ID, null, 5005L, 5001L, "menu:disabled", "停用菜单", IamMenuType.MENU, "menu:disabled", "/disabled", "disabled/index", true, 40)
                        .withStatus(IamMenuStatus.DISABLED)
        )));

        IamMenuAccess access = service.buildAvailableMenus(APP_ID, TENANT_ID, Set.of("menu:billing"));

        assertThat(access.menus()).extracting(IamMenuNode::menuCode).containsExactly("menu:business");
        assertThat(access.menus().getFirst().children()).extracting(IamMenuNode::menuCode).containsExactly("menu:billing");
        assertThat(access.routes()).extracting(IamMenuRoute::routePath)
                .containsExactly("/billing/payment-proofs", "/billing/payment-proofs/:id");
    }

    @Test
    void tenantMenuOverridesGlobalMenuWithSameCode() {
        IamMenuService service = new IamMenuService(new FixedMenuRepository(List.of(
                menu(APP_ID, null, 5101L, null, "menu:business", "业务中心", IamMenuType.DIRECTORY, null, null, null, true, 10),
                menu(APP_ID, null, 5102L, 5101L, "menu:billing", "账单回单", IamMenuType.MENU, "menu:billing", "/billing/payment-proofs", "billing/payment-proof-list", true, 20),
                menu(APP_ID, 1L, 5201L, null, "menu:business", "租户业务中心", IamMenuType.DIRECTORY, null, null, null, true, 10),
                menu(APP_ID, 1L, 5202L, 5201L, "menu:billing", "租户账单", IamMenuType.MENU, "menu:billing", "/tenant/billing", "billing/tenant-payment-proof-list", true, 20),
                menu(APP_ID, 2L, 5302L, 5201L, "menu:billing", "其他租户账单", IamMenuType.MENU, "menu:billing", "/other/billing", "billing/other", true, 20)
        )));

        IamMenuAccess access = service.buildAvailableMenus(APP_ID, TENANT_ID, Set.of("menu:billing"));

        assertThat(access.menus()).extracting(IamMenuNode::menuName).containsExactly("租户业务中心");
        assertThat(access.menus().getFirst().children()).extracting(IamMenuNode::menuName).containsExactly("租户账单");
        assertThat(access.routes()).extracting(IamMenuRoute::routePath).containsExactly("/tenant/billing");
    }

    @Test
    void buildsMenusOnlyForRequestedApp() {
        IamMenuService service = new IamMenuService(new FixedMenuRepository(List.of(
                menu(1L, null, 5101L, null, "menu:business", "Platform Console 业务中心", IamMenuType.DIRECTORY, null, null, null, true, 10),
                menu(1L, null, 5102L, 5101L, "menu:billing", "Platform Console 账单", IamMenuType.MENU, "menu:billing", "/platform/billing", "billing/platform", true, 20),
                menu(APP_ID, null, 5201L, null, "menu:business", "Secondary App 业务中心", IamMenuType.DIRECTORY, null, null, null, true, 10),
                menu(APP_ID, null, 5202L, 5201L, "menu:billing", "Secondary App 账单", IamMenuType.MENU, "menu:billing", "/app-b/billing", "billing/app-b", true, 20)
        )));

        IamMenuAccess access = service.buildAvailableMenus(APP_ID, TENANT_ID, Set.of("menu:billing"));

        assertThat(access.menus()).extracting(IamMenuNode::menuName).containsExactly("Secondary App 业务中心");
        assertThat(access.routes()).extracting(IamMenuRoute::routePath).containsExactly("/app-b/billing");
    }

    private static IamMenu menu(
            Long appId,
            Long tenantId,
            Long id,
            Long parentId,
            String menuCode,
            String menuName,
            IamMenuType type,
            String permissionCode,
            String routePath,
            String componentPath,
            boolean visible,
            int sortNo
    ) {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return new IamMenu(
                tenantId,
                appId,
                id,
                parentId,
                menuCode,
                menuName,
                type,
                permissionCode,
                routePath,
                componentPath,
                null,
                "receipt",
                sortNo,
                visible,
                true,
                null,
                IamMenuStatus.ACTIVE,
                now,
                now
        );
    }

    private record FixedMenuRepository(List<IamMenu> menus) implements IamMenuRepository {
        @Override
        public void save(IamMenu menu) {
        }

        @Override
        public List<IamMenu> findActiveMenus(Long appId, Long tenantId) {
            return menus.stream()
                    .filter(menu -> menu.appId().equals(appId))
                    .filter(menu -> menu.tenantId() == null || menu.tenantId().equals(tenantId))
                    .filter(menu -> menu.status() == IamMenuStatus.ACTIVE)
                    .toList();
        }
    }
}
