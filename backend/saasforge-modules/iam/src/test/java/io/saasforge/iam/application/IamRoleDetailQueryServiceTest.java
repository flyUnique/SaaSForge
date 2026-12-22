package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamDataScope;
import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.access.IamRoleStatus;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamOrganizationRepository;
import io.saasforge.security.DataScopeType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IamRoleDetailQueryServiceTest {

    @Test
    void returnsCurrentTenantDataScopeCatalogAndAssignedIds() {
        IamAccessRepository accessRepository = mock(IamAccessRepository.class);
        IamRoleDetailQueryService service = new IamRoleDetailQueryService(
                accessRepository,
                mock(IamOrganizationRepository.class)
        );
        IamDataScope scope = new IamDataScope(
                8001L, 1L, "order:order", DataScopeType.DEPARTMENT, null, null, "department orders"
        );
        when(accessRepository.findDataScopes(1L)).thenReturn(List.of(scope));
        when(accessRepository.findRoleById(1L, 5001L)).thenReturn(Optional.of(role(1L, 5001L)));
        when(accessRepository.findRoleDataScopeIds(1L, 5001L)).thenReturn(List.of(8001L));

        assertThat(service.listDataScopes(1L)).containsExactly(scope);
        assertThat(service.listRoleDataScopeIds(1L, 5001L)).containsExactly(8001L);

        verify(accessRepository).findDataScopes(1L);
        verify(accessRepository).findRoleDataScopeIds(1L, 5001L);
    }

    @Test
    void rejectsAssignedDataScopeQueryForRoleOutsideCurrentTenant() {
        IamAccessRepository accessRepository = mock(IamAccessRepository.class);
        IamRoleDetailQueryService service = new IamRoleDetailQueryService(
                accessRepository,
                mock(IamOrganizationRepository.class)
        );
        when(accessRepository.findRoleById(1L, 5002L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.listRoleDataScopeIds(1L, 5002L))
                .isInstanceOf(IamAccessOperationException.class)
                .extracting("errorCode")
                .isEqualTo("IAM_ROLE_NOT_FOUND");
    }

    @Test
    void returnsCurrentRoleEmployeesAndAssignedPermissionIds() {
        IamAccessRepository accessRepository = mock(IamAccessRepository.class);
        IamOrganizationRepository organizationRepository = mock(IamOrganizationRepository.class);
        IamRoleDetailQueryService service = new IamRoleDetailQueryService(accessRepository, organizationRepository);
        IamEmployeeOrganizationQuery organizationQuery = new IamEmployeeOrganizationQuery(1L, null, 5001L, 1, 20);
        IamEmployeeOrganizationPage employeePage = new IamEmployeeOrganizationPage(List.of(
                new IamEmployeeOrganizationView(1001L, "ops", null, null, "运营专员", IamUserStatus.ACTIVE, List.of(), null)
        ), 1L);

        when(accessRepository.findRoleById(1L, 5001L)).thenReturn(Optional.of(role(1L, 5001L)));
        when(accessRepository.findRolePermissionIds(1L, 5001L)).thenReturn(List.of(6001L, 6002L));
        when(organizationRepository.findEmployeeOrganizationPage(organizationQuery)).thenReturn(employeePage);

        IamEmployeeOrganizationPage result = service.listEmployees(new IamRoleEmployeeQuery(1L, 5001L, 1, 20));

        assertThat(result.items()).extracting(IamEmployeeOrganizationView::userId).containsExactly(1001L);
        assertThat(service.listPermissionIds(1L, 5001L)).containsExactly(6001L, 6002L);
        verify(organizationRepository).findEmployeeOrganizationPage(organizationQuery);
    }

    @Test
    void rejectsRoleDetailQueriesForARoleOutsideTheCurrentTenant() {
        IamAccessRepository accessRepository = mock(IamAccessRepository.class);
        IamRoleDetailQueryService service = new IamRoleDetailQueryService(accessRepository, mock(IamOrganizationRepository.class));
        when(accessRepository.findRoleById(1L, 5002L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.listPermissionIds(1L, 5002L))
                .isInstanceOf(IamAccessOperationException.class)
                .extracting("errorCode")
                .isEqualTo("IAM_ROLE_NOT_FOUND");
    }

    @Test
    void returnsEmployeeDetailWithAllOrganizationsAndTenantRoles() {
        IamAccessRepository accessRepository = mock(IamAccessRepository.class);
        IamOrganizationRepository organizationRepository = mock(IamOrganizationRepository.class);
        IamRoleDetailQueryService service = new IamRoleDetailQueryService(accessRepository, organizationRepository);
        IamEmployeeOrganizationView employee = employeeWithTwoOrganizations();
        when(organizationRepository.findEmployeeOrganization(1L, 1001L)).thenReturn(Optional.of(employee));
        when(accessRepository.findRolesByUserId(1L, 1001L)).thenReturn(List.of(role(1L, 5001L)));

        IamEmployeeDetailView detail = service.getEmployeeDetail(1L, 1001L);

        assertThat(detail.employee().organizationMemberships()).hasSize(2);
        assertThat(detail.employee().primaryOrganization().orgId()).isEqualTo(2001L);
        assertThat(detail.roles()).extracting(IamRole::roleId).containsExactly(5001L);
    }

    @Test
    void rejectsEmployeeOutsideCurrentTenant() {
        IamAccessRepository accessRepository = mock(IamAccessRepository.class);
        IamOrganizationRepository organizationRepository = mock(IamOrganizationRepository.class);
        IamRoleDetailQueryService service = new IamRoleDetailQueryService(accessRepository, organizationRepository);
        when(organizationRepository.findEmployeeOrganization(1L, 1002L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getEmployeeDetail(1L, 1002L))
                .isInstanceOf(IamAccessOperationException.class)
                .extracting("errorCode")
                .isEqualTo("IAM_EMPLOYEE_NOT_FOUND");
    }

    @Test
    void listsAssignedRoleUsersWithRoleTypeAndForwardedPagination() {
        IamAccessRepository accessRepository = mock(IamAccessRepository.class);
        IamRoleDetailQueryService service = new IamRoleDetailQueryService(
                accessRepository,
                mock(IamOrganizationRepository.class)
        );
        IamRoleUserQuery query = new IamRoleUserQuery(
                1L, 5001L, IamUserType.INTERNAL, true, "alice", 2, 10
        );
        IamRoleUserPage page = roleUserPage();
        when(accessRepository.findRoleById(1L, 5001L)).thenReturn(Optional.of(role(1L, 5001L)));
        when(accessRepository.findRoleUsers(query)).thenReturn(page);

        IamRoleUserPage result = service.listRoleUsers(1L, 5001L, "alice", 2, 10);

        assertThat(result).isEqualTo(page);
        verify(accessRepository).findRoleUsers(query);
    }

    @Test
    void listsAssignableRoleUsersWithoutAllowingCallerToChooseUserType() {
        IamAccessRepository accessRepository = mock(IamAccessRepository.class);
        IamRoleDetailQueryService service = new IamRoleDetailQueryService(
                accessRepository,
                mock(IamOrganizationRepository.class)
        );
        IamRoleUserQuery query = new IamRoleUserQuery(
                1L, 5001L, IamUserType.INTERNAL, false, "ops", 1, 20
        );
        IamRoleUserPage page = roleUserPage();
        when(accessRepository.findRoleById(1L, 5001L)).thenReturn(Optional.of(role(1L, 5001L)));
        when(accessRepository.findRoleUsers(query)).thenReturn(page);

        assertThat(service.listAssignableRoleUsers(1L, 5001L, "ops", 1, 20)).isEqualTo(page);
        verify(accessRepository).findRoleUsers(query);
    }

    private static IamEmployeeOrganizationView employeeWithTwoOrganizations() {
        IamEmployeeOrganizationMembershipView primary = new IamEmployeeOrganizationMembershipView(
                2001L, "Operations", 3001L, "Operations Officer", true, false
        );
        IamEmployeeOrganizationMembershipView secondary = new IamEmployeeOrganizationMembershipView(
                2002L, "Compliance", null, null, false, false
        );
        return new IamEmployeeOrganizationView(
                1001L,
                "ops",
                null,
                null,
                "运营专员",
                IamUserStatus.ACTIVE,
                List.of(primary, secondary),
                primary
        );
    }

    private static IamRole role(Long tenantId, Long roleId) {
        Instant now = Instant.parse("2026-07-11T00:00:00Z");
        return new IamRole(
                tenantId,
                roleId,
                "OPERATIONS",
                "运营",
                IamUserType.INTERNAL,
                IamRoleStatus.ACTIVE,
                null,
                now,
                now
        );
    }

    private static IamRoleUserPage roleUserPage() {
        return new IamRoleUserPage(List.of(new IamRoleUserView(
                1001L,
                "alice",
                "Alice",
                IamUserType.INTERNAL,
                IamUserStatus.ACTIVE,
                "Operations"
        )), 1L);
    }
}
