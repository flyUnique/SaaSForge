package io.saasforge.reporting.application.common;

import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportAccessPolicyTest {

    private static final Set<String> EXPECTED_PERMISSIONS = Set.of(
            ReportingPermissionCodes.DEFINITION_READ,
            ReportingPermissionCodes.DEFINITION_WRITE,
            ReportingPermissionCodes.DEFINITION_PUBLISH,
            ReportingPermissionCodes.EXECUTION_RUN,
            ReportingPermissionCodes.EXECUTION_READ,
            ReportingPermissionCodes.EXECUTION_CANCEL,
            ReportingPermissionCodes.SNAPSHOT_VIEW,
            ReportingPermissionCodes.SNAPSHOT_EXPORT,
            ReportingPermissionCodes.SNAPSHOT_SHARE,
            ReportingPermissionCodes.RENDERER_READ,
            ReportingPermissionCodes.SCHEDULE_WRITE,
            ReportingPermissionCodes.OPERATION_READ,
            ReportingPermissionCodes.OPERATION_WRITE
    );

    private final ReportAccessPolicy policy = new ReportAccessPolicy();

    @Test
    void exposesExactlyTheReportingPermissions() {
        assertThat(ReportingPermissionCodes.all()).containsExactlyInAnyOrderElementsOf(EXPECTED_PERMISSIONS);
    }

    @Test
    void definitionManagementRequiresAdminBearerSysUserAndExactPermission() {
        SecurityContext allowed = context("ADMIN", Set.of(ReportingPermissionCodes.DEFINITION_WRITE), Set.of(),
                PrincipalType.SYS_USER, AuthenticationMethod.BEARER);

        assertThatCode(() -> policy.requireDefinitionManagement(
                allowed, ReportingPermissionCodes.DEFINITION_WRITE)).doesNotThrowAnyException();

        assertForbidden(() -> policy.requireDefinitionManagement(
                context("TENANT", Set.of(ReportingPermissionCodes.DEFINITION_WRITE), Set.of(),
                        PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                ReportingPermissionCodes.DEFINITION_WRITE));
        assertForbidden(() -> policy.requireDefinitionManagement(
                context("ADMIN", Set.of(ReportingPermissionCodes.DEFINITION_READ), Set.of(),
                        PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                ReportingPermissionCodes.DEFINITION_WRITE));
        assertForbidden(() -> policy.requireDefinitionManagement(
                context("ADMIN", Set.of(ReportingPermissionCodes.DEFINITION_WRITE), Set.of(),
                        PrincipalType.CUSTOMER, AuthenticationMethod.BEARER),
                ReportingPermissionCodes.DEFINITION_WRITE));
        assertForbidden(() -> policy.requireDefinitionManagement(
                context("ADMIN", Set.of(ReportingPermissionCodes.DEFINITION_WRITE), Set.of(),
                        PrincipalType.SYS_USER, AuthenticationMethod.API_KEY),
                ReportingPermissionCodes.DEFINITION_WRITE));
    }

    @Test
    void superAdminCanManageDefinitionsAndRegularTenantCanRunReports() {
        SecurityContext superAdmin = context("TENANT", Set.of(), Set.of(SecurityRoles.SUPER_ADMIN),
                PrincipalType.SYS_USER, AuthenticationMethod.BEARER);
        SecurityContext tenantRuntime = context("TENANT", Set.of(ReportingPermissionCodes.EXECUTION_RUN), Set.of(),
                PrincipalType.SYS_USER, AuthenticationMethod.BEARER);

        assertThatCode(() -> policy.requireDefinitionManagement(
                superAdmin, ReportingPermissionCodes.DEFINITION_PUBLISH)).doesNotThrowAnyException();
        assertThatCode(() -> policy.requireRuntime(
                tenantRuntime, ReportingPermissionCodes.EXECUTION_RUN)).doesNotThrowAnyException();
        assertForbidden(() -> policy.requireRuntime(
                context("TENANT", Set.of(ReportingPermissionCodes.EXECUTION_READ), Set.of(),
                        PrincipalType.SYS_USER, AuthenticationMethod.BEARER),
                ReportingPermissionCodes.EXECUTION_RUN));
    }

    @Test
    void trustedBearerAccessRequiresAPositiveSessionForManagementAndRuntime() {
        SecurityContext managementWithoutSession = context("ADMIN",
                Set.of(ReportingPermissionCodes.DEFINITION_WRITE), Set.of(),
                PrincipalType.SYS_USER, AuthenticationMethod.BEARER, null);
        SecurityContext runtimeWithZeroSession = context("TENANT",
                Set.of(ReportingPermissionCodes.EXECUTION_RUN), Set.of(),
                PrincipalType.SYS_USER, AuthenticationMethod.BEARER, 0L);

        assertForbidden(() -> policy.requireDefinitionManagement(
                managementWithoutSession, ReportingPermissionCodes.DEFINITION_WRITE));
        assertForbidden(() -> policy.requireRuntime(
                runtimeWithZeroSession, ReportingPermissionCodes.EXECUTION_RUN));
    }

    @Test
    void nullContextAndInvalidPermissionAreRejectedWithStableSafeError() {
        assertForbidden(() -> policy.requireRuntime(null, ReportingPermissionCodes.EXECUTION_RUN));
        assertForbidden(() -> policy.requireRuntime(context("TENANT", EXPECTED_PERMISSIONS, Set.of(),
                PrincipalType.SYS_USER, AuthenticationMethod.BEARER), "report:unknown"));
    }

    @Test
    void runtimeExceptionKeepsOnlyAllowlistedBoundedSafeDiagnostics() {
        ReportingRuntimeException exception = new ReportingRuntimeException(
                ReportingErrorCode.INTERNAL_FAILURE,
                "select * from report_secret where password = 'raw'",
                Map.of(
                        "sql", "select raw rows",
                        "customerName", "Acme Limited",
                        "issueCode", "REPORT_BAD_CELL",
                        "location", "sheet:main!A1",
                        "logicalPath", "workbook/sheets/0/cells/0",
                        "reason", "x".repeat(300),
                        "resourceKey", "jdbc:postgresql://internal"
                ));

        assertThat(exception.getMessage()).isEqualTo("REPORT_INTERNAL_FAILURE");
        assertThat(exception.getDetails()).containsOnlyKeys(
                "issueCode", "location", "logicalPath", "reason");
        assertThat(exception.getDetails().get("issueCode")).isEqualTo("REPORT_BAD_CELL");
        assertThat(exception.getDetails().get("location")).isEqualTo("sheet:main!A1");
        assertThat(exception.getDetails().get("logicalPath")).isEqualTo("workbook/sheets/0/cells/0");
        assertThat(exception.getDetails().get("reason")).hasSize(256);
        assertThatThrownBy(() -> exception.getDetails().clear())
                .isInstanceOf(RuntimeException.class);
    }

    private static void assertForbidden(Runnable invocation) {
        assertThatThrownBy(invocation::run)
                .isInstanceOf(ReportingRuntimeException.class)
                .satisfies(exception -> {
                    ReportingRuntimeException reporting = (ReportingRuntimeException) exception;
                    assertThat(reporting.getErrorCode()).isEqualTo(ReportingErrorCode.FORBIDDEN);
                    assertThat(reporting.getExternalCode()).isEqualTo("REPORT_FORBIDDEN");
                    assertThat(reporting.getDetails()).isEmpty();
                });
    }

    private static SecurityContext context(
            String tenantType,
            Set<String> permissions,
            Set<String> roles,
            PrincipalType principalType,
            AuthenticationMethod authenticationMethod
    ) {
        return context(tenantType, permissions, roles, principalType, authenticationMethod, 100L);
    }

    private static SecurityContext context(
            String tenantType,
            Set<String> permissions,
            Set<String> roles,
            PrincipalType principalType,
            AuthenticationMethod authenticationMethod,
            Long sessionId
    ) {
        return new SecurityContext(
                new TenantContext(9L, "tenant-9", tenantType, "Tenant 9", 0),
                new AppContext(1L, "platform", "Platform Console", 0),
                Set.of(9L),
                new io.saasforge.security.SecurityActor(principalType, 17L, "Reporter", principalType == io.saasforge.security.PrincipalType.SYS_USER ? "INTERNAL" : null),
                roles,
                permissions,
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-reporting",
                authenticationMethod,
                sessionId
        );
    }
}
