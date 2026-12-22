package io.saasforge.app.iam.config;

import io.saasforge.iam.core.access.IamPermissionArea;
import io.saasforge.iam.core.menu.IamRolePermissionMenu;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class CredentialRolePermissionDirectoryTest {
    @Test
    void preservesFourIndependentConfigGrantsAndOnlyTenantAndSiteInRuntime() throws Exception {
        var catalog = new ConsoleRolePermissionConfiguration().consoleRolePermissionCatalog(new JsonMapper());
        var config = credentialAreas(catalog.menus(context("ADMIN"), IamPermissionArea.PLATFORM_CONFIG));
        assertThat(config).extracting(IamRolePermissionMenu::menuPermissionCodes).containsExactly(
                List.of("credential:record:read"), List.of("credential:app-record:read"),
                List.of("credential:platform-record:read"), List.of("external-automation:account:read"));
        assertThat(config.get(1).actionPermissionCodes()).containsExactly("credential:app-record:write",
                "credential:app-record:rotate", "credential:app-record:disable", "credential:app-record:revoke",
                "credential:app-binding:write", "credential:app-material:use");
        assertThat(config.getLast().actionPermissionCodes()).contains("external-automation:account:verify")
                .allMatch(code -> code.startsWith("external-automation:account:"));
        for (String tenant : List.of("PLATFORM", "ORGANIZATION")) {
            assertThat(credentialAreas(catalog.menus(context(tenant), IamPermissionArea.BUSINESS)))
                    .extracting(IamRolePermissionMenu::menuPermissionCodes).containsExactly(
                            List.of("credential:record:read"), List.of("external-automation:account:read"));
        }
    }

    private static List<IamRolePermissionMenu> credentialAreas(List<IamRolePermissionMenu> menus) {
        return menus.stream().filter(menu -> menu.menuKey().endsWith("-credentials")
                || menu.menuKey().equals("external-site-accounts")).toList();
    }

    private static SecurityContext context(String tenantType) {
        return new SecurityContext(new TenantContext(20L, "fixture", tenantType, "Fixture", 0L),
                new AppContext(11L, "fixture-app", "Fixture App", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 101L, "Fixture Operator", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "test");
    }
}
