package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamScopeChangeSource;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;


import io.saasforge.error.ErrorType;
import io.saasforge.iam.core.access.IamAccessProfile;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.access.IamRolePermissionGrant;
import io.saasforge.iam.core.access.IamRoleStatus;
import io.saasforge.iam.core.access.IamUserRoleGrant;
import io.saasforge.iam.core.app.IamApp;
import io.saasforge.iam.core.app.IamTenantAppGrant;
import io.saasforge.iam.core.organization.IamOrgMember;
import io.saasforge.iam.core.organization.IamOrgMemberStatus;
import io.saasforge.iam.core.organization.IamOrgStatus;
import io.saasforge.iam.core.organization.IamOrgType;
import io.saasforge.iam.core.organization.IamOrgUnit;
import io.saasforge.iam.core.organization.IamPosition;
import io.saasforge.iam.core.tenant.IamTenant;
import io.saasforge.iam.core.tenant.IamTenantIsolationMode;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;
import io.saasforge.iam.core.tenant.IamUserTenant;
import io.saasforge.iam.core.tenant.IamUserTenantStatus;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.iam.port.IamOrganizationRepository;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserSearchPage;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import io.saasforge.security.TenantIds;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

class IamTenantManagementServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-21T08:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Long OPERATOR_ID = 1001L;
    private static final Long APP_ID = 10L;

    private final Clock clock = CLOCK;

    @Test
    void exposesStableErrorCodes() {
        assertThat(IamTenantManagementException.adminRequired())
                .extracting(IamTenantManagementException::errorCode, IamTenantManagementException::errorType)
                .containsExactly("IAM_TENANT_ADMIN_REQUIRED", ErrorType.FORBIDDEN);
        assertThat(IamTenantManagementException.notFound(9001L))
                .extracting(IamTenantManagementException::errorCode, IamTenantManagementException::errorType)
                .containsExactly("IAM_TENANT_NOT_FOUND", ErrorType.NOT_FOUND);
        assertThat(IamTenantManagementException.duplicateCode("acme"))
                .extracting(IamTenantManagementException::errorCode, IamTenantManagementException::errorType)
                .containsExactly("IAM_TENANT_CODE_DUPLICATE", ErrorType.CONFLICT);
        assertThat(IamTenantManagementException.invalidType())
                .extracting(IamTenantManagementException::errorCode, IamTenantManagementException::errorType)
                .containsExactly("IAM_TENANT_TYPE_INVALID", ErrorType.BAD_REQUEST);
        assertThat(IamTenantManagementException.builtinProtected())
                .extracting(IamTenantManagementException::errorCode, IamTenantManagementException::errorType)
                .containsExactly("IAM_BUILTIN_TENANT_PROTECTED", ErrorType.CONFLICT);
        assertThat(IamTenantManagementException.currentTenantProtected())
                .extracting(IamTenantManagementException::errorCode, IamTenantManagementException::errorType)
                .containsExactly("IAM_CURRENT_TENANT_PROTECTED", ErrorType.CONFLICT);
        assertThat(IamTenantManagementException.inUse(9001L))
                .extracting(IamTenantManagementException::errorCode, IamTenantManagementException::errorType)
                .containsExactly("IAM_TENANT_IN_USE", ErrorType.CONFLICT);
        assertThat(IamTenantManagementException.appNotFound(7001L))
                .extracting(IamTenantManagementException::errorCode, IamTenantManagementException::errorType)
                .containsExactly("IAM_APP_NOT_FOUND", ErrorType.NOT_FOUND);
        assertThat(IamTenantManagementException.currentAppUnbind())
                .extracting(IamTenantManagementException::errorCode, IamTenantManagementException::errorType)
                .containsExactly("IAM_TENANT_CURRENT_APP_UNBIND", ErrorType.CONFLICT);
    }

    @Test
    void exposesTenantUserErrorCodes() {
        assertThat(IamTenantManagementException.userNotFound())
                .extracting(IamTenantManagementException::errorCode, IamTenantManagementException::errorType)
                .containsExactly("IAM_USER_NOT_FOUND", ErrorType.NOT_FOUND);
        assertThat(IamTenantManagementException.alreadyBound(2002L))
                .extracting(IamTenantManagementException::errorCode, IamTenantManagementException::errorType)
                .containsExactly("IAM_TENANT_USER_ALREADY_BOUND", ErrorType.CONFLICT);
        assertThat(IamTenantManagementException.notBound(2002L))
                .extracting(IamTenantManagementException::errorCode, IamTenantManagementException::errorType)
                .containsExactly("IAM_TENANT_USER_NOT_BOUND", ErrorType.NOT_FOUND);
        assertThat(IamTenantManagementException.selfUnbind())
                .extracting(IamTenantManagementException::errorCode, IamTenantManagementException::errorType)
                .containsExactly("IAM_TENANT_USER_SELF_UNBIND", ErrorType.CONFLICT);
        assertThat(IamTenantManagementException.keywordRequired())
                .extracting(IamTenantManagementException::errorCode, IamTenantManagementException::errorType)
                .containsExactly("IAM_TENANT_USER_KEYWORD_REQUIRED", ErrorType.BAD_REQUEST);
    }

    @Test
    void bindCommandDeduplicatesUserIdsAndAllowsEmptyList() {
        BindManagedTenantUsersCommand command = new BindManagedTenantUsersCommand(9L, List.of(2002L, 2003L, 2002L));

        assertThat(command.tenantId()).isEqualTo(9L);
        assertThat(command.userIds()).containsExactly(2002L, 2003L);
        assertThat(command.grantSuperAdmin()).isFalse();
        assertThat(new BindManagedTenantUsersCommand(9L, List.of()).userIds()).isEmpty();
    }

    @Test
    void rejectsAdminTenantTypeOnCreateCommand() {
        assertThatThrownBy(() -> new CreateManagedTenantCommand(
                1001L,
                "acme",
                "Acme",
                IamTenantType.ADMIN,
                IamTenantStatus.ACTIVE,
                List.of(1L)
        ))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_TENANT_TYPE_INVALID");
    }

    @Test
    void createsTenantWithRootOrgSuperAdminAndOperatorBinding() throws NoSuchMethodException {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp());

        IamManagedTenantView view = fixture.service.createTenant(adminContext(), createCommand());

        assertThat(view.tenantId()).isEqualTo(9001L);
        assertThat(view.tenantCode()).isEqualTo("acme");
        assertThat(view.tenantName()).isEqualTo("Acme");
        assertThat(view.tenantType()).isEqualTo(IamTenantType.PLATFORM);
        assertThat(view.tenantType()).isNotEqualTo(IamTenantType.ADMIN);
        assertThat(view.status()).isEqualTo(IamTenantStatus.ACTIVE);
        assertThat(view.isolationMode()).isEqualTo(IamTenantIsolationMode.SHARED_SCHEMA);
        assertThat(view.builtin()).isFalse();
        assertThat(view.apps())
                .extracting(
                        IamManagedTenantAppView::appId,
                        IamManagedTenantAppView::appCode,
                        IamManagedTenantAppView::appName,
                        IamManagedTenantAppView::status
                )
                .containsExactly(tuple(APP_ID, "platform", "Platform Console", "ACTIVE"));
        assertThat(view.createdAt()).isEqualTo(NOW);
        assertThat(view.updatedAt()).isEqualTo(NOW);

        IamTenant savedTenant = fixture.tenants.tenants.getFirst();
        assertThat(savedTenant.tenantType()).isNotEqualTo(IamTenantType.ADMIN);
        assertThat(savedTenant.isolationMode()).isEqualTo(IamTenantIsolationMode.SHARED_SCHEMA);

        IamOrgUnit root = fixture.orgs.orgUnits.getFirst();
        assertThat(root.orgCode()).isEqualTo("ROOT");
        assertThat(root.orgName()).isEqualTo("全公司");
        assertThat(root.parentId()).isNull();
        assertThat(root.path()).isEqualTo("/" + root.orgId());
        assertThat(root.orgId()).isEqualTo(2001L);
        assertThat(root.orgType()).isEqualTo(IamOrgType.PLATFORM);
        assertThat(root.level()).isEqualTo(0);
        assertThat(root.status()).isEqualTo(IamOrgStatus.ACTIVE);

        assertThat(fixture.memberships.memberships)
                .extracting(IamUserTenant::userId, IamUserTenant::tenantId, IamUserTenant::status)
                .containsExactly(tuple(OPERATOR_ID, 9001L, IamUserTenantStatus.ACTIVE));

        assertThat(fixture.access.roles)
                .extracting(IamRole::roleCode, IamRole::roleName, IamRole::userType)
                .containsExactly(tuple("SUPER_ADMIN", "超级管理员", IamUserType.INTERNAL));
        assertThat(fixture.access.userRoleGrants)
                .extracting(IamUserRoleGrant::userId, IamUserRoleGrant::roleId)
                .containsExactly(tuple(OPERATOR_ID, 5001L));

        assertThat(fixture.orgs.members)
                .extracting(IamOrgMember::userId, IamOrgMember::orgId, IamOrgMember::primaryMember, IamOrgMember::leader)
                .containsExactly(tuple(OPERATOR_ID, 2001L, true, false));

        assertThat(fixture.apps.grantsByTenantId.get(9001L))
                .extracting(IamTenantAppGrant::appId, IamTenantAppGrant::status)
                .containsExactly(tuple(APP_ID, "ACTIVE"));

        assertThat(IamTenantManagementService.class
                .getMethod("createTenant", SecurityContext.class, CreateManagedTenantCommand.class)
                .isAnnotationPresent(Transactional.class)).isTrue();
    }

    @Test
    void rejectsCreateWhenCurrentTenantIsNotAdminEvenForSuperAdmin() {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp());

        assertThatThrownBy(() -> fixture.service.createTenant(platformSuperAdminContext(), createCommand()))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_TENANT_ADMIN_REQUIRED");
        assertThat(fixture.tenants.tenants).isEmpty();
        assertThat(fixture.orgs.orgUnits).isEmpty();
        assertThat(fixture.memberships.memberships).isEmpty();
        assertThat(fixture.access.roles).isEmpty();
    }

    @Test
    void rejectsDuplicateTenantCode() {
        Fixture fixture = fixture();
        fixture.tenants.save(new IamTenant(
                2L,
                "acme",
                "Existing",
                IamTenantType.PLATFORM,
                IamTenantStatus.ACTIVE,
                IamTenantIsolationMode.SHARED_SCHEMA,
                NOW,
                NOW
        ));

        assertThatThrownBy(() -> fixture.service.createTenant(adminContext(), createCommand()))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_TENANT_CODE_DUPLICATE");
        assertThat(fixture.tenants.tenants).hasSize(1);
        assertThat(fixture.orgs.orgUnits).isEmpty();
    }

    @Test
    void rejectsUnknownAppId() {
        Fixture fixture = fixture();

        assertThatThrownBy(() -> fixture.service.createTenant(
                adminContext(),
                new CreateManagedTenantCommand(
                        OPERATOR_ID,
                        "acme",
                        "Acme",
                        IamTenantType.PLATFORM,
                        IamTenantStatus.ACTIVE,
                        List.of(99L)
                )
        ))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_APP_NOT_FOUND");
        assertThat(fixture.tenants.tenants).isEmpty();
    }

    @Test
    void listAppsReturnsActiveAppsForAdminTenant() {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp(), new IamApp(11L, "app-b", "Secondary App", "DISABLED"));

        assertThat(fixture.service.listApps(adminContext()))
                .extracting(IamApp::appId, IamApp::appCode, IamApp::status)
                .containsExactly(tuple(APP_ID, "platform", "ACTIVE"));
        assertThatThrownBy(() -> fixture.service.listApps(platformSuperAdminContext()))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_TENANT_ADMIN_REQUIRED");
    }

    @Test
    void listTenantsFillsGrantedAppsAndMarksBuiltinAdmin() {
        Fixture fixture = fixture();
        fixture.tenants.save(new IamTenant(
                TenantIds.DEFAULT_ADMIN_TENANT_ID,
                "admin",
                "Admin",
                IamTenantType.ADMIN,
                IamTenantStatus.ACTIVE,
                IamTenantIsolationMode.SHARED_SCHEMA,
                NOW,
                NOW
        ));
        fixture.tenants.save(new IamTenant(
                9001L,
                "acme",
                "Acme",
                IamTenantType.PLATFORM,
                IamTenantStatus.ACTIVE,
                IamTenantIsolationMode.SHARED_SCHEMA,
                NOW,
                NOW
        ));
        fixture.apps.seed(saasforgeApp());
        fixture.apps.replaceGrants(9001L, List.of(new IamTenantAppGrant(
                8001L, 9001L, APP_ID, "ACTIVE", NOW, null, NOW, NOW, 0L
        )));

        List<IamManagedTenantView> views = fixture.service.listTenants(adminContext());

        assertThat(views)
                .extracting(IamManagedTenantView::tenantId, IamManagedTenantView::builtin)
                .containsExactly(tuple(1L, true), tuple(9001L, false));
        assertThat(views.getFirst().apps()).isEmpty();
        assertThat(views.get(1).apps())
                .extracting(
                        IamManagedTenantAppView::appId,
                        IamManagedTenantAppView::appCode,
                        IamManagedTenantAppView::appName,
                        IamManagedTenantAppView::status
                )
                .containsExactly(tuple(APP_ID, "platform", "Platform Console", "ACTIVE"));
    }

    @Test
    void updatesNameTypeStatusAndAppGrants() throws NoSuchMethodException {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp(), new IamApp(11L, "app-b", "Secondary App", "ACTIVE"));
        IamManagedTenantView created = fixture.service.createTenant(adminContext(), createCommand());

        IamManagedTenantView view = fixture.service.updateTenant(
                adminContext(),
                new UpdateManagedTenantCommand(
                        created.tenantId(),
                        "Acme Ltd",
                        IamTenantType.ORGANIZATION,
                        IamTenantStatus.DISABLED,
                        List.of(11L)
                )
        );

        assertThat(view.tenantId()).isEqualTo(9001L);
        assertThat(view.tenantCode()).isEqualTo("acme");
        assertThat(view.tenantName()).isEqualTo("Acme Ltd");
        assertThat(view.tenantType()).isEqualTo(IamTenantType.ORGANIZATION);
        assertThat(view.status()).isEqualTo(IamTenantStatus.DISABLED);
        assertThat(view.isolationMode()).isEqualTo(IamTenantIsolationMode.SHARED_SCHEMA);
        assertThat(view.builtin()).isFalse();
        assertThat(view.apps())
                .extracting(
                        IamManagedTenantAppView::appId,
                        IamManagedTenantAppView::appCode,
                        IamManagedTenantAppView::appName,
                        IamManagedTenantAppView::status
                )
                .containsExactly(tuple(11L, "app-b", "Secondary App", "ACTIVE"));

        IamTenant saved = fixture.tenants.findById(9001L).orElseThrow();
        assertThat(saved.tenantName()).isEqualTo("Acme Ltd");
        assertThat(saved.tenantType()).isEqualTo(IamTenantType.ORGANIZATION);
        assertThat(saved.status()).isEqualTo(IamTenantStatus.DISABLED);
        assertThat(saved.updatedAt()).isEqualTo(NOW);

        assertThat(fixture.apps.grantsByTenantId.get(9001L))
                .extracting(IamTenantAppGrant::appId, IamTenantAppGrant::status)
                .containsExactly(tuple(11L, "ACTIVE"));

        assertThat(IamTenantManagementService.class
                .getMethod("updateTenant", SecurityContext.class, UpdateManagedTenantCommand.class)
                .isAnnotationPresent(Transactional.class)).isTrue();
    }

    @Test
    void rejectsUnbindingCurrentAppFromCurrentTenant() {
        Fixture fixture = fixture();
        fixture.tenants.save(new IamTenant(
                TenantIds.DEFAULT_ADMIN_TENANT_ID,
                "admin",
                "Admin",
                IamTenantType.ADMIN,
                IamTenantStatus.ACTIVE,
                IamTenantIsolationMode.SHARED_SCHEMA,
                NOW,
                NOW
        ));
        fixture.apps.seed(saasforgeApp(), new IamApp(11L, "app-b", "Secondary App", "ACTIVE"));
        fixture.apps.replaceGrants(TenantIds.DEFAULT_ADMIN_TENANT_ID, List.of(
                new IamTenantAppGrant(8001L, TenantIds.DEFAULT_ADMIN_TENANT_ID, APP_ID, "ACTIVE", NOW, null, NOW, NOW, 0L),
                new IamTenantAppGrant(8002L, TenantIds.DEFAULT_ADMIN_TENANT_ID, 11L, "ACTIVE", NOW, null, NOW, NOW, 0L)
        ));

        assertThatThrownBy(() -> fixture.service.updateTenant(
                adminContext(APP_ID),
                new UpdateManagedTenantCommand(
                        TenantIds.DEFAULT_ADMIN_TENANT_ID,
                        "Admin",
                        IamTenantType.ADMIN,
                        IamTenantStatus.ACTIVE,
                        List.of(11L)
                )
        ))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_TENANT_CURRENT_APP_UNBIND");

        assertThat(fixture.apps.grantsByTenantId.get(TenantIds.DEFAULT_ADMIN_TENANT_ID))
                .extracting(IamTenantAppGrant::appId, IamTenantAppGrant::status)
                .containsExactly(tuple(APP_ID, "ACTIVE"), tuple(11L, "ACTIVE"));
    }

    @Test
    void protectsBuiltinAdminFromTypeChangeDisableAndDelete() {
        Fixture fixture = fixture();
        fixture.tenants.save(new IamTenant(
                TenantIds.DEFAULT_ADMIN_TENANT_ID,
                "admin",
                "Admin",
                IamTenantType.ADMIN,
                IamTenantStatus.ACTIVE,
                IamTenantIsolationMode.SHARED_SCHEMA,
                NOW,
                NOW
        ));
        fixture.apps.seed(saasforgeApp());

        assertThatThrownBy(() -> fixture.service.updateTenant(
                adminContext(),
                new UpdateManagedTenantCommand(
                        TenantIds.DEFAULT_ADMIN_TENANT_ID,
                        "Admin Renamed",
                        IamTenantType.PLATFORM,
                        IamTenantStatus.ACTIVE,
                        List.of(APP_ID)
                )
        ))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_BUILTIN_TENANT_PROTECTED");

        assertThatThrownBy(() -> fixture.service.updateTenant(
                adminContext(),
                new UpdateManagedTenantCommand(
                        TenantIds.DEFAULT_ADMIN_TENANT_ID,
                        "Admin",
                        IamTenantType.PLATFORM,
                        IamTenantStatus.DISABLED,
                        List.of()
                )
        ))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_BUILTIN_TENANT_PROTECTED");

        assertThatThrownBy(() -> fixture.service.deleteTenant(
                adminContext(),
                new DeleteManagedTenantCommand(TenantIds.DEFAULT_ADMIN_TENANT_ID)
        ))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_BUILTIN_TENANT_PROTECTED");

        IamTenant unchanged = fixture.tenants.findById(TenantIds.DEFAULT_ADMIN_TENANT_ID).orElseThrow();
        assertThat(unchanged.tenantName()).isEqualTo("Admin");
        assertThat(unchanged.tenantType()).isEqualTo(IamTenantType.ADMIN);
        assertThat(unchanged.status()).isEqualTo(IamTenantStatus.ACTIVE);
        assertThat(fixture.tenants.tenants).hasSize(1);
    }

    @Test
    void rejectsDeletingCurrentTenantEvenWhenItIsNotBuiltin() {
        Fixture fixture = fixture();
        Long currentTenantId = 42L;
        fixture.tenants.save(new IamTenant(
                currentTenantId,
                "admin-alt",
                "Admin Alt",
                IamTenantType.ADMIN,
                IamTenantStatus.ACTIVE,
                IamTenantIsolationMode.SHARED_SCHEMA,
                NOW,
                NOW
        ));

        assertThatThrownBy(() -> fixture.service.deleteTenant(
                adminContext(currentTenantId, APP_ID),
                new DeleteManagedTenantCommand(currentTenantId)
        ))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_CURRENT_TENANT_PROTECTED");

        assertThat(fixture.tenants.findById(currentTenantId)).isPresent();
    }

    @Test
    void updatesBuiltinAdminNameWhileKeepingAdminType() {
        Fixture fixture = fixture();
        fixture.tenants.save(new IamTenant(
                TenantIds.DEFAULT_ADMIN_TENANT_ID,
                "admin",
                "Admin",
                IamTenantType.ADMIN,
                IamTenantStatus.ACTIVE,
                IamTenantIsolationMode.SHARED_SCHEMA,
                NOW,
                NOW
        ));
        fixture.apps.seed(saasforgeApp());

        IamManagedTenantView view = fixture.service.updateTenant(
                adminContext(),
                new UpdateManagedTenantCommand(
                        TenantIds.DEFAULT_ADMIN_TENANT_ID,
                        "Admin Renamed",
                        IamTenantType.ADMIN,
                        IamTenantStatus.ACTIVE,
                        List.of(APP_ID)
                )
        );

        assertThat(view.tenantId()).isEqualTo(TenantIds.DEFAULT_ADMIN_TENANT_ID);
        assertThat(view.tenantName()).isEqualTo("Admin Renamed");
        assertThat(view.tenantType()).isEqualTo(IamTenantType.ADMIN);
        assertThat(view.status()).isEqualTo(IamTenantStatus.ACTIVE);
        assertThat(view.builtin()).isTrue();

        IamTenant saved = fixture.tenants.findById(TenantIds.DEFAULT_ADMIN_TENANT_ID).orElseThrow();
        assertThat(saved.tenantName()).isEqualTo("Admin Renamed");
        assertThat(saved.tenantType()).isEqualTo(IamTenantType.ADMIN);
        assertThat(saved.status()).isEqualTo(IamTenantStatus.ACTIVE);
    }

    @Test
    void rejectsAdminTenantTypeOnUpdateForNonBuiltin() {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp());
        IamManagedTenantView created = fixture.service.createTenant(adminContext(), createCommand());

        assertThatThrownBy(() -> fixture.service.updateTenant(
                adminContext(),
                new UpdateManagedTenantCommand(
                        created.tenantId(),
                        "Acme",
                        IamTenantType.ADMIN,
                        IamTenantStatus.ACTIVE,
                        List.of(APP_ID)
                )
        ))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_TENANT_TYPE_INVALID");

        IamTenant unchanged = fixture.tenants.findById(created.tenantId()).orElseThrow();
        assertThat(unchanged.tenantType()).isEqualTo(IamTenantType.PLATFORM);
        assertThat(unchanged.tenantName()).isEqualTo("Acme");
    }

    @Test
    void deletesTenantWhenOnlyBootstrapDataRemains() throws NoSuchMethodException {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp());
        IamManagedTenantView created = fixture.service.createTenant(adminContext(), createCommand());

        fixture.service.deleteTenant(adminContext(), new DeleteManagedTenantCommand(created.tenantId()));

        assertThat(fixture.tenants.tenants).isEmpty();
        assertThat(fixture.orgs.orgUnits).isEmpty();
        assertThat(fixture.orgs.members).isEmpty();
        assertThat(fixture.memberships.memberships).isEmpty();
        assertThat(fixture.access.roles).isEmpty();
        assertThat(fixture.access.userRoleGrants).isEmpty();
        assertThat(fixture.apps.grantsByTenantId).doesNotContainKey(created.tenantId());

        assertThat(IamTenantManagementService.class
                .getMethod("deleteTenant", SecurityContext.class, DeleteManagedTenantCommand.class)
                .isAnnotationPresent(Transactional.class)).isTrue();
    }

    @Test
    void rejectsDeleteWhenExtraMemberExists() {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp());
        IamManagedTenantView created = fixture.service.createTenant(adminContext(), createCommand());
        fixture.memberships.save(new IamUserTenant(
                7101L,
                2002L,
                created.tenantId(),
                IamUserTenantStatus.ACTIVE,
                NOW,
                NOW
        ));

        assertThatThrownBy(() -> fixture.service.deleteTenant(
                adminContext(),
                new DeleteManagedTenantCommand(created.tenantId())
        ))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_TENANT_IN_USE");

        assertThat(fixture.tenants.findById(created.tenantId())).isPresent();
        assertThat(fixture.memberships.memberships).hasSize(2);
        assertThat(fixture.orgs.orgUnits).isNotEmpty();
        assertThat(fixture.access.roles).isNotEmpty();
    }

    @Test
    void rejectsDeleteWhenExtraRoleExists() {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp());
        IamManagedTenantView created = fixture.service.createTenant(adminContext(), createCommand());
        fixture.access.saveRole(new IamRole(
                created.tenantId(),
                5002L,
                "OPERATOR",
                "操作员",
                IamUserType.INTERNAL,
                IamRoleStatus.ACTIVE,
                null,
                NOW,
                NOW
        ));

        assertThatThrownBy(() -> fixture.service.deleteTenant(
                adminContext(),
                new DeleteManagedTenantCommand(created.tenantId())
        ))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_TENANT_IN_USE");

        assertThat(fixture.tenants.findById(created.tenantId())).isPresent();
        assertThat(fixture.access.roles).hasSize(2);
    }

    @Test
    void bindsUserThenAvailableAsActiveMembership() {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp());
        IamManagedTenantView tenant = fixture.service.createTenant(adminContext(), createCommand());
        fixture.users.insert(user(2002L, "alice", "Alice"));

        fixture.service.bindTenantUsers(
                adminContext(),
                new BindManagedTenantUsersCommand(tenant.tenantId(), List.of(2002L))
        );

        assertThat(fixture.memberships.findActive(2002L, tenant.tenantId())).isPresent();
        assertThat(fixture.service.listTenantUsers(adminContext(), tenant.tenantId()))
                .extracting(
                        IamManagedTenantUserView::userId,
                        IamManagedTenantUserView::username,
                        IamManagedTenantUserView::displayName,
                        IamManagedTenantUserView::boundAt
                )
                .contains(tuple(2002L, "alice", "Alice", NOW));
        assertThat(fixture.access.userRoleGrants())
                .noneMatch(grant -> grant.userId().equals(2002L) && grant.tenantId().equals(tenant.tenantId()));
    }

    @Test
    void bindsUserAndGrantsSuperAdminWhenRequested() {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp());
        IamManagedTenantView tenant = fixture.service.createTenant(adminContext(), createCommand());
        fixture.users.insert(user(2002L, "alice", "Alice"));

        fixture.service.bindTenantUsers(
                adminContext(),
                new BindManagedTenantUsersCommand(tenant.tenantId(), List.of(2002L), true)
        );

        IamRole superAdmin = fixture.access.findRoles(tenant.tenantId()).stream()
                .filter(role -> "SUPER_ADMIN".equals(role.roleCode()))
                .findFirst()
                .orElseThrow();
        assertThat(fixture.memberships.findActive(2002L, tenant.tenantId())).isPresent();
        assertThat(fixture.access.userRoleGrants())
                .anyMatch(grant -> grant.userId().equals(2002L)
                        && grant.tenantId().equals(tenant.tenantId())
                        && grant.roleId().equals(superAdmin.roleId()));
    }

    @Test
    void bindsUserWithoutGrantingSuperAdminWhenDisabled() {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp());
        IamManagedTenantView tenant = fixture.service.createTenant(adminContext(), createCommand());
        fixture.users.insert(user(2002L, "alice", "Alice"));

        fixture.service.bindTenantUsers(
                adminContext(),
                new BindManagedTenantUsersCommand(tenant.tenantId(), List.of(2002L), false)
        );

        assertThat(fixture.memberships.findActive(2002L, tenant.tenantId())).isPresent();
        assertThat(fixture.access.userRoleGrants())
                .noneMatch(grant -> grant.userId().equals(2002L) && grant.tenantId().equals(tenant.tenantId()));
    }

    @Test
    void reactivatesDisabledMembershipWithoutAlreadyBound() {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp());
        IamManagedTenantView tenant = fixture.service.createTenant(adminContext(), createCommand());
        fixture.users.insert(user(2002L, "alice", "Alice"));
        fixture.service.bindTenantUsers(
                adminContext(),
                new BindManagedTenantUsersCommand(tenant.tenantId(), List.of(2002L))
        );
        fixture.service.unbindTenantUser(
                adminContext(),
                new UnbindManagedTenantUserCommand(tenant.tenantId(), 2002L)
        );

        fixture.service.bindTenantUsers(
                adminContext(),
                new BindManagedTenantUsersCommand(tenant.tenantId(), List.of(2002L))
        );

        assertThat(fixture.memberships.find(2002L, tenant.tenantId()))
                .get()
                .extracting(IamUserTenant::status)
                .isEqualTo(IamUserTenantStatus.ACTIVE);
    }

    @Test
    void unbindsUserDisablesMembershipAndClearsOrgRolesButKeepsSysUser() {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp());
        IamManagedTenantView tenant = fixture.service.createTenant(adminContext(), createCommand());
        fixture.users.insert(user(2002L, "alice", "Alice"));
        fixture.service.bindTenantUsers(
                adminContext(),
                new BindManagedTenantUsersCommand(tenant.tenantId(), List.of(2002L))
        );
        fixture.orgs.saveOrgMember(new IamOrgMember(
                tenant.tenantId(),
                4101L,
                2001L,
                2002L,
                null,
                true,
                false,
                IamOrgMemberStatus.ACTIVE,
                NOW,
                null,
                NOW,
                NOW
        ));
        fixture.access.addUserRoles(List.of(new IamUserRoleGrant(
                tenant.tenantId(),
                6101L,
                2002L,
                5001L,
                NOW
        )));

        fixture.service.unbindTenantUser(
                adminContext(),
                new UnbindManagedTenantUserCommand(tenant.tenantId(), 2002L)
        );

        assertThat(fixture.memberships.find(2002L, tenant.tenantId()))
                .get()
                .extracting(IamUserTenant::status)
                .isEqualTo(IamUserTenantStatus.DISABLED);
        assertThat(fixture.orgs.findActiveMembersByUserId(tenant.tenantId(), 2002L)).isEmpty();
        assertThat(fixture.access.userRoleGrants())
                .noneMatch(grant -> grant.userId().equals(2002L) && grant.tenantId().equals(tenant.tenantId()));
        assertThat(fixture.users.findById(2002L)).isPresent();
    }

    @Test
    void rejectsUnbindSelfOnCurrentAdminTenant() {
        Fixture fixture = fixture();
        fixture.tenants.save(new IamTenant(
                TenantIds.DEFAULT_ADMIN_TENANT_ID,
                "admin",
                "Admin",
                IamTenantType.ADMIN,
                IamTenantStatus.ACTIVE,
                IamTenantIsolationMode.SHARED_SCHEMA,
                NOW,
                NOW
        ));
        fixture.memberships.save(new IamUserTenant(
                7101L,
                OPERATOR_ID,
                TenantIds.DEFAULT_ADMIN_TENANT_ID,
                IamUserTenantStatus.ACTIVE,
                NOW,
                NOW
        ));

        assertThatThrownBy(() -> fixture.service.unbindTenantUser(
                adminContext(),
                new UnbindManagedTenantUserCommand(TenantIds.DEFAULT_ADMIN_TENANT_ID, OPERATOR_ID)
        ))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_TENANT_USER_SELF_UNBIND");
        assertThat(fixture.memberships.findActive(OPERATOR_ID, TenantIds.DEFAULT_ADMIN_TENANT_ID)).isPresent();
    }

    @Test
    void rejectsUnbindSelfOnCurrentNonDefaultAdminTenant() {
        Fixture fixture = fixture();
        Long currentTenantId = 42L;
        fixture.tenants.save(new IamTenant(
                currentTenantId,
                "admin-alt",
                "Admin Alt",
                IamTenantType.ADMIN,
                IamTenantStatus.ACTIVE,
                IamTenantIsolationMode.SHARED_SCHEMA,
                NOW,
                NOW
        ));
        fixture.memberships.save(new IamUserTenant(
                7101L,
                OPERATOR_ID,
                currentTenantId,
                IamUserTenantStatus.ACTIVE,
                NOW,
                NOW
        ));

        assertThatThrownBy(() -> fixture.service.unbindTenantUser(
                adminContext(currentTenantId, APP_ID),
                new UnbindManagedTenantUserCommand(currentTenantId, OPERATOR_ID)
        ))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_TENANT_USER_SELF_UNBIND");
        assertThat(fixture.memberships.findActive(OPERATOR_ID, currentTenantId)).isPresent();
    }

    @Test
    void allowsUnbindSelfOnOtherTenant() {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp());
        IamManagedTenantView tenant = fixture.service.createTenant(adminContext(), createCommand());

        fixture.service.unbindTenantUser(
                adminContext(),
                new UnbindManagedTenantUserCommand(tenant.tenantId(), OPERATOR_ID)
        );

        assertThat(fixture.memberships.find(OPERATOR_ID, tenant.tenantId()))
                .get()
                .extracting(IamUserTenant::status)
                .isEqualTo(IamUserTenantStatus.DISABLED);
    }

    @Test
    void rejectsAlreadyBoundActiveUser() {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp());
        IamManagedTenantView tenant = fixture.service.createTenant(adminContext(), createCommand());
        fixture.users.insert(user(2002L, "alice", "Alice"));
        fixture.service.bindTenantUsers(
                adminContext(),
                new BindManagedTenantUsersCommand(tenant.tenantId(), List.of(2002L))
        );

        assertThatThrownBy(() -> fixture.service.bindTenantUsers(
                adminContext(),
                new BindManagedTenantUsersCommand(tenant.tenantId(), List.of(2002L))
        ))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_TENANT_USER_ALREADY_BOUND");
    }

    @Test
    void listsAllActiveUsersWhenKeywordBlankAndMarksBoundMembers() {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp());
        IamManagedTenantView tenant = fixture.service.createTenant(adminContext(), createCommand());
        fixture.users.insert(user(2002L, "alice", "Alice"));
        fixture.users.insert(user(2003L, "bob", "Bob"));
        fixture.service.bindTenantUsers(
                adminContext(),
                new BindManagedTenantUsersCommand(tenant.tenantId(), List.of(2002L))
        );

        assertThat(fixture.service.searchTenantUserCandidates(adminContext(), tenant.tenantId(), "  ", 1, 20).items())
                .extracting(
                        IamManagedTenantUserCandidateView::userId,
                        IamManagedTenantUserCandidateView::bound
                )
                .contains(
                        tuple(OPERATOR_ID, true),
                        tuple(2002L, true),
                        tuple(2003L, false)
                );
    }

    @Test
    void searchIncludesBoundMembers() {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp());
        IamManagedTenantView tenant = fixture.service.createTenant(adminContext(), createCommand());
        fixture.users.insert(user(2002L, "alice", "Alice"));
        fixture.users.insert(user(2003L, "bob", "Bob"));
        fixture.service.bindTenantUsers(
                adminContext(),
                new BindManagedTenantUsersCommand(tenant.tenantId(), List.of(2002L))
        );

        assertThat(fixture.service.searchTenantUserCandidates(adminContext(), tenant.tenantId(), "alice", 1, 20).items())
                .extracting(IamManagedTenantUserCandidateView::userId, IamManagedTenantUserCandidateView::bound)
                .containsExactly(tuple(2002L, true));
        assertThat(fixture.service.searchTenantUserCandidates(adminContext(), tenant.tenantId(), "bob", 1, 20).items())
                .extracting(IamManagedTenantUserCandidateView::userId, IamManagedTenantUserCandidateView::bound)
                .containsExactly(tuple(2003L, false));
    }

    @Test
    void pagesActiveUsersAndReportsTotal() {
        Fixture fixture = fixture();
        fixture.apps.seed(saasforgeApp());
        IamManagedTenantView tenant = fixture.service.createTenant(adminContext(), createCommand());
        fixture.users.insert(user(2002L, "alice", "Alice"));
        fixture.users.insert(user(2003L, "bob", "Bob"));

        IamManagedTenantUserCandidatePage page = fixture.service.searchTenantUserCandidates(
                adminContext(),
                tenant.tenantId(),
                "",
                2,
                1
        );

        assertThat(page.total()).isEqualTo(3);
        assertThat(page.items())
                .extracting(IamManagedTenantUserCandidateView::username)
                .containsExactly("bob");
    }

    @Test
    void rejectsBindWhenCurrentTenantIsNotAdminEvenForSuperAdmin() {
        Fixture fixture = fixture();
        fixture.tenants.save(new IamTenant(
                9001L,
                "acme",
                "Acme",
                IamTenantType.PLATFORM,
                IamTenantStatus.ACTIVE,
                IamTenantIsolationMode.SHARED_SCHEMA,
                NOW,
                NOW
        ));
        fixture.users.insert(user(2002L, "alice", "Alice"));

        assertThatThrownBy(() -> fixture.service.bindTenantUsers(
                platformSuperAdminContext(),
                new BindManagedTenantUsersCommand(9001L, List.of(2002L))
        ))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(ex -> ((IamTenantManagementException) ex).errorCode())
                .isEqualTo("IAM_TENANT_ADMIN_REQUIRED");
    }

    private Fixture fixture() {
        RecordingTenantRepository tenants = new RecordingTenantRepository();
        RecordingAppRepository apps = new RecordingAppRepository();
        RecordingUserTenantRepository memberships = new RecordingUserTenantRepository();
        RecordingOrganizationRepository orgs = new RecordingOrganizationRepository();
        RecordingAccessRepository access = new RecordingAccessRepository();
        RecordingUserRepository users = new RecordingUserRepository();
        IamUser operator = operator();
        users.insert(operator);
        access.users.add(operator);
        IamAccessManagementService accessManagementService = new IamAccessManagementService(access,
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached(),
                new SequentialIdSupplier(5001L, 6001L),
                clock);
        IamOrganizationManagementService organizationManagementService = new IamOrganizationManagementService(
                orgs,
                users,
                memberships,
                new SequentialIdSupplier(4001L),
                clock
        );
        IamTenantManagementService service = new IamTenantManagementService(tenants,
                apps,
                memberships,
                users,
                orgs,
                access,
                accessManagementService,
                organizationManagementService,
                org.mockito.Mockito.mock(io.saasforge.iam.port.IamTenantAppInitializationTrigger.class),
                List.of(),
                new SequentialIdSupplier(
                        9001L, 8001L, 2001L, 7001L, 8101L, 8201L, 8301L, 8401L, 8501L, 8601L
                ),
                clock);
        return new Fixture(service, tenants, apps, memberships, users, orgs, access);
    }

    private static CreateManagedTenantCommand createCommand() {
        return new CreateManagedTenantCommand(
                OPERATOR_ID,
                "acme",
                "Acme",
                IamTenantType.PLATFORM,
                IamTenantStatus.ACTIVE,
                List.of(APP_ID)
        );
    }

    private static SecurityContext adminContext() {
        return adminContext(APP_ID);
    }

    private static SecurityContext adminContext(Long appId) {
        return adminContext(TenantIds.DEFAULT_ADMIN_TENANT_ID, new AppContext(appId, "platform", "Platform Console", 0L));
    }

    private static SecurityContext adminContext(Long tenantId, Long appId) {
        return adminContext(tenantId, new AppContext(appId, "platform", "Platform Console", 0L));
    }

    private static SecurityContext adminContext(Long tenantId, AppContext appContext) {
        return new SecurityContext(
                new TenantContext(tenantId, "admin", "ADMIN", "Admin", 0L),
                appContext,
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, OPERATOR_ID, "Operator", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(),
                List.of(),
                "trace-admin"
        );
    }

    private static SecurityContext platformSuperAdminContext() {
        return new SecurityContext(
                new TenantContext(2L, "platform", "PLATFORM", "Platform", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, OPERATOR_ID, "Operator", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(),
                List.of(),
                "trace-platform"
        );
    }

    private static IamApp saasforgeApp() {
        return new IamApp(APP_ID, "platform", "Platform Console", "ACTIVE");
    }

    private static IamUser operator() {
        return user(OPERATOR_ID, "operator", "Operator");
    }

    private static IamUser user(Long userId, String username, String displayName) {
        return new IamUser(
                userId,
                IamUserType.INTERNAL,
                username,
                null,
                null,
                "hashed",
                displayName,
                IamUserStatus.ACTIVE,
                false,
                null,
                NOW,
                NOW,
                MetadataMaintenanceActor.system("test:IamTenantManagementServiceTest"),
                MetadataMaintenanceActor.system("test:IamTenantManagementServiceTest"),
                0L);
    }

    private record Fixture(
            IamTenantManagementService service,
            RecordingTenantRepository tenants,
            RecordingAppRepository apps,
            RecordingUserTenantRepository memberships,
            RecordingUserRepository users,
            RecordingOrganizationRepository orgs,
            RecordingAccessRepository access
    ) {
    }

    private static final class RecordingTenantRepository implements IamTenantRepository {
        @Override
        public java.util.List<IamTenant> findActiveForUserApp(Long userId, Long appId) {
            throw new UnsupportedOperationException("Authentication audience is not used by this fixture");
        }


        private final List<IamTenant> tenants = new ArrayList<>();

        @Override
        public void save(IamTenant tenant) {
            tenants.removeIf(value -> value.tenantId().equals(tenant.tenantId()));
            tenants.add(tenant);
        }

        @Override
        public Optional<IamTenant> findById(Long tenantId) {
            return tenants.stream().filter(value -> value.tenantId().equals(tenantId)).findFirst();
        }

        @Override
        public Optional<IamTenant> findByCode(String tenantCode) {
            return tenants.stream().filter(value -> value.tenantCode().equals(tenantCode)).findFirst();
        }

        @Override
        public List<IamTenant> findAll() {
            return List.copyOf(tenants);
        }

        @Override
        public void delete(Long tenantId) {
            tenants.removeIf(value -> value.tenantId().equals(tenantId));
        }

        @Override
        public io.saasforge.iam.port.IamTenantCandidatePage pageCandidates(Long appId, String keyword, java.util.List<Long> ids, long offset, int limit) {
                throw new UnsupportedOperationException("pageCandidates is not implemented");
            }

        @Override
        public java.util.Set<Long> findActiveTenantIdsByAppId(Long appId) {
                throw new UnsupportedOperationException("findActiveTenantIdsByAppId is not implemented");
            }
    }

    private static final class RecordingAppRepository implements IamAppRepository {

        private final List<IamApp> apps = new ArrayList<>();
        private final Map<Long, List<IamTenantAppGrant>> grantsByTenantId = new LinkedHashMap<>();

        private void seed(IamApp... values) {
            apps.addAll(List.of(values));
        }

        @Override
        public List<IamApp> findActiveApps() {
            return apps.stream().filter(app -> "ACTIVE".equals(app.status())).toList();
        }

        @Override
        public List<IamApp> findByIds(Collection<Long> appIds) {
            if (appIds == null || appIds.isEmpty()) {
                return List.of();
            }
            return apps.stream().filter(app -> appIds.contains(app.appId())).toList();
        }

        @Override
        public List<IamTenantAppGrant> findGrantsByTenantId(Long tenantId) {
            return List.copyOf(grantsByTenantId.getOrDefault(tenantId, List.of()));
        }

        @Override
        public void replaceGrants(Long tenantId, List<IamTenantAppGrant> grants) {
            grantsByTenantId.put(tenantId, List.copyOf(grants));
        }

        @Override
        public void deleteGrantsByTenantId(Long tenantId) {
            grantsByTenantId.remove(tenantId);
        }
    }

    private static final class RecordingUserTenantRepository implements IamUserTenantRepository {

        private final List<IamUserTenant> memberships = new ArrayList<>();

        @Override
        public void save(IamUserTenant membership) {
            memberships.removeIf(value -> value.membershipId().equals(membership.membershipId()));
            memberships.add(membership);
        }

        @Override
        public List<IamUserTenant> findByUserId(Long userId) {
            return memberships.stream().filter(value -> value.userId().equals(userId)).toList();
        }

        @Override
        public List<IamUserTenant> findActiveByUserId(Long userId) {
            return memberships.stream()
                    .filter(value -> value.userId().equals(userId))
                    .filter(IamUserTenant::active)
                    .toList();
        }

        @Override
        public Optional<IamUserTenant> findActive(Long userId, Long tenantId) {
            return memberships.stream()
                    .filter(value -> value.userId().equals(userId))
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(IamUserTenant::active)
                    .findFirst();
        }

        @Override
        public Optional<IamUserTenant> find(Long userId, Long tenantId) {
            return memberships.stream()
                    .filter(value -> value.userId().equals(userId))
                    .filter(value -> value.tenantId().equals(tenantId))
                    .findFirst();
        }

        @Override
        public List<IamUserTenant> findByTenantId(Long tenantId) {
            return memberships.stream().filter(value -> value.tenantId().equals(tenantId)).toList();
        }

        @Override
        public void deleteByTenantId(Long tenantId) {
            memberships.removeIf(value -> value.tenantId().equals(tenantId));
        }
    }

    private static final class RecordingOrganizationRepository implements IamOrganizationRepository {

        private final List<IamOrgUnit> orgUnits = new ArrayList<>();
        private final List<IamOrgMember> members = new ArrayList<>();
        private final List<IamPosition> positions = new ArrayList<>();

        @Override
        public void saveOrgUnit(IamOrgUnit orgUnit) {
            orgUnits.removeIf(value -> value.orgId().equals(orgUnit.orgId()));
            orgUnits.add(orgUnit);
        }

        @Override
        public void savePosition(IamPosition position) {
            positions.removeIf(value -> value.positionId().equals(position.positionId()));
            positions.add(position);
        }

        @Override
        public void saveOrgMember(IamOrgMember member) {
            members.removeIf(value -> value.memberId().equals(member.memberId()));
            members.add(member);
        }

        @Override
        public Optional<IamOrgUnit> findOrgUnitById(Long tenantId, Long orgId) {
            return orgUnits.stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.orgId().equals(orgId))
                    .findFirst();
        }

        @Override
        public Optional<IamPosition> findPositionById(Long tenantId, Long positionId) {
            return positions.stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.positionId().equals(positionId))
                    .findFirst();
        }

        @Override
        public List<IamOrgMember> findActiveMembersByUserId(Long tenantId, Long userId) {
            return members.stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.userId().equals(userId))
                    .filter(value -> value.status() == IamOrgMemberStatus.ACTIVE)
                    .toList();
        }

        @Override
        public List<IamOrgUnit> findOrgUnits(Long tenantId) {
            return orgUnits.stream().filter(value -> value.tenantId().equals(tenantId)).toList();
        }

        @Override
        public List<IamOrgMember> findActiveMembersByOrgId(Long tenantId, Long orgId) {
            return members.stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.orgId().equals(orgId))
                    .filter(value -> value.status() == IamOrgMemberStatus.ACTIVE)
                    .toList();
        }

        @Override
        public IamEmployeeOrganizationPage findEmployeeOrganizationPage(IamEmployeeOrganizationQuery query) {
            return new IamEmployeeOrganizationPage(List.of(), 0L);
        }

        @Override
        public List<IamPosition> findPositionsByOrgId(Long tenantId, Long orgId) {
            return positions.stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.orgId().equals(orgId))
                    .filter(value -> value.status() == IamOrgStatus.ACTIVE)
                    .toList();
        }

        @Override
        public List<IamPosition> findAllPositionsByOrgId(Long tenantId, Long orgId) {
            return positions.stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.orgId().equals(orgId))
                    .toList();
        }

        @Override
        public void deleteOrgMembersByOrgId(Long tenantId, Long orgId) {
            members.removeIf(value -> value.tenantId().equals(tenantId) && value.orgId().equals(orgId));
        }

        @Override
        public void deleteOrgMembersByUserId(Long tenantId, Long userId) {
            members.removeIf(value -> value.tenantId().equals(tenantId) && value.userId().equals(userId));
        }

        @Override
        public void deleteOrgUnit(Long tenantId, Long orgId) {
            orgUnits.removeIf(value -> value.tenantId().equals(tenantId) && value.orgId().equals(orgId));
        }

        @Override
        public java.util.Optional<io.saasforge.iam.application.IamEmployeeOrganizationView> findEmployeeOrganization(Long tenantId, Long userId) {
                throw new UnsupportedOperationException("findEmployeeOrganization is not implemented");
            }
    }

    private static final class RecordingUserRepository implements IamUserRepository {

        private final List<IamUser> users = new ArrayList<>();

        @Override
        public boolean update(IamUser user, long expectedVersion) {
            var previous = findById(user.userId());
            if (previous.isEmpty() || previous.get().versionNo() != expectedVersion) {
                return false;
            }
            if (user.versionNo() == expectedVersion) {
                return true;
            }
            insert(user);
            return true;
        }

        @Override
        public void insert(IamUser user) {
            users.removeIf(value -> value.userId().equals(user.userId()));
            users.add(user);
        }

        @Override
        public Optional<IamUser> findById(Long userId) {
            return users.stream().filter(value -> value.userId().equals(userId)).findFirst();
        }

        @Override
        public Optional<IamUser> findByAccount(String account) {
            return Optional.empty();
        }

        @Override
        public IamUserSearchPage pageActive(String keyword, long offset, int limit) {
            String needle = keyword == null ? "" : keyword.trim().toLowerCase();
            List<IamUser> matched = users.stream()
                    .filter(value -> value.status() == IamUserStatus.ACTIVE)
                    .filter(value -> containsIgnoreCase(value.username(), needle)
                            || containsIgnoreCase(value.displayName(), needle))
                    .sorted(Comparator.comparing(user -> Objects.requireNonNullElse(user.username(), "")))
                    .toList();
            return new IamUserSearchPage(
                    matched.stream().skip(offset).limit(limit).toList(),
                    matched.size()
            );
        }

        private static boolean containsIgnoreCase(String value, String needle) {
            return value != null && value.toLowerCase().contains(needle);
        }
    }

    private static final class RecordingAccessRepository implements IamAccessRepository {
        @Override
        public io.saasforge.iam.core.access.IamAccessProfile findAccessProfile(
                Long tenantId, io.saasforge.iam.core.user.IamUser user, Long appId) {
            return findAccessProfile(tenantId, user.userId(), appId);
        }


        private final List<IamRole> roles = new ArrayList<>();
        private final List<IamUser> users = new ArrayList<>();
        private final List<IamUserRoleGrant> userRoleGrants = new ArrayList<>();

        @Override
        public IamAccessProfile findAccessProfile(Long tenantId, Long userId, Long appId) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public void saveRole(IamRole role) {
            roles.removeIf(value -> value.roleId().equals(role.roleId()));
            roles.add(role);
        }

        @Override
        public boolean updatePermission(IamPermission permission, long expectedVersionNo) {
            throw new UnsupportedOperationException("permission maintenance is not used in this fixture");
        }

        @Override
        public void insertPermission(IamPermission permission) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public Optional<IamRole> findRoleById(Long tenantId, Long roleId) {
            return roles.stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.roleId().equals(roleId))
                    .findFirst();
        }

        @Override
        public Optional<IamUser> findUserById(Long tenantId, Long userId) {
            return users.stream().filter(value -> value.userId().equals(userId)).findFirst();
        }

        @Override
        public List<IamUserRoleGrant> addUserRoles(List<IamUserRoleGrant> grants) {
            userRoleGrants.addAll(grants);
            return List.copyOf(grants);
        }

        @Override
        public Optional<IamPermission> findPermissionById(Long tenantId, Long appId, Long permissionId) {
            return Optional.empty();
        }

        @Override
        public List<IamRole> findRoles(Long tenantId) {
            return roles.stream().filter(value -> value.tenantId().equals(tenantId)).toList();
        }

        @Override
        public void deleteRole(Long tenantId, Long roleId, IamScopeChangeSource source) {
            roles.removeIf(value -> value.tenantId().equals(tenantId) && value.roleId().equals(roleId));
        }

        @Override
        public void deleteUserRolesByTenantId(Long tenantId) {
            userRoleGrants.removeIf(value -> value.tenantId().equals(tenantId));
        }

        private List<IamPermission> permissionsForTenant(Long tenantId) {
            return List.of();
        }

        @Override
        public void removeRolePermissions(Long tenantId, Long roleId, List<Long> permissionIds) {
            throw new UnsupportedOperationException("unused by this fixture");
        }

        @Override
        public void replaceRolePermissions(Long tenantId, Long roleId, List<IamRolePermissionGrant> grants) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public void replaceUserRoles(Long tenantId, Long userId, List<IamUserRoleGrant> grants) {
            userRoleGrants.removeIf(value -> value.tenantId().equals(tenantId) && value.userId().equals(userId));
            userRoleGrants.addAll(grants);
        }

        private List<IamUserRoleGrant> userRoleGrants() {
            return List.copyOf(userRoleGrants);
        }

        @Override
        public java.util.Optional<io.saasforge.iam.core.access.IamRole> findRoleByCode(Long tenantId, String roleCode) {
                throw new UnsupportedOperationException("findRoleByCode is not implemented");
            }

        @Override
        public java.util.Optional<io.saasforge.iam.core.access.IamRole> lockRoleById(Long tenantId, Long roleId) {
                return findRoleById(tenantId, roleId);
            }

        @Override
        public java.util.List<io.saasforge.iam.core.access.IamRole> findRolesByUserId(Long tenantId, Long userId) {
                throw new UnsupportedOperationException("findRolesByUserId is not implemented");
            }

        @Override
        public io.saasforge.iam.application.IamRoleUserPage findRoleUsers(io.saasforge.iam.application.IamRoleUserQuery query) {
                throw new UnsupportedOperationException("findRoleUsers is not implemented");
            }

        @Override
        public boolean userHasRole(Long tenantId, Long userId, Long roleId) {
                throw new UnsupportedOperationException("userHasRole is not implemented");
            }

        @Override
        public long countActiveUsersByRoleCode(Long tenantId, String roleCode) {
                throw new UnsupportedOperationException("countActiveUsersByRoleCode is not implemented");
            }

        @Override
        public long countUserRoles(Long tenantId, Long roleId) {
                throw new UnsupportedOperationException("countUserRoles is not implemented");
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
        public java.util.List<io.saasforge.iam.core.access.IamPermission> findPermissions(Long tenantId, Long appId, io.saasforge.iam.core.access.IamPermissionType permissionType) {
                throw new UnsupportedOperationException("permission queries require an app-scoped implementation");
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
        public void removeUserRole(Long tenantId, Long userId, Long roleId) {
                throw new UnsupportedOperationException("removeUserRole is not implemented");
            }

        @Override
        public java.util.List<io.saasforge.iam.core.access.IamDataScope> findDataScopes(Long tenantId) {
                throw new UnsupportedOperationException("findDataScopes is not implemented");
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
        public java.util.List<Long> findRoleDataScopeIds(Long tenantId, Long roleId) {
                throw new UnsupportedOperationException("findRoleDataScopeIds is not implemented");
            }

        @Override
        public void changeRoleDataScopes(Long tenantId, Long roleId, java.util.List<Long> removedScopeIds,
                java.util.List<io.saasforge.iam.core.access.IamRoleDataScopeGrant> grants, IamScopeChangeSource source) {
                throw new UnsupportedOperationException("changeRoleDataScopes is not implemented");
            }

        @Override
        public java.util.List<io.saasforge.iam.core.access.IamRolePermissionGrant> addRolePermissions(java.util.List<io.saasforge.iam.core.access.IamRolePermissionGrant> grants) {
                throw new UnsupportedOperationException("addRolePermissions is not implemented");
            }
    }
}
