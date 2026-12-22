package io.saasforge.iam.application;

import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class IamAuthorizationServiceTest {

    @ParameterizedTest
    @CsvSource({"API,DISABLED", "MENU,ACTIVE", "BUTTON,ACTIVE"})
    void ordinaryUsersRequireAnActiveServerAction(String type, String status) {
        var repository = org.mockito.Mockito.mock(io.saasforge.iam.port.IamAccessRepository.class);
        org.mockito.Mockito.when(repository.findPermissionForMetadataOwner(
                io.saasforge.metadata.MetadataScope.TENANT, 1L, 1L, "iam:role:read"))
                .thenReturn(java.util.Optional.of(definition("iam:role:read", type, status)));
        var context = ordinaryRoleContext(1L);
        assertThat(new IamAuthorizationService(repository).authorize(context,
                new AuthorizationRequest("iam:role:read", "iam:role", DataScopeType.ALL, 1L)).isAllowed()).isFalse();
    }

    @Test
    void currentAppDeterminesTheCatalogLookupWithoutFallingBackToAnotherApp() {
        var repository = org.mockito.Mockito.mock(io.saasforge.iam.port.IamAccessRepository.class);
        org.mockito.Mockito.when(repository.findPermissionForMetadataOwner(
                io.saasforge.metadata.MetadataScope.TENANT, 1L, 1L, "iam:role:read"))
                .thenReturn(java.util.Optional.of(appDefinition("iam:role:read", "DISABLED", 1L)));
        org.mockito.Mockito.when(repository.findPermissionForMetadataOwner(
                io.saasforge.metadata.MetadataScope.TENANT, 2L, 1L, "iam:role:read"))
                .thenReturn(java.util.Optional.of(definition("iam:role:read", "API", "ACTIVE")));
        var service = new IamAuthorizationService(repository);
        var request = new AuthorizationRequest("iam:role:read", "iam:role", DataScopeType.ALL, 1L);
        assertThat(service.authorize(ordinaryRoleContext(1L), request).isAllowed()).isFalse();
        assertThat(service.authorize(ordinaryRoleContext(2L), request).isAllowed()).isTrue();
    }

    private static SecurityContext ordinaryRoleContext(Long appId) {
        return new SecurityContext(platformTenant(),
                new io.saasforge.security.AppContext(appId, "app-" + appId, "App " + appId, 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "User", "INTERNAL"),
                Set.of("OPERATOR"), Set.of("iam:role:*"), List.of(new SecurityDataScope("iam:role", DataScopeType.ALL, null)),
                "current-catalog");
    }

    private static io.saasforge.iam.core.access.IamPermission appDefinition(String code, String status, Long appId) {
        var global = definition(code, "API", status);
        return new io.saasforge.iam.core.access.IamPermission(null, appId,
                io.saasforge.metadata.MetadataScope.APP, 9002L, code, code, global.permissionType(),
                global.resourceCode(), global.actionCode(), global.status(), false, global.apiKeyRiskLevel(),
                null, global.createdAt(), global.updatedAt(), global.createdBy(), global.updatedBy(), 0);
    }

    private static io.saasforge.iam.core.access.IamPermission definition(String code, String type, String status) {
        var identity = io.saasforge.security.PermissionCode.parse(code);
        var actor = io.saasforge.metadata.installation.MetadataMaintenanceActor.system("fixture:authorization");
        var time = java.time.Instant.parse("2026-10-13T00:00:00Z");
        return new io.saasforge.iam.core.access.IamPermission(null, null,
                io.saasforge.metadata.MetadataScope.GLOBAL, 9001L, code, code,
                io.saasforge.iam.core.access.IamPermissionType.valueOf(type), identity.resourceCode(), identity.action(),
                io.saasforge.iam.core.access.IamPermissionStatus.valueOf(status), false,
                io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel.FORBIDDEN,
                null, time, time, actor, actor, 0);
    }

    @Test
    void resourceWildcardDoesNotAuthorizeAnUnregisteredActionForAnOrdinaryUser() {
        var context = new SecurityContext(platformTenant(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "User", "INTERNAL"),
                Set.of("OPERATOR"), Set.of("iam:role:*"), List.of(new SecurityDataScope("iam:role", DataScopeType.ALL, null)), "wildcard-registry");

        assertThat(registeredAuthorizer().authorize(context,
                new AuthorizationRequest("iam:role:unregistered-action", "iam:role", DataScopeType.ALL, 1L)).isAllowed())
                .isFalse();
    }

    @Test
    void preservesTheSuperAdministratorRuleForApiKeyAuthentication() {
        var context = new SecurityContext(platformTenant(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1002L, "Administrator", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN), Set.of(), List.of(), null, Set.of(), Set.of(),
                "super-admin-api-key", io.saasforge.security.AuthenticationMethod.API_KEY);

        assertThat(registeredAuthorizer().authorize(context,
                new AuthorizationRequest("unregistered:resource:action", "unregistered:resource", DataScopeType.ALL, 1L)).isAllowed())
                .isTrue();
    }

    @Test
    void allowsRequestWhenPermissionMatchesWithoutDataScope() {
        SecurityContext context = new SecurityContext(
                platformTenant(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Finance", "INTERNAL"),
                Set.of("FINANCE"),
                Set.of("billing:payment-proof:confirm"),
                List.of(),
                "trace-1"
        );

        PermissionDecision decision = registeredAuthorizer().authorize(
                context,
                new AuthorizationRequest("billing:payment-proof:confirm", "billing:bill", 1L)
        );

        assertThat(decision.isAllowed()).isTrue();
    }

    @Test
    void deniesRequestWhenPermissionDoesNotMatch() {
        SecurityContext context = new SecurityContext(
                platformTenant(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Finance", "INTERNAL"),
                Set.of("FINANCE"),
                Set.of("billing:payment-proof:read"),
                List.of(),
                "trace-1"
        );
        IamAuthorizationService service = registeredAuthorizer();

        PermissionDecision missingPermission = service.authorize(
                context,
                new AuthorizationRequest("billing:payment-proof:confirm", "billing:bill")
        );

        assertThat(missingPermission.isAllowed()).isFalse();
        assertThat(missingPermission.errorCode()).isEqualTo("AUTH_FORBIDDEN");
    }

    @Test
    void deniesTargetTenantDifferentFromCurrentTenantEvenWhenPermissionMatches() {
        SecurityContext context = new SecurityContext(
                platformTenant(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Finance", "INTERNAL"),
                Set.of("FINANCE"),
                Set.of("billing:payment-proof:read"),
                List.of(),
                "trace-1"
        );

        PermissionDecision decision = registeredAuthorizer().authorize(
                context,
                new AuthorizationRequest("billing:payment-proof:read", "billing:bill", 2L)
        );

        assertThat(decision.isAllowed()).isFalse();
        assertThat(decision.errorCode()).isEqualTo("AUTH_FORBIDDEN");
    }

    @Test
    void superAdminAndMembershipInAnotherTenantDoNotOverrideResourceOwnership() {
        var base = ordinaryRoleContext(1L);
        var context = new SecurityContext(base.tenantContext(), base.appContext(), Set.of(1L, 2L),
                base.actor(), Set.of(SecurityRoles.SUPER_ADMIN), Set.of(), List.of(), null,
                Set.of(), Set.of(), "tenant-boundary", AuthenticationMethod.API_KEY);

        assertThat(registeredAuthorizer().authorize(context,
                new AuthorizationRequest("iam:role:read", "iam:role", DataScopeType.ALL, 2L)).isAllowed()).isFalse();
    }

    @Test
    void ordinaryApiKeyRequiresTheCurrentActionToAllowKeyAccess() {
        var base = ordinaryRoleContext(1L);
        var key = new SecurityContext(base.tenantContext(), base.appContext(), base.actor(),
                base.roleCodes(), base.permissionCodes(), base.dataScopes(), null, Set.of(), Set.of(),
                "api-key-catalog", AuthenticationMethod.API_KEY);
        var request = new AuthorizationRequest("iam:role:read", "iam:role", DataScopeType.ALL, 1L);

        assertThat(registeredAuthorizer().authorize(base, request).isAllowed()).isTrue();
        assertThat(registeredAuthorizer().authorize(key, request).isAllowed()).isFalse();
    }

    @Test
    void assignedRequiresAResourceSpecificEvaluatorEvenWhenAllIsGranted() {
        var context = ordinaryRoleContext(1L);

        assertThat(registeredAuthorizer().authorize(context,
                new AuthorizationRequest("iam:role:read", "iam:role", DataScopeType.ASSIGNED, 1L)).isAllowed())
                .isFalse();
    }

    @Test
    void deniesRequestWhenRequiredDataScopeIsMissing() {
        SecurityContext context = new SecurityContext(
                platformTenant(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Finance", "INTERNAL"),
                Set.of("FINANCE"),
                Set.of("billing:payment-proof:confirm"),
                List.of(new SecurityDataScope("billing:bill", DataScopeType.SELF, "1001")),
                "trace-1"
        );

        PermissionDecision decision = registeredAuthorizer().authorize(
                context,
                new AuthorizationRequest(
                        "billing:payment-proof:confirm",
                        "billing:bill",
                        DataScopeType.ALL,
                        1L
                )
        );

        assertThat(decision.isAllowed()).isFalse();
        assertThat(decision.errorCode()).isEqualTo("AUTH_FORBIDDEN");
    }

    @Test
    void allowsRequestWhenRequiredDataScopeMatches() {
        SecurityContext context = new SecurityContext(
                platformTenant(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Finance", "INTERNAL"),
                Set.of("FINANCE"),
                Set.of("billing:payment-proof:confirm"),
                List.of(new SecurityDataScope("billing:bill", DataScopeType.ALL, null)),
                "trace-1"
        );

        PermissionDecision decision = registeredAuthorizer().authorize(
                context,
                new AuthorizationRequest(
                        "billing:payment-proof:confirm",
                        "billing:bill",
                        DataScopeType.ALL,
                        1L
                )
        );

        assertThat(decision.isAllowed()).isTrue();
    }

    @Test
    void allowsSuperAdminWithoutExplicitPermissionOrDataScope() {
        SecurityContext context = new SecurityContext(
                platformTenant(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1002L, "Super Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(),
                List.of(),
                "trace-1"
        );

        PermissionDecision decision = registeredAuthorizer().authorize(
                context,
                new AuthorizationRequest("unknown:permission", "unknown:resource", 1L)
        );

        assertThat(decision.isAllowed()).isTrue();
    }

    private static IamAuthorizationService registeredAuthorizer() {
        var repository = org.mockito.Mockito.mock(io.saasforge.iam.port.IamAccessRepository.class);
        org.mockito.Mockito.when(repository.findPermissionForMetadataOwner(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(invocation -> {
                    String code = invocation.getArgument(3);
                    if (code.endsWith(":unregistered-action")) return java.util.Optional.empty();
                    return java.util.Optional.of(definition(code, "API", "ACTIVE"));
                });
        return new IamAuthorizationService(repository);
    }

    private static TenantContext platformTenant() {
        return new TenantContext(1L, "platform-default", "PLATFORM", "默认平台租户", 1);
    }
}
