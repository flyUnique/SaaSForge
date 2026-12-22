package io.saasforge.iam.application;


import io.saasforge.iam.core.access.IamScopeChangeSource;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel;
import io.saasforge.iam.core.access.IamDataScope;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.core.access.IamPermissionType;
import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.access.IamRoleDataScopeGrant;
import io.saasforge.iam.core.access.IamRolePermissionGrant;
import io.saasforge.iam.core.access.IamRoleStatus;
import io.saasforge.iam.core.access.IamUserRoleGrant;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamAccessInvalidationPort;
import io.saasforge.security.DataScopeType;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IamAccessManagementServiceTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-07-07T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void permissionCreationRecordsOnlyTheTrustedServiceCaller() throws Exception {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        IamAccessManagementService service = new IamAccessManagementService(repository,
                IamAccessInvalidationPort.uncached(), new SequentialIdSupplier(6001L), clock);
        var permission = trustedPermissionAction(service, "createPermission", permissionContext(1L, 1101L),
                new CreatePermissionCommand(1L, 1L, MetadataScope.TENANT,
                        "fixture:permission:read", "Read", IamPermissionType.API, "fixture:permission", "read",
                        false, IamApiKeyPermissionRiskLevel.FORBIDDEN, "description"));
        assertThat(permission).extracting("createdBy.type", "createdBy.id",
                        "updatedBy.type", "updatedBy.id", "versionNo")
                .containsExactly(io.saasforge.security.PrincipalType.SYS_USER, 1101L,
                        io.saasforge.security.PrincipalType.SYS_USER, 1101L, 0L);
    }

    @Test
    void actualPermissionEditPreservesCreationAndAdvancesTheRealUpdater() throws Exception {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        IamAccessManagementService service = new IamAccessManagementService(repository,
                IamAccessInvalidationPort.uncached(), new SequentialIdSupplier(6001L), clock);
        var original = trustedPermissionAction(service, "createPermission", permissionContext(1L, 1101L),
                new CreatePermissionCommand(1L, 1L, MetadataScope.TENANT,
                        "fixture:permission:read", "Read", IamPermissionType.API, "fixture:permission", "read",
                        false, IamApiKeyPermissionRiskLevel.FORBIDDEN, "description"));
        var updated = trustedPermissionAction(service, "updatePermission", permissionContext(1L, 1102L),
                new UpdatePermissionCommand(1L, 1L, original.permissionId(), null, "Read changed", null,
                        null, null, null, null, "description"));
        assertThat(updated).extracting("createdBy.id", "updatedBy.id", "versionNo")
                .containsExactly(1101L, 1102L, 1L);
        assertThat(updated.createdAt()).isEqualTo(original.createdAt());
    }

    @Test
    void noChangePermissionUpdatePreservesTheExistingAuditAndVersion() throws Exception {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        IamAccessManagementService service = new IamAccessManagementService(repository,
                IamAccessInvalidationPort.uncached(), new SequentialIdSupplier(6001L), clock);
        var original = trustedPermissionAction(service, "createPermission", permissionContext(1L, 1101L),
                new CreatePermissionCommand(1L, 1L, MetadataScope.TENANT,
                        "fixture:permission:read", "Read", IamPermissionType.API, "fixture:permission", "read",
                        false, IamApiKeyPermissionRiskLevel.FORBIDDEN, "description"));
        var unchanged = trustedPermissionAction(service, "updatePermission", permissionContext(1L, 1102L),
                new UpdatePermissionCommand(1L, 1L, original.permissionId(), null, null, null,
                        null, null, null, null, "description"));
        assertThat(unchanged).isSameAs(original);
        assertThat(unchanged).extracting("updatedBy.id", "versionNo").containsExactly(1101L, 0L);
    }

    @Test
    void permissionMutationRejectsAnotherAppBeforeWriting() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        IamAccessManagementService service = new IamAccessManagementService(repository,
                IamAccessInvalidationPort.uncached(), new SequentialIdSupplier(6001L), clock);
        assertThatThrownBy(() -> trustedPermissionAction(service, "createPermission", permissionContext(2L, 1101L),
                new CreatePermissionCommand(1L, 1L, MetadataScope.TENANT,
                        "fixture:permission:read", "Read", IamPermissionType.API, "fixture:permission", "read",
                        false, IamApiKeyPermissionRiskLevel.FORBIDDEN, "description")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(repository.permissions).isEmpty();
    }

    @Test
    void permissionManagementRejectsUnregisteredSystemExecution() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        IamAccessManagementService service = new IamAccessManagementService(repository,
                IamAccessInvalidationPort.uncached(), new SequentialIdSupplier(6001L), clock);
        var trusted = permissionContext(1L, 1101L);
        var system = io.saasforge.security.SecurityContext.systemExecution(trusted.tenantContext(),
                trusted.appContext(), "test", "migration:fixture", Set.of("iam:permission:create"));
        assertThatThrownBy(() -> trustedPermissionAction(service, "createPermission", system,
                new CreatePermissionCommand(1L, 1L, MetadataScope.TENANT,
                        "fixture:permission:read", "Read", IamPermissionType.API, "fixture:permission", "read",
                        false, IamApiKeyPermissionRiskLevel.FORBIDDEN, "description")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(repository.permissions).isEmpty();
    }

    private static io.saasforge.security.SecurityContext permissionContext(Long app, Long actor) {
        return new io.saasforge.security.SecurityContext(
                new io.saasforge.security.TenantContext(1L, "tenant", "INTERNAL", "Tenant", 0L),
                new io.saasforge.security.AppContext(app, "app-" + app, "App " + app, 0L),
                io.saasforge.security.SecurityActor.authenticated(new io.saasforge.security.SecurityPrincipal(
                        io.saasforge.security.PrincipalType.SYS_USER, actor, "User", "INTERNAL")),
                Set.of(), Set.of("iam:permission:create", "iam:permission:update"), List.of(), "audit-test");
    }

    // The initial RED remains compilable before the trusted service entry point exists.
    private static IamPermission trustedPermissionAction(IamAccessManagementService service, String name,
            io.saasforge.security.SecurityContext context, Object command) throws Exception {
        var method = java.util.Arrays.stream(IamAccessManagementService.class.getMethods())
                .filter(value -> value.getName().equals(name) && value.getParameterCount() == 2
                        && value.getParameterTypes()[0] == io.saasforge.security.SecurityContext.class)
                .findFirst();
        assertThat(method).as("permission mutation must receive its trusted context in the service").isPresent();
        try { return (IamPermission) method.orElseThrow().invoke(service, context, command); }
        catch (java.lang.reflect.InvocationTargetException failure) {
            if (failure.getCause() instanceof RuntimeException runtime) throw runtime;
            throw failure;
        }
    }

    @Test
    void serializesRoleDataScopeReplacementByLockingTheRoleBeforeWriting() throws NoSuchMethodException {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        repository.roles.add(role(1L, 5001L));
        repository.dataScopes.add(dataScope(1L, 8001L, "order:order", DataScopeType.DEPARTMENT));
        IamAccessManagementService service = new IamAccessManagementService(repository,
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(9001L),
                clock);

        service.replaceRoleDataScopes(permissionContext(10L, 1101L), new ReplaceRoleDataScopesCommand(1L, 5001L, List.of(8001L), List.of()));

        assertThat(repository.roleReplacementEvents).containsExactly("lock", "read-data-scopes", "replace-data-scopes");
        assertThat(IamAccessManagementService.class
                .getMethod("replaceRoleDataScopes", io.saasforge.security.SecurityContext.class, ReplaceRoleDataScopesCommand.class)
                .isAnnotationPresent(Transactional.class)).isTrue();
    }

    @Test
    void checksOnlyTheLockedRolesScopeSetRegardlessOfOrderBeforeAllowingAnExplicitClear() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        repository.roles.add(role(1L, 5001L));
        IamRoleDataScopeGrant otherRole = new IamRoleDataScopeGrant(1L, 9003L, 5002L, 8003L, clock.instant());
        IamRoleDataScopeGrant otherTenant = new IamRoleDataScopeGrant(2L, 9004L, 5001L, 8004L, clock.instant());
        repository.roleDataScopeGrants.addAll(List.of(
                new IamRoleDataScopeGrant(1L, 9001L, 5001L, 8001L, clock.instant()),
                new IamRoleDataScopeGrant(1L, 9002L, 5001L, 8002L, clock.instant()),
                otherRole, otherTenant
        ));
        RecordingInvalidationPort invalidationPort = new RecordingInvalidationPort();
        IamAccessManagementService service = new IamAccessManagementService(
                repository, invalidationPort, new SequentialIdSupplier(), clock);

        service.replaceRoleDataScopes(permissionContext(10L, 1101L), new ReplaceRoleDataScopesCommand(
                1L, 5001L, List.of(), List.of(8002L, 8001L, 8002L)));

        assertThat(repository.roleDataScopeGrants).containsExactly(otherRole, otherTenant);
        assertThat(invalidationPort.invalidatedRoles).containsExactly(5001L);
    }

    @Test
    void noChangeKeepsExistingGrantIdentityAndDoesNotInvalidate() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        repository.roles.add(role(1L, 5001L));
        repository.dataScopes.add(dataScope(1L, 8001L, "order:order", DataScopeType.SELF));
        var existing = new IamRoleDataScopeGrant(1L, 9001L, 5001L, 8001L, clock.instant());
        repository.roleDataScopeGrants.add(existing);
        var invalidation = new RecordingInvalidationPort();
        var service = new IamAccessManagementService(repository, invalidation, new SequentialIdSupplier(9002L), clock);
        service.replaceRoleDataScopes(permissionContext(10L, 1101L), new ReplaceRoleDataScopesCommand(1L, 5001L, List.of(8001L), List.of(8001L)));
        assertThat(repository.roleDataScopeGrants).containsExactly(existing);
        assertThat(repository.roleReplacementEvents).containsExactly("lock", "read-data-scopes");
        assertThat(invalidation.invalidatedRoles).isEmpty();
    }

    @Test
    void rejectsASecondEditorWhoseSnapshotWasReplacedWithoutWritingOrInvalidatingAgain() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        repository.roles.add(role(1L, 5001L));
        repository.dataScopes.add(dataScope(1L, 8001L, "order:order", DataScopeType.SELF));
        repository.dataScopes.add(dataScope(1L, 8002L, "order:order", DataScopeType.DEPARTMENT));
        repository.roleDataScopeGrants.add(new IamRoleDataScopeGrant(1L, 9001L, 5001L, 8001L, clock.instant()));
        RecordingInvalidationPort invalidationPort = new RecordingInvalidationPort();
        IamAccessManagementService service = new IamAccessManagementService(
                repository, invalidationPort, new SequentialIdSupplier(9002L), clock);
        List<Long> snapshot = List.of(8001L);
        service.replaceRoleDataScopes(permissionContext(10L, 1101L), new ReplaceRoleDataScopesCommand(1L, 5001L, List.of(8002L), snapshot));

        assertThatThrownBy(() -> service.replaceRoleDataScopes(permissionContext(10L, 1101L),
                new ReplaceRoleDataScopesCommand(1L, 5001L, List.of(), snapshot)))
                .isInstanceOf(IamAccessOperationException.class)
                .extracting("errorCode", "errorType")
                .containsExactly("IAM_ROLE_DATA_SCOPES_CHANGED", ErrorType.CONFLICT);
        assertThatThrownBy(() -> service.replaceRoleDataScopes(permissionContext(10L, 1101L),
                new ReplaceRoleDataScopesCommand(1L, 5001L, List.of(), List.of())))
                .isInstanceOf(IamAccessOperationException.class)
                .extracting("errorCode").isEqualTo("IAM_ROLE_DATA_SCOPES_CHANGED");
        assertThat(repository.roleDataScopeGrants)
                .extracting(IamRoleDataScopeGrant::dataScopeId).containsExactly(8002L);
        assertThat(repository.roleReplacementEvents).containsExactly(
                "lock", "read-data-scopes", "replace-data-scopes",
                "lock", "read-data-scopes", "lock", "read-data-scopes");
        assertThat(invalidationPort.invalidatedRoles).containsExactly(5001L);
    }

    @Test
    void serializesRolePermissionReplacementAndRunsItInATransaction() throws NoSuchMethodException {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        repository.roles.add(role(1L, 5001L));
        repository.permissions.add(permission(1L, 6001L));
        IamAccessManagementService service = new IamAccessManagementService(repository,
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(7001L),
                clock);

        service.replaceRolePermissions(new ReplaceRolePermissionsCommand(1L, 1L, 5001L, List.of(6001L)));

        assertThat(repository.roleReplacementEvents).containsExactly("lock", "replace-permissions");
        assertThat(IamAccessManagementService.class
                .getMethod("replaceRolePermissions", ReplaceRolePermissionsCommand.class)
                .isAnnotationPresent(Transactional.class)).isTrue();
    }

    @Test
    void replacesOneScopePerResourceAndInvalidatesRole() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        RecordingInvalidationPort invalidationPort = new RecordingInvalidationPort();
        repository.roles.add(role(1L, 5001L));
        repository.dataScopes.add(dataScope(1L, 8001L, "order:order", DataScopeType.DEPARTMENT));
        repository.dataScopes.add(dataScope(1L, 8002L, "workflow", DataScopeType.ASSIGNED));
        IamAccessManagementService service = new IamAccessManagementService(
                repository,
                invalidationPort,
                new SequentialIdSupplier(9001L, 9002L),
                clock
        );

        service.replaceRoleDataScopes(permissionContext(10L, 1101L), new ReplaceRoleDataScopesCommand(1L, 5001L, List.of(8001L, 8002L), List.of()));

        assertThat(repository.roleDataScopeGrants)
                .extracting(IamRoleDataScopeGrant::dataScopeId)
                .containsExactly(8001L, 8002L);
        assertThat(invalidationPort.invalidatedRoles).containsExactly(5001L);
    }

    @Test
    void rejectsMultipleScopesForTheSameResourceBeforeWriting() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        repository.roles.add(role(1L, 5001L));
        repository.dataScopes.add(dataScope(1L, 8001L, "order:order", DataScopeType.ALL));
        repository.dataScopes.add(dataScope(1L, 8002L, "order:order", DataScopeType.SELF));
        IamAccessManagementService service = new IamAccessManagementService(repository,
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(9001L, 9002L),
                clock);

        assertThatThrownBy(() -> service.replaceRoleDataScopes(permissionContext(10L, 1101L),
                new ReplaceRoleDataScopesCommand(1L, 5001L, List.of(8001L, 8002L), List.of())))
                .isInstanceOf(IamAccessOperationException.class)
                .extracting("errorCode")
                .isEqualTo("IAM_DATA_SCOPE_RESOURCE_CONFLICT");
        assertThat(repository.roleDataScopeGrants).isEmpty();
    }

    @Test
    void rejectsDataScopeOutsideCurrentTenantBeforeWriting() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        repository.roles.add(role(1L, 5001L));
        repository.dataScopes.add(dataScope(2L, 8001L, "order:order", DataScopeType.ALL));
        IamAccessManagementService service = new IamAccessManagementService(repository,
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(9001L),
                clock);

        assertThatThrownBy(() -> service.replaceRoleDataScopes(permissionContext(10L, 1101L),
                new ReplaceRoleDataScopesCommand(1L, 5001L, List.of(8001L), List.of())))
                .isInstanceOf(IamAccessOperationException.class)
                .extracting("errorCode")
                .isEqualTo("IAM_DATA_SCOPE_NOT_FOUND");
        assertThat(repository.roleDataScopeGrants).isEmpty();
    }

    @Test
    void createsRolePermissionAndReplacesGrants() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        IamAccessManagementService service = new IamAccessManagementService(repository,
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(5001L, 6001L, 7001L, 7002L),
                clock);

        IamRole role = service.createRole(new CreateRoleCommand(
                1L,
                "OPERATIONS",
                "Operations",
                IamUserType.INTERNAL,
                "operations role"
        ));
        IamPermission permission = service.createPermission(permissionContext(1L, 1101L), new CreatePermissionCommand(1L, 1L, io.saasforge.metadata.MetadataScope.TENANT, "order:order:read", "Read Orders", IamPermissionType.API, "order:order", "read", false, io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel.FORBIDDEN, "read orders"));

        service.replaceRolePermissions(new ReplaceRolePermissionsCommand(
                1L,
                1L,
                5001L,
                List.of(6001L)
        ));
        repository.users.add(user(1001L, IamUserType.INTERNAL));
        service.replaceUserRoles(new ReplaceUserRolesCommand(
                1L,
                1001L,
                List.of(5001L)
        ));

        assertThat(role.status()).isEqualTo(IamRoleStatus.ACTIVE);
        assertThat(permission.status()).isEqualTo(IamPermissionStatus.ACTIVE);
        assertThat(repository.rolePermissionGrants)
                .extracting(IamRolePermissionGrant::permissionId)
                .containsExactly(6001L);
        assertThat(repository.userRoleGrants)
                .extracting(IamUserRoleGrant::roleId)
                .containsExactly(5001L);
        assertThat(service.listRoles(1L)).containsExactly(role);
        assertThat(service.listPermissions(1L, 1L, null)).containsExactly(permission);
    }

    @Test
    void listsPermissionsByTypeAndUpdatesExistingPermission() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        IamAccessManagementService service = new IamAccessManagementService(repository,
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(6001L, 6002L),
                clock);
        IamPermission apiPermission = service.createPermission(permissionContext(1L, 1101L), new CreatePermissionCommand(1L, 1L, io.saasforge.metadata.MetadataScope.TENANT, "customer:customer:read", "Read Customer", IamPermissionType.API, "customer:customer", "read", false, io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel.FORBIDDEN, "read customer"));
        IamPermission buttonPermission = service.createPermission(permissionContext(1L, 1101L), new CreatePermissionCommand(1L, 1L, io.saasforge.metadata.MetadataScope.TENANT, "customer:customer:update", "Update Customer", IamPermissionType.BUTTON, "customer:customer", "update", false, io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel.FORBIDDEN, "update customer"));

        assertThat(service.listPermissions(1L, 1L, IamPermissionType.API)).containsExactly(apiPermission);

        IamPermission updated = service.updatePermission(permissionContext(1L, 1102L), new UpdatePermissionCommand(
                1L,
                1L,
                buttonPermission.permissionId(),
                "customer:customer:update",
                "Edit Customer",
                IamPermissionType.BUTTON,
                "customer:customer",
                "update",
                false,
                null,
                "edit customer"
        ));

        assertThat(updated.permissionId()).isEqualTo(buttonPermission.permissionId());
        assertThat(updated.permissionName()).isEqualTo("Edit Customer");
        assertThat(updated.createdAt()).isEqualTo(buttonPermission.createdAt());
        assertThat(updated.updatedAt()).isEqualTo(clock.instant());
        assertThat(service.listPermissions(1L, 1L, IamPermissionType.BUTTON)).containsExactly(updated);
    }

    @Test
    void updatesPermissionMetadataAndApiKeyAvailabilityWithoutChangingStructure() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        IamAccessManagementService service = new IamAccessManagementService(repository,
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(6001L),
                clock);
        IamPermission existing = service.createPermission(permissionContext(1L, 1101L), new CreatePermissionCommand(1L, 1L, io.saasforge.metadata.MetadataScope.TENANT, "customer:customer:update", "Update Customer", IamPermissionType.API, "customer:customer", "update", false, io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel.FORBIDDEN, "update customer"));

        IamPermission updated = service.updatePermission(permissionContext(1L, 1102L), new UpdatePermissionCommand(
                1L,
                1L,
                existing.permissionId(),
                null,
                "Edit Customer",
                null,
                null,
                null,
                true,
                null,
                "available to api keys"
        ));

        assertThat(updated.permissionCode()).isEqualTo(existing.permissionCode());
        assertThat(updated.permissionType()).isEqualTo(existing.permissionType());
        assertThat(updated.resourceCode()).isEqualTo(existing.resourceCode());
        assertThat(updated.actionCode()).isEqualTo(existing.actionCode());
        assertThat(updated.permissionName()).isEqualTo("Edit Customer");
        assertThat(updated.description()).isEqualTo("available to api keys");
        assertThat(updated.apiKeyEnabled()).isTrue();
        assertThat(updated.apiKeyRiskLevel()).isEqualTo(IamApiKeyPermissionRiskLevel.LOW);
    }

    @Test
    void copiesEmployeeRolesAndExposesStableAccessErrors() {
        IamEmployeeDetailView detail = new IamEmployeeDetailView(employeeView(), List.of(role(1L, 5001L)));

        assertThat(detail.roles()).extracting(IamRole::roleId).containsExactly(5001L);
        assertThatThrownBy(() -> detail.roles().add(role(1L, 5002L)))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(IamAccessOperationException.roleNotFound(5001L).errorCode())
                .isEqualTo("IAM_ROLE_NOT_FOUND");
        assertThat(IamAccessOperationException.dataScopeResourceConflict("order:order").errorCode())
                .isEqualTo("IAM_DATA_SCOPE_RESOURCE_CONFLICT");
    }

    @Test
    void exposesAllStableAccessErrorCodesAndTypes() {
        assertThat(IamAccessOperationException.employeeNotFound(1001L))
                .extracting(IamAccessOperationException::errorCode, IamAccessOperationException::errorType)
                .containsExactly("IAM_EMPLOYEE_NOT_FOUND", ErrorType.NOT_FOUND);
        assertThat(IamAccessOperationException.roleNotFound(5001L))
                .extracting(IamAccessOperationException::errorCode, IamAccessOperationException::errorType)
                .containsExactly("IAM_ROLE_NOT_FOUND", ErrorType.NOT_FOUND);
        assertThat(IamAccessOperationException.roleUserTypeMismatch(5001L, 1001L))
                .extracting(IamAccessOperationException::errorCode, IamAccessOperationException::errorType)
                .containsExactly("IAM_ROLE_USER_TYPE_MISMATCH", ErrorType.BAD_REQUEST);
        assertThat(IamAccessOperationException.lastSuperAdminRequired())
                .extracting(IamAccessOperationException::errorCode, IamAccessOperationException::errorType)
                .containsExactly("IAM_LAST_SUPER_ADMIN_REQUIRED", ErrorType.CONFLICT);
        assertThat(IamAccessOperationException.roleInUse(5001L))
                .extracting(IamAccessOperationException::errorCode, IamAccessOperationException::errorType)
                .containsExactly("IAM_ROLE_IN_USE", ErrorType.CONFLICT);
        assertThat(IamAccessOperationException.dataScopeNotFound(8001L))
                .extracting(IamAccessOperationException::errorCode, IamAccessOperationException::errorType)
                .containsExactly("IAM_DATA_SCOPE_NOT_FOUND", ErrorType.NOT_FOUND);
        assertThat(IamAccessOperationException.dataScopeResourceConflict("order:order"))
                .extracting(IamAccessOperationException::errorCode, IamAccessOperationException::errorType)
                .containsExactly("IAM_DATA_SCOPE_RESOURCE_CONFLICT", ErrorType.BAD_REQUEST);
    }

    @Test
    void copiesMutationCommandCollectionsAndRejectsMissingValues() {
        List<Long> userIds = new ArrayList<>(List.of(1001L));
        AddRoleUsersCommand addCommand = new AddRoleUsersCommand(1L, 5001L, userIds);
        userIds.add(1002L);

        List<Long> dataScopeIds = new ArrayList<>(List.of(8001L));
        List<Long> expectedDataScopeIds = new ArrayList<>(List.of(8002L));
        ReplaceRoleDataScopesCommand replaceCommand = new ReplaceRoleDataScopesCommand(
                1L, 5001L, dataScopeIds, expectedDataScopeIds);
        expectedDataScopeIds.clear();
        dataScopeIds.add(8002L);

        assertThat(addCommand.userIds()).containsExactly(1001L);
        assertThatThrownBy(() -> addCommand.userIds().add(1003L))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(replaceCommand.dataScopeIds()).containsExactly(8001L);
        assertThat(replaceCommand.expectedDataScopeIds()).containsExactly(8002L);
        assertThatThrownBy(() -> replaceCommand.dataScopeIds().add(8003L))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new AddRoleUsersCommand(null, 5001L, List.of()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AddRoleUsersCommand(1L, null, List.of()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AddRoleUsersCommand(1L, 5001L, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new RemoveRoleUserCommand(null, 5001L, 1001L))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new RemoveRoleUserCommand(1L, null, 1001L))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new RemoveRoleUserCommand(1L, 5001L, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ReplaceRoleDataScopesCommand(null, 5001L, List.of(), List.of()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ReplaceRoleDataScopesCommand(1L, null, List.of(), List.of()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ReplaceRoleDataScopesCommand(1L, 5001L, null, List.of()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ReplaceRoleDataScopesCommand(1L, 5001L, List.of(), null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new DeleteRoleCommand(null, 5001L))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new DeleteRoleCommand(1L, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void validatesRoleUserPaginationAndCalculatesOffset() {
        IamRoleUserQuery query = new IamRoleUserQuery(
                1L,
                5001L,
                IamUserType.INTERNAL,
                true,
                "alice",
                3,
                20
        );

        assertThat(query.offset()).isEqualTo(40L);
        assertThatThrownBy(() -> new IamRoleUserQuery(null, 5001L, IamUserType.INTERNAL, true, null, 1, 20))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IamRoleUserQuery(1L, null, IamUserType.INTERNAL, true, null, 1, 20))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IamRoleUserQuery(1L, 5001L, null, true, null, 1, 20))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IamRoleUserQuery(1L, 5001L, IamUserType.INTERNAL, true, null, 0, 20))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IamRoleUserQuery(1L, 5001L, IamUserType.INTERNAL, true, null, 1, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IamRoleUserQuery(1L, 5001L, IamUserType.INTERNAL, true, null, 1, 101))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void copiesRoleUserPageItemsAndValidatesViewAndTotal() {
        IamRoleUserView roleUser = new IamRoleUserView(
                1001L,
                "alice",
                "Alice",
                IamUserType.INTERNAL,
                IamUserStatus.ACTIVE,
                "Operations"
        );
        List<IamRoleUserView> items = new ArrayList<>(List.of(roleUser));
        IamRoleUserPage page = new IamRoleUserPage(items, 1);
        items.clear();

        assertThat(page.items()).containsExactly(roleUser);
        assertThatThrownBy(() -> page.items().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new IamRoleUserPage(null, 0)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IamRoleUserPage(List.of(), -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IamRoleUserView(
                null, "alice", "Alice", IamUserType.INTERNAL, IamUserStatus.ACTIVE, null
        )).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IamRoleUserView(
                1001L, "alice", "Alice", null, IamUserStatus.ACTIVE, null
        )).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IamRoleUserView(
                1001L, "alice", "Alice", IamUserType.INTERNAL, null, null
        )).isInstanceOf(NullPointerException.class);
    }

    @Test
    void validatesDataScopeAndRoleDataScopeGrantInvariants() {
        IamDataScope dataScope = new IamDataScope(
                8001L, 1L, "order:order", DataScopeType.ALL, null, null, "all orders"
        );
        IamRoleDataScopeGrant grant = new IamRoleDataScopeGrant(
                1L, 9001L, 5001L, 8001L, Instant.parse("2026-07-07T00:00:00Z")
        );

        assertThat(dataScope.scopeType()).isEqualTo(DataScopeType.ALL);
        assertThat(grant.dataScopeId()).isEqualTo(8001L);
        assertThatThrownBy(() -> new IamDataScope(null, 1L, "order:order", DataScopeType.ALL, null, null, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IamDataScope(8001L, null, "order:order", DataScopeType.ALL, null, null, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IamDataScope(8001L, 1L, null, DataScopeType.ALL, null, null, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IamDataScope(8001L, 1L, "order:order", null, null, null, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IamRoleDataScopeGrant(
                null, 9001L, 5001L, 8001L, Instant.parse("2026-07-07T00:00:00Z")
        )).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IamRoleDataScopeGrant(
                1L, null, 5001L, 8001L, Instant.parse("2026-07-07T00:00:00Z")
        )).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IamRoleDataScopeGrant(
                1L, 9001L, null, 8001L, Instant.parse("2026-07-07T00:00:00Z")
        )).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IamRoleDataScopeGrant(
                1L, 9001L, 5001L, null, Instant.parse("2026-07-07T00:00:00Z")
        )).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IamRoleDataScopeGrant(1L, 9001L, 5001L, 8001L, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void validatesEmployeeDetailAndAllowsNoOpInvalidation() {
        IamAccessInvalidationPort invalidationPort = IamAccessInvalidationPort.uncached();

        assertThatCode(() -> {
            invalidationPort.invalidateRole(1L, 5001L);
            invalidationPort.invalidateUser(1L, 1001L);
        }).doesNotThrowAnyException();

        assertThatThrownBy(() -> new IamEmployeeDetailView(null, List.of()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IamEmployeeDetailView(employeeView(), null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void acceptsInvalidationPortInPackageVisibleTestConstructor() {
        IamAccessManagementService service = new IamAccessManagementService(
                new RecordingAccessRepository(),
                IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(5001L),
                clock
        );

        assertThat(service).isNotNull();
    }

    @Test
    void addsCompatibleUsersIdempotentlyAndInvalidatesAffectedUsers() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        RecordingInvalidationPort invalidationPort = new RecordingInvalidationPort();
        repository.roles.add(role(1L, 5001L));
        repository.users.add(user(1001L, IamUserType.INTERNAL));
        IamAccessManagementService service = new IamAccessManagementService(
                repository,
                invalidationPort,
                new SequentialIdSupplier(7001L, 7002L),
                clock
        );

        service.addRoleUsers(new AddRoleUsersCommand(1L, 5001L, List.of(1001L, 1001L)));
        service.addRoleUsers(new AddRoleUsersCommand(1L, 5001L, List.of(1001L)));

        assertThat(repository.userRoleGrants).hasSize(1);
        assertThat(invalidationPort.invalidatedUsers).containsExactly(1001L);
    }

    @Test
    void addsUserToRoleResolvedByCodeAndInvalidatesUser() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        RecordingInvalidationPort invalidationPort = new RecordingInvalidationPort();
        repository.roles.add(channelRole());
        repository.users.add(user(1002L, IamUserType.EXTERNAL));
        IamAccessManagementService service = new IamAccessManagementService(
                repository,
                invalidationPort,
                new SequentialIdSupplier(7001L),
                clock
        );

        service.addUserRoleByCode(1L, 1002L, "EXTERNAL");

        assertThat(repository.userRoleGrants)
                .extracting(IamUserRoleGrant::userId, IamUserRoleGrant::roleId)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(1002L, 5002L));
        assertThat(invalidationPort.invalidatedUsers).containsExactly(1002L);
    }

    @Test
    void rejectsIncompatibleRoleUserType() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        repository.roles.add(role(1L, 5001L));
        repository.users.add(user(1002L, IamUserType.EXTERNAL));
        IamAccessManagementService service = new IamAccessManagementService(repository,
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(7001L),
                clock);

        assertThatThrownBy(() -> service.addRoleUsers(
                new AddRoleUsersCommand(1L, 5001L, List.of(1002L))))
                .isInstanceOf(IamAccessOperationException.class)
                .extracting("errorCode")
                .isEqualTo("IAM_ROLE_USER_TYPE_MISMATCH");
        assertThat(repository.userRoleGrants).isEmpty();
    }

    @Test
    void protectsLastActiveSuperAdmin() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        repository.roles.add(superAdminRole());
        repository.userRoleGrants.add(new IamUserRoleGrant(
                1L, 7001L, 1000L, 5000L, Instant.parse("2026-07-07T00:00:00Z")
        ));
        repository.activeSuperAdminCount = 1;
        IamAccessManagementService service = new IamAccessManagementService(repository,
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(),
                clock);

        assertThatThrownBy(() -> service.removeRoleUser(new RemoveRoleUserCommand(1L, 5000L, 1000L)))
                .isInstanceOf(IamAccessOperationException.class)
                .extracting("errorCode")
                .isEqualTo("IAM_LAST_SUPER_ADMIN_REQUIRED");
        assertThat(repository.removalCount).isZero();
    }

    @Test
    void removingMissingGrantIsIdempotentWithoutRepositoryDeletion() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        repository.roles.add(role(1L, 5001L));
        RecordingInvalidationPort invalidationPort = new RecordingInvalidationPort();
        IamAccessManagementService service = new IamAccessManagementService(
                repository,
                invalidationPort,
                new SequentialIdSupplier(),
                clock
        );

        assertThatCode(() -> service.removeRoleUser(new RemoveRoleUserCommand(1L, 5001L, 1001L)))
                .doesNotThrowAnyException();

        assertThat(repository.removalCount).isZero();
        assertThat(invalidationPort.invalidatedUsers).isEmpty();
    }

    @Test
    void invalidatesAuthorizationAfterGrantReplacementAndSuccessfulRemoval() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        RecordingInvalidationPort invalidationPort = new RecordingInvalidationPort();
        repository.roles.add(role(1L, 5001L));
        repository.permissions.add(permission(1L, 6001L));
        repository.users.add(user(1001L, IamUserType.INTERNAL));
        repository.userRoleGrants.add(new IamUserRoleGrant(
                1L, 7001L, 1001L, 5001L, Instant.parse("2026-07-07T00:00:00Z")
        ));
        IamAccessManagementService service = new IamAccessManagementService(
                repository,
                invalidationPort,
                new SequentialIdSupplier(7002L, 7003L),
                clock
        );

        service.replaceRolePermissions(new ReplaceRolePermissionsCommand(1L, 1L, 5001L, List.of(6001L)));
        service.replaceUserRoles(new ReplaceUserRolesCommand(1L, 1001L, List.of(5001L)));
        service.removeRoleUser(new RemoveRoleUserCommand(1L, 5001L, 1001L));

        assertThat(invalidationPort.invalidatedRoles).containsExactly(5001L);
        assertThat(invalidationPort.invalidatedUsers).containsExactly(1001L, 1001L);
        assertThat(repository.removalCount).isEqualTo(1);
    }

    @Test
    void replacesCompatibleUserRolesAndInvalidatesTheUser() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        RecordingInvalidationPort invalidationPort = new RecordingInvalidationPort();
        repository.roles.add(role(1L, 5001L));
        repository.users.add(user(1001L, IamUserType.INTERNAL));
        IamAccessManagementService service = new IamAccessManagementService(
                repository,
                invalidationPort,
                new SequentialIdSupplier(7001L),
                clock
        );

        service.replaceUserRoles(new ReplaceUserRolesCommand(1L, 1001L, List.of(5001L)));

        assertThat(repository.userRoleGrants)
                .extracting(IamUserRoleGrant::roleId)
                .containsExactly(5001L);
        assertThat(invalidationPort.invalidatedUsers).containsExactly(1001L);
    }

    @Test
    void replaceUserRolesRejectsUserOutsideActiveTenantMembership() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        repository.roles.add(role(1L, 5001L));
        IamAccessManagementService service = new IamAccessManagementService(repository,
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(7001L),
                clock);

        assertThatThrownBy(() -> service.replaceUserRoles(
                new ReplaceUserRolesCommand(1L, 1001L, List.of(5001L))))
                .isInstanceOf(IamAccessOperationException.class)
                .extracting("errorCode")
                .isEqualTo("IAM_EMPLOYEE_NOT_FOUND");
        assertThat(repository.userRoleGrants).isEmpty();
    }

    @Test
    void replaceUserRolesRejectsIncompatibleRoleUserType() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        repository.roles.add(role(1L, 5001L));
        repository.users.add(user(1002L, IamUserType.EXTERNAL));
        IamAccessManagementService service = new IamAccessManagementService(repository,
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(7001L),
                clock);

        assertThatThrownBy(() -> service.replaceUserRoles(
                new ReplaceUserRolesCommand(1L, 1002L, List.of(5001L))))
                .isInstanceOf(IamAccessOperationException.class)
                .extracting("errorCode")
                .isEqualTo("IAM_ROLE_USER_TYPE_MISMATCH");
        assertThat(repository.userRoleGrants).isEmpty();
    }

    @Test
    void replaceUserRolesProtectsLastActiveSuperAdmin() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        repository.roles.add(superAdminRole());
        repository.users.add(user(1000L, IamUserType.INTERNAL));
        repository.userRoleGrants.add(new IamUserRoleGrant(
                1L, 7001L, 1000L, 5000L, Instant.parse("2026-07-07T00:00:00Z")
        ));
        repository.activeSuperAdminCount = 1;
        IamAccessManagementService service = new IamAccessManagementService(repository,
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(),
                clock);

        assertThatThrownBy(() -> service.replaceUserRoles(
                new ReplaceUserRolesCommand(1L, 1000L, List.of())))
                .isInstanceOf(IamAccessOperationException.class)
                .extracting("errorCode")
                .isEqualTo("IAM_LAST_SUPER_ADMIN_REQUIRED");
        assertThat(repository.userRoleGrants).hasSize(1);
    }

    @Test
    void locksSuperAdminRoleBeforeSingleGrantRemoval() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        repository.roles.add(superAdminRole());
        repository.userRoleGrants.add(new IamUserRoleGrant(
                1L, 7001L, 1000L, 5000L, Instant.parse("2026-07-07T00:00:00Z")
        ));
        repository.activeSuperAdminCount = 2;
        IamAccessManagementService service = new IamAccessManagementService(repository,
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(),
                clock);

        service.removeRoleUser(new RemoveRoleUserCommand(1L, 5000L, 1000L));

        assertThat(repository.roleLockCount).isEqualTo(1);
        assertThat(repository.removalCount).isEqualTo(1);
    }

    @Test
    void locksSuperAdminRoleBeforeBulkRoleRemoval() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        repository.roles.add(superAdminRole());
        repository.users.add(user(1000L, IamUserType.INTERNAL));
        repository.userRoleGrants.add(new IamUserRoleGrant(
                1L, 7001L, 1000L, 5000L, Instant.parse("2026-07-07T00:00:00Z")
        ));
        repository.activeSuperAdminCount = 2;
        IamAccessManagementService service = new IamAccessManagementService(repository,
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(),
                clock);

        service.replaceUserRoles(new ReplaceUserRolesCommand(1L, 1000L, List.of()));

        assertThat(repository.roleLockCount).isEqualTo(1);
        assertThat(repository.userRoleGrants).isEmpty();
    }

    @Test
    void deletesRoleWithoutAssignedUsersAndClearsRoleGrants() throws NoSuchMethodException {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        RecordingInvalidationPort invalidationPort = new RecordingInvalidationPort();
        repository.roles.add(role(1L, 5001L));
        repository.rolePermissionGrants.add(new IamRolePermissionGrant(
                1L, 7001L, 5001L, 6001L, Instant.parse("2026-07-07T00:00:00Z")
        ));
        repository.roleDataScopeGrants.add(new IamRoleDataScopeGrant(
                1L, 9001L, 5001L, 8001L, Instant.parse("2026-07-07T00:00:00Z")
        ));
        IamAccessManagementService service = new IamAccessManagementService(
                repository,
                invalidationPort,
                new SequentialIdSupplier(),
                clock
        );

        service.deleteRole(permissionContext(10L, 1101L), new DeleteRoleCommand(1L, 5001L));

        assertThat(repository.roles).isEmpty();
        assertThat(repository.rolePermissionGrants).isEmpty();
        assertThat(repository.roleDataScopeGrants).isEmpty();
        assertThat(invalidationPort.invalidatedRoles).containsExactly(5001L);
        assertThat(repository.roleLockCount).isEqualTo(1);
        assertThat(IamAccessManagementService.class
                .getMethod("deleteRole", io.saasforge.security.SecurityContext.class, DeleteRoleCommand.class)
                .isAnnotationPresent(Transactional.class)).isTrue();
    }

    @Test
    void rejectsDeletingRoleThatStillHasAssignedUsers() {
        RecordingAccessRepository repository = new RecordingAccessRepository();
        repository.roles.add(role(1L, 5001L));
        repository.userRoleGrants.add(new IamUserRoleGrant(
                1L, 7001L, 1001L, 5001L, Instant.parse("2026-07-07T00:00:00Z")
        ));
        IamAccessManagementService service = new IamAccessManagementService(repository,
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(),
                clock);

        assertThatThrownBy(() -> service.deleteRole(permissionContext(10L, 1101L), new DeleteRoleCommand(1L, 5001L)))
                .isInstanceOf(IamAccessOperationException.class)
                .extracting("errorCode")
                .isEqualTo("IAM_ROLE_IN_USE");
        assertThat(repository.roles).extracting(IamRole::roleId).containsExactly(5001L);
    }

    @Test
    void rejectsDeletingMissingRole() {
        IamAccessManagementService service = new IamAccessManagementService(new RecordingAccessRepository(),
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(),
                clock);

        assertThatThrownBy(() -> service.deleteRole(permissionContext(10L, 1101L), new DeleteRoleCommand(1L, 5001L)))
                .isInstanceOf(IamAccessOperationException.class)
                .extracting("errorCode")
                .isEqualTo("IAM_ROLE_NOT_FOUND");
    }

    private static IamEmployeeOrganizationView employeeView() {
        return new IamEmployeeOrganizationView(
                1001L,
                "alice",
                "13800000000",
                "alice@example.com",
                "Alice",
                IamUserStatus.ACTIVE,
                List.of(),
                null
        );
    }

    private static IamRole role(Long tenantId, Long roleId) {
        return new IamRole(
                tenantId,
                roleId,
                "OPERATIONS",
                "Operations",
                IamUserType.INTERNAL,
                IamRoleStatus.ACTIVE,
                "operations role",
                Instant.parse("2026-07-07T00:00:00Z"),
                Instant.parse("2026-07-07T00:00:00Z")
        );
    }

    private static IamRole superAdminRole() {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return new IamRole(
                1L, 5000L, "SUPER_ADMIN", "Super administrator", IamUserType.INTERNAL,
                IamRoleStatus.ACTIVE, null, now, now
        );
    }

    private static IamRole channelRole() {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return new IamRole(
                1L, 5002L, "EXTERNAL", "Channel user", IamUserType.EXTERNAL,
                IamRoleStatus.ACTIVE, null, now, now
        );
    }

    private static IamUser user(Long userId, IamUserType userType) {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return new IamUser(
                userId, userType, "user-" + userId, null, null, "hash", "User " + userId,
                IamUserStatus.ACTIVE, false, null, now, now,
                MetadataMaintenanceActor.system("test:IamAccessManagementServiceTest"),
                MetadataMaintenanceActor.system("test:IamAccessManagementServiceTest"),
                0L);
    }

    private static IamPermission permission(Long tenantId, Long permissionId) {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return new IamPermission(
                tenantId, 1L, MetadataScope.TENANT, permissionId, "iam:test:read", "Test",
                IamPermissionType.API, "iam:test", "read", IamPermissionStatus.ACTIVE, false,
                IamApiKeyPermissionRiskLevel.FORBIDDEN, null, now, now
        , MetadataMaintenanceActor.system("fixture:IamAccessManagementServiceTest"), MetadataMaintenanceActor.system("fixture:IamAccessManagementServiceTest"), 0L);
    }

    private static IamDataScope dataScope(
            Long tenantId,
            Long dataScopeId,
            String resourceCode,
            DataScopeType scopeType
    ) {
        return new IamDataScope(dataScopeId, tenantId, resourceCode, scopeType, null, null, null);
    }

    private static final class RecordingAccessRepository implements IamAccessRepository {
        @Override
        public io.saasforge.iam.core.access.IamAccessProfile findAccessProfile(
                Long tenantId, io.saasforge.iam.core.user.IamUser user, Long appId) {
            return findAccessProfile(tenantId, user.userId(), appId);
        }


        private final List<IamRole> roles = new ArrayList<>();
        private final List<IamPermission> permissions = new ArrayList<>();
        private final List<IamUser> users = new ArrayList<>();
        private final List<IamRolePermissionGrant> rolePermissionGrants = new ArrayList<>();
        private final List<IamUserRoleGrant> userRoleGrants = new ArrayList<>();
        private final List<IamDataScope> dataScopes = new ArrayList<>();
        private final List<IamRoleDataScopeGrant> roleDataScopeGrants = new ArrayList<>();
        private long activeSuperAdminCount;
        private int removalCount;
        private int roleLockCount;
        private final List<String> roleReplacementEvents = new ArrayList<>();

        @Override
        public io.saasforge.iam.core.access.IamAccessProfile findAccessProfile(
                Long tenantId,
                Long userId,
                Long appId
        ) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public void saveRole(IamRole role) {
            roles.removeIf(value -> value.roleId().equals(role.roleId()));
            roles.add(role);
        }

        @Override
        public boolean updatePermission(IamPermission permission, long expectedVersionNo) {
            var existing = permissions.stream().filter(value -> value.permissionId().equals(permission.permissionId())
                    && java.util.Objects.equals(value.appId(), permission.appId())
                    && java.util.Objects.equals(value.tenantId(), permission.tenantId())
                    && value.metadataScope() == permission.metadataScope() && value.versionNo() == expectedVersionNo).findFirst();
            if (existing.isEmpty()) return false;
            permissions.remove(existing.orElseThrow());
            permissions.add(permission);
            return true;
        }

        @Override
        public void insertPermission(IamPermission permission) {
            permissions.removeIf(value -> value.permissionId().equals(permission.permissionId()));
            permissions.add(permission);
        }

        @Override
        public Optional<IamRole> findRoleById(Long tenantId, Long roleId) {
            return roles.stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.roleId().equals(roleId))
                    .findFirst();
        }

        @Override
        public Optional<IamRole> findRoleByCode(Long tenantId, String roleCode) {
            return roles.stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.roleCode().equals(roleCode))
                    .findFirst();
        }

        @Override
        public Optional<IamRole> lockRoleById(Long tenantId, Long roleId) {
            roleLockCount++;
            roleReplacementEvents.add("lock");
            return findRoleById(tenantId, roleId);
        }

        @Override
        public Optional<IamPermission> findPermissionById(Long tenantId, Long appId, Long permissionId) {
            return permissions.stream()
                    .filter(value -> value.permissionId().equals(permissionId))
                    .filter(value -> value.appId() == null || value.appId().equals(appId))
                    .filter(value -> value.tenantId() == null || value.tenantId().equals(tenantId))
                    .findFirst();
        }

        @Override
        public Optional<IamUser> findUserById(Long tenantId, Long userId) {
            return users.stream().filter(value -> value.userId().equals(userId)).findFirst();
        }

        @Override
        public List<IamRole> findRolesByUserId(Long tenantId, Long userId) {
            return userRoleGrants.stream()
                    .filter(grant -> grant.tenantId().equals(tenantId) && grant.userId().equals(userId))
                    .map(IamUserRoleGrant::roleId)
                    .distinct()
                    .flatMap(roleId -> roles.stream().filter(role -> role.roleId().equals(roleId)))
                    .toList();
        }

        @Override
        public boolean userHasRole(Long tenantId, Long userId, Long roleId) {
            return userRoleGrants.stream()
                    .anyMatch(value -> value.tenantId().equals(tenantId)
                            && value.userId().equals(userId)
                            && value.roleId().equals(roleId));
        }

        @Override
        public long countActiveUsersByRoleCode(Long tenantId, String roleCode) {
            return activeSuperAdminCount;
        }

        @Override
        public long countUserRoles(Long tenantId, Long roleId) {
            return userRoleGrants.stream()
                    .filter(grant -> grant.tenantId().equals(tenantId) && grant.roleId().equals(roleId))
                    .count();
        }

        @Override
        public void deleteRole(Long tenantId, Long roleId, IamScopeChangeSource source) {
            roles.removeIf(value -> value.tenantId().equals(tenantId) && value.roleId().equals(roleId));
            rolePermissionGrants.removeIf(grant -> grant.tenantId().equals(tenantId) && grant.roleId().equals(roleId));
            roleDataScopeGrants.removeIf(grant -> grant.tenantId().equals(tenantId) && grant.roleId().equals(roleId));
        }

        @Override
        public List<IamRole> findRoles(Long tenantId) {
            return roles.stream().filter(value -> value.tenantId().equals(tenantId)).toList();
        }

        private List<IamPermission> permissionsForTenant(Long tenantId) {
            return permissions.stream()
                    .filter(value -> value.tenantId() == null || value.tenantId().equals(tenantId))
                    .toList();
        }

        @Override
        public List<IamPermission> findPermissions(Long tenantId, Long appId, IamPermissionType permissionType) {
            return permissionsForTenant(tenantId).stream()
                    .filter(value -> appId.equals(value.appId()))
                    .filter(value -> permissionType == null || value.permissionType() == permissionType)
                    .toList();
        }

        @Override
        public void removeRolePermissions(Long tenantId, Long roleId, List<Long> permissionIds) {
            throw new UnsupportedOperationException("unused by this fixture");
        }

        @Override
        public void replaceRolePermissions(Long tenantId, Long roleId, List<IamRolePermissionGrant> grants) {
            roleReplacementEvents.add("replace-permissions");
            rolePermissionGrants.removeIf(value -> value.tenantId().equals(tenantId) && value.roleId().equals(roleId));
            rolePermissionGrants.addAll(grants);
        }

        @Override
        public List<IamDataScope> findDataScopes(Long tenantId) {
            return dataScopes.stream().filter(scope -> scope.tenantId().equals(tenantId)).toList();
        }

        @Override
        public void changeRoleDataScopes(Long tenantId, Long roleId, java.util.List<Long> removedScopeIds,
                List<IamRoleDataScopeGrant> grants, IamScopeChangeSource source) {
            roleReplacementEvents.add("replace-data-scopes");
            assertThat(source.sourceAppId()).isEqualTo(10L);
            assertThat(source.actorId()).isEqualTo(1101L);
            assertThat(source.traceId()).isEqualTo("audit-test");
            roleDataScopeGrants.removeIf(grant -> grant.tenantId().equals(tenantId)
                    && grant.roleId().equals(roleId) && removedScopeIds.contains(grant.dataScopeId()));
            roleDataScopeGrants.addAll(grants);
        }

        @Override
        public void replaceUserRoles(Long tenantId, Long userId, List<IamUserRoleGrant> grants) {
            userRoleGrants.removeIf(value -> value.tenantId().equals(tenantId) && value.userId().equals(userId));
            userRoleGrants.addAll(grants);
        }

        @Override
        public List<IamUserRoleGrant> addUserRoles(List<IamUserRoleGrant> grants) {
            List<IamUserRoleGrant> inserted = grants.stream()
                    .filter(grant -> !userHasRole(grant.tenantId(), grant.userId(), grant.roleId()))
                    .toList();
            userRoleGrants.addAll(inserted);
            return inserted;
        }

        @Override
        public void removeUserRole(Long tenantId, Long userId, Long roleId) {
            removalCount++;
            userRoleGrants.removeIf(value -> value.tenantId().equals(tenantId)
                    && value.userId().equals(userId)
                    && value.roleId().equals(roleId));
        }

        @Override
        public io.saasforge.iam.application.IamRoleUserPage findRoleUsers(io.saasforge.iam.application.IamRoleUserQuery query) {
                throw new UnsupportedOperationException("findRoleUsers is not implemented");
            }

        @Override
        public void deleteUserRolesByTenantId(Long tenantId) {
                throw new UnsupportedOperationException("deleteUserRolesByTenantId is not implemented");
            }

        @Override
        public java.util.Optional<io.saasforge.iam.core.access.IamPermission> findPermissionForMetadataOwner(
                io.saasforge.metadata.MetadataScope scope, Long appId, Long tenantId, String code) {
            return findPermissions(tenantId, appId, null).stream()
                    .filter(permission -> permission.permissionCode().equals(code))
                    .filter(permission -> permission.metadataScope() == io.saasforge.metadata.MetadataScope.GLOBAL
                            || scope != io.saasforge.metadata.MetadataScope.GLOBAL
                            && permission.metadataScope() == io.saasforge.metadata.MetadataScope.APP
                            && java.util.Objects.equals(permission.appId(), appId)
                            || scope == io.saasforge.metadata.MetadataScope.TENANT
                            && java.util.Objects.equals(permission.appId(), appId) && java.util.Objects.equals(permission.tenantId(), tenantId))
                    .sorted(java.util.Comparator.comparingInt(permission -> -permission.metadataScope().ordinal())).findFirst();
        }

        @Override
        public java.util.Optional<io.saasforge.iam.core.access.IamPermission> findPermissionByCode(Long tenantId, Long appId, String permissionCode) {
                throw new UnsupportedOperationException("findPermissionByCode is not implemented");
            }

        @Override
        public java.util.List<Long> findRolePermissionIds(Long tenantId, Long roleId) {
                return java.util.List.of();
            }

        @Override
        public java.util.Set<String> findApiKeyEnabledPermissionCodes(Long tenantId, Long appId) {
                return java.util.Set.of();
            }

        @Override
        public void saveDataScope(io.saasforge.iam.core.access.IamDataScope dataScope) {
                throw new UnsupportedOperationException("saveDataScope is not implemented");
            }

        @Override
        public java.util.Optional<io.saasforge.iam.core.access.IamDataScope> findDataScope(
                    Long tenantId,
                    String resourceCode,
                    io.saasforge.security.DataScopeType scopeType,
                    String bindingType,
                    String bindingId
            ) {
                throw new UnsupportedOperationException("findDataScope is not implemented");
            }

        @Override
        public List<Long> findRoleDataScopeIds(Long tenantId, Long roleId) {
            roleReplacementEvents.add("read-data-scopes");
            return roleDataScopeGrants.stream()
                    .filter(grant -> grant.tenantId().equals(tenantId) && grant.roleId().equals(roleId))
                    .map(IamRoleDataScopeGrant::dataScopeId)
                    .toList();
            }

        @Override
        public java.util.List<io.saasforge.iam.core.access.IamRolePermissionGrant> addRolePermissions(java.util.List<io.saasforge.iam.core.access.IamRolePermissionGrant> grants) {
                throw new UnsupportedOperationException("addRolePermissions is not implemented");
            }
    }

    private static final class RecordingInvalidationPort implements IamAccessInvalidationPort {

        private final List<Long> invalidatedRoles = new ArrayList<>();
        private final List<Long> invalidatedUsers = new ArrayList<>();

        @Override
        public void invalidateRole(Long tenantId, Long roleId) {
            invalidatedRoles.add(roleId);
        }

        @Override
        public void invalidateUser(Long tenantId, Long userId) {
            invalidatedUsers.add(userId);
        }
    }
}
