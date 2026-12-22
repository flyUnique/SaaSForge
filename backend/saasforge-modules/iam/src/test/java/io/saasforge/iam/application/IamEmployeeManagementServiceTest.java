package io.saasforge.iam.application;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.access.IamRoleStatus;
import io.saasforge.iam.core.organization.IamOrgMember;
import io.saasforge.iam.core.organization.IamOrgMemberStatus;
import io.saasforge.iam.core.organization.IamOrgStatus;
import io.saasforge.iam.core.organization.IamOrgType;
import io.saasforge.iam.core.organization.IamOrgUnit;
import io.saasforge.iam.core.organization.IamPosition;
import io.saasforge.iam.core.tenant.IamUserTenant;
import io.saasforge.iam.core.tenant.IamUserTenantStatus;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamOrganizationRepository;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IamEmployeeManagementServiceTest {

    private static final Long TENANT_ID = 1L;
    private static final Long USER_ID = 1001L;
    private static final Instant NOW = Instant.parse("2026-07-11T00:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void createsInternalEmployeeAsPrimaryMemberOfSelectedOrganization() {
        IamUserManagementService userManagementService = mock(IamUserManagementService.class);
        IamOrganizationManagementService organizationManagementService = mock(IamOrganizationManagementService.class);
        IamOrganizationRepository organizationRepository = mock(IamOrganizationRepository.class);
        IamAccessRepository accessRepository = mock(IamAccessRepository.class);
        IamUserRepository userRepository = mock(IamUserRepository.class);
        IamUserTenantRepository tenantRepository = mock(IamUserTenantRepository.class);
        IamEmployeeManagementService service = new IamEmployeeManagementService(
                userManagementService,
                organizationManagementService,
                accessRepository,
                organizationRepository,
                userRepository,
                tenantRepository,
                clock
        );
        IamUser created = user();
        when(organizationRepository.findOrgUnitById(TENANT_ID, 2002L)).thenReturn(Optional.of(orgUnit(2002L)));
        when(organizationRepository.findPositionById(TENANT_ID, 3001L)).thenReturn(Optional.of(position(3001L, 2002L)));
        when(userManagementService.createUser(any(CreateIamUserCommand.class))).thenReturn(created);

        IamUser result = service.createEmployee(new CreateIamEmployeeCommand(
                context(), 2002L, 3001L, "alice", null, null, "Secret123!", "Alice"
        ));

        assertThat(result).isEqualTo(created);
        verify(userManagementService).createUser(new CreateIamUserCommand(
                context(), IamUserType.INTERNAL, "alice", null, null, "Secret123!", "Alice"
        ));
        verify(organizationManagementService).assignOrgMember(new AssignOrgMemberCommand(
                TENANT_ID, 2002L, USER_ID, 3001L, true, false
        ));
    }

    @Test
    void rejectsPositionOutsideSelectedOrganizationBeforeCreatingUser() {
        IamUserManagementService userManagementService = mock(IamUserManagementService.class);
        IamOrganizationManagementService organizationManagementService = mock(IamOrganizationManagementService.class);
        IamOrganizationRepository organizationRepository = mock(IamOrganizationRepository.class);
        IamEmployeeManagementService service = new IamEmployeeManagementService(
                userManagementService,
                organizationManagementService,
                mock(IamAccessRepository.class),
                organizationRepository,
                mock(IamUserRepository.class),
                mock(IamUserTenantRepository.class),
                clock
        );
        when(organizationRepository.findOrgUnitById(TENANT_ID, 2002L)).thenReturn(Optional.of(orgUnit(2002L)));
        when(organizationRepository.findPositionById(TENANT_ID, 3001L)).thenReturn(Optional.of(position(3001L, 2003L)));

        assertThatThrownBy(() -> service.createEmployee(new CreateIamEmployeeCommand(
                context(), 2002L, 3001L, "alice", null, null, "Secret123!", "Alice"
        )))
                .isInstanceOf(IamOrganizationOperationException.class)
                .hasMessageContaining("invalid position");

        verify(userManagementService, never()).createUser(any(CreateIamUserCommand.class));
        verify(organizationManagementService, never()).assignOrgMember(any(AssignOrgMemberCommand.class));
    }

    @Test
    void deactivatesCurrentTenantRelationsButRetainsAccountWithAnotherTenant() {
        IamOrganizationRepository organizationRepository = mock(IamOrganizationRepository.class);
        IamUserRepository userRepository = mock(IamUserRepository.class);
        IamUserTenantRepository tenantRepository = mock(IamUserTenantRepository.class);
        IamEmployeeManagementService service = service(organizationRepository, userRepository, tenantRepository);
        IamOrgMember member = member();
        IamUserTenant currentMembership = membership(TENANT_ID);
        when(organizationRepository.findActiveMembersByUserId(TENANT_ID, USER_ID)).thenReturn(List.of(member));
        when(tenantRepository.findActive(USER_ID, TENANT_ID)).thenReturn(Optional.of(currentMembership));
        when(tenantRepository.findActiveByUserId(USER_ID)).thenReturn(List.of(membership(2L)));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user()));

        service.deactivateEmployee(context(), USER_ID);

        verify(organizationRepository).saveOrgMember(member.withStatus(IamOrgMemberStatus.INACTIVE, NOW));
        verify(tenantRepository).save(currentMembership.withStatus(IamUserTenantStatus.DISABLED, NOW));
        verify(userRepository, never()).update(any(IamUser.class), anyLong());
    }

    @Test
    void updatesOnlyPermittedProfileFieldsForAnActiveEmployee() {
        IamUserManagementService userManagementService = mock(IamUserManagementService.class);
        IamOrganizationManagementService organizationManagementService = mock(IamOrganizationManagementService.class);
        IamOrganizationRepository organizationRepository = mock(IamOrganizationRepository.class);
        IamUserRepository userRepository = mock(IamUserRepository.class);
        IamUserTenantRepository tenantRepository = mock(IamUserTenantRepository.class);
        IamEmployeeManagementService service = new IamEmployeeManagementService(
                userManagementService,
                organizationManagementService,
                mock(IamAccessRepository.class),
                organizationRepository,
                userRepository,
                tenantRepository,
                clock
        );
        IamUser updated = user().withProfile("13900000000", "alice@example.com", "Alice Updated", MetadataMaintenanceActor.from(context()), NOW);
        when(tenantRepository.findActive(USER_ID, TENANT_ID)).thenReturn(Optional.of(membership(TENANT_ID)));
        when(organizationRepository.findActiveMembersByUserId(TENANT_ID, USER_ID)).thenReturn(List.of(member()));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user()));
        when(userManagementService.updateUserProfile(
                context(), USER_ID, "13900000000", "alice@example.com", "Alice Updated"
        )).thenReturn(updated);

        IamUser result = service.updateEmployee(new UpdateIamEmployeeCommand(
                context(), USER_ID, "13900000000", "alice@example.com", "Alice Updated"
        ));

        assertThat(result).isEqualTo(updated);
        verify(userManagementService).updateUserProfile(
                context(), USER_ID, "13900000000", "alice@example.com", "Alice Updated"
        );
    }

    @Test
    void rejectsNonInternalUserForEmployeeOperations() {
        IamUserManagementService userManagementService = mock(IamUserManagementService.class);
        IamOrganizationRepository organizationRepository = mock(IamOrganizationRepository.class);
        IamUserRepository userRepository = mock(IamUserRepository.class);
        IamUserTenantRepository tenantRepository = mock(IamUserTenantRepository.class);
        IamEmployeeManagementService service = new IamEmployeeManagementService(
                userManagementService,
                mock(IamOrganizationManagementService.class),
                mock(IamAccessRepository.class),
                organizationRepository,
                userRepository,
                tenantRepository,
                clock
        );
        when(tenantRepository.findActive(USER_ID, TENANT_ID)).thenReturn(Optional.of(membership(TENANT_ID)));
        when(organizationRepository.findActiveMembersByUserId(TENANT_ID, USER_ID)).thenReturn(List.of(member()));
        IamUser channelUser = new IamUser(
                USER_ID,
                IamUserType.EXTERNAL,
                "channel",
                null,
                null,
                "hashed-password",
                "渠道用户",
                IamUserStatus.ACTIVE,
                false,
                null,
                NOW,
                NOW,
                MetadataMaintenanceActor.system("test:IamEmployeeManagementServiceTest"),
                MetadataMaintenanceActor.system("test:IamEmployeeManagementServiceTest"),
                0L);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(channelUser));

        assertThatThrownBy(() -> service.updateEmployee(new UpdateIamEmployeeCommand(
                context(), USER_ID, null, null, "渠道用户"
        )))
                .isInstanceOf(IamOrganizationOperationException.class)
                .hasMessageContaining("active organization member not found");

        verify(userManagementService, never()).updateUserProfile(any(), any(), any(), any(), any());
    }

    @Test
    void disablesGlobalAccountWhenCurrentTenantIsLastActiveTenant() {
        IamOrganizationRepository organizationRepository = mock(IamOrganizationRepository.class);
        IamUserRepository userRepository = mock(IamUserRepository.class);
        IamUserTenantRepository tenantRepository = mock(IamUserTenantRepository.class);
        IamEmployeeManagementService service = service(organizationRepository, userRepository, tenantRepository);
        IamOrgMember member = member();
        IamUserTenant currentMembership = membership(TENANT_ID);
        IamUser user = user();
        when(organizationRepository.findActiveMembersByUserId(TENANT_ID, USER_ID)).thenReturn(List.of(member));
        when(tenantRepository.findActive(USER_ID, TENANT_ID)).thenReturn(Optional.of(currentMembership));
        when(tenantRepository.findActiveByUserId(USER_ID)).thenReturn(List.of());
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        when(userRepository.update(any(IamUser.class), eq(0L))).thenReturn(true);

        service.deactivateEmployee(context(), USER_ID);

        verify(userRepository).update(user.withStatus(IamUserStatus.DISABLED, MetadataMaintenanceActor.from(context()), NOW), 0L);
    }

    @Test
    void rejectsSuperAdminDeactivationBeforeChangingEmployeeState() {
        IamOrganizationRepository organizationRepository = mock(IamOrganizationRepository.class);
        IamUserRepository userRepository = mock(IamUserRepository.class);
        IamUserTenantRepository tenantRepository = mock(IamUserTenantRepository.class);
        IamAccessRepository accessRepository = mock(IamAccessRepository.class);
        IamEmployeeManagementService service = service(
                accessRepository,
                organizationRepository,
                userRepository,
                tenantRepository
        );
        when(accessRepository.findRolesByUserId(TENANT_ID, USER_ID)).thenReturn(List.of(superAdminRole()));

        assertThatThrownBy(() -> service.deactivateEmployee(context(), USER_ID))
                .isInstanceOf(IamAccessOperationException.class)
                .hasMessageContaining("super administrator cannot be deleted");

        verify(organizationRepository, never()).saveOrgMember(any(IamOrgMember.class));
        verify(tenantRepository, never()).save(any(IamUserTenant.class));
        verify(userRepository, never()).update(any(IamUser.class), anyLong());
    }

    private IamEmployeeManagementService service(
            IamOrganizationRepository organizationRepository,
            IamUserRepository userRepository,
            IamUserTenantRepository tenantRepository
    ) {
        return service(mock(IamAccessRepository.class), organizationRepository, userRepository, tenantRepository);
    }

    private IamEmployeeManagementService service(
            IamAccessRepository accessRepository,
            IamOrganizationRepository organizationRepository,
            IamUserRepository userRepository,
            IamUserTenantRepository tenantRepository
    ) {
        when(accessRepository.findRolesByUserId(TENANT_ID, USER_ID)).thenReturn(List.of());
        return new IamEmployeeManagementService(
                mock(IamUserManagementService.class),
                mock(IamOrganizationManagementService.class),
                accessRepository,
                organizationRepository,
                userRepository,
                tenantRepository,
                clock
        );
    }

    private SecurityContext context() {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "platform", "PLATFORM", "Platform", 1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 999L, "Administrator", "INTERNAL"),
                Set.of("SUPER_ADMIN"),
                Set.of(),
                List.of(),
                "trace-1"
        );
    }

    private IamUser user() {
        return new IamUser(
                USER_ID,
                IamUserType.INTERNAL,
                "alice",
                null,
                null,
                "hashed-password",
                "Alice",
                IamUserStatus.ACTIVE,
                false,
                null,
                NOW,
                NOW,
                MetadataMaintenanceActor.system("test:IamEmployeeManagementServiceTest"),
                MetadataMaintenanceActor.system("test:IamEmployeeManagementServiceTest"),
                0L);
    }

    private IamOrgMember member() {
        return new IamOrgMember(
                TENANT_ID,
                4001L,
                2002L,
                USER_ID,
                null,
                true,
                false,
                IamOrgMemberStatus.ACTIVE,
                NOW,
                null,
                NOW,
                NOW
        );
    }

    private IamOrgUnit orgUnit(Long orgId) {
        return new IamOrgUnit(
                TENANT_ID,
                orgId,
                2001L,
                "OPS",
                "运营部",
                IamOrgType.DEPARTMENT,
                "/2001/" + orgId,
                1,
                0,
                null,
                IamOrgStatus.ACTIVE,
                NOW,
                NOW
        );
    }

    private IamPosition position(Long positionId, Long orgId) {
        return new IamPosition(
                TENANT_ID,
                positionId,
                "OPS",
                "运营专员",
                orgId,
                IamOrgStatus.ACTIVE,
                null,
                NOW,
                NOW
        );
    }

    private IamUserTenant membership(Long tenantId) {
        return new IamUserTenant(5001L, USER_ID, tenantId, IamUserTenantStatus.ACTIVE, NOW, NOW);
    }

    private IamRole superAdminRole() {
        return new IamRole(
                TENANT_ID,
                6001L,
                "SUPER_ADMIN",
                "超级管理员",
                IamUserType.INTERNAL,
                IamRoleStatus.ACTIVE,
                null,
                NOW,
                NOW
        );
    }
}
