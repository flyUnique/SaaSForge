package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamPermissionArea;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.core.access.IamPermissionType;
import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.access.IamRolePermissionGrant;
import io.saasforge.iam.core.access.IamRoleStatus;
import io.saasforge.iam.core.menu.IamRolePermissionMenu;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamAccessInvalidationPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityPrincipal;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class IamRoleMenuPermissionServiceTest {
    private static final Instant NOW = Instant.parse("2026-10-16T00:00:00Z");
    private final IamAccessRepository repository = mock(IamAccessRepository.class);
    private final Map<Long, IamRolePermissionGrant> grants = new LinkedHashMap<>();
    private final List<String> events = new ArrayList<>();
    private IamRoleMenuPermissionService service;

    @BeforeEach void setup() {
        when(repository.lockRoleById(1L, 100L)).thenAnswer(call -> { events.add("lock"); return Optional.of(role()); });
        when(repository.findRoleById(1L, 100L)).thenReturn(Optional.of(role()));
        when(repository.findPermissions(1L, 1L, null)).thenReturn(List.of(permission(11L, "business:item:read", true),
                permission(12L, "shared:item:read", true), permission(13L, "config:item:read", true),
                permission(14L, "business:item:disabled", false)));
        when(repository.findPermissions(1L, 2L, null)).thenReturn(List.of(permission(21L, "business:item:read", true)));
        when(repository.findRolePermissionIds(1L, 100L)).thenAnswer(call -> new ArrayList<>(grants.keySet()));
        doAnswer(call -> { events.add("remove"); List<Long> ids = call.getArgument(2); ids.forEach(grants::remove); return null; })
                .when(repository).removeRolePermissions(eq(1L), eq(100L), any());
        when(repository.addRolePermissions(any())).thenAnswer(call -> {
            events.add("add"); List<IamRolePermissionGrant> rows = call.getArgument(0);
            rows.forEach(row -> grants.put(row.permissionId(), row)); return rows;
        });
        IamAccessInvalidationPort invalidation = mock(IamAccessInvalidationPort.class);
        doAnswer(call -> { events.add("invalidate"); return null; }).when(invalidation).invalidateRole(1L, 100L);
        service = new IamRoleMenuPermissionService(repository, (context, area) -> List.of(
                menu(area == IamPermissionArea.BUSINESS ? "business:item:read" : "config:item:read"), menu("shared:item:read")),
                invalidation, new IamAuthorizationService(repository), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test void staleSnapshotsCannotRestoreRevokedSharedPermissionsOrReplaceChangedCatalogs() {
        seed(11L, 12L, 13L);
        var context = context(1L, 1L);
        var business = service.read(context, 100L, IamPermissionArea.BUSINESS);
        var config = service.read(context, 100L, IamPermissionArea.PLATFORM_CONFIG);
        service.replace(context, 100L, config.area(), List.of(13L), config.revision());
        for (var stale : List.of(business, config)) {
            assertThatThrownBy(() -> service.replace(context, 100L, stale.area(), List.of(12L), stale.revision()))
                    .isInstanceOf(IamAccessOperationException.class).extracting("errorCode")
                    .isEqualTo("IAM_ROLE_PERMISSIONS_CHANGED");
        }
        var fresh = service.read(context, 100L, business.area());
        service.replace(context, 100L, fresh.area(), fresh.permissionIds(), fresh.revision());
        when(repository.findPermissions(1L, 1L, null)).thenReturn(List.of(permission(11L, "business:item:read", true),
                permission(12L, "shared:item:read", true), permission(18L, "business:item:export", true)));
        assertThatThrownBy(() -> service.replace(context, 100L, fresh.area(), List.of(), fresh.revision()))
                .isInstanceOf(IamAccessOperationException.class).extracting("errorCode")
                .isEqualTo("IAM_ROLE_PERMISSIONS_CHANGED");
        assertThat(grants.keySet()).containsExactly(11L, 13L);
        assertThat(events).containsExactly("lock", "remove", "invalidate", "lock", "lock", "lock", "lock");
    }

    @Test void keepsOtherAreaOtherAppDisabledAndUnassignedGrantRowsUnchanged() {
        seed(11L, 12L, 13L, 14L, 21L, 99L);
        var before = new LinkedHashMap<>(grants);
        service.replace(context(1L, 1L), 100L, IamPermissionArea.BUSINESS, List.of(11L, 11L),
                service.read(context(1L, 1L), 100L, IamPermissionArea.BUSINESS).revision());
        assertThat(grants.keySet()).containsExactlyInAnyOrder(11L, 13L, 14L, 21L, 99L);
        assertThat(grants.values()).allMatch(row -> row == before.get(row.permissionId()));
        assertThat(events).containsExactly("lock", "remove", "invalidate");
    }

    @Test void sharedPermissionsAreTheSameGrantFromBothAreas() {
        seed(11L, 12L, 13L);
        service.replace(context(1L, 1L), 100L, IamPermissionArea.PLATFORM_CONFIG, List.of(13L),
                service.read(context(1L, 1L), 100L, IamPermissionArea.PLATFORM_CONFIG).revision());
        assertThat(service.read(context(1L, 1L), 100L, IamPermissionArea.BUSINESS).permissionIds()).containsExactly(11L);
        service.replace(context(1L, 1L), 100L, IamPermissionArea.BUSINESS, List.of(11L, 12L),
                service.read(context(1L, 1L), 100L, IamPermissionArea.BUSINESS).revision());
        assertThat(service.read(context(1L, 1L), 100L, IamPermissionArea.PLATFORM_CONFIG).permissionIds())
                .containsExactlyInAnyOrder(12L, 13L);
    }

    @Test void emptySelectionOnlyClearsActivePermissionsOfTheSelectedArea() {
        seed(11L, 12L, 13L, 14L);
        service.replace(context(1L, 1L), 100L, IamPermissionArea.BUSINESS, List.of(),
                service.read(context(1L, 1L), 100L, IamPermissionArea.BUSINESS).revision());
        assertThat(grants.keySet()).containsExactlyInAnyOrder(13L, 14L);
    }

    @Test void rejectsOutOfAreaNewDisabledAndAnotherAppIdsBeforeAnyMutation() {
        seed(13L);
        for (Long id : List.of(13L, 14L, 21L, 999L)) {
            assertThatThrownBy(() -> service.replace(context(1L, 1L), 100L, IamPermissionArea.BUSINESS, List.of(11L, id),
                service.read(context(1L, 1L), 100L, IamPermissionArea.BUSINESS).revision()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(grants.keySet()).containsExactly(13L);
        assertThat(events).containsOnly("lock");
    }

    @Test void keepsAnAlreadyGrantedDisabledPermissionWithoutEnablingNewDisabledGrants() {
        seed(14L, 13L);
        service.replace(context(1L, 1L), 100L, IamPermissionArea.BUSINESS, List.of(14L),
                service.read(context(1L, 1L), 100L, IamPermissionArea.BUSINESS).revision());
        assertThat(grants.keySet()).containsExactlyInAnyOrder(13L, 14L);
    }

    @Test void currentAppCatalogAndTenantRoleAreAlwaysExplicit() {
        seed(11L, 13L);
        service.replace(context(1L, 2L), 100L, IamPermissionArea.BUSINESS, List.of(21L),
                service.read(context(1L, 2L), 100L, IamPermissionArea.BUSINESS).revision());
        assertThat(grants.keySet()).containsExactlyInAnyOrder(11L, 13L, 21L);
        assertThatThrownBy(() -> service.replace(context(2L, 1L), 100L, IamPermissionArea.BUSINESS, List.of(),
                "unused"))
                .isInstanceOf(IamAccessOperationException.class);
        assertThat(grants.keySet()).containsExactlyInAnyOrder(11L, 13L, 21L);
    }

    @Test void rejectsAnUnprivilegedCallerBeforeLookingUpOrMutatingTheRole() {
        var trusted = context(1L, 1L);
        var unprivileged = new SecurityContext(trusted.tenantContext(), trusted.appContext(), trusted.actor(),
                Set.of(), Set.of(), List.of(), "unprivileged");
        assertThatThrownBy(() -> service.replace(unprivileged, 100L, IamPermissionArea.BUSINESS, List.of(),
                "unused"))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThat(events).isEmpty();
    }

    @Test void linkedActionsDoNotAllowGrantingAnUnrelatedResourceWildcard() {
        var related = permission(31L, "related:item:read", true);
        var actor = io.saasforge.metadata.installation.MetadataMaintenanceActor.system("test:menu-permissions");
        var wildcard = new IamPermission(1L, 1L, io.saasforge.metadata.MetadataScope.TENANT, 32L,
                "related:item:*", "Related all", IamPermissionType.MENU, "related:item", "*", IamPermissionStatus.ACTIVE,
                false, io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel.FORBIDDEN, null, NOW, NOW, actor, actor, 0L);
        when(repository.findPermissions(1L, 1L, null)).thenReturn(List.of(related, wildcard));
        var constrained = new IamRoleMenuPermissionService(repository, (context, area) -> List.of(new IamRolePermissionMenu(
                "Test", "owned", "Owned", List.of("owned:item:read"), List.of("related:item:read"), List.of())),
                IamAccessInvalidationPort.uncached(), new IamAuthorizationService(repository), Clock.fixed(NOW, ZoneOffset.UTC));
        constrained.replace(context(1L, 1L), 100L, IamPermissionArea.BUSINESS, List.of(31L),
                constrained.read(context(1L, 1L), 100L, IamPermissionArea.BUSINESS).revision());
        assertThat(grants.keySet()).containsExactly(31L);
        assertThatThrownBy(() -> constrained.replace(context(1L, 1L), 100L, IamPermissionArea.BUSINESS, List.of(32L),
                constrained.read(context(1L, 1L), 100L, IamPermissionArea.BUSINESS).revision()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(grants.keySet()).containsExactly(31L);
    }

    @Test void rendersAnExistingGlobalGrantThroughTheEffectiveTenantDefinition() {
        seedScopeAliases();
        assertThat(service.read(context(1L, 1L), 100L, IamPermissionArea.BUSINESS).permissionIds()).containsExactly(15L);
    }

    @Test void revokesTheOldGlobalAliasWhenTheVisiblePermissionIsUnchecked() {
        seedScopeAliases();
        service.replace(context(1L, 1L), 100L, IamPermissionArea.BUSINESS, List.of(),
                service.read(context(1L, 1L), 100L, IamPermissionArea.BUSINESS).revision());
        assertThat(grants).isEmpty();
    }

    @Test void retainingTheVisiblePermissionKeepsTheExistingGlobalGrantRow() {
        seedScopeAliases();
        var existing = grants.get(11L);
        service.replace(context(1L, 1L), 100L, IamPermissionArea.BUSINESS, List.of(15L),
                service.read(context(1L, 1L), 100L, IamPermissionArea.BUSINESS).revision());
        assertThat(grants.values()).containsExactly(existing);
    }

    private void seedScopeAliases() {
        var row = permission(11L, "business:item:read", true);
        var global = new IamPermission(null, null, io.saasforge.metadata.MetadataScope.GLOBAL, row.permissionId(),
                row.permissionCode(), row.permissionName(), row.permissionType(), row.resourceCode(), row.actionCode(), row.status(),
                row.apiKeyEnabled(), row.apiKeyRiskLevel(), row.description(), row.createdAt(), row.updatedAt(), row.createdBy(), row.updatedBy(), row.versionNo());
        when(repository.findPermissions(1L, 1L, null)).thenReturn(List.of(global, permission(15L, "business:item:read", true)));
        seed(11L);
    }

    private void seed(Long... ids) {
        for (Long id : ids) grants.put(id, new IamRolePermissionGrant(1L, id + 1000, 100L, id, NOW.minusSeconds(60)));
    }
    private static IamRole role() {
        return new IamRole(1L, 100L, "FIXTURE", "Fixture", IamUserType.INTERNAL, IamRoleStatus.ACTIVE, null, NOW, NOW);
    }
    private static IamRolePermissionMenu menu(String code) {
        return new IamRolePermissionMenu("Test", code, code, List.of(code), List.of(), List.of());
    }
    private static IamPermission permission(Long id, String code, boolean active) {
        var actor = io.saasforge.metadata.installation.MetadataMaintenanceActor.system("test:menu-permissions");
        return new IamPermission(1L, 1L, io.saasforge.metadata.MetadataScope.TENANT, id, code, code, IamPermissionType.API,
                code.substring(0, code.lastIndexOf(':')), code.substring(code.lastIndexOf(':') + 1),
                active ? IamPermissionStatus.ACTIVE : IamPermissionStatus.DISABLED, false,
                io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel.FORBIDDEN, null, NOW, NOW, actor, actor, 0L);
    }
    static SecurityContext context(Long tenant, Long app) {
        return new SecurityContext(new TenantContext(tenant, "fixture", "ADMIN", "Fixture", 0L),
                new AppContext(app, "fixture-" + app, "Fixture", 0L),
                SecurityActor.authenticated(new SecurityPrincipal(PrincipalType.SYS_USER, 1L, "Fixture", "INTERNAL")),
                Set.of("SUPER_ADMIN"), Set.of(), List.of(), "menu-test");
    }
}
