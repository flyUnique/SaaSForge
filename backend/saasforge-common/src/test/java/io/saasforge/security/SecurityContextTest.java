package io.saasforge.security;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityContextTest {

    @Test
    void eventAttributesSeparateUnregisteredActorsFromTheirExecutionSourcesAndApps() {
        AppContext firstApp = new AppContext(11L, "first", "First", 3L);
        AppContext secondApp = new AppContext(22L, "second", "Second", 4L);
        SecurityContext system = SecurityContext.systemExecution(platformTenant(), firstApp, "trace-system", "async-job:9001", Set.of());
        SecurityContext anonymous = SecurityContext.anonymousRequest(platformTenant(), secondApp, "trace-anonymous", "http-request:req-22", Set.of());
        assertThat(system.actorEventAttributes()).containsEntry("actorType", "SYSTEM")
                .containsEntry("executionScope", "APP").containsEntry("sourceAppId", "11")
                .containsEntry("sourceAppCode", "first").containsEntry("executionReference", "async-job:9001")
                .doesNotContainKeys("actorId", "principalId", "principalType");
        assertThat(anonymous.actorEventAttributes()).containsEntry("actorType", "ANONYMOUS")
                .containsEntry("sourceAppId", "22").containsEntry("sourceAppCode", "second")
                .containsEntry("executionReference", "http-request:req-22").doesNotContainKey("actorId");
        assertThatThrownBy(() -> new SecurityActor(PrincipalType.SYSTEM, 0L, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SecurityActor(PrincipalType.ANONYMOUS, 9001L, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anonymousCanonicalContextRequiresItsSeparateRequestSource() {
        TenantContext tenant = platformTenant();
        AppContext app = new AppContext(11L, "first", "First", 3L);
        assertThatThrownBy(() -> new SecurityContext(tenant, app, Set.of(tenant.tenantId()),
                SecurityActor.anonymous(), Set.of(), Set.of(), List.of(), null, Set.of(), Set.of(),
                "trace-anonymous", AuthenticationMethod.ANONYMOUS, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        SecurityContext context = SecurityContext.anonymousRequest(tenant, app, "trace-anonymous", null, Set.of());
        assertThat(context.actorEventAttributes()).containsEntry("executionReference", "trace-anonymous")
                .doesNotContainKey("actorId");
    }

    @Test
    void checksPermissionsAndDataScopesFromServerSideContext() {
        SecurityContext context = new SecurityContext(
                platformTenant(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Finance User", "INTERNAL"),
                Set.of("FINANCE"),
                Set.of("billing:payment-proof:confirm"),
                List.of(new SecurityDataScope("billing:bill", DataScopeType.ASSIGNED, "channel-1")),
                "trace-1"
        );

        assertThat(context.hasPermission("billing:payment-proof:confirm")).isTrue();
        assertThat(context.hasPermission("compliance:kyc-record:review")).isFalse();
        assertThat(context.hasDataScope("billing:bill", DataScopeType.ASSIGNED)).isTrue();
        assertThat(context.hasDataScope("billing:bill", DataScopeType.ALL)).isFalse();
    }

    @Test
    void allDataScopeSatisfiesNarrowerScopeOnSameResource() {
        SecurityContext context = new SecurityContext(
                platformTenant(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Finance User", "INTERNAL"),
                Set.of("FINANCE"),
                Set.of("order:order:read"),
                List.of(new SecurityDataScope("order:order", DataScopeType.ALL, null)),
                "trace-1"
        );

        assertThat(context.hasDataScope("order:order", DataScopeType.ASSIGNED)).isTrue();
        assertThat(context.hasDataScope("record:workbench", DataScopeType.ASSIGNED)).isFalse();
    }

    @Test
    void checksTailWildcardPermissionsByResourcePrefix() {
        SecurityContext context = new SecurityContext(
                platformTenant(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Finance User", "INTERNAL"),
                Set.of("FINANCE"),
                Set.of("billing:coupon:*"),
                List.of(),
                "trace-1"
        );

        assertThat(context.hasPermission("billing:coupon:publish")).isTrue();
        assertThat(context.hasPermission("billing:coupon:delete")).isTrue();
        assertThat(context.hasPermission("billing:payment-proof:confirm")).isFalse();
    }

    @Test
    void checksGlobalWildcardPermissions() {
        SecurityContext context = new SecurityContext(
                platformTenant(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Finance User", "INTERNAL"),
                Set.of("FINANCE"),
                Set.of("*"),
                List.of(),
                "trace-1"
        );

        assertThat(context.hasPermission("billing:coupon:publish")).isTrue();
        assertThat(context.hasPermission("any:resource:action")).isTrue();
    }

    @Test
    void superAdminRoleGrantsAllPermissionsAndDataScopes() {
        SecurityContext context = new SecurityContext(
                platformTenant(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1002L, "Super Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(),
                List.of(),
                "trace-1"
        );

        assertThat(context.isSuperAdmin()).isTrue();
        assertThat(context.hasPermission("any:resource:action")).isTrue();
        assertThat(context.hasDataScope("any:resource", DataScopeType.ALL)).isTrue();
    }

    @Test
    void keepsOrganizationContextForServerSideDataScope() {
        SecurityContext context = new SecurityContext(
                platformTenant(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Finance User", "INTERNAL"),
                Set.of("FINANCE"),
                Set.of("order:order:read"),
                List.of(new SecurityDataScope("order:order", DataScopeType.DEPARTMENT, "org-finance")),
                2001L,
                Set.of(2001L, 2002L),
                Set.of(3001L),
                "trace-1"
        );

        assertThat(context.primaryOrgId()).isEqualTo(2001L);
        assertThat(context.tenantId()).isEqualTo(1L);
        assertThat(context.appId()).isEqualTo(1L);
        assertThat(context.appCode()).isEqualTo("app-one");
        assertThat(context.tenantIds()).containsExactly(1L);
        assertThat(context.isSingleTenant()).isTrue();
        assertThat(context.hasTenant(1L)).isTrue();
        assertThat(context.hasTenant(2L)).isFalse();
        assertThat(context.isCurrentTenant(1L)).isTrue();
        assertThat(context.hasOrg(2002L)).isTrue();
        assertThat(context.hasPosition(3001L)).isTrue();
        assertThat(context.hasOrg(2999L)).isFalse();
    }

    @Test
    void supportsAvailableTenantSetWithoutChangingCurrentTenant() {
        SecurityContext context = new SecurityContext(
                platformTenant(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                Set.of(1L, 2L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Finance User", "INTERNAL"),
                Set.of("FINANCE"),
                Set.of("order:order:read"),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1"
        );

        assertThat(context.tenantIds()).containsExactly(1L, 2L);
        assertThat(context.isMultiTenant()).isTrue();
        assertThat(context.hasTenant(2L)).isTrue();
        assertThat(context.isCurrentTenant(1L)).isTrue();
        assertThat(context.isCurrentTenant(2L)).isFalse();
    }

    @Test
    void requiresTenantContext() {
        assertThatThrownBy(() -> new TenantContext(null, "platform-default", "PLATFORM", "默认平台租户", 1))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("tenantId must not be null");
        assertThatThrownBy(() -> new SecurityContext(
                null,
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Finance User", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.of(),
                "trace-1"
        ))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("tenantContext must not be null");
    }

    @Test
    void createsAllowedAndDeniedPermissionDecisions() {
        PermissionDecision allowed = PermissionDecision.allowed();
        PermissionDecision denied = PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission");

        assertThat(allowed.isAllowed()).isTrue();
        assertThat(allowed.errorCode()).isNull();
        assertThat(denied.isAllowed()).isFalse();
        assertThat(denied.errorCode()).isEqualTo("AUTH_FORBIDDEN");
        assertThat(denied.message()).isEqualTo("missing permission");
    }

    @Test
    void rejectsNullPrincipalId() {
        assertThatThrownBy(() -> new SecurityPrincipal(PrincipalType.CUSTOMER, null, "Customer", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnregisteredSystemAsAnAuthenticatedPrincipal() {
        assertThatThrownBy(() -> new SecurityPrincipal(PrincipalType.SYSTEM, null, "System", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAnonymousAsAnAuthenticatedPrincipal() {
        assertThatThrownBy(() -> new SecurityPrincipal(PrincipalType.ANONYMOUS, null, "Anonymous", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static TenantContext platformTenant() {
        return new TenantContext(1L, "platform-default", "PLATFORM", "默认平台租户", 1);
    }
}
